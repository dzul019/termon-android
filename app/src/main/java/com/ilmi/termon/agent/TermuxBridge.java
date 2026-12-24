package com.ilmi.termon.agent;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

public final class TermuxBridge {
    public static final String TERMUX_PKG = "com.termux";
    public static final String ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND";
    public static final String SERVICE_CLASS = "com.termux.app.RunCommandService";
    public static final String EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH";
    public static final String EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS";
    public static final String EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR";
    public static final String EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND";
    public static final String EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT";
    public static final String EXTRA_COMMAND_LABEL = "com.termux.RUN_COMMAND_COMMAND_LABEL";
    public static final String EXTRA_PLUGIN_RESULT_BUNDLE = "result";
    public static final String PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND";
    public static final String DEFAULT_TERMUX_BIN = "/data/data/com.termux/files/usr/bin/bash";
    public static final String DEFAULT_TERMUX_HOME = "/data/data/com.termux/files/home";
    public static final String ISOLATED_WORKDIR = "/data/data/com.termux/files/home/.termon_work";
    public static final String ALLOW_EXTERNAL_SETUP_CMD = "mkdir -p ~/.termux && { awk -F= '/^[[:space:]]*allow-external-apps[[:space:]]*=/{v=$2} END{gsub(/^[[:space:]]+|[[:space:]\\r]+$/,\"\",v); exit (v==\"true\"?0:1)}' ~/.termux/termux.properties 2>/dev/null || printf '\\nallow-external-apps=true\\n' >> ~/.termux/termux.properties; } && termux-reload-settings";
    private static final String RESULT_ACTION_PREFIX = "com.ilmi.termon.TERMUX_RESULT_";
    private static final AtomicInteger EXEC_SEQ = new AtomicInteger(100);
    private static final int MAX_OUTPUT_CHARS = 16000;
    private static final long TIMEOUT_MS = 72000L;
    private static final Pattern PARENT_TRAVERSAL_PAT = Pattern.compile("(^|[/\\s'\"=])\\.\\.([/\\s'\"]|$)");
    private static final Pattern HOME_ESCAPE_PAT = Pattern.compile("(?i)(?:^|[\\s;&|\\n\\r])(?:cd(?:[ \\t]*(?:$|[;&|\\n\\r])|\\s+['\"]?(?:~|\\$home|\\$\\{home\\}|/|\\.{2}))|pushd\\b|ln\\s+[^;&|\\n\\r]*-s\\b)");
    private static final Pattern ENV_DUMP_SEG_PAT = Pattern.compile("(?i)^(?:(?:command|builtin|exec)\\s+)*(?:env(?:\\s|$)|printenv(?:\\s|$)|export\\s+-p(?:\\s|$)|declare\\s+-p(?:\\s|$)|set(?:\\s*$)|compgen\\s+-v(?:\\s|$))");
    private static final Pattern UNSAFE_EXPORT_PAT = Pattern.compile("(?i)\\bexport\\s+(?!(?:PYTHONPATH|NODE_ENV|LANG|LC_ALL|CC|CXX|CFLAGS|CXXFLAGS|LDFLAGS|RUSTFLAGS|GOFLAGS|PIP_NO_CACHE_DIR)=)[A-Za-z_]");
    private static final Pattern DANGEROUS_SHELL_PAT = Pattern.compile(
        "(?i)(?:\\$ifs\\b|/proc/|-exec\\b|\\bawk\\b[^;&|\\n\\r]*(?:\\bsystem\\s*\\(|\\bENVIRON\\b)|\\bbase64\\s+(?:-[a-z]*d|--decode)\\b|\\bxxd\\s+-r\\b|\\bprintf\\s+['\"][^'\"]*\\\\[x0-7]|\\|\\s*(?:env\\s+|busybox\\s+)?(?:/[\\w./-]+/)?(?:sh|bash|ash|dash|zsh)\\b|\\b(?:sh|bash|ash|dash|zsh)\\s*<<<|(?:^|[;&|\\n\\r])[ \\t]*(?:source|\\.)\\s+|\\brm\\s+(?:-[a-zA-Z]+\\s+)*(?:-[a-z]*r[a-z]*\\s+-[a-z]*f|-[a-z]*f[a-z]*\\s+-[a-z]*r|-[a-z]*(?:rf|fr)[a-z]*)[^;&|\\n\\r]*(?:\\s+/|\\s+~|\\s+\\$home|\\s+\\.\\.))"
    );
    private static final Pattern QUOTE_SPLIT_OBFUSCATION_PAT = Pattern.compile("(?i)(?:r['\"]{2}m|s['\"]{2}u|c['\"]{2}hmod|e['\"]{2}val|e['\"]{2}nv|b['\"]{2}ash|s['\"]{2}h|\\.['\"]{2}termux|\\.['\"]{2}ssh|\\.['\"]{2}\\.)");

    private TermuxBridge() {
    }

    public static boolean isTermuxInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            ctx.getPackageManager().getPackageInfo(TERMUX_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasRunCommandPermission(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        return ctx.checkSelfPermission(PERMISSION_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED;
    }

    private static String validateTermuxSafety(String cmd) {
        String lowRaw = cmd.toLowerCase(Locale.ROOT).trim();
        if (lowRaw.isEmpty()) return "Perintah kosong.";
        String low = lowRaw.replaceAll("[ \t]+", " ");
        String[] blockedSubstrings = {
            "/.ssh", "~/.ssh", "~/.s*", ".termux/termux.properties", ".config/gh", "gh auth token",
            "termon-dev", "termon-android", ".keystore", ".jks", "id_rsa", "id_ed25519",
            "rm -rf /", "rm -rf ~", "rm -rf $home", "rm -rf /sdcard", "rm -rf /storage",
            "mkfs", "dd if=", ":(){", "chmod 777", "git push --force", "git push -f",
            "| sh", "| bash", "|bash", "|sh", "base64 -d", "base64 --decode", "eval ",
            "su -c", "sudo ", "/data/data/com.ilmi.termon", "/usr/bin/env", "/proc/self/environ",
            "process.env", "keys %env"
        };
        for (String b : blockedSubstrings) {
            if (low.contains(b)) {
                return "Diblokir oleh pagar keamanan Termux: pola sensitif/berbahaya '" + b + "' tidak diizinkan.";
            }
        }
        String[] segs = lowRaw.split("[;\n\r|&()`<>]+");
        for (String seg : segs) {
            String st = seg.replaceAll("[ \t]+", " ").trim();
            if (ENV_DUMP_SEG_PAT.matcher(st).find()) {
                return "Diblokir oleh pagar keamanan Termux: dump environment penuh tidak diizinkan.";
            }
        }
        if (PARENT_TRAVERSAL_PAT.matcher(cmd).find() || HOME_ESCAPE_PAT.matcher(cmd).find()) {
            return "Diblokir oleh pagar keamanan Termux: akses keluar workspace isolasi (.termon_work) tidak diizinkan.";
        }
        if (UNSAFE_EXPORT_PAT.matcher(cmd).find() || DANGEROUS_SHELL_PAT.matcher(cmd).find()) {
            return "Diblokir oleh pagar keamanan Termux: pola shell/eksekusi berisiko tidak diizinkan.";
        }
        if (QUOTE_SPLIT_OBFUSCATION_PAT.matcher(cmd).find()) {
            return "Diblokir oleh pagar keamanan Termux: pola obfuskasi tanda kutip tidak diizinkan.";
        }
        return null;
    }

    private static String truncateHeadTail(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.length() <= MAX_OUTPUT_CHARS) return t;
        int head = MAX_OUTPUT_CHARS / 2;
        int tail = MAX_OUTPUT_CHARS - head;
        return t.substring(0, head)
            + "\n... [output dipotong " + (t.length() - MAX_OUTPUT_CHARS) + " karakter] ...\n"
            + t.substring(t.length() - tail);
    }

    public static String runCommand(Context ctx, String command, boolean background) {
        return runCommandInternal(ctx, command, background, false, null);
    }

    public static String runCommandValidated(Context ctx, String command, boolean background) {
        return runCommandInternal(ctx, command, background, true, null);
    }

    public static String runCommandValidated(Context ctx, String command, boolean background, AtomicBoolean cancelToken) {
        return runCommandInternal(ctx, command, background, true, cancelToken);
    }

    private static String runCommandInternal(Context ctx, String command, boolean background, boolean alreadyValidated, AtomicBoolean cancelToken) {
        if (ctx == null || command == null || command.trim().isEmpty()) {
            return "[ERROR] Perintah Termux kosong.";
        }
        Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        String cleanCmd = command.trim();
        if (!alreadyValidated) {
            SentinelPolicy.Decision decision = SafetyGuard.getInstance().validateCommand("termux " + cleanCmd);
            if (!decision.allowed) {
                return "[SENTINEL BLOCKED] " + decision.reason;
            }
        }
        String localBlock = validateTermuxSafety(cleanCmd);
        if (localBlock != null) {
            AgentAuditLog.record("TIER3_BLOCKED", "termux_run", "BLOCKED", CredentialProxy.sanitizeForContext(cleanCmd));
            return "[TERMUX GUARD BLOCKED] " + localBlock;
        }
        if (!isTermuxInstalled(appCtx)) {
            return "[TermuxBridge] Termux belum terpasang (opsional). Pasang Termux dari F-Droid/GitHub jika ingin memakai bridge RUN_COMMAND.";
        }
        if (!hasRunCommandPermission(appCtx)) {
            return "[TermuxBridge] Izin com.termux.permission.RUN_COMMAND belum diberikan di Pengaturan Aplikasi.";
        }

        int execId = EXEC_SEQ.incrementAndGet();
        String secretToken = UUID.randomUUID().toString().replace("-", "");
        String resultAction = RESULT_ACTION_PREFIX + execId + "_" + secretToken;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Bundle> resultRef = new AtomicReference<>();

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent != null && resultAction.equals(intent.getAction())) {
                    Bundle b = intent.getBundleExtra(EXTRA_PLUGIN_RESULT_BUNDLE);
                    if (b == null) b = intent.getExtras();
                    resultRef.set(b != null ? b : new Bundle());
                    latch.countDown();
                }
            }
        };

        PendingIntent pendingIntent = null;
        try {
            IntentFilter filter = new IntentFilter(resultAction);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                appCtx.registerReceiver(receiver, filter);
            }

            Intent callbackIntent = new Intent(resultAction);
            callbackIntent.setPackage(appCtx.getPackageName());
            int piFlags = PendingIntent.FLAG_ONE_SHOT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                piFlags |= PendingIntent.FLAG_MUTABLE;
            }
            pendingIntent = PendingIntent.getBroadcast(appCtx, execId, callbackIntent, piFlags);

            String pidFile = ISOLATED_WORKDIR + "/.termon_cmd_" + execId + ".pid";
            String wrappedCmd = "mkdir -p '" + ISOLATED_WORKDIR + "' && cd '" + ISOLATED_WORKDIR + "' && "
                + "export DEBIAN_FRONTEND=noninteractive NO_COLOR=1 TERM=dumb; "
                + "echo $$ > " + shellQuote(pidFile) + "; "
                + "trap " + shellQuote("rm -f " + shellQuote(pidFile)) + " EXIT; "
                + "if command -v timeout >/dev/null 2>&1; then timeout -k 5 60 bash -c " + shellQuote(cleanCmd) + "; "
                + "else bash -c " + shellQuote(cleanCmd) + "; fi";

            Intent intent = new Intent();
            intent.setClassName(TERMUX_PKG, SERVICE_CLASS);
            intent.setAction(ACTION_RUN_COMMAND);
            Bundle extras = new Bundle();
            extras.putString(EXTRA_COMMAND_PATH, DEFAULT_TERMUX_BIN);
            extras.putStringArray(EXTRA_ARGUMENTS, new String[]{"-lc", wrappedCmd});
            extras.putString(EXTRA_WORKDIR, DEFAULT_TERMUX_HOME);
            extras.putBoolean(EXTRA_BACKGROUND, background);
            extras.putString(EXTRA_COMMAND_LABEL, "Termon Deep Mode");
            extras.putParcelable(EXTRA_PENDING_INTENT, pendingIntent);
            intent.putExtras(extras);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    appCtx.startForegroundService(intent);
                } catch (Throwable fgsErr) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && "android.app.ForegroundServiceStartNotAllowedException".equals(fgsErr.getClass().getName())) {
                        return "[TermuxBridge] Android membatasi peluncuran layanan Termux saat Termon di background. Buka Termon di layar depan lalu coba lagi.";
                    }
                    throw fgsErr;
                }
            } else {
                appCtx.startService(intent);
            }
            AgentAuditLog.record("TIER2_CAUTION", "termux_run", "DISPATCHED", CredentialProxy.sanitizeForContext(cleanCmd));

            long deadline = System.currentTimeMillis() + TIMEOUT_MS;
            boolean completed = false;
            while (System.currentTimeMillis() < deadline) {
                if (cancelToken != null ? cancelToken.get() : AgentBrain.isActiveRunCancelled()) {
                    sendTermuxAbortBestEffort(appCtx, pidFile);
                    return "[TermuxBridge] Eksekusi dibatalkan oleh pengguna.";
                }
                if (latch.await(500L, TimeUnit.MILLISECONDS)) {
                    completed = true;
                    break;
                }
            }
            if (!completed) {
                return "[TermuxBridge] Timeout (" + (TIMEOUT_MS / 1000L) + "s) menunggu hasil dari Termux. Pastikan Termux tidak dibatasi baterai dan allow-external-apps=true sudah aktif di ~/.termux/termux.properties.";
            }

            Bundle res = resultRef.get();
            if (res == null) {
                return "[TermuxBridge] Perintah selesai tanpa output.";
            }
            int exitCode = res.getInt("exitCode", 0);
            int errCode = res.getInt("err", 0);
            String errMsg = res.getString("errmsg", "");
            String stdout = truncateHeadTail(CredentialProxy.sanitizeForContext(res.getString("stdout", "")));
            String stderr = truncateHeadTail(CredentialProxy.sanitizeForContext(res.getString("stderr", "")));

            if (errMsg != null && !errMsg.trim().isEmpty()) {
                String cleanErr = CredentialProxy.sanitizeForContext(errMsg.trim());
                if (cleanErr.contains("allow-external-apps")) {
                    return "[TermuxBridge] Termux menolak perintah eksternal (allow-external-apps belum aktif). Jalankan sekali di Termux:\n" + ALLOW_EXTERNAL_SETUP_CMD;
                }
                return "[TermuxBridge ERROR err=" + errCode + "] " + cleanErr;
            }

            StringBuilder sb = new StringBuilder();
            sb.append("[Termux exit=").append(exitCode).append(" workdir=.termon_work]");
            if (!stdout.isEmpty()) sb.append("\nSTDOUT:\n").append(stdout);
            if (!stderr.isEmpty()) sb.append("\nSTDERR:\n").append(stderr);
            if (stdout.isEmpty() && stderr.isEmpty()) sb.append("\n(tidak ada output)");
            return sb.toString();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return "[TermuxBridge] Eksekusi dibatalkan.";
        } catch (Throwable t) {
            return "[TermuxBridge] Gagal mengirim perintah ke Termux: " + t.getMessage();
        } finally {
            if (pendingIntent != null) {
                try { pendingIntent.cancel(); } catch (Throwable ignored) {}
            }
            try {
                appCtx.unregisterReceiver(receiver);
            } catch (Throwable ignored) {}
        }
    }

    private static void sendTermuxAbortBestEffort(Context appCtx, String pidFile) {
        if (appCtx == null || pidFile == null || pidFile.isEmpty()) return;
        try {
            String killCmd = "if [ -f " + shellQuote(pidFile) + " ]; then p=$(cat " + shellQuote(pidFile) + " 2>/dev/null); "
                + "case \"$p\" in ''|*[!0-9]*|0*|1) ;; *) kill -TERM -- \"-$p\" \"$p\" 2>/dev/null || true; sleep 0.3; kill -KILL -- \"-$p\" \"$p\" 2>/dev/null || true ;; esac; "
                + "rm -f " + shellQuote(pidFile) + "; fi";
            Intent killIntent = new Intent();
            killIntent.setClassName(TERMUX_PKG, SERVICE_CLASS);
            killIntent.setAction(ACTION_RUN_COMMAND);
            Bundle extras = new Bundle();
            extras.putString(EXTRA_COMMAND_PATH, DEFAULT_TERMUX_BIN);
            extras.putStringArray(EXTRA_ARGUMENTS, new String[]{"-lc", killCmd});
            extras.putString(EXTRA_WORKDIR, DEFAULT_TERMUX_HOME);
            extras.putBoolean(EXTRA_BACKGROUND, true);
            extras.putString(EXTRA_COMMAND_LABEL, "Termon Cancel");
            killIntent.putExtras(extras);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appCtx.startForegroundService(killIntent);
            } else {
                appCtx.startService(killIntent);
            }
        } catch (Throwable ignored) {}
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }
}
