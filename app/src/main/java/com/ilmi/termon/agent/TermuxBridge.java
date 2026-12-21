package com.ilmi.termon.agent;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

public final class TermuxBridge {
    public static final String TERMUX_PKG = "com.termux";
    public static final String ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND";
    public static final String SERVICE_CLASS = "com.termux.app.RunCommandService";
    public static final String EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH";
    public static final String EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS";
    public static final String EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR";
    public static final String EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND";
    public static final String PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND";
    public static final String DEFAULT_TERMUX_BIN = "/data/data/com.termux/files/usr/bin/bash";
    public static final String DEFAULT_TERMUX_HOME = "/data/data/com.termux/files/home";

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

    public static String runCommand(Context ctx, String command, boolean background) {
        if (ctx == null || command == null || command.trim().isEmpty()) {
            return "[ERROR] Perintah Termux kosong.";
        }
        String cleanCmd = command.trim();
        SentinelPolicy.Decision decision = SafetyGuard.getInstance().validateCommand("termux " + cleanCmd);
        if (!decision.allowed) {
            return "[SENTINEL BLOCKED] " + decision.reason;
        }
        if (!isTermuxInstalled(ctx)) {
            return "[TermuxBridge] Termux belum terpasang (opsional). Pasang Termux dari F-Droid/GitHub jika ingin memakai bridge RUN_COMMAND.";
        }
        if (!hasRunCommandPermission(ctx)) {
            return "[TermuxBridge] Izin com.termux.permission.RUN_COMMAND belum diberikan di Pengaturan Aplikasi.";
        }
        try {
            Intent intent = new Intent();
            intent.setClassName(TERMUX_PKG, SERVICE_CLASS);
            intent.setAction(ACTION_RUN_COMMAND);
            Bundle extras = new Bundle();
            extras.putString(EXTRA_COMMAND_PATH, DEFAULT_TERMUX_BIN);
            extras.putStringArray(EXTRA_ARGUMENTS, new String[]{"-lc", cleanCmd});
            extras.putString(EXTRA_WORKDIR, DEFAULT_TERMUX_HOME);
            extras.putBoolean(EXTRA_BACKGROUND, background);
            intent.putExtras(extras);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && background) {
                ctx.startForegroundService(intent);
            } else {
                ctx.startService(intent);
            }
            AgentAuditLog.record("TIER2_CAUTION", "termux_run", "DISPATCHED", CredentialProxy.sanitizeForContext(cleanCmd));
            return "[TermuxBridge] Perintah dikirim ke Termux.";
        } catch (Throwable t) {
            return "[TermuxBridge] Gagal mengirim perintah ke Termux: " + t.getMessage();
        }
    }
}
