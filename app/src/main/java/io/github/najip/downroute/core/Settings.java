package io.github.najip.downroute.core;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable snapshot of the user's settings.
 *
 * Both sides build it from a SharedPreferences: the settings app from its own file, the hooked
 * browser from the copy the Xposed framework hands it (remote preferences on the modern API,
 * XSharedPreferences on the legacy API).
 */
public final class Settings {
    public final boolean enabled;
    public final String downloader;
    public final boolean allFiles;
    public final Set<String> extensions;
    public final long minSizeBytes;
    public final List<String> excludedHosts;
    public final boolean ask;
    public final boolean incognito;
    public final boolean sendHeaders;
    public final boolean toast;
    public final boolean engineWebView;
    public final boolean engineDownloadManager;
    /** Custom User-Agent, or "" to send the browser's own. */
    public final String userAgent;
    /** Save to /sdcard/Download instead of the downloader's own folders. */
    public final boolean saveToDownload;
    /** With saveToDownload: Download/<type folder> (Compressed, Programs...) instead of Download. */
    public final boolean saveByType;
    /** Note every decision in the log (errors are always noted). */
    public final boolean logging;

    public Settings(boolean enabled, String downloader, boolean allFiles, Set<String> extensions,
            long minSizeBytes, List<String> excludedHosts, boolean ask, boolean incognito,
            boolean sendHeaders, boolean toast, boolean engineWebView,
            boolean engineDownloadManager, String userAgent, boolean saveToDownload,
            boolean logging) {
        this(enabled, downloader, allFiles, extensions, minSizeBytes, excludedHosts, ask, incognito,
                sendHeaders, toast, engineWebView, engineDownloadManager, userAgent, saveToDownload,
                logging, true); // type folders are the default
    }

    public Settings(boolean enabled, String downloader, boolean allFiles, Set<String> extensions,
            long minSizeBytes, List<String> excludedHosts, boolean ask, boolean incognito,
            boolean sendHeaders, boolean toast, boolean engineWebView,
            boolean engineDownloadManager, String userAgent, boolean saveToDownload,
            boolean logging, boolean saveByType) {
        this.enabled = enabled;
        this.downloader = downloader == null ? "" : downloader;
        this.allFiles = allFiles;
        this.extensions = Collections.unmodifiableSet(extensions);
        this.minSizeBytes = minSizeBytes;
        this.excludedHosts = Collections.unmodifiableList(excludedHosts);
        this.ask = ask;
        this.incognito = incognito;
        this.sendHeaders = sendHeaders;
        this.toast = toast;
        this.engineWebView = engineWebView;
        this.engineDownloadManager = engineDownloadManager;
        this.userAgent = userAgent == null ? "" : userAgent.trim();
        this.saveToDownload = saveToDownload;
        this.logging = logging;
        this.saveByType = saveByType;
    }

    public static Settings defaults() {
        return new Settings(true, "", false, parseExtensions(Keys.DEFAULT_EXTENSIONS), 0,
                new ArrayList<>(), false, false, true, true, true, true, "", false, true);
    }

    public static Settings from(SharedPreferences p) {
        if (p == null) return defaults();
        try {
            return new Settings(
                    p.getBoolean(Keys.ENABLED, true),
                    p.getString(Keys.DOWNLOADER, ""),
                    p.getBoolean(Keys.ALL_FILES, false),
                    parseExtensions(p.getString(Keys.EXTENSIONS, Keys.DEFAULT_EXTENSIONS)),
                    Math.max(0, p.getInt(Keys.MIN_SIZE_MB, 0)) * 1024L * 1024L,
                    parseHosts(p.getString(Keys.EXCLUDED_HOSTS, "")),
                    p.getBoolean(Keys.ASK, false),
                    p.getBoolean(Keys.INCOGNITO, false),
                    p.getBoolean(Keys.SEND_HEADERS, true),
                    p.getBoolean(Keys.TOAST, true),
                    p.getBoolean(Keys.ENGINE_WEBVIEW, true),
                    p.getBoolean(Keys.ENGINE_DM, true),
                    p.getString(Keys.USER_AGENT, ""),
                    p.getBoolean(Keys.SAVE_TO_DOWNLOAD, false),
                    p.getBoolean(Keys.LOGGING, true),
                    p.getBoolean(Keys.SAVE_BY_TYPE, true));
        } catch (RuntimeException e) {
            // A value of the wrong type (hand-edited file, older version): fall back, never crash
            // the browser over a setting.
            return defaults();
        }
    }

    /** "zip, .RAR  7z" -> {zip, rar, 7z}. */
    public static Set<String> parseExtensions(String raw) {
        Set<String> out = new HashSet<>();
        if (raw == null) return out;
        for (String part : raw.split("[\\s,;]+")) {
            String e = part.trim().toLowerCase(Locale.ROOT);
            while (e.startsWith(".") || e.startsWith("*")) e = e.substring(1);
            if (!e.isEmpty()) out.add(e);
        }
        return out;
    }

    /** One host per line or separated by spaces/commas; a pasted URL is reduced to its host. */
    public static List<String> parseHosts(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String part : raw.split("[\\s,;]+")) {
            String h = part.trim().toLowerCase(Locale.ROOT);
            if (h.isEmpty()) continue;
            if (h.contains("://")) {
                String host = Urls.host(h);
                if (host != null) h = host;
            }
            while (h.startsWith("*") || h.startsWith(".")) h = h.substring(1);
            int slash = h.indexOf('/');
            if (slash >= 0) h = h.substring(0, slash);
            if (!h.isEmpty() && !out.contains(h)) out.add(h);
        }
        return out;
    }
}
