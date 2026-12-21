package com.ilmi.termon.agent;

import java.util.concurrent.atomic.AtomicBoolean;

public final class AutonomousTaskRunner {
    public static final int LOOP_REPEAT_PAUSE_THRESHOLD = 3;
    private static final AtomicBoolean STOP_REQUESTED = new AtomicBoolean(false);
    private static volatile boolean active = false;
    private String lastActionSignature = "";
    private int repeatCount = 0;

    public enum Phase {
        PLAN,
        EXECUTE,
        VERIFY
    }

    private Phase currentPhase = Phase.PLAN;

    public static void requestStop() {
        STOP_REQUESTED.set(true);
        active = false;
        AgentBrain.cancelActiveRequest();
    }

    public static void resetStop() {
        STOP_REQUESTED.set(false);
    }

    public static boolean isStopRequested() {
        return STOP_REQUESTED.get();
    }

    public static boolean isActive() {
        return active;
    }

    public void begin() {
        STOP_REQUESTED.set(false);
        active = true;
        currentPhase = Phase.PLAN;
        lastActionSignature = "";
        repeatCount = 0;
    }

    public void finish() {
        active = false;
        lastActionSignature = "";
        repeatCount = 0;
    }

    public Phase getCurrentPhase() {
        return currentPhase;
    }

    public void advancePhase(String toolCommand) {
        String name = SentinelPolicy.extractCommandName(toolCommand);
        if (name.startsWith("write") || name.startsWith("patch") || name.startsWith("zip") || name.startsWith("gh_push")) {
            currentPhase = Phase.EXECUTE;
        } else if (name.startsWith("check_code") || name.startsWith("diff") || name.startsWith("deep_code_audit")
            || name.startsWith("xml_id_check") || name.startsWith("manifest_audit")
            || name.startsWith("dead_code_scan") || name.startsWith("secret_scan") || name.startsWith("sandbox_diff")) {
            currentPhase = Phase.VERIFY;
        } else {
            currentPhase = Phase.PLAN;
        }
    }

    public boolean recordActionAndCheckLoop(String actionSignature) {
        String norm = actionSignature == null ? "" : actionSignature.trim().replaceAll("\\s+", " ");
        if (norm.isEmpty()) return false;
        if (norm.equals(lastActionSignature)) {
            repeatCount++;
        } else {
            lastActionSignature = norm;
            repeatCount = 1;
        }
        return repeatCount >= LOOP_REPEAT_PAUSE_THRESHOLD;
    }

    public int getRepeatCount() {
        return repeatCount;
    }
}
