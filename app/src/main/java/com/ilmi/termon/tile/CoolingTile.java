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
import com.ilmi.termon.core.GPUManager;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.NetworkManager;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.utils.Lang;

public class CoolingTile extends TileService {

    private boolean hasKernelOrShellPrivilege() {
        return RootHandler.isRooted() || ShizukuBridge.isReady();
    }

    private void refreshTile(boolean active) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(active ? "Cooling: ON" : "Cooling");
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_cooling));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!active) {
                tile.setSubtitle(Lang.t(this, "Off", "Nonaktif"));
            } else if (RootHandler.isRooted()) {
                tile.setSubtitle(Lang.t(this, "Cooling Active", "Cooling Aktif"));
            } else {
                tile.setSubtitle(Lang.t(this, "Cooling (Non-Root)", "Hemat (Non-Root)"));
            }
        }
        tile.updateTile();
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refreshTile(!ProfileState.isSmartModeEnabled(this) && ProfileState.getMode(this) == ProfileState.MODE_COOL);
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshTile(!ProfileState.isSmartModeEnabled(this) && ProfileState.getMode(this) == ProfileState.MODE_COOL);
    }

    @Override
    public void onClick() {
        final Context app = getApplicationContext();
        final boolean enable = ProfileState.isSmartModeEnabled(app) || ProfileState.getMode(app) != ProfileState.MODE_COOL;
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            if (!RootHandler.isRooted()) {
                RootHandler.init(app);
            }
            final boolean privileged = RootHandler.isRooted();
            if (enable) {
                ProfileState.setSmartModeEnabled(app, false);
            }
            ProfileState.setMode(app, enable ? ProfileState.MODE_COOL : ProfileState.MODE_BALANCED);
            if (enable) {
                ProfileState.setGamingBoostEnabled(app, false);
                ProfileState.setTcpBbrEnabled(app, false);
            }
            if (privileged) {
                try {
                    if (enable) {
                        GovernorEngine.cool();
                        GPUManager.cool();
                        NetworkManager.idle();
                    } else {
                        GovernorEngine.balanced();
                        GPUManager.balanced();
                    }
                } catch (Throwable ignored) {}
            }
            main.post(() -> refreshTile(enable));
            ProfileState.syncAllSurfacesExcept(app, CoolingTile.class);
        }).start();
    }
}
