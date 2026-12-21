package com.ilmi.termon.agent;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public class CustomSkillStore {
    private static final String PREFS = "termon_custom_skills_v1";
    private static final String KEY_JSON = "skills_json";
    private static volatile List<CustomSkill> cachedSkills = null;

    public static class CustomSkill {
        public final String tag;
        public final String title;
        public final String instruction;
        public final boolean warningApproved;

        public CustomSkill(String tag, String title, String instruction) {
            this(tag, title, instruction, false);
        }

        public CustomSkill(String tag, String title, String instruction, boolean warningApproved) {
            this.tag = tag;
            this.title = title;
            this.instruction = instruction;
            this.warningApproved = warningApproved;
        }
    }

    public static List<CustomSkill> list(Context ctx) {
        List<CustomSkill> snap = cachedSkills;
        if (snap != null) return new ArrayList<>(snap);
        synchronized (CustomSkillStore.class) {
            snap = cachedSkills;
            if (snap != null) return new ArrayList<>(snap);
            List<CustomSkill> out = new ArrayList<>();
            if (ctx == null) return out;
            String raw = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_JSON, "[]");
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String tag = normalizeTag(o.optString("tag", ""));
                    String title = o.optString("title", "").trim();
                    String inst = o.optString("instruction", "").trim();
                    boolean warningApproved = !o.has("warningApproved") || o.optBoolean("warningApproved", false);
                    if (!tag.isEmpty() && !inst.isEmpty()) {
                        out.add(new CustomSkill(tag, title.isEmpty() ? tag : title, inst, warningApproved));
                    }
                }
            } catch (Throwable ignored) {}
            cachedSkills = new ArrayList<>(out);
            return out;
        }
    }

    public static String normalizeTag(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toLowerCase(Locale.US).replace(" ", "-");
        while (t.startsWith("@")) t = t.substring(1);
        t = t.replaceAll("[^a-z0-9_-]", "");
        return t.isEmpty() ? "" : ("@" + t);
    }

    public static String[] parseSkillMarkdown(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (!t.startsWith("---")) return null;
        int end = t.indexOf("\n---", 3);
        if (end < 0) return null;
        String yaml = t.substring(3, end);
        String body = t.substring(end + 4).trim();
        String name = "";
        String desc = "";
        for (String ln : yaml.split("\r?\n")) {
            String tr = ln.trim();
            if (tr.startsWith("name:")) name = tr.substring(5).replace("\"", "").replace("'", "").trim();
            else if (tr.startsWith("description:")) desc = tr.substring(12).replace("\"", "").replace("'", "").trim();
        }
        if (name.isEmpty() || body.isEmpty()) return null;
        return new String[]{normalizeTag(name), desc.isEmpty() ? name : desc, body};
    }

    public static final class SaveResult {
        public final boolean saved;
        public final boolean needsWarningConfirmation;
        public final SkillSecurityScanner.ScanResult scan;

        public SaveResult(boolean saved, boolean needsWarningConfirmation, SkillSecurityScanner.ScanResult scan) {
            this.saved = saved;
            this.needsWarningConfirmation = needsWarningConfirmation;
            this.scan = scan;
        }
    }

    public static void save(Context ctx, String rawTag, String title, String instruction) {
        saveWithAudit(ctx, rawTag, title, instruction, false);
    }

    public static synchronized SaveResult saveWithAudit(Context ctx, String rawTag, String title, String instruction, boolean allowWarnings) {
        if (ctx == null) return new SaveResult(false, false, SkillSecurityScanner.scan(rawTag, instruction));
        String tag = normalizeTag(rawTag);
        if (tag.isEmpty() || instruction == null || instruction.trim().isEmpty()) {
            return new SaveResult(false, false, SkillSecurityScanner.scan(rawTag, instruction));
        }
        String safeTitle = (title == null || title.trim().isEmpty()) ? tag : title.trim();
        SkillSecurityScanner.ScanResult scan = SkillSecurityScanner.scan(tag + " " + safeTitle, instruction);
        if (scan.isBlocked()) {
            com.ilmi.termon.Logger.add("[CustomSkillStore] Blocked CRITICAL custom skill: " + tag + " (" + scan.toCompactSummary() + ")");
            AgentAuditLog.record("SKILL_SCAN", "skill_save " + tag, "BLOCKED", scan.toCompactSummary());
            return new SaveResult(false, false, scan);
        }
        if (scan.hasWarning() && !allowWarnings) {
            return new SaveResult(false, true, scan);
        }
        boolean warningApproved = allowWarnings && scan.hasWarning();
        List<CustomSkill> cur = list(ctx);
        JSONArray arr = new JSONArray();
        boolean replaced = false;
        try {
            for (CustomSkill sk : cur) {
                JSONObject o = new JSONObject();
                if (sk.tag.equalsIgnoreCase(tag)) {
                    o.put("tag", tag);
                    o.put("title", (title == null || title.trim().isEmpty()) ? tag : title.trim());
                    o.put("instruction", instruction.trim());
                    o.put("warningApproved", warningApproved);
                    replaced = true;
                } else {
                    o.put("tag", sk.tag);
                    o.put("title", sk.title);
                    o.put("instruction", sk.instruction);
                    o.put("warningApproved", sk.warningApproved);
                }
                arr.put(o);
            }
            if (!replaced) {
                JSONObject o = new JSONObject();
                o.put("tag", tag);
                o.put("title", (title == null || title.trim().isEmpty()) ? tag : title.trim());
                o.put("instruction", instruction.trim());
                o.put("warningApproved", warningApproved);
                arr.put(o);
            }
            ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_JSON, arr.toString()).apply();
            cachedSkills = null;
            return new SaveResult(true, false, scan);
        } catch (Throwable ignored) {}
        return new SaveResult(false, false, scan);
    }

    public static synchronized void delete(Context ctx, String tag) {
        if (ctx == null || tag == null) return;
        String norm = normalizeTag(tag);
        List<CustomSkill> cur = list(ctx);
        JSONArray arr = new JSONArray();
        try {
            for (CustomSkill sk : cur) {
                if (sk.tag.equalsIgnoreCase(norm)) continue;
                JSONObject o = new JSONObject();
                o.put("tag", sk.tag);
                o.put("title", sk.title);
                o.put("instruction", sk.instruction);
                o.put("warningApproved", sk.warningApproved);
                arr.put(o);
            }
            ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_JSON, arr.toString()).apply();
            cachedSkills = null;
        } catch (Throwable ignored) {}
    }

    public static String findMatchingInstructions(Context ctx, String message) {
        if (ctx == null || message == null || message.trim().isEmpty()) return "";
        String lower = message.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder();
        int matched = 0;
        for (CustomSkill sk : list(ctx)) {
            String tagLow = sk.tag.toLowerCase(Locale.US);
            String bareTag = tagLow.startsWith("@") ? tagLow.substring(1).replace("-", " ").replace("_", " ") : tagLow;
            boolean hit = lower.contains(tagLow);
            if (!hit && bareTag.length() >= 4) {
                for (String kw : bareTag.split("\\s+")) {
                    if (kw.length() >= 4 && lower.contains(kw)) {
                        hit = true;
                        break;
                    }
                }
            }
            if (hit) {
                SkillSecurityScanner.ScanResult loadScan = SkillSecurityScanner.scan(sk.tag + " " + sk.title, sk.instruction);
                if (loadScan.isBlocked() || (loadScan.hasWarning() && !sk.warningApproved)) {
                    com.ilmi.termon.Logger.add("[CustomSkillStore] Quarantined unsafe custom skill at load: " + sk.tag + " (" + loadScan.toCompactSummary() + ")");
                    continue;
                }
                String inst = sk.instruction.length() > 1500 ? sk.instruction.substring(0, 1500) + "..." : sk.instruction;
                sb.append("\n[SKILL TERPELAJARI: ").append(sk.tag).append("] ").append(inst);
                matched++;
                if (matched >= 3) break;
            }
        }
        return sb.toString();
    }
}
