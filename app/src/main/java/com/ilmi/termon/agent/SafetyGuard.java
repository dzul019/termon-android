package com.ilmi.termon.agent;

import com.ilmi.termon.Logger;
import com.ilmi.termon.model.Action;
import com.ilmi.termon.model.Skill;

public class SafetyGuard {

    private static volatile SafetyGuard instance;
    private volatile boolean emergencyStop = false;

    public enum SafetyLevel { SAFE, CAUTION, DANGEROUS, CRITICAL }

    public static synchronized SafetyGuard getInstance() {
        if (instance == null) {
            instance = new SafetyGuard();
        }
        return instance;
    }

    public SentinelPolicy.Decision validateCommand(String rawCommand) {
        if (emergencyStop) {
            AgentAuditLog.record("EMERGENCY", SentinelPolicy.extractCommandName(rawCommand), "DENIED", "Emergency stop aktif");
            return new SentinelPolicy.Decision(false, SentinelPolicy.Tier.BLOCKED, SentinelPolicy.extractCommandName(rawCommand), "Emergency stop aktif.");
        }
        return SentinelPolicy.evaluateAndConfirm(rawCommand);
    }

    public SentinelPolicy.Tier checkCommandTier(String rawCommand) {
        return SentinelPolicy.classifyCommand(rawCommand);
    }

    public boolean validateAction(Action action) {
        if (action == null || action.type == null) return false;
        if (emergencyStop) {
            Logger.add("[SafetyGuard] Emergency stop active, blocking all actions");
            AgentAuditLog.record("EMERGENCY", action.type.name(), "DENIED", "Emergency stop aktif");
            return false;
        }

        if (action.safetyLevel == Action.SafetyLevel.CRITICAL) {
            Logger.add("[SafetyGuard] CRITICAL action blocked: " + action.type);
            AgentAuditLog.record("CRITICAL", action.type.name(), "BLOCKED", "Aksi kritikal diblokir");
            return false;
        }

        if (action.type == Action.Type.SHELL) {
            String cmd = action.parameters != null ? action.parameters.optString("command", "") : "";
            if (cmd == null || cmd.trim().isEmpty()) {
                return false;
            }
            SentinelPolicy.Decision decision = SentinelPolicy.evaluateAndConfirm(cmd);
            return decision.allowed;
        }

        if (action.safetyLevel == Action.SafetyLevel.DANGEROUS) {
            String summary = action.type.name().toLowerCase(java.util.Locale.ROOT);
            if (action.parameters != null && action.parameters.length() > 0) {
                String cleanParams = SentinelPolicy.redactSensitiveUrls(CredentialProxy.sanitizeForContext(action.parameters.toString()));
                if (cleanParams.length() > 120) cleanParams = cleanParams.substring(0, 120) + "...";
                summary = summary + " (" + cleanParams + ")";
            }
            SentinelPolicy.Decision decision = SentinelPolicy.evaluateAndConfirm("ui_type_send " + summary);
            return decision.allowed;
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
        if (action != null && action.type != null) {
            AgentAuditLog.record("ACTION", action.type.name(), "EXECUTED", "Aksi selesai dieksekusi");
        }
    }

    public synchronized void triggerEmergencyStop() {
        emergencyStop = true;
        Logger.add("[SafetyGuard] EMERGENCY STOP triggered");
        AgentAuditLog.record("EMERGENCY", "emergency_stop", "TRIGGERED", "Semua aksi diblokir");
    }

    public synchronized void clearEmergencyStop() {
        emergencyStop = false;
        Logger.add("[SafetyGuard] Emergency stop cleared");
        AgentAuditLog.record("EMERGENCY", "emergency_stop", "CLEARED", "Emergency stop dilepas");
    }

    public boolean isEmergencyStop() {
        return emergencyStop;
    }

    public synchronized void reset() {
        emergencyStop = false;
    }
}
