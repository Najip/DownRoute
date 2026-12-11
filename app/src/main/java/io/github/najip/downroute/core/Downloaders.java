package io.github.najip.downroute.core;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;

import io.github.najip.downroute.BuildConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Knows how to hand a link to each download manager.
 *
 * 1DM and ADM have their own "add this download" entry points that accept a file name and
 * request headers, so those get a dedicated intent. Any other app is reached the generic way:
 * "view this link", then "share this text", restricted to that one app so no chooser appears.
 */
public final class Downloaders {
    private Downloaders() {}

    public static final String ONE_DM_PLUS = "idm.internet.download.manager.plus";
    public static final String ONE_DM = "idm.internet.download.manager";
    public static final String ONE_DM_LITE = "idm.internet.download.manager.adm.lite";
    public static final String ADM = "com.dv.adm";
    public static final String ADM_PRO = "com.dv.adm.pay";
    public static final String ADM_OLD = "com.dv.adm.old";
    public static final String FDM = "org.freedownloadmanager.fdm";
    public static final String NAVI = "com.tachibana.downloader";

    /** Known downloaders in the order "Automatic" tries them. */
    public static final Map<String, String> KNOWN = new LinkedHashMap<>();

    static {
        KNOWN.put(ONE_DM_PLUS, "1DM+");
        KNOWN.put(ONE_DM, "1DM");
        KNOWN.put(ONE_DM_LITE, "1DM Lite");
        KNOWN.put(ADM_PRO, "ADM Pro");
        KNOWN.put(ADM, "ADM");
        KNOWN.put(ADM_OLD, "ADM (classic)");
        KNOWN.put(FDM, "Free Download Manager");
        KNOWN.put(NAVI, "Download Navi");
    }

    public static String label(String pkg) {
        String l = KNOWN.get(pkg);
        return l != null ? l : pkg;
    }

    private static boolean is1dm(String pkg) {
        return pkg.equals(ONE_DM_PLUS) || pkg.equals(ONE_DM) || pkg.equals(ONE_DM_LITE);
    }

    private static boolean isAdm(String pkg) {
        return pkg.startsWith(ADM);
    }

    /**
     * Starts the downloader for this request.
     *
     * @return the package that accepted it, or null when nothing could be started (the caller
     * then leaves the download in the browser).
     */
    public static String launch(Context context, Settings s, DownloadRequest r) {
        if (!s.userAgent.isEmpty()) r.userAgent = s.userAgent;
        List<String> targets = new ArrayList<>();
        if (!s.downloader.isEmpty()) {
            targets.add(s.downloader);
        } else {
            targets.addAll(KNOWN.keySet());
        }
        for (String pkg : targets) {
            for (Intent intent : intentsFor(pkg, r, s)) {
                // From an Activity the downloader's "add download" sheet opens on top of the
                // browser and returns to it; without one a new task is the only option.
                if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(intent);
                } catch (RuntimeException ignored) {
                    // Not installed, entry point missing or not exported: try the next form/app.
                    continue;
                }
                if (s.saveToDownload && is1dm(pkg)) requestMove(context, pkg, r, s.saveByType);
                return pkg;
            }
        }
        return null;
    }

    /** /storage/emulated/0/Download on almost every phone. */
    @SuppressWarnings("deprecation")
    public static String downloadDir() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                .getAbsolutePath();
    }

    /**
     * 1DM takes no save folder from other apps (its hand-off only knows name, referrer,
     * User-Agent, cookies and headers). With 1DM in DownRoute's scope, the hook inside 1DM
     * (OneDmFolder) makes 1DM save to Download itself. Without it, 1DM saves into its own
     * per-type folders, and DownRoute's app moves the finished file to Download with root.
     * The move is always requested: the watch ends by itself when the file shows up in Download
     * directly, so it is only a fallback. The browser cannot reach
     * DownRoute's app any other way (Android hides apps from each other), but it can start one
     * of its activities, as it starts the downloader: a screen-less one that only starts the
     * watch and closes.
     */
    private static void requestMove(Context context, String pkg, DownloadRequest r, boolean byType) {
        if (r.fileName == null || r.fileName.isEmpty()) return; // nothing to look for
        Intent i = new Intent();
        i.setComponent(new ComponentName(BuildConfig.APPLICATION_ID,
                BuildConfig.APPLICATION_ID + ".app.MoveActivity"));
        i.putExtra(EXTRA_MOVE_PACKAGE, pkg);
        i.putExtra(EXTRA_MOVE_NAME, r.fileName);
        i.putExtra(EXTRA_MOVE_SINCE, System.currentTimeMillis());
        i.putExtra(EXTRA_MOVE_BY_TYPE, byType);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        try {
            context.startActivity(i);
        } catch (RuntimeException ignored) {
            // The file stays in 1DM's folder.
        }
    }

    public static final String EXTRA_MOVE_PACKAGE = "pkg";
    public static final String EXTRA_MOVE_NAME = "name";
    public static final String EXTRA_MOVE_SINCE = "since";
    public static final String EXTRA_MOVE_BY_TYPE = "by_type";

    /** Marks a 1DM hand-off from DownRoute: the folder to save into (see OneDmFolder). */
    public static final String EXTRA_FOLDER = BuildConfig.APPLICATION_ID + ".FOLDER";
    /** With EXTRA_FOLDER: true keeps 1DM's type folder (Download/Compressed), false Download only. */
    public static final String EXTRA_BY_TYPE = BuildConfig.APPLICATION_ID + ".BY_TYPE";

    /**
     * Type folder for a file, named like 1DM's own (Compressed, Programs, Videos, Music,
     * Documents, Photos, Subtitles, Torrents, Others). Used for ADM, which takes a folder with the link: its own type
     * sorting cannot be read, so the same names as 1DM's are used. For 1DM the real folder it
     * chose is kept instead (see the app's Mover).
     */
    public static String typeFolder(String ext) {
        if (ext == null || ext.isEmpty()) return "Others";
        switch (ext) {
            case "zip": case "rar": case "7z": case "tar": case "gz": case "tgz": case "bz2":
            case "xz": case "zst": case "iso": case "img": case "bin":
                return "Compressed";
            case "apk": case "apks": case "apkm": case "xapk": case "exe": case "msi": case "dmg":
            case "deb": case "rpm": case "appimage":
                return "Programs";
            case "mp4": case "mkv": case "webm": case "avi": case "mov": case "m4v": case "flv":
            case "wmv": case "ts": case "3gp":
                return "Videos";
            case "mp3": case "flac": case "m4a": case "wav": case "ogg": case "opus": case "aac":
                return "Music";
            case "pdf": case "epub": case "mobi": case "doc": case "docx": case "xls": case "xlsx":
            case "ppt": case "pptx": case "txt": case "cbz": case "cbr":
                return "Documents";
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "heic": case "bmp":
                return "Photos";
            case "srt": case "vtt": case "ass": case "ssa": case "sub":
                return "Subtitles";
            case "torrent":
                return "Torrents";
            default:
                return "Others";
        }
    }

    /** Folder ADM saves into when the override is on. */
    static String admFolder(DownloadRequest r, Settings s) {
        if (!s.saveByType) return downloadDir();
        String ext = Urls.extension(r.fileName);
        if (ext.isEmpty()) ext = Urls.pathExtension(r.url);
        if (ext.isEmpty() && r.mimeExtension != null) ext = r.mimeExtension;
        return downloadDir() + "/" + typeFolder(ext);
    }

    public static boolean isOneDm(String pkg) {
        return pkg != null && is1dm(pkg);
    }

    static List<Intent> intentsFor(String pkg, DownloadRequest r, Settings s) {
        boolean withHeaders = s.sendHeaders;
        List<Intent> out = new ArrayList<>();
        Uri uri = Uri.parse(r.url);
        boolean hasName = r.fileName != null && !r.fileName.isEmpty();

        Bundle headers = new Bundle();
        if (withHeaders) {
            for (Map.Entry<String, String> e : r.headers.entrySet()) {
                headers.putString(e.getKey(), e.getValue());
            }
        }

        if (is1dm(pkg)) {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setComponent(new ComponentName(pkg, "idm.internet.download.manager.Downloader"));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.setData(uri);
            if (hasName) i.putExtra("extra_filename", r.fileName);
            if (s.saveToDownload) {
                // Read only by DownRoute's hook inside 1DM (when 1DM is in scope); 1DM itself
                // ignores extras it does not know.
                i.putExtra(EXTRA_FOLDER, downloadDir());
                i.putExtra(EXTRA_BY_TYPE, s.saveByType);
            }
            if (notEmpty(r.referer)) i.putExtra("extra_referer", r.referer);
            if (withHeaders) {
                if (notEmpty(r.userAgent)) i.putExtra("extra_useragent", r.userAgent);
                if (notEmpty(r.cookies)) i.putExtra("extra_cookies", r.cookies);
                if (!headers.isEmpty()) i.putExtra("extra_headers", headers);
            }
            out.add(i);
        } else if (isAdm(pkg)) {
            // ADM's "add to list" entry point: "link<info>file name", headers in a bundle.
            // ADM expects every "http" inside a header value written as "h_ttp" and turns it
            // back before sending. ADM has no public documentation; this is the convention the
            // apps that work with it follow (Aniyomi and its forks).
            Bundle h = new Bundle();
            if (notEmpty(r.referer)) h.putString("Referer", admEscape(r.referer));
            if (withHeaders) {
                if (notEmpty(r.userAgent)) h.putString("User-Agent", admEscape(r.userAgent));
                if (notEmpty(r.cookies)) h.putString("Cookie", admEscape(r.cookies));
                for (Map.Entry<String, String> e : r.headers.entrySet()) {
                    h.putString(e.getKey(), admEscape(e.getValue()));
                }
            }
            Intent add = new Intent();
            add.setComponent(new ComponentName(pkg, pkg + ".AEditor"));
            add.putExtra("com.dv.get.ACTION_LIST_ADD", hasName ? r.url + "<info>" + r.fileName : r.url);
            // ADM takes the folder with the link, straight into it, no per-type sorting.
            if (s.saveToDownload) add.putExtra("com.dv.get.ACTION_LIST_PATH", admFolder(r, s));
            if (!h.isEmpty()) add.putExtra("android.media.intent.extra.HTTP_HEADERS", h);
            out.add(add);

            // Older ADM builds: the editor screen with the link as text.
            Intent edit = new Intent(Intent.ACTION_MAIN);
            edit.setComponent(new ComponentName(pkg, pkg + ".AEditor"));
            edit.putExtra(Intent.EXTRA_TEXT, r.url);
            if (hasName) edit.putExtra("com.android.extra.filename", r.fileName);
            if (s.saveToDownload) edit.putExtra("com.dv.get.ACTION_LIST_PATH", admFolder(r, s));
            if (!h.isEmpty()) edit.putExtra("android.media.intent.extra.HTTP_HEADERS", h);
            out.add(edit);
        }

        // Generic forms, also the fallback if a dedicated entry point ever goes away.
        Intent view = new Intent(Intent.ACTION_VIEW, uri);
        view.setPackage(pkg);
        out.add(view);

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, r.url);
        send.setPackage(pkg);
        out.add(send);
        return out;
    }

    static String admEscape(String value) {
        return value.replace("http", "h_ttp");
    }

    private static boolean notEmpty(String s) {
        return s != null && !s.isEmpty();
    }
}
