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
        "Siap & Terverifikasi"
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

    private TaskPipelineTracker() {}

    public synchronized void startRun(boolean isDeepMode) {
        long now = System.currentTimeMillis();
        hasRun = true;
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
    }

    public synchronized void recordToolCall(String rawCmd, String toolOut) {
        if (!hasRun) startRun(AgentBrain.DEEP_MODE);
        long now = System.currentTimeMillis();
        String cmd = rawCmd != null ? rawCmd.trim() : "";
        String low = cmd.toLowerCase(Locale.US);
        String out = toolOut != null ? toolOut.trim() : "";
        String outLow = out.toLowerCase(Locale.US);

        boolean refused = out.startsWith("[CLEAN_ROOM_REFUSED]") || out.startsWith("[SANDBOX BLOCKED]") || out.startsWith("[SAFETY BLOCKED]");
        boolean hasErr = refused || outLow.contains("[error]") || outLow.contains("gagal:") || outLow.contains("error:");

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
    }

    private void transitionToStage(int nextStage, long now) {
        if (currentStage >= 0 && currentStage < nextStage && statuses[currentStage] == STATUS_RUNNING) {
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
}
