package com.ilmi.termon.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public class PromptOptimizer {
    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern MULTI_NEWLINE = Pattern.compile("\\n{3,}");
    private static final Pattern MULTI_SPACE = Pattern.compile("[ \\t]{2,}");

    public static class OptimizedResult {
        public final String normalizedPrompt;
        public final String intentTag;
        public final String toolCategory;
        public final boolean needsCliTools;

        public OptimizedResult(String normalizedPrompt, String intentTag, String toolCategory, boolean needsCliTools) {
            this.normalizedPrompt = normalizedPrompt;
            this.intentTag = intentTag;
            this.toolCategory = toolCategory;
            this.needsCliTools = needsCliTools;
        }
    }

    public static OptimizedResult optimizeUserMessage(String raw) {
        if (raw == null) return new OptimizedResult("", "CHAT", "NONE", false);
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return new OptimizedResult("", "CHAT", "NONE", false);

        List<String> protectedBlocks = new ArrayList<>();
        Matcher m = CODE_BLOCK_PATTERN.matcher(trimmed);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = protectedBlocks.size();
            protectedBlocks.add(m.group());
            m.appendReplacement(sb, "__CODE_BLK_" + idx + "__");
        }
        m.appendTail(sb);

        String text = sb.toString();
        String low = text.toLowerCase(Locale.ROOT);

        boolean hasCodeExt = Pattern.compile("\\b[a-z0-9_.-]+\\.(js|ts|jsx|tsx|java|kt|py|xml|html|css|json|sh|c|cpp|go|rs|php|sql|md)\\b").matcher(low).find();
        boolean isExplicitCodeTask = hasCodeExt || low.contains("patch") || low.contains("grep") || low.contains("outline")
            || low.contains("node --check") || low.contains("check_code") || low.contains("sandbox")
            || low.contains("[file tersimpan di sandbox")
            || Pattern.compile("\\bbaris\\s+\\d+").matcher(low).find()
            || (low.contains("fungsi") && (low.contains("edit") || low.contains("ubah") || low.contains("perbaiki") || low.contains("rapikan")));

        boolean hasWordWa = Pattern.compile("\\b(wa|whatsapp)\\b").matcher(low).find();
        boolean hasWordYt = Pattern.compile("\\b(yt|youtube)\\b").matcher(low).find();
        boolean hasExplicitScreenAction = low.contains("buka aplikasi") || low.contains("daftar aplikasi")
            || low.contains("kirim pesan ke") || low.contains("kirim wa ke") || low.contains("chat ke ")
            || low.contains("app_open") || low.contains("ui_tree") || low.contains("ui_vision")
            || low.contains("kunci layar") || low.contains("lock screen") || low.contains("senter") || low.contains("flashlight")
            || low.contains("alarm") || low.contains("timer") || low.contains("arahkan ke") || low.contains("kecerahan")
            || low.contains("brightness") || low.contains("split screen") || low.contains("bersihkan ram")
            || low.contains("root_cmd") || low.contains("root_diag") || low.contains("root_revive");

        boolean rawDeviceCtrl = hasExplicitScreenAction
            || low.contains("buka ") || low.contains("kirim pesan") || low.contains("kirim wa")
            || low.contains("scroll layar") || low.contains("geser layar") || low.contains("klik tombol") || low.contains("pencet ")
            || low.contains("volume") || low.contains("lagu ") || low.contains("putar ") || low.contains("putarin")
            || hasWordYt || hasWordWa || low.contains("wa business") || low.contains("wa bisnis")
            || low.contains("tiktok") || low.contains("instagram") || low.contains("maps") || low.contains("cari di ")
            || low.contains("getar") || low.contains("clipboard") || low.contains("tutup keyboard")
            || low.contains("wifi") || low.contains("bluetooth") || low.contains("jangan ganggu")
            || low.contains("notifikasi") || low.contains("cek sendiri") || low.equals("iya cek") || low.equals("buka aja");

        boolean isDeviceCtrl = rawDeviceCtrl && (!isExplicitCodeTask || hasExplicitScreenAction);
        boolean needsCli = isDeviceCtrl || low.contains("web_search") || low.contains("cari ") || low.contains("berita")
            || low.contains("terbaru") || low.contains("file") || low.contains(".zip")
            || low.contains("grep") || low.contains("diff") || low.contains("hash")
            || low.contains("dns") || low.contains("port") || low.contains("http")
            || low.contains("github") || low.contains("repo") || low.contains("sandbox")
            || low.contains("terminal") || low.contains("cli") || low.contains("audit");

        String intent = "CHAT";
        String toolCategory = "NONE";
        if (isExplicitCodeTask && !hasExplicitScreenAction) {
            intent = (low.contains("error") || low.contains("eror") || low.contains("bug") || low.contains("debug")) ? "DEBUG" : "CODE";
            toolCategory = "CODE_EDIT";
        } else if (isDeviceCtrl) {
            intent = "DEVICE_CTRL";
            toolCategory = "DEVICE_CTRL";
        } else if (low.contains("error") || low.contains("eror") || low.contains("bug") || low.contains("crash")
            || low.contains("fix") || low.contains("gagal") || low.contains("debug") || low.contains("cek kode")
            || low.contains("audit") || low.contains("review")) {
            intent = "DEBUG";
            toolCategory = "CODE_EDIT";
        } else if (low.contains("patch") || low.contains("sandbox") || low.contains(".zip") || low.contains("file")
            || !protectedBlocks.isEmpty() || (needsCli && (low.contains("kode") || low.contains("java") || low.contains("xml") || low.contains("script")))) {
            intent = "CODE";
            toolCategory = "CODE_EDIT";
        } else if (low.contains("kode") || low.contains("code") || low.contains("script") || low.contains("java")
            || low.contains("kotlin") || low.contains("python") || low.contains("xml") || low.contains("html")
            || low.contains("react")) {
            intent = "CODE";
            toolCategory = (low.contains("github") || low.contains("repo") || low.contains("cari ")) ? "WEB_SEARCH" : "NONE";
        } else if (low.contains("dns") || low.contains("ssl") || low.contains("port") || low.contains("ping")
            || low.contains("jaringan") || low.contains("keamanan")) {
            intent = "NET_SEC";
            toolCategory = "NET_SEC";
        } else if (low.contains("suhu") || low.contains("panas") || low.contains("thermal")
            || low.contains("baterai") || low.contains("root") || low.contains("fps")) {
            intent = "THERMAL";
            toolCategory = needsCli ? "WEB_SEARCH" : "NONE";
        } else if (needsCli) {
            intent = "RESEARCH";
            toolCategory = "WEB_SEARCH";
        }

        String norm = compressDeterministic(text);
        for (int i = 0; i < protectedBlocks.size(); i++) {
            norm = norm.replace("__CODE_BLK_" + i + "__", protectedBlocks.get(i));
        }

        return new OptimizedResult(norm, intent, toolCategory, needsCli);
    }

    public static float recommendedTemperature(String intentTag) {
        if ("DEVICE_CTRL".equals(intentTag)) {
            return 0.18f;
        }
        if ("DEBUG".equals(intentTag) || "CODE".equals(intentTag) || "NET_SEC".equals(intentTag)) {
            return 0.25f;
        }
        if ("RESEARCH".equals(intentTag) || "THERMAL".equals(intentTag)) {
            return 0.35f;
        }
        return 0.78f;
    }

    public static float recommendedFrequencyPenalty(String intentTag) {
        if ("CHAT".equals(intentTag)) return 0.25f;
        return 0.0f;
    }

    private static String compressDeterministic(String input) {
        if (input == null) return "";
        if (input.contains("\n") || input.contains("```") || input.contains("[Isi ")) {
            return MULTI_NEWLINE.matcher(input).replaceAll("\n\n").trim();
        }
        String s = MULTI_SPACE.matcher(input).replaceAll(" ").trim();
        return s.isEmpty() ? input.trim() : s;
    }

    public static String compressHistoryJson(String rawHistory, int maxTurns) {
        if (rawHistory == null || rawHistory.trim().isEmpty()) return "";
        try {
            JSONArray arr = new JSONArray(rawHistory);
            int total = arr.length();
            if (total == 0) return "";
            int totalChars = rawHistory.length();
            int contextBudgetChars = Math.max(48000, maxTurns * 2200);
            int compactThreshold = (contextBudgetChars * 75) / 100;
            if (totalChars <= compactThreshold && total <= Math.max(maxTurns, 48)) {
                return rawHistory;
            }
            int keepTarget = Math.max(12, total / 2);
            int recentStart = Math.max(0, total - keepTarget);
            while (recentStart > 0 && recentStart < total) {
                JSONObject cand = arr.optJSONObject(recentStart);
                String role = cand != null ? cand.optString("role", "") : "";
                boolean hasToolCalls = cand != null && cand.has("tool_calls");
                if ("user".equals(role) && !hasToolCalls) {
                    break;
                }
                recentStart--;
            }
            if (recentStart <= 1) {
                return rawHistory;
            }
            JSONArray out = new JSONArray();
            StringBuilder compact = new StringBuilder("[Ringkasan batch percakapan awal]\n");
            for (int i = 0; i < recentStart; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String role = o.optString("role", "user");
                if ("tool".equals(role)) continue;
                String label = "assistant".equals(role) ? "AI" : "User";
                String content = o.optString("content", "");
                content = CODE_BLOCK_PATTERN.matcher(content).replaceAll("[kode]");
                content = content.replaceAll("\\s+", " ").trim();
                if (content.length() > 600) content = content.substring(0, 600).trim() + "...";
                if (!content.isEmpty()) {
                    compact.append("- ").append(label).append(": ").append(content).append("\n");
                }
            }
            JSONObject summaryItem = new JSONObject();
            summaryItem.put("role", "user");
            summaryItem.put("content", compact.toString().trim());
            out.put(summaryItem);
            JSONObject ackItem = new JSONObject();
            ackItem.put("role", "assistant");
            ackItem.put("content", "Konteks awal dipahami.");
            out.put(ackItem);
            for (int i = recentStart; i < total; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.put(o);
            }
            return out.toString();
        } catch (Exception ignored) {
            return rawHistory;
        }
    }
}
