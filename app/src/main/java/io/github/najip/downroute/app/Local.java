package io.github.najip.downroute.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Settings that only the app itself uses (root actions, updates). Kept apart from the routing
 * settings, which are shared with the browsers through the framework.
 */
final class Local {
    private Local() {}

    static final String RESTART_AFTER_UPDATE = "restart_after_update";
    static final String SCOPE_CACHE = "scope_cache";
    static final String UPDATE_CHANNEL = "update_channel";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("local", Context.MODE_PRIVATE);
    }
}
