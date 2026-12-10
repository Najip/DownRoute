package io.github.najip.downroute.hook;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.najip.downroute.BuildConfig;

/** Entry point shared by both Xposed APIs: installs every engine that fits the hooked app. */
public final class Engines {
    private Engines() {}

    private static final AtomicBoolean ONCE = new AtomicBoolean();

    public static void install(HookApi h, ClassLoader cl, String packageName, Config cfg) {
        if (BuildConfig.APPLICATION_ID.equals(packageName)) return;
        if (!ONCE.compareAndSet(false, true)) return;
        h.log("DownRoute " + BuildConfig.VERSION_NAME + " loaded in " + packageName);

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
