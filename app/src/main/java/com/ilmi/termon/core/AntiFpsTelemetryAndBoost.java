package com.ilmi.termon.core;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.content.Intent;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import com.ilmi.termon.security.SecurityToolkit;
import com.ilmi.termon.ui.FreeformLaunchActivity;
import com.ilmi.termon.utils.Lang;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class AntiFpsTelemetryAndBoost {
    private AntiFpsTelemetryAndBoost() {}

    public static int[] readRealForegroundFpsStats(Context ctx, String fgPkg) {
        int panelCapHz = ShizukuBridge.getPanelMaxRefreshHz(ctx);
        boolean rooted = AntiFpsDropEngine.isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return new int[]{-1, -1};
        String safePkg = (fgPkg != null && fgPkg.matches("^[a-zA-Z0-9._]+$")) ? fgPkg : "";
        if (safePkg.isEmpty()) {
            String topOut = rooted
                ? SecurityToolkit.runRootCmd("dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 1")
                : ShizukuBridge.exec("dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 1");
            if (topOut != null && !topOut.isEmpty()) {
                java.util.regex.Matcher tm = java.util.regex.Pattern.compile("([a-zA-Z0-9._]+)/[a-zA-Z0-9._$]+").matcher(topOut);
                if (tm.find()) {
                    safePkg = tm.group(1);
                }
            }
        }
        if (!safePkg.equals(AntiFpsDropEngine.cachedSfPkg)) {
            AntiFpsDropEngine.cachedSfPkg = safePkg;
            AntiFpsDropEngine.cachedSfLayer = null;
            AntiFpsDropEngine.cachedSfMisses = 0;
            AntiFpsDropEngine.lastSeenFrameTsNs = 0L;
            synchronized (AntiFpsDropEngine.class) { AntiFpsDropEngine.sessionFrameDeltasNs.clear(); }
        }
        long nowSfMs = System.currentTimeMillis();
        if ((AntiFpsDropEngine.cachedSfLayer == null || AntiFpsDropEngine.cachedSfMisses >= 3) && !safePkg.isEmpty() && (nowSfMs - AntiFpsDropEngine.lastSfListMs) >= 6000L) {
            AntiFpsDropEngine.lastSfListMs = nowSfMs;
            String listOut = rooted
                ? SecurityToolkit.runRootCmd("dumpsys SurfaceFlinger --list 2>/dev/null")
                : ShizukuBridge.exec("dumpsys SurfaceFlinger --list 2>/dev/null");
            String pickedLayer = null;
            if (listOut != null) {
                String fallbackLayer = null;
                String anyLayer = null;
                for (String rawLn : listOut.split("\r?\n")) {
                    String ln = rawLn.trim();
                    if (ln.isEmpty() || !ln.contains(safePkg)) continue;
                    anyLayer = ln;
                    boolean isBg = ln.contains("Background") || ln.contains("Splash") || ln.contains("StatusBar") || ln.contains("NavigationBar");
                    if ((ln.startsWith("SurfaceView") || ln.contains("BLAST")) && !isBg) {
                        pickedLayer = ln;
                    } else if (!isBg) {
                        fallbackLayer = ln;
                    }
                }
                if (pickedLayer == null) pickedLayer = fallbackLayer != null ? fallbackLayer : anyLayer;
            }
            AntiFpsDropEngine.cachedSfLayer = pickedLayer;
            AntiFpsDropEngine.cachedSfMisses = 0;
        }
        String cmd;
        if (AntiFpsDropEngine.cachedSfLayer != null && !AntiFpsDropEngine.cachedSfLayer.isEmpty()) {
            String quoted = "'" + AntiFpsDropEngine.cachedSfLayer.replace("'", "'\\''") + "'";
            cmd = "dumpsys SurfaceFlinger --latency " + quoted + " 2>/dev/null";
        } else {
            cmd = "dumpsys SurfaceFlinger --latency 2>/dev/null";
        }
        String out = rooted ? SecurityToolkit.runRootCmd(cmd) : ShizukuBridge.exec(cmd);
        if (out == null || out.trim().isEmpty()) {
            AntiFpsDropEngine.cachedSfMisses++;
            return new int[]{-1, -1};
        }
        String[] lines = out.split("\r?\n");
        int sfCapHz = panelCapHz;
        try {
            long periodNs = Long.parseLong(lines[0].trim());
            if (periodNs >= 5_000_000L && periodNs <= 50_000_000L) {
                int calcHz = Math.round(1_000_000_000f / (float) periodNs);
                if (calcHz >= 30 && calcHz <= 165) sfCapHz = Math.min(panelCapHz, calcHz);
            }
        } catch (Throwable ignored) {}
        if (lines.length < 3 && AntiFpsDropEngine.cachedSfLayer != null && !AntiFpsDropEngine.cachedSfLayer.isEmpty()) {
            String globalOut = rooted
                ? SecurityToolkit.runRootCmd("dumpsys SurfaceFlinger --latency 2>/dev/null")
                : ShizukuBridge.exec("dumpsys SurfaceFlinger --latency 2>/dev/null");
            if (globalOut != null && !globalOut.trim().isEmpty()) {
                String[] gLines = globalOut.split("\r?\n");
                if (gLines.length >= 3) {
                    lines = gLines;
                }
            }
        }
        if (lines.length < 3) {
            AntiFpsDropEngine.cachedSfMisses++;
            if ((System.currentTimeMillis() - AntiFpsDropEngine.lastGfxFbMs) < 6000L) {
                return new int[]{-1, -1};
            }
            AntiFpsDropEngine.lastGfxFbMs = System.currentTimeMillis();
            int[] gfx = AntiFpsDropEngine.readGfxInfoFpsFallback(rooted, safePkg, sfCapHz);
            if (gfx[0] > 0) return gfx;
            return new int[]{-1, -1};
        }
        long maxTs = 0L;
        java.util.ArrayList<Long> tsList = new java.util.ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String ln = lines[i].trim();
            if (ln.isEmpty()) continue;
            String[] cols = ln.split("\\s+");
            if (cols.length < 2) continue;
            try {
                long present = Long.parseLong(cols[1]);
                if (present > 0L && present < Long.MAX_VALUE / 2L) {
                    tsList.add(present);
                    if (present > maxTs) maxTs = present;
                }
            } catch (Throwable ignored) {}
        }
        if (tsList.size() < 2 || maxTs <= 0L) {
            AntiFpsDropEngine.cachedSfMisses++;
            int[] gfx = AntiFpsDropEngine.readGfxInfoFpsFallback(rooted, safePkg, sfCapHz);
            if (gfx[0] > 0) return gfx;
            return new int[]{-1, -1};
        }

        java.util.Collections.sort(tsList);
        long cutoff = maxTs - 1_500_000_000L;
        java.util.ArrayList<Long> winTs = new java.util.ArrayList<>();
        for (long t : tsList) {
            if (t >= cutoff) winTs.add(t);
        }
        if (winTs.size() < 2) {
            AntiFpsDropEngine.cachedSfMisses++;
            return new int[]{-1, -1};
        }
        long span = winTs.get(winTs.size() - 1) - winTs.get(0);
        if (span <= 50_000_000L) {
            AntiFpsDropEngine.cachedSfMisses++;
            return new int[]{-1, -1};
        }
        AntiFpsDropEngine.cachedSfMisses = 0;
        int avgFps = Math.round(((winTs.size() - 1) * 1_000_000_000f) / (float) span);
        if (avgFps < 1) avgFps = 1;
        if (avgFps > sfCapHz) avgFps = sfCapHz;

        int low1Fps = AntiFpsDropEngine.computeRolling1PctLow(winTs, sfCapHz, avgFps);
        return new int[]{avgFps, low1Fps};
    }

    public static void applyFrameAwareTick(Context ctx, String fgPkg, int avgFps, int low1Pct, int cpuTempC) {
        if (ctx == null) return;
        boolean rooted = AntiFpsDropEngine.isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return;
        boolean inGame = fgPkg != null && GameDetector.isGamePackage(ctx, fgPkg);
        if (!inGame) {
            if (!AntiFpsDropEngine.activeFasGamePkg.isEmpty()) {
                String low = fgPkg != null ? fgPkg.toLowerCase(Locale.US) : "";
                boolean transientSys = fgPkg == null || fgPkg.isEmpty()
                    || fgPkg.equals(ctx.getPackageName())
                    || low.contains("systemui")
                    || low.contains("inputmethod")
                    || low.contains("keyboard")
                    || low.contains("permissioncontroller")
                    || low.equals("android")
                    || low.equals("com.google.android.gms");
                if (!transientSys) {
                    AntiFpsDropEngine.fasExitTicks++;
                    if (AntiFpsDropEngine.fasExitTicks >= 3) {
                        AntiFpsDropEngine.fasExitTicks = 0;
                        restoreAfterGameExit(ctx);
                    }
                }
            }
            return;
        }
        AntiFpsDropEngine.fasExitTicks = 0;
        int panelMax = ShizukuBridge.getPanelMaxRefreshHz(ctx);
        int perGameHz = ShizukuBridge.getSavedGameTargetHz(ctx, fgPkg);
        int savedHz = ctx.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).getInt("refresh_hz", 60);
        int targetHz = Math.min(panelMax, perGameHz > 0 ? perGameHz : Math.max(60, savedHz));

        if (!fgPkg.equals(AntiFpsDropEngine.activeFasGamePkg)) {
            AntiFpsDropEngine.activeFasGamePkg = fgPkg;
            if (perGameHz > 0 && perGameHz <= panelMax) {
                AntiFpsDropEngine.setRefreshRateRoot(perGameHz);
                ctx.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).edit().putInt("refresh_hz", perGameHz).apply();
                com.ilmi.termon.config.ProfileState.syncAllSurfaces(ctx);
            }
            StringBuilder enterCmd = new StringBuilder();
            enterCmd.append("device_config put activity_manager_native_boot use_freezer true 2>/dev/null; ")
                .append("settings put global disable_window_blurs 1 2>/dev/null; ");
            if (rooted) {
                enterCmd.append("[ -w /dev/cpuctl/top-app/cpu.uclamp.min ] && echo 28 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null; ")
                    .append("[ -w /dev/stune/top-app/schedtune.boost ] && echo 20 > /dev/stune/top-app/schedtune.boost 2>/dev/null; ")
                    .append("[ -w /dev/stune/top-app/schedtune.prefer_idle ] && echo 1 > /dev/stune/top-app/schedtune.prefer_idle 2>/dev/null; ")
                    .append("[ -w /proc/sys/vm/page-cluster ] && sysctl -w vm.page-cluster=0 2>/dev/null; ")
                    .append("for q in /sys/block/sd*/queue /sys/block/mmcblk*/queue; do ")
                    .append("[ -w \"$q/iostats\" ] && echo 0 > \"$q/iostats\" 2>/dev/null; ")
                    .append("[ -w \"$q/read_ahead_kb\" ] && echo 128 > \"$q/read_ahead_kb\" 2>/dev/null; done; ")
                    .append("for g in /sys/devices/system/cpu/cpufreq/policy*/schedutil; do ")
                    .append("[ -w \"$g/up_rate_limit_us\" ] && echo 500 > \"$g/up_rate_limit_us\" 2>/dev/null; ")
                    .append("[ -w \"$g/down_rate_limit_us\" ] && echo 20000 > \"$g/down_rate_limit_us\" 2>/dev/null; done; ");
                enterCmd.append("true");
                AntiFpsDropEngine.lastUclampVal = 28;
                SecurityToolkit.runRootCmd(enterCmd.toString());
                GPUManager.boostFloor(true);
                AntiFpsDropEngine.applyForegroundGamePriority(fgPkg, true);
            } else {
                enterCmd.append("true");
                ShizukuBridge.exec(enterCmd.toString());
            }
        }
        if (rooted && low1Pct > 0) {
            int lowThresh = Math.round(targetHz * 0.78f);
            int midThresh = Math.round(targetHz * 0.92f);
            int targetUclamp;
            int targetStune;
            if (cpuTempC >= 43) {
                targetUclamp = 15;
                targetStune = 8;
            } else if (low1Pct < lowThresh || (avgFps > 0 && (avgFps - low1Pct) >= Math.max(8, Math.round(targetHz * 0.14f)))) {
                targetUclamp = 52;
                targetStune = 25;
            } else if (low1Pct < midThresh) {
                targetUclamp = 34;
                targetStune = 18;
            } else {
                targetUclamp = 20;
                targetStune = 10;
            }
            if (targetUclamp != AntiFpsDropEngine.lastUclampVal) {
                AntiFpsDropEngine.lastUclampVal = targetUclamp;
                SecurityToolkit.runRootCmd(
                    "[ -w /dev/cpuctl/top-app/cpu.uclamp.min ] && echo " + targetUclamp + " > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null; "
                    + "[ -w /dev/stune/top-app/schedtune.boost ] && echo " + targetStune + " > /dev/stune/top-app/schedtune.boost 2>/dev/null; true"
                );
            }
        }
    }

    static volatile String lastBoostedAppPkg = "";
    static volatile long lastAppBoostMs = 0L;

    public static void applyAppLaunchBoost(Context ctx, String fgPkg) {
        if (ctx == null || fgPkg == null || fgPkg.isEmpty() || !fgPkg.matches("^[a-zA-Z0-9._]+$")) return;
        if (fgPkg.equals(ctx.getPackageName()) || fgPkg.contains("launcher") || fgPkg.contains("systemui")) return;
        if (fgPkg.equals(lastBoostedAppPkg)) return;
        long now = System.currentTimeMillis();
        if (now - lastAppBoostMs < 8000L) return;
        if (GameDetector.isGamePackage(ctx, fgPkg)) return;
        boolean rooted = AntiFpsDropEngine.isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return;
        lastBoostedAppPkg = fgPkg;
        lastAppBoostMs = now;
        if (rooted) {
            SecurityToolkit.runRootCmd(
                "device_config put activity_manager_native_boot use_freezer true 2>/dev/null; "
                + "[ -w /dev/cpuctl/top-app/cpu.uclamp.min ] && (echo 35 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null; sleep 1.4; echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null) </dev/null >/dev/null 2>&1 & true"
            );
        } else {
            ShizukuBridge.exec("device_config put activity_manager_native_boot use_freezer true 2>/dev/null; true");
        }
    }

    public static boolean preCompileGamePackage(Context ctx, String pkg) {
        if (ctx == null || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return false;
        android.content.SharedPreferences sp = ctx.getSharedPreferences("termon_compiled_games", Context.MODE_PRIVATE);
        if (sp.getBoolean("c_" + pkg, false) || AntiFpsDropEngine.compiledPackages.contains(pkg)) return true;
        boolean rooted = AntiFpsDropEngine.isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return false;
        AntiFpsDropEngine.compiledPackages.add(pkg);
        sp.edit().putBoolean("c_" + pkg, true).apply();
        String cmd = "cmd package compile -m speed-profile -f " + pkg + " >/dev/null 2>&1 || cmd package compile -m speed " + pkg + " >/dev/null 2>&1; true";
        return rooted ? (SecurityToolkit.runRootCmd(cmd) != null) : (ShizukuBridge.exec(cmd) != null);
    }

    public static void restoreAfterGameExit(Context ctx) {
        boolean rooted = AntiFpsDropEngine.isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return;
        String prevPkg = AntiFpsDropEngine.activeFasGamePkg;
        AntiFpsDropEngine.activeFasGamePkg = "";
        AntiFpsDropEngine.lastUclampVal = -1;
        ShizukuBridge.applyRatio43(ctx, false);
        ShizukuBridge.applyAutoGameBackgroundRestrict(ctx, false, prevPkg);
        boolean autoExitSmart = ctx != null && ctx.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE).getBoolean("auto_exit_smart", false);
        if (autoExitSmart && prevPkg != null && !prevPkg.isEmpty()) {
            AntiFpsDropEngine.setRefreshRateRoot(60);
            ctx.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).edit().putInt("refresh_hz", 60).apply();
            com.ilmi.termon.config.ProfileState.setSmartModeEnabled(ctx, true);
            com.ilmi.termon.config.ProfileState.setMode(ctx, com.ilmi.termon.config.ProfileState.MODE_BALANCED);
            com.ilmi.termon.config.ProfileState.syncAllSurfaces(ctx);
            if (!rooted) ShizukuBridge.applyTurboShizuku(false, "");
        }
        boolean keepFrozenAnim = ctx != null && ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).getBoolean("bg_frozen", false);
        StringBuilder exitCmd = new StringBuilder();
        if (!keepFrozenAnim) {
            exitCmd.append("settings put global disable_window_blurs 0 2>/dev/null; ")
                .append("settings put global window_animation_scale 1.0 2>/dev/null; ")
                .append("settings put global transition_animation_scale 1.0 2>/dev/null; ")
                .append("settings put global animator_duration_scale 1.0 2>/dev/null; ");
        }
        if (rooted) {
            GPUManager.boostFloor(false);
            exitCmd.append("[ -w /dev/cpuctl/top-app/cpu.uclamp.min ] && echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null; ")
                .append("[ -w /dev/stune/top-app/schedtune.boost ] && echo 0 > /dev/stune/top-app/schedtune.boost 2>/dev/null; ")
                .append("[ -w /dev/stune/top-app/schedtune.prefer_idle ] && echo 0 > /dev/stune/top-app/schedtune.prefer_idle 2>/dev/null; ")
                .append("[ -w /proc/sys/vm/page-cluster ] && sysctl -w vm.page-cluster=3 2>/dev/null; ")
                .append("for q in /sys/block/sd*/queue /sys/block/mmcblk*/queue; do ")
                .append("[ -w \"$q/iostats\" ] && echo 1 > \"$q/iostats\" 2>/dev/null; ")
                .append("[ -w \"$q/read_ahead_kb\" ] && echo 128 > \"$q/read_ahead_kb\" 2>/dev/null; done; ");
            if (prevPkg != null && !prevPkg.isEmpty()) AntiFpsDropEngine.applyForegroundGamePriority(prevPkg, false);
            exitCmd.append("true");
            SecurityToolkit.runRootCmd(exitCmd.toString());
        } else {
            exitCmd.append("true");
            ShizukuBridge.exec(exitCmd.toString());
        }
    }


    static volatile long lastShzCpuTempMs = 0L;
    static volatile int cachedShzCpuTemp = 0;
    static volatile int cachedShzGpuTemp = 0;

    static void refreshShizukuThermals() {
        long now = System.currentTimeMillis();
        if (now - lastShzCpuTempMs < 6000L) return;
        lastShzCpuTempMs = now;
        if (!ShizukuBridge.isReady()) return;
        try {
            String out = ShizukuBridge.exec("dumpsys thermalservice 2>/dev/null; for z in /sys/class/thermal/thermal_zone*; do [ -r \"$z/type\" ] && [ -r \"$z/temp\" ] && echo \"TZ:$(cat $z/type 2>/dev/null)=$(cat $z/temp 2>/dev/null)\"; done");
            if (out == null || out.isEmpty()) return;
            java.util.regex.Pattern pVal = java.util.regex.Pattern.compile("mValue=([0-9]+(?:\\.[0-9]+)?)");
            int foundCpu = 0;
            int foundGpu = 0;
            for (String ln : out.split("\r?\n")) {
                String low = ln.toLowerCase(Locale.US);
                if (ln.contains("mValue=")) {
                    java.util.regex.Matcher m = pVal.matcher(ln);
                    if (m.find()) {
                        float v = Float.parseFloat(m.group(1));
                        if (v > 1000f) v = v / 1000f;
                        int c = Math.round(v);
                        if (c >= 18 && c <= 98) {
                            if (low.contains("mtype=0") || low.contains("cpu") || low.contains("soc") || low.contains("ap_")) {
                                foundCpu = c;
                            } else if (low.contains("mtype=1") || low.contains("gpu") || low.contains("mali")) {
                                foundGpu = c;
                            }
                        }
                    }
                } else if (ln.startsWith("TZ:") && ln.contains("=")) {
                    int eq = ln.indexOf('=');
                    String tName = ln.substring(3, eq).toLowerCase(Locale.US);
                    String tNum = ln.substring(eq + 1).replaceAll("[^0-9]", "");
                    if (!tNum.isEmpty()) {
                        float v = Float.parseFloat(tNum);
                        if (v > 1000f) v = v / 1000f;
                        else if (v > 120f) v = v / 10f;
                        int c = Math.round(v);
                        if (c >= 18 && c <= 98) {
                            if (foundCpu <= 0 && (tName.contains("cpu") || tName.contains("soc") || tName.contains("tsens") || tName.contains("thmzone") || tName.contains("ap_"))) {
                                foundCpu = c;
                            }
                            if (foundGpu <= 0 && (tName.contains("gpu") || tName.contains("mali") || tName.contains("g3d") || tName.contains("rgx") || tName.contains("pvr"))) {
                                foundGpu = c;
                            }
                        }
                    }
                }
            }
            if (foundCpu > 0) cachedShzCpuTemp = foundCpu;
            if (foundGpu > 0) cachedShzGpuTemp = foundGpu;
        } catch (Throwable ignored) {}
    }

    public static int readCpuTempViaShizuku() {
        refreshShizukuThermals();
        return cachedShzCpuTemp;
    }

    public static int readGpuTempViaShizuku() {
        refreshShizukuThermals();
        return cachedShzGpuTemp;
    }

}
