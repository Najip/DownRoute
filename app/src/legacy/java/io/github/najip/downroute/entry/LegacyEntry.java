package io.github.najip.downroute.entry;

import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.najip.downroute.BuildConfig;
import io.github.najip.downroute.core.Keys;
import io.github.najip.downroute.core.Settings;
import io.github.najip.downroute.hook.Config;
import io.github.najip.downroute.hook.Engines;
import io.github.najip.downroute.hook.HookApi;

/**
 * Entry point for the classic XposedBridge API (named in assets/xposed_init), for LSPosed
 * releases that do not offer the modern libxposed API yet.
 */
public class LegacyEntry implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!lp.isFirstApplication) return;
        Engines.install(new LegacyHooks(), lp.classLoader, lp.packageName, new FileConfig());
    }

    private static final class LegacyHooks implements HookApi {
        @Override
        public void hook(Executable target, Body body) {
            XposedBridge.hookMethod(target, new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                    return body.run(new Call() {
                        @Override
                        public Object self() {
                            return param.thisObject;
                        }

                        @Override
                        public Object[] args() {
                            return param.args;
                        }

                        @Override
                        public Object proceed() throws Throwable {
                            return proceed(param.args);
                        }

                        @Override
                        public Object proceed(Object[] args) throws Throwable {
                            try {
                                return XposedBridge.invokeOriginalMethod(param.method,
                                        param.thisObject, args);
                            } catch (InvocationTargetException e) {
                                // Hand the original's own exception back to the caller unchanged.
                                throw e.getCause() != null ? e.getCause() : e;
                            }
                        }
                    });
                }
            });
        }

        @Override
        public void log(String message) {
            XposedBridge.log("DownRoute: " + message);
        }

        @Override
        public void log(String message, Throwable error) {
            XposedBridge.log("DownRoute: " + message);
            XposedBridge.log(error);
        }
    }

    /**
     * Settings are read from the module's preference file, which LSPosed makes readable for
     * hooked apps (see "xposedsharedprefs" in the manifest). The file is checked for changes at
     * most once a second, so a change applies without restarting the browser.
     */
    private static final class FileConfig implements Config {
        private final XSharedPreferences prefs =
                new XSharedPreferences(BuildConfig.APPLICATION_ID, Keys.GROUP);
        private volatile Settings current = Settings.from(prefs);
        private volatile long lastCheck;

        @Override
        public Settings get() {
            long now = System.currentTimeMillis();
            if (now - lastCheck > 1000) {
                lastCheck = now;
                try {
                    if (prefs.hasFileChanged()) {
                        prefs.reload();
                        current = Settings.from(prefs);
                    }
                } catch (Throwable ignored) {
                }
            }
            return current;
        }
    }
}
