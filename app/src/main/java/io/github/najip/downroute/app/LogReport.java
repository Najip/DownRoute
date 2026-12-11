package io.github.najip.downroute.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.najip.downroute.BuildConfig;
import io.github.najip.downroute.core.Downloaders;
import io.github.najip.downroute.core.Settings;

/**
 * The Logs section's report, after HyperLumen's diagnostics: a header (versions, framework,
 * device, settings), then what DownRoute did in each scoped browser, then the 1DM moves.
 *
 * Each browser keeps its own log in its cache folder (see hook/EventLog); those folders are
 * private to the browser, so they are read with root. Off the UI thread.
 */
final class LogReport {
    private LogReport() {}

    static final class Result {
        String text = "";
        int lines, errors;
        boolean rooted;
        List<String> apps = new ArrayList<>();
    }

    private static String path(String pkg) {
        return "/data/user/0/" + pkg + "/cache/downroute/events.log";
    }

    static Result collect(Context c, SharedPreferences prefs) {
        Result r = new Result();
        r.apps = Scope.apps(c);
        StringBuilder sb = new StringBuilder();
        sb.append("downroute: ").append(BuildConfig.VERSION_NAME).append(" (build ")
                .append(Updater.installedCode(c)).append(", ").append(Backend.API_NAME).append(")\n");
        String fw = Backend.framework();
        sb.append("framework: ").append(fw != null ? fw : Backend.isActive() ? "active" : "not active").append('\n');
        sb.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", android ").append(Build.VERSION.RELEASE).append(" / sdk ").append(Build.VERSION.SDK_INT).append('\n');
        Settings s = Settings.from(prefs);
        sb.append("settings: routing ").append(s.enabled ? "on" : "off")
                .append(", manager ").append(s.downloader.isEmpty() ? "automatic" : Downloaders.label(s.downloader))
                .append(", ").append(s.allFiles ? "all files" : s.extensions.size() + " file types")
                .append(s.minSizeBytes > 0 ? ", min " + (s.minSizeBytes >> 20) + " MB" : "")
                .append(", login ").append(s.sendHeaders ? "sent" : "not sent")
                .append(s.saveToDownload ? (s.saveByType ? ", save to Download by type" : ", save to Download") : "")
                .append(s.ask ? ", ask" : "")
                .append(", logging ").append(s.logging ? "on" : "errors only").append('\n');

        StringBuilder cmd = new StringBuilder();
        for (String pkg : r.apps) {
            cmd.append("echo '@@ ").append(pkg).append("'; cat ").append(RootShell.quote(path(pkg)))
                    .append(" 2>/dev/null | tail -n 400\n");
        }
        String out = r.apps.isEmpty() ? "" : RootShell.output(cmd.toString());
        r.rooted = out != null;
        if (r.apps.isEmpty()) {
            sb.append("\nNo browser in scope yet.\n");
        } else if (out == null) {
            sb.append("\nThe browsers' logs need root. Allow DownRoute in your root manager.\n");
        } else {
            String current = null;
            StringBuilder block = new StringBuilder();
            for (String line : (out + "\n@@ end").split("\n")) {
                if (line.startsWith("@@ ")) {
                    if (current != null) {
                        sb.append("\n== ").append(current).append('\n')
                                .append(block.length() == 0 ? "(nothing yet: open it once after enabling DownRoute)\n" : block);
                    }
                    current = line.substring(3).trim();
                    block.setLength(0);
                    continue;
                }
                if (line.isEmpty()) continue;
                block.append(line).append('\n');
                r.lines++;
                if (line.contains(" ERROR ")) r.errors++;
            }
        }
        File moves = new File(c.getFilesDir(), Mover.LOG);
        if (moves.isFile()) {
            try {
                List<String> lines = Files.readAllLines(moves.toPath(), StandardCharsets.UTF_8);
                sb.append("\n== 1DM moves\n");
                for (String l : lines.subList(Math.max(0, lines.size() - 100), lines.size())) {
                    sb.append(l).append('\n');
                    r.lines++;
                }
            } catch (IOException ignored) {
            }
        }
        r.text = sb.toString();
        return r;
    }

    /**
     * The report as shared (copied or saved): each scoped app's package name is replaced by
     * <APP1>, <APP2>..., so a shared log does not say which browsers are used.
     */
    static String forSharing(Result r) {
        String t = r.text;
        for (int i = 0; i < r.apps.size(); i++) t = t.replace(r.apps.get(i), "<APP" + (i + 1) + ">");
        return t;
    }

    /** Empties the browsers' logs (root) and the 1DM move log. */
    static void clear(Context c) {
        StringBuilder cmd = new StringBuilder();
        for (String pkg : Scope.apps(c)) cmd.append("rm -f ").append(RootShell.quote(path(pkg))).append('\n');
        if (cmd.length() > 0) RootShell.output(cmd.toString());
        //noinspection ResultOfMethodCallIgnored
        new File(c.getFilesDir(), Mover.LOG).delete();
    }

    /** Saves to Download/DownRoute-log-<time>.txt. Returns the name, or throws. */
    static String save(Context c, String text) throws IOException {
        String name = "DownRoute-log-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".txt";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IOException("no file");
            try (OutputStream out = c.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("no file");
                out.write(bytes);
            }
        } else {
            // Android 8 and 9: written with root, as the app has no storage permission.
            File tmp = new File(c.getCacheDir(), name);
            Files.write(tmp.toPath(), bytes);
            String done = RootShell.output("cp " + RootShell.quote(tmp.getAbsolutePath()) + " "
                    + RootShell.quote(Downloaders.downloadDir() + "/" + name) + " && echo ok");
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            if (done == null || !done.contains("ok")) throw new IOException("needs root on this Android version");
        }
        return name;
    }
}
