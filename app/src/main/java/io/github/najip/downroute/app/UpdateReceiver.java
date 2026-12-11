package io.github.najip.downroute.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * DownRoute was updated (by its updater or by hand): restart the apps it works in, so they load
 * the new version the next time they open. Needs root; skipped quietly without it.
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
                RootShell.forceStop(Scope.apps(app));
            } finally {
                pending.finish();
            }
        }, "DownRoute-restart").start();
    }
}
