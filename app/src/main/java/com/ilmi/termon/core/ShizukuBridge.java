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

public class ShizukuBridge {
    public static final int REQ_CODE = 10320;
    private static final String PREFS_SIDEBAR = "termon_sidebar_prefs";
    private static final String KEY_RES_DOWNSCALED = "res_downscaled";
    private static final String KEY_RES_PRESET = "res_preset_level";
    private static final String KEY_RES_TARGET_PKG = "res_target_pkg";
    private static final String KEY_BG_FROZEN = "bg_frozen";
    private static final String KEY_PENDING_DISP_RESTORE = "pending_disp_restore";
    private static final String KEY_PENDING_BG_UNFREEZE = "pending_bg_unfreeze";
    private static final Object BOOT_RESTORE_LOCK = new Object();
    private static volatile Context lastAppCtx = null;
    private static final java.util.concurrent.ExecutorService RESTORE_EXEC =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "shz-boot-restore");
            t.setDaemon(true);
            return t;
        });
    private static final float[] RES_SCALES = {1.0f, 0.75f, 0.65f, 0.50f};
    private static final String[] RES_LABELS = {"Bawaan", "0.75x", "0.65x", "0.50x"};

    public static boolean isBinderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isReady() {
        try {
            if (!Shizuku.pingBinder()) return false;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean requestPermission() {
        try {
            if (!Shizuku.pingBinder()) return false;
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true;
            if (Shizuku.shouldShowRequestPermissionRationale()) return false;
            Shizuku.requestPermission(REQ_CODE);
            return true;
        } catch (Throwable e) {
            Logger.add("[Shizuku] Permission request error: " + e.getMessage());
            return false;
        }
    }

    private static volatile IShellUserService shellUserService = null;
    private static volatile boolean shellServiceBinding = false;
    private static volatile long lastBindAttemptMs = 0L;
    private static final android.content.ServiceConnection SHELL_CONN = new android.content.ServiceConnection() {
        @Override
        public void onServiceConnected(android.content.ComponentName name, android.os.IBinder service) {
            shellServiceBinding = false;
            shellUserService = IShellUserService.Stub.asInterface(service);
            RESTORE_EXEC.execute(() -> {
                synchronized (EXEC_LOCK) {
                    closePersistentShellLocked();
                }
            });
        }

        @Override
        public void onServiceDisconnected(android.content.ComponentName name) {
            shellServiceBinding = false;
            shellUserService = null;
        }
    };

    private static void ensureShellUserService() {
        IShellUserService svc = shellUserService;
        if (svc != null && svc.asBinder().pingBinder()) return;
        long now = System.currentTimeMillis();
        if (shellServiceBinding && (now - lastBindAttemptMs > 15000L)) {
            shellServiceBinding = false;
        }
        if (shellServiceBinding || !isReady()) return;
        if (now - lastBindAttemptMs < 4000L) return;
        lastBindAttemptMs = now;
        try {
            if (Shizuku.getVersion() < 10) return;
            shellServiceBinding = true;
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new android.content.ComponentName("com.ilmi.termon", ShellUserService.class.getName())
            )
                .daemon(false)
                .processNameSuffix("shz_shell")
                .debuggable(false)
                .version(1);
            Shizuku.bindUserService(args, SHELL_CONN);
        } catch (Throwable ignored) {
            shellServiceBinding = false;
        }
    }

    private static String execViaUserService(String command) {
        IShellUserService svc = shellUserService;
        if (svc == null) {
            ensureShellUserService();
            return null;
        }
        try {
            if (!svc.asBinder().pingBinder()) {
                shellUserService = null;
                ensureShellUserService();
                return null;
            }
            return svc.exec(command, 5500L);
        } catch (Throwable ignored) {
            shellUserService = null;
            return null;
        }
    }

    public static String exec(String command) {
        if (!isReady() || command == null || command.trim().isEmpty()) return null;
        long t0 = System.currentTimeMillis();
        String r = execViaUserService(command);
        if (r != null) return r;
        if (System.currentTimeMillis() - t0 >= 5000L) return null;
        t0 = System.currentTimeMillis();
        r = execOnce(command);
        if (r == null && isReady() && (System.currentTimeMillis() - t0 < 5000L)) {
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                try { Thread.sleep(80L); } catch (Throwable ignored) {}
            }
            r = execOnce(command);
        }
        return r;
    }

    public static boolean pingAndRecover() {
        if (!isReady()) {
            shellUserService = null;
            shellServiceBinding = false;
            synchronized (EXEC_LOCK) {
                closePersistentShellLocked();
            }
            return false;
        }
        ensureShellUserService();
        if (lastAppCtx != null) {
            triggerPendingBootRestoreAsync(lastAppCtx);
        }
        return true;
    }

    public static boolean runPendingBootRestoreIfReady(Context ctx) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        lastAppCtx = app;
        SharedPreferences sp = app.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        boolean needDisp = sp.getBoolean(KEY_PENDING_DISP_RESTORE, false);
        boolean needBg = sp.getBoolean(KEY_PENDING_BG_UNFREEZE, false);
        if (!needDisp && !needBg) return true;
        if (!RootHandler.isRooted() && !isReady()) return false;
        synchronized (BOOT_RESTORE_LOCK) {
            needDisp = sp.getBoolean(KEY_PENDING_DISP_RESTORE, false);
            needBg = sp.getBoolean(KEY_PENDING_BG_UNFREEZE, false);
            if (!needDisp && !needBg) return true;
            boolean allOk = true;
            if (needDisp) {
                String pidPath = resolveDispWatchdogPidPath(app);
                boolean ok = runPriv(buildSafeKillDispWatchdogCmd(pidPath)
                    + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; settings put global disable_window_blurs 0 2>/dev/null; true");
                if (ok) {
                    sp.edit()
                        .putBoolean(KEY_PENDING_DISP_RESTORE, false)
                        .putBoolean(KEY_RES_DOWNSCALED, false)
                        .putInt(KEY_RES_PRESET, 0)
                        .putBoolean("ratio43_active", false)
                        .putInt("active_disp_mode", DISPLAY_MODE_NORMAL)
                        .remove("ratio43_applied_ms")
                        .apply();
                } else {
                    allOk = false;
                }
            }
            if (needBg) {
                StringBuilder cmd = new StringBuilder();
                cmd.append("settings put global disable_window_blurs 0 2>/dev/null; ");
                Set<String> whitelist = buildSafeWhitelist(app, null);
                PackageManager pm = app.getPackageManager();
                try {
                    List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                    int count = 0;
                    for (ApplicationInfo ai : apps) {
                        if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                        String pkg = ai.packageName;
                        if (pkg == null || whitelist.contains(pkg) || !pkg.matches("^[a-zA-Z0-9._]+$")) continue;
                        cmd.append("am set-standby-bucket ").append(pkg).append(" active 2>/dev/null; ");
                        count++;
                        if (count >= 80) break;
                    }
                } catch (Throwable ignored) {}
                cmd.append("true");
                boolean ok = runPriv(cmd.toString());
                if (ok) {
                    sp.edit()
                        .putBoolean(KEY_PENDING_BG_UNFREEZE, false)
                        .putBoolean(KEY_BG_FROZEN, false)
                        .apply();
                } else {
                    allOk = false;
                }
            }
            return allOk;
        }
    }

    private static void triggerPendingBootRestoreAsync(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        lastAppCtx = app;
        SharedPreferences sp = app.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        if (!sp.getBoolean(KEY_PENDING_DISP_RESTORE, false) && !sp.getBoolean(KEY_PENDING_BG_UNFREEZE, false)) {
            return;
        }
        if (!RootHandler.isRooted() && !isReady()) return;
        RESTORE_EXEC.execute(() -> {
            try {
                runPendingBootRestoreIfReady(app);
            } catch (Throwable ignored) {}
        });
    }

    private static final Object EXEC_LOCK = new Object();
    private static volatile Method cachedNewProcessMethod = null;
    private static volatile long lastExecErrLogMs = 0L;
    private static volatile Process persistentProc = null;
    private static volatile java.io.BufferedWriter persistentOut = null;
    private static volatile BufferedReader persistentIn = null;
    private static final java.util.concurrent.atomic.AtomicLong CMD_SEQ = new java.util.concurrent.atomic.AtomicLong(1L);
    private static final java.util.concurrent.ExecutorService ERR_DRAIN_EXEC =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "shz-err-drain");
            t.setDaemon(true);
            return t;
        });
    private static final java.util.concurrent.ScheduledExecutorService SHZ_WATCHDOG =
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "shz-watchdog");
            t.setDaemon(true);
            return t;
        });

    private static void closePersistentShellLocked() {
        try { if (persistentOut != null) persistentOut.close(); } catch (Throwable ignored) {}
        try { if (persistentIn != null) persistentIn.close(); } catch (Throwable ignored) {}
        if (persistentProc != null) {
            try { persistentProc.getErrorStream().close(); } catch (Throwable ignored) {}
            try { persistentProc.destroy(); } catch (Throwable ignored) {}
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && persistentProc.isAlive()) {
                    persistentProc.destroyForcibly();
                }
            } catch (Throwable ignored) {}
        }
        persistentOut = null;
        persistentIn = null;
        persistentProc = null;
    }

    private static boolean ensurePersistentShellLocked() throws Exception {
        if (persistentProc != null && persistentOut != null && persistentIn != null) {
            boolean alive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? persistentProc.isAlive() : true;
            if (alive) return true;
            closePersistentShellLocked();
        }
        Method m = cachedNewProcessMethod;
        if (m == null) {
            m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            cachedNewProcessMethod = m;
        }
        Process proc = (Process) m.invoke(null, new String[]{"sh"}, null, null);
        if (proc == null) return false;
        persistentProc = proc;
        persistentOut = new java.io.BufferedWriter(new java.io.OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8));
        persistentIn = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
        final Process pRef = proc;
        ERR_DRAIN_EXEC.execute(() -> {
            try (java.io.InputStream es = pRef.getErrorStream()) {
                byte[] skip = new byte[512];
                while (es.read(skip) != -1) {}
            } catch (Throwable ignored) {}
        });
        return true;
    }

    private static String execOnce(String command) {
        if (!isReady() || command == null || command.trim().isEmpty()) return null;
        synchronized (EXEC_LOCK) {
            java.util.concurrent.ScheduledFuture<?> killer = null;
            try {
                if (!ensurePersistentShellLocked()) return null;
                final Process pRef = persistentProc;
                final long seq = CMD_SEQ.incrementAndGet();
                final String marker = "__TM_SHZ_DONE_" + seq + "_" + java.util.UUID.randomUUID().toString().replace("-", "") + "__";
                killer = SHZ_WATCHDOG.schedule(() -> {
                    try { if (pRef != null) pRef.destroy(); } catch (Throwable ignored) {}
                    try {
                        if (pRef != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && pRef.isAlive()) {
                            pRef.destroyForcibly();
                        }
                    } catch (Throwable ignored) {}
                }, 5500L, TimeUnit.MILLISECONDS);
                persistentOut.write(command);
                persistentOut.write("\nprintf '\\n%s\\n' '" + marker + "'\n");
                persistentOut.flush();
                StringBuilder out = new StringBuilder();
                String line;
                boolean reachedMarker = false;
                while ((line = persistentIn.readLine()) != null) {
                    if (marker.equals(line)) {
                        reachedMarker = true;
                        break;
                    }
                    if (out.length() < 262144) {
                        out.append(line).append("\n");
                    }
                }
                if (!reachedMarker) {
                    closePersistentShellLocked();
                    return null;
                }
                return out.toString().trim();
            } catch (Throwable e) {
                closePersistentShellLocked();
                long nowErr = System.currentTimeMillis();
                if (nowErr - lastExecErrLogMs > 15000L) {
                    lastExecErrLogMs = nowErr;
                    Logger.add("[Shizuku] Exec error: " + e.getMessage());
                }
                return null;
            } finally {
                if (killer != null) {
                    try { killer.cancel(false); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static final String DISP_WD_DIR = "/data/local/tmp/.termon_wd";
    private static final String DISP_WD_MARKER = "termon_disp_wd";
    private static final String BG_WD_MARKER = "termon_bg_wd";

    private static String resolveDispWatchdogPidPath(Context ctx) {
        if (RootHandler.isRooted()) {
            return "/data/adb/termon_disp_wd.pid";
        }
        return DISP_WD_DIR + "/tm_disp_wd.pid";
    }

    private static String resolveDownscaledPkgsPath() {
        if (RootHandler.isRooted()) {
            return "/data/adb/termon_downscaled_pkgs";
        }
        return DISP_WD_DIR + "/tm_downscaled_pkgs";
    }

    private static String resolveBgWatchdogPidPath() {
        if (RootHandler.isRooted()) {
            return "/data/adb/termon_bg_wd.pid";
        }
        return DISP_WD_DIR + "/tm_bg_wd.pid";
    }

    private static String resolveBgFrozenPkgsPath() {
        if (RootHandler.isRooted()) {
            return "/data/adb/termon_bg_frozen_pkgs";
        }
        return DISP_WD_DIR + "/tm_bg_frozen_pkgs";
    }

    private static String buildSafeKillDispWatchdogCmd(String pidPath) {
        String q = "'" + pidPath.replace("'", "'\\''") + "'";
        return "if [ -f " + q + " ]; then "
            + "p=$(cat " + q + " 2>/dev/null); "
            + "case \"$p\" in ''|*[!0-9]*) ;; *) "
            + "if [ -r \"/proc/$p/cmdline\" ] && grep -qa '" + DISP_WD_MARKER + "' \"/proc/$p/cmdline\" 2>/dev/null; then kill \"$p\" 2>/dev/null; fi ;; esac; "
            + "rm -f " + q + "; fi; ";
    }

    private static String buildLaunchDispWatchdogCmd(String pidPath) {
        String downscaledPath = resolveDownscaledPkgsPath();
        String qPid = "'" + pidPath.replace("'", "'\\''") + "'";
        String qDownscaled = "'" + downscaledPath.replace("'", "'\\''") + "'";
        String mkdirPrefix = (pidPath.startsWith(DISP_WD_DIR + "/") || downscaledPath.startsWith(DISP_WD_DIR + "/"))
            ? "mkdir -p -m 700 '" + DISP_WD_DIR + "' 2>/dev/null; "
            : "";
        String wdScript = "'echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null || echo $$ > /acct/tasks 2>/dev/null; "
            + "(umask 077; [ ! -L \"$1\" ] && echo $$ > \"$1\"); "
            + "miss=0; uninst=0; "
            + "while true; do "
            + "sleep 12; "
            + "if ! pm path com.ilmi.termon >/dev/null 2>&1; then uninst=1; break; fi; "
            + "if [ -z \"$(pidof com.ilmi.termon 2>/dev/null)\" ]; then "
            + "miss=$((miss+1)); [ \"$miss\" -ge 2 ] && break; "
            + "else miss=0; fi; "
            + "done; "
            + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; "
            + "if [ \"$uninst\" = \"1\" ] && [ -f \"$2\" ]; then "
            + "while IFS= read -r p; do "
            + "case \"$p\" in \"\"|*[!a-zA-Z0-9._]*) ;; *) cmd game reset \"$p\" 2>/dev/null; device_config delete game_overlay \"$p\" 2>/dev/null ;; esac; "
            + "done < \"$2\"; rm -f \"$2\"; fi; "
            + "rm -f \"$1\"' ";
        String wdArgs = DISP_WD_MARKER + " " + qPid + " " + qDownscaled;
        return buildSafeKillDispWatchdogCmd(pidPath)
            + mkdirPrefix
            + "if command -v setsid >/dev/null 2>&1; then "
            + "setsid sh -c " + wdScript + wdArgs + " </dev/null >/dev/null 2>&1 & "
            + "else "
            + "sh -c " + wdScript + wdArgs + " </dev/null >/dev/null 2>&1 & "
            + "fi; "
            + "(umask 077; [ ! -L " + qPid + " ] && { [ -s " + qPid + " ] || echo $! > " + qPid + "; }); true";
    }

    private static String buildSafeKillBgWatchdogCmd() {
        String q = "'" + resolveBgWatchdogPidPath().replace("'", "'\\''") + "'";
        return "if [ -f " + q + " ]; then "
            + "p=$(cat " + q + " 2>/dev/null); "
            + "case \"$p\" in ''|*[!0-9]*) ;; *) "
            + "if [ -r \"/proc/$p/cmdline\" ] && grep -qa '" + BG_WD_MARKER + "' \"/proc/$p/cmdline\" 2>/dev/null; then kill \"$p\" 2>/dev/null; fi ;; esac; "
            + "rm -f " + q + "; fi; ";
    }

    private static String buildLaunchBgWatchdogCmd() {
        String pidPath = resolveBgWatchdogPidPath();
        String pkgsPath = resolveBgFrozenPkgsPath();
        String qPid = "'" + pidPath.replace("'", "'\\''") + "'";
        String qPkgs = "'" + pkgsPath.replace("'", "'\\''") + "'";
        String mkdirPrefix = (pidPath.startsWith(DISP_WD_DIR + "/") || pkgsPath.startsWith(DISP_WD_DIR + "/"))
            ? "mkdir -p -m 700 '" + DISP_WD_DIR + "' 2>/dev/null; "
            : "";
        String wdScript = "'echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null || echo $$ > /acct/tasks 2>/dev/null; "
            + "(umask 077; [ ! -L \"$1\" ] && echo $$ > \"$1\"); "
            + "miss=0; "
            + "while true; do "
            + "sleep 12; "
            + "if ! pm path com.ilmi.termon >/dev/null 2>&1; then break; fi; "
            + "if [ -z \"$(pidof com.ilmi.termon 2>/dev/null)\" ]; then "
            + "miss=$((miss+1)); [ \"$miss\" -ge 2 ] && break; "
            + "else miss=0; fi; "
            + "done; "
            + "settings put global disable_window_blurs 0 2>/dev/null; "
            + "if [ -f \"$2\" ]; then "
            + "while IFS= read -r p; do "
            + "case \"$p\" in \"\"|*[!a-zA-Z0-9._]*) ;; *) am set-standby-bucket \"$p\" active 2>/dev/null ;; esac; "
            + "done < \"$2\"; rm -f \"$2\"; fi; "
            + "rm -f \"$1\"' ";
        String wdArgs = BG_WD_MARKER + " " + qPid + " " + qPkgs;
        return buildSafeKillBgWatchdogCmd()
            + mkdirPrefix
            + "if command -v setsid >/dev/null 2>&1; then "
            + "setsid sh -c " + wdScript + wdArgs + " </dev/null >/dev/null 2>&1 & "
            + "else "
            + "sh -c " + wdScript + wdArgs + " </dev/null >/dev/null 2>&1 & "
            + "fi; "
            + "(umask 077; [ ! -L " + qPid + " ] && { [ -s " + qPid + " ] || echo $! > " + qPid + "; }); true";
    }

    public static boolean runPriv(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return false;
        String wrapped = "(" + cmd + "); echo __TM_RC=$?";
        String out;
        if (RootHandler.isRooted()) {
            out = RootHandler.executeCommand(wrapped);
            if ((out == null || out.startsWith("Root not available") || out.startsWith("Error:"))
                && !RootHandler.isRooted() && isReady()) {
                out = exec(wrapped);
            }
        } else {
            out = exec(wrapped);
        }
        if (out == null || out.startsWith("Root not available") || out.startsWith("Error:")) {
            return false;
        }
        return out.contains("__TM_RC=0");
    }

    public static boolean applyGameDownscale(String pkg, float scale) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        if (pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return false;
        boolean reset = (scale >= 0.99f || scale < 0.30f);
        String sVal = String.format(Locale.US, "%.2f", scale);
        if (sVal.endsWith("0")) sVal = sVal.substring(0, sVal.length() - 1);
        StringBuilder cmd = new StringBuilder();
        cmd.append("ok=0; ");
        if (reset) {
            cmd.append("cmd game reset ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game mode standard ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game downscale disable ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("device_config delete game_overlay ").append(pkg).append(" 2>/dev/null && ok=1; ");
        } else if (Build.VERSION.SDK_INT >= 34) {
            cmd.append("device_config put game_overlay ").append(pkg).append(" mode=2,downscaleFactor=").append(sVal).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game set --mode 2 --downscale ").append(sVal).append(" ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game set --downscale ").append(sVal).append(" ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game mode 2 ").append(pkg).append(" 2>/dev/null; ");
        } else if (Build.VERSION.SDK_INT == 33) {
            cmd.append("device_config put game_overlay ").append(pkg).append(" mode=2,downscaleFactor=").append(sVal).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game set --mode 2 --downscale ").append(sVal).append(" ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game downscale ").append(sVal).append(" ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("cmd game mode 2 ").append(pkg).append(" 2>/dev/null; ");
        } else {
            cmd.append("cmd game downscale ").append(sVal).append(" ").append(pkg).append(" 2>/dev/null && ok=1; ");
            cmd.append("device_config put game_overlay ").append(pkg).append(" mode=2,downscaleFactor=").append(sVal).append(" 2>/dev/null && ok=1; ");
        }
        cmd.append("[ \"$ok\" = \"1\" ]");
        boolean ok = runPriv(cmd.toString());
        if (ok) {
            String downscaledPath = resolveDownscaledPkgsPath();
            String qDownscaled = "'" + downscaledPath.replace("'", "'\\''") + "'";
            String qTmp = "'" + downscaledPath.replace("'", "'\\''") + ".tmp.'$$";
            String mkdirPrefix = downscaledPath.startsWith(DISP_WD_DIR + "/")
                ? "mkdir -p -m 700 '" + DISP_WD_DIR + "' 2>/dev/null; "
                : "";
            if (reset) {
                runPriv("(umask 077; if [ -f " + qDownscaled + " ] && [ ! -L " + qDownscaled + " ]; then "
                    + "grep -vxF '" + pkg + "' " + qDownscaled + " > " + qTmp + " 2>/dev/null; "
                    + "mv " + qTmp + " " + qDownscaled + " 2>/dev/null; "
                    + "[ -s " + qDownscaled + " ] || rm -f " + qDownscaled + "; fi); true");
            } else {
                runPriv("(umask 077; " + mkdirPrefix
                    + "if [ ! -L " + qDownscaled + " ]; then touch " + qDownscaled + " 2>/dev/null; "
                    + "grep -qxF '" + pkg + "' " + qDownscaled + " 2>/dev/null || echo '" + pkg + "' >> " + qDownscaled + "; fi); true");
            }
        }
        return ok;
    }

    public static boolean applyTurboShizuku(boolean enable, String fgGamePkg) {
        if (!RootHandler.isRooted() && !isReady()) return false;
        boolean hasPkg = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && fgGamePkg != null && !fgGamePkg.isEmpty() && fgGamePkg.matches("^[a-zA-Z0-9._]+$");
        StringBuilder cmd = new StringBuilder();
        cmd.append("ok=0; ");
        cmd.append("cmd power set-fixed-performance-mode-enabled ").append(enable ? "true" : "false").append(" 2>/dev/null && ok=1; ");
        cmd.append("device_config put activity_manager_native_boot use_freezer true 2>/dev/null; ");
        if (hasPkg) {
            cmd.append("cmd game mode ").append(enable ? "performance " : "standard ").append(fgGamePkg).append(" 2>/dev/null && ok=1; ");
        }
        cmd.append("[ \"$ok\" = \"1\" ]");
        return runPriv(cmd.toString());
    }

    public static boolean applyFixedPerformance(boolean enable) {
        String cmd = "cmd power set-fixed-performance-mode-enabled " + (enable ? "true" : "false") + " 2>/dev/null";
        return runPriv(cmd);
    }

    public static int getShortSidePx(Context ctx) {
        if (ctx == null) return 0;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display d = wm.getDefaultDisplay();
                Point p = new Point();
                d.getRealSize(p);
                return Math.min(p.x, p.y);
            }
        } catch (Throwable ignored) {}
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return Math.min(dm.widthPixels, dm.heightPixels);
    }

    public static boolean isResolutionSafeToDownscale(Context ctx) {
        if (ctx == null) return false;
        lastAppCtx = ctx.getApplicationContext();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_PENDING_DISP_RESTORE, false)) {
            triggerPendingBootRestoreAsync(ctx);
            return true;
        }
        if (sp.getBoolean(KEY_RES_DOWNSCALED, false)) return true;
        return getShortSidePx(ctx) > 800;
    }

    public static boolean supportsPerGameResolution() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    public static String setPerGameResolutionWithVerify(Context ctx, String pkg, float scale) {
        if (ctx == null || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return Lang.t(ctx, "Invalid game package", "Paket game tidak valid");
        if (!supportsPerGameResolution()) return Lang.t(ctx, "ROM does not support downscale", "ROM tidak mendukung downscale");
        if (!RootHandler.isRooted() && !isReady()) return Lang.t(ctx, "Enable Shizuku or Root first", "Aktifkan Shizuku atau Root dulu");
        boolean reset = (scale >= 0.99f || scale < 0.30f);
        float prevScale = getSavedGameResolution(ctx, pkg);
        boolean ok = applyGameDownscale(pkg, scale);
        if (!ok) return Lang.t(ctx, "ROM does not support downscale", "ROM tidak mendukung downscale");
        if (!reset) {
            String sVal = String.format(Locale.US, "%.2f", scale);
            if (sVal.endsWith("0")) sVal = sVal.substring(0, sVal.length() - 1);
            String dcOut = RootHandler.isRooted()
                ? RootHandler.executeCommand("device_config get game_overlay " + pkg + " 2>/dev/null")
                : exec("device_config get game_overlay " + pkg + " 2>/dev/null");
            boolean verified = dcOut != null && (dcOut.contains(sVal) || dcOut.toLowerCase(Locale.US).contains("downscale"));
            if (!verified) {
                String cfgOut = RootHandler.isRooted()
                    ? RootHandler.executeCommand("cmd game list-configs " + pkg + " 2>/dev/null")
                    : exec("cmd game list-configs " + pkg + " 2>/dev/null");
                if (cfgOut != null) {
                    String lowCfg = cfgOut.toLowerCase(Locale.US);
                    if (lowCfg.contains(sVal.toLowerCase(Locale.US)) || lowCfg.contains("downscale")) {
                        verified = true;
                    }
                }
            }
            if (!verified && Build.VERSION.SDK_INT >= 33) {
                String modeOut = RootHandler.isRooted()
                    ? RootHandler.executeCommand("cmd game list-modes " + pkg + " 2>/dev/null")
                    : exec("cmd game list-modes " + pkg + " 2>/dev/null");
                if (modeOut != null && modeOut.toLowerCase(Locale.US).contains("unsupported")
                    && (dcOut == null || dcOut.trim().isEmpty() || "null".equalsIgnoreCase(dcOut.trim()))) {
                    return Lang.t(ctx, "This game is rejected by the system (unsupported)", "Game ini ditolak sistem (unsupported)");
                }
            }
        }
        SharedPreferences sp = ctx.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE);
        if (reset) {
            sp.edit().remove("res_" + pkg).apply();
        } else {
            sp.edit().putFloat("res_" + pkg, scale).apply();
        }
        if (Math.abs(prevScale - scale) >= 0.01f) {
            runPriv("am force-stop " + pkg + " 2>/dev/null; true");
        }
        return "";
    }

    public static float getSavedGameResolution(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return 1.0f;
        return ctx.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).getFloat("res_" + pkg, 1.0f);
    }

    public static int countActiveGameResolutions(Context ctx) {
        if (ctx == null) return 0;
        int n = 0;
        for (java.util.Map.Entry<String, ?> e : ctx.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).getAll().entrySet()) {
            if (e.getKey() != null && e.getKey().startsWith("res_") && e.getValue() instanceof Float) {
                if (((Float) e.getValue()) < 0.99f) n++;
            }
        }
        return n;
    }

    public static boolean relaunchGamePackage(Context ctx, String pkg) {
        if (ctx == null || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return false;
        runPriv("am force-stop " + pkg + " 2>/dev/null; true");
        try { Thread.sleep(220L); } catch (Throwable ignored) {}
        return AntiFpsDropEngine.launchFullscreenApp(ctx, pkg);
    }

    public static int getSavedGameTargetHz(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return 0;
        return ctx.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).getInt("hz_" + pkg, 0);
    }

    public static int getSavedGameMode(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return -1;
        return ctx.getSharedPreferences("termon_game_profiles", Context.MODE_PRIVATE).getInt("mode_" + pkg, -1);
    }

    public static void setSavedGameMode(Context ctx, String pkg, int modeSlot) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        ctx.getSharedPreferences("termon_game_profiles", Context.MODE_PRIVATE).edit().putInt("mode_" + pkg, modeSlot).apply();
    }

    public static final int DISPLAY_MODE_NORMAL = 0;
    public static final int DISPLAY_MODE_TABLET = 1;
    public static final int DISPLAY_MODE_43 = 2;

    public static int getSavedGameDisplayMode(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return DISPLAY_MODE_NORMAL;
        SharedPreferences sp = ctx.getSharedPreferences("termon_game_profiles", Context.MODE_PRIVATE);
        if (sp.contains("disp_mode_" + pkg)) {
            int m = sp.getInt("disp_mode_" + pkg, DISPLAY_MODE_NORMAL);
            return (m >= 0 && m <= 2) ? m : DISPLAY_MODE_NORMAL;
        }
        return sp.getBoolean("ratio43_" + pkg, false) ? DISPLAY_MODE_43 : DISPLAY_MODE_NORMAL;
    }

    public static void setSavedGameDisplayMode(Context ctx, String pkg, int mode) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        int safe = (mode >= 0 && mode <= 2) ? mode : DISPLAY_MODE_NORMAL;
        ctx.getSharedPreferences("termon_game_profiles", Context.MODE_PRIVATE).edit()
            .putInt("disp_mode_" + pkg, safe)
            .putBoolean("ratio43_" + pkg, safe != DISPLAY_MODE_NORMAL)
            .apply();
    }

    public static boolean getSavedGameRatio43(Context ctx, String pkg) {
        return getSavedGameDisplayMode(ctx, pkg) != DISPLAY_MODE_NORMAL;
    }

    public static void setSavedGameRatio43(Context ctx, String pkg, boolean enable) {
        setSavedGameDisplayMode(ctx, pkg, enable ? DISPLAY_MODE_43 : DISPLAY_MODE_NORMAL);
    }

    private static int[] readPhysicalDisplay(Context ctx) {
        int physShort = 0;
        int physLong = 0;
        int physDpi = 0;
        try {
            String out = RootHandler.isRooted()
                ? RootHandler.executeCommand("wm size 2>/dev/null; wm density 2>/dev/null")
                : exec("wm size 2>/dev/null; wm density 2>/dev/null");
            if (out != null) {
                for (String line : out.split("\r?\n")) {
                    String low = line.trim().toLowerCase(Locale.US);
                    if (low.startsWith("physical size:")) {
                        String val = low.substring("physical size:".length()).trim();
                        String[] parts = val.split("x");
                        if (parts.length == 2) {
                            int w = Integer.parseInt(parts[0].trim());
                            int h = Integer.parseInt(parts[1].trim());
                            if (w > 0 && h > 0) {
                                physShort = Math.min(w, h);
                                physLong = Math.max(w, h);
                            }
                        }
                    } else if (low.startsWith("physical density:")) {
                        String val = low.substring("physical density:".length()).trim();
                        int d = Integer.parseInt(val);
                        if (d > 0) physDpi = d;
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (physShort <= 0 || physLong <= 0) {
            try {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                Point p = new Point();
                if (wm != null) wm.getDefaultDisplay().getRealSize(p);
                int w = p.x > 0 ? p.x : ctx.getResources().getDisplayMetrics().widthPixels;
                int h = p.y > 0 ? p.y : ctx.getResources().getDisplayMetrics().heightPixels;
                physShort = Math.min(w, h);
                physLong = Math.max(w, h);
            } catch (Throwable ignored) {}
        }
        if (physDpi <= 0) {
            physDpi = ctx.getResources().getDisplayMetrics().densityDpi;
        }
        return new int[]{physShort, physLong, physDpi};
    }

    public static boolean applyRatio43(Context ctx, boolean enable) {
        return applyDisplayMode(ctx, enable ? DISPLAY_MODE_43 : DISPLAY_MODE_NORMAL);
    }

    public static Boolean readDesktopSystemFlagsState() {
        if (!RootHandler.isRooted() && !isReady()) return null;
        String out = RootHandler.isRooted()
            ? RootHandler.executeCommand("settings get global enable_freeform_support 2>/dev/null")
            : exec("settings get global enable_freeform_support 2>/dev/null");
        if (out == null) return null;
        String trimmed = out.trim();
        if ("1".equals(trimmed) || "true".equalsIgnoreCase(trimmed)) return Boolean.TRUE;
        if ("0".equals(trimmed) || "false".equalsIgnoreCase(trimmed) || "null".equalsIgnoreCase(trimmed)) return Boolean.FALSE;
        return null;
    }

    public static boolean enableDesktopSystemFlags(boolean enable) {
        if (!RootHandler.isRooted() && !isReady()) return false;
        String v = enable ? "1" : "0";
        String cmd = "settings put global enable_freeform_support " + v + " 2>/dev/null"
            + " && settings put global force_resizable_activities " + v + " 2>/dev/null"
            + " && settings put global enable_non_resizable_multi_window " + v + " 2>/dev/null"
            + " && settings put global force_desktop_mode_on_external_displays " + v + " 2>/dev/null";
        boolean ok = runPriv(cmd);
        if (!ok) return false;
        Boolean verified = readDesktopSystemFlagsState();
        return verified == null || verified == enable;
    }

    public static boolean isWithinDisplayGraceWindow(Context ctx) {
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        long appliedMs = sp.getLong("ratio43_applied_ms", 0L);
        if (appliedMs <= 0L) return false;
        long elapsed = android.os.SystemClock.elapsedRealtime() - appliedMs;
        return elapsed >= 0L && elapsed < 8000L;
    }

    public static boolean applyDisplayMode(Context ctx, int mode) {
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        int effMode = (mode != DISPLAY_MODE_NORMAL) ? DISPLAY_MODE_TABLET : DISPLAY_MODE_NORMAL;
        if (effMode == DISPLAY_MODE_NORMAL) {
            boolean pendingDisp = sp.getBoolean(KEY_PENDING_DISP_RESTORE, false);
            if (!sp.getBoolean("ratio43_active", false) && !pendingDisp) return true;
            if (!RootHandler.isRooted() && !isReady()) return false;
            String pidPath = resolveDispWatchdogPidPath(ctx);
            boolean ok = runPriv(buildSafeKillDispWatchdogCmd(pidPath) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true");
            if (ok) {
                sp.edit()
                    .putBoolean("ratio43_active", false)
                    .putBoolean(KEY_PENDING_DISP_RESTORE, false)
                    .putInt("active_disp_mode", DISPLAY_MODE_NORMAL)
                    .remove("ratio43_applied_ms")
                    .apply();
            }
            return ok;
        }
        if (!RootHandler.isRooted() && !isReady()) return false;
        if (sp.getBoolean("ratio43_active", false) && sp.getInt("active_disp_mode", DISPLAY_MODE_NORMAL) == DISPLAY_MODE_TABLET) {
            sp.edit().putLong("ratio43_applied_ms", android.os.SystemClock.elapsedRealtime()).apply();
            return true;
        }
        try {
            int[] phys = readPhysicalDisplay(ctx);
            int physShort = phys[0];
            int physLong = phys[1];
            if (physShort <= 0 || physLong <= 0) return false;
            int targetShort = Math.round(physLong * 0.75f);
            if ((targetShort & 1) == 1) targetShort++;
            if (targetShort < physShort) targetShort = physShort;
            if (targetShort > physLong) targetShort = physLong;
            boolean prevRatio43 = sp.getBoolean("ratio43_active", false);
            int prevDispMode = sp.getInt("active_disp_mode", DISPLAY_MODE_NORMAL);
            long prevAppliedMs = sp.getLong("ratio43_applied_ms", 0L);
            sp.edit()
                .putBoolean("ratio43_active", true)
                .putInt("active_disp_mode", DISPLAY_MODE_TABLET)
                .putLong("ratio43_applied_ms", android.os.SystemClock.elapsedRealtime())
                .commit();
            boolean ok = runPriv("wm size " + targetShort + "x" + physLong + " 2>/dev/null");
            if (!ok) {
                SharedPreferences.Editor rb = sp.edit()
                    .putBoolean("ratio43_active", prevRatio43)
                    .putInt("active_disp_mode", prevDispMode);
                if (prevAppliedMs > 0L) rb.putLong("ratio43_applied_ms", prevAppliedMs);
                else rb.remove("ratio43_applied_ms");
                rb.commit();
                return false;
            }
            String pidPath = resolveDispWatchdogPidPath(ctx);
            String wdCmd = buildLaunchDispWatchdogCmd(pidPath);
            if (RootHandler.isRooted()) com.ilmi.termon.RootShell.cmd(wdCmd);
            else runPriv(wdCmd);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean getSavedGameAutoBoost(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return true;
        return ctx.getSharedPreferences("termon_game_profiles", Context.MODE_PRIVATE).getBoolean("boost_" + pkg, true);
    }

    public static void setSavedGameAutoBoost(Context ctx, String pkg, boolean enabled) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        ctx.getSharedPreferences("termon_game_profiles", Context.MODE_PRIVATE).edit().putBoolean("boost_" + pkg, enabled).apply();
    }

    public static void setSavedGameTargetHz(Context ctx, String pkg, int hz) {
        if (ctx == null || pkg == null) return;
        SharedPreferences sp = ctx.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE);
        if (hz <= 0) sp.edit().remove("hz_" + pkg).apply();
        else sp.edit().putInt("hz_" + pkg, hz).apply();
    }

    public static int countConfiguredGameProfiles(Context ctx) {
        if (ctx == null) return 0;
        java.util.Set<String> pkgs = new HashSet<>();
        for (java.util.Map.Entry<String, ?> e : ctx.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).getAll().entrySet()) {
            String k = e.getKey();
            if (k == null) continue;
            if (k.startsWith("res_") && e.getValue() instanceof Float && ((Float) e.getValue()) < 0.99f) {
                pkgs.add(k.substring(4));
            } else if (k.startsWith("hz_") && e.getValue() instanceof Integer && ((Integer) e.getValue()) > 0) {
                pkgs.add(k.substring(3));
            }
        }
        return pkgs.size();
    }

    public static boolean applyGameFpsCap(String pkg, int targetHz) {
        if (Build.VERSION.SDK_INT < 34 || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return false;
        if (!RootHandler.isRooted() && !isReady()) return false;
        if (targetHz >= 30 && targetHz <= 144) {
            return runPriv("cmd game set --mode 2 --fps " + targetHz + " " + pkg + " 2>/dev/null || cmd game set --fps " + targetHz + " " + pkg + " 2>/dev/null");
        }
        return false;
    }

    public static void applyAutoGameBackgroundRestrict(Context ctx, boolean enable, String activeGamePkg) {
        if (ctx == null) return;
        if (!RootHandler.isRooted() && !isReady()) return;
        if (!enable && ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE).getBoolean(KEY_BG_FROZEN, false)) {
            return;
        }
        StringBuilder cmd = new StringBuilder();
        Set<String> whitelist = buildSafeWhitelist(ctx, activeGamePkg);
        PackageManager pm = ctx.getPackageManager();
        try {
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            int count = 0;
            for (ApplicationInfo ai : apps) {
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                String pkg = ai.packageName;
                if (pkg == null || whitelist.contains(pkg) || !pkg.matches("^[a-zA-Z0-9._]+$")) continue;
                cmd.append("am set-standby-bucket ").append(pkg).append(enable ? " restricted 2>/dev/null; " : " active 2>/dev/null; ");
                count++;
                if (count >= 45) break;
            }
        } catch (Throwable ignored) {}
        if (cmd.length() > 0) {
            cmd.append("true");
            runPriv(cmd.toString());
        }
    }

    public static int getPanelMaxRefreshHz(Context ctx) {
        int maxHz = 60;
        if (ctx == null) return maxHz;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.getDefaultDisplay() != null) {
                Display d = wm.getDefaultDisplay();
                maxHz = Math.max(maxHz, Math.round(d.getRefreshRate()));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Display.Mode[] modes = d.getSupportedModes();
                    if (modes != null) {
                        for (Display.Mode m : modes) {
                            int r = Math.round(m.getRefreshRate());
                            if (r > maxHz && r <= 165) maxHz = r;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return maxHz;
    }

    public static boolean panelSupportsHz(Context ctx, int targetHz) {
        if (ctx == null) return false;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.getDefaultDisplay() != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Display.Mode[] modes = wm.getDefaultDisplay().getSupportedModes();
                if (modes != null) {
                    for (Display.Mode m : modes) {
                        int r = Math.round(m.getRefreshRate());
                        if (Math.abs(r - targetHz) <= 3) return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean setAndVerifyRefreshRate(int hz) {
        if (!RootHandler.isRooted() && !isReady()) return false;
        int clamped = Math.max(60, Math.min(144, hz));
        String v = clamped + ".0";
        String cmd = "settings put system peak_refresh_rate " + v + " 2>/dev/null"
            + " && settings put system min_refresh_rate " + v + " 2>/dev/null"
            + " && settings put system user_refresh_rate " + v + " 2>/dev/null";
        boolean ok = runPriv(cmd);
        if (!ok) {
            AdaptiveRefresh.setRate(clamped);
        }
        String check = RootHandler.isRooted()
            ? RootHandler.executeCommand("settings get system peak_refresh_rate 2>/dev/null")
            : exec("settings get system peak_refresh_rate 2>/dev/null");
        if (check != null) {
            try {
                float actual = Float.parseFloat(check.trim());
                return Math.abs(actual - clamped) <= 3.0f;
            } catch (Throwable ignored) {}
        }
        return ok;
    }

    public static int getResolutionPresetLevel(Context ctx) {
        if (ctx == null) return 0;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        int lvl = sp.getInt(KEY_RES_PRESET, sp.getBoolean(KEY_RES_DOWNSCALED, false) ? 1 : 0);
        if (lvl < 0 || lvl >= RES_SCALES.length) lvl = 0;
        return lvl;
    }

    public static String getResolutionPresetLabel(Context ctx) {
        int lvl = getResolutionPresetLevel(ctx);
        return lvl == 0 ? Lang.t(ctx, "Default", "Bawaan") : RES_LABELS[lvl];
    }

    public static String cyclePerAppResolutionPreset(Context ctx, String targetPkg) {
        if (ctx == null) return Lang.t("Context unavailable", "Konteks tidak tersedia");
        boolean priv = RootHandler.isRooted() || isReady();
        if (!priv) return Lang.t(ctx, "Requires Root or Shizuku", "Butuh Root atau Shizuku");
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            boolean cur = sp.getBoolean(KEY_RES_DOWNSCALED, false);
            return applySafeResolutionDownscale(ctx, !cur);
        }
        int curLvl = getResolutionPresetLevel(ctx);
        int nextLvl = (curLvl + 1) % RES_SCALES.length;
        String prevPkg = sp.getString(KEY_RES_TARGET_PKG, "");
        boolean fgIsGame = targetPkg != null && targetPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, targetPkg);
        boolean prevIsGame = prevPkg != null && prevPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, prevPkg);
        String safeTarget = fgIsGame ? targetPkg : (prevIsGame ? prevPkg : "");
        if (nextLvl == 0) {
            boolean ok = true;
            if (prevIsGame) ok = applyGameDownscale(prevPkg, 1.0f) && ok;
            if (fgIsGame && !targetPkg.equals(prevPkg)) ok = applyGameDownscale(targetPkg, 1.0f) && ok;
            if (!ok) {
                return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
            }
            sp.edit()
                .putInt(KEY_RES_PRESET, 0)
                .putBoolean(KEY_RES_DOWNSCALED, false)
                .putBoolean(KEY_PENDING_DISP_RESTORE, false)
                .remove(KEY_RES_TARGET_PKG)
                .apply();
            return "";
        }
        if (safeTarget.isEmpty()) {
            return Lang.t(ctx, "Open a game first to change resolution", "Buka game dulu untuk ubah resolusi");
        }
        float scale = RES_SCALES[nextLvl];
        if (applyGameDownscale(safeTarget, scale)) {
            sp.edit()
                .putInt(KEY_RES_PRESET, nextLvl)
                .putBoolean(KEY_RES_DOWNSCALED, true)
                .putString(KEY_RES_TARGET_PKG, safeTarget)
                .apply();
            return "";
        }
        return Lang.t(ctx, "Failed to apply resolution ", "Gagal menerapkan resolusi ") + (nextLvl == 0 ? Lang.t(ctx, "Default", "Bawaan") : RES_LABELS[nextLvl]);
    }

    public static String applySafeResolutionDownscale(Context ctx, boolean enable) {
        if (ctx == null) return Lang.t("Context unavailable", "Konteks tidak tersedia");
        boolean priv = RootHandler.isRooted() || isReady();
        if (!priv) return Lang.t(ctx, "Requires Root or Shizuku", "Butuh Root atau Shizuku");
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            String fgPkg = GameDetector.getForegroundPackage(ctx);
            String savedPkg = sp.getString(KEY_RES_TARGET_PKG, "");
            boolean fgIsGame = fgPkg != null && fgPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, fgPkg);
            boolean savedIsGame = savedPkg != null && savedPkg.matches("^[a-zA-Z0-9._]+$") && GameDetector.isGamePackage(ctx, savedPkg);
            if (!enable && savedIsGame) {
                boolean gameOk = applyGameDownscale(savedPkg, 1.0f);
                boolean ok = runPriv(buildSafeKillDispWatchdogCmd(resolveDispWatchdogPidPath(ctx)) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true") && gameOk;
                if (!ok) {
                    return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
                }
                sp.edit()
                    .putBoolean(KEY_RES_DOWNSCALED, false)
                    .putInt(KEY_RES_PRESET, 0)
                    .putBoolean(KEY_PENDING_DISP_RESTORE, false)
                    .remove(KEY_RES_TARGET_PKG)
                    .apply();
                return Lang.t(ctx, "Game resolution reset to default", "Resolusi game kembali bawaan");
            }
            if (enable && (fgIsGame || savedIsGame)) {
                String target = fgIsGame ? fgPkg : savedPkg;
                if (applyGameDownscale(target, 0.75f)) {
                    sp.edit().putBoolean(KEY_RES_DOWNSCALED, true).putInt(KEY_RES_PRESET, 1).putString(KEY_RES_TARGET_PKG, target).apply();
                    return Lang.t(ctx, "Safe 0.75x Game Downscale", "Downscale Game 0.75x Aman");
                }
            }
        }
        if (!enable) {
            boolean ok = runPriv(buildSafeKillDispWatchdogCmd(resolveDispWatchdogPidPath(ctx)) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true");
            if (!ok) {
                return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
            }
            sp.edit()
                .putBoolean(KEY_RES_DOWNSCALED, false)
                .putInt(KEY_RES_PRESET, 0)
                .putBoolean(KEY_PENDING_DISP_RESTORE, false)
                .remove(KEY_RES_TARGET_PKG)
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
            String pidPath = resolveDispWatchdogPidPath(ctx);
            boolean prevDownscaled = sp.getBoolean(KEY_RES_DOWNSCALED, false);
            sp.edit().putBoolean(KEY_RES_DOWNSCALED, true).commit();
            if (runPriv("wm size " + sizeArg + " 2>/dev/null && wm density " + targetDpi + " 2>/dev/null")) {
                String wdCmd = buildLaunchDispWatchdogCmd(pidPath);
                if (RootHandler.isRooted()) com.ilmi.termon.RootShell.cmd(wdCmd);
                else runPriv(wdCmd);
                return targetShort + Lang.t(ctx, "p Safe", "p Aman");
            }
            sp.edit().putBoolean(KEY_RES_DOWNSCALED, prevDownscaled).commit();
        } catch (Throwable e) {
            Logger.add("[Shizuku] Safe downscale error: " + e.getMessage());
        }
        return Lang.t(ctx, "Failed to change resolution", "Gagal ubah resolusi");
    }

    public static void resetResolution(Context ctx) {
        if (ctx == null) return;
        lastAppCtx = ctx.getApplicationContext();
        if (!RootHandler.isRooted() && !isReady()) return;
        boolean ok = runPriv(buildSafeKillDispWatchdogCmd(resolveDispWatchdogPidPath(ctx)) + "wm size reset 2>/dev/null; wm density reset 2>/dev/null; true");
        if (ok) {
            ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_RES_DOWNSCALED, false)
                .putInt(KEY_RES_PRESET, 0)
                .putBoolean(KEY_PENDING_DISP_RESTORE, false)
                .remove(KEY_RES_TARGET_PKG)
                .apply();
        }
    }

    public static boolean applyBackgroundFreezeAndAntiStutter(Context ctx, boolean enable, String activeGamePkg) {
        if (ctx == null) return false;
        if (!RootHandler.isRooted() && !isReady()) return false;
        String bgFrozenPath = resolveBgFrozenPkgsPath();
        String qBgFrozen = "'" + bgFrozenPath.replace("'", "'\\''") + "'";
        StringBuilder cmd = new StringBuilder();
        java.util.List<String> frozenPkgs = new java.util.ArrayList<>();
        if (enable) {
            cmd.append("device_config put activity_manager_native_boot use_freezer true 2>/dev/null; ")
               .append("settings put global disable_window_blurs 1 2>/dev/null; ");
        } else {
            cmd.append(buildSafeKillBgWatchdogCmd())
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
        boolean ok = runPriv(cmd.toString());
        if (ok) {
            ctx.getSharedPreferences(PREFS_SIDEBAR, Context.MODE_PRIVATE).edit().putBoolean(KEY_BG_FROZEN, enable).apply();
            if (enable) {
                String mkdirPrefix = bgFrozenPath.startsWith(DISP_WD_DIR + "/")
                    ? "mkdir -p -m 700 '" + DISP_WD_DIR + "' 2>/dev/null; "
                    : "";
                StringBuilder wdCmd = new StringBuilder();
                wdCmd.append("(umask 077; ").append(mkdirPrefix)
                     .append("if [ ! -L ").append(qBgFrozen).append(" ]; then : > ").append(qBgFrozen);
                for (String fp : frozenPkgs) {
                    wdCmd.append("; echo '").append(fp).append("' >> ").append(qBgFrozen);
                }
                wdCmd.append("; fi) 2>/dev/null; ");
                wdCmd.append(buildLaunchBgWatchdogCmd());
                runPriv(wdCmd.toString());
            }
        }
        return ok;
    }

    private static Set<String> buildSafeWhitelist(Context ctx, String activeGamePkg) {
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
        return runPriv(cmd);
    }

    public static boolean reviveAccessibility(Context ctx) {
        if (ctx == null) return false;
        String svc = ctx.getPackageName() + "/com.ilmi.termon.service.TermonAccessibilityService";
        String cmd = "cur=$(settings get secure enabled_accessibility_services 2>/dev/null); "
            + "case \"$cur\" in *\"" + svc + "\"* ) ;; ''|null) settings put secure enabled_accessibility_services \"" + svc + "\" ;; "
            + "*) settings put secure enabled_accessibility_services \"$cur:" + svc + "\" ;; esac; "
            + "settings put secure accessibility_enabled 1 2>/dev/null; true";
        return runPriv(cmd);
    }
}
