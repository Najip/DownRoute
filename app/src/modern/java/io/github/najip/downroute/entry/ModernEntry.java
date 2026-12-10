package io.github.najip.downroute.entry;

import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import java.lang.reflect.Executable;

import io.github.libxposed.api.XposedModule;
import io.github.najip.downroute.core.Keys;
import io.github.najip.downroute.core.Settings;
import io.github.najip.downroute.hook.Config;
import io.github.najip.downroute.hook.Engines;
import io.github.najip.downroute.hook.HookApi;

/**
 * Entry point for the modern libxposed API (declared in META-INF/xposed/java_init.list).
 *
 * Only calls that exist since API 101 are used, so the same build runs on frameworks that
 * implement 101 as well as 102.
 */
public class ModernEntry extends XposedModule {
    private static final String TAG = "DownRoute";

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        Engines.install(new ModernHooks(), param.getClassLoader(), param.getPackageName(),
                new RemoteConfig());
    }

    private final class ModernHooks implements HookApi {
        @Override
        public void hook(Executable target, Body body) {
            ModernEntry.this.hook(target).intercept(chain -> body.run(new Call() {
                @Override
                public Object self() {
                    return chain.getThisObject();
                }

                @Override
                public Object[] args() {
                    return chain.getArgs().toArray();
                }

                @Override
                public Object proceed() throws Throwable {
                    return chain.proceed();
                }

                @Override
                public Object proceed(Object[] args) throws Throwable {
                    return chain.proceed(args);
                }
            }));
        }

        @Override
        public void log(String message) {
            ModernEntry.this.log(Log.INFO, TAG, message);
        }

        @Override
        public void log(String message, Throwable error) {
            ModernEntry.this.log(Log.WARN, TAG, message, error);
        }
    }

    /**
     * Settings come from the framework's remote preferences: the settings app writes them, the
     * framework delivers them here and calls the listener when one changes, so a change applies
     * to the next download without restarting the browser.
     */
    private final class RemoteConfig implements Config {
        private volatile Settings current = Settings.defaults();
        // Held in a field: SharedPreferences keeps listeners only weakly.
        private final SharedPreferences.OnSharedPreferenceChangeListener listener =
                (prefs, key) -> current = Settings.from(prefs);

        RemoteConfig() {
            try {
                SharedPreferences prefs = getRemotePreferences(Keys.GROUP);
                current = Settings.from(prefs);
                prefs.registerOnSharedPreferenceChangeListener(listener);
            } catch (Throwable t) {
                ModernEntry.this.log(Log.WARN, TAG,
                        "settings unavailable from the framework, using defaults", t);
            }
        }

        @Override
        public Settings get() {
            return current;
        }
    }
}
