package com.ilmi.termon.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.AntiFpsDropEngine;
import com.ilmi.termon.core.ChargingManager;
import com.ilmi.termon.core.GPUManager;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.NetworkManager;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.utils.Lang;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ThermaldWidgetActionReceiver extends BroadcastReceiver {
    public static final String ACTION_BYPASS = "com.ilmi.termon.WIDGET_BYPASS";
    public static final String ACTION_COOLING = "com.ilmi.termon.WIDGET_COOLING";
    private static final ExecutorService ACTION_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "termon-widget-act");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        final String act = intent.getAction();
        if (!ACTION_BYPASS.equals(act) && !ACTION_COOLING.equals(act)) return;
        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        ACTION_EXEC.execute(() -> {
            try {
                if (!RootHandler.isRooted()) {
                    RootHandler.init(app);
                }
                if (ACTION_BYPASS.equals(act)) {
                    if (!RootHandler.isRooted()) {
                        ProfileState.setBypassEnabled(app, false);
                        ThermaldWidget.requestUpdate(app);
                        ProfileState.syncAllSurfaces(app);
                        return;
                    }
                    final boolean next = !ProfileState.isBypassEnabled(app);
                    if (next) {
                        boolean applied = false;
                        try {
                            applied = ChargingManager.isBypassSupported(true) && ChargingManager.bypass(true);
                        } catch (Throwable ignored) {
                            applied = false;
                        }
                        if (!applied) {
                            ProfileState.setBypassEnabled(app, false);
                            ThermaldWidget.requestUpdate(app);
                            ProfileState.syncAllSurfaces(app);
                            new Handler(Looper.getMainLooper()).post(() -> {
                                try {
                                    Toast.makeText(app, Lang.t(app, "This device does not support Bypass Charging", "Perangkat ini tidak mendukung Bypass Charging"), Toast.LENGTH_SHORT).show();
                                } catch (Throwable ignored) {}
                            });
                            return;
                        }
                        ProfileState.setBypassEnabled(app, true);
                    } else {
                        try {
                            ChargingManager.bypass(false);
                        } catch (Throwable ignored) {}
                        ProfileState.setBypassEnabled(app, false);
                    }
                    ThermaldWidget.requestUpdate(app);
                    ProfileState.syncAllSurfaces(app);
                } else if (ACTION_COOLING.equals(act)) {
                    final boolean enableCool = ProfileState.isSmartModeEnabled(app) || ProfileState.getMode(app) != ProfileState.MODE_COOL;
                    if (enableCool) {
                        ProfileState.setSmartModeEnabled(app, false);
                    }
                    ProfileState.setMode(app, enableCool ? ProfileState.MODE_COOL : ProfileState.MODE_BALANCED);
                    if (enableCool) {
                        ProfileState.setGamingBoostEnabled(app, false);
                        ProfileState.setTcpBbrEnabled(app, false);
                    }
                    ThermaldWidget.requestUpdate(app);
                    if (RootHandler.isRooted()) {
                        try {
                            if (enableCool) {
                                GovernorEngine.cool();
                                GPUManager.cool();
                                NetworkManager.idle();
                            } else {
                                GovernorEngine.balanced();
                                GPUManager.balanced();
                            }
                        } catch (Throwable ignored) {}
                    } else if (enableCool) {
                        try {
                            AntiFpsDropEngine.runQuickMemoryAndTrim(app, ShizukuBridge.isReady());
                        } catch (Throwable ignored) {}

                    }
                    ProfileState.syncAllSurfaces(app);
                }
            } catch (Throwable ignored) {
            } finally {
                try { pending.finish(); } catch (Throwable ignored) {}
            }
        });
    }
}
