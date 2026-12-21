package com.ilmi.termon.agent;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class AgentAuditLog {
    public static final int MAX_MEMORY_ENTRIES = 200;
    private static final long MAX_FILE_BYTES = 128L * 1024L;
    private static final String LOG_FILE_NAME = "sentinel_audit.log";
    private static final Object LOCK = new Object();
    private static final Deque<AuditEntry> ENTRIES = new ArrayDeque<>();
    private static volatile File logFile;

    public static final class AuditEntry {
        public final long timestampMs;
        public final String tier;
        public final String action;
        public final String decision;
        public final String detail;

        public AuditEntry(long timestampMs, String tier, String action, String decision, String detail) {
            this.timestampMs = timestampMs;
            this.tier = tier;
            this.action = action;
            this.decision = decision;
            this.detail = detail;
        }
    }

    private AgentAuditLog() {
    }

    public static void init(Context ctx) {
        if (ctx == null) return;
        File dir = ctx.getApplicationContext().getFilesDir();
        if (dir != null) {
            logFile = new File(dir, LOG_FILE_NAME);
        }
    }

    public static void record(String tier, String action, String decision, String detail) {
        String safeTier = safeText(tier, 32);
        String safeAction = sanitize(safeText(action, 180));
        String safeDecision = safeText(decision, 32);
        String safeDetail = sanitize(safeText(detail, 260));
        long now = System.currentTimeMillis();
        AuditEntry entry = new AuditEntry(now, safeTier, safeAction, safeDecision, safeDetail);
        synchronized (LOCK) {
            ENTRIES.addFirst(entry);
            while (ENTRIES.size() > MAX_MEMORY_ENTRIES) {
                ENTRIES.removeLast();
            }
            appendToDiskLocked(entry);
        }
    }

    public static List<AuditEntry> getRecentEntries(int limit) {
        int max = limit <= 0 ? 50 : Math.min(limit, MAX_MEMORY_ENTRIES);
        List<AuditEntry> out = new ArrayList<>();
        synchronized (LOCK) {
            int i = 0;
            for (AuditEntry e : ENTRIES) {
                if (i >= max) break;
                out.add(e);
                i++;
            }
        }
        return out;
    }

    public static String formatRecentText(int limit) {
        List<AuditEntry> list = getRecentEntries(limit);
        if (list.isEmpty()) return "Belum ada log audit Sentinel.";
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.US);
        StringBuilder sb = new StringBuilder();
        for (AuditEntry e : list) {
            sb.append("[").append(sdf.format(new Date(e.timestampMs))).append("] ")
              .append(e.tier).append(" | ")
              .append(e.decision).append(" | ")
              .append(e.action);
            if (!e.detail.isEmpty()) {
                sb.append(" (").append(e.detail).append(")");
            }
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    public static void clear() {
        synchronized (LOCK) {
            ENTRIES.clear();
            File f = logFile;
            if (f != null && f.exists()) {
                try {
                    f.delete();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void appendToDiskLocked(AuditEntry entry) {
        File f = logFile;
        if (f == null) return;
        try {
            if (f.exists() && f.length() > MAX_FILE_BYTES) {
                File backup = new File(f.getParentFile(), LOG_FILE_NAME + ".old");
                if (backup.exists()) backup.delete();
                f.renameTo(backup);
            }
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            String line = sdf.format(new Date(entry.timestampMs))
                + "\t" + entry.tier
                + "\t" + entry.decision
                + "\t" + entry.action.replace('\n', ' ').replace('\r', ' ')
                + "\t" + entry.detail.replace('\n', ' ').replace('\r', ' ')
                + "\n";
            try (FileOutputStream fos = new FileOutputStream(f, true)) {
                fos.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
        }
    }

    private static String safeText(String val, int maxLen) {
        if (val == null) return "";
        String t = val.trim();
        if (t.length() > maxLen) return t.substring(0, maxLen) + "...";
        return t;
    }

    private static String sanitize(String text) {
        if (text == null || text.isEmpty()) return "";
        String out = CodebaseIntelligence.redactSecrets(text);
        return SentinelPolicy.redactSensitiveUrls(out);
    }
}
