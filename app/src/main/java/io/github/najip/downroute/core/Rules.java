package io.github.najip.downroute.core;

/**
 * Decides whether a download leaves the browser. Pure Java (no Android classes) so the logic is
 * covered by plain unit tests.
 */
public final class Rules {
    private Rules() {}

    public enum Verdict {
        /** Hand it to the downloader. */
        FORWARD,
        /** Leave it in the browser. */
        KEEP,
        /** Not enough information yet (file name still unknown); ask again on the next update. */
        WAIT
    }

    public static final class Decision {
        public final Verdict verdict;
        public final String reason;

        Decision(Verdict verdict, String reason) {
            this.verdict = verdict;
            this.reason = reason;
        }
    }

    /**
     * @param mayWait true when the caller can come back later with a file name (Chromium reports
     *                a download before it has picked the name). When false the answer is final.
     */
    public static Decision decide(Settings s, DownloadRequest r, boolean mayWait) {
        if (!s.enabled) return keep("routing is switched off");
        if (!Urls.isHttp(r.url)) return keep("not an http(s) link (blob:, data:, file: stay in the browser)");
        if (r.incognito && !s.incognito) return keep("private tab");

        String host = Urls.host(r.url);
        String refHost = Urls.host(r.referer);
        for (String rule : s.excludedHosts) {
            if (Urls.hostMatches(host, rule)) return keep("site excluded: " + rule);
            if (Urls.hostMatches(refHost, rule)) return keep("page excluded: " + rule);
        }

        if (r.size >= 0 && r.size < s.minSizeBytes) return keep("smaller than the minimum size");

        if (s.allFiles) return forward("all downloads are routed");

        boolean hasName = r.fileName != null && !r.fileName.isEmpty();
        String ext = hasName ? Urls.extension(r.fileName) : "";
        if (!ext.isEmpty()) {
            return s.extensions.contains(ext)
                    ? forward("file type ." + ext)
                    : keep("file type ." + ext + " is not on the list");
        }

        String urlExt = Urls.pathExtension(r.url);
        if (!urlExt.isEmpty() && s.extensions.contains(urlExt)) return forward("link ends in ." + urlExt);

        // No usable name yet. The link may be something like /download?id=42 that only gets its
        // real name from the server's reply, so wait for it when the caller is able to.
        if (!hasName && mayWait) return new Decision(Verdict.WAIT, "waiting for the file name");

        String mimeExt = r.mimeExtension == null ? "" : r.mimeExtension;
        if (!mimeExt.isEmpty() && !"bin".equals(mimeExt) && s.extensions.contains(mimeExt)) {
            return forward("content type " + r.mimeType);
        }
        return keep("file type is not on the list");
    }

    private static Decision forward(String why) {
        return new Decision(Verdict.FORWARD, why);
    }

    private static Decision keep(String why) {
        return new Decision(Verdict.KEEP, why);
    }
}
