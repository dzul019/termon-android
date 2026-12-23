package com.ilmi.termon.config;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.service.quicksettings.TileService;
import androidx.appcompat.app.AppCompatDelegate;
import com.ilmi.termon.tile.BypassTile;
import com.ilmi.termon.tile.CoolingTile;
import com.ilmi.termon.tile.GamingTile;
import com.ilmi.termon.tile.SmartModeTile;
import com.ilmi.termon.utils.Lang;
import com.ilmi.termon.widget.ThermaldWidget;

public class ProfileState {
    private static final String PREFS = "termon_profile_state";

    public static final int MODE_COOL = 0;
    public static final int MODE_BALANCED = 1;
    public static final int MODE_TURBO = 2;

    public static final int SLOT_SMART = 0;
    public static final int SLOT_COOL = 1;
    public static final int SLOT_BALANCED = 2;
    public static final int SLOT_TURBO = 3;

    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int getMode(Context ctx) {
        if (ctx == null) return MODE_BALANCED;
        return prefs(ctx).getInt("active_mode", MODE_BALANCED);
    }

    public static void setMode(Context ctx, int mode) {
        if (ctx == null) return;
        prefs(ctx).edit().putInt("active_mode", mode).apply();
    }

    public static String getModeLabel(int mode) {
        if (mode == MODE_COOL) return Lang.t("Cooling", "Cooling");
        if (mode == MODE_TURBO) return Lang.t("Turbo", "Turbo");
        return Lang.t("Balanced", "Seimbang");
    }

    public static int getActiveModeSlot(Context ctx) {
        if (ctx == null) return SLOT_BALANCED;
        if (isSmartModeEnabled(ctx)) return SLOT_SMART;
        int m = getMode(ctx);
        if (m == MODE_COOL) return SLOT_COOL;
        if (m == MODE_TURBO) return SLOT_TURBO;
        return SLOT_BALANCED;
    }

    public static int getModeOverlayAccentColor(int slot) {
        if (slot == SLOT_SMART) return 0xFF38BDF8;
        if (slot == SLOT_COOL) return 0xFF2DD4BF;
        if (slot == SLOT_TURBO) return 0xFFF43F5E;
        return 0xFFF59E0B;
    }

    private static boolean isNightMode(Context ctx) {
        if (ctx == null) return true;
        int mask = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    public static int getModeAccentColor(Context ctx, int slot) {
        if (isNightMode(ctx)) return getModeOverlayAccentColor(slot);
        if (slot == SLOT_SMART) return 0xFF0284C7;
        if (slot == SLOT_COOL) return 0xFF0D9488;
        if (slot == SLOT_TURBO) return 0xFFDC2626;
        return 0xFFD97706;
    }

    public static int getModeInkColor(Context ctx, int slot) {
        if (isNightMode(ctx)) {
            return slot == SLOT_TURBO ? 0xFFFFFFFF : 0xFF09090B;
        }
        return slot == SLOT_BALANCED ? 0xFFFAFAFA : 0xFFFFFFFF;
    }

    public static boolean isBypassEnabled(Context ctx) {
        if (ctx == null) return false;
        return prefs(ctx).getBoolean("bypass_enabled", false);
    }

    public static void setBypassEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("bypass_enabled", enabled).apply();
    }

    public static boolean isGamingBoostEnabled(Context ctx) {
        if (ctx == null) return false;
        return prefs(ctx).getBoolean("gaming_boost", false);
    }

    public static void setGamingBoostEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("gaming_boost", enabled).apply();
    }

    public static boolean isGpuBoostEnabled(Context ctx) {
        if (ctx == null) return false;
        return prefs(ctx).getBoolean("gpu_boost", false);
    }

    public static void setGpuBoostEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("gpu_boost", enabled).apply();
    }

    public static boolean isTcpBbrEnabled(Context ctx) {
        if (ctx == null) return false;
        return prefs(ctx).getBoolean("tcp_bbr_enabled", false);
    }

    public static void setTcpBbrEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("tcp_bbr_enabled", enabled).apply();
    }

    public static boolean isAllCoresEnabled(Context ctx) {
        if (ctx == null) return false;
        return prefs(ctx).getBoolean("all_cores", false);
    }

    public static void setAllCoresEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("all_cores", enabled).apply();
    }

    public static boolean isSmartModeEnabled(Context ctx) {
        if (ctx == null) return true;
        return prefs(ctx).getBoolean("smart_mode", true);
    }

    public static void setSmartModeEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("smart_mode", enabled).apply();
        ctx.getApplicationContext().getSharedPreferences("behavior_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("smart_behavior", enabled).apply();
        try {
            com.ilmi.termon.agent.AgentBrain.setEnabled(enabled);
        } catch (Throwable ignored) {}
    }

    public static boolean isMonitorOverlayEnabled(Context ctx) {
        if (ctx == null) return false;
        return prefs(ctx).getBoolean("monitor_overlay", false);
    }

    public static void setMonitorOverlayEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        prefs(ctx).edit().putBoolean("monitor_overlay", enabled).apply();
    }

    public static int getThemeMode(Context ctx) {
        if (ctx == null) return THEME_SYSTEM;
        return prefs(ctx).getInt("theme_mode", THEME_SYSTEM);
    }

    public static void setThemeMode(Context ctx, int themeMode) {
        if (ctx == null) return;
        prefs(ctx).edit().putInt("theme_mode", themeMode).apply();
        applyTheme(themeMode);
    }

    public static void applyTheme(Context ctx) {
        applyTheme(getThemeMode(ctx));
    }

    public static void applyTheme(int themeMode) {
        if (themeMode == THEME_LIGHT) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        } else if (themeMode == THEME_DARK) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }

    public static String getThemeLabel(int themeMode) {
        if (themeMode == THEME_LIGHT) return Lang.t("Light", "Terang");
        if (themeMode == THEME_DARK) return Lang.t("Dark", "Gelap");
        return Lang.t("Follow System", "Ikuti Sistem");
    }

    public static int getThermalAlertLimit(Context ctx) {
        if (ctx == null) return 45;
        return prefs(ctx).getInt("thermal_alert_c", 45);
    }

    public static void setThermalAlertLimit(Context ctx, int celsius) {
        if (ctx == null) return;
        prefs(ctx).edit().putInt("thermal_alert_c", celsius).apply();
    }

    public static void registerListener(Context ctx, SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (ctx == null || listener == null) return;
        prefs(ctx).registerOnSharedPreferenceChangeListener(listener);
    }

    public static void unregisterListener(Context ctx, SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (ctx == null || listener == null) return;
        prefs(ctx).unregisterOnSharedPreferenceChangeListener(listener);
    }

    public static void syncAllSurfaces(Context ctx) {
        syncAllSurfacesExcept(ctx, null);
    }

    public static void syncAllSurfacesExcept(Context ctx, Class<?> skipTile) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        Class<?>[] tiles = {
            BypassTile.class,
            GamingTile.class,
            CoolingTile.class,
            SmartModeTile.class
        };
        for (Class<?> cls : tiles) {
            if (skipTile != null && skipTile.equals(cls)) continue;
            try {
                TileService.requestListeningState(app, new ComponentName(app, cls));
            } catch (Throwable ignored) {}
        }
        try {
            ThermaldWidget.requestUpdate(app);
        } catch (Throwable ignored) {}
        try {
            android.content.Intent sync = new android.content.Intent("com.ilmi.termon.ACTION_SYNC_SURFACES");
            sync.setPackage(app.getPackageName());
            app.sendBroadcast(sync);
        } catch (Throwable ignored) {}
    }

    public static synchronized boolean syncBootResetIfNeeded(Context ctx) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        SharedPreferences sp = prefs(app);
        int curBoot = -1;
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                curBoot = android.provider.Settings.Global.getInt(app.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
            }
        } catch (Throwable ignored) {}
        if (curBoot < 0) return false;
        int lastBoot = sp.getInt("last_boot_count", -1);
        if (lastBoot == -1) {
            sp.edit().putInt("last_boot_count", curBoot).apply();
            return false;
        }
        if (lastBoot == curBoot) return false;
        sp.edit()
            .putInt("last_boot_count", curBoot)
            .putInt("active_mode", MODE_BALANCED)
            .putBoolean("bypass_enabled", false)
            .putBoolean("tcp_bbr_enabled", false)
            .putBoolean("all_cores", false)
            .putBoolean("gaming_boost", false)
            .putBoolean("gpu_boost", false)
            .putBoolean("monitor_overlay", false)
            .apply();
        SharedPreferences sbSp = app.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE);
        boolean hadDisp = sbSp.getBoolean("res_downscaled", false)
            || sbSp.getBoolean("ratio43_active", false)
            || sbSp.getBoolean("pending_disp_restore", false);
        boolean hadBgFrozen = sbSp.getBoolean("bg_frozen", false)
            || sbSp.getBoolean("pending_bg_unfreeze", false);
        SharedPreferences.Editor sbEd = sbSp.edit()
            .putBoolean("res_downscaled", false)
            .putInt("res_preset_level", 0)
            .putBoolean("ratio43_active", false)
            .putInt("active_disp_mode", 0)
            .putBoolean("bg_frozen", false)
            .putBoolean("sidebar_enabled", false)
            .putBoolean("dnd_blocked", false);
        if (hadDisp) {
            sbEd.putBoolean("pending_disp_restore", true);
        }
        if (hadBgFrozen) {
            sbEd.putBoolean("pending_bg_unfreeze", true);
        }
        sbEd.apply();
        app.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("fps_stability_lock", false)
            .apply();
        app.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE)
            .edit()
            .putInt("refresh_hz", 60)
            .apply();
        syncAllSurfaces(app);
        return true;
    }
}
