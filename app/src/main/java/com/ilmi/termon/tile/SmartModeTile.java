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
import com.ilmi.termon.agent.AgentBrain;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.GPUManager;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.utils.Lang;

public class SmartModeTile extends TileService {

    private boolean hasKernelOrShellPrivilege() {
        return RootHandler.isRooted() || ShizukuBridge.isReady();
    }

    private void applyVisual(boolean active) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(active ? "Smart: ON" : "Smart: OFF");
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_smart));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!active) {
                tile.setSubtitle(Lang.t(this, "Manual", "Manual"));
            } else if (hasKernelOrShellPrivilege()) {
                tile.setSubtitle(Lang.t(this, "Adaptive Active", "Adaptif Aktif"));
            } else {
                tile.setSubtitle(Lang.t(this, "Adaptive (Basic)", "Adaptif (Dasar)"));
            }
        }
        tile.updateTile();
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        applyVisual(ProfileState.isSmartModeEnabled(this));
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        applyVisual(ProfileState.isSmartModeEnabled(this));
    }

    @Override
    public void onClick() {
        final Context app = getApplicationContext();
        final boolean enable = !ProfileState.isSmartModeEnabled(app);
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            if (!RootHandler.isRooted()) {
                RootHandler.init(app);
            }
            final boolean privileged = RootHandler.isRooted() || ShizukuBridge.isReady();
            if (enable && ProfileState.getMode(app) == ProfileState.MODE_COOL) {
                ProfileState.setMode(app, ProfileState.MODE_BALANCED);
            }
            ProfileState.setSmartModeEnabled(app, enable);
            try {
                AgentBrain.setEnabled(enable);
                if (RootHandler.isRooted() && enable && ProfileState.getMode(app) == ProfileState.MODE_BALANCED) {
                    GovernorEngine.balanced();
                    GPUManager.balanced();
                }
            } catch (Throwable ignored) {}
            main.post(() -> applyVisual(enable));
            ProfileState.syncAllSurfacesExcept(app, SmartModeTile.class);
        }).start();
    }
}
