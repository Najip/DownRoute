package io.github.najip.downroute.app;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.najip.downroute.BuildConfig;

/**
 * In-app updater, after HyperLumen's: the newest build of a channel (a GitHub release with the
 * APKs attached), checked and installed with root (pm install). The app then opens again, and
 * the apps in scope are restarted (UpdateReceiver) so they load the new version.
 *
 * Three channels, matching the CI's release names:
 *   ci       canary: the rolling pre-release of main, tag vX.Y.Z-canary-<commit>
 *   pre      newest GitHub pre-release that is not a canary (vX.Y.Z-pre.N)
 *   release  latest GitHub release (vX.Y.Z)
 * The release notes carry "versionCode: N", which grows with every commit, so "newer" is simply
 * a higher one than the installed app's.
 *
 * Each release has two APKs, "...-apiNNN.apk" and "...-legacy.apk"; the one matching this
 * build's kind is used, so an update never switches between them.
 */
final class Updater {
    static final String REPO = "Najip/DownRoute";
    private static final String API = "https://api.github.com/repos/" + REPO;
    static final String[] CHANNELS = {"ci", "pre", "release"};
    static final String[] CHANNEL_LABELS = {"Canary", "Pre-release", "Release"};

    static final class Release {
        long code, assetId, size;
        String name, version, tag, sha;
    }

    interface Listener {
        void line(String text);

        void bytes(long have, long total);
    }

    static String channel(Context c) {
        return Local.prefs(c).getString(Local.UPDATE_CHANNEL, "ci");
    }

    static void setChannel(Context c, String ch) {
        Local.prefs(c).edit().putString(Local.UPDATE_CHANNEL, ch).apply();
    }

    static String channelLabel(Context c) {
        int at = Arrays.asList(CHANNELS).indexOf(channel(c));
        return CHANNEL_LABELS[Math.max(0, at)];
    }

    static long installedCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Newest build on the chosen channel, or null when it has none yet. Network: off the UI thread. */
    static Release latest(Context c) throws Exception {
        String ch = channel(c);
        if ("release".equals(ch)) {
            try {
                return fromRelease(new JSONObject(get(API + "/releases/latest")));
            } catch (Exception e) {
                if (String.valueOf(e.getMessage()).contains("HTTP 404")) return null; // no release yet
                throw e;
            }
        }
        boolean canary = "ci".equals(ch);
        JSONArray arr = new JSONArray(get(API + "/releases?per_page=30"));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject r = arr.getJSONObject(i);
            if (r.optBoolean("draft") || !r.optBoolean("prerelease")) continue;
            if (r.optString("tag_name", "").contains("-canary-") != canary) continue;
            Release b = fromRelease(r);
            if (b != null) return b;
        }
        return null;
    }

    /** True for the APK of this build's kind: "-apiNNN.apk" (libxposed) or "-legacy.apk". */
    static boolean matchesThisBuild(String assetName) {
        boolean legacy = "legacy".equals(BuildConfig.FLAVOR);
        return legacy ? assetName.endsWith("-legacy.apk") : assetName.matches(".*-api\\d+\\.apk");
    }

    private static Release fromRelease(JSONObject rel) throws Exception {
        JSONArray assets = rel.getJSONArray("assets");
        for (int j = 0; j < assets.length(); j++) {
            JSONObject a = assets.getJSONObject(j);
            String name = a.getString("name");
            if (!matchesThisBuild(name)) continue;
            Release b = new Release();
            b.tag = rel.getString("tag_name");
            b.assetId = a.getLong("id");
            b.name = name;
            b.size = a.optLong("size");
            b.sha = a.optString("digest", "");
            String notes = rel.optString("body", "");
            Matcher m = Pattern.compile("versionCode:\\s*(\\d+)").matcher(notes);
            b.code = m.find() ? Long.parseLong(m.group(1)) : 0;
            m = Pattern.compile("(?m)^version:\\s*(\\S+)").matcher(notes);
            b.version = m.find() ? m.group(1) : b.tag;
            return b;
        }
        return null;
    }

    /**
     * Downloads the APK and checks it: size, the SHA-256 GitHub publishes, that it is this app,
     * and that it is signed with the same key (Android refuses an update otherwise).
     * An IOException is connection trouble (worth another try); anything else is final.
     */
    static File download(Context c, Release b, Listener l) throws Exception {
        l.line("- Downloading " + b.name + (b.size > 0 ? " (" + mb(b.size) + " MB)" : ""));
        HttpURLConnection con = open(API + "/releases/assets/" + b.assetId);
        con.setRequestProperty("Accept", "application/octet-stream");
        con.setInstanceFollowRedirects(false);
        int code = con.getResponseCode();
        if (code == 301 || code == 302 || code == 307) {
            String loc = con.getHeaderField("Location");
            con.disconnect();
            con = (HttpURLConnection) new URL(loc).openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(60000);
            code = con.getResponseCode();
        }
        if (code != 200) throw new Exception("download failed: HTTP " + code);
        long total = b.size > 0 ? b.size : con.getContentLengthLong();
        File apk = new File(c.getCacheDir(), "update.apk");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long have = 0, told = 0;
        try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                md.update(buf, 0, n);
                have += n;
                long now = SystemClock.uptimeMillis();
                if (now - told >= 100) {
                    told = now;
                    l.bytes(have, total);
                }
            }
        } finally {
            con.disconnect();
        }
        l.bytes(have, total);
        if (total > 0 && have != total) {
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            throw new IOException("the download stopped early (" + have + " of " + total + " bytes)");
        }

        String want = b.sha == null ? "" : b.sha.replaceFirst("^sha256:", "").toLowerCase(Locale.ROOT);
        StringBuilder hex = new StringBuilder();
        for (byte x : md.digest()) hex.append(String.format("%02x", x & 0xff));
        if (want.length() == 64) {
            if (!want.contentEquals(hex)) {
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
                throw new Exception("the download does not match GitHub's checksum");
            }
            l.line("- SHA-256 matches GitHub");
        }

        PackageManager pm = c.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
        PackageInfo got = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (got == null || !c.getPackageName().equals(got.packageName)) {
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            throw new Exception("the file is not DownRoute");
        }
        PackageInfo mine = pm.getPackageInfo(c.getPackageName(), flags);
        if (!Arrays.equals(signers(got), signers(mine))) {
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            throw new Exception("this build is signed with a different key, so Android would refuse it "
                    + "as an update. Install it by hand after uninstalling DownRoute");
        }
        l.line("- Checked: DownRoute " + got.versionName);
        return apk;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo pi) {
        if (Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) {
            return pi.signingInfo.getApkContentsSigners();
        }
        return pi.signatures;
    }

    /**
     * Installs with root in a detached script (installing replaces this app and ends its
     * process), then opens the app again. Returns su's result.
     */
    static RootShell.Result install(Context c, File apk) {
        File done = resultFile(c);
        //noinspection ResultOfMethodCallIgnored
        done.delete();
        String tmp = "/data/local/tmp/downroute-update.apk";
        String q = RootShell.quote(apk.getAbsolutePath());
        String r = RootShell.quote(done.getAbsolutePath());
        String script = "cp " + q + " " + tmp + " && chmod 644 " + tmp
                + " && out=$(pm install -r " + tmp + " 2>&1); s=$?; rm -f " + tmp
                + "; if [ \"$s\" = 0 ]; then echo ok > " + r + "; else echo \"$out\" > " + r + "; fi"
                + "; am start -n " + c.getPackageName() + "/.app.MainActivity --ez updated true >/dev/null 2>&1";
        return RootShell.startDetached(script);
    }

    /** What the last install reported: "ok", pm's message, or null when there was none. */
    static String lastResult(Context c) {
        File f = resultFile(c);
        if (!f.isFile()) return null;
        try (InputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8").trim();
        } catch (IOException e) {
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static File resultFile(Context c) {
        return new File(c.getCacheDir(), "update.result");
    }

    static String mb(long bytes) {
        return String.valueOf(Math.round(bytes / 1024f / 1024f * 10) / 10f);
    }

    private static String get(String url) throws Exception {
        HttpURLConnection con = open(url);
        try {
            int code = con.getResponseCode();
            if (code != 200) throw new Exception("GitHub answered HTTP " + code);
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toString("UTF-8");
            }
        } finally {
            con.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(30000);
        con.setRequestProperty("Accept", "application/vnd.github+json");
        con.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        con.setRequestProperty("User-Agent", "DownRoute/" + BuildConfig.VERSION_NAME);
        return con;
    }

    private Updater() {
    }
}
