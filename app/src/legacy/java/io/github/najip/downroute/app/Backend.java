package io.github.najip.downroute.app;

import android.annotation.SuppressLint;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;

import io.github.najip.downroute.core.Keys;

/**
 * Link between the settings app and the Xposed framework, legacy flavor.
 *
 * Settings live in a world-readable preference file. Android itself refuses to create one;
 * LSPosed allows it for enabled modules that declare "xposedsharedprefs" and stores the file
 * where hooked apps can read it. So: if opening the file world-readable works, the module is
 * enabled; if it throws, it is not, and the app falls back to a private file so the settings
 * screen still works.
 */
public final class Backend {
    private Backend() {}

    public static final String API_NAME = "classic Xposed API";

    private static volatile boolean active;

    public static void init(Application app) {
        prefs(app);
    }

    public static void addListener(Runnable r) {
    }

    public static void removeListener(Runnable r) {
    }

    @SuppressLint("WorldReadableFiles")
    @SuppressWarnings("deprecation")
    public static SharedPreferences prefs(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(Keys.GROUP, Context.MODE_WORLD_READABLE);
            active = true;
            return p;
        } catch (SecurityException e) {
            active = false;
            return c.getSharedPreferences(Keys.GROUP, Context.MODE_PRIVATE);
        }
    }

    /** Nothing to copy: hooked apps read the file directly. */
    public static void sync(Context c) {
    }

    public static boolean isActive() {
        return active;
    }

    public static String framework() {
        return null;
    }

    public static List<String> scope() {
        return null;
    }

    /** The classic API cannot change the scope: tick apps in LSPosed instead. */
    public static boolean requestScope(List<String> packages, java.util.function.Consumer<String> done) {
        return false;
    }
}
