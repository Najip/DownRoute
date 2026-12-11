package io.github.najip.downroute.hook;

import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.WebView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

import io.github.najip.downroute.core.DownloadRequest;
import io.github.najip.downroute.core.Rules;
import io.github.najip.downroute.core.Settings;

/**
 * Engine for browsers built on the system WebView (DuckDuckGo, Via, FOSS Browser and many
 * in-app browsers).
 *
 * WebView tells the app about every download through the DownloadListener the app registered,
 * BEFORE anything is fetched. The engine wraps that listener: a download that matches the rules
 * goes to the downloader and the app never hears about it; everything else is passed through
 * untouched. Because nothing was started yet there is nothing to cancel, and the cookies of the
 * page are available, so logged-in downloads work.
 */
final class WebViewEngine {
    private WebViewEngine() {}

    static void install(HookApi h, Config cfg) throws Throwable {
        Method set = WebView.class.getDeclaredMethod("setDownloadListener", DownloadListener.class);
        h.hook(set, call -> {
            Object[] a = call.args();
            if (a.length != 1 || a[0] == null || a[0] instanceof Wrapper) return call.proceed();
            WebView view = call.self() instanceof WebView ? (WebView) call.self() : null;
            return call.proceed(new Object[] {new Wrapper((DownloadListener) a[0], view, h, cfg)});
        });
    }

    private static final class Wrapper implements DownloadListener {
        private final DownloadListener original;
        private final WeakReference<WebView> view;
        private final HookApi h;
        private final Config cfg;

        Wrapper(DownloadListener original, WebView view, HookApi h, Config cfg) {
            this.original = original;
            this.view = new WeakReference<>(view);
            this.h = h;
            this.cfg = cfg;
        }

        @Override
        public void onDownloadStart(String url, String userAgent, String contentDisposition,
                String mimeType, long contentLength) {
            Runnable keep = () -> original.onDownloadStart(url, userAgent, contentDisposition,
                    mimeType, contentLength);
            try {
                Settings s = cfg.get();
                if (!s.engineWebView || ChromiumEngine.isInstalled()) {
                    keep.run();
                    return;
                }
                DownloadRequest r = new DownloadRequest();
                r.source = "webview";
                r.url = url;
                r.mimeType = mimeType;
                r.mimeExtension = Mime.extension(mimeType);
                r.size = contentLength > 0 ? contentLength : -1;
                r.userAgent = userAgent;
                if (contentDisposition != null && !contentDisposition.isEmpty()) {
                    // Only trust a name the server actually sent; otherwise let the downloader
                    // work it out instead of forcing "downloadfile.bin" on it.
                    r.fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                }
                WebView v = view.get();
                if (v != null) r.referer = v.getUrl();
                try {
                    r.cookies = CookieManager.getInstance().getCookie(url);
                } catch (Throwable ignored) {
                }
                Rules.Decision d = Rules.decide(s, r, false);
                h.log(Router.decision(r, d));
                if (d.verdict != Rules.Verdict.FORWARD) {
                    keep.run();
                    return;
                }
                Router.route(h, s, r, () -> { }, keep);
            } catch (Throwable t) {
                h.log("WebView engine failed, passing the download through", t);
                keep.run();
            }
        }
    }
}
