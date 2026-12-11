package io.github.najip.downroute.hook;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.najip.downroute.core.Downloaders;

/**
 * Runs inside 1DM (when 1DM is in DownRoute's scope) and makes 1DM's own "add download" window
 * show Download as the folder for downloads DownRoute sent, when "Save to Download" is on.
 * 1DM then really saves there, and its folder picker shows and changes that same folder.
 * 1DM's settings are not touched, and downloads started any other way are left alone.
 *
 * How 1DM picks a folder: one helper takes the base folder (by default Download/1DM), a file
 * type and a flag, and returns the base folder plus the type folder (/Compressed, /Programs,
 * ...) when 1DM's "type folders" setting is on. Every new download in that window goes through
 * it. For a DownRoute download the base folder is swapped for Download, or with "Download only"
 * Download itself is returned. 1DM's default base is reported as Download too while that
 * window is open, so 1DM still moves the download to the right type folder when it learns the
 * file type later (it starts as Others until the server answers).
 *
 * 1DM's code is obfuscated and its names change with each release, so the helper is found by
 * what it contains instead: it is the only method that loads both "/Compressed" and "/Programs"
 * and takes (Context, String, int, boolean). The search reads 1DM's code once per 1DM version
 * (a few seconds, in the background) and the result is cached. If the shape ever changes, nothing
 * is hooked and DownRoute's app moves the finished file instead, as without this hook.
 */
final class OneDmFolder {
    private OneDmFolder() {}

    private static final String DOWNLOADER = "idm.internet.download.manager.Downloader";
    /** What to look for in 1DM's code: a method's shape and strings it must load. */
    private static final class Spec {
        final String shorty;
        final String[] needles;

        Spec(String shorty, String... needles) {
            this.shorty = shorty;
            this.needles = needles;
        }
    }

    /** static String helper(Context, String base, int type, boolean): base + type folder. */
    private static final Spec HELPER = new Spec("LLLIZ", "/Compressed", "/Programs");
    /**
     * String defaultBase() on 1DM's settings: the base folder new downloads start from
     * (Download/1DM). When a link's file type becomes known later, 1DM's window moves the
     * download to the matching type folder, but only while the folder still sits in this base:
     * otherwise it assumes the user picked a folder. So it must say Download as well.
     */
    private static final Spec BASE = new Spec("L", "/1DM", "/Download/", "/storage/emulated/0");
    private static final String CACHE_FORMAT = "2";

    /** Opened once the helper is hooked, or known to be missing. */
    private static final CountDownLatch READY = new CountDownLatch(1);
    /**
     * How long 1DM's window may wait for the hook when a DownRoute download starts 1DM cold.
     * With the cache (every start after the first with this 1DM version) it takes milliseconds;
     * the first scan can take longer, and then the root move covers that one download.
     */
    private static final long WAIT_MS = 3000;

    /** The DownRoute download whose window is open, or null. */
    private static volatile Target current;

    private static final class Target {
        final String folder;
        final boolean byType;
        final WeakReference<Activity> window;

        Target(String folder, boolean byType, Activity window) {
            this.folder = folder;
            this.byType = byType;
            this.window = new WeakReference<>(window);
        }
    }

    private static volatile HookApi api;

    private static void log(String message) {
        HookApi h = api;
        if (h != null) h.log(message);
    }

    static void install(HookApi h, ClassLoader cl, String pkg) throws Throwable {
        api = h;
        // 1DM runs several processes (download service, tile, ...); the window is in the main one.
        if (!pkg.equals(processName())) return;
        watchWindow(h);
        Thread t = new Thread(() -> {
            try {
                Method[] found = find(h, cl);
                if (found == null || found[0] == null) {
                    h.log("1DM folder helper not found, finished files are moved instead");
                    return;
                }
                h.hook(found[0], OneDmFolder::folder);
                if (found[1] != null) {
                    h.hook(found[1], OneDmFolder::base);
                } else {
                    h.log("1DM default folder not found: the type folder will not follow a "
                            + "file type 1DM learns later");
                }
                h.log("1DM folder hooks in place");
            } catch (Throwable e) {
                h.log("1DM folder hook failed", e);
            } finally {
                READY.countDown();
            }
        }, "DownRoute-1DM");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /**
     * Notes when 1DM's window opens with a DownRoute download, and forgets it when the window
     * closes. Instrumentation is where Android calls into every activity, before the activity's
     * own code runs, so the note is in place before 1DM reads its intent.
     */
    private static void watchWindow(HookApi h) throws Throwable {
        HookApi.Body onCreate = call -> {
            note((Activity) call.args()[0], null);
            return call.proceed();
        };
        h.hook(Instrumentation.class.getDeclaredMethod("callActivityOnCreate", Activity.class,
                Bundle.class), onCreate);
        h.hook(Instrumentation.class.getDeclaredMethod("callActivityOnCreate", Activity.class,
                Bundle.class, PersistableBundle.class), onCreate);
        h.hook(Instrumentation.class.getDeclaredMethod("callActivityOnNewIntent", Activity.class,
                Intent.class), call -> {
            note((Activity) call.args()[0], (Intent) call.args()[1]);
            return call.proceed();
        });
        h.hook(Instrumentation.class.getDeclaredMethod("callActivityOnDestroy", Activity.class),
                call -> {
                    Target t = current;
                    if (t != null && t.window.get() == call.args()[0]) current = null;
                    return call.proceed();
                });
    }

    private static void note(Activity a, Intent fresh) {
        try {
            if (a == null || !DOWNLOADER.equals(a.getClass().getName())) return;
            Intent i = fresh != null ? fresh : a.getIntent();
            String folder = i == null ? null : i.getStringExtra(Downloaders.EXTRA_FOLDER);
            // A new link in the same window replaces the old note, DownRoute's or not.
            current = folder == null || folder.isEmpty() ? null
                    : new Target(trim(folder),
                            i.getBooleanExtra(Downloaders.EXTRA_BY_TYPE, true), a);
            // A DownRoute download that started 1DM cold: 1DM fills in the folder as soon as
            // its window is created, so give the hook a moment to be in place first.
            if (current != null && READY.getCount() > 0) {
                long start = SystemClock.uptimeMillis();
                boolean ready = READY.await(WAIT_MS, TimeUnit.MILLISECONDS);
                log("1DM window waited " + (SystemClock.uptimeMillis() - start) + " ms for the "
                        + "folder hook" + (ready ? "" : ", not ready: the file will be moved instead"));
            }
        } catch (Throwable ignored) {
            current = null;
        }
    }

    /** Replacement for 1DM's helper: (context, base folder, file type, flag) -> folder. */
    private static Object folder(HookApi.Call call) throws Throwable {
        Target t = current;
        Object[] args = call.args();
        if (t == null || t.window.get() == null || !(args[1] instanceof String)) {
            return call.proceed();
        }
        String base = trim((String) args[1]);
        // Only 1DM's default base folder is replaced. A folder the user picked in the window
        // comes through here too and is kept as chosen.
        boolean isDefault = base.toLowerCase(java.util.Locale.ROOT).endsWith("/1dm")
                || base.equals(t.folder);
        if (!isDefault) return call.proceed();
        Object out;
        if (!t.byType) {
            out = t.folder;
        } else {
            Object[] changed = args.clone();
            changed[1] = t.folder;
            out = call.proceed(changed);
        }
        log("1DM folder: " + out);
        return out;
    }

    /** Replacement for 1DM's default base folder while a DownRoute window is open. */
    private static Object base(HookApi.Call call) throws Throwable {
        Object out = call.proceed();
        Target t = current;
        if (t == null || t.window.get() == null || !(out instanceof String)) return out;
        String b = trim((String) out);
        if (b.toLowerCase(java.util.Locale.ROOT).endsWith("/1dm") || b.equals(t.folder)) {
            return t.folder;
        }
        return out;
    }

    private static String trim(String path) {
        String p = path;
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    // -------------------------------------------------------------------------------------------
    // Finding the helper

    /** [helper, base]; either may be null. Null when 1DM's app is not up. */
    private static Method[] find(HookApi h, ClassLoader cl) throws Exception {
        Application app = null;
        // The module loads before 1DM's Application exists; wait for it (a few ms in practice).
        for (int i = 0; i < 100 && (app = Proc.app()) == null; i++) SystemClock.sleep(100);
        if (app == null) return null;
        ApplicationInfo ai = app.getApplicationInfo();
        PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
        long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        String key = CACHE_FORMAT + "|" + ai.sourceDir + "|" + pi.lastUpdateTime + "|" + code;
        File cache = new File(app.getCacheDir(), "downroute/onedm.txt");
        Spec[] specs = {HELPER, BASE};

        // Cache: the key line, then one line per spec: "class|name|params" or "-" if none.
        String[] lines = null;
        try {
            List<String> read = Files.readAllLines(cache.toPath(), StandardCharsets.UTF_8);
            if (read.size() == 1 + specs.length && read.get(0).equals(key)) {
                lines = read.subList(1, read.size()).toArray(new String[0]);
            }
        } catch (IOException | RuntimeException ignored) {
            // No cache yet, or from another version: scan.
        }

        if (lines == null) {
            long start = SystemClock.uptimeMillis();
            List<String> apks = new ArrayList<>();
            apks.add(ai.sourceDir);
            if (ai.splitSourceDirs != null) apks.addAll(Arrays.asList(ai.splitSourceDirs));
            lines = new String[specs.length];
            for (int i = 0; i < specs.length; i++) {
                DexProbe.Found f = DexProbe.findMethod(apks, specs[i].shorty, specs[i].needles);
                lines[i] = f == null ? "-"
                        : f.className + "|" + f.name + "|" + String.join(",", f.params);
            }
            h.log("1DM scanned in " + (SystemClock.uptimeMillis() - start) + " ms: helper "
                    + (lines[0].equals("-") ? "not found" : "found") + ", default folder "
                    + (lines[1].equals("-") ? "not found" : "found"));
            try {
                File parent = cache.getParentFile();
                if (parent != null) //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                List<String> out = new ArrayList<>();
                out.add(key);
                out.addAll(Arrays.asList(lines));
                Files.write(cache.toPath(), out, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // Scanning again next time is fine.
            }
        }

        Method helper = resolve(lines[0], cl);
        // The same checks as the scan, against the loaded class.
        if (helper != null && (!Modifier.isStatic(helper.getModifiers())
                || helper.getReturnType() != String.class
                || helper.getParameterTypes().length != 4
                || helper.getParameterTypes()[0] != Context.class
                || helper.getParameterTypes()[1] != String.class)) {
            helper = null;
        }
        Method base = resolve(lines[1], cl);
        if (base != null && (Modifier.isStatic(base.getModifiers())
                || base.getReturnType() != String.class || base.getParameterTypes().length != 0)) {
            base = null;
        }
        return new Method[] {helper, base};
    }

    private static Method resolve(String line, ClassLoader cl) {
        if (line == null || line.equals("-")) return null;
        try {
            String[] p = line.split("\\|", -1);
            String[] params = p[2].isEmpty() ? new String[0] : p[2].split(",");
            Class<?>[] types = new Class<?>[params.length];
            for (int i = 0; i < types.length; i++) types[i] = type(params[i], cl);
            return Class.forName(p[0], false, cl).getDeclaredMethod(p[1], types);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Class<?> type(String d, ClassLoader cl) throws ClassNotFoundException {
        switch (d) {
            case "Z": return boolean.class;
            case "B": return byte.class;
            case "C": return char.class;
            case "S": return short.class;
            case "I": return int.class;
            case "J": return long.class;
            case "F": return float.class;
            case "D": return double.class;
            default:
                String name = d.startsWith("[") ? d.replace('/', '.')
                        : d.substring(1, d.length() - 1).replace('/', '.');
                return Class.forName(name, false, cl);
        }
    }

    private static String processName() {
        try {
            byte[] b = Files.readAllBytes(new File("/proc/self/cmdline").toPath());
            int end = 0;
            while (end < b.length && b[end] != 0) end++;
            return new String(b, 0, end, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
