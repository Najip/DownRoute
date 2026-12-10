package io.github.najip.downroute.app;

import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import io.github.najip.downroute.core.Keys;

/**
 * Quick Settings tile: one tap pauses or resumes routing, for the odd download that should stay
 * in the browser (a file behind a login, for example) without opening the settings.
 */
public class ToggleTileService extends TileService {

    @Override
    public void onStartListening() {
        show(Backend.prefs(this).getBoolean(Keys.ENABLED, true));
    }

    @Override
    public void onClick() {
        SharedPreferences p = Backend.prefs(this);
        boolean enabled = !p.getBoolean(Keys.ENABLED, true);
        p.edit().putBoolean(Keys.ENABLED, enabled).apply();
        Backend.sync(this);
        show(enabled);
    }

    private void show(boolean enabled) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(enabled ? "Routing" : "Paused");
        }
        tile.updateTile();
    }
}
