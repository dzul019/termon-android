package com.ilmi.termon.agent;

import android.os.Handler;
import android.os.Looper;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

public final class SentinelPolicy {
    public static final long DEFAULT_CONFIRM_TIMEOUT_MS = 45000L;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final AtomicReference<ConfirmationHandler> CONFIRM_HANDLER_REF = new AtomicReference<>(null);
    private static volatile boolean strictFailClosed = true;

    private static final Pattern SENSITIVE_URL_PAT = Pattern.compile(
        "(?i)https?://[^\\s\"'<>]*(?:reset[-_]?password|forgot[-_]?password|verify[-_]?email|confirm[-_]?email|magic[-_]?link|auth[-_]?callback|one[-_]?time|[?&](?:token|access_token|id_token|refresh_token|auth|otp|code|verify|sig|signature|key|secret)=[^\\s\"'<>&]*)[^\\s\"'<>]*"
    );

    private static final Pattern BLOCKED_SHELL_PAT = Pattern.compile(
        "(?i)(?:^|\\s)(?:rm\\s+-rf\\s+/|mkfs\\b|dd\\s+if=|chmod\\s+777\\s+/|su\\s+-c\\b|reboot\\b|setprop\\s+persist\\.)"
    );

    private static final String[] TIER3_COMMANDS = {
        "gh_push",
        "notif_reply",
        "ui_type_send",
        "ui_type",
        "ui_type_enter",
        "ui_type_idx",
        "ui_type_idx_enter",
        "ui_paste",
        "clipboard_set",
        "open_url",
        "download",
        "skill_install",
        "skill_learn",
        "memory_learn",
        "root_revive_a11y",
        "root_diag",
        "take_screenshot",
        "schedule_add",
        "delete",
        "rm"
    };

    private static final String[] TIER2_COMMANDS = {
        "write",
        "patch",
        "rollback",
        "zip",
        "unzip",
        "gh_pull",
        "clipboard_get",
        "deep_sys_logcat",
        "deep_sys_dumpsys",
        "deep_sys_procs",
        "deep_sys_ports"
    };

    private static final String[] BLOCKED_PACKAGES = {
        "com.topjohnwu.magisk",
        "me.weishu.kernelsu",
        "me.bmax.apatch",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller"
    };

    public enum Tier {
        TIER1_SAFE,
        TIER2_CAUTION,
        TIER3_SENSITIVE,
        BLOCKED
    }

    public static final class Decision {
        public final boolean allowed;
        public final Tier tier;
        public final String commandName;
        public final String reason;

        public Decision(boolean allowed, Tier tier, String commandName, String reason) {
            this.allowed = allowed;
            this.tier = tier;
            this.commandName = commandName;
            this.reason = reason;
        }
    }

    public interface ConfirmationCallback {
        void onResult(boolean approved);
    }

    public interface ConfirmationHandler {
        boolean isUiActive();
        void requestConfirmation(Tier tier, String commandName, String summary, ConfirmationCallback callback);
    }

    private SentinelPolicy() {
    }

    public static void setConfirmationHandler(ConfirmationHandler handler) {
        CONFIRM_HANDLER_REF.set(handler);
    }

    public static void clearConfirmationHandler(ConfirmationHandler handler) {
        CONFIRM_HANDLER_REF.compareAndSet(handler, null);
    }

    public static void setStrictFailClosed(boolean enabled) {
        strictFailClosed = enabled;
    }

    public static boolean isStrictFailClosed() {
        return strictFailClosed;
    }

    public static boolean isEmergencyStopActive() {
        return SafetyGuard.getInstance().isEmergencyStop();
    }

    public static boolean isSensitivePackageBlocked(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        String low = pkg.trim().toLowerCase(Locale.ROOT);
        for (String blocked : BLOCKED_PACKAGES) {
            if (low.equals(blocked) || low.startsWith(blocked + ".")) {
                return true;
            }
        }
        return false;
    }

    public static String extractCommandName(String rawCommand) {
        if (rawCommand == null) return "";
        String trimmed = rawCommand.trim();
        if (trimmed.isEmpty()) return "";
        int sp = trimmed.indexOf(' ');
        String first = sp > 0 ? trimmed.substring(0, sp) : trimmed;
        return first.toLowerCase(Locale.ROOT);
    }

    public static Tier classifyCommand(String rawCommand) {
        if (rawCommand == null || rawCommand.trim().isEmpty()) {
            return Tier.TIER1_SAFE;
        }
        String trimmed = rawCommand.trim();
        if (BLOCKED_SHELL_PAT.matcher(trimmed).find()) {
            return Tier.BLOCKED;
        }
        String name = extractCommandName(trimmed);
        for (String t3 : TIER3_COMMANDS) {
            if (name.equals(t3)) return Tier.TIER3_SENSITIVE;
        }
        for (String t2 : TIER2_COMMANDS) {
            if (name.equals(t2)) return Tier.TIER2_CAUTION;
        }
        return Tier.TIER1_SAFE;
    }

    public static Decision evaluate(String rawCommand) {
        String cmdName = extractCommandName(rawCommand);
        if (isEmergencyStopActive()) {
            AgentAuditLog.record("EMERGENCY", cmdName, "DENIED", "Emergency stop aktif");
            return new Decision(false, Tier.BLOCKED, cmdName, "Emergency stop aktif, aksi diblokir.");
        }
        Tier tier = classifyCommand(rawCommand);
        if (tier == Tier.BLOCKED) {
            AgentAuditLog.record(tier.name(), cmdName, "BLOCKED", "Pola perintah berbahaya ditolak");
            return new Decision(false, tier, cmdName, "Aksi diblokir oleh SentinelPolicy.");
        }
        if (tier == Tier.TIER3_SENSITIVE) {
            return new Decision(false, tier, cmdName, "Memerlukan konfirmasi UI Sentinel.");
        }
        if (tier == Tier.TIER2_CAUTION) {
            AgentAuditLog.record(tier.name(), cmdName, "ALLOWED", "Aksi hati-hati diizinkan");
        }
        return new Decision(true, tier, cmdName, "Diizinkan.");
    }

    public static Decision evaluateAndConfirm(String rawCommand) {
        return evaluateAndConfirm(rawCommand, DEFAULT_CONFIRM_TIMEOUT_MS);
    }

    public static Decision evaluateAndConfirm(String rawCommand, long timeoutMs) {
        Decision initial = evaluate(rawCommand);
        if (initial.allowed || initial.tier == Tier.BLOCKED) {
            return initial;
        }
        if (initial.tier != Tier.TIER3_SENSITIVE) {
            return initial;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AgentAuditLog.record(initial.tier.name(), initial.commandName, "DENIED", "Main thread tidak boleh menunggu dialog");
            return new Decision(false, initial.tier, initial.commandName, "Konfirmasi UI ditolak (dipanggil dari Main Thread).");
        }
        final ConfirmationHandler handler = CONFIRM_HANDLER_REF.get();
        if (handler == null || !handler.isUiActive()) {
            AgentAuditLog.record(initial.tier.name(), initial.commandName, "DENIED", "Handler UI tidak aktif (fail-closed)");
            if (strictFailClosed) {
                return new Decision(false, initial.tier, initial.commandName, "Konfirmasi UI Sentinel tidak tersedia (fail-closed).");
            }
            return new Decision(false, initial.tier, initial.commandName, "Konfirmasi UI Sentinel diperlukan.");
        }
        final String summary = CredentialProxy.sanitizeForContext(rawCommand == null ? "" : rawCommand.trim());
        final String clippedSummary = summary.length() > 240 ? summary.substring(0, 240) + "..." : summary;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean approved = new AtomicBoolean(false);
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!handler.isUiActive()) {
                        latch.countDown();
                        return;
                    }
                    handler.requestConfirmation(initial.tier, initial.commandName, clippedSummary, new ConfirmationCallback() {
                        @Override
                        public void onResult(boolean ok) {
                            approved.set(ok);
                            latch.countDown();
                        }
                    });
                } catch (Throwable t) {
                    approved.set(false);
                    latch.countDown();
                }
            }
        });
        long safeTimeout = timeoutMs <= 0L ? DEFAULT_CONFIRM_TIMEOUT_MS : timeoutMs;
        boolean finished = false;
        try {
            finished = latch.await(safeTimeout, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            AgentAuditLog.record(initial.tier.name(), initial.commandName, "DENIED", "Interupsi saat menunggu konfirmasi");
            return new Decision(false, initial.tier, initial.commandName, "Konfirmasi UI dibatalkan karena interupsi.");
        }
        if (!finished) {
            AgentAuditLog.record(initial.tier.name(), initial.commandName, "TIMEOUT", "Timeout fail-closed");
            return new Decision(false, initial.tier, initial.commandName, "Konfirmasi UI timeout (fail-closed).");
        }
        if (approved.get()) {
            AgentAuditLog.record(initial.tier.name(), initial.commandName, "APPROVED", "Disetujui user via dialog Sentinel");
            return new Decision(true, initial.tier, initial.commandName, "Disetujui melalui Sentinel UI.");
        }
        AgentAuditLog.record(initial.tier.name(), initial.commandName, "DENIED", "Ditolak user via dialog Sentinel");
        return new Decision(false, initial.tier, initial.commandName, "Ditolak oleh user melalui Sentinel UI.");
    }

    public static String redactSensitiveUrls(String input) {
        if (input == null || input.isEmpty()) return "";
        return SENSITIVE_URL_PAT.matcher(input).replaceAll("[REDACTED_URL]");
    }
}
