package io.github.najip.downroute.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;

import io.github.najip.downroute.core.Downloaders;

/**
 * DownRoute was updated (by its updater or by hand): restart the apps it works in, so they load
 * the new version the next time they open. Needs root; skipped quietly without it.
 * Download managers in scope (1DM, for its folder) are left running: stopping them would cut
 * their downloads. They pick up the new version the next time they start.
 */
public class UpdateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        if (!Local.prefs(context).getBoolean(Local.RESTART_AFTER_UPDATE, true)) return;
        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                List<String> apps = new ArrayList<>();
                for (String pkg : Scope.apps(app)) {
                    if (!Downloaders.isOneDm(pkg)) apps.add(pkg);
                }
                if (!apps.isEmpty()) RootShell.forceStop(apps);
            } finally {
                pending.finish();
            }
        }, "DownRoute-restart").start();
    }
}
