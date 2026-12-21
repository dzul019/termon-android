package com.ilmi.termon.agent;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class ToolOutputCompressor {
    public static final int CHAR_THRESHOLD = 3500;
    public static final int LINE_THRESHOLD = 80;
    private static final int HEAD_LINES = 24;
    private static final int TAIL_LINES = 20;
    private static final int MAX_CCR_ENTRIES = 16;
    private static final int MAX_CCR_TOTAL_CHARS = 512 * 1024;
    private static final AtomicInteger CCR_SEQ = new AtomicInteger(1);
    private static final AtomicLong TOTAL_RAW_CHARS = new AtomicLong(0L);
    private static final AtomicLong TOTAL_SAVED_CHARS = new AtomicLong(0L);
    private static final Object LOCK = new Object();
    private static final LinkedHashMap<String, String> CCR_STORE = new LinkedHashMap<String, String>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_CCR_ENTRIES;
        }
    };

    private ToolOutputCompressor() {
    }

    public static String compressIfNeeded(String toolCmd, String rawOutput) {
        if (rawOutput == null || rawOutput.isEmpty()) return "";
        int rawLen = rawOutput.length();
        TOTAL_RAW_CHARS.addAndGet(rawLen);
        String[] lines = rawOutput.split("\\r?\\n", -1);
        if (rawLen <= CHAR_THRESHOLD && lines.length <= LINE_THRESHOLD) {
            return rawOutput;
        }
        String ccrId = storeRaw(rawOutput);
        StringBuilder sb = new StringBuilder();
        int totalLines = lines.length;
        int headEnd = Math.min(HEAD_LINES, totalLines);
        for (int i = 0; i < headEnd; i++) {
            sb.append(lines[i]).append("\n");
        }
        int tailStart = Math.max(headEnd, totalLines - TAIL_LINES);
        int importantAdded = 0;
        if (tailStart > headEnd) {
            int skipped = tailStart - headEnd;
            StringBuilder important = new StringBuilder();
            for (int i = headEnd; i < tailStart; i++) {
                String low = lines[i].toLowerCase(Locale.ROOT);
                if (low.contains("error") || low.contains("exception") || low.contains("failed")
                    || low.contains("[blocked]") || low.contains("[sentinel") || low.contains("warning")) {
                    if (importantAdded < 12) {
                        important.append("  [L").append(i + 1).append("] ").append(clipLine(lines[i], 180)).append("\n");
                        importantAdded++;
                    }
                }
            }
            sb.append("\n[... ").append(skipped).append(" baris diringkas oleh SmartCrusher");
            if (rawLen > CHAR_THRESHOLD) {
                sb.append(" | ").append(rawLen).append(" char");
            }
            sb.append(" | CCR: ").append(ccrId).append(" ...]\n");
            if (importantAdded > 0) {
                sb.append("[Highlight penting]:\n").append(important);
            }
            sb.append("\n");
        }
        for (int i = tailStart; i < totalLines; i++) {
            sb.append(lines[i]);
            if (i + 1 < totalLines) sb.append("\n");
        }
        sb.append("\n[Gunakan read_raw_output ").append(ccrId).append(" <mulai>-<akhir> untuk melihat baris penuh]");
        String compressed = sb.toString();
        if (compressed.length() >= rawLen) {
            return rawOutput;
        }
        TOTAL_SAVED_CHARS.addAndGet(rawLen - compressed.length());
        return compressed;
    }

    public static String storeRaw(String rawOutput) {
        String id = "ccr_" + CCR_SEQ.getAndIncrement();
        synchronized (LOCK) {
            CCR_STORE.put(id, rawOutput);
            trimTotalCharsLocked();
        }
        return id;
    }

    public static String readRawOutput(String rawArg) {
        if (rawArg == null || rawArg.trim().isEmpty()) {
            return "Format: read_raw_output <ccr_id> [mulai-akhir]";
        }
        String[] parts = rawArg.trim().split("\\s+");
        String id = parts[0];
        String full;
        synchronized (LOCK) {
            full = CCR_STORE.get(id);
        }
        if (full == null) {
            return "[CCR] Data mentah '" + id + "' tidak ditemukan atau sudah dibersihkan.";
        }
        String[] lines = full.split("\\r?\\n", -1);
        int start = 1;
        int end = Math.min(lines.length, 120);
        if (parts.length >= 2 && parts[1].contains("-")) {
            String[] rng = parts[1].split("-");
            try {
                start = Math.max(1, Integer.parseInt(rng[0].trim()));
                end = Math.min(lines.length, Integer.parseInt(rng[1].trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        if (end < start) end = Math.min(lines.length, start + 60);
        if (end - start > 180) end = start + 180;
        StringBuilder sb = new StringBuilder("[CCR ").append(id).append(" baris ").append(start).append("-").append(end).append("/").append(lines.length).append("]\n");
        for (int i = start - 1; i < end && i < lines.length; i++) {
            sb.append(i + 1).append(": ").append(lines[i]).append("\n");
        }
        return sb.toString().trim();
    }

    public static String alignStaticPrefix(String staticSystemPrompt) {
        if (staticSystemPrompt == null) return "";
        return staticSystemPrompt.replace("\r\n", "\n").trim();
    }

    public static long getTotalSavedTokensEstimate() {
        return TOTAL_SAVED_CHARS.get() / 4L;
    }

    public static int getSavingsPercent() {
        long raw = TOTAL_RAW_CHARS.get();
        if (raw <= 0L) return 0;
        long saved = TOTAL_SAVED_CHARS.get();
        return (int) Math.min(99L, Math.max(0L, (saved * 100L) / raw));
    }

    public static void clear() {
        synchronized (LOCK) {
            CCR_STORE.clear();
        }
        TOTAL_RAW_CHARS.set(0L);
        TOTAL_SAVED_CHARS.set(0L);
        CCR_SEQ.set(1);
    }

    private static void trimTotalCharsLocked() {
        int total = 0;
        for (String v : CCR_STORE.values()) {
            total += v.length();
        }
        while (total > MAX_CCR_TOTAL_CHARS && CCR_STORE.size() > 1) {
            String firstKey = CCR_STORE.keySet().iterator().next();
            String removed = CCR_STORE.remove(firstKey);
            if (removed != null) total -= removed.length();
        }
    }

    private static String clipLine(String line, int maxLen) {
        if (line == null) return "";
        if (line.length() <= maxLen) return line;
        return line.substring(0, maxLen) + "...";
    }
}
