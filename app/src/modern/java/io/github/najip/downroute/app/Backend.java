package io.github.najip.downroute.app;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArraySet;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;
import io.github.najip.downroute.BuildConfig;
import io.github.najip.downroute.core.Keys;

/**
 * Link between the settings app and the Xposed framework, modern flavor.
 *
 * The app keeps its settings in an ordinary private file and mirrors them into the framework's
 * remote preferences whenever they change or the framework connects. The framework only
 * connects to modules that are enabled, so "connected" doubles as "module is active".
 */
public final class Backend {
    private Backend() {}

    public static final String API_NAME = "libxposed API " + BuildConfig.XPOSED_API;

    private static volatile XposedService service;
    private static final CopyOnWriteArraySet<Runnable> LISTENERS = new CopyOnWriteArraySet<>();

    public static void init(Application app) {
        XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
            @Override
            public void onServiceBind(XposedService s) {
                service = s;
                sync(app);
                for (Runnable r : LISTENERS) r.run();
            }

            @Override
            public void onServiceDied(XposedService s) {
                service = null;
                for (Runnable r : LISTENERS) r.run();
            }
        });
    }

    public static void addListener(Runnable r) {
        LISTENERS.add(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(Keys.GROUP, Context.MODE_PRIVATE);
    }

    /** Copies every local setting to the framework. Safe to call at any time. */
    public static void sync(Context c) {
        XposedService s = service;
        if (s == null) return;
        try {
            SharedPreferences.Editor e = s.getRemotePreferences(Keys.GROUP).edit();
            for (Map.Entry<String, ?> en : prefs(c).getAll().entrySet()) {
                Object v = en.getValue();
                if (v instanceof Boolean) e.putBoolean(en.getKey(), (Boolean) v);
                else if (v instanceof Integer) e.putInt(en.getKey(), (Integer) v);
                else if (v instanceof String) e.putString(en.getKey(), (String) v);
            }
            e.apply();
        } catch (Throwable ignored) {
            // Framework went away between the check and the call; the next bind syncs again.
        }
    }

    public static boolean isActive() {
        return service != null;
    }

    /** "LSPosed 1.10.2 · API 102", or null when not connected. */
    public static String framework() {
        XposedService s = service;
        if (s == null) return null;
        try {
            return s.getFrameworkName() + " " + s.getFrameworkVersion() + " · API "
                    + s.getApiVersion();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Packages the module is enabled for, or null when unknown. */
    public static List<String> scope() {
        XposedService s = service;
        if (s == null) return null;
        try {
            return new ArrayList<>(s.getScope());
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Asks the framework to add apps to the scope. LSPosed shows its own prompt; the answer
     * arrives on a framework thread: null when approved, else the reason it failed.
     * Returns false when the framework is not connected.
     */
    public static boolean requestScope(List<String> packages, java.util.function.Consumer<String> done) {
        XposedService s = service;
        if (s == null) return false;
        try {
            s.requestScope(packages, new XposedService.OnScopeEventListener() {
                @Override
                public void onScopeRequestApproved(List<String> approved) {
                    done.accept(null);
                }

                @Override
                public void onScopeRequestFailed(String message) {
                    done.accept(message == null ? "refused" : message);
                }
            });
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
