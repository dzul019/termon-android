package com.ilmi.termon.tile;

import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;
import com.ilmi.termon.R;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.ChargingManager;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.utils.Lang;
import java.util.concurrent.atomic.AtomicBoolean;

public class BypassTile extends TileService {
    private final AtomicBoolean clickInFlight = new AtomicBoolean(false);

    private void refreshTile(boolean active) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(active ? "Bypass: ON" : "Bypass");
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_bypass));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(active ? Lang.t(this, "Active", "Aktif") : Lang.t(this, "Off", "Nonaktif"));
        }
        tile.updateTile();
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refreshTile(RootHandler.isRooted() && ProfileState.isBypassEnabled(this));
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshTile(RootHandler.isRooted() && ProfileState.isBypassEnabled(this));
    }

    @Override
    public void onClick() {
        if (!clickInFlight.compareAndSet(false, true)) return;
        final Context app = getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                final boolean prev = ProfileState.isBypassEnabled(app);
                final boolean next = !prev;
                if (!RootHandler.isRooted()) {
                    RootHandler.init(app);
                }
                if (!RootHandler.isRooted()) {
                    ProfileState.setBypassEnabled(app, false);
                    ProfileState.syncAllSurfacesExcept(app, BypassTile.class);
                    main.post(() -> {
                        refreshTile(false);
                        Toast.makeText(app, Lang.t(app, "Bypass Charging requires Root access", "Bypass Charging memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                boolean applied = false;
                try {
                    if (next) {
                        applied = ChargingManager.isBypassSupported(true) && ChargingManager.bypass(true);
                    } else {
                        ChargingManager.bypass(false);
                        applied = true;
                    }
                } catch (Throwable ignored) {
                    applied = false;
                }
                if (!applied) {
                    ProfileState.setBypassEnabled(app, false);
                    main.post(() -> {
                        refreshTile(false);
                        Toast.makeText(app, Lang.t(app, "Bypass Charging node is not supported on this device", "Node Bypass Charging tidak didukung perangkat ini"), Toast.LENGTH_SHORT).show();
                    });
                } else {
                    ProfileState.setBypassEnabled(app, next);
                    main.post(() -> refreshTile(next));
                }
                ProfileState.syncAllSurfacesExcept(app, BypassTile.class);
            } finally {
                clickInFlight.set(false);
            }
        }).start();
    }
}
