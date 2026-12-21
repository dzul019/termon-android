package com.ilmi.termon.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TaskPipelineTracker {
    public static final int STAGE_STUDY = 0;
    public static final int STAGE_BUILD = 1;
    public static final int STAGE_CHECK = 2;
    public static final int STAGE_READY = 3;

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_DONE = 2;
    public static final int STATUS_FAILED = 3;

    public static final String[] STAGE_CODES = {"STUDY", "BUILD", "CHECK", "READY"};
    public static final String[] STAGE_TITLES = {
        "Pelajari & Petakan Target",
        "Bangun & Ubah Kode",
        "Verifikasi & Audit Bukti",
        "Selesai"
    };

    public static final class StageSnapshot {
        public final int index;
        public final String code;
        public final String title;
        public final int status;
        public final long elapsedMs;
        public final List<String> evidences;

        public StageSnapshot(int index, String code, String title, int status, long elapsedMs, List<String> evidences) {
            this.index = index;
            this.code = code;
            this.title = title;
            this.status = status;
            this.elapsedMs = elapsedMs;
            this.evidences = evidences;
        }
    }

    public static final class RunSnapshot {
        public final boolean hasRun;
        public final boolean deepMode;
        public final boolean active;
        public final int filesStudied;
        public final int filesBuilt;
        public final int checksPassed;
        public final int checksFailed;
        public final int deepToolsUsed;
        public final long totalElapsedMs;
        public final List<StageSnapshot> stages;

        public RunSnapshot(boolean hasRun, boolean deepMode, boolean active, int filesStudied, int filesBuilt,
                           int checksPassed, int checksFailed, int deepToolsUsed, long totalElapsedMs,
                           List<StageSnapshot> stages) {
            this.hasRun = hasRun;
            this.deepMode = deepMode;
            this.active = active;
            this.filesStudied = filesStudied;
            this.filesBuilt = filesBuilt;
            this.checksPassed = checksPassed;
            this.checksFailed = checksFailed;
            this.deepToolsUsed = deepToolsUsed;
            this.totalElapsedMs = totalElapsedMs;
            this.stages = stages;
        }
    }

    private static final TaskPipelineTracker INSTANCE = new TaskPipelineTracker();

    public static TaskPipelineTracker getInstance() {
        return INSTANCE;
    }

    private final int[] statuses = new int[4];
    private final long[] startMs = new long[4];
    private final long[] endMs = new long[4];
    @SuppressWarnings("unchecked")
    private final List<String>[] evidences = new List[]{
        new ArrayList<String>(),
        new ArrayList<String>(),
        new ArrayList<String>(),
        new ArrayList<String>()
    };

    private boolean hasRun = false;
    private boolean deepMode = false;
    private boolean active = false;
    private long runStartMs = 0L;
    private long runEndMs = 0L;
    private int currentStage = -1;
    private int filesStudied = 0;
    private int filesBuilt = 0;
    private int checksPassed = 0;
    private int checksFailed = 0;
    private int deepToolsUsed = 0;
    private boolean resetPending = false;
    private String activeSessionId = "";

    private TaskPipelineTracker() {}

    private static String snapshotFileName(String sessionId) {
        if (sessionId == null || sessionId.trim().isEmpty()) {
            return "termon_pipeline_snapshot.json";
        }
        String safe = sessionId.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        if (safe.length() > 48) safe = safe.substring(0, 48);
        if (safe.isEmpty()) return "termon_pipeline_snapshot.json";
        return "termon_pipeline_" + safe + ".json";
    }

    public synchronized void switchSession(android.content.Context ctx, String sessionId) {
        String nextId = sessionId != null ? sessionId.trim() : "";
        if (nextId.equals(activeSessionId) && hasRun) return;
        activeSessionId = nextId;
        hasRun = false;
        resetPending = false;
        deepMode = false;
        active = false;
        runStartMs = 0L;
        runEndMs = 0L;
        currentStage = -1;
        filesStudied = 0;
        filesBuilt = 0;
        checksPassed = 0;
        checksFailed = 0;
        deepToolsUsed = 0;
        for (int i = 0; i < 4; i++) {
            statuses[i] = STATUS_PENDING;
            startMs[i] = 0L;
            endMs[i] = 0L;
            evidences[i].clear();
        }
        android.content.Context appCtx = ctx != null ? ctx.getApplicationContext() : AgentBrain.appContext;
        if (appCtx != null) {
            restoreFromDiskIfNeeded(appCtx);
        }
    }

    public synchronized void reset(android.content.Context ctx) {
        hasRun = false;
        resetPending = true;
        deepMode = false;
        active = false;
        runStartMs = 0L;
        runEndMs = 0L;
        currentStage = -1;
        filesStudied = 0;
        filesBuilt = 0;
        checksPassed = 0;
        checksFailed = 0;
        deepToolsUsed = 0;
        for (int i = 0; i < 4; i++) {
            statuses[i] = STATUS_PENDING;
            startMs[i] = 0L;
            endMs[i] = 0L;
            evidences[i].clear();
        }
        final android.content.Context appCtx = ctx != null ? ctx.getApplicationContext() : AgentBrain.appContext;
        if (appCtx != null) {
            Thread t = new Thread(() -> {
                synchronized (TaskPipelineTracker.this) {
                    if (hasRun) {
                        resetPending = false;
                        return;
                    }
                    try {
                        java.io.File f = new java.io.File(appCtx.getFilesDir(), snapshotFileName(activeSessionId));
                        if (f.exists()) f.delete();
                    } catch (Throwable ignored) {}
                    resetPending = false;
                }
            });
            t.setDaemon(true);
            t.start();
        } else {
            resetPending = false;
        }
    }

    public synchronized void startRun(boolean isDeepMode) {
        long now = System.currentTimeMillis();
        hasRun = true;
        resetPending = false;
        deepMode = isDeepMode;
        active = true;
        runStartMs = now;
        runEndMs = 0L;
        currentStage = STAGE_STUDY;
        filesStudied = 0;
        filesBuilt = 0;
        checksPassed = 0;
        checksFailed = 0;
        deepToolsUsed = 0;
        for (int i = 0; i < 4; i++) {
            statuses[i] = STATUS_PENDING;
            startMs[i] = 0L;
            endMs[i] = 0L;
            evidences[i].clear();
        }
        statuses[STAGE_STUDY] = STATUS_RUNNING;
        startMs[STAGE_STUDY] = now;
        SandboxDiffEngine.clear();
        saveToDiskQuiet();
    }

    public synchronized void recordToolCall(String rawCmd, String toolOut) {
        if (!hasRun) startRun(AgentBrain.DEEP_MODE);
        long now = System.currentTimeMillis();
        String cmd = rawCmd != null ? rawCmd.trim() : "";
        String low = cmd.toLowerCase(Locale.US);
        String out = toolOut != null ? toolOut.trim() : "";
        String outLow = out.toLowerCase(Locale.US);

        boolean refused = out.startsWith("[CLEAN_ROOM_REFUSED]") || out.startsWith("[SANDBOX BLOCKED]") || out.startsWith("[SAFETY BLOCKED]") || out.startsWith("[SENTINEL BLOCKED]");
        boolean explicitToolErr = outLow.startsWith("[error]") || outLow.startsWith("[write error]")
            || outLow.startsWith("[unzip error]") || outLow.startsWith("[patch error]")
            || outLow.startsWith("[timeout") || outLow.startsWith("gagal:") || outLow.startsWith("error:");
        boolean checkFail = (low.startsWith("check_code") || low.startsWith("deep_code_audit"))
            && (outLow.contains("syntax error") || outLow.contains("kurung tidak seimbang") || outLow.contains("error ditemukan"));
        boolean hasErr = refused || explicitToolErr || checkFail;

        if (low.startsWith("deep_")) {
            deepToolsUsed++;
        }

        int stage;
        if (low.startsWith("check_code") || low.startsWith("deep_code_audit") || low.startsWith("diff ")
                || low.startsWith("review") || low.startsWith("validate") || low.startsWith("test ")) {
            stage = STAGE_CHECK;
            if (hasErr) checksFailed++;
            else checksPassed++;
        } else if (low.startsWith("write ") || low.startsWith("patch ") || low.startsWith("append ")
                || low.startsWith("mkdir ") || low.startsWith("rm ") || low.startsWith("mv ")
                || low.startsWith("cp ") || low.startsWith("zip ") || low.startsWith("gh_push") || low.startsWith("git_push")) {
            stage = STAGE_BUILD;
            if (!hasErr) filesBuilt++;
        } else {
            stage = STAGE_STUDY;
            if (!hasErr) filesStudied++;
        }

        transitionToStage(stage, now);
        if (hasErr && stage == STAGE_CHECK) {
            statuses[STAGE_CHECK] = STATUS_FAILED;
        }

        String summary = buildEvidenceLine(cmd, out, hasErr);
        List<String> list = evidences[stage];
        if (list.size() >= 8) list.remove(0);
        list.add(summary);
        saveToDiskQuiet();
    }

    public synchronized void finishRun(boolean success, String finalNote) {
        if (!hasRun) return;
        long now = System.currentTimeMillis();
        active = false;
        runEndMs = now;
        for (int i = 0; i < 3; i++) {
            if (statuses[i] == STATUS_RUNNING) {
                statuses[i] = success ? STATUS_DONE : STATUS_FAILED;
                if (endMs[i] == 0L) endMs[i] = now;
            }
        }
        startMs[STAGE_READY] = now;
        endMs[STAGE_READY] = now;
        statuses[STAGE_READY] = success ? STATUS_DONE : STATUS_FAILED;
        evidences[STAGE_READY].clear();
        String note = (finalNote != null && !finalNote.trim().isEmpty())
            ? finalNote.trim()
            : String.format(Locale.US, "Study %d · Build %d · Check %d/%d",
                filesStudied, filesBuilt, checksPassed, checksPassed + checksFailed);
        evidences[STAGE_READY].add(note);
        currentStage = STAGE_READY;
        saveToDiskQuiet();
    }

    private void transitionToStage(int nextStage, long now) {
        if (currentStage >= 0 && currentStage != nextStage && statuses[currentStage] == STATUS_RUNNING) {
            statuses[currentStage] = STATUS_DONE;
            if (endMs[currentStage] == 0L) endMs[currentStage] = now;
        }
        if (startMs[nextStage] == 0L) startMs[nextStage] = now;
        statuses[nextStage] = STATUS_RUNNING;
        endMs[nextStage] = 0L;
        currentStage = nextStage;
    }

    private String buildEvidenceLine(String cmd, String out, boolean hasErr) {
        String shortCmd = cmd.length() > 48 ? (cmd.substring(0, 48) + "...") : cmd;
        String firstLine = "";
        if (!out.isEmpty()) {
            int nl = out.indexOf('\n');
            firstLine = (nl > 0 ? out.substring(0, nl) : out).trim();
            if (firstLine.length() > 64) firstLine = firstLine.substring(0, 64) + "...";
        }
        String prefix = hasErr ? "[!] " : "";
        if (firstLine.isEmpty()) return prefix + shortCmd;
        return prefix + shortCmd + " -> " + firstLine;
    }

    public synchronized RunSnapshot snapshot() {
        long now = System.currentTimeMillis();
        List<StageSnapshot> out = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            long dur = 0L;
            if (startMs[i] > 0L) {
                long end = endMs[i] > 0L ? endMs[i] : (statuses[i] == STATUS_RUNNING ? now : startMs[i]);
                dur = Math.max(0L, end - startMs[i]);
            }
            out.add(new StageSnapshot(i, STAGE_CODES[i], STAGE_TITLES[i], statuses[i], dur, new ArrayList<>(evidences[i])));
        }
        long total = runStartMs > 0L ? Math.max(0L, (runEndMs > 0L ? runEndMs : now) - runStartMs) : 0L;
        return new RunSnapshot(hasRun, deepMode, active, filesStudied, filesBuilt, checksPassed, checksFailed, deepToolsUsed, total, out);
    }

    public List<SandboxDiffEngine.FileDiffSummary> getDiffSummaries() {
        return SandboxDiffEngine.listSummaries();
    }

    private void saveToDiskQuiet() {
        saveToDisk(AgentBrain.appContext);
    }

    public synchronized void saveToDisk(android.content.Context ctx) {
        if (ctx == null || !hasRun) return;
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("hasRun", hasRun);
            root.put("deepMode", deepMode);
            root.put("active", active);
            root.put("runStartMs", runStartMs);
            root.put("runEndMs", runEndMs);
            root.put("currentStage", currentStage);
            root.put("filesStudied", filesStudied);
            root.put("filesBuilt", filesBuilt);
            root.put("checksPassed", checksPassed);
            root.put("checksFailed", checksFailed);
            root.put("deepToolsUsed", deepToolsUsed);
            org.json.JSONArray stArr = new org.json.JSONArray();
            for (int i = 0; i < 4; i++) {
                org.json.JSONObject sObj = new org.json.JSONObject();
                sObj.put("status", statuses[i]);
                sObj.put("startMs", startMs[i]);
                sObj.put("endMs", endMs[i]);
                org.json.JSONArray evArr = new org.json.JSONArray();
                for (String ev : evidences[i]) evArr.put(ev);
                sObj.put("evidences", evArr);
                stArr.put(sObj);
            }
            root.put("stages", stArr);
            byte[] payload = root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String fn = snapshotFileName(activeSessionId);
            java.io.File out = new java.io.File(ctx.getFilesDir(), fn);
            java.io.File tmp = new java.io.File(ctx.getFilesDir(), fn + ".tmp");
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp, false)) {
                fos.write(payload);
                fos.flush();
            }
            if (!tmp.renameTo(out)) {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out, false)) {
                    fos.write(payload);
                    fos.flush();
                }
                tmp.delete();
            }
            pruneOldSnapshots(ctx.getFilesDir(), 40);
        } catch (Throwable ignored) {}
    }

    private static void pruneOldSnapshots(java.io.File dir, int maxKeep) {
        if (dir == null || !dir.isDirectory()) return;
        java.io.File[] files = dir.listFiles((d, name) ->
            name != null && name.startsWith("termon_pipeline_") && name.endsWith(".json"));
        if (files == null || files.length <= maxKeep) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = maxKeep; i < files.length; i++) {
            try { files[i].delete(); } catch (Throwable ignored) {}
        }
    }

    public synchronized void restoreFromDiskIfNeeded(android.content.Context ctx) {
        if (hasRun || resetPending || ctx == null) return;
        try {
            java.io.File f = new java.io.File(ctx.getFilesDir(), snapshotFileName(activeSessionId));
            if (!f.exists() || f.length() == 0L || f.length() > 512L * 1024L) return;
            byte[] buf = new byte[(int) f.length()];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = fis.read(buf, off, buf.length - off)) > 0) off += n;
            }
            org.json.JSONObject root = new org.json.JSONObject(new String(buf, java.nio.charset.StandardCharsets.UTF_8));
            if (!root.optBoolean("hasRun", false)) return;
            hasRun = true;
            deepMode = root.optBoolean("deepMode", false);
            active = false;
            runStartMs = root.optLong("runStartMs", 0L);
            runEndMs = root.optLong("runEndMs", runStartMs);
            currentStage = root.optInt("currentStage", STAGE_READY);
            filesStudied = root.optInt("filesStudied", 0);
            filesBuilt = root.optInt("filesBuilt", 0);
            checksPassed = root.optInt("checksPassed", 0);
            checksFailed = root.optInt("checksFailed", 0);
            deepToolsUsed = root.optInt("deepToolsUsed", 0);
            org.json.JSONArray stArr = root.optJSONArray("stages");
            if (stArr != null) {
                for (int i = 0; i < 4 && i < stArr.length(); i++) {
                    org.json.JSONObject sObj = stArr.optJSONObject(i);
                    if (sObj == null) continue;
                    int st = sObj.optInt("status", STATUS_PENDING);
                    statuses[i] = (st == STATUS_RUNNING) ? STATUS_DONE : st;
                    startMs[i] = sObj.optLong("startMs", 0L);
                    endMs[i] = sObj.optLong("endMs", startMs[i]);
                    evidences[i].clear();
                    org.json.JSONArray evArr = sObj.optJSONArray("evidences");
                    if (evArr != null) {
                        for (int j = 0; j < evArr.length(); j++) {
                            String ev = evArr.optString(j, "");
                            if (!ev.isEmpty()) evidences[i].add(ev);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
