package io.github.najip.downroute.hook;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/** Helpers for acting inside the hooked app: its context, its foreground activity, its UI thread. */
public final class Proc {
    private Proc() {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<Activity> top = new WeakReference<>(null);

    static void setTop(Activity a) {
        top = new WeakReference<>(a);
    }

    /** The activity the user is looking at, or null. */
    public static Activity activity() {
        Activity a = top.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) return null;
        return a;
    }

    public static Application app() {
        try {
            return (Application) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Activity if there is one (keeps the downloader's sheet on top of the browser), else the app. */
    public static Context context() {
        Activity a = activity();
        return a != null ? a : app();
    }

    public static void ui(Runnable r) {
        MAIN.post(r);
    }

    public static void toast(String text) {
        ui(() -> {
            Context c = app();
            if (c != null) Toast.makeText(c, text, Toast.LENGTH_SHORT).show();
        });
    }

    /**
     * "Send or keep?" dialog shown inside the browser. Built from framework widgets only: the
     * module's own resources and themes are not available in the browser's process.
     */
    public static void ask(Activity a, String title, String message, String yes, Runnable onYes,
            Runnable onNo) {
        boolean night = (a.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int theme = night ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        final boolean[] answered = {false};
        new AlertDialog.Builder(a, theme)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(yes, (d, w) -> {
                    answered[0] = true;
                    onYes.run();
                })
                .setNegativeButton("Keep in browser", (d, w) -> {
                    answered[0] = true;
                    onNo.run();
                })
                .setOnDismissListener(d -> {
                    // Back button or a tap outside counts as "keep".
                    if (!answered[0]) onNo.run();
                })
                .show();
    }
}
