package io.github.najip.downroute.core;

/** Preference names shared by the settings app and the code running inside the browser. */
public final class Keys {
    private Keys() {}

    /** Name of the preference file / remote preference group. */
    public static final String GROUP = "config";

    public static final String ENABLED = "enabled";
    /** Package name of the chosen downloader; empty means "first installed from the known list". */
    public static final String DOWNLOADER = "downloader";
    public static final String ALL_FILES = "all_files";
    public static final String EXTENSIONS = "extensions";
    public static final String MIN_SIZE_MB = "min_size_mb";
    public static final String EXCLUDED_HOSTS = "excluded_hosts";
    public static final String ASK = "ask";
    public static final String INCOGNITO = "incognito";
    public static final String SEND_HEADERS = "send_headers";
    public static final String TOAST = "toast";
    /** Downloads land in /sdcard/Download instead of the downloader's own (per-type) folders. */
    public static final String SAVE_TO_DOWNLOAD = "save_to_download";
    /** With SAVE_TO_DOWNLOAD: keep the type folders (Download/Compressed...) instead of Download only. */
    public static final String SAVE_BY_TYPE = "save_by_type";
    /** Logging switch: on, the browsers note what happens to each download; off, only errors. */
    public static final String LOGGING = "logging";
    /** Custom User-Agent for the downloader; empty = the browser's own. */
    public static final String USER_AGENT = "user_agent";
    public static final String ENGINE_WEBVIEW = "engine_webview";
    public static final String ENGINE_DM = "engine_dm";

    /** Default list, in the spirit of IDM's "automatically start downloading these file types". */
    public static final String DEFAULT_EXTENSIONS =
            "zip rar 7z tar gz tgz bz2 xz zst iso img bin "
                    + "apk apks apkm xapk exe msi dmg deb rpm appimage "
                    + "mp4 mkv webm avi mov m4v flv wmv ts 3gp "
                    + "mp3 flac m4a wav ogg opus aac "
                    + "pdf epub mobi cbz cbr "
                    + "ko";
}
