package io.github.najip.downroute.hook;

import android.app.Activity;
import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.najip.downroute.core.CookieRules;
import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Settings;
import io.github.najip.downroute.core.Urls;

/**
 * Gives a download taken from a Chromium browser the browser's login, the way IDM's browser
 * add-on does on Windows: the cookies the browser holds for the link and its exact User-Agent.
 *
 * Chromium keeps no Java API for reading cookies, so they come from its cookie database, read
 * from inside the browser's own process. Before reading, Chromium is asked to write cookies it
 * still holds in memory (it otherwise does that only every 30 seconds), so a login made just
 * before the download is included.
 */
final class ChromiumSession {
    private ChromiumSession() {}

    /** Bump when the cache file's content changes meaning. */
    private static final String PROBE_FORMAT = "1";
    /** How long to wait for Chromium to finish writing after being asked to. */
    private static final long COMMIT_WAIT_MS = 700;
    private static final long JOURNAL_WAIT_MS = 500;

    /** One worker: the probe runs first, so a download queued behind it gets its result. */
    private static final ExecutorService BG = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DownRoute");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static volatile ClassLoader loader;
    private static volatile DexProbe.Result probe;
    private static volatile Method flush;

    static void setLoader(ClassLoader cl) {
        loader = cl;
    }

    /** Starts the one-time code scan in the background. Safe to call often. */
    static void warmUp(HookApi h) {
        if (!STARTED.compareAndSet(false, true)) return;
        BG.execute(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            try {
                probe = loadOrScan(h);
            } catch (Throwable t) {
                h.log("browser scan failed; downloads go without a forced cookie save", t);
            } finally {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
            }
        });
    }

    /**
     * Adds cookies and User-Agent to {@code r}, then runs {@code done} on the UI thread. Called
     * on the UI thread. Never fails: on any problem the download goes on without them.
     */
    static void enrich(HookApi h, Settings s, DownloadRequest r, Runnable done) {
        if (!s.sendHeaders) {
            done.run();
            return;
        }
        warmUp(h);
        BG.execute(() -> {
            try {
                Application app = Proc.app();
                File db = app == null ? null : cookieDatabase(app);
                long before = db == null ? 0 : db.lastModified();
                boolean saved = onUiThread(() -> flushNow(h));
                if (saved && db != null) waitForCommit(db, before);
                // Private tabs keep cookies in memory only; there is nothing on disk to read.
                int count = 0;
                if (db != null && !r.incognito) {
                    r.cookies = readCookies(app, db, r.url);
                    if (r.cookies != null) count = r.cookies.split("; ").length;
                }
                if (r.userAgent == null) r.userAgent = userAgent();
                h.log("login passed on: " + count + " cookie(s)" + (saved ? ", saved first" : "")
                        + (r.userAgent != null ? ", browser identity" : ""));
            } catch (Throwable t) {
                h.log("reading the browser login failed; sending the link without it", t);
            }
            Proc.ui(done);
        });
    }

    // -------------------------------------------------------------------------------------------
    // Asking Chromium to write its cookies now

    private static boolean flushNow(HookApi h) {
        DexProbe.Result p = probe;
        ClassLoader cl = loader;
        if (p == null || p.flushClass == null || cl == null) return false;
        try {
            Method m = flush;
            if (m == null) {
                m = Class.forName(p.flushClass, false, cl).getDeclaredMethod(p.flushMethod);
                m.setAccessible(true);
                flush = m;
            }
            if (p.flushStatic) {
                m.invoke(null);
                return true;
            }
            Activity a = Proc.activity();
            if (a != null && m.getDeclaringClass().isInstance(a)) {
                m.invoke(a);
                return true;
            }
        } catch (Throwable t) {
            h.log("asking the browser to save cookies failed", t);
        }
        return false;
    }

    /** Waits until the database changed and no write is half done, within a short limit. */
    private static void waitForCommit(File db, long before) throws InterruptedException {
        File journal = new File(db.getPath() + "-journal");
        long end = SystemClock.uptimeMillis() + COMMIT_WAIT_MS;
        while (SystemClock.uptimeMillis() < end) {
            if (db.lastModified() != before && idle(journal)) return;
            Thread.sleep(50);
        }
        // Nothing was pending, or it is slow: at least avoid copying a half-written state.
        end = SystemClock.uptimeMillis() + JOURNAL_WAIT_MS;
        while (!idle(journal) && SystemClock.uptimeMillis() < end) Thread.sleep(50);
    }

    private static boolean idle(File journal) {
        return !journal.exists() || journal.length() == 0;
    }

    private interface Check {
        boolean run();
    }

    private static boolean onUiThread(Check check) throws InterruptedException {
        final boolean[] result = {false};
        CountDownLatch latch = new CountDownLatch(1);
        Proc.ui(() -> {
            try {
                result[0] = check.run();
            } finally {
                latch.countDown();
            }
        });
        return latch.await(1500, TimeUnit.MILLISECONDS) && result[0];
    }

    // -------------------------------------------------------------------------------------------
    // Reading the cookie database

    /** The profile's cookie file; newer versions keep it in a "Network" sub-folder. */
    private static File cookieDatabase(Application app) {
        File profile = new File(new File(app.getApplicationInfo().dataDir, "app_chrome"), "Default");
        File best = null;
        for (File f : new File[] {new File(profile, "Network/Cookies"), new File(profile, "Cookies")}) {
            if (f.isFile() && (best == null || f.lastModified() > best.lastModified())) best = f;
        }
        return best;
    }

    /**
     * Copies the database (with its journal) and reads the copy, so Chromium's own file is never
     * opened or locked by a second SQLite library.
     */
    private static String readCookies(Application app, File db, String url) throws IOException {
        String host = Urls.host(url);
        if (host == null) return null;
        File dir = new File(app.getCacheDir(), "downroute/cookies-" + SystemClock.elapsedRealtimeNanos());
        if (!dir.mkdirs()) throw new IOException("cannot create " + dir);
        try {
            File copy = new File(dir, "Cookies");
            copyFile(db, copy);
            for (String side : new String[] {"-journal", "-wal", "-shm"}) {
                File src = new File(db.getPath() + side);
                if (src.isFile()) copyFile(src, new File(copy.getPath() + side));
            }
            List<String> keys = CookieRules.hostKeys(host);
            StringBuilder q = new StringBuilder("SELECT * FROM cookies WHERE host_key IN (");
            for (int i = 0; i < keys.size(); i++) q.append(i == 0 ? "?" : ",?");
            q.append(')');
            List<CookieRules.Row> rows = new ArrayList<>();
            try (SQLiteDatabase sql = SQLiteDatabase.openDatabase(copy.getPath(), null,
                    SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                    Cursor c = sql.rawQuery(q.toString(), keys.toArray(new String[0]))) {
                int hostKey = c.getColumnIndex("host_key"), name = c.getColumnIndex("name");
                int value = c.getColumnIndex("value"), enc = c.getColumnIndex("encrypted_value");
                int path = c.getColumnIndex("path"), expires = c.getColumnIndex("expires_utc");
                int hasExpires = c.getColumnIndex("has_expires");
                int secure = c.getColumnIndex("is_secure");
                if (secure < 0) secure = c.getColumnIndex("secure");
                int site = c.getColumnIndex("top_frame_site_key");
                int created = c.getColumnIndex("creation_utc");
                while (c.moveToNext()) {
                    CookieRules.Row r = new CookieRules.Row();
                    r.hostKey = text(c, hostKey);
                    r.name = text(c, name);
                    r.value = text(c, value);
                    if (enc >= 0 && !c.isNull(enc)) r.encryptedValue = c.getBlob(enc);
                    r.path = path >= 0 ? text(c, path) : "/";
                    if (expires >= 0) r.expiresUtc = c.getLong(expires);
                    if (hasExpires >= 0) r.hasExpires = c.getInt(hasExpires);
                    if (secure >= 0) r.secure = c.getInt(secure) != 0;
                    if (site >= 0) r.topFrameSiteKey = text(c, site);
                    if (created >= 0) r.creationUtc = c.getLong(created);
                    rows.add(r);
                }
            }
            return CookieRules.header(rows, url, CookieRules.nowMicros());
        } finally {
            deleteTree(dir);
        }
    }

    private static String text(Cursor c, int column) {
        if (column < 0 || c.isNull(column)) return "";
        String s = c.getString(column);
        return s == null ? "" : s;
    }

    private static void copyFile(File from, File to) throws IOException {
        try (FileChannel in = new FileInputStream(from).getChannel();
                FileChannel out = new FileOutputStream(to).getChannel()) {
            long size = in.size(), done = 0;
            while (done < size) done += in.transferTo(done, size - done, out);
        }
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // -------------------------------------------------------------------------------------------
    // User-Agent

    /**
     * The User-Agent Chromium sends on Android. Since Chrome 110 it is "reduced": the same for
     * every phone, with only the major version filled in. Brave sends the same string.
     * Tabs switched to "desktop site" use a desktop string instead, which cannot be seen here.
     */
    static String userAgent() {
        DexProbe.Result p = probe;
        if (p == null || p.major <= 0) return null;
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + p.major + ".0.0.0 Mobile Safari/537.36";
    }

    // -------------------------------------------------------------------------------------------
    // Probe cache

    private static DexProbe.Result loadOrScan(HookApi h) throws Exception {
        Application app = Proc.app();
        if (app == null) return null;
        ApplicationInfo ai = app.getApplicationInfo();
        PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
        long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        String key = PROBE_FORMAT + "|" + ai.sourceDir + "|" + pi.lastUpdateTime + "|" + code;
        File cache = new File(app.getCacheDir(), "downroute/probe.txt");

        try {
            List<String> lines = Files.readAllLines(cache.toPath(), StandardCharsets.UTF_8);
            if (lines.size() >= 5 && lines.get(0).equals(key)) {
                DexProbe.Result r = new DexProbe.Result();
                r.flushClass = lines.get(1).isEmpty() ? null : lines.get(1);
                r.flushMethod = lines.get(2);
                r.flushStatic = Boolean.parseBoolean(lines.get(3));
                r.major = Integer.parseInt(lines.get(4));
                return r;
            }
        } catch (IOException | RuntimeException ignored) {
            // No cache yet, or from another version: scan.
        }

        long start = SystemClock.uptimeMillis();
        List<String> apks = new ArrayList<>();
        apks.add(ai.sourceDir);
        if (ai.splitSourceDirs != null) apks.addAll(Arrays.asList(ai.splitSourceDirs));
        DexProbe.Result r = DexProbe.scanApks(apks, pi.versionName);
        h.log("browser scanned in " + (SystemClock.uptimeMillis() - start) + " ms: cookie save "
                + (r.flushClass != null ? "found" : "not found") + ", Chromium "
                + (r.major > 0 ? String.valueOf(r.major) : "version unknown"));
        try {
            File parent = cache.getParentFile();
            if (parent != null) //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            Files.write(cache.toPath(), Arrays.asList(key,
                    r.flushClass == null ? "" : r.flushClass,
                    r.flushMethod == null ? "" : r.flushMethod,
                    String.valueOf(r.flushStatic), String.valueOf(r.major)),
                    StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // Scanning again next time is fine.
        }
        return r;
    }
}
