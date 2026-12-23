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

public class AntiFpsDropEngine {

    static boolean isRootReady() {
        return com.ilmi.termon.core.RootHandler.isRooted() || SecurityToolkit.isRootAvailable();
    }

    public static boolean applyGameStability(Context ctx, boolean enable) {
        if (!enable) {
            restoreAfterGameExit(ctx);
        }
        if (!isRootReady()) {
            if (!ShizukuBridge.isReady()) return false;
            boolean applied = ShizukuBridge.applyFixedPerformance(enable);
            if (!applied && ShizukuBridge.pingAndRecover()) {
                applied = ShizukuBridge.applyFixedPerformance(enable);
            }
            return applied;
        }
        StringBuilder cmd = new StringBuilder();
        cmd.append("cmd power set-fixed-performance-mode-enabled ").append(enable ? "true" : "false").append(" 2>/dev/null; ");
        cmd.append(TermonModuleManager.buildAtomicBackupSnippet());
        if (enable) {
            cmd.append("for p in /sys/devices/system/cpu/cpufreq/policy*; do ")
               .append("maxf=$(cat $p/scaling_max_freq 2>/dev/null); minf=$(cat $p/cpuinfo_min_freq 2>/dev/null); ")
               .append("if [ -n \"$maxf\" ] && [ -n \"$minf\" ]; then mid=$((maxf / 2)); [ \"$mid\" -lt \"$minf\" ] && mid=$minf; [ \"$mid\" -gt \"$maxf\" ] && mid=$maxf; echo $mid > $p/scaling_min_freq 2>/dev/null; fi; ")
               .append("done; ")
               .append("[ -w /dev/cpuctl/top-app/cpu.uclamp.min ] && echo 20 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null; ")
               .append("[ -w /dev/stune/top-app/schedtune.boost ] && echo 15 > /dev/stune/top-app/schedtune.boost 2>/dev/null; ")
               .append("[ -w /dev/stune/top-app/schedtune.prefer_idle ] && echo 1 > /dev/stune/top-app/schedtune.prefer_idle 2>/dev/null; ")
               .append("[ -w /proc/sys/vm/page-cluster ] && sysctl -w vm.page-cluster=0 2>/dev/null; ")
               .append("true");
        } else {
            cmd.append(TermonModuleManager.buildSafeReadBackupSnippet()).append("orig_sw=\"${ORIG_SWAPPINESS:-60}\"; ")
               .append("for p in /sys/devices/system/cpu/cpufreq/policy*; do ")
               .append("minf=$(cat $p/cpuinfo_min_freq 2>/dev/null); ")
               .append("if [ -n \"$minf\" ]; then echo $minf > $p/scaling_min_freq 2>/dev/null; fi; ")
               .append("done; ")
               .append("[ -w /dev/cpuctl/top-app/cpu.uclamp.min ] && echo 0 > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null; ")
               .append("[ -w /dev/stune/top-app/schedtune.boost ] && echo 0 > /dev/stune/top-app/schedtune.boost 2>/dev/null; ")
               .append("[ -w /dev/stune/top-app/schedtune.prefer_idle ] && echo 0 > /dev/stune/top-app/schedtune.prefer_idle 2>/dev/null; ")
               .append("[ -w /proc/sys/vm/page-cluster ] && sysctl -w vm.page-cluster=3 2>/dev/null; ")
               .append("[ -w /proc/sys/vm/swappiness ] && sysctl -w vm.swappiness=\"$orig_sw\" 2>/dev/null; true");
        }
        synchronized (TermonModuleManager.BACKUP_LOCK) {
            return SecurityToolkit.runRootCmd(cmd.toString()) != null;
        }
    }

    static final java.util.concurrent.ConcurrentHashMap<String, Long> LAST_KILL_MS = new java.util.concurrent.ConcurrentHashMap<>();
    static final long KILL_COOLDOWN_MS = 60000L;
    static final int MAX_KILLS_PER_RUN = 5;

    public static String runQuickMemoryAndTrim(Context ctx) {
        return runQuickMemoryAndTrim(ctx, true);
    }

    public static String runQuickMemoryAndTrim(Context ctx, boolean includeCacheTrim) {
        long beforeAvail = readAvailMb(ctx);
        if (includeCacheTrim) {
            boolean rooted = isRootReady();
            String trimCmd = "pm trim-caches 512M 2>/dev/null; true";
            if (rooted) {
                SecurityToolkit.runRootCmd(trimCmd);
            } else if (ShizukuBridge.isReady()) {
                ShizukuBridge.exec(trimCmd);
            }
        }
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                java.util.List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null && !procs.isEmpty()) {
                    java.util.List<ActivityManager.RunningAppProcessInfo> sorted = new java.util.ArrayList<>(procs);
                    java.util.Collections.sort(sorted, (a, b) -> Integer.compare(b.importance, a.importance));
                    long now = System.currentTimeMillis();
                    int killed = 0;
                    for (ActivityManager.RunningAppProcessInfo p : sorted) {
                        if (killed >= MAX_KILLS_PER_RUN) break;
                        if (p == null || p.pkgList == null) continue;
                        if (p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE) continue;
                        for (String pkg : p.pkgList) {
                            if (killed >= MAX_KILLS_PER_RUN) break;
                            if (pkg == null || pkg.equals(ctx.getPackageName())
                                || isAppShielded(pkg)
                                || DailyPerfEngine.isProtectedCorePkg(ctx, pkg)
                                || pkg.contains("whatsapp")
                                || pkg.contains("shizuku")
                                || pkg.contains("telegram")
                                || pkg.contains("inputmethod")
                                || pkg.contains("launcher")) {
                                continue;
                            }
                            Long prev = LAST_KILL_MS.get(pkg);
                            if (prev != null && (now - prev) < KILL_COOLDOWN_MS) continue;
                            am.killBackgroundProcesses(pkg);
                            LAST_KILL_MS.put(pkg, now);
                            killed++;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        long afterAvail = readAvailMb(ctx);
        long freed = Math.max(0L, afterAvail - beforeAvail);
        if (freed >= 15L) {
            return Lang.t(ctx,
                "RAM freed +" + freed + " MB (" + afterAvail + " MB available)",
                "RAM lega +" + freed + " MB (" + afterAvail + " MB tersedia)");
        }
        return Lang.t(ctx,
            "Optimization done (" + afterAvail + " MB available)",
            "Optimasi selesai (" + afterAvail + " MB tersedia)");
    }

    public static long[] readRamInfo(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return new long[]{0L, 0L, 0L};
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            if (mi.totalMem <= 0) return new long[]{0L, 0L, 0L};
            long usedBytes = Math.max(0L, mi.totalMem - mi.availMem);
            long usedMb = usedBytes / (1024L * 1024L);
            long totalMb = mi.totalMem / (1024L * 1024L);
            long pct = Math.round((usedBytes * 100.0) / mi.totalMem);
            return new long[]{usedMb, totalMb, pct};
        } catch (Throwable ignored) {
            return new long[]{0L, 0L, 0L};
        }
    }

    public static String formatRamCompact(long usedMb, long totalMb, int pct) {
        if (totalMb <= 0L) return pct > 0 ? (pct + "%") : "--";
        float usedGb = usedMb / 1024f;
        float totalGb = totalMb / 1024f;
        String totalStr = totalGb >= 1.5f
            ? String.format(Locale.US, "%.0fG", Math.ceil(totalGb - 0.35f))
            : String.format(Locale.US, "%.1fG", totalGb);
        if (pct > 0) {
            return String.format(Locale.US, "%.1f/%s · %d%%", usedGb, totalStr, pct);
        }
        return String.format(Locale.US, "%.1f/%s", usedGb, totalStr);
    }

    public static boolean supportsAospFreeformOverlay() {
        try {
            String mfr = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase(Locale.US) : "";
            String brand = Build.BRAND != null ? Build.BRAND.toLowerCase(Locale.US) : "";
            if (mfr.contains("infinix") || brand.contains("infinix")
                || mfr.contains("tecno") || brand.contains("tecno")
                || mfr.contains("itel") || brand.contains("itel")) {
                return false;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    public static int readRamUsedPercent(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            if (mi.totalMem <= 0L) return 0;
            long used = Math.max(0L, mi.totalMem - mi.availMem);
            return Math.max(1, Math.min(99, (int) Math.round((used * 100.0) / mi.totalMem)));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static Rect computeFreeformBounds(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int sw = dm.widthPixels;
        int sh = dm.heightPixels;
        int winW;
        int winH;
        int left;
        int top;
        if (sw > sh) {
            winW = Math.round(sw * 0.50f);
            winH = Math.round(sh * 0.86f);
            left = Math.max(16, (sw - winW) / 2);
            top = Math.max(Math.round(28 * dm.density), (sh - winH) / 2);
        } else {
            winW = Math.round(sw * 0.88f);
            winH = Math.round(sh * 0.60f);
            left = Math.max(12, (sw - winW) / 2);
            top = Math.max(Math.round(44 * dm.density), Math.round(sh * 0.12f));
        }
        return new Rect(left, top, left + winW, top + winH);
    }

    static final java.util.LinkedList<String> ACTIVE_SHIELD_PKGS = new java.util.LinkedList<>();
    static final java.util.Map<String, Long> SHIELD_LAST_APPLIED_MS = new java.util.HashMap<>();
    static volatile long lastSelectiveTrimMs = 0L;

    public static boolean isAppShielded(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        synchronized (ACTIVE_SHIELD_PKGS) {
            return ACTIVE_SHIELD_PKGS.contains(pkg);
        }
    }

    public static void onActiveAppOpened(Context ctx, String pkg) {
        if (ctx == null || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return;
        if (DailyPerfEngine.isProtectedCorePkg(ctx, pkg)) return;
        if (DailyPerfEngine.getFrozenApps(ctx).contains(pkg)) return;
        String low = pkg.toLowerCase(Locale.US);
        if (low.contains("launcher") || low.contains("trebuchet") || low.contains("systemui")
                || low.contains("inputmethod") || low.contains("keyboard") || low.contains("shizuku")) return;
        boolean rooted = isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return;

        long now = android.os.SystemClock.uptimeMillis();
        String evictedPkg = null;
        java.util.List<String> protectedSnapshot;
        synchronized (ACTIVE_SHIELD_PKGS) {
            ACTIVE_SHIELD_PKGS.remove(pkg);
            ACTIVE_SHIELD_PKGS.addFirst(pkg);
            while (ACTIVE_SHIELD_PKGS.size() > 3) {
                evictedPkg = ACTIVE_SHIELD_PKGS.removeLast();
            }
            Long prev = SHIELD_LAST_APPLIED_MS.get(pkg);
            if (evictedPkg == null && prev != null && (now - prev) < 45_000L) {
                return;
            }
            if (SHIELD_LAST_APPLIED_MS.size() > 64) SHIELD_LAST_APPLIED_MS.clear();
            SHIELD_LAST_APPLIED_MS.put(pkg, now);
            protectedSnapshot = new java.util.ArrayList<>(ACTIVE_SHIELD_PKGS);
        }

        long[] ramInfo = readRamInfo(ctx);
        int ramPct = ramInfo.length >= 3 ? (int) ramInfo[2] : readRamUsedPercent(ctx);
        int trimThreshold = (ramInfo.length >= 2 && ramInfo[1] > 0L && ramInfo[1] <= 3200L) ? 84 : 90;
        StringBuilder cmd = new StringBuilder();
        cmd.append("am set-standby-bucket ").append(pkg).append(" active 2>/dev/null; ");
        cmd.append("dumpsys deviceidle whitelist +").append(pkg).append(" 2>/dev/null; ");
        cmd.append("cmd appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND allow 2>/dev/null; ");
        if (evictedPkg != null && evictedPkg.matches("^[a-zA-Z0-9._]+$")) {
            String evLow = evictedPkg.toLowerCase(Locale.US);
            if (!DailyPerfEngine.isProtectedCorePkg(ctx, evictedPkg) && !evLow.contains("whatsapp") && !evLow.contains("telegram")) {
                cmd.append("dumpsys deviceidle whitelist -").append(evictedPkg).append(" 2>/dev/null; ");
            }
        }
        if (rooted) {
            int targetOom = GameDetector.isGamePackage(ctx, pkg) ? -500 : -200;
            cmd.append("for p in $(pidof ").append(pkg).append(" 2>/dev/null); do [ -w /proc/$p/oom_score_adj ] && echo ").append(targetOom).append(" > /proc/$p/oom_score_adj 2>/dev/null; done; ");
            if (evictedPkg != null && evictedPkg.matches("^[a-zA-Z0-9._]+$")) {
                cmd.append("for p in $(pidof ").append(evictedPkg).append(" 2>/dev/null); do [ -w /proc/$p/oom_score_adj ] && echo 0 > /proc/$p/oom_score_adj 2>/dev/null; done; ");
            }
        }
        if (ramPct >= trimThreshold && (now - lastSelectiveTrimMs) >= 180_000L) {
            lastSelectiveTrimMs = now;
            StringBuilder caseSkip = new StringBuilder();
            caseSkip.append("*:*|*launcher*|*systemui*|*keyboard*|*inputmethod*|*shizuku*|android|com.android.*|com.google.android.gms|moe.shizuku.*|")
                    .append(ctx.getPackageName());
            for (String keep : protectedSnapshot) {
                if (keep != null && keep.matches("^[a-zA-Z0-9._]+$")) {
                    caseSkip.append("|").append(keep);
                }
            }
            cmd.append("CNT=0; for p in $(ps -A -o NAME 2>/dev/null); do ")
               .append("case \"$p\" in *.*) ;; *) continue;; esac; ")
               .append("case \"$p\" in ").append(caseSkip).append(") continue;; esac; ")
               .append("am send-trim-memory \"$p\" ").append(trimThreshold <= 84 ? "COMPLETE" : "RUNNING_CRITICAL").append(" 2>/dev/null; ")
               .append("CNT=$((CNT+1)); [ \"$CNT\" -ge 8 ] && break; done; ");
        }
        cmd.append("true");
        if (rooted) {
            SecurityToolkit.runRootCmd(cmd.toString());
        } else {
            ShizukuBridge.exec(cmd.toString());
        }
    }

    public static boolean trimAndRestrictAppRam(Context ctx, String pkg, boolean hardRestrict) {
        if (pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return false;
        boolean rooted = isRootReady();
        if (!rooted && !ShizukuBridge.isReady()) return false;
        StringBuilder cmd = new StringBuilder();
        cmd.append("am send-trim-memory ").append(pkg).append(" RUNNING_CRITICAL 2>/dev/null; ");
        cmd.append("am send-trim-memory ").append(pkg).append(" COMPLETE 2>/dev/null; ");
        if (hardRestrict) {
            cmd.append("appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND deny 2>/dev/null; ");
            cmd.append("am set-standby-bucket ").append(pkg).append(" restricted 2>/dev/null; ");
            cmd.append("am force-stop ").append(pkg).append(" 2>/dev/null; ");
        }
        cmd.append("true");
        return rooted ? (SecurityToolkit.runRootCmd(cmd.toString()) != null) : (ShizukuBridge.exec(cmd.toString()) != null);
    }

    public static boolean launchFreeformApp(Context ctx, String pkgName, Rect bounds) {
        try {
            Intent target = ctx.getPackageManager().getLaunchIntentForPackage(pkgName);
            if (target == null) return false;

            if (pkgName == null || !pkgName.matches("^[a-zA-Z0-9._]+$")) return false;
            boolean canPriv = isRootReady() || ShizukuBridge.isReady();
            if (canPriv && target.getComponent() != null) {
                String comp = target.getComponent().flattenToShortString();
                if (comp.matches("^[a-zA-Z0-9._/$]+$")) {
                    boolean validInputBounds = bounds != null
                        && bounds.width() >= 120
                        && bounds.height() >= 120
                        && bounds.left >= 0
                        && bounds.top >= 0;
                    Rect b = validInputBounds ? bounds : computeFreeformBounds(ctx);
                    boolean validBounds = b != null
                        && b.width() >= 120
                        && b.height() >= 120
                        && b.left >= 0
                        && b.top >= 0;
                    String boundsFlag = validBounds
                        ? ("--bounds " + b.left + "," + b.top + "," + b.right + "," + b.bottom + " ")
                        : "";
                    String resizeTail = validBounds
                        ? ("; sleep 0.25; "
                            + "TID=$(dumpsys activity activities 2>/dev/null | grep -i '" + pkgName + "' | awk '{if(match($0,/taskId=[0-9]+/)){print substr($0,RSTART+7,RLENGTH-7); exit} if(match($0,/#[0-9]+/)){print substr($0,RSTART+1,RLENGTH-1); exit}}'); "
                            + "[ -n \"$TID\" ] && (am task resize $TID " + b.left + " " + b.top + " " + b.right + " " + b.bottom
                            + " 2>/dev/null || cmd activity task resize $TID " + b.left + " " + b.top + " " + b.right + " " + b.bottom + " 2>/dev/null)")
                        : "";
                    String cmd = "settings put global enable_freeform_support 1 2>/dev/null; "
                        + "settings put global force_resizable_activities 1 2>/dev/null; "
                        + "settings put global enable_non_resizable_multi_window 1 2>/dev/null; "
                        + "(cmd activity start-activity --windowingMode 5 " + boundsFlag + "-n '" + comp + "' 2>/dev/null"
                        + " || am start --windowingMode 5 -f 0x30020000 -n '" + comp + "' 2>/dev/null"
                        + " || am start --windowingMode 5 -n '" + comp + "' 2>/dev/null)"
                        + " && echo __TERMON_FF_OK__" + resizeTail;
                    String out = isRootReady()
                        ? SecurityToolkit.runRootCmd(cmd)
                        : ShizukuBridge.exec(cmd);
                    return out != null && out.contains("__TERMON_FF_OK__");
                }
            }

            Rect b = bounds != null ? bounds : computeFreeformBounds(ctx);
            Intent proxy = new Intent(ctx, FreeformLaunchActivity.class);
            proxy.putExtra(FreeformLaunchActivity.EXTRA_TARGET_PKG, pkgName);
            proxy.putExtra(FreeformLaunchActivity.EXTRA_BOUNDS_LEFT, b.left);
            proxy.putExtra(FreeformLaunchActivity.EXTRA_BOUNDS_TOP, b.top);
            proxy.putExtra(FreeformLaunchActivity.EXTRA_BOUNDS_RIGHT, b.right);
            proxy.putExtra(FreeformLaunchActivity.EXTRA_BOUNDS_BOTTOM, b.bottom);
            proxy.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.startActivity(proxy);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isAospDesktopFlagsEnabled(Context ctx) {
        if (ctx == null) return false;
        return ctx.getSharedPreferences("termon_desktop_flags", Context.MODE_PRIVATE)
            .getBoolean("aosp_desk_on", false);
    }

    public static boolean toggleAospDesktopFlags(Context ctx, boolean enable) {
        if (ctx == null) return false;
        boolean ok = ShizukuBridge.enableDesktopSystemFlags(enable);
        if (ok) {
            ctx.getSharedPreferences("termon_desktop_flags", Context.MODE_PRIVATE)
                .edit().putBoolean("aosp_desk_on", enable).apply();
        }
        return ok;
    }

    public static boolean launchFullscreenApp(Context ctx, String pkgName) {
        try {
            Intent target = ctx.getPackageManager().getLaunchIntentForPackage(pkgName);
            if (target == null) return false;
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ctx.startActivity(target);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean setRefreshRateRoot(int hz) {
        int clamped = Math.max(60, Math.min(144, hz));
        String v = String.valueOf(clamped);
        String cmd = "settings put system peak_refresh_rate " + v + ".0 2>/dev/null; "
            + "settings put system min_refresh_rate " + v + ".0 2>/dev/null; "
            + "settings put system user_refresh_rate " + v + " 2>/dev/null; "
            + "settings get system peak_refresh_rate 2>/dev/null";
        String out = null;
        if (isRootReady()) {
            out = SecurityToolkit.runRootCmd(cmd);
        } else if (ShizukuBridge.isReady()) {
            out = ShizukuBridge.exec(cmd);
        }
        if (out == null) return false;
        String trimmed = out.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) return false;
        try {
            String[] lines = trimmed.split("\r?\n");
            String last = lines[lines.length - 1].trim();
            float applied = Float.parseFloat(last);
            return Math.abs(applied - clamped) <= 1.5f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean setHeadsUpBlocked(boolean block) {
        String cmd = "settings put global heads_up_notifications_enabled " + (block ? "0" : "1") + " 2>/dev/null; "
            + "cmd notification set_dnd " + (block ? "priority" : "off") + " 2>/dev/null; true";
        if (isRootReady()) return SecurityToolkit.runRootCmd(cmd) != null;
        if (ShizukuBridge.isReady()) return ShizukuBridge.exec(cmd) != null;
        return false;
    }

    public static boolean setBrightnessRoot(int level0to255) {
        int clamped = Math.max(10, Math.min(255, level0to255));
        String cmd = "settings put system screen_brightness " + clamped + "; true";
        if (isRootReady()) return SecurityToolkit.runRootCmd(cmd) != null;
        if (ShizukuBridge.isReady()) return ShizukuBridge.exec(cmd) != null;
        return false;
    }

    public static boolean setAutoBrightnessLocked(boolean lockManual) {
        String cmd = "settings put system screen_brightness_mode " + (lockManual ? "0" : "1") + "; true";
        if (isRootReady()) return SecurityToolkit.runRootCmd(cmd) != null;
        if (ShizukuBridge.isReady()) return ShizukuBridge.exec(cmd) != null;
        return false;
    }

    public static String takeScreenshotRoot() {
        boolean rooted = isRootReady();
        boolean shz = !rooted && ShizukuBridge.isReady();
        if (!rooted && !shz) return null;
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String name = "Termon_" + ts + ".png";
        String path = "/sdcard/Pictures/Screenshots/" + name;
        String cmd = "mkdir -p /sdcard/Pictures/Screenshots && screencap -p " + path
            + " && (am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://" + path + " 2>/dev/null || true)"
            + " && [ -s " + path + " ] && echo __OK__";
        String out = rooted ? SecurityToolkit.runRootCmd(cmd) : ShizukuBridge.exec(cmd);
        return (out != null && out.contains("__OK__")) ? name : null;
    }

    public static int[] readCpuFreqKhz() {
        int bestCur = 0;
        int bestMax = 0;
        for (int i = 0; i < 8; i++) {
            int cur = readIntFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
            int max = readIntFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (cur > bestCur) bestCur = cur;
            if (max > bestMax) bestMax = max;
        }
        if (bestMax <= 0 && bestCur > 0) bestMax = Math.max(bestCur, 2400000);
        return new int[]{bestCur, bestMax};
    }

    public static int[] readGpuFreqMhz() {
        String[][] pairs = {
            {"/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq"},
            {"/sys/class/kgsl/kgsl-3d0/gpuclk", "/sys/class/kgsl/kgsl-3d0/max_gpuclk"},
            {"/sys/class/devfreq/gpufreq/cur_freq", "/sys/class/devfreq/gpufreq/max_freq"},
            {"/sys/module/ged/parameters/gpu_cur_freq", "/sys/module/ged/parameters/gpu_max_freq"},
            {"/sys/kernel/gpu/gpu_clock", "/sys/kernel/gpu/gpu_max_clock"},
            {"/sys/devices/platform/18500000.mali/devfreq/18500000.mali/cur_freq", "/sys/devices/platform/18500000.mali/devfreq/18500000.mali/max_freq"},
            {"/sys/class/misc/mali0/device/devfreq/gpufreq/cur_freq", "/sys/class/misc/mali0/device/devfreq/gpufreq/max_freq"}
        };
        for (String[] p : pairs) {
            long cur = readLongFile(p[0]);
            if (cur > 0) {
                long max = readLongFile(p[1]);
                int curMhz = normalizeToMhz(cur);
                int maxMhz = max > 0 ? normalizeToMhz(max) : 0;
                return new int[]{curMhz, maxMhz > 0 ? Math.max(curMhz, maxMhz) : 0};
            }
        }
        try {
            File devfreq = new File("/sys/class/devfreq");
            File[] dirs = devfreq.listFiles();
            if (dirs != null) {
                for (File d : dirs) {
                    String n = d.getName().toLowerCase(Locale.US);
                    if (n.contains("gpu") || n.contains("mali") || n.contains("kgsl") || n.contains("pvr") || n.contains("rgx") || n.contains("g3d") || n.contains("sgpu") || n.contains("xclipse")) {
                        long cur = readLongFile(new File(d, "cur_freq").getAbsolutePath());
                        if (cur > 0) {
                            long max = readLongFile(new File(d, "max_freq").getAbsolutePath());
                            int curMhz = normalizeToMhz(cur);
                            int maxMhz = max > 0 ? normalizeToMhz(max) : 0;
                            return new int[]{curMhz, maxMhz > 0 ? Math.max(curMhz, maxMhz) : 0};
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (ShizukuBridge.isReady() && shzGpuEmptyStreak < 2) {
            long nowGpu = System.currentTimeMillis();
            if (nowGpu - lastShzGpuFreqMs < 6000L) {
                return cachedShzGpuFreq;
            }
            lastShzGpuFreqMs = nowGpu;
            try {
                String shzOut = ShizukuBridge.exec("for d in /sys/class/devfreq/*gpu* /sys/class/devfreq/*mali* /sys/class/devfreq/*pvr* /sys/class/devfreq/*rgx* /sys/class/devfreq/*g3d* /sys/class/devfreq/*sgpu* /sys/class/devfreq/*xclipse* /sys/class/kgsl/kgsl-3d0/devfreq /sys/class/misc/mali0/device/devfreq/*; do [ -r \"$d/cur_freq\" ] && echo \"$(cat $d/cur_freq 2>/dev/null) $(cat $d/max_freq 2>/dev/null)\" && break; done; [ -r /sys/kernel/gpu/gpu_clock ] && echo \"$(cat /sys/kernel/gpu/gpu_clock 2>/dev/null) $(cat /sys/kernel/gpu/gpu_max_clock 2>/dev/null)\"");
                if (shzOut != null && !shzOut.isEmpty()) {
                    String[] pts = shzOut.trim().split("\\s+");
                    long cur = pts.length > 0 ? Long.parseLong(pts[0].replaceAll("[^0-9]", "")) : 0L;
                    long max = pts.length > 1 ? Long.parseLong(pts[1].replaceAll("[^0-9]", "")) : 0L;
                    if (cur > 0) {
                        shzGpuEmptyStreak = 0;
                        int curMhz = normalizeToMhz(cur);
                        int maxMhz = max > 0 ? normalizeToMhz(max) : 0;
                        cachedShzGpuFreq = new int[]{curMhz, maxMhz > 0 ? Math.max(curMhz, maxMhz) : 0};
                        return cachedShzGpuFreq;
                    }
                }
                shzGpuEmptyStreak++;
            } catch (Throwable ignored) {
                shzGpuEmptyStreak++;
            }
        }
        return new int[]{0, 0};
    }

    static volatile long lastShzGpuFreqMs = 0L;
    static volatile int[] cachedShzGpuFreq = new int[]{0, 0};
    static volatile int shzGpuEmptyStreak = 0;
    static volatile long lastShzCpuPctMs = 0L;
    static volatile int cachedShzCpuPct = -1;

    public static void applyForegroundGamePriority(String pkg, boolean enable) {
        if (!isRootReady() || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return;
        String cmd = enable
            ? "p=$(pidof " + pkg + " 2>/dev/null | awk '{print $1}'); "
              + "if [ -n \"$p\" ]; then renice -n -10 -p $p 2>/dev/null; "
              + "[ -w /proc/$p/oom_score_adj ] && echo -500 > /proc/$p/oom_score_adj 2>/dev/null; "
              + "for t in /proc/$p/task/*; do n=$(cat $t/comm 2>/dev/null); "
              + "case \"$n\" in *UnityMain*|*RenderThread*|*RHIThread*|*GameThread*|*GLThread*|*Vulkan*|*MainThread*) renice -n -12 -p ${t##*/} 2>/dev/null ;; esac; done; fi; "
              + "sf=$(pidof surfaceflinger 2>/dev/null | awk '{print $1}'); [ -n \"$sf\" ] && renice -n -8 -p $sf 2>/dev/null; true"
            : "p=$(pidof " + pkg + " 2>/dev/null | awk '{print $1}'); "
              + "if [ -n \"$p\" ]; then renice -n 0 -p $p 2>/dev/null; "
              + "[ -w /proc/$p/oom_score_adj ] && echo 0 > /proc/$p/oom_score_adj 2>/dev/null; "
              + "for t in /proc/$p/task/*; do renice -n 0 -p ${t##*/} 2>/dev/null; done; fi; true";
        SecurityToolkit.runRootCmd(cmd);
    }

    static int normalizeToMhz(long raw) {
        if (raw >= 100000000L) return (int) (raw / 1000000L);
        if (raw >= 100000L) return (int) (raw / 1000L);
        return (int) raw;
    }

    static int readIntFile(String path) {
        return (int) Math.min(Integer.MAX_VALUE, readLongFile(path));
    }

    static long readLongFile(String path) {
        BufferedReader br = null;
        try {
            File f = new File(path);
            if (!f.canRead()) return 0L;
            br = new BufferedReader(new FileReader(f));
            String line = br.readLine();
            if (line == null) return 0L;
            String clean = line.trim().replaceAll("[^0-9]", "");
            return clean.isEmpty() ? 0L : Long.parseLong(clean);
        } catch (Throwable ignored) {
            return 0L;
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
    }

    static long readAvailMb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0L;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.availMem / (1024L * 1024L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    static long prevCpuTotal = -1L;
    static long prevCpuIdle = -1L;

    static volatile long lastCpuSampleMs = 0L;
    static volatile int cachedCpuPct = -1;
    static volatile boolean procStatLocked = false;

    static int smoothCpu(int rawPct) {
        int clamped = Math.max(1, Math.min(100, rawPct));
        if (cachedCpuPct < 0) {
            cachedCpuPct = clamped;
        } else {
            cachedCpuPct = Math.max(1, Math.min(100, Math.round(clamped * 0.35f + cachedCpuPct * 0.65f)));
        }
        return cachedCpuPct;
    }

    static synchronized int parseProcStatLine(String line) {
        if (line == null || !line.startsWith("cpu ")) return -1;
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5) return -1;
        try {
            long user = Long.parseLong(parts[1]);
            long nice = Long.parseLong(parts[2]);
            long sys = Long.parseLong(parts[3]);
            long idle = Long.parseLong(parts[4]);
            long iowait = parts.length > 5 ? Long.parseLong(parts[5]) : 0L;
            long irq = parts.length > 6 ? Long.parseLong(parts[6]) : 0L;
            long softirq = parts.length > 7 ? Long.parseLong(parts[7]) : 0L;
            long steal = parts.length > 8 ? Long.parseLong(parts[8]) : 0L;
            long idleAll = idle + iowait;
            long total = user + nice + sys + idleAll + irq + softirq + steal;
            procStatLocked = true;
            if (prevCpuTotal >= 0L && total > prevCpuTotal) {
                long dTotal = total - prevCpuTotal;
                long dIdle = Math.max(0L, idleAll - prevCpuIdle);
                prevCpuTotal = total;
                prevCpuIdle = idleAll;
                int raw = (int) Math.round(((dTotal - dIdle) * 100.0) / dTotal);
                return smoothCpu(raw);
            }
            prevCpuTotal = total;
            prevCpuIdle = idleAll;
        } catch (Throwable ignored) {}
        return cachedCpuPct;
    }

    public static int readCpuUsagePercent() {
        long now = System.currentTimeMillis();
        if (cachedCpuPct >= 0 && (now - lastCpuSampleMs) < 900L) {
            return cachedCpuPct;
        }
        lastCpuSampleMs = now;
        BufferedReader br = null;
        try {
            File f = new File("/proc/stat");
            if (f.canRead()) {
                br = new BufferedReader(new FileReader(f));
                int parsed = parseProcStatLine(br.readLine());
                if (parsed >= 0) return parsed;
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
        try {
            String statLine = null;
            if (isRootReady()) {
                statLine = SecurityToolkit.runRootCmd("head -n 1 /proc/stat 2>/dev/null");
            } else if (ShizukuBridge.isReady()) {
                long nowCpu = System.currentTimeMillis();
                if (nowCpu - lastShzCpuPctMs < 6000L && cachedShzCpuPct >= 0) {
                    return cachedShzCpuPct;
                }
                lastShzCpuPctMs = nowCpu;
                statLine = ShizukuBridge.exec("head -n 1 /proc/stat 2>/dev/null");
            }
            if (statLine != null) {
                for (String ln : statLine.split("\r?\n")) {
                    if (ln.startsWith("cpu ")) {
                        int parsed = parseProcStatLine(ln);
                        if (parsed >= 0) {
                            cachedShzCpuPct = parsed;
                            return parsed;
                        }
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (procStatLocked && cachedCpuPct >= 0) {
            return cachedCpuPct;
        }
        long sumLoad = 0L;
        long sumSpan = 0L;
        for (int i = 0; i < 8; i++) {
            long c = readLongFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
            long lo = readLongFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_min_freq");
            long hi = readLongFile("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (c > 0L && hi > lo && hi > 0L) {
                sumLoad += Math.max(0L, c - lo);
                sumSpan += (hi - lo);
            }
        }
        if (sumSpan > 0L) {
            int est = (int) Math.round((sumLoad * 100.0) / sumSpan);
            return smoothCpu(est);
        }
        return cachedCpuPct;
    }

    public static int readGpuUsagePercent(int gpuCurMhz, int gpuMaxMhz) {
        String[] directPaths = {
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/module/ged/parameters/gpu_loading",
            "/sys/kernel/ged/hal/gpu_utilization",
            "/sys/class/misc/mali0/device/utilization",
            "/proc/mali/utilization",
            "/sys/class/misc/mali0/device/utilisation"
        };
        for (String p : directPaths) {
            long v = readLongFile(p);
            if (v > 0L && v <= 100L) return (int) v;
        }
        BufferedReader br = null;
        try {
            File f = new File("/sys/class/kgsl/kgsl-3d0/gpubusy");
            if (f.canRead()) {
                br = new BufferedReader(new FileReader(f));
                String line = br.readLine();
                if (line != null) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        long busy = Long.parseLong(parts[0]);
                        long total = Long.parseLong(parts[1]);
                        if (total > 0L) {
                            return Math.max(0, Math.min(100, (int) Math.round((busy * 100.0) / total)));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
        if (gpuCurMhz > 0 && gpuMaxMhz > 0 && gpuMaxMhz >= gpuCurMhz) {
            return Math.max(1, Math.min(100, Math.round((gpuCurMhz * 100f) / gpuMaxMhz)));
        }
        return -1;
    }


    public static boolean applyPerGameDownscale(String pkg, float scale) {
        return ShizukuBridge.applyGameDownscale(pkg, scale);
    }

    static volatile String activeFasGamePkg = "";

    public static String getActiveFasGamePkg() {
        return activeFasGamePkg != null ? activeFasGamePkg : "";
    }
    static volatile int fasExitTicks = 0;
    static volatile String cachedSfPkg = "";
    static volatile String cachedSfLayer = null;
    static volatile int cachedSfMisses = 0;
    static volatile long lastSeenFrameTsNs = 0L;
    static final java.util.ArrayDeque<Long> sessionFrameDeltasNs = new java.util.ArrayDeque<>(1280);

    static synchronized int computeRolling1PctLow(java.util.List<Long> sortedTs, int capHz, int instantAvg) {
        if (sortedTs == null || sortedTs.size() < 2) return instantAvg;
        for (int i = 1; i < sortedTs.size(); i++) {
            long tPrev = sortedTs.get(i - 1);
            long tCur = sortedTs.get(i);
            if (tCur <= lastSeenFrameTsNs) continue;
            long d = tCur - tPrev;
            if (d >= 2_000_000L && d <= 1_000_000_000L) {
                if (sessionFrameDeltasNs.size() >= 1200) sessionFrameDeltasNs.pollFirst();
                sessionFrameDeltasNs.addLast(d);
            }
        }
        long newest = sortedTs.get(sortedTs.size() - 1);
        if (newest > lastSeenFrameTsNs) lastSeenFrameTsNs = newest;
        if (sessionFrameDeltasNs.size() < 8) return instantAvg;
        java.util.ArrayList<Long> copy = new java.util.ArrayList<>(sessionFrameDeltasNs);
        java.util.Collections.sort(copy, java.util.Collections.reverseOrder());
        int top1Count = Math.max(1, (int) Math.ceil(copy.size() * 0.01));
        long slowSum = 0L;
        for (int i = 0; i < top1Count; i++) slowSum += copy.get(i);
        long avgSlowNs = slowSum / top1Count;
        if (avgSlowNs <= 0L) return instantAvg;
        int low1 = Math.round(1_000_000_000f / (float) avgSlowNs);
        if (low1 < 1) low1 = 1;
        if (low1 > capHz) low1 = capHz;
        return Math.min(instantAvg, low1);
    }
    static volatile int lastUclampVal = -1;
    static final java.util.Set<String> compiledPackages = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    static int[] readGfxInfoFpsFallback(boolean rooted, String safePkg, int maxCapHz) {
        if (safePkg == null || safePkg.isEmpty() || !safePkg.matches("^[a-zA-Z0-9._]+$")) return new int[]{-1, -1};
        try {
            String cmd = "dumpsys gfxinfo " + safePkg + " framestats 2>/dev/null";
            String out = rooted ? SecurityToolkit.runRootCmd(cmd) : ShizukuBridge.exec(cmd);
            if (out == null || out.isEmpty()) return new int[]{-1, -1};
            boolean inData = false;
            long maxTs = 0L;
            java.util.ArrayList<Long> ts = new java.util.ArrayList<>();
            for (String raw : out.split("\r?\n")) {
                String ln = raw.trim();
                if (ln.equals("---PROFILEDATA---")) {
                    inData = !inData;
                    continue;
                }
                if (!inData || ln.isEmpty() || ln.startsWith("Flags")) continue;
                String[] cols = ln.split(",");
                if (cols.length >= 3) {
                    try {
                        long v = Long.parseLong(cols[2].trim());
                        if (v > 0L && v < Long.MAX_VALUE / 2L) {
                            ts.add(v);
                            if (v > maxTs) maxTs = v;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (ts.size() < 3 || maxTs <= 0L) return new int[]{-1, -1};
            java.util.Collections.sort(ts);
            long cutoff = maxTs - 1_500_000_000L;
            java.util.ArrayList<Long> win = new java.util.ArrayList<>();
            long lastKept = -1L;
            for (long t : ts) {
                if (t >= cutoff && (lastKept < 0L || (t - lastKept) >= 4_000_000L)) {
                    win.add(t);
                    lastKept = t;
                }
            }
            if (win.size() < 2) return new int[]{-1, -1};
            long span = win.get(win.size() - 1) - win.get(0);
            if (span <= 80_000_000L) return new int[]{-1, -1};
            int cap = Math.max(30, Math.min(165, maxCapHz));
            int avg = Math.max(1, Math.min(cap, Math.round(((win.size() - 1) * 1_000_000_000f) / (float) span)));
            int low1 = computeRolling1PctLow(win, cap, avg);
            return new int[]{avg, low1};
        } catch (Throwable ignored) {
            return new int[]{-1, -1};
        }
    }

    public static int readRealForegroundFps(Context ctx, String fgPkg) {
        int[] stats = readRealForegroundFpsStats(ctx, fgPkg);
        return stats[0];
    }

    static volatile long lastSfListMs = 0L;
    static volatile long lastGfxFbMs = 0L;

    public static int[] readRealForegroundFpsStats(Context ctx, String fgPkg) { return AntiFpsTelemetryAndBoost.readRealForegroundFpsStats(ctx, fgPkg); }
    public static void applyFrameAwareTick(Context ctx, String fgPkg, int avgFps, int low1Pct, int cpuTempC) { AntiFpsTelemetryAndBoost.applyFrameAwareTick(ctx, fgPkg, avgFps, low1Pct, cpuTempC); }
    public static void applyAppLaunchBoost(Context ctx, String fgPkg) { AntiFpsTelemetryAndBoost.applyAppLaunchBoost(ctx, fgPkg); }
    public static boolean preCompileGamePackage(Context ctx, String pkg) { return AntiFpsTelemetryAndBoost.preCompileGamePackage(ctx, pkg); }
    public static void restoreAfterGameExit(Context ctx) { AntiFpsTelemetryAndBoost.restoreAfterGameExit(ctx); }
    static void refreshShizukuThermals() { AntiFpsTelemetryAndBoost.refreshShizukuThermals(); }
    public static int readCpuTempViaShizuku() { return AntiFpsTelemetryAndBoost.readCpuTempViaShizuku(); }
    public static int readGpuTempViaShizuku() { return AntiFpsTelemetryAndBoost.readGpuTempViaShizuku(); }
}
