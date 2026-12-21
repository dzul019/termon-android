package com.ilmi.termon.agent;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SandboxDiffEngine {
    public static final class FileDiffSummary {
        public final String relPath;
        public final int addedLines;
        public final int removedLines;
        public final long updatedAtMs;
        public final boolean canRollback;

        public FileDiffSummary(String relPath, int addedLines, int removedLines, long updatedAtMs, boolean canRollback) {
            this.relPath = relPath;
            this.addedLines = addedLines;
            this.removedLines = removedLines;
            this.updatedAtMs = updatedAtMs;
            this.canRollback = canRollback;
        }
    }

    private static final class SnapshotRecord {
        final String relPath;
        final String originalContent;
        final String currentContent;
        final int addedLines;
        final int removedLines;
        final long updatedAtMs;
        final boolean existedBefore;

        SnapshotRecord(String relPath, String originalContent, String currentContent, int addedLines, int removedLines, long updatedAtMs, boolean existedBefore) {
            this.relPath = relPath;
            this.originalContent = originalContent;
            this.currentContent = currentContent;
            this.addedLines = addedLines;
            this.removedLines = removedLines;
            this.updatedAtMs = updatedAtMs;
            this.existedBefore = existedBefore;
        }
    }

    private static final int MAX_TRACKED_FILES = 40;
    private static final Object LOCK = new Object();
    private static final LinkedHashMap<String, SnapshotRecord> RECORDS = new LinkedHashMap<String, SnapshotRecord>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, SnapshotRecord> eldest) {
            return size() > MAX_TRACKED_FILES;
        }
    };

    private SandboxDiffEngine() {
    }

    public static void recordChange(String relPath, String beforeText, String afterText, boolean existedBefore) {
        if (relPath == null || relPath.trim().isEmpty()) return;
        String safePath = relPath.trim();
        String safeBefore = beforeText != null ? beforeText : "";
        String safeAfter = afterText != null ? afterText : "";
        int[] stats = computeLineCounts(safeBefore, safeAfter);
        synchronized (LOCK) {
            SnapshotRecord prev = RECORDS.get(safePath);
            String baseBefore = prev != null ? prev.originalContent : safeBefore;
            boolean baseExisted = prev != null ? prev.existedBefore : existedBefore;
            int[] totalStats = prev != null ? computeLineCounts(baseBefore, safeAfter) : stats;
            RECORDS.put(safePath, new SnapshotRecord(
                safePath,
                baseBefore,
                safeAfter,
                totalStats[0],
                totalStats[1],
                System.currentTimeMillis(),
                baseExisted
            ));
        }
    }

    public static List<FileDiffSummary> listSummaries() {
        List<FileDiffSummary> out = new ArrayList<>();
        synchronized (LOCK) {
            for (SnapshotRecord rec : RECORDS.values()) {
                out.add(new FileDiffSummary(rec.relPath, rec.addedLines, rec.removedLines, rec.updatedAtMs, true));
            }
        }
        return out;
    }

    public static String loadUnifiedDiff(String relPath) {
        if (relPath == null || relPath.trim().isEmpty()) return "";
        SnapshotRecord rec;
        synchronized (LOCK) {
            rec = RECORDS.get(relPath.trim());
        }
        if (rec == null) return "Diff tidak ditemukan untuk: " + relPath;
        String[] oldLines = rec.originalContent.isEmpty() ? new String[0] : rec.originalContent.split("\\r?\\n", -1);
        String[] newLines = rec.currentContent.isEmpty() ? new String[0] : rec.currentContent.split("\\r?\\n", -1);
        StringBuilder sb = new StringBuilder();
        sb.append("--- a/").append(rec.relPath).append("\n");
        sb.append("+++ b/").append(rec.relPath).append("\n");
        sb.append("@@ +").append(rec.addedLines).append(" -").append(rec.removedLines).append(" @@\n");
        int max = Math.max(oldLines.length, newLines.length);
        int limit = Math.min(max, 240);
        for (int i = 0; i < limit; i++) {
            String o = i < oldLines.length ? oldLines[i] : null;
            String n = i < newLines.length ? newLines[i] : null;
            if (o != null && o.equals(n)) {
                sb.append(" ").append(o).append("\n");
            } else {
                if (o != null) sb.append("-").append(o).append("\n");
                if (n != null) sb.append("+").append(n).append("\n");
            }
        }
        if (max > limit) {
            sb.append("... (").append(max - limit).append(" baris tambahan dipotong)\n");
        }
        return sb.toString().trim();
    }

    public static String rollback(File sandboxDir, String relPath) {
        if (sandboxDir == null || relPath == null || relPath.trim().isEmpty()) {
            return "[ERROR] Parameter rollback tidak valid.";
        }
        String key = relPath.trim();
        SnapshotRecord rec;
        synchronized (LOCK) {
            rec = RECORDS.get(key);
        }
        if (rec == null) {
            return "[ERROR] Snapshot rollback tidak ditemukan untuk: " + key;
        }
        try {
            File target = new File(sandboxDir, key);
            String sandboxCanon = sandboxDir.getCanonicalPath();
            String targetCanon = target.getCanonicalPath();
            if (!targetCanon.startsWith(sandboxCanon + File.separator)) {
                return "[ERROR] Path traversal ditolak.";
            }
            if (!rec.existedBefore) {
                if (target.exists()) target.delete();
            } else {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(target, false)) {
                    fos.write(rec.originalContent.getBytes(StandardCharsets.UTF_8));
                }
            }
            synchronized (LOCK) {
                RECORDS.remove(key);
            }
            AgentAuditLog.record("TIER2_CAUTION", "rollback " + key, "ROLLED_BACK", "+" + rec.addedLines + " -" + rec.removedLines);
            return "Rollback berhasil: " + key;
        } catch (Throwable t) {
            return "[ERROR] Gagal rollback " + key + ": " + t.getMessage();
        }
    }

    public static String buildSummaryText() {
        List<FileDiffSummary> list = listSummaries();
        if (list.isEmpty()) return "Belum ada perubahan file di sesi ini.";
        StringBuilder sb = new StringBuilder();
        for (FileDiffSummary d : list) {
            sb.append(d.relPath).append("  +").append(d.addedLines).append(" -").append(d.removedLines).append("\n");
        }
        return sb.toString().trim();
    }

    public static void clear() {
        synchronized (LOCK) {
            RECORDS.clear();
        }
    }

    private static int[] computeLineCounts(String before, String after) {
        String[] oldLines = before.isEmpty() ? new String[0] : before.split("\\r?\\n", -1);
        String[] newLines = after.isEmpty() ? new String[0] : after.split("\\r?\\n", -1);
        int added = 0;
        int removed = 0;
        int max = Math.max(oldLines.length, newLines.length);
        for (int i = 0; i < max; i++) {
            String o = i < oldLines.length ? oldLines[i] : null;
            String n = i < newLines.length ? newLines[i] : null;
            if (o != null && o.equals(n)) continue;
            if (o != null) removed++;
            if (n != null) added++;
        }
        return new int[]{added, removed};
    }
}
