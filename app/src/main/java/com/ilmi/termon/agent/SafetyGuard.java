package com.ilmi.termon.agent;

import com.ilmi.termon.Logger;
import com.ilmi.termon.model.Action;
import com.ilmi.termon.model.Skill;
import java.util.ArrayDeque;
import java.util.Deque;

public class SafetyGuard {

    private static SafetyGuard instance;
    private final Deque<Action> undoStack = new ArrayDeque<>();
    private static final int MAX_UNDO = 10;
    private volatile boolean emergencyStop = false;
    private int actionCount = 0;
    private long windowStart = System.currentTimeMillis();
    private static final int MAX_ACTIONS_PER_MINUTE = 30;

    public enum SafetyLevel { SAFE, CAUTION, DANGEROUS, CRITICAL }

    public static synchronized SafetyGuard getInstance() {
        if (instance == null) {
            instance = new SafetyGuard();
        }
        return instance;
    }

    public synchronized SentinelPolicy.Decision validateCommand(String rawCommand) {
        if (emergencyStop) {
            AgentAuditLog.record("EMERGENCY", SentinelPolicy.extractCommandName(rawCommand), "DENIED", "Emergency stop aktif");
            return new SentinelPolicy.Decision(false, SentinelPolicy.Tier.BLOCKED, SentinelPolicy.extractCommandName(rawCommand), "Emergency stop aktif.");
        }
        return SentinelPolicy.evaluateAndConfirm(rawCommand);
    }

    public SentinelPolicy.Tier checkCommandTier(String rawCommand) {
        return SentinelPolicy.classifyCommand(rawCommand);
    }

    public synchronized boolean validateAction(Action action) {
        if (action == null) return false;
        if (emergencyStop) {
            Logger.add("[SafetyGuard] Emergency stop active, blocking all actions");
            AgentAuditLog.record("EMERGENCY", action.type != null ? action.type.name() : "UNKNOWN", "DENIED", "Emergency stop aktif");
            return false;
        }

        if (!isWithinRateLimit()) {
            Logger.add("[SafetyGuard] Action rate limit exceeded");
            return false;
        }

        if (action.type == Action.Type.SHELL) {
            Logger.add("[SafetyGuard] Kernel/Shell action blocked for AI: " + action.type);
            return false;
        }

        if (action.safetyLevel == Action.SafetyLevel.CRITICAL) {
            Logger.add("[SafetyGuard] CRITICAL action blocked: " + action.type);
            return false;
        }

        if (action.safetyLevel == Action.SafetyLevel.DANGEROUS) {
            Logger.add("[SafetyGuard] DANGEROUS action requires confirmation: " + action.type);
            return false;
        }

        if (action.safetyLevel == Action.SafetyLevel.CAUTION) {
            Logger.add("[SafetyGuard] CAUTION action: " + action.type);
        }

        return true;
    }

    public synchronized boolean validateSkill(Skill skill) {
        if (emergencyStop || skill == null) return false;
        if (skill.safetyLevel == Skill.SafetyLevel.CRITICAL) return false;
        if (skill.safetyLevel == Skill.SafetyLevel.DANGEROUS) return false;
        return true;
    }

    public boolean requiresConfirmation(Action action) {
        return action != null && (action.safetyLevel == Action.SafetyLevel.DANGEROUS ||
               action.safetyLevel == Action.SafetyLevel.CRITICAL);
    }

    public boolean requiresConfirmation(Skill skill) {
        return skill != null && (skill.safetyLevel == Skill.SafetyLevel.DANGEROUS ||
               skill.safetyLevel == Skill.SafetyLevel.CRITICAL);
    }

    public synchronized void recordAction(Action action) {
        if (action != null && action.canUndo && action.undoAction != null) {
            undoStack.push(action);
            if (undoStack.size() > MAX_UNDO) {
                undoStack.removeLast();
            }
        }
        actionCount++;
    }

    public synchronized Action getLastAction() {
        return undoStack.peek();
    }

    public synchronized Action undoLast() {
        if (undoStack.isEmpty()) return null;
        Action action = undoStack.pop();
        Logger.add("[SafetyGuard] Undo: " + action.type);
        return action;
    }

    public synchronized int getUndoStackSize() {
        return undoStack.size();
    }

    public synchronized void clearUndoStack() {
        undoStack.clear();
    }

    public synchronized void triggerEmergencyStop() {
        emergencyStop = true;
        Logger.add("[SafetyGuard] EMERGENCY STOP triggered");
        AgentAuditLog.record("EMERGENCY", "emergency_stop", "TRIGGERED", "Semua aksi diblokir");
    }

    public synchronized void clearEmergencyStop() {
        emergencyStop = false;
        actionCount = 0;
        windowStart = System.currentTimeMillis();
        Logger.add("[SafetyGuard] Emergency stop cleared");
        AgentAuditLog.record("EMERGENCY", "emergency_stop", "CLEARED", "Emergency stop dilepas");
    }

    public synchronized boolean isEmergencyStop() {
        return emergencyStop;
    }

    private synchronized boolean isWithinRateLimit() {
        long now = System.currentTimeMillis();
        if (now - windowStart > 60000) {
            actionCount = 0;
            windowStart = now;
        }
        return actionCount < MAX_ACTIONS_PER_MINUTE;
    }

    public synchronized void reset() {
        emergencyStop = false;
        actionCount = 0;
        windowStart = System.currentTimeMillis();
        undoStack.clear();
    }
}
