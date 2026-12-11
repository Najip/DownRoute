package io.github.najip.downroute.hook;

import android.app.Activity;
import android.content.Context;

import java.util.Locale;

import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Downloaders;
import io.github.najip.downroute.core.Settings;
import io.github.najip.downroute.core.Urls;

/** Last step shared by all engines: optionally ask, start the downloader, report what happened. */
public final class Router {
    private Router() {}

    /**
     * Routes a download that already passed the rules. Returns immediately; the outcome arrives
     * on the UI thread through exactly one of the callbacks.
     *
     * @param onSent the downloader took it; the engine now stops the browser's own download
     * @param onKept it stays in the browser (user said keep, or no downloader could be started)
     */
    public static void route(HookApi h, Settings s, DownloadRequest r, Runnable onSent,
            Runnable onKept) {
        Proc.ui(() -> {
            Runnable send = () -> {
                if (sendNow(h, s, r)) onSent.run();
                else onKept.run();
            };
            Activity a = Proc.activity();
            if (s.ask && a != null) {
                try {
                    String target = s.downloader.isEmpty() ? "downloader"
                            : Downloaders.label(s.downloader);
                    Proc.ask(a, "Send to " + target + "?", describe(r), "Send", send, onKept);
                    return;
                } catch (Throwable t) {
                    h.log("could not show the ask dialog, sending directly", t);
                }
            }
            send.run();
        });
    }

    /** Starts the downloader right now on the calling thread. */
    public static boolean sendNow(HookApi h, Settings s, DownloadRequest r) {
        Context c = Proc.context();
        String pkg = null;
        try {
            if (c != null) pkg = Downloaders.launch(c, s, r);
        } catch (Throwable t) {
            h.log("starting the downloader failed", t);
        }
        // Only the host is logged: full links can carry tokens and say what is being downloaded.
        String where = Urls.host(r.url);
        if (pkg == null) {
            h.log("no downloader could be started, kept in the browser (" + where + ")");
            Proc.toast("DownRoute: downloader not found, kept in the browser");
            return false;
        }
        h.log("sent to " + pkg + " [" + r.source + "] " + where);
        if (s.toast) Proc.toast("Sent to " + Downloaders.label(pkg));
        return true;
    }

    /** One log line per decision: site, name, size, outcome and why. Only the host of the link. */
    static String decision(DownloadRequest r, io.github.najip.downroute.core.Rules.Decision d) {
        String name = r.fileName == null || r.fileName.isEmpty() ? "(name not known yet)" : r.fileName;
        String size = r.size > 0 ? size(r.size) : "size unknown";
        String what;
        switch (d.verdict) {
            case FORWARD:
                what = "to the download manager";
                break;
            case KEEP:
                what = "stays in the browser";
                break;
            default:
                what = "waiting";
        }
        return "[" + r.source + "] " + Urls.host(r.url) + " " + name + ", " + size + ": " + what
                + " (" + d.reason + ")";
    }

    private static String describe(DownloadRequest r) {
        StringBuilder sb = new StringBuilder();
        if (r.fileName != null && !r.fileName.isEmpty()) sb.append(r.fileName).append('\n');
        String host = Urls.host(r.url);
        if (host != null) sb.append("From ").append(host);
        if (r.size > 0) sb.append(" · ").append(size(r.size));
        return sb.toString();
    }

    private static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.US, "%.1f MB", bytes / (double) (1L << 20));
        return String.format(Locale.US, "%d KB", Math.max(1, bytes >> 10));
    }
}
