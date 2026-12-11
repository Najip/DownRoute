package io.github.najip.downroute.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import io.github.najip.downroute.core.Downloaders;

/**
 * Screen-less: started by the browser right after it handed a download to 1DM, so DownRoute's
 * app (which has root) can watch for the file and move it to Download. Closes at once.
 */
public class MoveActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent i = getIntent();
        final String pkg = i.getStringExtra(Downloaders.EXTRA_MOVE_PACKAGE);
        final String name = i.getStringExtra(Downloaders.EXTRA_MOVE_NAME);
        final long since = i.getLongExtra(Downloaders.EXTRA_MOVE_SINCE, System.currentTimeMillis());
        final boolean byType = i.getBooleanExtra(Downloaders.EXTRA_MOVE_BY_TYPE, false);
        final android.content.Context app = getApplicationContext();
        if (Downloaders.isOneDm(pkg) && Mover.validName(name)) {
            new Thread(() -> Mover.watch(app, pkg, name, since, byType), "DownRoute-move").start();
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
