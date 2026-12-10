package io.github.najip.downroute.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** Everything an engine learned about one download before it is routed. */
public final class DownloadRequest {
    public String url;
    /** Final file name if the browser already knows it, else null. */
    public String fileName;
    public String mimeType;
    /** Extension implied by the MIME type ("mp4" for video/mp4), or null. */
    public String mimeExtension;
    /** Size in bytes, or -1 when unknown. */
    public long size = -1;
    public String referer;
    public String userAgent;
    public String cookies;
    public boolean incognito;
    /** Which engine caught it: "chromium", "webview" or "dm". Used in logs only. */
    public String source = "";
    /** Further request headers (name -> value) the downloader should replay. */
    public final Map<String, String> headers = new LinkedHashMap<>();
}
