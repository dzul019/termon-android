package com.ilmi.termon.core;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Point;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;
import android.view.WindowManager;
import com.ilmi.termon.Logger;
import com.ilmi.termon.utils.Lang;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

final class ShizukuDisplayAndProcessOps {
    private ShizukuDisplayAndProcessOps() {}

    public static String getResolutionPresetLabel(Context ctx) {
        int lvl = ShizukuBridge.getResolutionPresetLevel(ctx);
        return lvl == 0 ? Lang.t(ctx, "Default", "Bawaan") : ShizukuBridge.RES_LABELS[lvl];
    }

    public static String cyclePerAppResolutionPreset(Context ctx, String targetPkg) {
        if (ctx == null) return Lang.t("Context unavailable", "Konteks tidak tersedia");
        boolean priv = RootHandler.isRooted() || ShizukuBridge.isReady();
        if (!priv) return Lang.t(ctx, "Requires Root or Shizuku", "Butuh Root atau Shizuku");
        SharedPreferences sp = ctx.getSharedPreferences(ShizukuBridge.PREFS_SIDEBAR, Context.MODE_PRIVATE);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            boolean cur = sp.getBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, false);
            return applySafeResolutionDownscale(ctx, !cur);
        }
        int curLvl = ShizukuBridge.getResolutionPresetLevel(ctx);
        int nextLvl = (curLvl + 1) % ShizukuBridge.RES_SCALES.length;
        String prevPkg = sp.getString(ShizukuBridge.KEY_RES_TARGET_PKG, "");
        boolean fgIsGame = targetPkg != null && targetPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, targetPkg);
        boolean prevIsGame = prevPkg != null && prevPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, prevPkg);
        String safeTarget = fgIsGame ? targetPkg : (prevIsGame ? prevPkg : "");
        if (nextLvl == 0) {
            boolean ok = true;
            if (prevIsGame) ok = ShizukuBridge.applyGameDownscale(prevPkg, 1.0f) && ok;
            if (fgIsGame && !targetPkg.equals(prevPkg)) ok = ShizukuBridge.applyGameDownscale(targetPkg, 1.0f) && ok;
            if (!ok) {
                return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
            }
            sp.edit()
                .putInt(ShizukuBridge.KEY_RES_PRESET, 0)
                .putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, false)
                .putBoolean(ShizukuBridge.KEY_PENDING_DISP_RESTORE, false)
                .remove(ShizukuBridge.KEY_RES_TARGET_PKG)
                .apply();
            return "";
        }
        if (safeTarget.isEmpty()) {
            return Lang.t(ctx, "Open a game first to change resolution", "Buka game dulu untuk ubah resolusi");
        }
        float scale = ShizukuBridge.RES_SCALES[nextLvl];
        if (ShizukuBridge.applyGameDownscale(safeTarget, scale)) {
            sp.edit()
                .putInt(ShizukuBridge.KEY_RES_PRESET, nextLvl)
                .putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, true)
                .putString(ShizukuBridge.KEY_RES_TARGET_PKG, safeTarget)
                .apply();
            return "";
        }
        return Lang.t(ctx, "Failed to apply resolution ", "Gagal menerapkan resolusi ") + (nextLvl == 0 ? Lang.t(ctx, "Default", "Bawaan") : ShizukuBridge.RES_LABELS[nextLvl]);
    }

    public static String applySafeResolutionDownscale(Context ctx, boolean enable) {
        if (ctx == null) return Lang.t("Context unavailable", "Konteks tidak tersedia");
        boolean priv = RootHandler.isRooted() || ShizukuBridge.isReady();
        if (!priv) return Lang.t(ctx, "Requires Root or Shizuku", "Butuh Root atau Shizuku");
        SharedPreferences sp = ctx.getSharedPreferences(ShizukuBridge.PREFS_SIDEBAR, Context.MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            String fgPkg = GameDetector.getForegroundPackage(ctx);
            String savedPkg = sp.getString(ShizukuBridge.KEY_RES_TARGET_PKG, "");
            boolean fgIsGame = fgPkg != null && fgPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, fgPkg);
            boolean savedIsGame = savedPkg != null && savedPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, savedPkg);
            if (!enable && savedIsGame) {
                boolean gameOk = ShizukuBridge.applyGameDownscale(savedPkg, 1.0f);
                boolean ok = ShizukuBridge.runPriv(ShizukuBridge.buildSafeKillDispWatchdogCmd(ShizukuBridge.resolveDispWatchdogPidPath(ctx)) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true") && gameOk;
                if (!ok) {
                    return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
                }
                sp.edit()
                    .putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, false)
                    .putInt(ShizukuBridge.KEY_RES_PRESET, 0)
                    .putBoolean(ShizukuBridge.KEY_PENDING_DISP_RESTORE, false)
                    .remove(ShizukuBridge.KEY_RES_TARGET_PKG)
                    .apply();
                return Lang.t(ctx, "Game resolution reset to default", "Resolusi game kembali bawaan");
            }
            if (enable && (fgIsGame || savedIsGame)) {
                String target = fgIsGame ? fgPkg : savedPkg;
                if (ShizukuBridge.applyGameDownscale(target, 0.75f)) {
                    sp.edit().putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, true).putInt(ShizukuBridge.KEY_RES_PRESET, 1).putString(ShizukuBridge.KEY_RES_TARGET_PKG, target).apply();
                    return Lang.t(ctx, "Safe 0.75x Game Downscale", "Downscale Game 0.75x Aman");
                }
            }
        }
        if (!enable) {
            boolean ok = ShizukuBridge.runPriv(ShizukuBridge.buildSafeKillDispWatchdogCmd(ShizukuBridge.resolveDispWatchdogPidPath(ctx)) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true");
            if (!ok) {
                return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
            }
            sp.edit()
                .putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, false)
                .putInt(ShizukuBridge.KEY_RES_PRESET, 0)
                .putBoolean(ShizukuBridge.KEY_PENDING_DISP_RESTORE, false)
                .remove(ShizukuBridge.KEY_RES_TARGET_PKG)
                .apply();
            return Lang.t(ctx, "Resolution reset to default", "Resolusi kembali bawaan");
        }
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            Point p = new Point();
            if (wm != null) wm.getDefaultDisplay().getRealSize(p);
            int w = p.x > 0 ? p.x : ctx.getResources().getDisplayMetrics().widthPixels;
            int h = p.y > 0 ? p.y : ctx.getResources().getDisplayMetrics().heightPixels;
            int shortSide = Math.min(w, h);
            int longSide = Math.max(w, h);
            if (shortSide <= 800) {
                return Lang.t(ctx, "Screen is already <=720p (safe limit)", "Layar sudah <=720p (batas aman)");
            }
            int targetShort = shortSide >= 1350 ? 1080 : 720;
            int targetLong = Math.round((longSide * (float) targetShort) / (float) shortSide);
            if ((targetLong & 1) == 1) targetLong++;
            int curDpi = ctx.getResources().getDisplayMetrics().densityDpi;
            int targetDpi = Math.max(160, Math.round(curDpi * ((float) targetShort / (float) shortSide)));
            String sizeArg = targetShort + "x" + targetLong;
            String pidPath = ShizukuBridge.resolveDispWatchdogPidPath(ctx);
            boolean prevDownscaled = sp.getBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, false);
            sp.edit().putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, true).commit();
            if (ShizukuBridge.runPriv("wm size " + sizeArg + " 2>/dev/null && wm density " + targetDpi + " 2>/dev/null")) {
                String wdCmd = ShizukuBridge.buildLaunchDispWatchdogCmd(pidPath);
                if (RootHandler.isRooted()) com.ilmi.termon.RootShell.cmd(wdCmd);
                else ShizukuBridge.runPriv(wdCmd);
                return targetShort + Lang.t(ctx, "p Safe", "p Aman");
            }
            sp.edit().putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, prevDownscaled).commit();
        } catch (Throwable e) {
            Logger.add("[Shizuku] Safe downscale error: " + e.getMessage());
        }
        return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
    }

    public static void resetResolution(Context ctx) {
        if (ctx == null) return;
        ShizukuBridge.lastAppCtx = ctx.getApplicationContext();
        if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) return;
        boolean ok = ShizukuBridge.runPriv(ShizukuBridge.buildSafeKillDispWatchdogCmd(ShizukuBridge.resolveDispWatchdogPidPath(ctx)) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true");
        if (ok) {
            ctx.getSharedPreferences(ShizukuBridge.PREFS_SIDEBAR, Context.MODE_PRIVATE).edit()
                .putBoolean(ShizukuBridge.KEY_RES_DOWNSCALED, false)
                .putInt(ShizukuBridge.KEY_RES_PRESET, 0)
                .putBoolean(ShizukuBridge.KEY_PENDING_DISP_RESTORE, false)
                .remove(ShizukuBridge.KEY_RES_TARGET_PKG)
                .apply();
        }
    }

    public static boolean applyBackgroundFreezeAndAntiStutter(Context ctx, boolean enable, String activeGamePkg) {
        if (ctx == null) return false;
        if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) return false;
        String bgFrozenPath = ShizukuBridge.resolveBgFrozenPkgsPath();
        String qBgFrozen = "'" + bgFrozenPath.replace("'", "'\\''") + "'";
        StringBuilder cmd = new StringBuilder();
        java.util.List<String> frozenPkgs = new java.util.ArrayList<>();
        if (enable) {
            cmd.append("device_config put activity_manager_native_boot use_freezer true 2>/dev/null; ")
               .append("settings put global disable_window_blurs 1 2>/dev/null; ");
        } else {
            cmd.append(ShizukuBridge.buildSafeKillBgWatchdogCmd())
               .append("rm -f ").append(qBgFrozen).append(" 2>/dev/null; ")
               .append("settings put global disable_window_blurs 0 2>/dev/null; ");
        }
        Set<String> whitelist = buildSafeWhitelist(ctx, activeGamePkg);
        PackageManager pm = ctx.getPackageManager();
        try {
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            int count = 0;
            for (ApplicationInfo ai : apps) {
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                String pkg = ai.packageName;
                if (pkg == null || whitelist.contains(pkg) || !pkg.matches("^[a-zA-Z0-9._]+$")) continue;
                if (enable) {
                    cmd.append("am set-standby-bucket ").append(pkg).append(" restricted 2>/dev/null; ");
                    frozenPkgs.add(pkg);
                } else {
                    cmd.append("am set-standby-bucket ").append(pkg).append(" active 2>/dev/null; ");
                }
                count++;
                if (count >= 80) break;
            }
        } catch (Throwable ignored) {}
        cmd.append("true");
        boolean ok = ShizukuBridge.runPriv(cmd.toString());
        if (ok) {
            ctx.getSharedPreferences(ShizukuBridge.PREFS_SIDEBAR, Context.MODE_PRIVATE).edit().putBoolean(ShizukuBridge.KEY_BG_FROZEN, enable).apply();
            if (enable) {
                String mkdirPrefix = bgFrozenPath.startsWith(ShizukuBridge.DISP_WD_DIR + "/")
                    ? "mkdir -p -m 700 '" + ShizukuBridge.DISP_WD_DIR + "' 2>/dev/null; "
                    : "";
                StringBuilder wdCmd = new StringBuilder();
                wdCmd.append("(umask 077; ").append(mkdirPrefix)
                     .append("if [ ! -L ").append(qBgFrozen).append(" ]; then : > ").append(qBgFrozen);
                for (String fp : frozenPkgs) {
                    wdCmd.append("; echo '").append(fp).append("' >> ").append(qBgFrozen);
                }
                wdCmd.append("; fi) 2>/dev/null; ");
                wdCmd.append(ShizukuBridge.buildLaunchBgWatchdogCmd());
                ShizukuBridge.runPriv(wdCmd.toString());
            }
        }
        return ok;
    }

    static Set<String> buildSafeWhitelist(Context ctx, String activeGamePkg) {
        Set<String> wl = new HashSet<>();
        wl.add(ctx.getPackageName());
        wl.add("moe.shizuku.privileged.api");
        wl.add("com.whatsapp");
        wl.add("com.whatsapp.w4b");
        wl.add("org.telegram.messenger");
        wl.add("com.discord");
        wl.add("com.termux");
        if (activeGamePkg != null && !activeGamePkg.isEmpty()) wl.add(activeGamePkg);
        try {
            String ime = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && ime.contains("/")) wl.add(ime.substring(0, ime.indexOf('/')));
        } catch (Throwable ignored) {}
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = ctx.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                wl.add(ri.activityInfo.packageName);
            }
        } catch (Throwable ignored) {}
        return wl;
    }

    public static boolean whitelistBatteryAndBackground(Context ctx) {
        if (ctx == null) return false;
        String pkg = ctx.getPackageName();
        String shzPkg = "moe.shizuku.privileged.api";
        String cmd = "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
            + "dumpsys deviceidle whitelist +" + shzPkg + " 2>/dev/null; "
            + "am set-standby-bucket " + pkg + " active 2>/dev/null; "
            + "appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
            + "appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
            + "appops set " + pkg + " WAKE_LOCK allow 2>/dev/null; "
            + "appops set " + pkg + " AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore 2>/dev/null; "
            + "appops set " + shzPkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
            + "appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null; "
            + "pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
            + "appops set " + pkg + " WRITE_SETTINGS allow 2>/dev/null; "
            + "appops set " + pkg + " GET_USAGE_STATS allow 2>/dev/null; "
            + "device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null; true";
        return ShizukuBridge.runPriv(cmd);
    }

    public static boolean reviveAccessibility(Context ctx) {
        if (ctx == null) return false;
        String svc = ctx.getPackageName() + "/com.ilmi.termon.service.TermonAccessibilityService";
        String cmd = "cur=$(settings get secure enabled_accessibility_services 2>/dev/null); "
            + "case \"$cur\" in *\"" + svc + "\"* ) ;; ''|null) settings put secure enabled_accessibility_services \"" + svc + "\" ;; "
            + "*) settings put secure enabled_accessibility_services \"$cur:" + svc + "\" ;; esac; "
            + "settings put secure accessibility_enabled 1 2>/dev/null; true";
        return ShizukuBridge.runPriv(cmd);
    }
}
