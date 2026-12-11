package io.github.najip.downroute.hook;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.najip.downroute.BuildConfig;
import io.github.najip.downroute.core.Downloaders;

/** Entry point shared by both Xposed APIs: installs every engine that fits the hooked app. */
public final class Engines {
    private Engines() {}

    private static final AtomicBoolean ONCE = new AtomicBoolean();

    /**
     * Every message also goes to DownRoute's own log (EventLog). With the Logging switch off,
     * only errors are kept, both there and in the framework's log.
     */
    private static HookApi logged(HookApi raw, Config cfg) {
        return new HookApi() {
            @Override
            public void hook(java.lang.reflect.Executable target, Body body) throws Throwable {
                raw.hook(target, body);
            }

            @Override
            public void log(String message) {
                if (!cfg.get().logging) return;
                raw.log(message);
                EventLog.add(message);
            }

            @Override
            public void log(String message, Throwable error) {
                raw.log(message, error);
                EventLog.add("ERROR " + message + ": " + error);
            }
        };
    }

    public static void install(HookApi raw, ClassLoader cl, String packageName, Config cfg) {
        if (BuildConfig.APPLICATION_ID.equals(packageName)) return;
        if (!ONCE.compareAndSet(false, true)) return;
        HookApi h = logged(raw, cfg);
        h.log("DownRoute " + BuildConfig.VERSION_NAME + " loaded in " + packageName);

        // Inside 1DM only its folder is adjusted. Its built-in browser is not routed: sending
        // a download from 1DM to 1DM would gain nothing.
        if (Downloaders.isOneDm(packageName)) {
            try {
                OneDmFolder.install(h, cl, packageName);
            } catch (Throwable t) {
                h.log("1DM folder hook failed to start", t);
            }
            return;
        }

        try {
            ChromiumEngine.install(h, cl, cfg);
        } catch (Throwable t) {
            h.log("Chromium engine failed to start", t);
        }
        try {
            ActivityTracker.install(h, cfg, cl);
        } catch (Throwable t) {
            h.log("activity tracker failed to start", t);
        }
        // The generic engines are always hooked and check at run time whether the Chromium
        // engine took over (it can come up late, see ActivityTracker). A Chromium browser never
        // calls them for normal downloads, so they cost nothing there.
        try {
            WebViewEngine.install(h, cfg);
        } catch (Throwable t) {
            h.log("WebView engine failed to start", t);
        }
        try {
            DownloadManagerEngine.install(h, cfg);
        } catch (Throwable t) {
            h.log("DownloadManager engine failed to start", t);
        }
    }
}
