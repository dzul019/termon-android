package com.ilmi.termon.agent;

import java.util.concurrent.atomic.AtomicBoolean;

public final class AutonomousTaskRunner {
    public static final int LOOP_REPEAT_WARN_THRESHOLD = 3;
    public static final int LOOP_REPEAT_PAUSE_THRESHOLD = 5;
    private static final AtomicBoolean STOP_REQUESTED = new AtomicBoolean(false);
    private static volatile boolean active = false;
    private String lastActionSignature = "";
    private int repeatCount = 0;
    private final java.util.ArrayList<String> recentActions = new java.util.ArrayList<>(16);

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
        recentActions.clear();
    }

    public void finish() {
        active = false;
        lastActionSignature = "";
        repeatCount = 0;
        recentActions.clear();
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
        recentActions.add(norm);
        if (recentActions.size() > 12) recentActions.remove(0);
        if (repeatCount >= LOOP_REPEAT_PAUSE_THRESHOLD) return true;
        int n = recentActions.size();
        if (n >= 6) {
            String a = recentActions.get(n - 6);
            String b = recentActions.get(n - 5);
            if (!a.equals(b)
                && a.equals(recentActions.get(n - 4)) && b.equals(recentActions.get(n - 3))
                && a.equals(recentActions.get(n - 2)) && b.equals(recentActions.get(n - 1))) {
                return true;
            }
        }
        if (n >= 9) {
            String a = recentActions.get(n - 9);
            String b = recentActions.get(n - 8);
            String c = recentActions.get(n - 7);
            if (!(a.equals(b) && b.equals(c))
                && a.equals(recentActions.get(n - 6)) && b.equals(recentActions.get(n - 5)) && c.equals(recentActions.get(n - 4))
                && a.equals(recentActions.get(n - 3)) && b.equals(recentActions.get(n - 2)) && c.equals(recentActions.get(n - 1))) {
                return true;
            }
        }
        return false;
    }

    public int getRepeatCount() {
        return repeatCount;
    }
}
