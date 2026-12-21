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
    private static final Object DISK_LOCK = new Object();
    private static volatile boolean clearPending = false;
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
            clearPending = false;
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
        saveToDisk(AgentBrain.appContext);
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

    public static String loadCurrentContent(String relPath) {
        if (relPath == null || relPath.trim().isEmpty()) return "";
        synchronized (LOCK) {
            SnapshotRecord rec = RECORDS.get(relPath.trim());
            return rec != null && rec.currentContent != null ? rec.currentContent : "";
        }
    }

    public static boolean isNewFile(String relPath) {
        if (relPath == null || relPath.trim().isEmpty()) return false;
        synchronized (LOCK) {
            SnapshotRecord rec = RECORDS.get(relPath.trim());
            return rec != null && !rec.existedBefore;
        }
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
                if (RECORDS.get(key) == rec) {
                    RECORDS.remove(key);
                }
            }
            saveToDisk(AgentBrain.appContext);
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
            clearPending = true;
            RECORDS.clear();
        }
        final android.content.Context ctx = AgentBrain.appContext;
        if (ctx != null) {
            Thread t = new Thread(() -> {
                try {
                    saveToDisk(ctx);
                } finally {
                    synchronized (LOCK) {
                        clearPending = false;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        } else {
            clearPending = false;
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

    public static void saveToDisk(android.content.Context ctx) {
        if (ctx == null) return;
        synchronized (DISK_LOCK) {
            try {
                org.json.JSONArray arr = new org.json.JSONArray();
                synchronized (LOCK) {
                    int saved = 0;
                    for (SnapshotRecord rec : RECORDS.values()) {
                        if (saved >= 20) break;
                        if (rec.currentContent.length() > 131072 || rec.originalContent.length() > 131072) continue;
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("relPath", rec.relPath);
                        o.put("originalContent", rec.originalContent);
                        o.put("currentContent", rec.currentContent);
                        o.put("addedLines", rec.addedLines);
                        o.put("removedLines", rec.removedLines);
                        o.put("updatedAtMs", rec.updatedAtMs);
                        o.put("existedBefore", rec.existedBefore);
                        arr.put(o);
                        saved++;
                    }
                }
                byte[] payload = arr.toString().getBytes(StandardCharsets.UTF_8);
                java.io.File dir = ctx.getFilesDir();
                java.io.File out = new java.io.File(dir, "termon_diff_snapshots.json");
                java.io.File tmp = new java.io.File(dir, "termon_diff_snapshots.json.tmp");
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp, false)) {
                    fos.write(payload);
                    fos.flush();
                }
                if (!tmp.renameTo(out)) {
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out, false)) {
                        fos.write(payload);
                    }
                    tmp.delete();
                }
            } catch (Throwable ignored) {}
        }
    }

    public static void restoreFromDiskIfNeeded(android.content.Context ctx) {
        if (ctx == null || clearPending) return;
        synchronized (LOCK) {
            if (clearPending || !RECORDS.isEmpty()) return;
        }
        try {
            byte[] buf;
            synchronized (DISK_LOCK) {
                java.io.File f = new java.io.File(ctx.getFilesDir(), "termon_diff_snapshots.json");
                if (!f.exists() || f.length() == 0L || f.length() > 3L * 1024L * 1024L) return;
                buf = new byte[(int) f.length()];
                try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                    int off = 0, n;
                    while (off < buf.length && (n = fis.read(buf, off, buf.length - off)) > 0) off += n;
                }
            }
            org.json.JSONArray arr = new org.json.JSONArray(new String(buf, StandardCharsets.UTF_8));
            synchronized (LOCK) {
                if (clearPending || !RECORDS.isEmpty()) return;
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String rp = o.optString("relPath", "");
                    if (rp.isEmpty()) continue;
                    RECORDS.put(rp, new SnapshotRecord(
                        rp,
                        o.optString("originalContent", ""),
                        o.optString("currentContent", ""),
                        o.optInt("addedLines", 0),
                        o.optInt("removedLines", 0),
                        o.optLong("updatedAtMs", 0L),
                        o.optBoolean("existedBefore", false)
                    ));
                }
            }
        } catch (Throwable ignored) {}
    }
}
