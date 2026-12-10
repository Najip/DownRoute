package io.github.najip.downroute.hook;

import android.app.Activity;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Remembers the activity in front (needed to open the downloader on top of the browser and to
 * show the ask dialog).
 *
 * It also retries the Chromium engine with each activity's class loader: Chrome proper ships its
 * browser code in a split that is loaded after the app has started, so the classes are not
 * visible yet when the module is first called.
 */
final class ActivityTracker {
    private ActivityTracker() {}

    private static final Set<ClassLoader> TRIED =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    static void install(HookApi h, Config cfg, ClassLoader appLoader) throws Throwable {
        TRIED.add(appLoader);
        Method onResume = Activity.class.getDeclaredMethod("onResume");
        h.hook(onResume, call -> {
            Object result = call.proceed();
            try {
                Activity a = (Activity) call.self();
                Proc.setTop(a);
                if (!ChromiumEngine.isInstalled()) {
                    ClassLoader cl = a.getClass().getClassLoader();
                    if (cl != null && TRIED.add(cl)) ChromiumEngine.install(h, cl, cfg);
                }
                // The one-time scan for the cookie save runs once the browser is up.
                if (ChromiumEngine.isInstalled()) ChromiumSession.warmUp(h);
            } catch (Throwable t) {
                h.log("activity tracking failed", t);
            }
            return result;
        });
    }
}
