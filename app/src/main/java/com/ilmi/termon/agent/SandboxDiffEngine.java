package com.ilmi.termon.agent;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
        String[] oldLines = splitLines(rec.originalContent);
        String[] newLines = splitLines(rec.currentContent);
        if (!rec.existedBefore && oldLines.length == 0) {
            StringBuilder sb = new StringBuilder();
            sb.append("--- /dev/null\n");
            sb.append("+++ b/").append(rec.relPath).append("\n");
            int limit = Math.min(newLines.length, 240);
            sb.append("@@ -0,0 +1,").append(newLines.length).append(" @@\n");
            for (int i = 0; i < limit; i++) {
                sb.append("+").append(newLines[i]).append("\n");
            }
            if (newLines.length > limit) {
                sb.append("... (").append(newLines.length - limit).append(" baris tambahan dipotong)\n");
            }
            return sb.toString().trim();
        }
        List<String> ops = computeDiffOps(oldLines, newLines);
        int totalOps = ops.size();
        int[] oldIdx = new int[totalOps];
        int[] newIdx = new int[totalOps];
        boolean[] changed = new boolean[totalOps];
        int oi = 1;
        int ni = 1;
        boolean anyChange = false;
        for (int i = 0; i < totalOps; i++) {
            char kind = ops.get(i).charAt(0);
            oldIdx[i] = oi;
            newIdx[i] = ni;
            if (kind == ' ') {
                oi++;
                ni++;
            } else if (kind == '-') {
                changed[i] = true;
                anyChange = true;
                oi++;
            } else {
                changed[i] = true;
                anyChange = true;
                ni++;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("--- a/").append(rec.relPath).append("\n");
        sb.append("+++ b/").append(rec.relPath).append("\n");
        if (!anyChange) {
            return sb.append("(tidak ada perbedaan)").toString();
        }
        int context = 3;
        int shownLines = 0;
        int maxLines = 240;
        int i = 0;
        while (i < totalOps && shownLines < maxLines) {
            if (!changed[i]) {
                i++;
                continue;
            }
            int hStart = Math.max(0, i - context);
            int hEnd = Math.min(totalOps - 1, i + context);
            while (hEnd + 1 < totalOps) {
                int nextChange = -1;
                int searchLimit = Math.min(totalOps - 1, hEnd + context * 2 + 1);
                for (int k = hEnd + 1; k <= searchLimit; k++) {
                    if (changed[k]) {
                        nextChange = k;
                        break;
                    }
                }
                if (nextChange < 0) break;
                hEnd = Math.min(totalOps - 1, nextChange + context);
            }
            int oldCount = 0;
            int newCount = 0;
            for (int k = hStart; k <= hEnd; k++) {
                char kind = ops.get(k).charAt(0);
                if (kind == ' ' || kind == '-') oldCount++;
                if (kind == ' ' || kind == '+') newCount++;
            }
            sb.append("@@ -").append(oldIdx[hStart]).append(",").append(oldCount)
              .append(" +").append(newIdx[hStart]).append(",").append(newCount).append(" @@\n");
            for (int k = hStart; k <= hEnd; k++) {
                if (shownLines >= maxLines) break;
                sb.append(ops.get(k)).append("\n");
                shownLines++;
            }
            i = hEnd + 1;
        }
        if (shownLines >= maxLines) {
            sb.append("... (preview dibatasi ").append(maxLines).append(" baris)\n");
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

    private static String[] splitLines(String text) {
        if (text == null || text.isEmpty()) return new String[0];
        return text.split("\\r?\\n", -1);
    }

    private static List<String> computeDiffOps(String[] oldLines, String[] newLines) {
        int oLen = oldLines.length;
        int nLen = newLines.length;
        int p = 0;
        while (p < oLen && p < nLen && oldLines[p].equals(newLines[p])) {
            p++;
        }
        int s = 0;
        while (s < (oLen - p) && s < (nLen - p) && oldLines[oLen - 1 - s].equals(newLines[nLen - 1 - s])) {
            s++;
        }
        int n = oLen - p - s;
        int m = nLen - p - s;
        List<String> ops = new ArrayList<>(oLen + Math.max(0, m - n) + 8);
        for (int i = 0; i < p; i++) {
            ops.add(" " + oldLines[i]);
        }
        if (n == 0) {
            for (int j = 0; j < m; j++) {
                ops.add("+" + newLines[p + j]);
            }
        } else if (m == 0) {
            for (int i = 0; i < n; i++) {
                ops.add("-" + oldLines[p + i]);
            }
        } else {
            int maxD = Math.min(n + m, 400);
            int offset = maxD;
            int[] v = new int[2 * maxD + 1];
            Arrays.fill(v, -1);
            v[offset + 1] = 0;
            List<int[]> trace = new ArrayList<>();
            boolean found = false;
            for (int d = 0; d <= maxD; d++) {
                trace.add(Arrays.copyOfRange(v, offset - d, offset + d + 1));
                for (int k = -d; k <= d; k += 2) {
                    int idx = offset + k;
                    int x;
                    if (k == -d || (k != d && v[idx - 1] < v[idx + 1])) {
                        x = v[idx + 1];
                    } else {
                        x = v[idx - 1] + 1;
                    }
                    int y = x - k;
                    while (x < n && y < m && oldLines[p + x].equals(newLines[p + y])) {
                        x++;
                        y++;
                    }
                    v[idx] = x;
                    if (x >= n && y >= m) {
                        found = true;
                        break;
                    }
                }
                if (found) break;
            }
            if (found) {
                List<String> rev = new ArrayList<>(n + m);
                int x = n;
                int y = m;
                for (int d = trace.size() - 1; d > 0; d--) {
                    int[] vd = trace.get(d);
                    int k = x - y;
                    int prevK;
                    if (k == -d || (k != d && vd[d + k - 1] < vd[d + k + 1])) {
                        prevK = k + 1;
                    } else {
                        prevK = k - 1;
                    }
                    int prevX = vd[d + prevK];
                    int prevY = prevX - prevK;
                    while (x > prevX && y > prevY) {
                        x--;
                        y--;
                        rev.add(" " + oldLines[p + x]);
                    }
                    if (x == prevX) {
                        y--;
                        rev.add("+" + newLines[p + y]);
                    } else {
                        x--;
                        rev.add("-" + oldLines[p + x]);
                    }
                }
                while (x > 0 && y > 0) {
                    x--;
                    y--;
                    rev.add(" " + oldLines[p + x]);
                }
                for (int i = rev.size() - 1; i >= 0; i--) {
                    ops.add(rev.get(i));
                }
            } else {
                for (int i = 0; i < n; i++) {
                    ops.add("-" + oldLines[p + i]);
                }
                for (int j = 0; j < m; j++) {
                    ops.add("+" + newLines[p + j]);
                }
            }
        }
        for (int i = 0; i < s; i++) {
            ops.add(" " + oldLines[oLen - s + i]);
        }
        return ops;
    }

    private static int[] computeLineCounts(String before, String after) {
        String[] oldLines = splitLines(before);
        String[] newLines = splitLines(after);
        List<String> ops = computeDiffOps(oldLines, newLines);
        int added = 0;
        int removed = 0;
        for (String op : ops) {
            if (op.isEmpty()) continue;
            char kind = op.charAt(0);
            if (kind == '+') added++;
            else if (kind == '-') removed++;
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
                        o.put("diffAlgo", 2);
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
                    String origC = o.optString("originalContent", "");
                    String currC = o.optString("currentContent", "");
                    int addC = o.optInt("addedLines", 0);
                    int remC = o.optInt("removedLines", 0);
                    int[] stats = o.optInt("diffAlgo", 1) >= 2 ? new int[]{addC, remC} : computeLineCounts(origC, currC);
                    RECORDS.put(rp, new SnapshotRecord(
                        rp,
                        origC,
                        currC,
                        stats[0],
                        stats[1],
                        o.optLong("updatedAtMs", 0L),
                        o.optBoolean("existedBefore", false)
                    ));
                }
            }
        } catch (Throwable ignored) {}
    }
}
