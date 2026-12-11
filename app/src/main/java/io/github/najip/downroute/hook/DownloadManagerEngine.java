package io.github.najip.downroute.hook;

import android.app.DownloadManager;
import android.net.Uri;
import android.os.Build;
import android.util.Pair;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Rules;
import io.github.najip.downroute.core.Settings;

/**
 * Engine for apps that pass their downloads to Android's own DownloadManager (what most simple
 * browsers do, also for "save link" in a long-press menu, which never reaches WebView's
 * download listener).
 *
 * The request object already holds the link and the headers the app wanted to send (cookies,
 * referer, user agent), so the downloader gets the same access the system would have had.
 * DownloadManager.enqueue() must return an id at once, so there is no "ask" step here.
 */
final class DownloadManagerEngine {
    private DownloadManagerEngine() {}

    /** Ids handed back for routed requests; far outside the range the system uses. */
    private static final AtomicLong FAKE_ID = new AtomicLong(0x4452_0000_0000L);

    static void install(HookApi h, Config cfg) throws Throwable {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                // The request's fields are not public API; lift the restriction for this class.
                HiddenApiBypass.addHiddenApiExemptions("Landroid/app/DownloadManager");
            } catch (Throwable ignored) {
            }
        }
        Method enqueue = DownloadManager.class.getDeclaredMethod("enqueue",
                DownloadManager.Request.class);
        h.hook(enqueue, call -> {
            try {
                Settings s = cfg.get();
                Object[] a = call.args();
                if (s.engineDownloadManager && !ChromiumEngine.isInstalled()
                        && a.length == 1 && a[0] != null) {
                    DownloadRequest r = read(a[0]);
                    Rules.Decision d = r == null ? null : Rules.decide(s, r, false);
                    if (d != null) h.log(Router.decision(r, d));
                    if (d != null && d.verdict == Rules.Verdict.FORWARD
                            && Router.sendNow(h, s, r)) {
                        return FAKE_ID.incrementAndGet();
                    }
                }
            } catch (Throwable t) {
                h.log("DownloadManager engine failed, passing the download through", t);
            }
            return call.proceed();
        });
    }

    private static DownloadRequest read(Object request) {
        Object uri = field(request, "mUri");
        if (!(uri instanceof Uri)) return null;
        DownloadRequest r = new DownloadRequest();
        r.source = "dm";
        r.url = uri.toString();
        Object mime = field(request, "mMimeType");
        if (mime instanceof String) {
            r.mimeType = (String) mime;
            r.mimeExtension = Mime.extension(r.mimeType);
        }
        Object dest = field(request, "mDestinationUri");
        if (dest instanceof Uri) {
            String last = ((Uri) dest).getLastPathSegment();
            if (last != null && last.contains(".")) r.fileName = last;
        }
        Object headers = field(request, "mRequestHeaders");
        if (headers instanceof List) {
            for (Object o : (List<?>) headers) {
                if (!(o instanceof Pair)) continue;
                Object name = ((Pair<?, ?>) o).first;
                Object value = ((Pair<?, ?>) o).second;
                if (!(name instanceof String) || !(value instanceof String)) continue;
                switch (((String) name).toLowerCase(Locale.ROOT)) {
                    case "cookie":
                        r.cookies = (String) value;
                        break;
                    case "referer":
                        r.referer = (String) value;
                        break;
                    case "user-agent":
                        r.userAgent = (String) value;
                        break;
                    default:
                        r.headers.put((String) name, (String) value);
                }
            }
        }
        return r;
    }

    private static Object field(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (Throwable t) {
            return null;
        }
    }
}
