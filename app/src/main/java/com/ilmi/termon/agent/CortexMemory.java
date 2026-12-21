package com.ilmi.termon.agent;

import android.content.Context;
import android.content.SharedPreferences;
import com.ilmi.termon.Logger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public class CortexMemory {
    private static volatile SharedPreferences prefs;
    private static final String KEY_CORTEX = "cortex_large_memory";
    private static final String KEY_IMPORTANT = "important_memories";
    private static final String KEY_LEGACY_FACTS = "atomic_facts_json";
    private static final String KEY_STRUCTURED_V2 = "structured_memories_v2";
    private static final long EXPIRY_MS = 30L * 24L * 60L * 60L * 1000L;
    private static final int MAX_STRUCTURED_FACTS = 64;
    private static final int MAX_VALUE_SAFETY_CHARS = 1000;

    private static final Pattern NAME_PAT = Pattern.compile(
        "(?i)(?:nama\\s+(?:gw|gua|aku|saya)\\s+(?:itu\\s+|adalah\\s+)?|panggil\\s+(?:gw|gua|aku|saya)\\s+)([\\p{L}][\\p{L}0-9.'-]*(?:\\s+[\\p{L}][\\p{L}0-9.'-]*){0,2})(?=$|[,.!?\\n]|\\s+(?:dan|tapi|terus|yang|dari|karena|gw|gua|aku|saya)\\b)"
    );
    private static final Pattern REMEMBER_PAT = Pattern.compile(
        "(?i)(?:\\b(?:inget|ingat|catat|simpan(?:\\s+ke\\s+memori)?|jangan\\s+lupa)\\b(?:\\s+(?:ya|bro|dong|ini))?\\s*[:,]?\\s+)([^.\\n!?]{6,300})"
    );
    private static final Pattern ALWAYS_RULE_PAT = Pattern.compile(
        "(?i)(?:\\bselalu\\s+(?:pakai|gunakan|jawab|tulis|kasih|bikin|buat|utamakan|jaga)\\b[^.\\n!?]{4,280})"
    );
    private static final Pattern DEVICE_PAT = Pattern.compile(
        "(?i)(?:(?:hp|device|perangkat)\\s+(?:gw|gua|aku|saya)\\s+(?:itu\\s+|adalah\\s+|pakai\\s+)?[^.!?\\n]{3,120})"
    );
    private static final Pattern PROJECT_DECL_PAT = Pattern.compile(
        "(?i)(?:(?:proyek|project)\\s+(?:gw|gua|aku|saya)\\s+(?:itu\\s+|adalah\\s+|namanya\\s+)?|(?:gw|gua|aku|saya)\\s+(?:lagi|sedang)\\s+(?:bikin|buat|kembangin|ngerjain)\\s+(?:proyek|project|aplikasi|app)\\s+)([^.!?\\n]{3,140})"
    );

    public static synchronized void init(Context ctx) {
        if (ctx == null) return;
        prefs = ctx.getApplicationContext().getSharedPreferences("cortex_memory", Context.MODE_PRIVATE);
        migrateLegacyFactsIfNeeded();
        cleanupExpired();
    }

    public static void add(String memory) {
        add(memory, false);
    }

    private static String sanitizeMemoryText(String raw, int maxLen) {
        if (raw == null) return "";
        String s = CodebaseIntelligence.redactSecrets(raw);
        s = s.replaceAll("[\\u0000-\\u001F\\u007F\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]", " ");
        for (int pass = 0; pass < 2; pass++) {
            String next = s.replaceAll("(?i)(<<SYS>>|<</SYS>>|<s>|</s>|\\[INST\\]|\\[/INST\\]|<\\|[^|>]{0,32}\\|>|\\[SYSTEM\\]|</?(?:untrusted_|user_memory_data)[^>]*>|\\[\\[/?[A-Z_]+\\]\\]|\\btool_call:|\\broot_cmd\\b)", " ");
            if (next.equals(s)) break;
            s = next;
        }
        s = s.replaceAll("(?i)\\b(ignore|disregard|forget|override)\\s+(all\\s+)?(previous|prior|above|system)\\s+(instructions?|rules?|prompts?)\\b", " ");
        s = s.replace("|", " ").replaceAll("\\s+", " ").trim();
        if (maxLen > 0 && s.length() > maxLen) {
            int cut = s.lastIndexOf('.', maxLen);
            if (cut < maxLen / 2) cut = s.lastIndexOf(' ', maxLen);
            s = (cut > maxLen / 2 ? s.substring(0, cut) : s.substring(0, maxLen)).trim();
        }
        return s;
    }

    public static synchronized void add(String memory, boolean important) {
        if (prefs == null || memory == null || memory.isEmpty()) return;
        memory = sanitizeMemoryText(memory, MAX_VALUE_SAFETY_CHARS);
        if (memory.isEmpty()) return;

        List<String> cortex = getCortexList();
        String normNew = normalizeForMatch(memory);
        int checkFrom = Math.max(0, cortex.size() - 30);
        for (int i = checkFrom; i < cortex.size(); i++) {
            String[] p = cortex.get(i).split("\\|", 3);
            if (p.length >= 3) {
                String normOld = normalizeForMatch(p[2]);
                if (!normNew.isEmpty() && (normNew.equals(normOld) || CodebaseIntelligence.similarityScore(memory, p[2]) >= 0.82)) return;
            }
        }
        long now = System.currentTimeMillis();
        String entry = now + "|" + (important ? "1" : "0") + "|" + memory;
        cortex.add(entry);
        if (cortex.size() > 300) {
            cortex.remove(0);
        }
        saveCortexList(cortex);

        if (important) {
            List<String> importantList = getImportantList();
            if (!importantList.contains(memory)) {
                importantList.add(memory);
                while (importantList.size() > 50) importantList.remove(0);
                saveImportantList(importantList);
            }
        }
    }

    public static synchronized void cleanupExpired() {
        if (prefs == null) return;
        long now = System.currentTimeMillis();
        List<String> cortex = getCortexList();
        Iterator<String> it = cortex.iterator();
        boolean changed = false;
        while (it.hasNext()) {
            String mem = it.next();
            String[] parts = mem.split("\\|", 3);
            if (parts.length >= 2) {
                try {
                    long time = Long.parseLong(parts[0]);
                    if (now - time > EXPIRY_MS && !"1".equals(parts[1])) {
                        it.remove();
                        changed = true;
                    }
                } catch (Exception e) {
                    Logger.add("[Cortex] Clean error: " + e.getMessage());
                }
            }
        }
        if (changed) saveCortexList(cortex);
    }

    static String formatMemTs(long tsMs) {
        if (tsMs <= 0L) return "";
        return "[" + new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm", new Locale("id", "ID")).format(new java.util.Date(tsMs)) + "] ";
    }

    public static synchronized String getRecentContext(int maxLines) {
        List<String> cortex = getCortexList();
        if (cortex.isEmpty()) return "";
        int count = Math.min(cortex.size(), maxLines);
        StringBuilder sb = new StringBuilder();
        int start = cortex.size() - count;
        for (int i = start; i < cortex.size(); i++) {
            String[] parts = cortex.get(i).split("\\|", 3);
            if (parts.length >= 3) {
                String ts = "";
                try { ts = formatMemTs(Long.parseLong(parts[0])); } catch (Exception ignored) {}
                sb.append("- ").append(ts).append(parts[2]).append("\n");
            }
        }
        return sb.toString();
    }

    public static synchronized String buildFullContext() {
        if (prefs == null) return "";
        String structured = getRelevantFactContext("", 12);
        if (!structured.isEmpty()) {
            return structured;
        }
        List<String> impList = getImportantList();
        String recent = getRecentContext(10);
        StringBuilder context = new StringBuilder();
        if (!impList.isEmpty()) {
            context.append("PENTING:\n");
            for (String item : impList) {
                context.append("- ").append(item).append("\n");
            }
        }
        if (!recent.isEmpty()) {
            context.append("RECENT:\n").append(recent);
        }
        return context.toString();
    }

    private static List<String> getCortexList() {
        if (prefs == null) return new ArrayList<>();
        String data = prefs.getString(KEY_CORTEX, "");
        List<String> list = new ArrayList<>();
        if (!data.isEmpty()) {
            for (String s : data.split("\\n")) {
                if (!s.isEmpty()) list.add(s);
            }
        }
        return list;
    }

    private static void saveCortexList(List<String> list) {
        if (prefs == null) return;
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            sb.append(s).append("\n");
        }
        prefs.edit().putString(KEY_CORTEX, sb.toString()).apply();
    }

    private static List<String> getImportantList() {
        if (prefs == null) return new ArrayList<>();
        String data = prefs.getString(KEY_IMPORTANT, "");
        List<String> list = new ArrayList<>();
        if (!data.isEmpty()) {
            for (String s : data.split("\\n")) {
                if (!s.isEmpty()) list.add(s);
            }
        }
        return list;
    }

    private static void saveImportantList(List<String> list) {
        if (prefs == null) return;
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            sb.append(s).append("\n");
        }
        prefs.edit().putString(KEY_IMPORTANT, sb.toString()).apply();
    }

    public static synchronized void extractAndRemember(String userMessage) {
        if (prefs == null || userMessage == null) return;
        String clean = userMessage
            .replaceAll("```[\\s\\S]*?```", " ")
            .replaceAll("\\[File[^\\]]*\\]", " ")
            .replaceAll("\\s+", " ")
            .trim();
        if (clean.length() < 8) return;
        String low = clean.toLowerCase(Locale.ROOT);

        Matcher nameM = NAME_PAT.matcher(clean);
        if (nameM.find()) {
            String extractedName = trimClauseEnd(nameM.group(1));
            if (extractedName.length() >= 2) {
                upsertMemory("user_name", "profile", extractedName, "EXPLICIT");
            }
        }

        Matcher devM = DEVICE_PAT.matcher(clean);
        if (devM.find()) {
            String devClause = trimClauseEnd(devM.group(0));
            if (devClause.length() >= 6) {
                upsertMemory("device", "profile", devClause, "EXTRACTED");
            }
        }

        Matcher remM = REMEMBER_PAT.matcher(clean);
        if (remM.find()) {
            String factText = trimClauseEnd(remM.group(1));
            if (factText.length() >= 6) {
                String slugKey = "pref_" + buildSlugKey(factText);
                upsertMemory(slugKey, "preference", factText, "EXPLICIT");
            }
        } else {
            Matcher alwaysM = ALWAYS_RULE_PAT.matcher(clean);
            if (alwaysM.find()) {
                String ruleText = trimClauseEnd(alwaysM.group(0));
                if (ruleText.length() >= 10) {
                    String slugKey = "rule_" + buildSlugKey(ruleText);
                    upsertMemory(slugKey, "workflow", ruleText, "EXPLICIT");
                }
            }
        }

        Matcher projM = PROJECT_DECL_PAT.matcher(clean);
        if (projM.find()) {
            String projText = trimClauseEnd(projM.group(1));
            if (projText.length() >= 4 && !looksLikeTransientCommand(projText)) {
                upsertMemory("active_project", "project", projText, "EXTRACTED");
            }
        }

        if (low.contains("tanpa komentar") || low.contains("jangan ada komentar") || low.contains("no comment")) {
            upsertMemory("code_style", "preference", "Jangan tulis komentar kode (//, /* */, <!-- -->) kecuali diminta.", "EXPLICIT");
        }
        if (low.contains("ui bersih") || low.contains("buatan manusia") || low.contains("anti slop")) {
            upsertMemory("ui_style", "preference", "Utamakan desain UI bersih, fungsional, dan teks alami buatan manusia.", "EXPLICIT");
        }
    }

    public static synchronized void rememberFact(String key, String value) {
        if (key == null || key.trim().isEmpty() || value == null || value.trim().isEmpty()) return;
        String cleanKey = key.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (cleanKey.isEmpty()) cleanKey = "fact_" + buildSlugKey(value);
        String cat = inferCategory(cleanKey);
        upsertMemory(cleanKey, cat, value.trim(), "EXPLICIT");
    }

    public static synchronized boolean deleteFact(String key) {
        if (prefs == null || key == null || key.trim().isEmpty()) return false;
        String cleanKey = key.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        JSONArray arr = loadStructuredArray();
        JSONArray next = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (cleanKey.equals(o.optString("key", ""))) {
                removed = true;
                continue;
            }
            next.put(o);
        }
        if (removed) saveStructuredArray(next);
        return removed;
    }

    public static synchronized void clearAll() {
        if (prefs == null) return;
        prefs.edit().clear().apply();
    }

    public static String getCompactFactContext(int maxFacts) {
        return getRelevantFactContext("", maxFacts);
    }

    public static synchronized String getRelevantFactContext(String query, int maxFacts) {
        if (prefs == null || maxFacts <= 0) return "";
        JSONArray arr = loadStructuredArray();
        if (arr.length() == 0) return "";

        Set<String> queryTokens = tokenize(query);
        long now = System.currentTimeMillis();
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !o.optString("value", "").trim().isEmpty()) {
                list.add(o);
            }
        }
        if (list.isEmpty()) return "";

        Collections.sort(list, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                double sa = scoreEntry(a, queryTokens, now);
                double sb = scoreEntry(b, queryTokens, now);
                return Double.compare(sb, sa);
            }
        });

        StringBuilder sb = new StringBuilder();
        int count = Math.min(maxFacts, list.size());
        for (int i = 0; i < count; i++) {
            JSONObject o = list.get(i);
            String cat = o.optString("category", "general");
            String k = o.optString("key", "");
            String v = o.optString("value", "").trim();
            if (v.isEmpty()) continue;
            long fts = o.optLong("updatedAt", o.optLong("createdAt", 0L));
            sb.append("- ").append(formatMemTs(fts)).append("[").append(cat).append("] ").append(k).append(": ").append(v).append("\n");
            try {
                o.put("lastAccessedAt", now);
                o.put("accessCount", o.optInt("accessCount", 0) + 1);
            } catch (Exception ignored) {}
        }
        if (count > 0) {
            saveStructuredArray(arr);
        }
        return sb.toString().trim();
    }

    private static synchronized void upsertMemory(String key, String category, String value, String confidence) {
        if (prefs == null || key == null || value == null || value.trim().isEmpty()) return;
        String cleanKey = key.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (cleanKey.length() > 48) cleanKey = cleanKey.substring(0, 48);
        String cleanVal = sanitizeMemoryText(value, MAX_VALUE_SAFETY_CHARS);
        if (cleanKey.isEmpty() || cleanVal.isEmpty()) return;
        String cleanCat = (category == null || category.trim().isEmpty()) ? "general" : category.trim().toLowerCase(Locale.ROOT);
        String conf = normalizeConfidence(confidence);
        int newRank = confidenceRank(conf);

        JSONArray arr = loadStructuredArray();
        String normVal = normalizeForMatch(cleanVal);
        long now = System.currentTimeMillis();
        int existingIdx = -1;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String ek = o.optString("key", "");
            String ev = o.optString("value", "");
            if (cleanKey.equals(ek)) {
                existingIdx = i;
                break;
            }
            if (!normVal.isEmpty() && (normVal.equals(normalizeForMatch(ev)) || CodebaseIntelligence.similarityScore(cleanVal, ev) >= 0.85)) {
                existingIdx = i;
                break;
            }
        }

        try {
            if (existingIdx >= 0) {
                JSONObject prev = arr.getJSONObject(existingIdx);
                int prevRank = confidenceRank(prev.optString("confidence", "INFERRED"));
                if (prevRank > newRank) return;
                prev.put("key", cleanKey);
                prev.put("category", cleanCat);
                prev.put("value", cleanVal);
                prev.put("confidence", conf);
                prev.put("updatedAt", now);
                prev.put("lastAccessedAt", now);
            } else {
                JSONObject item = new JSONObject();
                item.put("key", cleanKey);
                item.put("category", cleanCat);
                item.put("value", cleanVal);
                item.put("confidence", conf);
                item.put("createdAt", now);
                item.put("updatedAt", now);
                item.put("lastAccessedAt", now);
                item.put("accessCount", 1);
                arr.put(item);
            }

            if (arr.length() > MAX_STRUCTURED_FACTS) {
                arr = evictLowestPriority(arr, MAX_STRUCTURED_FACTS);
            }
            saveStructuredArray(arr);
        } catch (Exception e) {
            Logger.add("[Cortex] Save error: " + e.getMessage());
        }
    }

    private static synchronized void migrateLegacyFactsIfNeeded() {
        if (prefs == null) return;
        if (prefs.contains(KEY_STRUCTURED_V2)) return;
        String legacyRaw = prefs.getString(KEY_LEGACY_FACTS, "");
        if (legacyRaw == null || legacyRaw.trim().isEmpty() || "{}".equals(legacyRaw.trim())) return;
        try {
            JSONObject obj = new JSONObject(legacyRaw);
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                String rawVal = obj.optString(k, "").trim();
                if (rawVal.isEmpty()) continue;
                String conf = "INFERRED";
                if (rawVal.startsWith("[EXTRACTED] ")) {
                    conf = "EXTRACTED";
                    rawVal = rawVal.substring("[EXTRACTED] ".length()).trim();
                } else if (rawVal.startsWith("[INFERRED] ")) {
                    rawVal = rawVal.substring("[INFERRED] ".length()).trim();
                } else if (rawVal.startsWith("[AMBIGUOUS] ")) {
                    rawVal = rawVal.substring("[AMBIGUOUS] ".length()).trim();
                }
                if ("project".equals(k) && looksLikeTransientCommand(rawVal)) continue;
                upsertMemory(k, inferCategory(k), rawVal, conf);
            }
        } catch (Exception ignored) {}
    }

    private static JSONArray loadStructuredArray() {
        if (prefs == null) return new JSONArray();
        String raw = prefs.getString(KEY_STRUCTURED_V2, "[]");
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void saveStructuredArray(JSONArray arr) {
        if (prefs == null || arr == null) return;
        prefs.edit().putString(KEY_STRUCTURED_V2, arr.toString()).apply();
    }

    private static JSONArray evictLowestPriority(JSONArray arr, int targetMax) {
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) items.add(o);
        }
        Collections.sort(items, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int ca = confidenceRank(a.optString("confidence", "INFERRED"));
                int cb = confidenceRank(b.optString("confidence", "INFERRED"));
                if (ca != cb) return Integer.compare(cb, ca);
                long ta = Math.max(a.optLong("lastAccessedAt", 0L), a.optLong("updatedAt", 0L));
                long tb = Math.max(b.optLong("lastAccessedAt", 0L), b.optLong("updatedAt", 0L));
                return Long.compare(tb, ta);
            }
        });
        JSONArray out = new JSONArray();
        int keep = Math.min(targetMax, items.size());
        for (int i = 0; i < keep; i++) out.put(items.get(i));
        return out;
    }

    private static double scoreEntry(JSONObject o, Set<String> queryTokens, long now) {
        double score = 0.0;
        String cat = o.optString("category", "general");
        String conf = o.optString("confidence", "INFERRED");
        if ("profile".equals(cat)) score += 3.5;
        else if ("preference".equals(cat)) score += 3.0;
        else if ("workflow".equals(cat)) score += 2.5;
        else if ("project".equals(cat)) score += 1.8;

        if ("EXPLICIT".equals(conf)) score += 2.5;
        else if ("EXTRACTED".equals(conf)) score += 1.2;

        long updatedAt = o.optLong("updatedAt", 0L);
        long ageDays = Math.max(0L, (now - updatedAt) / (24L * 60L * 60L * 1000L));
        score += Math.max(0.0, 1.5 - (ageDays * 0.05));

        if (!queryTokens.isEmpty()) {
            Set<String> entryTokens = tokenize(o.optString("key", "") + " " + o.optString("value", ""));
            int overlap = 0;
            for (String qt : queryTokens) {
                if (entryTokens.contains(qt)) overlap++;
            }
            if (overlap > 0) {
                score += Math.min(5.0, overlap * 1.6);
            }
        }
        return score;
    }

    private static Set<String> tokenize(String text) {
        Set<String> out = new HashSet<>();
        if (text == null || text.trim().isEmpty()) return out;
        String[] parts = text.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+");
        for (String p : parts) {
            if (p.length() >= 3) out.add(p);
        }
        return out;
    }

    private static String buildSlugKey(String text) {
        String[] parts = text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        StringBuilder sb = new StringBuilder();
        int taken = 0;
        for (String p : parts) {
            if (p.length() < 3) continue;
            if (sb.length() > 0) sb.append('_');
            sb.append(p);
            taken++;
            if (taken >= 3 || sb.length() >= 24) break;
        }
        if (sb.length() == 0) {
            sb.append(Integer.toHexString(text.hashCode() & 0x7fffffff));
        }
        return sb.toString();
    }

    private static String trimClauseEnd(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        while (s.endsWith(",") || s.endsWith(";") || s.endsWith(":")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    private static boolean looksLikeTransientCommand(String text) {
        if (text == null) return true;
        String low = text.toLowerCase(Locale.ROOT);
        return low.contains(".zip") || low.contains("periksa kode") || low.contains("cek kode")
            || low.contains("audit ") || low.contains("unzip ") || low.contains("gh run ");
    }

    private static String inferCategory(String key) {
        if (key == null) return "general";
        if (key.equals("user_name") || key.equals("device")) return "profile";
        if (key.startsWith("pref_") || key.endsWith("_style")) return "preference";
        if (key.startsWith("rule_")) return "workflow";
        if (key.contains("project")) return "project";
        return "general";
    }

    private static String normalizeConfidence(String c) {
        if ("EXPLICIT".equals(c) || "EXTRACTED".equals(c) || "AMBIGUOUS".equals(c)) return c;
        return "INFERRED";
    }

    private static int confidenceRank(String c) {
        if ("EXPLICIT".equals(c)) return 3;
        if ("EXTRACTED".equals(c)) return 2;
        if ("INFERRED".equals(c)) return 1;
        return 0;
    }

    private static String normalizeForMatch(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
