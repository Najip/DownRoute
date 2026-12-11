package io.github.najip.downroute.app;

import android.content.Context;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The apps DownRoute is enabled for, for the restart actions. */
final class Scope {
    private Scope() {}

    /** Offered when the framework cannot say (legacy build) and nothing was seen before. */
    static final String[] KNOWN_BROWSERS = {
            "com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly",
            "com.android.chrome", "com.chrome.beta", "org.cromite.cromite",
            "com.kiwibrowser.browser", "com.duckduckgo.mobile.android", "mark.via.gp"};

    /**
     * The scope as the framework reports it (modern build), remembered for later; otherwise the
     * last one seen (right after an update the framework may not be connected yet); otherwise
     * the installed browsers DownRoute is usually enabled for.
     */
    static List<String> apps(Context c) {
        List<String> out = new ArrayList<>();
        List<String> scope = Backend.scope();
        if (scope != null) {
            for (String pkg : scope) {
                // No "installed" check: Android hides apps this app does not declare, and the
                // framework only lists apps that exist.
                if (pkg.equals(c.getPackageName()) || pkg.equals("system") || pkg.equals("android")) continue;
                out.add(pkg);
            }
            Local.prefs(c).edit().putString(Local.SCOPE_CACHE, String.join(",", out)).apply();
            return out;
        }
        String cached = Local.prefs(c).getString(Local.SCOPE_CACHE, "");
        if (!cached.isEmpty()) return new ArrayList<>(Arrays.asList(cached.split(",")));
        PackageManager pm = c.getPackageManager();
        for (String pkg : KNOWN_BROWSERS) {
            try {
                pm.getPackageInfo(pkg, 0);
                out.add(pkg);
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return out;
    }
}
