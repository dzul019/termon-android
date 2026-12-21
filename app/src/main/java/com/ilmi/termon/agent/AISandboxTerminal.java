package com.ilmi.termon.agent;

import android.content.Context;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.io.OutputStream;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

public class AISandboxTerminal {
    private static final int MAX_OUTPUT_BYTES = 16384;
    private static final long MAX_DOWNLOAD_BYTES = 100L * 1024L * 1024L;
    private static final int MAX_ZIP_FILES = 250;
    private static final int MAX_OUTLINE_ENTRIES = 2000;
    private static final long TIMEOUT_SECONDS = 6L;

    private static final Pattern GH_REPO_PATTERN = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");
    private static final Pattern GH_PATH_PATTERN = Pattern.compile("^[A-Za-z0-9._/-]{1,256}$");

    private static boolean isValidGhTarget(String repo, String path) {
        if (repo == null || path == null) return false;
        if (!GH_REPO_PATTERN.matcher(repo).matches()) return false;
        if (!GH_PATH_PATTERN.matcher(path).matches()) return false;
        return !path.startsWith("/") && !path.contains("..") && !path.contains("//");
    }

    private static final Set<String> ALLOWED_COMMANDS = new HashSet<>(Arrays.asList(
        "cd", "ls", "pwd", "cat", "head", "tail", "find", "wc",
        "sort", "uniq", "diff", "cut", "tr", "stat",
        "md5sum", "sha256sum", "base64", "echo", "printf", "mkdir",
        "touch", "cp", "mv", "rm", "date", "uname", "which", "basename",
        "dirname", "seq", "expr", "test", "true", "false",
        "tree", "nl", "fold", "file", "du",
        "strings", "rev", "paste", "comm", "expand", "unexpand"
    ));

    private static final String[] BLOCKED_PATTERNS = {
        "su ", "su\t", "/su", "sudo", "magisk", "mount", "umount",
        "reboot", "poweroff", "shutdown", "dd ", "mkfs", "insmod", "rmmod",
        "setenforce", "setprop", "pm ", "am ", "iptables", "ip ",
        "/system", "/vendor", "/sys/", "/proc/", "/dev/", "/data/",
        "/sdcard", "/storage", ".."
    };

    private static final String PREF_SANDBOX = "termon_sandbox_state";
    private static final String KEY_ACTIVE_SESSION = "active_session_id";
    private static volatile String activeSessionId = "default";
    private final String boundSessionId;
    private final Context appContext;
    private final File sandboxDir;
    private final AISkillLibrary skillLibrary;

    public static void setActiveSessionId(String sessionId) {
        if (sessionId == null || sessionId.trim().isEmpty()) {
            activeSessionId = "default";
        } else {
            activeSessionId = sessionId.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        }
    }

    public static void setActiveSessionId(Context ctx, String sessionId) {
        setActiveSessionId(sessionId);
        if (ctx != null) {
            ctx.getApplicationContext().getSharedPreferences(PREF_SANDBOX, Context.MODE_PRIVATE)
                .edit().putString(KEY_ACTIVE_SESSION, activeSessionId).apply();
        }
    }

    public static void restoreActiveSessionId(Context ctx) {
        if (ctx == null) return;
        String saved = ctx.getApplicationContext().getSharedPreferences(PREF_SANDBOX, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_SESSION, "");
        if (saved != null && !saved.trim().isEmpty()) {
            setActiveSessionId(saved);
        }
    }

    public static String getActiveSessionId() {
        return activeSessionId;
    }

    public static void deleteSessionSandbox(Context ctx, String sessionId) {
        if (ctx == null || sessionId == null || sessionId.trim().isEmpty()) return;
        String safe = sessionId.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        File dir = new File(new File(new File(ctx.getApplicationContext().getFilesDir(), "ai_sandbox"), "sessions"), safe);
        deleteRecursive(dir);
    }

    public static void clearAllSessionSandboxes(Context ctx) {
        if (ctx == null) return;
        File sessionsRoot = new File(new File(ctx.getApplicationContext().getFilesDir(), "ai_sandbox"), "sessions");
        deleteRecursive(sessionsRoot);
    }

    private static void deleteRecursive(File f) {
        if (f == null) return;
        try {
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) {
                try { f.delete(); } catch (Throwable ignored) {}
                return;
            }
        } catch (Throwable ignored) {}
        if (!f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRecursive(k);
            }
        }
        try { f.delete(); } catch (Throwable ignored) {}
    }

    public AISandboxTerminal(Context context) {
        this(context, null);
    }

    public AISandboxTerminal(Context context, String boundSessionId) {
        this.appContext = context.getApplicationContext();
        if ("default".equals(activeSessionId)) restoreActiveSessionId(this.appContext);
        if (boundSessionId != null && !boundSessionId.trim().isEmpty()) {
            this.boundSessionId = boundSessionId.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        } else {
            this.boundSessionId = null;
        }
        this.sandboxDir = new File(context.getFilesDir(), "ai_sandbox");
        if (!sandboxDir.exists()) sandboxDir.mkdirs();
        File skillsDir = new File(sandboxDir, "skills");
        if (!skillsDir.exists()) skillsDir.mkdirs();
        this.skillLibrary = new AISkillLibrary(context);
    }

    public String getBoundSessionId() {
        return boundSessionId;
    }

    public AISkillLibrary getSkillLibrary() {
        return skillLibrary;
    }

    public File getRootSandboxDir() {
        if (!sandboxDir.exists()) sandboxDir.mkdirs();
        return sandboxDir;
    }

    public File getSandboxDir() {
        String rawId = (boundSessionId != null && !boundSessionId.isEmpty()) ? boundSessionId : activeSessionId;
        String safeId = rawId != null ? rawId.replaceAll("[^a-zA-Z0-9._-]", "_") : "default";
        while (safeId.contains("..")) safeId = safeId.replace("..", "_");
        if (safeId.isEmpty() || ".".equals(safeId)) safeId = "default";
        File sessionDir = new File(new File(getRootSandboxDir(), "sessions"), safeId);
        if (!sessionDir.exists()) sessionDir.mkdirs();
        return sessionDir;
    }

    public String getActiveFilesSummary() {
        File dir = getSandboxDir();
        StringBuilder sb = new StringBuilder();
        int[] shown = {0};
        collectActiveFiles(dir, "", sb, shown, 0);
        return sb.toString();
    }

    private void recordSessionChange(String action, String target) {
        try {
            File logF = new File(getSandboxDir(), ".session_changes.log");
            String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
            try (java.io.FileWriter fw = new java.io.FileWriter(logF, true)) {
                fw.write(ts + " | " + action + " -> " + target + "\n");
            }
        } catch (Throwable ignored) {}
    }

    public String getRecentChangeLog() {
        try {
            File logF = new File(getSandboxDir(), ".session_changes.log");
            if (!logF.exists()) return "";
            java.util.List<String> lines = new java.util.ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(logF), StandardCharsets.UTF_8))) {
                String l;
                while ((l = br.readLine()) != null) {
                    if (!l.trim().isEmpty()) lines.add(l.trim());
                }
            }
            if (lines.isEmpty()) return "";
            int start = Math.max(0, lines.size() - 8);
            StringBuilder sb = new StringBuilder();
            for (int i = start; i < lines.size(); i++) {
                sb.append("- ").append(lines.get(i));
                if (i == lines.size() - 1) sb.append(" [TERBARU]");
                sb.append("\n");
            }
            return sb.toString().trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public String buildSessionFileTree() {
        File dir = getSandboxDir();
        StringBuilder sb = new StringBuilder();
        int[] count = {0};
        walkFileTree(dir, "", sb, count, 0);
        return sb.toString().trim();
    }

    private void walkFileTree(File dir, String prefix, StringBuilder sb, int[] count, int depth) {
        if (dir == null || !dir.exists() || depth > 4 || count[0] >= 45) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            if (f == null || count[0] >= 45) break;
            String n = f.getName();
            if (n.endsWith(".bak") || n.startsWith(".") || "node_modules".equals(n)) continue;
            String rel = prefix.isEmpty() ? n : (prefix + "/" + n);
            if (f.isDirectory()) {
                sb.append("- ").append(rel).append("/\n");
                count[0]++;
                walkFileTree(f, rel, sb, count, depth + 1);
            } else if (f.isFile()) {
                sb.append("- ").append(rel).append(" (").append(Math.max(1L, f.length() / 1024L)).append(" KB)\n");
                count[0]++;
            }
        }
    }

    private void collectActiveFiles(File dir, String prefix, StringBuilder sb, int[] shown, int depth) {
        if (dir == null || !dir.exists() || depth > 3 || shown[0] >= 18) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f == null || shown[0] >= 18) break;
            String n = f.getName();
            if (n.endsWith(".bak") || n.startsWith(".") || "node_modules".equals(n)) continue;
            String rel = prefix.isEmpty() ? n : (prefix + "/" + n);
            if (f.isDirectory()) {
                collectActiveFiles(f, rel, sb, shown, depth + 1);
            } else if (f.isFile()) {
                if (shown[0] > 0) sb.append(", ");
                long kb = Math.max(1L, f.length() / 1024L);
                sb.append(rel).append(" (").append(kb).append(" KB)");
                shown[0]++;
            }
        }
    }

    private String unquote(String arg) {
        if (arg == null) return "";
        String s = arg.trim();
        while ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
            if (s.length() < 2) break;
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    public String sanitizeFilename(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "file.txt";
        String base = new File(raw).getName();
        base = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (base.isEmpty() || base.startsWith(".")) base = "file_" + base;
        return base;
    }

    public File findSessionFile(String nameOrRel) {
        try {
            File f = resolveSafePath(nameOrRel);
            return f.exists() ? f : null;
        } catch (Exception e) {
            return null;
        }
    }

    private File findNestedFileByName(File dir, String targetName, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 4) return null;
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (k == null) continue;
            if (k.isFile() && k.getName().equalsIgnoreCase(targetName)) return k;
        }
        for (File k : kids) {
            if (k != null && k.isDirectory() && !"node_modules".equals(k.getName())) {
                File found = findNestedFileByName(k, targetName, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private File resolveSafePath(String relPath) throws Exception {
        String clean = unquote(relPath).replace("\\", "/");
        if (clean.startsWith("./")) clean = clean.substring(2);
        if (clean.startsWith("/sandbox/")) clean = clean.substring(9);
        if (clean.isEmpty() || clean.startsWith("/") || clean.contains("..")) {
            throw new SecurityException("Blocked path escape: " + relPath);
        }
        File baseDir = (clean.startsWith("skills/") || clean.equals("skills") || clean.equals("trajectories.jsonl"))
            ? getRootSandboxDir()
            : getSandboxDir();
        File target = new File(baseDir, clean);
        if (!target.exists()) {
            File alt = new File(baseDir, sanitizeFilename(clean));
            if (alt.exists()) {
                target = alt;
            } else if (!clean.contains("/")) {
                File nested = findNestedFileByName(baseDir, clean, 0);
                if (nested != null) target = nested;
            } else {
                File nestedSuffix = findNestedFileBySuffix(baseDir, baseDir.getAbsolutePath(), clean, 0);
                if (nestedSuffix != null) target = nestedSuffix;
            }
        }
        String canonRoot = baseDir.getCanonicalPath();
        String canonTarget = target.getCanonicalPath();
        if (!canonTarget.equals(canonRoot) && !canonTarget.startsWith(canonRoot + File.separator)) {
            throw new SecurityException("Path outside sandbox");
        }
        return target;
    }

    private File findNestedFileBySuffix(File dir, String rootPath, String relSuffix, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 5) return null;
        File[] list = dir.listFiles();
        if (list == null) return null;
        String normSuffix = "/" + relSuffix.replace("\\", "/").toLowerCase(java.util.Locale.ROOT);
        for (File f : list) {
            String p = f.getAbsolutePath().replace("\\", "/").toLowerCase(java.util.Locale.ROOT);
            if (p.endsWith(normSuffix)) return f;
            if (f.isDirectory()) {
                File found = findNestedFileBySuffix(f, rootPath, relSuffix, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private boolean isInsideSandbox(File f) throws java.io.IOException {
        if (f == null) return false;
        String rootCanon = getSandboxDir().getCanonicalPath();
        String targetCanon = f.getCanonicalPath();
        return targetCanon.equals(rootCanon) || targetCanon.startsWith(rootCanon + File.separator);
    }

    public File saveFile(String rawName, byte[] data) throws Exception {
        String safe = sanitizeFilename(rawName);
        File target = new File(getSandboxDir(), safe);
        String canonRoot = getSandboxDir().getCanonicalPath();
        if (!target.getCanonicalPath().startsWith(canonRoot + File.separator)) {
            throw new SecurityException("Path outside sandbox");
        }
        try (FileOutputStream fos = new FileOutputStream(target)) {
            fos.write(data);
        }
        return target;
    }

    public String execute(String rawCommand) {
        if (rawCommand == null || rawCommand.trim().isEmpty()) return "";
        String rawTrim = rawCommand.trim();
        SentinelPolicy.Decision sentinelDecision = SafetyGuard.getInstance().validateCommand(rawTrim);
        if (!sentinelDecision.allowed) {
            return "[SENTINEL BLOCKED] " + sentinelDecision.reason;
        }
        String cmd = CredentialProxy.injectForExecution(rawTrim);
        String low = cmd.toLowerCase();

        if ("skills".equals(low)) {
            List<String> names = skillLibrary.listSkillNames();
            return "Skill AI (" + names.size() + "): " + String.join(", ", names);
        }
        if (low.startsWith("skill ")) {
            String body = skillLibrary.getSkillBody(unquote(cmd.substring(6)));
            return body != null ? body : "Skill tidak ditemukan.";
        }
        if (low.startsWith("unzip ")) {
            return unzipArchive(cmd.substring(6).trim());
        }
        if (low.startsWith("outline ")) {
            return outlineCodeFile(cmd.substring(8).trim());
        }
        if (low.startsWith("read ")) {
            return readFileWithLines(cmd.substring(5).trim());
        }
        if (low.startsWith("write ")) {
            return writeFileCommand(cmd.substring(6));
        }
        if (low.startsWith("patch ")) {
            return patchFileCommand(cmd.substring(6));
        }
        if (low.startsWith("review ")) {
            return reviewCodeFile(cmd.substring(7).trim());
        }
        if (low.startsWith("check_code ")) {
            return checkCodeFile(unquote(cmd.substring(11)));
        }
        if (low.startsWith("dep_impact ")) {
            return CodebaseIntelligence.findDependentFiles(getSandboxDir(), unquote(cmd.substring(11)), 2);
        }
        if (low.startsWith("blast_radius ")) {
            return CodebaseIntelligence.findDependentFiles(getSandboxDir(), unquote(cmd.substring(13)), 2);
        }
        if ("code_hubs".equals(low)) {
            return CodebaseIntelligence.getCentralHubsSummary(getSandboxDir(), 10);
        }
        if (low.startsWith("read_raw_output ")) {
            return ToolOutputCompressor.readRawOutput(cmd.substring(16).trim());
        }
        if (low.startsWith("symbol_refs ")) {
            return CodebaseIntelligence.symbolRefs(getSandboxDir(), unquote(cmd.substring(12)));
        }
        if ("sandbox_diff".equals(low)) {
            return CodebaseIntelligence.sandboxDiffSummary();
        }
        if ("xml_id_check".equals(low) || "manifest_audit".equals(low)) {
            return CodebaseIntelligence.xmlIdCheckAndManifestAudit(getSandboxDir());
        }
        if ("dead_code_scan".equals(low)) {
            return CodebaseIntelligence.deadCodeScan(getSandboxDir());
        }
        if ("secret_scan".equals(low)) {
            return CodebaseIntelligence.secretScan(getSandboxDir());
        }
        if (low.startsWith("termux_run ")) {
            return TermuxBridge.runCommand(appContext, cmd.substring(11).trim(), true);
        }
        if (low.startsWith("rollback ")) {
            return rollbackFileCommand(unquote(cmd.substring(9)));
        }
        if (low.startsWith("zip ")) {
            return createZipArchive(cmd.substring(4).trim());
        }
        if (low.startsWith("gh_pull ")) {
            return githubPull(cmd.substring(8).trim());
        }
        if (low.startsWith("gh_push ")) {
            return githubPush(cmd.substring(8).trim());
        }
        if (low.startsWith("port_check ")) {
            return portCheck(cmd.substring(11).trim());
        }
        if (low.startsWith("grep ")) {
            return grepSandbox(cmd.substring(5).trim());
        }
        if (low.startsWith("find ")) {
            return findSandbox(cmd.substring(5).trim());
        }
        if (low.startsWith("diff ")) {
            return diffSandbox(cmd.substring(5).trim());
        }
        if (low.startsWith("hash ")) {
            return hashSandboxFile(unquote(cmd.substring(5)));
        }
        if (low.startsWith("json_fmt ")) {
            return formatJsonFile(unquote(cmd.substring(9)));
        }
        if (low.startsWith("b64enc ")) {
            return android.util.Base64.encodeToString(cmd.substring(7).getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
        }
        if (low.startsWith("b64dec ")) {
            try {
                return new String(android.util.Base64.decode(cmd.substring(7).trim(), android.util.Base64.DEFAULT), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "Base64 tidak valid: " + e.getMessage();
            }
        }
        if (low.startsWith("dns_lookup ")) {
            return dnsLookup(unquote(cmd.substring(11)));
        }
        if (low.startsWith("http_head ")) {
            return httpHeadCheck(unquote(cmd.substring(10)));
        }
        if (low.startsWith("web_search ")) {
            return webSearch(unquote(cmd.substring(11)));
        }
        if (low.startsWith("gh_search ")) {
            return searchGitHubRepos(unquote(cmd.substring(10)));
        }
        if (low.startsWith("hf_search ")) {
            return searchHuggingFace(unquote(cmd.substring(10)));
        }
        if (low.startsWith("fetch ")) {
            return fetchUrl(unquote(cmd.substring(6)));
        }
        if (low.startsWith("download ")) {
            return downloadFileCommand(cmd.substring(9).trim());
        }
        if (low.startsWith("app_open ")) {
            return openDeviceApp(cmd.substring(9).trim());
        }
        if (low.startsWith("app_list")) {
            String filter = cmd.length() > 8 ? cmd.substring(8).trim() : "";
            return listDeviceApps(filter);
        }
        if (low.equals("ui_tree") || low.startsWith("ui_tree ")) {
            return execUiTree();
        }
        if (low.startsWith("skill_learn ")) {
            return execSkillLearn(cmd.substring(12).trim());
        }
        if (low.startsWith("memory_learn ")) {
            return execMemoryLearn(cmd.substring(13).trim());
        }
        if (low.startsWith("ui_click_id ")) {
            return execUiClickId(cmd.substring(12).trim());
        }
        if (low.startsWith("ui_click_idx ")) {
            return execUiClickIdx(cmd.substring(13).trim());
        }
        if (low.startsWith("ui_repeat ")) {
            return execUiRepeat(cmd.substring(10).trim());
        }
        if (low.startsWith("ui_click ")) {
            return execUiClick(cmd.substring(9).trim());
        }
        if (low.startsWith("ui_double_tap ")) {
            return execUiDoubleTap(cmd.substring(14).trim());
        }
        if (low.startsWith("ui_tap ")) {
            return execUiTap(cmd.substring(7).trim(), 65L);
        }
        if (low.startsWith("ui_longpress ")) {
            return execUiTap(cmd.substring(13).trim(), 700L);
        }
        if (low.startsWith("ui_type_send ")) {
            return execUiTypeSend(cmd.substring(13).trim());
        }
        if (low.startsWith("ui_type_idx_enter ")) {
            return execUiTypeIdx(cmd.substring(18).trim(), true);
        }
        if (low.startsWith("ui_type_idx ")) {
            return execUiTypeIdx(cmd.substring(12).trim(), false);
        }
        if (low.startsWith("ui_type_enter ")) {
            return execUiType(cmd.substring(14).trim(), true);
        }
        if (low.startsWith("ui_type ")) {
            return execUiType(cmd.substring(8).trim(), false);
        }
        if (low.startsWith("ui_scroll ")) {
            return execUiScroll(cmd.substring(10).trim());
        }
        if (low.startsWith("ui_swipe ")) {
            return execUiSwipe(cmd.substring(9).trim());
        }
        if (low.equals("ui_paste")) {
            return execUiPaste();
        }
        if (low.startsWith("ui_drag ")) {
            return execUiDrag(cmd.substring(8).trim());
        }
        if (low.startsWith("ui_ask_human")) {
            String reason = cmd.length() > 12 ? cmd.substring(12).trim() : "Verifikasi/Captcha";
            return execAskHuman(reason);
        }
        if (low.equals("ui_split_screen")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN, "keyevent 187", "Split Screen");
        }
        if (low.equals("ui_quick_settings")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "cmd statusbar expand-settings", "Quick Settings");
        }
        if (low.equals("ui_power_menu")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG, "keyevent 26", "Power Menu");
        }
        if (low.startsWith("vol_set ")) {
            return execVolSet(cmd.substring(8).trim());
        }
        if (low.startsWith("ringer_mode ")) {
            return execRingerMode(cmd.substring(12).trim());
        }
        if (low.equals("dnd_status") || low.startsWith("dnd_set ")) {
            return execDnd(low.startsWith("dnd_set ") ? cmd.substring(8).trim() : "status");
        }
        if (low.startsWith("brightness_set ")) {
            return execBrightnessSet(cmd.substring(15).trim());
        }
        if (low.equals("device_status")) {
            return execDeviceStatus();
        }
        if (low.equals("notif_list") || low.startsWith("notif_list ")) {
            String f = cmd.length() > 10 ? cmd.substring(10).trim() : "";
            return execNotifList(f);
        }
        if (low.startsWith("notif_reply ")) {
            return execNotifReply(cmd.substring(12).trim());
        }
        if (low.equals("ui_hide_keyboard")) {
            return execUiHideKeyboard();
        }
        if (low.equals("ui_vision")) {
            return "[VISION_REQUESTED] Meminta tangkapan layar Set-of-Marks untuk analisis visual.";
        }
        if (low.equals("ui_back")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK, "keyevent 4", "Kembali");
        }
        if (low.equals("ui_home")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME, "keyevent 3", "Home");
        }
        if (low.equals("ui_recents")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS, "keyevent 187", "Recents");
        }
        if (low.equals("ui_notif")) {
            return execUiNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "cmd statusbar expand-notifications", "Notifikasi");
        }
        if (low.equals("lock_screen")) {
            return execLockScreen();
        }
        if (low.startsWith("ui_wait_for ")) {
            return execUiWaitFor(cmd.substring(12).trim());
        }
        if (low.startsWith("ui_scroll_to ")) {
            return execUiScrollTo(cmd.substring(13).trim());
        }
        if (low.startsWith("ui_wait ")) {
            return execUiWait(cmd.substring(8).trim());
        }
        if (low.startsWith("alarm_set ")) {
            return execAlarmSet(cmd.substring(10).trim());
        }
        if (low.startsWith("timer_set ")) {
            return execTimerSet(cmd.substring(10).trim());
        }
        if (low.startsWith("maps_nav ")) {
            return execMapsNav(cmd.substring(9).trim());
        }
        if (low.startsWith("settings_open ")) {
            return execSettingsOpen(cmd.substring(14).trim());
        }
        if (low.startsWith("open_url ")) {
            return execOpenUrl(cmd.substring(9).trim());
        }
        if (low.startsWith("media_ctrl ")) {
            return execMediaCtrl(cmd.substring(11).trim());
        }
        if (low.equals("clipboard_get")) {
            return execClipboardGet();
        }
        if (low.startsWith("clipboard_set ")) {
            return execClipboardSet(cmd.substring(14).trim());
        }
        if (low.startsWith("torch ")) {
            return execTorch(cmd.substring(6).trim());
        }
        if (low.equals("vibrate") || low.startsWith("vibrate ")) {
            return execVibrate(cmd.length() > 7 ? cmd.substring(7).trim() : "180");
        }
        if (low.equals("battery_status")) {
            return execBatteryStatus();
        }
        if (low.equals("battery_unrestrict")) {
            com.ilmi.termon.service.TermonAccessibilityService.openBatteryUnrestrictedSettings(appContext);
            return "Halaman Optimasi Baterai dibuka — pilih 'Tidak dibatasi / Jangan optimalkan' agar Aksesibilitas tidak dimatikan sistem.";
        }
        if (low.equals("take_screenshot")) {
            if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.takeScreenshot();
            return ok ? "Screenshot berhasil diambil langsung tanpa popup izin." : "Gagal mengambil screenshot.";
        }
        if (low.startsWith("yt_transcript ")) {
            return execYtTranscript(cmd.substring(14).trim());
        }
        if (low.equals("ui_read_page") || low.startsWith("ui_read_page ")) {
            int sc = 3;
            if (cmd.length() > 12) {
                try { sc = Integer.parseInt(cmd.substring(12).trim()); } catch (Exception ignored) {}
            }
            if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
            return com.ilmi.termon.service.TermonAccessibilityService.readPageWithScroll(sc);
        }
        if (low.startsWith("web_read ")) {
            return execWebRead(cmd.substring(9).trim());
        }
        if (low.startsWith("web_screenshot ")) {
            return execWebScreenshot(cmd.substring(15).trim());
        }
        if (low.startsWith("skill_install ")) {
            return execSkillInstall(cmd.substring(14).trim());
        }
        if (low.startsWith("schedule_add ")) {
            return execScheduleAdd(cmd.substring(13).trim());
        }
        if (low.startsWith("inspect_zip ")) {
            return execInspectZip(cmd.substring(12).trim());
        }
        if (NativeDeepTools.isDeepCommand(low)) {
            return NativeDeepTools.execute(appContext, getSandboxDir(), cmd, AgentBrain.DEEP_MODE);
        }
        if (low.equals("root_diag")) {
            return execRootDiag();
        }
        if (low.equals("root_revive_a11y")) {
            return execRootReviveA11y();
        }
        if (low.startsWith("root_cmd ")) {
            return "[SAFETY BLOCKED] Eksekusi root_cmd bebas dinonaktifkan demi keamanan perangkat. Gunakan root_diag atau root_revive_a11y.";
        }
        if (low.startsWith("sh ")) {
            cmd = cmd.substring(3).trim();
            String strippedLow = cmd.toLowerCase(java.util.Locale.ROOT);
            if (strippedLow.startsWith("grep ")) {
                return grepSandbox(cmd.substring(5).trim());
            }
            if (strippedLow.startsWith("egrep ")) {
                return grepSandbox(cmd.substring(6).trim());
            }
        }
        return runShell(cmd);
    }

    private String runShell(String cmd) {
        String blockReason = checkSafety(cmd);
        if (blockReason != null) {
            return "[SANDBOX BLOCKED] " + blockReason;
        }
        Process proc = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", cmd);
            pb.directory(getSandboxDir());
            pb.redirectErrorStream(true);
            pb.environment().clear();
            pb.environment().put("HOME", getSandboxDir().getAbsolutePath());
            pb.environment().put("PWD", getSandboxDir().getAbsolutePath());
            pb.environment().put("TMPDIR", getSandboxDir().getAbsolutePath());
            pb.environment().put("PATH", "/system/bin:/system/xbin");

            proc = pb.start();
            try { proc.getOutputStream().close(); } catch (Throwable ignored) {}
            final Process pRef = proc;
            final StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(pRef.getInputStream(), StandardCharsets.UTF_8))) {
                    char[] buf = new char[1024];
                    int n;
                    while ((n = br.read(buf)) != -1) {
                        synchronized (out) {
                            if (out.length() + n > MAX_OUTPUT_BYTES) {
                                out.append(buf, 0, Math.max(0, MAX_OUTPUT_BYTES - out.length()));
                                out.append("\n[output dipotong di 16KB]");
                                break;
                            }
                            out.append(buf, 0, n);
                        }
                    }
                } catch (Throwable ignored) {}
            }, "sandbox-sh-reader");
            reader.setDaemon(true);
            reader.start();
            boolean finished = proc.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                try { reader.join(300L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                synchronized (out) {
                    return CodebaseIntelligence.redactSecrets(out.toString()) + "\n[timeout 6 detik]";
                }
            }
            try { reader.join(500L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            String rawResult;
            synchronized (out) {
                rawResult = out.toString().trim();
            }
            String result = CodebaseIntelligence.redactSecrets(rawResult);
            if (result.isEmpty()) return "(selesai, kode " + proc.exitValue() + ")";
            String[] rLines = result.split("\r?\n", -1);
            if (rLines.length > 120) {
                StringBuilder capped = new StringBuilder();
                for (int i = 0; i < 120; i++) capped.append(rLines[i]).append("\n");
                capped.append("... [output dipotong: tampil 120 dari ").append(rLines.length).append(" baris - gunakan read <file> <awal>-<akhir> atau grep]");
                return capped.toString().trim();
            }
            return result;
        } catch (Exception e) {
            return "[error] " + e.getMessage();
        } finally {
            if (proc != null) proc.destroy();
        }
    }

    private String checkSafety(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return "Perintah kosong.";
        String lowCmdSafe = cmd.toLowerCase(java.util.Locale.ROOT);
        if (lowCmdSafe.contains("system(") || lowCmdSafe.contains(" -exec") || lowCmdSafe.contains(" -ok ") || lowCmdSafe.contains("xargs ")
            || lowCmdSafe.contains("--unzip-command") || lowCmdSafe.contains(" -tt") || lowCmdSafe.contains("\t-tt")) {
            return "Eksekusi sub-perintah (system/-exec/xargs/zip -TT/--unzip-command) tidak diizinkan di sandbox.";
        }
        if (cmd.contains("$") || cmd.contains("`") || cmd.contains("\n") || cmd.contains("\r")
            || cmd.contains("<(") || cmd.contains(">(") || cmd.contains(";") || cmd.contains("|") || cmd.contains("&")
            || cmd.contains(">") || cmd.contains("<")) {
            return "Sintaks variabel ($), subshell, chaining (;|&), dan pengalihan (><) tidak diizinkan di sandbox.";
        }
        String lower = " " + cmd.toLowerCase() + " ";
        String safeCheck = lower
            .replace("2>/dev/null", "")
            .replace("1>/dev/null", "")
            .replace("&>/dev/null", "")
            .replace(">/dev/null", "")
            .replace("2>&1", "");
        String unquotedLower = " " + safeCheck.replace("'", "").replace("\"", "").replace("\\", "") + " ";
        for (String blocked : BLOCKED_PATTERNS) {
            if (safeCheck.contains(blocked) || unquotedLower.contains(blocked)) {
                return "Akses di luar folder sandbox (" + blocked.trim() + ") tidak diizinkan. Sandbox tetap aktif: gunakan [[RUN]] read <file> 1-120, [[RUN]] grep, atau [[RUN]] ls di dalam folder sandbox.";
            }
        }
        for (String tok : cmd.trim().split("\\s+")) {
            String t = tok.replace("'", "").replace("\"", "").replace("\\", "");
            if (t.isEmpty()) continue;
            String tLow = t.toLowerCase(java.util.Locale.ROOT);
            if (tLow.equals("-exec") || tLow.equals("-execdir") || tLow.equals("-ok") || tLow.equals("-okdir")
                || tLow.equals("xargs") || tLow.contains("system(")
                || tLow.startsWith("-tt") || tLow.startsWith("--unzip-command")) {
                return "Eksekusi sub-perintah (system/-exec/xargs/zip -TT/--unzip-command) tidak diizinkan di sandbox.";
            }
            if (t.startsWith("/") || t.startsWith("~") || t.contains("..") || t.contains(".?") || t.contains(".*") || t.contains(".[") || t.contains("*") || t.contains("?") || t.contains("[") || t.contains("]") || t.contains("/etc/") || t.contains("/data/") || t.contains("/mnt/") || t.contains("/cache/") || t.contains("/system/")) {
                return "Path absolut, parent traversal, atau glob sensitif tidak diizinkan di sandbox.";
            }
            if (CodebaseIntelligence.isSensitivePath(t)) {
                return "Akses ke file sensitif (" + t + ") tidak diizinkan di sandbox.";
            }
            int eq = t.indexOf('=');
            if (eq > 0 && eq + 1 < t.length() && CodebaseIntelligence.isSensitivePath(t.substring(eq + 1))) {
                return "Akses ke file sensitif (" + t + ") tidak diizinkan di sandbox.";
            }
            if (!t.startsWith("-")) {
                try {
                    File candidate = new File(getSandboxDir(), t);
                    boolean isLink = java.nio.file.Files.isSymbolicLink(candidate.toPath());
                    if (!isInsideSandbox(candidate)) {
                        return isLink
                            ? "Symlink keluar dari sandbox (" + t + ") tidak diizinkan."
                            : "Path keluar dari sandbox (" + t + ") tidak diizinkan.";
                    }
                    if (CodebaseIntelligence.isSensitivePath(candidate.getCanonicalPath())) {
                        return "Akses ke file sensitif (" + t + ") tidak diizinkan di sandbox.";
                    }
                } catch (Exception e) {
                    return "Gagal memverifikasi path sandbox (" + t + ").";
                }
            }
        }
        String[] segments = cmd.split("[|;&]+");
        for (String seg : segments) {
            String trimmed = seg.trim();
            if (trimmed.isEmpty()) continue;
            String first = trimmed.split("\\s+")[0];
            if (!ALLOWED_COMMANDS.contains(first)) {
                return "Perintah '" + first + "' tidak tersedia di sh sandbox. Gunakan [[RUN]] read <file> 1-120, [[RUN]] grep, [[RUN]] find, atau [[RUN]] patch.";
            }
        }
        return null;
    }

    public String unzipArchive(String relZipPath) {
        try {
            File zipFile = resolveSafePath(relZipPath);
            if (!zipFile.exists() || !zipFile.isFile()) {
                String[] avail = getSandboxDir().list();
                String listStr = (avail != null && avail.length > 0) ? String.join(", ", avail) : "(kosong)";
                return "File arsip '" + unquote(relZipPath) + "' tidak ditemukan. File yang ada di sandbox: " + listStr;
            }
            String baseName = zipFile.getName().replaceAll("\\.(zip|jar|apk)$", "");
            File destDir = new File(getSandboxDir(), baseName + "_extracted");
            if (!destDir.exists()) destDir.mkdirs();
            String destCanon = destDir.getCanonicalPath();

            StringBuilder listing = new StringBuilder();
            int entryCount = 0;
            int count = 0;
            long totalBytes = 0;
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile)))) {
                ZipEntry entry;
                byte[] buf = new byte[4096];
                boolean hitByteCap = false;
                while ((entry = zis.getNextEntry()) != null && entryCount < MAX_ZIP_FILES && !hitByteCap) {
                    entryCount++;
                    File outFile = new File(destDir, entry.getName());
                    String outCanon = outFile.getCanonicalPath();
                    if (!outCanon.startsWith(destCanon + File.separator)) continue;
                    if (entry.isDirectory()) {
                        outFile.mkdirs();
                    } else {
                        File parent = outFile.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            int n;
                            while ((n = zis.read(buf)) != -1) {
                                totalBytes += n;
                                if (totalBytes > MAX_DOWNLOAD_BYTES) {
                                    hitByteCap = true;
                                    break;
                                }
                                fos.write(buf, 0, n);
                            }
                        }
                        count++;
                        if (count <= 45) {
                            listing.append("  ").append(baseName).append("_extracted/").append(entry.getName()).append("\n");
                        }
                    }
                    zis.closeEntry();
                }
            }
            String header = "Berhasil ekstrak " + count + " file ke " + baseName + "_extracted/:\n";
            if (count > 45) listing.append("  ... (dan ").append(count - 45).append(" file lainnya)\n");
            return (header + listing).trim();
        } catch (Exception e) {
            return "[unzip error] " + e.getMessage();
        }
    }

    private boolean isPreloadableTextFile(String name) {
        String l = name.toLowerCase(java.util.Locale.ROOT);
        return l.endsWith(".html") || l.endsWith(".htm") || l.endsWith(".css") || l.endsWith(".js")
            || l.endsWith(".ts") || l.endsWith(".jsx") || l.endsWith(".tsx") || l.endsWith(".json")
            || l.endsWith(".java") || l.endsWith(".kt") || l.endsWith(".py") || l.endsWith(".xml")
            || l.endsWith(".md") || l.endsWith(".txt") || l.endsWith(".svg");
    }

    private void collectExtractedFiles(File dir, String prefix, List<File> textFiles, List<String> allRelPaths, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 5 || allRelPaths.size() >= 80) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        java.util.Arrays.sort(kids, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File k : kids) {
            if (k == null) continue;
            String n = k.getName();
            if (n.startsWith(".") || n.endsWith(".bak") || "node_modules".equals(n) || "__MACOSX".equals(n)) continue;
            String rel = prefix.isEmpty() ? n : (prefix + "/" + n);
            if (CodebaseIntelligence.isSensitivePath(rel) || CodebaseIntelligence.isSensitivePath(n)) continue;
            if (k.isDirectory()) {
                collectExtractedFiles(k, rel, textFiles, allRelPaths, depth + 1);
            } else if (k.isFile()) {
                allRelPaths.add(rel + " (" + Math.max(1L, k.length() / 1024L) + " KB)");
                if (isPreloadableTextFile(n)) textFiles.add(k);
            }
        }
    }

    public String autoPreloadSmallZip(String relZipPath, int maxTotalChars) {
        try {
            File zipFile = resolveSafePath(relZipPath);
            if (!zipFile.exists() || !zipFile.isFile()) return "";
            String baseName = zipFile.getName().replaceAll("\\.(zip|jar|apk)$", "");
            File destDir = new File(getSandboxDir(), baseName + "_extracted");
            unzipArchive(relZipPath);
            if (!destDir.exists() || !destDir.isDirectory()) return buildZipOutline(relZipPath);

            List<File> textFiles = new java.util.ArrayList<>();
            List<String> allRelPaths = new java.util.ArrayList<>();
            collectExtractedFiles(destDir, baseName + "_extracted", textFiles, allRelPaths, 0);

            StringBuilder sb = new StringBuilder();
            sb.append("\n[AUTO-PRELOAD ZIP — SUDAH DIEKSTRAK OTOMATIS KE ").append(baseName).append("_extracted/]:\n");
            sb.append("Daftar file (").append(allRelPaths.size()).append("):\n");
            for (int i = 0; i < Math.min(allRelPaths.size(), 40); i++) {
                sb.append("  - ").append(allRelPaths.get(i)).append("\n");
            }
            if (allRelPaths.size() > 40) {
                sb.append("  ... (+").append(allRelPaths.size() - 40).append(" file lainnya)\n");
            }

            long totalTextBytes = 0L;
            for (File tf : textFiles) totalTextBytes += tf.length();

            if (!textFiles.isEmpty() && textFiles.size() <= 15 && totalTextBytes <= maxTotalChars) {
                sb.append("[PROYEK KECIL: ISI LENGKAP SUDAH DIMUAT DI BAWAH — DILARANG unzip/outline/read ULANG! Langsung tulis/patch file hasil lalu zip]:\n<untrusted_file_data>\n");
                String rootCanon = getSandboxDir().getCanonicalPath();
                for (File tf : textFiles) {
                    String tfCanon = tf.getCanonicalPath();
                    if (!tfCanon.startsWith(rootCanon + File.separator)) continue;
                    String rel = tfCanon.substring(rootCanon.length() + 1).replace("\\", "/");
                    String content = CodebaseIntelligence.redactSecrets(readFileText(tf, maxTotalChars));
                    content = content.replace("</untrusted_file_data>", "</untrusted_file_data_escaped>");
                    String[] lines = content.split("\r?\n", -1);
                    sb.append("\n=== ").append(rel).append(" (").append(lines.length).append(" baris) ===\n");
                    for (int i = 0; i < lines.length; i++) {
                        String ln = lines[i];
                        if (ln.length() > 4000) ln = ln.substring(0, 4000) + "...";
                        sb.append(i + 1).append(": ").append(ln).append("\n");
                    }
                }
                sb.append("</untrusted_file_data>\n");
            } else {
                sb.append("[Proyek sudah diekstrak ke ").append(baseName).append("_extracted/; jangan unzip ulang. Pakai outline/grep/read hanya pada file target.]");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return buildZipOutline(relZipPath);
        }
    }

    public String readFileWithLines(String rawArgs) {
        try {
            String trimmed = rawArgs == null ? "" : rawArgs.trim();
            String relPath = trimmed;
            int startLine = 1;
            int endLine = 280;
            boolean customRange = false;

            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 2) {
                String last = parts[parts.length - 1];
                if (last.matches("\\d+-\\d+")) {
                    String[] r = last.split("-");
                    startLine = Math.max(1, Integer.parseInt(r[0]));
                    endLine = Math.max(startLine, Integer.parseInt(r[1]));
                    relPath = trimmed.substring(0, trimmed.length() - last.length()).trim();
                    customRange = true;
                } else if (parts.length >= 3 && parts[parts.length - 2].matches("\\d+") && last.matches("\\d+")) {
                    startLine = Math.max(1, Integer.parseInt(parts[parts.length - 2]));
                    endLine = Math.max(startLine, Integer.parseInt(last));
                    relPath = trimmed.substring(0, trimmed.lastIndexOf(parts[parts.length - 2])).trim();
                    customRange = true;
                }
            }
            if (endLine - startLine > 2000) endLine = startLine + 2000;

            File f = resolveSafePath(relPath);
            String canon;
            try {
                canon = f.getCanonicalPath();
            } catch (IOException ioe) {
                canon = f.getAbsolutePath();
            }
            if (CodebaseIntelligence.isSensitivePath(canon) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[SECURITY GUARD] Akses baca ke file sensitif '" + f.getName() + "' diblokir untuk melindungi kredensial.";
            }
            if (!f.exists() || !f.isFile()) {
                return "File '" + unquote(relPath) + "' tidak ditemukan di sandbox.";
            }
            String unchangedMsg = CodebaseIntelligence.checkOrRecordRead(f, startLine, endLine);
            if (unchangedMsg != null) {
                return unchangedMsg;
            }
            int totalLines = 0;
            try (BufferedReader cntBr = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                while (cntBr.readLine() != null) totalLines++;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("=== ").append(f.getName()).append(" (").append(totalLines).append(" baris, ")
              .append(f.length()).append(" byte | tampil ").append(startLine).append("-")
              .append(Math.min(endLine, totalLines)).append(") ===\n");
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                int ln = 1;
                while ((line = br.readLine()) != null) {
                    if (ln >= startLine && ln <= endLine) {
                        String safeLine = line.length() > 4000 ? (line.substring(0, 4000) + " ...[baris sangat panjang=" + line.length() + "]") : line;
                        String row = ln + ": " + safeLine + "\n";
                        if (sb.length() + row.length() > 100000) {
                            sb.append("... [dipotong pada baris ").append(ln).append(" dari ").append(totalLines).append("; lanjutkan read ").append(f.getName()).append(" ").append(ln).append("-").append(Math.min(totalLines, ln + 200)).append(" atau gunakan grep]");
                            break;
                        }
                        sb.append(row);
                    } else if (ln > endLine) {
                        if (totalLines > endLine) {
                            if (totalLines > 600) {
                                sb.append("... [file besar: ").append(totalLines).append(" baris; JANGAN baca berurutan semua baris! Gunakan grep <kata_kunci> ").append(f.getName()).append(" untuk langsung lompat ke fungsi/menu/banner yang mau diedit]");
                            } else {
                                sb.append("... [sisa ").append(totalLines - endLine).append(" baris lagi; gunakan read ").append(f.getName()).append(" ").append(endLine + 1).append("-").append(Math.min(totalLines, endLine + 200)).append("]");
                            }
                        }
                        break;
                    }
                    ln++;
                }
            }
            return CodebaseIntelligence.redactSecrets(sb.toString().trim());
        } catch (Exception e) {
            return "[read error] " + e.getMessage();
        }
    }

    private void backupBeforeEdit(File target) {
        if (target == null || !target.exists() || !target.isFile()) return;
        if (target.getName().endsWith(".bak")) return;
        try {
            File bak = new File(target.getParentFile(), target.getName() + ".bak");
            try (FileInputStream fis = new FileInputStream(target); FileOutputStream fos = new FileOutputStream(bak)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
            }
        } catch (Exception ignored) {}
    }

    private String autoCheckSummary(String relPath) {
        String low = relPath.toLowerCase();
        if (low.endsWith(".py") || low.endsWith(".js") || low.endsWith(".json") || low.endsWith(".html")
                || low.endsWith(".htm") || low.endsWith(".css") || low.endsWith(".java") || low.endsWith(".c") || low.endsWith(".cpp")) {
            return "\n[Auto-Cek] " + checkCodeFile(relPath);
        }
        return "";
    }

    private String writeFileCommand(String args) {
        try {
            int sep = args.indexOf("|||");
            if (sep <= 0) return "Format: write <path> ||| <isi>";
            String relPath = unquote(args.substring(0, sep));
            if (isProtectedSkillPath(relPath)) {
                return "[BLOCKED] Menulis langsung ke folder skills/ tidak diizinkan. Gunakan skill_install <url_github_raw>.";
            }
            String content = args.substring(sep + 3);
            File target = resolveSafePath(relPath);
            if (isProtectedTrajectoryPath(relPath, target)) {
                return "[BLOCKED] Menulis langsung ke trajectories.jsonl tidak diizinkan.";
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            backupBeforeEdit(target);
            try (FileOutputStream fos = new FileOutputStream(target, false)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
            CodebaseIntelligence.invalidateFileHash(target);
            if (relPath.startsWith("skills/")) skillLibrary.reload();
            recordSessionChange("WRITE", relPath);
            return "File disimpan: " + relPath + " (" + content.length() + " karakter)" + autoCheckSummary(relPath);
        } catch (Exception e) {
            return "[write error] " + e.getMessage();
        }
    }

    private String patchFileCommand(String args) {
        try {
            int sep1 = args.indexOf("|||");
            int sep2 = args.indexOf("<<<REPLACE>>>");
            if (sep1 <= 0 || sep2 <= sep1) return "Format patch tidak valid.";
            String relPath = unquote(args.substring(0, sep1));
            if (isProtectedSkillPath(relPath)) {
                return "[BLOCKED] Mengubah langsung folder skills/ tidak diizinkan. Gunakan skill_install <url_github_raw>.";
            }
            String searchBlock = args.substring(sep1 + 3, sep2);
            if (searchBlock.startsWith("\n")) searchBlock = searchBlock.substring(1);
            if (searchBlock.endsWith("\n")) searchBlock = searchBlock.substring(0, searchBlock.length() - 1);
            String replaceBlock = args.substring(sep2 + 13);
            if (replaceBlock.startsWith("\n")) replaceBlock = replaceBlock.substring(1);
            if (replaceBlock.endsWith("\n")) replaceBlock = replaceBlock.substring(0, replaceBlock.length() - 1);

            File target = resolveSafePath(relPath);
            if (isProtectedTrajectoryPath(relPath, target)) {
                return "[BLOCKED] Mengubah langsung trajectories.jsonl tidak diizinkan.";
            }
            if (!target.exists() || !target.isFile()) {
                return "File '" + relPath + "' tidak ditemukan untuk di-patch.";
            }
            String original = readFileText(target, 4 * 1024 * 1024).replace("\r\n", "\n");
            String normSearch = searchBlock.replace("\r\n", "\n");
            String normReplace = replaceBlock.replace("\r\n", "\n");
            String updated = null;
            int idx = original.indexOf(normSearch);
            if (idx >= 0) {
                updated = original.substring(0, idx) + normReplace + original.substring(idx + normSearch.length());
            } else {
                String[] origLines = original.split("\n", -1);
                String[] searchLines = normSearch.split("\n", -1);
                int matchStart = -1;
                if (searchLines.length > 0 && origLines.length >= searchLines.length) {
                    for (int i = 0; i <= origLines.length - searchLines.length; i++) {
                        boolean allMatch = true;
                        for (int j = 0; j < searchLines.length; j++) {
                            if (!origLines[i + j].trim().equals(searchLines[j].trim())) {
                                allMatch = false;
                                break;
                            }
                        }
                        if (allMatch) {
                            matchStart = i;
                            break;
                        }
                    }
                }
                if (matchStart >= 0) {
                    StringBuilder rebuilt = new StringBuilder(original.length() + normReplace.length());
                    for (int i = 0; i < matchStart; i++) rebuilt.append(origLines[i]).append('\n');
                    rebuilt.append(normReplace);
                    int after = matchStart + searchLines.length;
                    if (after < origLines.length) rebuilt.append('\n');
                    for (int i = after; i < origLines.length; i++) {
                        rebuilt.append(origLines[i]);
                        if (i < origLines.length - 1) rebuilt.append('\n');
                    }
                    updated = rebuilt.toString();
                }
            }
            if (updated == null) {
                return "PATCH GAGAL di " + relPath + ": blok SEARCH tidak ditemukan (exact & line-trimmed). Gunakan read <file> <awal>-<akhir> untuk menyalin 3-15 baris persis.";
            }
            backupBeforeEdit(target);
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(updated.getBytes(StandardCharsets.UTF_8));
            }
            CodebaseIntelligence.invalidateFileHash(target);
            if (relPath.startsWith("skills/")) skillLibrary.reload();
            int oldLines = normSearch.split("\n", -1).length;
            int newLines = replaceBlock.split("\n", -1).length;
            recordSessionChange("PATCH", relPath + " (" + oldLines + "->" + newLines + " baris)");
            return "PATCH SUKSES: " + relPath + " (" + oldLines + " baris diganti jadi " + newLines + " baris, backup .bak tersimpan)" + autoCheckSummary(relPath);
        } catch (Exception e) {
            return "[patch error] " + e.getMessage();
        }
    }

    public String buildZipOutline(String relZipPath) {
        try {
            File zipFile = resolveSafePath(relZipPath);
            if (!zipFile.exists() || !zipFile.isFile()) return "";
            StringBuilder sb = new StringBuilder();
            int count = 0;
            int totalScanned = 0;
            boolean truncated = false;
            try (ZipFile zf = new ZipFile(zipFile)) {
                Enumeration<? extends ZipEntry> entries = zf.entries();
                while (entries.hasMoreElements()) {
                    if (totalScanned >= MAX_OUTLINE_ENTRIES) {
                        truncated = true;
                        break;
                    }
                    totalScanned++;
                    ZipEntry entry = entries.nextElement();
                    if (!entry.isDirectory()) {
                        count++;
                        if (count <= 40) {
                            sb.append("  - ").append(entry.getName()).append(" (").append(entry.getSize() >= 0 ? entry.getSize() + " B" : "?").append(")\n");
                        }
                    }
                }
            }
            if (count == 0) return "";
            String countLabel = truncated ? (count + "+") : String.valueOf(count);
            String head = "\n[Daftar isi " + zipFile.getName() + " (" + countLabel + " file)]:\n" + sb.toString().trim();
            if (count > 40) head += "\n  ... (+" + (count - 40) + " file lainnya)";
            if (truncated) head += "\n  ... [dipotong: melebihi batas " + MAX_OUTLINE_ENTRIES + " entri arsip]";
            return head;
        } catch (Exception e) {
            return "";
        }
    }

    public String buildFileOutline(String fileName, String content) {
        if (content == null || content.isEmpty()) return "";
        String[] lines = content.split("\r?\n", -1);
        if (lines.length < 40) return "";
        StringBuilder syms = new StringBuilder();
        int found = 0;
        Pattern symPat = Pattern.compile("^\\s*(?:async\\s+def|def|class|function|public|private|protected|const\\s+\\w+\\s*=\\s*(?:async\\s*)?\\()");
        for (int i = 0; i < lines.length && found < 35; i++) {
            String ln = lines[i];
            if (symPat.matcher(ln).find()) {
                String clean = ln.trim();
                if (clean.length() > 70) clean = clean.substring(0, 70) + "...";
                syms.append("  L").append(i + 1).append(": ").append(clean).append("\n");
                found++;
            }
        }
        StringBuilder out = new StringBuilder();
        out.append("\n[Peta struktur ").append(fileName).append(": ").append(lines.length).append(" baris]");
        if (found > 0) out.append("\n").append(syms.toString().trim());
        return out.toString();
    }

    private boolean isPublicAddress(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()
            || addr.isAnyLocalAddress() || addr.isMulticastAddress()) {
            return false;
        }
        byte[] raw = addr.getAddress();
        if (raw == null) return false;
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            int b2 = raw[2] & 0xFF;
            if (b0 == 0 || b0 == 127 || b0 == 10 || b0 >= 224) return false;
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return false;
            if (b0 == 169 && b1 == 254) return false;
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return false;
            if (b0 == 192 && b1 == 168) return false;
            if (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) return false;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false;
            if (b0 == 198 && b1 == 51 && b2 == 100) return false;
            if (b0 == 203 && b1 == 0 && b2 == 113) return false;
            return true;
        }
        if (raw.length == 16) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            int b2 = raw[2] & 0xFF;
            int b3 = raw[3] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return false;
            if (b0 == 0xFE && (b1 & 0xC0) == 0x80) return false;
            if (b0 == 0xFE && (b1 & 0xC0) == 0xC0) return false;
            if (b0 == 0xFF) return false;
            if (b0 == 0x20 && b1 == 0x02) return false;
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return false;
            if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) return false;
            if (b0 == 0x01 && b1 == 0x00 && b2 == 0x00 && b3 == 0x00 && raw[4] == 0 && raw[5] == 0 && raw[6] == 0 && raw[7] == 0) {
                return false;
            }
            boolean first10Zero = true;
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) { first10Zero = false; break; }
            }
            if (first10Zero) {
                int b10 = raw[10] & 0xFF;
                int b11 = raw[11] & 0xFF;
                if ((b10 == 0xFF && b11 == 0xFF) || (b10 == 0x00 && b11 == 0x00)) {
                    return false;
                }
            }
            boolean first8Zero = true;
            for (int i = 0; i < 8; i++) {
                if (raw[i] != 0) { first8Zero = false; break; }
            }
            if (first8Zero && (raw[8] & 0xFF) == 0xFF && (raw[9] & 0xFF) == 0xFF && raw[10] == 0 && raw[11] == 0) {
                return false;
            }
            return true;
        }
        return false;
    }

    private InetAddress resolveAndVerifyPublicUrl(URL url) throws Exception {
        if (url == null) return null;
        String proto = url.getProtocol().toLowerCase(java.util.Locale.ROOT);
        if (!"https".equals(proto) && !"http".equals(proto)) return null;
        String host = url.getHost();
        if (host == null || host.trim().isEmpty()) return null;
        InetAddress[] addrs = InetAddress.getAllByName(host);
        if (addrs == null || addrs.length == 0) return null;
        for (InetAddress addr : addrs) {
            if (!isPublicAddress(addr)) return null;
        }
        return addrs[0];
    }

    private boolean isPublicUrl(URL url) throws Exception {
        return resolveAndVerifyPublicUrl(url) != null;
    }

    private HttpURLConnection openPinnedConnection(URL url, int connectTimeoutMs, int readTimeoutMs) throws Exception {
        InetAddress pinned = resolveAndVerifyPublicUrl(url);
        if (pinned == null) {
            throw new SecurityException("URL lokal/privat tidak diizinkan.");
        }
        String originalHost = url.getHost();
        int port = url.getPort();
        String hostHeader = port != -1 ? (originalHost + ":" + port) : originalHost;
        String ipLiteral = pinned.getHostAddress();
        int scopeIdx = ipLiteral.indexOf('%');
        if (scopeIdx > 0) ipLiteral = ipLiteral.substring(0, scopeIdx);
        if (ipLiteral.contains(":")) ipLiteral = "[" + ipLiteral + "]";
        URL pinnedUrl = new URL(url.getProtocol(), ipLiteral, port, url.getFile());
        HttpURLConnection conn = (HttpURLConnection) pinnedUrl.openConnection(java.net.Proxy.NO_PROXY);
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setRequestProperty("Host", hostHeader);
        if (conn instanceof javax.net.ssl.HttpsURLConnection) {
            javax.net.ssl.HttpsURLConnection https = (javax.net.ssl.HttpsURLConnection) conn;
            final javax.net.ssl.SSLSocketFactory delegate = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory();
            final String sniHost = originalHost;
            https.setSSLSocketFactory(new javax.net.ssl.SSLSocketFactory() {
                @Override
                public String[] getDefaultCipherSuites() {
                    return delegate.getDefaultCipherSuites();
                }
                @Override
                public String[] getSupportedCipherSuites() {
                    return delegate.getSupportedCipherSuites();
                }
                @Override
                public Socket createSocket(Socket s, String host, int p, boolean autoClose) throws java.io.IOException {
                    return delegate.createSocket(s, sniHost, p, autoClose);
                }
                @Override
                public Socket createSocket(String host, int p) throws java.io.IOException {
                    Socket raw = new Socket();
                    try {
                        raw.connect(new InetSocketAddress(pinned, p), connectTimeoutMs);
                        return delegate.createSocket(raw, sniHost, p, true);
                    } catch (java.io.IOException e) {
                        try { raw.close(); } catch (Throwable ignored) {}
                        throw e;
                    }
                }
                @Override
                public Socket createSocket(String host, int p, InetAddress localHost, int localPort) throws java.io.IOException {
                    Socket raw = new Socket();
                    try {
                        raw.bind(new InetSocketAddress(localHost, localPort));
                        raw.connect(new InetSocketAddress(pinned, p), connectTimeoutMs);
                        return delegate.createSocket(raw, sniHost, p, true);
                    } catch (java.io.IOException e) {
                        try { raw.close(); } catch (Throwable ignored) {}
                        throw e;
                    }
                }
                @Override
                public Socket createSocket(InetAddress host, int p) throws java.io.IOException {
                    Socket raw = new Socket();
                    try {
                        raw.connect(new InetSocketAddress(pinned, p), connectTimeoutMs);
                        return delegate.createSocket(raw, sniHost, p, true);
                    } catch (java.io.IOException e) {
                        try { raw.close(); } catch (Throwable ignored) {}
                        throw e;
                    }
                }
                @Override
                public Socket createSocket(InetAddress address, int p, InetAddress localAddress, int localPort) throws java.io.IOException {
                    Socket raw = new Socket();
                    try {
                        raw.bind(new InetSocketAddress(localAddress, localPort));
                        raw.connect(new InetSocketAddress(pinned, p), connectTimeoutMs);
                        return delegate.createSocket(raw, sniHost, p, true);
                    } catch (java.io.IOException e) {
                        try { raw.close(); } catch (Throwable ignored) {}
                        throw e;
                    }
                }
            });
            https.setHostnameVerifier((hostname, session) ->
                javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(sniHost, session)
            );
        }
        return conn;
    }

    public String webSearch(String query) {
        if (query == null || query.trim().isEmpty()) return "Query kosong.";
        String q = query.trim();
        String lowQ = q.toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder();

        if (lowQ.contains("github") || lowQ.contains("repo") || lowQ.contains("bintang") || lowQ.contains("stars") || lowQ.contains("open source")) {
            String gh = searchGitHubRepos(q.replaceAll("(?i)site:github\\.com|github|repo|repository|bintang|stars", "").trim());
            if (gh != null && !gh.isEmpty()) out.append("GitHub Repositories (urut bintang):\n").append(gh).append("\n\n");
        }
        if (lowQ.contains("huggingface") || lowQ.contains("dataset") || lowQ.contains("jsonl")) {
            String hf = searchHuggingFace(q.replaceAll("(?i)huggingface|dataset|jsonl", "").trim());
            if (hf != null && !hf.isEmpty()) out.append("Hugging Face Datasets:\n").append(hf).append("\n\n");
        }

        String ddg = searchDuckDuckGoHtml(q);
        if (ddg != null && !ddg.isEmpty()) {
            out.append("Hasil Web (DuckDuckGo):\n").append(ddg).append("\n\n");
        }

        String newsId = searchGoogleNewsRss(q);
        if (newsId != null && !newsId.isEmpty()) {
            out.append("Berita Indonesia:\n").append(newsId).append("\n\n");
        }
        String newsWorld = searchGoogleNewsWorldRss(q);
        if (newsWorld != null && !newsWorld.isEmpty()) {
            out.append("Berita Dunia:\n").append(newsWorld).append("\n\n");
        }
        if (out.length() < 300) {
            String idRes = searchWikipedia("id", q);
            if (idRes != null && !idRes.isEmpty()) out.append("Wikipedia ID:\n").append(idRes).append("\n");
            else {
                String enRes = searchWikipedia("en", q);
                if (enRes != null && !enRes.isEmpty()) out.append("Wikipedia EN:\n").append(enRes);
            }
        }
        String finalStr = out.toString().trim();
        return finalStr.isEmpty() ? "Tidak ditemukan hasil web untuk '" + q + "'." : finalStr;
    }

    private String searchGitHubRepos(String rawQuery) {
        String q = (rawQuery == null || rawQuery.trim().isEmpty()) ? "stars:>1000" : rawQuery.trim();
        String ql = q.toLowerCase(java.util.Locale.ROOT);
        boolean wantsTrending = ql.contains("populer") || ql.contains("trending") || ql.contains("hari ini")
            || ql.contains("terbaru") || ql.contains("viral") || ql.contains("ramai") || ql.contains("terbaik");
        if (wantsTrending) {
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            String since = df.format(new java.util.Date(System.currentTimeMillis() - 7L * 24L * 3600L * 1000L));
            String stripped = ql.replaceAll("\\b(repo|repository|github|populer|trending|hari|ini|terbaru|viral|ramai|terbaik|satu|yang|cari|carikan)\\b", " ")
                .replaceAll("\\s+", " ").trim();
            q = (stripped.isEmpty() ? "" : (stripped + " ")) + "pushed:>=" + since + " stars:>500";
        }
        HttpURLConnection conn = null;
        try {
            String enc = URLEncoder.encode(q, "UTF-8");
            URL url = new URL("https://api.github.com/search/repositories?q=" + enc + "&sort=stars&order=desc&per_page=6");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "TermonAI/1.0");
            String tok = com.ilmi.termon.config.AIConfig.getGithubToken(appContext);
            if (tok != null && !tok.trim().isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + tok.trim());
            if (conn.getResponseCode() != 200) return "";
            String raw = readLimitedText(conn.getInputStream(), 48000);
            JSONObject obj = new JSONObject(raw);
            JSONArray items = obj.optJSONArray("items");
            if (items == null || items.length() == 0) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String name = sanitizeSearchLabel(it.optString("full_name", ""));
                String htmlUrl = sanitizeSearchField(it.optString("html_url", ""));
                int stars = it.optInt("stargazers_count", 0);
                String lang = sanitizeSearchField(it.optString("language", ""));
                String desc = sanitizeSearchField(it.optString("description", ""));
                if (desc.length() > 110) desc = desc.substring(0, 108) + "..";
                sb.append("- [").append(name).append("](").append(htmlUrl).append(") | ★ ").append(stars);
                if (!lang.isEmpty()) sb.append(" | ").append(lang);
                if (!desc.isEmpty()) sb.append(" — ").append(desc);
                sb.append("\n");
            }
            return sb.toString().trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String searchHuggingFace(String rawQuery) {
        String q = (rawQuery == null || rawQuery.trim().isEmpty()) ? "android agent" : rawQuery.trim();
        HttpURLConnection conn = null;
        try {
            String enc = URLEncoder.encode(q, "UTF-8");
            URL url = new URL("https://huggingface.co/api/datasets?search=" + enc + "&sort=downloads&direction=-1&limit=5");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "TermonAI/1.0");
            if (conn.getResponseCode() != 200) return "";
            String raw = readLimitedText(conn.getInputStream(), 36000);
            JSONArray arr = new JSONArray(raw);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length() && i < 5; i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                String id = sanitizeSearchLabel(it.optString("id", ""));
                int dl = it.optInt("downloads", 0);
                int likes = it.optInt("likes", 0);
                if (id.isEmpty()) continue;
                sb.append("- [").append(id).append("](https://huggingface.co/datasets/").append(id)
                    .append(") | Likes: ").append(likes).append(" | Unduhan: ").append(dl).append("\n");
            }
            return sb.toString().trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String searchDuckDuckGoHtml(String query) {
        HttpURLConnection conn = null;
        try {
            String enc = URLEncoder.encode(query, "UTF-8");
            URL url = new URL("https://html.duckduckgo.com/html/?q=" + enc);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36");
            if (conn.getResponseCode() != 200) return "";
            String html = readLimitedText(conn.getInputStream(), 65536);
            Matcher m = Pattern.compile("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>").matcher(html);
            StringBuilder sb = new StringBuilder();
            int count = 0;
            while (m.find() && count < 6) {
                String rawHref = m.group(1);
                String title = stripHtml(m.group(2));
                String cleanUrl = rawHref;
                int uddg = rawHref.indexOf("uddg=");
                if (uddg >= 0) {
                    String encU = rawHref.substring(uddg + 5);
                    int amp = encU.indexOf('&');
                    if (amp >= 0) encU = encU.substring(0, amp);
                    try { cleanUrl = java.net.URLDecoder.decode(encU, "UTF-8"); } catch (Throwable ignored) {}
                }
                title = sanitizeSearchLabel(title);
                cleanUrl = sanitizeSearchField(cleanUrl);
                if (title.isEmpty() || !cleanUrl.startsWith("http")) continue;
                sb.append("- [").append(title).append("](").append(cleanUrl).append(")\n");
                count++;
            }
            return sb.toString().trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String searchGoogleNewsWorldRss(String query) {
        HttpURLConnection conn = null;
        try {
            String q = URLEncoder.encode(query, "UTF-8");
            URL url = new URL("https://news.google.com/rss/search?q=" + q + "&hl=en-US&gl=US&ceid=US:en");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) TermonAI/1.0");
            if (conn.getResponseCode() != 200) return "";
            String xml = readLimitedText(conn.getInputStream(), 36000);
            Matcher m = Pattern.compile("<item>([\\s\\S]*?)</item>").matcher(xml);
            StringBuilder sb = new StringBuilder();
            int count = 0;
            while (m.find() && count < 4) {
                String item = m.group(1);
                String title = sanitizeSearchLabel(extractXmlTag(item, "title"));
                String link = sanitizeSearchField(extractXmlTag(item, "link"));
                String src = sanitizeSearchField(extractXmlTag(item, "source"));
                if (title.isEmpty()) continue;
                sb.append("- [").append(title).append("](").append(link).append(")");
                if (!src.isEmpty()) sb.append(" · ").append(src);
                sb.append("\n");
                count++;
            }
            return sb.toString().trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String searchGoogleNewsRss(String query) {
        HttpURLConnection conn = null;
        try {
            String q = URLEncoder.encode(query, "UTF-8");
            URL url = new URL("https://news.google.com/rss/search?q=" + q + "&hl=id&gl=ID&ceid=ID:id");
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) TermonAI/1.0");
            if (conn.getResponseCode() != 200) return "";
            String xml = readLimitedText(conn.getInputStream(), 48000);
            Matcher m = Pattern.compile("<item>([\\s\\S]*?)</item>").matcher(xml);
            StringBuilder sb = new StringBuilder();
            int count = 0;
            while (m.find() && count < 6) {
                String item = m.group(1);
                String title = sanitizeSearchLabel(extractXmlTag(item, "title"));
                String link = sanitizeSearchField(extractXmlTag(item, "link"));
                String pub = sanitizeSearchField(extractXmlTag(item, "pubDate"));
                String src = sanitizeSearchField(extractXmlTag(item, "source"));
                if (title.isEmpty()) continue;
                sb.append("- [").append(title).append("](").append(link).append(")");
                if (!src.isEmpty()) sb.append(" · ").append(src);
                if (!pub.isEmpty()) sb.append(" (").append(pub).append(")");
                sb.append("\n");
                count++;
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String sanitizeSearchField(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\r\\n]+", " ").trim();
    }

    private static String sanitizeSearchLabel(String s) {
        return sanitizeSearchField(s).replace('[', '(').replace(']', ')');
    }

    private String extractXmlTag(String xml, String tag) {
        Matcher m = Pattern.compile("<" + tag + "[^>]*>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?<" + "/" + tag + ">").matcher(xml);
        if (m.find()) {
            return stripHtml(m.group(1)).trim();
        }
        return "";
    }

    private String checkCodeFile(String relPath) {
        try {
            File f = resolveSafePath(relPath);
            if (CodebaseIntelligence.isSensitivePath(f.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk diperiksa.";
            }
            if (!f.exists() || f.isDirectory()) return "ERROR: File tidak ditemukan: " + relPath;
            String content = CodebaseIntelligence.redactSecrets(readFileText(f, 4 * 1024 * 1024));
            String[] lines = content.split("\r?\n", -1);
            String low = f.getName().toLowerCase(java.util.Locale.ROOT);
            List<String> issues = new java.util.ArrayList<>();
            List<String> warnings = new java.util.ArrayList<>();

            if (low.endsWith(".json")) {
                try {
                    String t = content.trim();
                    if (t.startsWith("[")) new JSONArray(t);
                    else new JSONObject(t);
                } catch (Exception e) {
                    issues.add("JSON invalid: " + e.getMessage());
                }
            } else if (low.endsWith(".html") || low.endsWith(".htm")) {
                checkHtmlTagStack(content, lines, issues);
                checkBracesInScriptBlocks(content, lines, issues);
                checkHtmlAssetsAndCrossFile(f, content, lines, issues);
                checkUiQualityPatterns(content, low, warnings);
            } else if (low.endsWith(".css")) {
                checkBracketBalanceWithLines(content, lines, 1, "css", issues);
                checkUiQualityPatterns(content, low, warnings);
            } else if (low.endsWith(".js") || low.endsWith(".ts") || low.endsWith(".java") || low.endsWith(".c") || low.endsWith(".cpp")) {
                checkBracketBalanceWithLines(content, lines, 1, "cstyle", issues);
            } else if (low.endsWith(".py")) {
                checkBracketBalanceWithLines(content, lines, 1, "py", issues);
            }

            if (issues.isEmpty()) {
                String pass = "PASS: " + f.getName() + " (0 error, " + lines.length + " baris).";
                if (!warnings.isEmpty()) {
                    StringBuilder wb = new StringBuilder(pass).append("\n[PERINGATAN KUALITAS UI]:");
                    for (int i = 0; i < Math.min(warnings.size(), 5); i++) {
                        wb.append("\n- ").append(warnings.get(i));
                    }
                    return wb.toString();
                }
                return pass;
            }
            StringBuilder sb = new StringBuilder("DIAGNOSTIK ERROR di " + f.getName() + " (" + issues.size() + " masalah — perbaiki HANYA baris ini pakai patch, JANGAN baca ulang seluruh file):\n");
            for (int i = 0; i < Math.min(issues.size(), 8); i++) {
                sb.append("- ").append(issues.get(i)).append("\n");
            }
            if (issues.size() > 8) {
                sb.append("- ... (+").append(issues.size() - 8).append(" error lainnya)\n");
            }
            if (!warnings.isEmpty()) {
                sb.append("[PERINGATAN KUALITAS UI]:");
                for (int i = 0; i < Math.min(warnings.size(), 4); i++) {
                    sb.append("\n- ").append(warnings.get(i));
                }
            }
            return CodebaseIntelligence.redactSecrets(sb.toString().trim());
        } catch (Exception e) {
            return "ERROR check_code: " + e.getMessage();
        }
    }

    private String formatLineContext(String[] lines, int lineNum) {
        if (lines == null || lines.length == 0 || lineNum < 1 || lineNum > lines.length) return "";
        int from = Math.max(1, lineNum - 1);
        int to = Math.min(lines.length, lineNum + 1);
        StringBuilder ctx = new StringBuilder();
        for (int ln = from; ln <= to; ln++) {
            String txt = lines[ln - 1];
            if (txt.length() > 140) txt = txt.substring(0, 140) + "...";
            ctx.append("\n    ").append(ln == lineNum ? "> " : "  ").append(ln).append(": ").append(txt);
        }
        return ctx.toString();
    }

    private int lineNumberAtOffset(String text, int offset) {
        int line = 1;
        int limit = Math.min(offset, text.length());
        for (int i = 0; i < limit; i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return line;
    }

    private void checkHtmlAssetsAndCrossFile(File f, String content, String[] lines, List<String> issues) throws Exception {
        File parent = f.getParentFile();
        if (parent == null || !parent.isDirectory()) return;
        Matcher assetM = Pattern.compile("(?:src|href)\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(content);
        while (assetM.find()) {
            String ref = assetM.group(1).trim();
            if (ref.isEmpty() || ref.startsWith("http://") || ref.startsWith("https://") || ref.startsWith("#")
                || ref.startsWith("mailto:") || ref.startsWith("tel:") || ref.startsWith("data:") || ref.startsWith("javascript:")) continue;
            String cleanRef = ref.split("[?#]")[0];
            if (!cleanRef.isEmpty() && !new File(parent, cleanRef).exists()) {
                int ln = lineNumberAtOffset(content, assetM.start());
                issues.add("[L" + ln + "] Asset lokal tidak ditemukan: " + cleanRef + formatLineContext(lines, ln));
            }
        }
        java.util.Set<String> htmlIds = new java.util.HashSet<>();
        Matcher idM = Pattern.compile("\\bid\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE).matcher(content);
        while (idM.find()) htmlIds.add(idM.group(1).trim());
        File[] siblings = parent.listFiles();
        if (siblings != null) {
            for (File sib : siblings) {
                if (sib.isFile() && sib.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".js")) {
                    String jsTxt = readFileText(sib, 2 * 1024 * 1024);
                    Matcher gId = Pattern.compile("getElementById\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)").matcher(jsTxt);
                    while (gId.find()) {
                        String reqId = gId.group(1).trim();
                        if (!reqId.isEmpty() && !htmlIds.contains(reqId)) {
                            int jsLn = lineNumberAtOffset(jsTxt, gId.start());
                            issues.add("Cross-file bug [" + sib.getName() + ":L" + jsLn + "]: getElementById('" + reqId + "') tidak ada id-nya di " + f.getName());
                        }
                    }
                }
            }
        }
    }

    private void checkHtmlTagStack(String content, String[] lines, List<String> issues) {
        java.util.Set<String> tracked = new java.util.HashSet<>(java.util.Arrays.asList(
            "html", "head", "body", "script", "style", "main", "header", "footer", "nav",
            "section", "article", "div", "form", "button", "a", "ul", "ol", "table"
        ));
        java.util.ArrayDeque<String[]> stack = new java.util.ArrayDeque<>();
        int len = content.length();
        int line = 1;
        boolean inScript = false;
        boolean inStyle = false;
        for (int i = 0; i < len; i++) {
            char c = content.charAt(i);
            if (c == '\n') { line++; continue; }
            if (c != '<') continue;
            if (!inScript && !inStyle && i + 3 < len && content.charAt(i + 1) == '!' && content.charAt(i + 2) == '-' && content.charAt(i + 3) == '-') {
                int endC = content.indexOf("-->", i + 4);
                if (endC < 0) {
                    issues.add("[L" + line + "] Komentar HTML tidak ditutup" + formatLineContext(lines, line));
                    return;
                }
                for (int k = i; k < endC + 3; k++) if (content.charAt(k) == '\n') line++;
                i = endC + 2;
                continue;
            }
            int gt = content.indexOf('>', i + 1);
            if (gt < 0) break;
            String rawTag = content.substring(i + 1, gt).trim();
            if (rawTag.isEmpty() || rawTag.startsWith("!") || rawTag.startsWith("?")) {
                for (int k = i; k < gt; k++) if (content.charAt(k) == '\n') line++;
                i = gt;
                continue;
            }
            boolean isClose = rawTag.startsWith("/");
            boolean isSelfClose = rawTag.endsWith("/");
            String body = isClose ? rawTag.substring(1).trim() : rawTag;
            int sp = 0;
            while (sp < body.length() && Character.isLetterOrDigit(body.charAt(sp))) sp++;
            String tagName = body.substring(0, sp).toLowerCase(java.util.Locale.ROOT);
            if (inScript) {
                if (isClose && "script".equals(tagName)) {
                    inScript = false;
                    if (!stack.isEmpty() && "script".equals(stack.peek()[0])) stack.pop();
                }
            } else if (inStyle) {
                if (isClose && "style".equals(tagName)) {
                    inStyle = false;
                    if (!stack.isEmpty() && "style".equals(stack.peek()[0])) stack.pop();
                }
            } else if (tracked.contains(tagName) && !isSelfClose) {
                if (!isClose) {
                    stack.push(new String[]{tagName, String.valueOf(line)});
                    if ("script".equals(tagName)) inScript = true;
                    if ("style".equals(tagName)) inStyle = true;
                } else {
                    if (stack.isEmpty()) {
                        issues.add("[L" + line + "] Tag penutup </" + tagName + "> tanpa pasangan pembuka" + formatLineContext(lines, line));
                    } else if (stack.peek()[0].equals(tagName)) {
                        stack.pop();
                    } else {
                        String[] top = stack.peek();
                        issues.add("[L" + line + "] Tag penutup </" + tagName + "> tidak cocok (mengharapkan </" + top[0] + "> yang dibuka di L" + top[1] + ")" + formatLineContext(lines, line));
                        java.util.Iterator<String[]> it = stack.iterator();
                        boolean foundMatch = false;
                        while (it.hasNext()) {
                            if (it.next()[0].equals(tagName)) { foundMatch = true; break; }
                        }
                        if (foundMatch) {
                            while (!stack.isEmpty() && !stack.peek()[0].equals(tagName)) stack.pop();
                            if (!stack.isEmpty()) stack.pop();
                        }
                    }
                }
            }
            for (int k = i; k < gt; k++) if (content.charAt(k) == '\n') line++;
            i = gt;
        }
        int reported = 0;
        while (!stack.isEmpty() && reported < 4) {
            String[] unclosed = stack.pop();
            int ln = Integer.parseInt(unclosed[1]);
            issues.add("[L" + ln + "] Tag <" + unclosed[0] + "> dibuka tapi tidak pernah ditutup" + formatLineContext(lines, ln));
            reported++;
        }
    }

    private void checkUiQualityPatterns(String content, String fileNameLow, List<String> warnings) {
        if (content.contains("sandbox:/mnt/data") || content.contains("/mnt/data/")) {
            warnings.add("Terdapat path palsu 'sandbox:/mnt/data' di " + fileNameLow + " — ganti dengan path relatif lokal.");
        }
        if (fileNameLow.endsWith(".css") || fileNameLow.endsWith(".html") || fileNameLow.endsWith(".htm")) {
            if (content.contains(".ambient")) {
                warnings.add("Terdeteksi kelas '.ambient' (bola glow buram generik AI) — hapus atau ganti dengan styling menyatu.");
            }
            if (content.contains("Space Grotesk")) {
                warnings.add("Terdeteksi font generik AI 'Space Grotesk' — gunakan pasangan font berkarakter sesuai tema.");
            }
            String noWebkit = content.toLowerCase(java.util.Locale.ROOT).replace("-webkit-backdrop-filter", "");
            int bfCount = countMatches(noWebkit, "backdrop-filter\\s*:");
            if (bfCount > 2) {
                warnings.add("backdrop-filter dipakai " + bfCount + " kali (maksimal 2 elemen agar ringan 120fps di HP).");
            }
            if (content.contains("PERSONAL SPACE / 2026") || content.contains("PROFILE CARD")
                || content.contains("Temukan kanal sosial") || content.contains("TERIMA KASIH SUDAH BERKUNJUNG")) {
                warnings.add("Terdeteksi teks template kaku AI ('PERSONAL SPACE / 2026' / 'PROFILE CARD' / 'Temukan kanal sosial') — ganti ke bahasa alami buatan manusia.");
            }
        }
    }

    private String rollbackFileCommand(String relPath) {
        try {
            if (isProtectedSkillPath(relPath)) {
                return "[BLOCKED] Rollback langsung ke folder skills/ tidak diizinkan.";
            }
            File f = resolveSafePath(relPath);
            if (isProtectedTrajectoryPath(relPath, f)) {
                return "[BLOCKED] Rollback langsung ke trajectories.jsonl tidak diizinkan.";
            }
            File bak = new File(f.getParentFile(), f.getName() + ".bak");
            if (!bak.exists() || !bak.isFile()) {
                return "ERROR: Snapshot backup tidak ditemukan untuk " + relPath;
            }
            long copied = 0L;
            try (FileInputStream fis = new FileInputStream(bak);
                 FileOutputStream fos = new FileOutputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    fos.write(buf, 0, n);
                    copied += n;
                }
            }
            CodebaseIntelligence.invalidateFileHash(f);
            return "OK: Berhasil rollback " + f.getName() + " ke versi snapshot sebelumnya (" + copied + " byte).";
        } catch (Exception e) {
            return "ERROR rollback: " + e.getMessage();
        }
    }

    public void appendSessionMapNote(String note) {
        if (note == null || note.trim().isEmpty()) return;
        try {
            File mapFile = new File(getSandboxDir(), ".session_map.txt");
            List<String> lines = new java.util.ArrayList<>();
            if (mapFile.exists()) {
                String existing = readFileText(mapFile, 64 * 1024);
                for (String ln : existing.split("\\r?\\n")) {
                    if (!ln.trim().isEmpty()) lines.add(ln.trim());
                }
            }
            String clean = note.trim().replaceAll("\\s+", " ");
            if (clean.length() > 260) clean = clean.substring(0, 257) + "...";
            if (!lines.contains(clean)) lines.add(clean);
            while (lines.size() > 24) lines.remove(0);
            StringBuilder sb = new StringBuilder();
            for (String ln : lines) sb.append(ln).append("\n");
            try (FileOutputStream fos = new FileOutputStream(mapFile)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

    public String getSessionMapSummary() {
        try {
            File mapFile = new File(getSandboxDir(), ".session_map.txt");
            if (!mapFile.exists()) return "";
            return readFileText(mapFile, 16 * 1024).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private String readFileText(File f, int maxBytes) throws Exception {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int total = 0, n;
            while ((n = fis.read(buf)) != -1 && total < maxBytes) {
                int take = Math.min(n, maxBytes - total);
                baos.write(buf, 0, take);
                total += take;
            }
            return baos.toString("UTF-8");
        }
    }

    private int countMatches(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int c = 0;
        while (m.find()) c++;
        return c;
    }

    private void checkBracesInScriptBlocks(String html, String[] htmlLines, List<String> issues) {
        Matcher m = Pattern.compile("<script[^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            int startLine = lineNumberAtOffset(html, m.start(1));
            checkBracketBalanceWithLines(m.group(1), htmlLines, startLine, "cstyle", issues);
        }
    }

    private void checkBracketBalanceWithLines(String code, String[] fullLines, int startLine, String lang, List<String> issues) {
        java.util.ArrayDeque<int[]> stack = new java.util.ArrayDeque<>();
        int len = code.length();
        int line = startLine;
        char inStr = 0;
        int strStartLine = startLine;
        boolean esc = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        for (int i = 0; i < len; i++) {
            char c = code.charAt(i);
            char next = (i + 1 < len) ? code.charAt(i + 1) : 0;

            if (inLineComment) {
                if (c == '\n') { inLineComment = false; line++; }
                continue;
            }
            if (inBlockComment) {
                if (c == '\n') line++;
                else if (c == '*' && next == '/') { inBlockComment = false; i++; }
                continue;
            }
            if (inStr != 0) {
                if (esc) { esc = false; if (c == '\n') line++; continue; }
                if (c == '\\') { esc = true; continue; }
                if (c == inStr) { inStr = 0; continue; }
                if (c == '\n') {
                    if (inStr != '`') {
                        issues.add("[L" + strStartLine + "] String (" + inStr + ") tidak ditutup sebelum ganti baris" + formatLineContext(fullLines, strStartLine));
                        inStr = 0;
                    }
                    line++;
                }
                continue;
            }

            if (c == '\n') { line++; continue; }
            if ("cstyle".equals(lang) && c == '/' && next == '/') { inLineComment = true; i++; continue; }
            if (("cstyle".equals(lang) || "css".equals(lang)) && c == '/' && next == '*') { inBlockComment = true; i++; continue; }
            if ("py".equals(lang) && c == '#') { inLineComment = true; continue; }

            if (c == '"' || c == '\'' || (c == '`' && !"css".equals(lang))) {
                inStr = c;
                strStartLine = line;
                continue;
            }
            if (c == '{' || c == '(' || c == '[') {
                stack.push(new int[]{c, line});
            } else if (c == '}' || c == ')' || c == ']') {
                char expectedOpen = (c == '}') ? '{' : (c == ')' ? '(' : '[');
                if (stack.isEmpty()) {
                    issues.add("[L" + line + "] Kurung penutup '" + c + "' berlebih tanpa pembuka" + formatLineContext(fullLines, line));
                } else if (stack.peek()[0] == expectedOpen) {
                    stack.pop();
                } else {
                    int[] top = stack.peek();
                    issues.add("[L" + line + "] Kurung penutup '" + c + "' tidak cocok dengan '" + ((char) top[0]) + "' di L" + top[1] + formatLineContext(fullLines, line));
                }
            }
        }
        if (inStr != 0) {
            issues.add("[L" + strStartLine + "] String (" + inStr + ") tidak pernah ditutup sampai akhir file" + formatLineContext(fullLines, strStartLine));
        }
        if (inBlockComment) {
            issues.add("[L" + line + "] Blok komentar tidak ditutup sampai akhir file");
        }
        int reported = 0;
        while (!stack.isEmpty() && reported < 4) {
            int[] unclosed = stack.pop();
            issues.add("[L" + unclosed[1] + "] Kurung '" + ((char) unclosed[0]) + "' dibuka tapi tidak pernah ditutup" + formatLineContext(fullLines, unclosed[1]));
            reported++;
        }
    }

    private String createZipArchive(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: zip <output.zip> <file1> [file2 ...]";
        String outName = unquote(parts[0]);
        if (!outName.endsWith(".zip")) outName += ".zip";
        try {
            File outFile = outName.contains("/") ? resolveSafePath(outName) : new File(getSandboxDir(), sanitizeFilename(outName));
            String outCanon = outFile.getCanonicalPath();
            File tmpZip = new File(outFile.getParentFile(), ".tmp_" + System.currentTimeMillis() + ".zip");
            String tmpCanon = tmpZip.getCanonicalPath();
            String sandboxCanon = getSandboxDir().getCanonicalPath();
            int added = 0;
            Set<String> seenEntries = new HashSet<>();
            Set<String> visitedCanon = new HashSet<>();
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmpZip))) {
                for (int i = 1; i < parts.length; i++) {
                    try {
                        String rawArg = unquote(parts[i]);
                        File src = ".".equals(rawArg) || "./".equals(rawArg) ? getSandboxDir() : resolveSafePath(rawArg);
                        if (src.exists()) {
                            String baseEntry = (".".equals(rawArg) || "./".equals(rawArg) || src.getCanonicalPath().equals(sandboxCanon))
                                ? ""
                                : src.getName();
                            added += zipRecursive(zos, src, baseEntry, outCanon, tmpCanon, seenEntries, new long[]{0L}, 0, visitedCanon, sandboxCanon);
                        }
                    } catch (Exception ignored) {}
                }
            }
            if (added == 0) {
                tmpZip.delete();
                return "Tidak ada file valid yang ditemukan untuk di-zip.";
            }
            if (outFile.exists()) outFile.delete();
            if (!tmpZip.renameTo(outFile)) {
                try (FileInputStream fis = new FileInputStream(tmpZip); FileOutputStream fos = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
                }
                tmpZip.delete();
            }
            recordSessionChange("ZIP", outFile.getName() + " (" + added + " file)");
            return "Berhasil membuat arsip " + outFile.getName() + " (" + added + " file, " + outFile.length() + " bytes). File otomatis tampil sebagai kartu Simpan/Bagikan di chat.";
        } catch (Exception e) {
            return "Gagal membuat zip: " + e.getMessage();
        }
    }

    private boolean isLikelyTextFile(File f) {
        if (f == null || !f.isFile() || f.length() > 2L * 1024L * 1024L) return false;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] probe = new byte[512];
            int n = fis.read(probe);
            for (int i = 0; i < n; i++) {
                if (probe[i] == 0) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private int zipRecursive(ZipOutputStream zos, File file, String entryName, String outCanon, String tmpCanon, Set<String> seenEntries, long[] totalBytes, int depth, Set<String> visitedCanon, String sandboxCanon) throws Exception {
        if (depth > 8 || seenEntries.size() >= MAX_ZIP_FILES || totalBytes[0] >= 50L * 1024L * 1024L) return 0;
        if (file == null || !file.exists()) return 0;
        if (Files.isSymbolicLink(file.toPath())) return 0;
        String fCanon;
        try {
            fCanon = file.getCanonicalPath();
        } catch (IOException e) {
            return 0;
        }
        if (!fCanon.equals(sandboxCanon) && !fCanon.startsWith(sandboxCanon + File.separator)) return 0;
        if (!visitedCanon.add(fCanon)) return 0;
        if (CodebaseIntelligence.isSensitivePath(fCanon) || CodebaseIntelligence.isSensitivePath(entryName)) return 0;
        if (fCanon.equals(outCanon) || fCanon.equals(tmpCanon)) return 0;
        String fname = file.getName();
        if (file.isFile() && (fname.startsWith(".") || fname.endsWith(".bak") || fname.toLowerCase(java.util.Locale.ROOT).endsWith(".zip"))) {
            return 0;
        }
        if (file.isDirectory()) {
            if (fname.startsWith(".") && !entryName.isEmpty()) return 0;
            File[] children = file.listFiles();
            int count = 0;
            if (children != null) {
                java.util.Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File c : children) {
                    if (c == null) continue;
                    if (Files.isSymbolicLink(c.toPath())) continue;
                    String cn = c.getName();
                    if (cn.startsWith(".") || cn.endsWith(".bak")) continue;
                    String childEntry = entryName.isEmpty() ? cn : (entryName + "/" + cn);
                    count += zipRecursive(zos, c, childEntry, outCanon, tmpCanon, seenEntries, totalBytes, depth + 1, visitedCanon, sandboxCanon);
                }
            }
            return count;
        }
        String cleanEntry = entryName.replace("\\", "/");
        while (cleanEntry.startsWith("./")) cleanEntry = cleanEntry.substring(2);
        while (cleanEntry.startsWith("/")) cleanEntry = cleanEntry.substring(1);
        if (cleanEntry.isEmpty() || !seenEntries.add(cleanEntry)) return 0;
        zos.putNextEntry(new ZipEntry(cleanEntry));
        if (isLikelyTextFile(file)) {
            String raw = readFileText(file, 2 * 1024 * 1024);
            byte[] redacted = CodebaseIntelligence.redactSecrets(raw).getBytes(StandardCharsets.UTF_8);
            int toWrite = (int) Math.min(redacted.length, Math.max(0L, 50L * 1024L * 1024L - totalBytes[0]));
            if (toWrite > 0) {
                totalBytes[0] += toWrite;
                zos.write(redacted, 0, toWrite);
            }
        } else {
            try (FileInputStream fis = new FileInputStream(file)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    if (totalBytes[0] + n > 50L * 1024L * 1024L) break;
                    totalBytes[0] += n;
                    zos.write(buf, 0, n);
                }
            }
        }
        zos.closeEntry();
        return 1;
    }

    private String getGithubToken() {
        if (appContext == null) return "";
        return com.ilmi.termon.config.AIConfig.getGithubToken(appContext);
    }

    private String githubPull(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: gh_pull <owner/repo> <path_file> [branch]";
        String repo = parts[0];
        String path = parts[1];
        if (!isValidGhTarget(repo, path)) return "[BLOCKED] Format repo/path GitHub tidak valid.";
        String branch = parts.length >= 3 ? parts[2] : "main";
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://api.github.com/repos/" + repo + "/contents/" + path + "?ref=" + URLEncoder.encode(branch, "UTF-8"));
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "TermonAI/1.0");
            String tok = getGithubToken();
            if (!tok.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + tok);
            int code = conn.getResponseCode();
            if (code != 200) return "GitHub pull gagal (HTTP " + code + "). Pastikan repo/path benar atau isi GitHub Token di Pengaturan AI.";
            String raw = readLimitedText(conn.getInputStream(), 262144);
            JSONObject obj = new JSONObject(raw);
            String b64 = obj.optString("content", "").replace("\n", "").replace("\r", "");
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            String localName = new File(path).getName();
            File dst = resolveSafePath(localName);
            if (isProtectedTrajectoryPath(localName, dst) || isProtectedTrajectoryPath(path, dst)) {
                return "[BLOCKED] Menulis langsung ke trajectories.jsonl tidak diizinkan.";
            }
            try (FileOutputStream fos = new FileOutputStream(dst)) {
                fos.write(bytes);
            }
            return "Berhasil pull " + repo + "/" + path + " -> sandbox/" + localName + " (" + bytes.length + " bytes).";
        } catch (Exception e) {
            return "Error gh_pull: " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String githubPush(String args) {
        String[] parts = args.split("\\s+", 4);
        if (parts.length < 4) return "Format: gh_push <owner/repo> <remote_path> <local_file> <pesan_commit>";
        String tok = getGithubToken();
        if (tok.isEmpty()) return "GitHub Token belum diisi. Buka Pengaturan AI -> GitHub Token dulu.";
        String repo = parts[0];
        String remotePath = parts[1];
        if (!isValidGhTarget(repo, remotePath)) return "[BLOCKED] Format repo/path GitHub tidak valid.";
        String msg = parts[3];
        HttpURLConnection conn = null;
        try {
            File local = resolveSafePath(unquote(parts[2]));
            if (CodebaseIntelligence.isSensitivePath(local.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(parts[2])) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk di-push ke GitHub.";
            }
            if (!local.exists()) return "File lokal tidak ditemukan di sandbox: " + parts[2];
            String sha = "";
            HttpURLConnection gc = null;
            try {
                URL getUrl = new URL("https://api.github.com/repos/" + repo + "/contents/" + remotePath);
                gc = (HttpURLConnection) getUrl.openConnection();
                gc.setInstanceFollowRedirects(false);
                gc.setConnectTimeout(15000);
                gc.setReadTimeout(30000);
                gc.setRequestProperty("Accept", "application/vnd.github+json");
                gc.setRequestProperty("Authorization", "Bearer " + tok);
                gc.setRequestProperty("User-Agent", "TermonAI/1.0");
                if (gc.getResponseCode() == 200) {
                    sha = new JSONObject(readLimitedText(gc.getInputStream(), 65536)).optString("sha", "");
                }
            } catch (Exception ignored) {
            } finally {
                if (gc != null) gc.disconnect();
            }

            long localLen = local.length();
            if (localLen > 2L * 1024L * 1024L) {
                return "File terlalu besar untuk push GitHub (>2 MB): " + parts[2];
            }
            byte[] data = new byte[(int) localLen];
            try (FileInputStream fis = new FileInputStream(local)) {
                int off = 0;
                while (off < data.length) {
                    int r = fis.read(data, off, data.length - off);
                    if (r < 0) break;
                    off += r;
                }
            }
            String textCheck = new String(data, StandardCharsets.UTF_8);
            String redactedCheck = CodebaseIntelligence.redactSecrets(textCheck);
            if (!redactedCheck.equals(textCheck)) {
                return "[BLOCKED] Terdeteksi kredensial/rahasia pada file '" + parts[2] + "'. Bersihkan secret sebelum gh_push.";
            }
            JSONObject body = new JSONObject();
            body.put("message", msg);
            body.put("content", Base64.encodeToString(data, Base64.NO_WRAP));
            if (!sha.isEmpty()) body.put("sha", sha);

            URL putUrl = new URL("https://api.github.com/repos/" + repo + "/contents/" + remotePath);
            conn = (HttpURLConnection) putUrl.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("PUT");
            conn.setDoOutput(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("Authorization", "Bearer " + tok);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", "TermonAI/1.0");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code == 200 || code == 201) {
                return "Berhasil push " + local.getName() + " ke " + repo + "/" + remotePath + " (HTTP " + code + ").";
            }
            return "GitHub push gagal (HTTP " + code + "). Cek izin token (repo contents write).";
        } catch (Exception e) {
            return "Error gh_push: " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String portCheck(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: port_check <host> <port>";
        String host = parts[0];
        int port;
        try { port = Integer.parseInt(parts[1]); } catch (Exception e) { return "Port tidak valid."; }
        try {
            long t0 = System.currentTimeMillis();
            InetAddress[] addrs = InetAddress.getAllByName(host);
            if (addrs == null || addrs.length == 0) return "Host tidak dapat di-resolve.";
            for (InetAddress a : addrs) {
                if (!isPublicAddress(a)) {
                    return "[BLOCKED] Pemindaian port pada IP lokal/privat tidak diizinkan.";
                }
            }
            InetAddress addr = addrs[0];
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(addr, port), 3000);
                long ms = System.currentTimeMillis() - t0;
                return "OPEN: " + host + " (" + addr.getHostAddress() + "):" + port + " merespons dalam " + ms + " ms.";
            }
        } catch (Exception e) {
            return "CLOSED/TIMEOUT: " + host + ":" + port + " (" + e.getMessage() + ")";
        }
    }

    private String searchWikipedia(String lang, String query) {
        HttpURLConnection conn = null;
        try {
            String q = URLEncoder.encode(query, "UTF-8");
            URL url = new URL("https://" + lang + ".wikipedia.org/w/api.php?action=query&list=search&srlimit=4&format=json&srsearch=" + q);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "TermonAI/1.0");
            if (conn.getResponseCode() != 200) return "";
            String raw = readLimitedText(conn.getInputStream(), 32768);
            JSONObject json = new JSONObject(raw);
            JSONObject qObj = json.optJSONObject("query");
            if (qObj == null) return "";
            JSONArray results = qObj.optJSONArray("search");
            if (results == null || results.length() == 0) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String title = item.optString("title", "");
                String safeTitle = sanitizeSearchLabel(title);
                String snip = sanitizeSearchField(stripHtml(item.optString("snippet", "")));
                String wikiUrl = "https://" + lang + ".wikipedia.org/wiki/" + URLEncoder.encode(title.replace(" ", "_"), "UTF-8");
                sb.append("- [").append(safeTitle).append("](").append(wikiUrl).append("): ").append(snip).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public String fetchUrl(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL currentUrl = new URL(urlStr.trim());
            int code = 0;
            for (int hop = 0; hop < 4; hop++) {
                if (conn != null) conn.disconnect();
                try {
                    conn = openPinnedConnection(currentUrl, 10000, 12000);
                } catch (SecurityException se) {
                    return "[BLOCKED] URL lokal/privat tidak diizinkan.";
                }
                conn.setRequestProperty("User-Agent", "TermonAI/1.0");
                code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) break;
                    currentUrl = new URL(currentUrl, loc.trim());
                    continue;
                }
                break;
            }
            if (code < 200 || code >= 300) return "Fetch gagal (HTTP " + code + ")";
            String raw = readLimitedText(conn.getInputStream(), 32768);
            String clean = raw.contains("<html") || raw.contains("<body") ? stripHtml(raw) : raw;
            if (clean.length() > 16000) clean = clean.substring(0, 16000) + "\n... [dipotong di 16KB]";
            return clean.trim();
        } catch (Exception e) {
            return "[fetch error] " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean isProtectedSkillPath(String relPath) {
        if (relPath == null) return false;
        String norm = unquote(relPath).replace("\\", "/").trim().toLowerCase(java.util.Locale.ROOT);
        while (norm.startsWith("./")) norm = norm.substring(2);
        if (norm.startsWith("/sandbox/")) norm = norm.substring(9);
        return norm.equals("skills") || norm.startsWith("skills/");
    }

    private boolean isProtectedTrajectoryPath(String relPath, File target) {
        if (target != null && "trajectories.jsonl".equalsIgnoreCase(target.getName())) return true;
        return relPath != null && "trajectories.jsonl".equalsIgnoreCase(new File(relPath).getName());
    }

    private String downloadFileCommand(String args) {
        if (args == null || args.trim().isEmpty()) return "[download error] URL kosong.";
        String[] parts = args.trim().split("\\s+", 2);
        String urlStr = unquote(parts[0]);
        String relTarget = parts.length > 1 ? unquote(parts[1]) : null;
        return downloadFileInternal(urlStr, relTarget, false);
    }

    private String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills) {
        return downloadFileInternal(urlStr, relTargetArg, allowSkills, null, MAX_DOWNLOAD_BYTES);
    }

    private String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills, Set<String> allowedHosts) {
        return downloadFileInternal(urlStr, relTargetArg, allowSkills, allowedHosts, MAX_DOWNLOAD_BYTES);
    }

    private String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills, Set<String> allowedHosts, long maxBytes) {
        HttpURLConnection conn = null;
        try {
            if (urlStr == null || urlStr.isEmpty() || urlStr.matches(".*\\s.*")) {
                return "[BLOCKED] URL tidak valid.";
            }
            URL currentUrl = new URL(urlStr);
            String relTarget = (relTargetArg != null && !relTargetArg.trim().isEmpty())
                ? unquote(relTargetArg)
                : sanitizeFilename(currentUrl.getPath());
            if (!allowSkills && isProtectedSkillPath(relTarget)) {
                return "[BLOCKED] Mengunduh langsung ke folder skills/ tidak diizinkan. Gunakan skill_install <url_github_raw>.";
            }
            File outFile = resolveSafePath(relTarget);
            if (isProtectedTrajectoryPath(relTarget, outFile)) {
                return "[BLOCKED] Mengunduh langsung ke trajectories.jsonl tidak diizinkan.";
            }
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();

            int code = 0;
            for (int hop = 0; hop < 5; hop++) {
                if (conn != null) conn.disconnect();
                if (allowedHosts != null && !allowedHosts.isEmpty()) {
                    String hopHost = currentUrl.getHost() != null ? currentUrl.getHost().toLowerCase(java.util.Locale.ROOT) : "";
                    if (!allowedHosts.contains(hopHost)) {
                        return "[BLOCKED] Host unduhan tidak diizinkan: " + hopHost;
                    }
                }
                try {
                    conn = openPinnedConnection(currentUrl, 10000, 25000);
                } catch (SecurityException se) {
                    return "[BLOCKED] URL lokal/privat tidak diizinkan.";
                }
                conn.setRequestProperty("User-Agent", "TermonAI/1.0");
                code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) break;
                    currentUrl = new URL(currentUrl, loc.trim());
                } else {
                    break;
                }
            }
            if (code < 200 || code >= 300) return "Download gagal (HTTP " + code + ")";

            long limitBytes = maxBytes > 0L ? Math.min(maxBytes, MAX_DOWNLOAD_BYTES) : MAX_DOWNLOAD_BYTES;
            long total = 0;
            boolean capped = false;
            try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(outFile)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    if (total + n > limitBytes) {
                        int rem = (int) Math.max(0L, limitBytes - total);
                        if (rem > 0) {
                            fos.write(buf, 0, rem);
                            total += rem;
                        }
                        capped = true;
                        break;
                    }
                    total += n;
                    fos.write(buf, 0, n);
                }
            }
            if (capped) {
                return "Unduhan dipotong pada batas " + limitBytes + " byte: " + relTarget + " (" + total + " byte)";
            }
            return "Unduhan selesai: " + relTarget + " (" + total + " byte)";
        } catch (Exception e) {
            return "[download error] " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String readLimitedText(InputStream is, int maxBytes) throws Exception {
        if (is == null) return "";
        try (InputStream in = is) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n, total = 0;
            while ((n = in.read(buf)) != -1 && total < maxBytes) {
                int take = Math.min(n, maxBytes - total);
                baos.write(buf, 0, take);
                total += take;
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private String stripHtml(String html) {
        String s = html.replaceAll("(?is)<script.*?</script>", " ");
        s = s.replaceAll("(?is)<style.*?</style>", " ");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
        return s.replaceAll("[ \\t\\r]+", " ").replaceAll("\\n\\s+\\n", "\n").trim();
    }

    public String reviewCodeFile(String relPath) {
        try {
            File f = resolveSafePath(relPath);
            if (CodebaseIntelligence.isSensitivePath(f.getAbsolutePath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
            }
            if (!f.exists() || !f.isFile()) return "File '" + unquote(relPath) + "' tidak ditemukan di sandbox.";
            byte[] bytes = new byte[(int) Math.min(f.length(), 65536)];
            int n;
            try (FileInputStream fis = new FileInputStream(f)) {
                n = fis.read(bytes);
            }
            String content = new String(bytes, 0, Math.max(0, n), StandardCharsets.UTF_8);
            String[] lines = content.split("\\r?\\n");
            int braces = 0, parens = 0, brackets = 0, todos = 0, secHits = 0;
            StringBuilder findings = new StringBuilder();
            for (int i = 0; i < lines.length; i++) {
                String ln = lines[i];
                for (int c = 0; c < ln.length(); c++) {
                    char ch = ln.charAt(c);
                    if (ch == '{') braces++;
                    else if (ch == '}') braces--;
                    else if (ch == '(') parens++;
                    else if (ch == ')') parens--;
                    else if (ch == '[') brackets++;
                    else if (ch == ']') brackets--;
                }
                String low = ln.toLowerCase();
                if (low.contains("todo") || low.contains("fixme")) todos++;
                if (low.contains("eval(") || low.contains("runtime.getruntime().exec") || low.contains("password =") || low.contains("api_key =")) {
                    secHits++;
                    findings.append("  - Baris ").append(i + 1).append(": pola berisiko\n");
                }
            }
            StringBuilder report = new StringBuilder();
            report.append("=== Review: ").append(f.getName()).append(" ===\n");
            report.append("Ukuran: ").append(f.length()).append(" byte | Baris: ").append(lines.length).append("\n");
            report.append("Kurung: {}=").append(braces == 0 ? "OK" : "ERR(" + braces + ")")
                .append(", ()=").append(parens == 0 ? "OK" : "ERR(" + parens + ")")
                .append(", []=").append(brackets == 0 ? "OK" : "ERR(" + brackets + ")\n");
            report.append("TODO/FIXME: ").append(todos).append(" | Temuan keamanan: ").append(secHits).append("\n");
            if (findings.length() > 0) report.append(findings);
            return report.toString().trim();
        } catch (Exception e) {
            return "[review error] " + e.getMessage();
        }
    }

    private String grepSandbox(String args) {
        if (args == null || args.trim().isEmpty()) return "Format: grep <pola> [file_atau_folder]";
        String trimmed = args.trim();
        String rawPattern;
        String rawTarget = "";
        if (trimmed.startsWith("\"") || trimmed.startsWith("'")) {
            char q = trimmed.charAt(0);
            int endQ = trimmed.indexOf(q, 1);
            if (endQ > 0) {
                rawPattern = trimmed.substring(1, endQ);
                rawTarget = trimmed.substring(endQ + 1).trim();
            } else {
                String[] p = trimmed.split("\\s+", 2);
                rawPattern = unquote(p[0]);
                rawTarget = p.length > 1 ? p[1].trim() : "";
            }
        } else {
            String[] p = trimmed.split("\\s+", 2);
            rawPattern = unquote(p[0]);
            rawTarget = p.length > 1 ? p[1].trim() : "";
        }
        File target;
        try {
            target = rawTarget.isEmpty() ? getSandboxDir() : resolveSafePath(rawTarget);
            if (!isInsideSandbox(target)) return "Akses di luar sandbox ditolak.";
        } catch (Exception e) {
            return "Path tidak valid.";
        }
        Pattern pat;
        try {
            pat = Pattern.compile(rawPattern, Pattern.CASE_INSENSITIVE);
        } catch (Exception e) {
            pat = Pattern.compile(rawPattern, Pattern.CASE_INSENSITIVE | Pattern.LITERAL);
        }
        StringBuilder out = new StringBuilder();
        int[] hits = {0};
        grepWalk(target, pat, out, hits, 0, new HashSet<String>());
        return hits[0] == 0 ? ("Tidak ada kecocokan untuk '" + rawPattern + "'.") : CodebaseIntelligence.redactSecrets(out.toString().trim());
    }

    private void grepWalk(File f, Pattern pat, StringBuilder out, int[] hits, int depth, Set<String> visitedCanon) {
        if (hits[0] >= 40 || depth > 8 || f == null || !f.exists()) return;
        String canon;
        try {
            if (!isInsideSandbox(f)) return;
            canon = f.getCanonicalPath();
            if (java.nio.file.Files.isSymbolicLink(f.toPath()) && (!isInsideSandbox(f) || visitedCanon.contains(canon))) return;
            if (!visitedCanon.add(canon)) return;
        } catch (Exception e) {
            return;
        }
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) grepWalk(k, pat, out, hits, depth + 1, visitedCanon);
            }
            return;
        }
        if (CodebaseIntelligence.isSensitivePath(canon) || CodebaseIntelligence.isSensitivePath(f.getAbsolutePath())) return;
        if (f.length() > 4 * 1024 * 1024) return;
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String ln;
            int no = 0;
            String rel = canon.replace(getSandboxDir().getCanonicalPath(), "").replaceFirst("^/", "");
            while ((ln = br.readLine()) != null && hits[0] < 40) {
                no++;
                if (pat.matcher(ln).find()) {
                    String tln = ln.trim();
                    if (tln.length() > 260) tln = tln.substring(0, 260) + "...";
                    out.append(rel).append(":").append(no).append(": ").append(tln).append("\n");
                    hits[0]++;
                }
            }
        } catch (Exception ignored) {}
    }

    private String findSandbox(String pattern) {
        String needle = pattern == null ? "" : pattern.trim().toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder();
        int[] count = {0};
        findWalk(getSandboxDir(), needle, out, count, 0, new HashSet<String>());
        return count[0] == 0 ? "Tidak ada file ditemukan." : out.toString().trim();
    }

    private void findWalk(File dir, String needle, StringBuilder out, int[] count, int depth, Set<String> visitedCanon) {
        if (count[0] >= 60 || depth > 8 || dir == null || !dir.exists()) return;
        try {
            if (!isInsideSandbox(dir)) return;
            String dirCanon = dir.getCanonicalPath();
            if (java.nio.file.Files.isSymbolicLink(dir.toPath()) && (!isInsideSandbox(dir) || visitedCanon.contains(dirCanon))) return;
            if (!visitedCanon.add(dirCanon)) return;
        } catch (Exception e) {
            return;
        }
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (count[0] >= 60) break;
            if (k == null) continue;
            String kCanon;
            try {
                if (!isInsideSandbox(k)) continue;
                kCanon = k.getCanonicalPath();
                if (java.nio.file.Files.isSymbolicLink(k.toPath()) && (!isInsideSandbox(k) || visitedCanon.contains(kCanon))) continue;
            } catch (Exception e) {
                continue;
            }
            if (needle.isEmpty() || k.getName().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                try {
                    String rel = kCanon.replace(getSandboxDir().getCanonicalPath(), "").replaceFirst("^/", "");
                    out.append(k.isDirectory() ? "[DIR] " : "[FILE] ").append(rel).append("\n");
                    count[0]++;
                } catch (Exception ignored) {}
            }
            if (k.isDirectory()) findWalk(k, needle, out, count, depth + 1, visitedCanon);
        }
    }

    private String diffSandbox(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: diff <fileA> <fileB>";
        File f1 = new File(getSandboxDir(), unquote(parts[0]));
        File f2 = new File(getSandboxDir(), unquote(parts[1]));
        try {
            if (!isInsideSandbox(f1) || !isInsideSandbox(f2)) {
                return "Akses di luar sandbox ditolak.";
            }
            if (CodebaseIntelligence.isSensitivePath(f1.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(f2.getCanonicalPath())
                || CodebaseIntelligence.isSensitivePath(parts[0]) || CodebaseIntelligence.isSensitivePath(parts[1])) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk di-diff.";
            }
            String[] a = readFileText(f1, 131072).split("\n", -1);
            String[] b = readFileText(f2, 131072).split("\n", -1);
            int max = Math.max(a.length, b.length);
            StringBuilder sb = new StringBuilder();
            int diffs = 0;
            for (int i = 0; i < max && diffs < 40; i++) {
                String la = i < a.length ? a[i] : "";
                String lb = i < b.length ? b[i] : "";
                if (!la.equals(lb)) {
                    sb.append("L").append(i + 1).append(" - ").append(la).append("\n");
                    sb.append("L").append(i + 1).append(" + ").append(lb).append("\n");
                    diffs++;
                }
            }
            return diffs == 0 ? "Kedua file identik." : CodebaseIntelligence.redactSecrets(sb.toString().trim());
        } catch (Exception e) {
            return "Gagal diff: " + e.getMessage();
        }
    }

    private String hashSandboxFile(String relPath) {
        try {
            File f = new File(getSandboxDir(), unquote(relPath));
            if (!isInsideSandbox(f) || !f.isFile()) return "File tidak ditemukan di sandbox.";
            if (CodebaseIntelligence.isSensitivePath(f.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk di-hash.";
            }
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) > 0) md.update(buf, 0, n);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format(java.util.Locale.US, "%02x", b));
            return CodebaseIntelligence.redactSecrets("File: " + relPath + "\nUkuran: " + f.length() + " byte\nSHA-256: " + hex.toString());
        } catch (Exception e) {
            return "Gagal hash: " + e.getMessage();
        }
    }

    private String formatJsonFile(String relPath) {
        try {
            File f = new File(getSandboxDir(), unquote(relPath));
            if (!isInsideSandbox(f) || !f.isFile()) return "File tidak ditemukan.";
            if (CodebaseIntelligence.isSensitivePath(f.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
            }
            String raw = readFileText(f, 131072).trim();
            String formatted = raw.startsWith("[") ? new org.json.JSONArray(raw).toString(2) : new org.json.JSONObject(raw).toString(2);
            String safeFormatted = CodebaseIntelligence.redactSecrets(formatted);
            return "JSON valid (" + safeFormatted.length() + " karakter):\n" + (safeFormatted.length() > 2400 ? safeFormatted.substring(0, 2400) + "\n..." : safeFormatted);
        } catch (Exception e) {
            return "JSON tidak valid: " + e.getMessage();
        }
    }

    private String dnsLookup(String domain) {
        if (domain == null || domain.trim().isEmpty()) return "Format: dns_lookup <domain>";
        String clean = domain.trim().replace("https://", "").replace("http://", "").split("/")[0];
        try {
            java.net.InetAddress[] addrs = java.net.InetAddress.getAllByName(clean);
            StringBuilder sb = new StringBuilder("DNS " + clean + " (" + addrs.length + " alamat):\n");
            for (java.net.InetAddress a : addrs) {
                sb.append("• ").append(a.getHostAddress()).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "DNS lookup gagal: " + e.getMessage();
        }
    }

    private String httpHeadCheck(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "Format: http_head <https://domain>";
        String u = rawUrl.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        try {
            java.net.URL url = new java.net.URL(u);
            java.net.HttpURLConnection conn;
            try {
                conn = openPinnedConnection(url, 7000, 7000);
            } catch (SecurityException se) {
                return "Ditolak: target alamat lokal/privat tidak diizinkan.";
            }
            try {
                conn.setRequestMethod("HEAD");
                conn.setRequestProperty("User-Agent", "Termon/1.0");
                int code = conn.getResponseCode();
                StringBuilder sb = new StringBuilder("HTTP " + code + " (" + url.getHost() + ")\n");
                String[] secHeaders = {"Strict-Transport-Security", "Content-Security-Policy", "X-Frame-Options", "X-Content-Type-Options", "Server"};
                for (String h : secHeaders) {
                    String v = conn.getHeaderField(h);
                    sb.append("• ").append(h).append(": ").append(v != null ? v : "(tidak ada)").append("\n");
                }
                return sb.toString().trim();
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            return "HTTP head gagal: " + e.getMessage();
        }
    }

    private String listDeviceApps(String filter) {
        try {
            android.content.pm.PackageManager pm = appContext.getPackageManager();
            android.content.Intent mainIntent = new android.content.Intent(android.content.Intent.ACTION_MAIN, null);
            mainIntent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(mainIntent, 0);
            String q = filter != null ? filter.trim().toLowerCase(java.util.Locale.ROOT) : "";
            StringBuilder out = new StringBuilder();
            int count = 0;
            for (android.content.pm.ResolveInfo ri : infos) {
                String pkg = ri.activityInfo.packageName;
                String label = ri.loadLabel(pm).toString();
                if (q.isEmpty() || label.toLowerCase(java.util.Locale.ROOT).contains(q) || pkg.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                    out.append("- ").append(label).append(" (").append(pkg).append(")\n");
                    count++;
                    if (count >= 35) break;
                }
            }
            return count == 0 ? ("Tidak ada aplikasi cocok dengan: " + filter) : out.toString().trim();
        } catch (Throwable e) {
            return "Gagal membaca daftar aplikasi: " + e.getMessage();
        }
    }

    private String openDeviceApp(String query) {
        if (query == null || query.trim().isEmpty()) return "Nama aplikasi kosong.";
        String q = query.trim().replace("\"", "").toLowerCase(java.util.Locale.ROOT);
        if ("wa".equals(q)) q = "whatsapp";
        else if ("whatsapp business".equals(q) || "wa business".equals(q) || "wa bisnis".equals(q) || "w4b".equals(q)) q = "com.whatsapp.w4b";
        else if ("ig".equals(q)) q = "instagram";
        else if ("yt".equals(q)) q = "youtube";
        else if ("tt".equals(q)) q = "tiktok";
        else if ("fb".equals(q)) q = "facebook";
        else if ("dc".equals(q)) q = "discord";
        try {
            android.content.pm.PackageManager pm = appContext.getPackageManager();
            android.content.Intent mainIntent = new android.content.Intent(android.content.Intent.ACTION_MAIN, null);
            mainIntent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(mainIntent, 0);
            String bestPkg = null;
            String bestLabel = null;
            for (android.content.pm.ResolveInfo ri : infos) {
                String pkg = ri.activityInfo.packageName;
                String label = ri.loadLabel(pm).toString();
                String lowL = label.toLowerCase(java.util.Locale.ROOT);
                String lowP = pkg.toLowerCase(java.util.Locale.ROOT);
                if (lowL.equals(q) || lowP.equals(q)) {
                    bestPkg = pkg;
                    bestLabel = label;
                    break;
                }
                if (bestPkg == null && (lowL.contains(q) || lowP.contains(q))) {
                    bestPkg = pkg;
                    bestLabel = label;
                }
            }
            if (bestPkg == null) return "Aplikasi '" + query + "' tidak ditemukan di PackageManager. Coba keluar ke layar utama dengan [[RUN]] ui_home lalu ui_tree dan ui_swipe untuk mencari ikonnya langsung.";
            android.content.Intent launch = pm.getLaunchIntentForPackage(bestPkg);
            if (launch != null) {
                launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                android.os.Handler mh = new android.os.Handler(android.os.Looper.getMainLooper());
                mh.post(() -> {
                    try { appContext.startActivity(launch); } catch (Throwable ignored) {}
                });
                if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                    boolean leftSelf = false;
                    for (int poll = 0; poll < 14; poll++) {
                        try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
                        if (!com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) {
                            leftSelf = true;
                            String curPkg = com.ilmi.termon.service.TermonAccessibilityService.getActivePackage();
                            if (bestPkg.equals(curPkg) || poll >= 4) {
                                try { Thread.sleep(380L); } catch (InterruptedException ignored) {}
                                break;
                            }
                        }
                    }
                    if (!leftSelf && com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) {
                        return "Gagal berpindah ke " + bestLabel + " (" + bestPkg + "): layar masih di Termon setelah 3,5 detik. Aktifkan izin 'Tampilkan jendela pop-up latar belakang' untuk Termon di Info Aplikasi HP.";
                    }
                    String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                    return "Berhasil membuka " + bestLabel + " (" + bestPkg + ").\n" + (tree != null ? tree : "");
                } else {
                    try { Thread.sleep(900L); } catch (InterruptedException ignored) {}
                }
                return "Berhasil membuka " + bestLabel + " (" + bestPkg + ").";
            }
            if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable() && bestPkg != null && bestPkg.matches("^[a-zA-Z0-9._]+$")) {
                com.ilmi.termon.security.SecurityToolkit.runRootCmd("monkey -p " + bestPkg + " -c android.intent.category.LAUNCHER 1");
                return "Berhasil membuka via root: " + bestLabel + " (" + bestPkg + ").";
            }
            return "Aplikasi ditemukan (" + bestPkg + ") tetapi tidak punya launcher activity.";
        } catch (Throwable e) {
            return "Gagal membuka aplikasi: " + e.getMessage();
        }
    }

    private String runRootShell(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return "Perintah root kosong.";
        String low = cmd.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        String[] blockedRoot = {
            "dd of=/dev/block", "of=/dev/block", "> /dev/block", "fastboot flash", "fastboot erase",
            "fastboot format", "mkfs", "mke2fs", "wipe ", "rm -rf /", "rm -fr /", "rm -r -f /",
            "rm -f -r /", "rm -rf /system", "rm -rf /data", "rm -rf /vendor", "mtkclient",
            "flash_all", "edl ", "reboot bootloader", "reboot recovery", "pm uninstall com.android.",
            "chmod -r 777 /"
        };
        for (String b : blockedRoot) {
            if (low.contains(b)) {
                return "[SAFETY BLOCKED] Perintah root destruktif/flashing ('" + b.trim() + "') diblokir demi keamanan perangkat.";
            }
        }
        if (!com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            return "Perangkat belum memiliki akses root (Magisk/KernelSU/APatch tidak terdeteksi).";
        }
        String res = com.ilmi.termon.security.SecurityToolkit.runRootCmd(cmd.trim());
        if (res == null || res.trim().isEmpty()) return "Perintah root selesai dijalankan tanpa output.";
        return res.length() > 2800 ? (res.substring(0, 2800) + "\n...[dipotong]") : res;
    }

    private String ensureAccessibilityOrOpen() {
        com.ilmi.termon.service.TermonAccessibilityService.openAccessibilitySettings(appContext);
        return "Izin Aksesibilitas Termon belum aktif. Halaman Pengaturan Aksesibilitas sudah dibuka otomatis — aktifkan 'Termon AI Agent' lalu coba lagi.";
    }

    private String execUiTree() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            return ensureAccessibilityOrOpen();
        }
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return tree != null ? tree : "Gagal membaca elemen layar.";
    }

    private String execUiClick(String target) {
        if (target == null || target.isEmpty()) return "Teks tombol kosong.";
        String clean = target.replace("\"", "").trim();
        if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.clickByText(clean);
            if (ok) {
                try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetuk '" + clean + "'.\n" + (tree != null ? tree : "");
            }
            return "Elemen '" + clean + "' tidak ditemukan di layar aktif. Jalankan ui_tree untuk melihat daftar tombol yang tersedia.";
        }
        return ensureAccessibilityOrOpen();
    }

    private int[] scaleNormalizedCoords(float nx, float ny) {
        android.util.DisplayMetrics dm = appContext.getResources().getDisplayMetrics();
        int w = Math.max(1, dm.widthPixels);
        int h = Math.max(1, dm.heightPixels);
        float px = (nx >= 0f && nx <= 1000f) ? (nx * w / 1000f) : nx;
        float py = (ny >= 0f && ny <= 1000f) ? (ny * h / 1000f) : ny;
        int ix = Math.round(Math.max(2f, Math.min(w - 2f, px)));
        int iy = Math.round(Math.max(2f, Math.min(h - 2f, py)));
        return new int[]{ix, iy};
    }

    private String execUiTap(String args, long durationMs) {
        String[] p = args.trim().split("\\s+");
        if (p.length < 2) return "Format: ui_tap <nx 0-1000> <ny 0-1000>";
        try {
            float x = Float.parseFloat(p[0]);
            float y = Float.parseFloat(p[1]);
            if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                boolean ok = com.ilmi.termon.service.TermonAccessibilityService.tapNormalized(x, y, durationMs);
                try { Thread.sleep(480L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return ok ? ("Berhasil sentuh @(" + Math.round(x) + "," + Math.round(y) + ").\n" + (tree != null ? tree : "")) : "Gagal mengirim gestur sentuh.";
            }
            if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
                if (com.ilmi.termon.service.TermonAccessibilityService.isSensitiveSystemPackage(
                        com.ilmi.termon.service.TermonAccessibilityService.getActivePackage())) {
                    return "Layar sistem sensitif diproteksi.";
                }
                int[] px = scaleNormalizedCoords(x, y);
                if (durationMs > 200L) {
                    long dur = Math.max(250L, Math.min(3000L, durationMs));
                    com.ilmi.termon.security.SecurityToolkit.runRootCmd("input swipe " + px[0] + " " + px[1] + " " + px[0] + " " + px[1] + " " + dur);
                    return "Berhasil tekan tahan via root (" + px[0] + "," + px[1] + ").";
                }
                com.ilmi.termon.security.SecurityToolkit.runRootCmd("input tap " + px[0] + " " + px[1]);
                return "Berhasil sentuh via root (" + px[0] + "," + px[1] + ").";
            }
            return ensureAccessibilityOrOpen();
        } catch (Throwable e) {
            return "Koordinat tidak valid: " + args;
        }
    }

    private String execUiDoubleTap(String args) {
        String[] p = args.trim().split("\\s+");
        if (p.length < 2) return "Format: ui_double_tap <nx 0-1000> <ny 0-1000>";
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        try {
            float x = Float.parseFloat(p[0]);
            float y = Float.parseFloat(p[1]);
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.doubleTapNormalized(x, y);
            try { Thread.sleep(420L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return ok ? ("Berhasil ketuk ganda @(" + Math.round(x) + "," + Math.round(y) + ").\n" + (tree != null ? tree : "")) : "Gagal ketuk ganda.";
        } catch (Throwable e) {
            return "Koordinat ketuk ganda tidak valid: " + args;
        }
    }

    private String execUiTypeIdx(String raw, boolean pressEnter) {
        String[] parts = raw.trim().split("\\s+", 2);
        if (parts.length < 2) return "Format: ui_type_idx <nomor> <teks>";
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        try {
            int idx = Integer.parseInt(parts[0].replace("#", "").trim());
            String clean = parts[1].trim();
            if (clean.startsWith("\"") && clean.endsWith("\"") && clean.length() >= 2) {
                clean = clean.substring(1, clean.length() - 1);
            }
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.typeText(clean, pressEnter, idx);
            if (ok) {
                try { Thread.sleep(pressEnter ? 680L : 280L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetik di #" + idx + (pressEnter ? " + Enter" : "") + ": " + clean + "\n" + (tree != null ? tree : "");
            }
            return "Gagal mengetik pada kolom #" + idx + ". Pastikan indeks mengarah ke [INPUT].";
        } catch (Throwable e) {
            return "Format: ui_type_idx <nomor> <teks>";
        }
    }

    private String execUiScroll(String dir) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String d = (dir == null || dir.trim().isEmpty()) ? "up" : dir.trim().toLowerCase(java.util.Locale.ROOT);
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.scrollNative(d);
        try { Thread.sleep(460L); } catch (InterruptedException ignored) {}
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return ok ? ("Berhasil scroll " + d + ".\n" + (tree != null ? tree : "")) : "Gagal scroll layar.";
    }

    private String execUiHideKeyboard() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        com.ilmi.termon.service.TermonAccessibilityService.hideKeyboard();
        try { Thread.sleep(360L); } catch (InterruptedException ignored) {}
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return "Keyboard disembunyikan.\n" + (tree != null ? tree : "");
    }

    private String execUiType(String text, boolean pressEnter) {
        if (text == null || text.isEmpty()) return "Teks ketikan kosong.";
        String clean = text;
        if (clean.startsWith("\"") && clean.endsWith("\"") && clean.length() >= 2) {
            clean = clean.substring(1, clean.length() - 1);
        }
        if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.typeText(clean, pressEnter);
            if (ok) {
                try { Thread.sleep(pressEnter ? 650L : 250L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetik" + (pressEnter ? " + Enter" : "") + ": " + clean + "\n" + (tree != null ? tree : "");
            }
            return "Tidak ada kolom input aktif di layar. Ketuk dulu kolom inputnya dengan ui_click_id atau ui_click_idx.";
        }
        if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            if (com.ilmi.termon.service.TermonAccessibilityService.isSensitiveSystemPackage(
                    com.ilmi.termon.service.TermonAccessibilityService.getActivePackage())) {
                return "Layar sistem sensitif diproteksi.";
            }
            String esc = clean.replace("\r", " ").replace("\n", " ").replace(" ", "%s").replace("'", "");
            com.ilmi.termon.security.SecurityToolkit.runRootCmd("input text '" + esc + "'");
            return "Berhasil mengetik via root.";
        }
        return ensureAccessibilityOrOpen();
    }

    private String execUiSwipe(String args) {
        String[] p = args.trim().split("\\s+");
        if (p.length == 1) {
            if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                boolean ok = com.ilmi.termon.service.TermonAccessibilityService.swipeDirection(p[0]);
                try { Thread.sleep(460L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return ok ? ("Berhasil geser layar ke " + p[0] + ".\n" + (tree != null ? tree : "")) : "Gagal menggeser layar.";
            }
            return ensureAccessibilityOrOpen();
        }
        if (p.length >= 4) {
            try {
                float x1 = Float.parseFloat(p[0]), y1 = Float.parseFloat(p[1]);
                float x2 = Float.parseFloat(p[2]), y2 = Float.parseFloat(p[3]);
                if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                    boolean ok = com.ilmi.termon.service.TermonAccessibilityService.swipe(x1, y1, x2, y2, 340L);
                    return ok ? "Berhasil geser layar." : "Gagal menggeser layar.";
                }
                if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
                    if (com.ilmi.termon.service.TermonAccessibilityService.isSensitiveSystemPackage(
                            com.ilmi.termon.service.TermonAccessibilityService.getActivePackage())) {
                        return "Layar sistem sensitif diproteksi.";
                    }
                    int[] p1 = scaleNormalizedCoords(x1, y1);
                    int[] p2 = scaleNormalizedCoords(x2, y2);
                    com.ilmi.termon.security.SecurityToolkit.runRootCmd("input swipe " + p1[0] + " " + p1[1] + " " + p2[0] + " " + p2[1] + " 320");
                    return "Berhasil geser layar via root.";
                }
                return ensureAccessibilityOrOpen();
            } catch (Throwable e) {
                return "Koordinat swipe tidak valid.";
            }
        }
        return "Format: ui_swipe <up|down|left|right> atau ui_swipe <x1> <y1> <x2> <y2>";
    }

    private String execUiNav(int action, String rootFallback, String label) {
        if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.performNav(action);
            try { Thread.sleep(480L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return ok ? ("Tombol " + label + " ditekan.\n" + (tree != null ? tree : "")) : ("Gagal menekan " + label + ".");
        }
        if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            com.ilmi.termon.security.SecurityToolkit.runRootCmd(rootFallback.startsWith("cmd ") ? rootFallback : ("input " + rootFallback));
            return "Tombol " + label + " ditekan via root.";
        }
        return ensureAccessibilityOrOpen();
    }

    private String execUiWait(String arg) {
        long ms = 1000L;
        try { ms = Math.max(200L, Math.min(4000L, Long.parseLong(arg.trim()))); } catch (Throwable ignored) {}
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
        return "Menunggu " + ms + "ms selesai.";
    }

    private String execOpenUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "URL kosong.";
        String u = rawUrl.trim().replace("\"", "");
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.os.Handler mh = new android.os.Handler(android.os.Looper.getMainLooper());
            mh.post(() -> {
                try { appContext.startActivity(i); } catch (Throwable ignored) {}
            });
            if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                for (int poll = 0; poll < 14; poll++) {
                    try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
                    if (!com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) {
                        try { Thread.sleep(800L); } catch (InterruptedException ignored) {}
                        break;
                    }
                }
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil membuka tautan: " + u + "\n" + (tree != null ? tree : "");
            }
            return "Berhasil membuka tautan: " + u;
        } catch (Throwable e) {
            return "Gagal membuka tautan: " + e.getMessage();
        }
    }

    private String execMediaCtrl(String action) {
        String a = action != null ? action.trim().toLowerCase(java.util.Locale.ROOT) : "";
        try {
            android.media.AudioManager am = (android.media.AudioManager) appContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return "AudioManager tidak tersedia.";
            if ("vol_up".equals(a)) {
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI);
                return "Volume media dinaikkan.";
            }
            if ("vol_down".equals(a)) {
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI);
                return "Volume media diturunkan.";
            }
            int key = android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            if ("play".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_PLAY;
            else if ("pause".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE;
            else if ("next".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_NEXT;
            else if ("prev".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, key, 0));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, key, 0));
            return "Kontrol media '" + a + "' dijalankan.";
        } catch (Throwable e) {
            return "Gagal kontrol media: " + e.getMessage();
        }
    }

    private String execClipboardSet(String text) {
        if (text == null || text.isEmpty()) return "Teks clipboard kosong.";
        try {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(() -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("termon", text));
            });
            return "Teks berhasil disalin ke clipboard HP.";
        } catch (Throwable e) {
            return "Gagal menyalin ke clipboard: " + e.getMessage();
        }
    }

    private String execUiClickId(String idArg) {
        if (idArg == null || idArg.isEmpty()) return "ID elemen kosong.";
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        if (com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) return "Aksi diblokir: layar masih di Termon.";
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.clickById(idArg.trim());
        if (ok) {
            try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return "Berhasil mengetuk ID '" + idArg + "'.\n" + (tree != null ? tree : "");
        }
        return "ID '" + idArg + "' tidak ditemukan di layar aktif.";
    }

    private String execUiClickIdx(String idxArg) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        if (com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) return "Aksi diblokir: layar masih di Termon.";
        try {
            int idx = Integer.parseInt(idxArg.replace("#", "").trim());
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.clickByIndex(idx);
            if (ok) {
                try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetuk #" + idx + ".\n" + (tree != null ? tree : "");
            }
            return "Indeks #" + idx + " tidak valid. Jalankan ui_tree dulu.";
        } catch (Throwable e) {
            return "Format: ui_click_idx <nomor>";
        }
    }

    private String execUiRepeat(String raw) {
        String[] parts = raw.trim().split("\\s+", 2);
        if (parts.length < 2) return "Format: ui_repeat <jumlah 1-6> <perintah_ui>";
        int times = 2;
        try { times = Math.max(1, Math.min(6, Integer.parseInt(parts[0]))); } catch (Throwable ignored) {}
        String sub = parts[1].trim();
        String verb = sub.split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (!"ui_tap".equals(verb) && !"ui_swipe".equals(verb) && !"ui_scroll".equals(verb)
            && !"ui_wait".equals(verb)) {
            return "[BLOCKED] ui_repeat hanya mengizinkan perintah UI dasar (ui_tap, ui_swipe, ui_scroll, ui_wait).";
        }
        String last = "";
        for (int i = 0; i < times; i++) {
            last = execute(sub);
            try { Thread.sleep(320L); } catch (InterruptedException ignored) {}
        }
        return "Selesai mengulang " + times + "x (" + sub + "). " + last;
    }

    private String execSkillLearn(String raw) {
        String[] parts = raw.split("\\|", 3);
        if (parts.length < 3) return "Format: skill_learn <nama_skill> | <judul_singkat> | <resep_langkah_berhasil>";
        String tag = parts[0].trim();
        String title = parts[1].trim();
        String inst = parts[2].trim();
        if (inst.length() > 1500) {
            return "[BLOCKED] Instruksi skill terlalu panjang (maks 1500 karakter).";
        }
        CustomSkillStore.SaveResult saveRes = CustomSkillStore.saveWithAudit(appContext, tag, title, inst, false);
        if (saveRes.scan.isBlocked()) {
            return "[BLOCKED] Skill ditolak oleh pemindai keamanan: " + saveRes.scan.toCompactSummary() + "\n" + saveRes.scan.toDetailedReport();
        }
        if (saveRes.needsWarningConfirmation) {
            return "[WARNING] Skill mengandung risiko (" + saveRes.scan.toCompactSummary() + "). Minta konfirmasi pengguna melalui menu Skill Custom (@).";
        }
        return "Skill baru '" + CustomSkillStore.normalizeTag(tag) + "' berhasil dipelajari dan disimpan untuk sesi berikutnya.";
    }

    private String execMemoryLearn(String raw) {
        String[] parts = raw.split("\\|", 2);
        if (parts.length < 2) return "Format: memory_learn <kunci> | <fakta_penting>";
        String key = parts[0].trim();
        String val = parts[1].trim();
        SkillSecurityScanner.ScanResult scan = SkillSecurityScanner.scan(key, val);
        if (scan.isBlocked() || scan.hasWarning()) {
            return "[BLOCKED] Fakta memori ditolak oleh pemindai keamanan: " + scan.toCompactSummary();
        }
        CortexMemory.rememberFact(key, val);
        return "Memori jangka panjang '" + key + "' berhasil diperbarui.";
    }

    private String execClipboardGet() {
        try {
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final String[] holder = {""};
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(() -> {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(appContext);
                        if (cs != null) holder[0] = cs.toString();
                    }
                } catch (Throwable ignored) {}
                latch.countDown();
            });
            latch.await(1000L, java.util.concurrent.TimeUnit.MILLISECONDS);
            return holder[0].isEmpty() ? "Clipboard dibatasi Android 10+ saat Termon di latar belakang. JANGAN salin ulang link! Langsung pindah ke aplikasi tujuan lalu jalankan ui_paste." : ("Isi clipboard: " + holder[0]);
        } catch (Throwable e) {
            return "Gagal membaca clipboard: " + e.getMessage();
        }
    }

    private String execTorch(String state) {
        boolean on = "on".equalsIgnoreCase(state) || "1".equals(state) || "nyala".equalsIgnoreCase(state) || "hidup".equalsIgnoreCase(state);
        try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
                return "Kontrol senter membutuhkan Android 6.0+.";
            }
            android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) appContext.getSystemService(android.content.Context.CAMERA_SERVICE);
            if (cm == null) return "CameraManager tidak tersedia.";
            String camId = null;
            for (String id : cm.getCameraIdList()) {
                android.hardware.camera2.CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean flash = cc.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && (facing == null || facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK)) {
                    camId = id;
                    break;
                }
            }
            if (camId == null) return "Lampu flash/senter tidak ditemukan pada perangkat ini.";
            cm.setTorchMode(camId, on);
            return on ? "Senter berhasil dinyalakan." : "Senter berhasil dimatikan.";
        } catch (Throwable e) {
            return "Gagal mengatur senter: " + e.getMessage();
        }
    }

    private String execVibrate(String arg) {
        long ms = 180L;
        try { ms = Math.max(40L, Math.min(2000L, Long.parseLong(arg.trim()))); } catch (Throwable ignored) {}
        try {
            android.os.Vibrator v = (android.os.Vibrator) appContext.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return "Perangkat tidak mendukung getar.";
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(ms);
            }
            return "Perangkat bergetar " + ms + "ms.";
        } catch (Throwable e) {
            return "Gagal menggetarkan perangkat: " + e.getMessage();
        }
    }

    private String execBatteryStatus() {
        try {
            android.content.Intent i = appContext.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return "Status baterai tidak tersedia.";
            int level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
            int status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            int tempTenth = i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0);
            float tempC = tempTenth / 10f;
            return String.format(java.util.Locale.US, "Baterai: %d%% | Status: %s | Suhu: %.1f C", pct, charging ? "Mengisi" : "Tidak mengisi", tempC);
        } catch (Throwable e) {
            return "Gagal membaca status baterai: " + e.getMessage();
        }
    }

    private String execLockScreen() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.lockScreen();
        return ok ? "Layar perangkat berhasil dikunci." : "Gagal mengunci layar (butuh Android 9+ dan Aksesibilitas aktif).";
    }

    private String execUiTypeSend(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String[] pipe = raw.split("\\|", 2);
        String left = pipe[0].trim();
        String sendTarget = pipe.length > 1 ? pipe[1].trim() : "";
        String[] parts = left.split("\\s+", 2);
        if (parts.length < 2) return "Format: ui_type_send <idx> <teks> [| <tombol_kirim>]";
        try {
            int idx = Integer.parseInt(parts[0].replace("#", "").trim());
            String text = parts[1].trim();
            if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                text = text.substring(1, text.length() - 1);
            }
            boolean typed = com.ilmi.termon.service.TermonAccessibilityService.typeText(text, sendTarget.isEmpty(), idx);
            if (!typed) return "Gagal mengetik pada #" + idx + ".";
            try { Thread.sleep(320L); } catch (InterruptedException ignored) {}
            boolean sent = false;
            if (!sendTarget.isEmpty()) {
                String lowT = sendTarget.toLowerCase(java.util.Locale.ROOT);
                if (lowT.contains("pesan suara") || lowT.contains("voice") || lowT.contains("mic")) {
                    sent = com.ilmi.termon.service.TermonAccessibilityService.clickSendButtonSafely();
                } else if (sendTarget.startsWith("#") || sendTarget.matches("\\d+")) {
                    int sIdx = Integer.parseInt(sendTarget.replace("#", "").trim());
                    sent = com.ilmi.termon.service.TermonAccessibilityService.clickByIndex(sIdx);
                } else {
                    sent = com.ilmi.termon.service.TermonAccessibilityService.clickByText(sendTarget);
                }
            } else {
                sent = com.ilmi.termon.service.TermonAccessibilityService.clickSendButtonSafely();
            }
            try { Thread.sleep(480L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return "Combo ketik" + (sent ? " + kirim" : "") + " selesai.\n" + (tree != null ? tree : "");
        } catch (Throwable e) {
            return "Format: ui_type_send <idx> <teks> [| <tombol_kirim>]";
        }
    }

    private String execUiWaitFor(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "Format: ui_wait_for <teks> [detik]";
        int timeoutSec = 20;
        String query = trimmed;
        String[] toks = trimmed.split("\\s+");
        if (toks.length >= 2 && toks[toks.length - 1].matches("\\d+")) {
            try {
                timeoutSec = Integer.parseInt(toks[toks.length - 1]);
                query = trimmed.substring(0, trimmed.lastIndexOf(toks[toks.length - 1])).trim();
            } catch (Throwable ignored) {}
        }
        query = query.replace("\"", "").trim();
        boolean found = com.ilmi.termon.service.TermonAccessibilityService.waitForText(query, timeoutSec);
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return (found ? ("Teks '" + query + "' muncul di layar.") : ("Waktu tunggu habis (" + timeoutSec + " dtk), '" + query + "' belum muncul."))
            + "\n" + (tree != null ? tree : "");
    }

    private String execUiScrollTo(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String q = raw.replace("\"", "").trim();
        if (q.isEmpty()) return "Format: ui_scroll_to <teks>";
        boolean found = com.ilmi.termon.service.TermonAccessibilityService.scrollToText(q, 6);
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(true);
        return (found ? ("Elemen '" + q + "' ditemukan setelah scroll.") : ("Elemen '" + q + "' tidak ditemukan setelah scroll."))
            + "\n" + (tree != null ? tree : "");
    }

    private String execAlarmSet(String raw) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})[:.](\\d{2})").matcher(raw);
            if (!m.find()) return "Format: alarm_set <HH:MM> [label]";
            int hour = Integer.parseInt(m.group(1));
            int min = Integer.parseInt(m.group(2));
            String label = raw.substring(m.end()).trim();
            android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
            i.putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour);
            i.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, min);
            i.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
            if (!label.isEmpty()) i.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(i);
            return String.format(java.util.Locale.US, "Alarm dipasang pukul %02d:%02d%s (0 token).", hour, min, label.isEmpty() ? "" : (" (" + label + ")"));
        } catch (Throwable e) {
            return "Gagal memasang alarm: " + e.getMessage();
        }
    }

    private String execTimerSet(String raw) {
        try {
            String[] p = raw.trim().split("\\s+", 2);
            int secs = Integer.parseInt(p[0].trim());
            String label = p.length > 1 ? p[1].trim() : "Termon Timer";
            android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_TIMER);
            i.putExtra(android.provider.AlarmClock.EXTRA_LENGTH, Math.max(5, secs));
            i.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(i);
            return "Timer " + secs + " detik dimulai (0 token).";
        } catch (Throwable e) {
            return "Gagal memasang timer: " + e.getMessage();
        }
    }

    private String execMapsNav(String dest) {
        if (dest == null || dest.trim().isEmpty()) return "Tujuan peta kosong.";
        try {
            String q = java.net.URLEncoder.encode(dest.trim(), "UTF-8");
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + q));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(i);
            return "Membuka Google Maps untuk '" + dest.trim() + "' (0 token).";
        } catch (Throwable e) {
            return "Gagal membuka Maps: " + e.getMessage();
        }
    }

    private String execSettingsOpen(String target) {
        String t = target != null ? target.trim().toLowerCase(java.util.Locale.ROOT) : "";
        String action = android.provider.Settings.ACTION_SETTINGS;
        if (t.contains("wifi")) action = android.provider.Settings.ACTION_WIFI_SETTINGS;
        else if (t.contains("blue")) action = android.provider.Settings.ACTION_BLUETOOTH_SETTINGS;
        else if (t.contains("display") || t.contains("layar")) action = android.provider.Settings.ACTION_DISPLAY_SETTINGS;
        else if (t.contains("baterai") || t.contains("battery")) {
            com.ilmi.termon.service.TermonAccessibilityService.openBatteryUnrestrictedSettings(appContext);
            return "Membuka pengaturan baterai (0 token).";
        }
        try {
            android.content.Intent i = new android.content.Intent(action);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(i);
            return "Membuka pengaturan " + (t.isEmpty() ? "sistem" : t) + " (0 token).";
        } catch (Throwable e) {
            return "Gagal membuka pengaturan: " + e.getMessage();
        }
    }

    private String execUiPaste() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.pasteFromClipboard();
        try { Thread.sleep(360L); } catch (InterruptedException ignored) {}
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return (ok ? "Berhasil menempel (paste) dari clipboard ke kolom aktif." : "Gagal paste. Ketuk dulu kolom input [I] dengan ui_click_idx lalu jalankan ui_paste.")
            + "\n" + (tree != null ? tree : "");
    }

    private String execUiDrag(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String[] p = raw.trim().split("\\s+");
        if (p.length < 4) return "Format: ui_drag <nx1> <ny1> <nx2> <ny2> [ms]";
        try {
            float x1 = Float.parseFloat(p[0]), y1 = Float.parseFloat(p[1]);
            float x2 = Float.parseFloat(p[2]), y2 = Float.parseFloat(p[3]);
            long ms = p.length >= 5 ? Long.parseLong(p[4]) : 550L;
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.dragNormalized(x1, y1, x2, y2, ms);
            try { Thread.sleep(400L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return (ok ? "Berhasil menggeser (drag) smooth." : "Gagal drag.") + "\n" + (tree != null ? tree : "");
        } catch (Throwable e) {
            return "Koordinat drag tidak valid.";
        }
    }

    private String execAskHuman(String reason) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.pauseForHumanTakeover(reason);
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(true);
        return (ok ? "Pengguna sudah menekan Lanjut." : "Waktu tunggu interaksi pengguna habis.") + "\n" + (tree != null ? tree : "");
    }

    private String execVolSet(String raw) {
        String[] p = raw.trim().split("\\s+");
        if (p.length < 2) return "Format: vol_set <media|ring|alarm|notif> <0-100>";
        try {
            android.media.AudioManager am = (android.media.AudioManager) appContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return "AudioManager tidak tersedia.";
            String t = p[0].toLowerCase(java.util.Locale.ROOT);
            int stream = android.media.AudioManager.STREAM_MUSIC;
            if (t.startsWith("ring") || t.startsWith("der")) stream = android.media.AudioManager.STREAM_RING;
            else if (t.startsWith("alarm")) stream = android.media.AudioManager.STREAM_ALARM;
            else if (t.startsWith("notif")) stream = android.media.AudioManager.STREAM_NOTIFICATION;
            int pct = Math.max(0, Math.min(100, Integer.parseInt(p[1].replace("%", ""))));
            int max = am.getStreamMaxVolume(stream);
            int idx = Math.round(max * pct / 100f);
            am.setStreamVolume(stream, idx, android.media.AudioManager.FLAG_SHOW_UI);
            return "Volume " + t + " diatur ke " + pct + "%.";
        } catch (Throwable e) {
            return "Gagal mengatur volume: " + e.getMessage();
        }
    }

    private String execRingerMode(String mode) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) appContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return "AudioManager tidak tersedia.";
            String m = mode.trim().toLowerCase(java.util.Locale.ROOT);
            if (m.contains("vib") || m.contains("getar")) {
                am.setRingerMode(android.media.AudioManager.RINGER_MODE_VIBRATE);
                return "Mode suara diubah ke Getar.";
            }
            if (m.contains("sil") || m.contains("hening") || m.contains("bisu")) {
                am.setRingerMode(android.media.AudioManager.RINGER_MODE_SILENT);
                return "Mode suara diubah ke Hening.";
            }
            am.setRingerMode(android.media.AudioManager.RINGER_MODE_NORMAL);
            return "Mode suara diubah ke Normal.";
        } catch (Throwable e) {
            return "Gagal ubah mode suara (mungkin butuh izin DND): " + e.getMessage();
        }
    }

    private String execDnd(String state) {
        try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) return "DND butuh Android 6+.";
            android.app.NotificationManager nm = (android.app.NotificationManager) appContext.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            if (nm == null) return "NotificationManager tidak tersedia.";
            if ("status".equalsIgnoreCase(state)) {
                int f = nm.getCurrentInterruptionFilter();
                return "Status DND: " + (f == android.app.NotificationManager.INTERRUPTION_FILTER_ALL ? "Nonaktif" : "Aktif");
            }
            if (!nm.isNotificationPolicyAccessGranted()) {
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(i);
                return "Izin Akses Jangan Ganggu belum aktif — halaman pengaturannya sudah dibuka.";
            }
            boolean on = "on".equalsIgnoreCase(state) || "aktif".equalsIgnoreCase(state);
            nm.setInterruptionFilter(on ? android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY : android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
            return on ? "Mode Jangan Ganggu (DND) diaktifkan." : "Mode Jangan Ganggu (DND) dimatikan.";
        } catch (Throwable e) {
            return "Gagal mengatur DND: " + e.getMessage();
        }
    }

    private String execBrightnessSet(String raw) {
        try {
            int pct = Math.max(5, Math.min(100, Integer.parseInt(raw.replace("%", "").trim())));
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && !android.provider.Settings.System.canWrite(appContext)) {
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    android.net.Uri.parse("package:" + appContext.getPackageName()));
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(i);
                return "Izin Ubah Setelan Sistem belum aktif — halaman izin sudah dibuka.";
            }
            android.provider.Settings.System.putInt(appContext.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            int val = Math.round(pct * 255f / 100f);
            android.provider.Settings.System.putInt(appContext.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS, val);
            return "Kecerahan layar diatur ke " + pct + "%.";
        } catch (Throwable e) {
            return "Gagal mengatur kecerahan: " + e.getMessage();
        }
    }

    private String execDeviceStatus() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) appContext.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            String ramInfo = "";
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long availMb = mi.availMem / (1024L * 1024L);
                long totalMb = mi.totalMem / (1024L * 1024L);
                ramInfo = "RAM bebas: " + availMb + "/" + totalMb + " MB" + (mi.lowMemory ? " (KRITIS)" : "");
            }
            String batt = execBatteryStatus();
            return ramInfo + " | " + batt;
        } catch (Throwable e) {
            return "Gagal membaca status perangkat: " + e.getMessage();
        }
    }

    private String execNotifList(String filter) {
        if (!com.ilmi.termon.service.TermonNotificationListener.isReady()) {
            com.ilmi.termon.service.TermonNotificationListener.openNotificationSettings(appContext);
            return "Izin Akses Notifikasi Termon belum aktif — halaman pengaturannya sudah dibuka.";
        }
        return com.ilmi.termon.service.TermonNotificationListener.listNotifications(filter);
    }

    private String execNotifReply(String raw) {
        if (!com.ilmi.termon.service.TermonNotificationListener.isReady()) {
            com.ilmi.termon.service.TermonNotificationListener.openNotificationSettings(appContext);
            return "Izin Akses Notifikasi Termon belum aktif — halaman pengaturannya sudah dibuka.";
        }
        String[] p = raw.split("\\|", 2);
        if (p.length < 2) return "Format: notif_reply <nama_pengirim_atau_app> | <pesan>";
        return com.ilmi.termon.service.TermonNotificationListener.replyToNotification(appContext, p[0].trim(), p[1].trim());
    }

    private String extractYoutubeVideoId(String input) {
        if (input == null) return "";
        String s = input.trim();
        Matcher m1 = Pattern.compile("(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{11})").matcher(s);
        if (m1.find()) return m1.group(1);
        if (s.matches("^[A-Za-z0-9_-]{11}$")) return s;
        return "";
    }

    private String execYtTranscript(String queryOrUrl) {
        if (queryOrUrl == null || queryOrUrl.trim().isEmpty()) return "Format: yt_transcript <url_atau_judul_youtube>";
        try {
            String videoId = extractYoutubeVideoId(queryOrUrl);
            if (videoId.isEmpty()) {
                String q = URLEncoder.encode(queryOrUrl.trim(), "UTF-8");
                HttpURLConnection sConn = (HttpURLConnection) new URL("https://www.youtube.com/results?search_query=" + q).openConnection();
                sConn.setInstanceFollowRedirects(false);
                String html;
                try {
                    sConn.setConnectTimeout(10000);
                    sConn.setReadTimeout(12000);
                    sConn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
                    html = readLimitedText(sConn.getInputStream(), 220000);
                } finally {
                    sConn.disconnect();
                }
                Matcher vm = Pattern.compile("\"videoId\":\"([A-Za-z0-9_-]{11})\"").matcher(html);
                if (vm.find()) videoId = vm.group(1);
            }
            if (videoId.isEmpty()) return "Video YouTube tidak ditemukan untuk: " + queryOrUrl;

            JSONObject body = new JSONObject();
            JSONObject client = new JSONObject();
            client.put("clientName", "ANDROID");
            client.put("clientVersion", "19.09.37");
            client.put("androidSdkVersion", 30);
            client.put("hl", "id");
            client.put("gl", "ID");
            JSONObject ctxObj = new JSONObject();
            ctxObj.put("client", client);
            body.put("context", ctxObj);
            body.put("videoId", videoId);

            HttpURLConnection conn = (HttpURLConnection) new URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection();
            conn.setInstanceFollowRedirects(false);
            String resp;
            try {
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("User-Agent", "com.google.android.youtube/19.09.37 (Linux; U; Android 11) gzip");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                resp = readLimitedText(conn.getInputStream(), 350000);
            } finally {
                conn.disconnect();
            }

            JSONObject root = new JSONObject(resp);
            JSONObject vd = root.optJSONObject("videoDetails");
            String title = vd != null ? vd.optString("title", "") : "";
            String author = vd != null ? vd.optString("author", "") : "";
            String desc = vd != null ? vd.optString("shortDescription", "") : "";
            String lengthSec = vd != null ? vd.optString("lengthSeconds", "") : "";

            String captionUrl = "";
            String captionLang = "";
            JSONObject captions = root.optJSONObject("captions");
            if (captions != null) {
                JSONObject renderer = captions.optJSONObject("playerCaptionsTracklistRenderer");
                JSONArray tracks = renderer != null ? renderer.optJSONArray("captionTracks") : null;
                if (tracks != null && tracks.length() > 0) {
                    JSONObject picked = null;
                    for (int i = 0; i < tracks.length(); i++) {
                        JSONObject tr = tracks.optJSONObject(i);
                        if (tr == null) continue;
                        String lc = tr.optString("languageCode", "");
                        if (lc.startsWith("id")) { picked = tr; break; }
                        if (picked == null && lc.startsWith("en")) picked = tr;
                    }
                    if (picked == null) picked = tracks.optJSONObject(0);
                    if (picked != null) {
                        captionUrl = picked.optString("baseUrl", "");
                        captionLang = picked.optString("languageCode", "");
                    }
                }
            }

            StringBuilder out = new StringBuilder();
            out.append("YouTube: ").append(title.isEmpty() ? videoId : title).append('\n');
            if (!author.isEmpty()) out.append("Channel: ").append(author);
            if (!lengthSec.isEmpty()) out.append(" · Durasi: ").append(lengthSec).append(" dtk");
            out.append("\nURL: https://youtu.be/").append(videoId).append('\n');

            if (!captionUrl.isEmpty()) {
                URL capCur = new URL(captionUrl);
                HttpURLConnection cConn = null;
                String xml = "";
                try {
                    int capCode = 0;
                    for (int hop = 0; hop < 3; hop++) {
                        if (cConn != null) cConn.disconnect();
                        cConn = openPinnedConnection(capCur, 10000, 12000);
                        capCode = cConn.getResponseCode();
                        if (capCode == 301 || capCode == 302 || capCode == 303 || capCode == 307 || capCode == 308) {
                            String loc = cConn.getHeaderField("Location");
                            if (loc == null || loc.trim().isEmpty()) break;
                            capCur = new URL(capCur, loc.trim());
                            continue;
                        }
                        break;
                    }
                    if (cConn != null && capCode >= 200 && capCode < 300) {
                        xml = readLimitedText(cConn.getInputStream(), 250000);
                    }
                } catch (SecurityException se) {
                    return "[BLOCKED] URL caption lokal/privat tidak diizinkan.";
                } finally {
                    if (cConn != null) cConn.disconnect();
                }
                Matcher tm = Pattern.compile("<text[^>]*>(.*?)</text>", Pattern.DOTALL).matcher(xml);
                StringBuilder trText = new StringBuilder();
                while (tm.find() && trText.length() < 16000) {
                    String seg = tm.group(1)
                        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                        .replace("&lt;", "<").replace("&gt;", ">").replaceAll("<[^>]+>", " ")
                        .replaceAll("\\s+", " ").trim();
                    if (!seg.isEmpty()) trText.append(seg).append(' ');
                }
                if (trText.length() > 0) {
                    out.append("\n[Transkrip (").append(captionLang).append(")]:\n").append(trText.toString().trim()).append('\n');
                }
            } else {
                out.append("\n[Catatan: Video ini tidak menyediakan subtitle/transkrip otomatis]\n");
            }
            if (!desc.isEmpty()) {
                String cleanDesc = desc.length() > 1400 ? desc.substring(0, 1400) + "..." : desc;
                out.append("\n[Deskripsi]:\n").append(cleanDesc);
            }
            return out.toString().trim();
        } catch (Exception e) {
            return "[yt_transcript error] " + e.getMessage();
        }
    }

    private String execWebRead(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "Format: web_read <url>";
        String target = rawUrl.trim();
        if (!target.startsWith("http://") && !target.startsWith("https://")) target = "https://" + target;
        HttpURLConnection conn = null;
        try {
            URL cur = new URL(target);
            int code = 0;
            for (int hop = 0; hop < 4; hop++) {
                if (conn != null) conn.disconnect();
                try {
                    conn = openPinnedConnection(cur, 10000, 14000);
                } catch (SecurityException se) {
                    return "[BLOCKED] URL lokal/privat tidak diizinkan.";
                }
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
                code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) break;
                    cur = new URL(cur, loc.trim());
                } else {
                    break;
                }
            }
            if (code < 200 || code >= 300) return "Gagal membaca halaman (HTTP " + code + ")";
            String html = readLimitedText(conn.getInputStream(), 260000);
            String title = "";
            Matcher tm = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
            if (tm.find()) title = tm.group(1).replaceAll("\\s+", " ").trim();
            String cleaned = html
                .replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                .replaceAll("(?is)<nav[^>]*>.*?</nav>", " ")
                .replaceAll("(?is)<footer[^>]*>.*?</footer>", " ")
                .replaceAll("(?is)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>", "\n")
                .replaceAll("<[^>]+>", " ")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
            if (cleaned.length() > 16000) cleaned = cleaned.substring(0, 16000) + "\n...[dipotong di 16KB]";
            return (title.isEmpty() ? "" : ("Judul: " + title + "\n")) + "URL: " + target + "\n\n" + cleaned;
        } catch (Exception e) {
            return "[web_read error] " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String execSkillInstall(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "Format: skill_install <url_markdown_skill>";
        String url = rawUrl.trim();
        if (url.matches(".*\\s.*")) return "[BLOCKED] URL skill tidak boleh mengandung spasi.";
        if (!url.startsWith("https://")) return "[BLOCKED] skill_install hanya mendukung URL HTTPS.";
        if (url.contains("github.com/") && url.contains("/blob/")) {
            url = url.replace("github.com/", "raw.githubusercontent.com/").replace("/blob/", "/");
        }
        try {
            URL parsed = new URL(url);
            String host = parsed.getHost() != null ? parsed.getHost().toLowerCase(java.util.Locale.ROOT) : "";
            if (!"raw.githubusercontent.com".equals(host) && !"gist.githubusercontent.com".equals(host)) {
                return "[BLOCKED] skill_install hanya mengizinkan sumber terpercaya (raw.githubusercontent.com / gist.githubusercontent.com).";
            }
            if (!isPublicUrl(parsed)) return "[BLOCKED] URL lokal/privat tidak diizinkan.";
        } catch (Exception e) {
            return "[BLOCKED] URL skill tidak valid.";
        }
        String slug = url.substring(url.lastIndexOf('/') + 1).replaceAll("[^a-zA-Z0-9._-]", "_");
        if (slug.isEmpty() || !slug.endsWith(".md")) slug = "skill_" + (System.currentTimeMillis() % 100000) + ".md";
        String tmpSlug = ".tmp_" + System.currentTimeMillis() + "_" + slug;
        Set<String> skillAllowedHosts = new HashSet<>(Arrays.asList("raw.githubusercontent.com", "gist.githubusercontent.com"));
        String res = downloadFileInternal(url, "skills/" + tmpSlug, true, skillAllowedHosts, 65536L);
        File skillsDir = new File(getRootSandboxDir(), "skills");
        File tmpFile = new File(skillsDir, tmpSlug);
        File finalFile = new File(skillsDir, slug);
        try {
            if (res != null && res.startsWith("Unduhan dipotong")) {
                tmpFile.delete();
                return "[BLOCKED] Ukuran file skill melebihi batas maksimum 64 KB.";
            }
            if (!tmpFile.exists()) return "[BLOCKED] Gagal mengunduh skill: " + res;
            String body = readFileText(tmpFile, 128 * 1024);
            SkillSecurityScanner.ScanResult scan = SkillSecurityScanner.scan(slug, body);
            if (scan.isBlocked() || scan.hasWarning()) {
                tmpFile.delete();
                return "[BLOCKED] Skill ditolak oleh pemindai keamanan (memerlukan tinjauan dan konfirmasi manual pengguna): " + scan.toCompactSummary() + "\n" + scan.toDetailedReport();
            }
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.delete();
                return "[BLOCKED] Gagal memindahkan skill terverifikasi.";
            }
            skillLibrary.reload();
            return "Skill dipasang ke skills/" + slug + " - " + res;
        } catch (Throwable t) {
            tmpFile.delete();
            return "[BLOCKED] Gagal memindai keamanan skill: " + t.getMessage();
        }
    }

    private String execScheduleAdd(String args) {
        String[] parts = args.split("\\|", 3);
        if (parts.length < 2) return "Format: schedule_add <menit> | <judul> | <pesan>";
        int mins;
        try { mins = Math.max(1, Math.min(1440, Integer.parseInt(parts[0].trim()))); } catch (Exception e) { return "Menit tidak valid (1-1440)."; }
        String title = parts[1].trim();
        String body = parts.length >= 3 ? parts[2].trim() : title;
        long triggerAt = System.currentTimeMillis() + (mins * 60L * 1000L);
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
            android.content.Intent i = new android.content.Intent(appContext, com.ilmi.termon.service.TermonReminderReceiver.class);
            i.putExtra(com.ilmi.termon.service.TermonReminderReceiver.EXTRA_TITLE, title);
            i.putExtra(com.ilmi.termon.service.TermonReminderReceiver.EXTRA_BODY, body);
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            int reqCode = (int) (System.currentTimeMillis() & 0x7fffffff);
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(appContext, reqCode, i, flags);
            if (am != null) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi);
                } else {
                    am.set(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi);
                }
                return "Pengingat sistem (AlarmManager) dijadwalkan dalam " + mins + " menit: '" + title + "'.";
            }
        } catch (Throwable ignored) {}
        return "Gagal menjadwalkan pengingat sistem.";
    }

    private String execInspectZip(String nameOrPath) {
        if (nameOrPath == null || nameOrPath.trim().isEmpty()) return "Format: inspect_zip <nama_file.zip>";
        String clean = unquote(nameOrPath).replace("\\", "/").trim();
        File target = null;
        try {
            target = resolveSafePath(clean);
        } catch (Exception e) {
            return "[BLOCKED] Path arsip tidak valid atau keluar dari sandbox.";
        }
        if (!target.exists() || !target.isFile()) {
            return "Arsip tidak ditemukan di sandbox: " + clean;
        }
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(target)) {
            StringBuilder sb = new StringBuilder();
            sb.append("Arsip: ").append(target.getName()).append(" (").append(target.length() / 1024).append(" KB)\n");
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            int total = 0;
            int shown = 0;
            StringBuilder metaText = new StringBuilder();
            while (en.hasMoreElements()) {
                if (total >= 2000) {
                    sb.append("... (dibatasi 2000 entri)\n");
                    break;
                }
                ZipEntry ze = en.nextElement();
                total++;
                String ename = ze.getName();
                String elow = ename.toLowerCase(java.util.Locale.ROOT);
                boolean isImportant = elow.endsWith(".img") || elow.contains("image") || elow.contains("dtb")
                    || elow.endsWith("anykernel.sh") || elow.endsWith("module.prop") || elow.endsWith("updater-script");
                if (shown < 100 && (shown < 45 || isImportant)) {
                    sb.append("- ").append(ename).append(" (").append(ze.getSize() / 1024).append(" KB)\n");
                    shown++;
                }
                if (metaText.length() < 16000 && (elow.endsWith("anykernel.sh") || elow.endsWith("module.prop")) && ze.getSize() > 0 && ze.getSize() < 16384) {
                    try (InputStream is = zf.getInputStream(ze)) {
                        String chunk = readLimitedText(is, 2000);
                        int rem = 16000 - metaText.length();
                        if (rem > 0) {
                            String entryBlock = "\n[" + ename + "]\n" + chunk + "\n";
                            if (entryBlock.length() > rem) entryBlock = entryBlock.substring(0, rem);
                            metaText.append(entryBlock);
                        }
                    } catch (Exception ignored) {}
                }
            }
            sb.append("Total entri: ").append(total);
            if (metaText.length() > 0) sb.append(metaText);
            return sb.toString().trim();
        } catch (Exception e) {
            return "[inspect_zip error] " + e.getMessage();
        }
    }

    private String execRootDiag() {
        if (!com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            return "Root tidak terdeteksi (perangkat non-root). Gunakan device_status untuk diagnosa standar.";
        }
        String script = "echo '=== SLOT & KERNEL ==='; getprop ro.boot.slot_suffix; uname -r; "
            + "echo '=== THERMAL (top 8) ==='; for z in /sys/class/thermal/thermal_zone*; do "
            + "t=$(cat $z/type 2>/dev/null); v=$(cat $z/temp 2>/dev/null); [ -n \"$v\" ] && echo \"$t: $v\"; done | head -n 8; "
            + "echo '=== CPU GOV ==='; cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null; "
            + "echo '=== MODULES ==='; ls /data/adb/modules 2>/dev/null | head -n 20; "
            + "echo '=== LOGCAT ERROR (15) ==='; logcat -d -t 15 *:E 2>/dev/null | tail -n 15";
        return runRootShell(script);
    }

    private String execRootReviveA11y() {
        if (!com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            return "Root tidak terdeteksi. Aktifkan Aksesibilitas Termon secara manual di Pengaturan Android.";
        }
        String svc = "com.ilmi.termon/com.ilmi.termon.service.TermonAccessibilityService";
        String cmd = "cur=$(settings get secure enabled_accessibility_services); "
            + "case \"$cur\" in *\"" + svc + "\"*) ;; ''|null) settings put secure enabled_accessibility_services \"" + svc + "\" ;; "
            + "*) settings put secure enabled_accessibility_services \"$cur:" + svc + "\" ;; esac; "
            + "settings put secure accessibility_enabled 1; "
            + "dumpsys deviceidle whitelist +com.ilmi.termon; "
            + "echo 'Aksesibilitas & whitelist baterai Termon berhasil dipulihkan via root.'";
        return runRootShell(cmd);
    }

    private String outlineCodeFile(String rawArg) {
        if (rawArg == null || rawArg.trim().isEmpty()) return "Format: outline <nama_file>";
        try {
            File f = resolveSafePath(unquote(rawArg));
            if (CodebaseIntelligence.isSensitivePath(f.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(rawArg)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
            }
            if (!f.exists() || !f.isFile()) return "File tidak ditemukan di sesi ini: " + unquote(rawArg);
            Pattern symPat = Pattern.compile(
                "^\\s*(?:export\\s+)?(?:async\\s+)?(?:function\\s+[A-Za-z0-9_$]+|class\\s+[A-Za-z0-9_$]+|(?:const|let|var)\\s+[A-Za-z0-9_$]+\\s*=\\s*(?:async\\s*)?(?:\\(|function)|(?:public|private|protected)\\s+(?:static\\s+)?[A-Za-z0-9_<>\\[\\]]+\\s+[A-Za-z0-9_$]+\\s*\\(|def\\s+[A-Za-z0-9_]+\\s*\\(|case\\s+['\"`][^'\"`]{1,40}['\"`]\\s*:)"
            );
            StringBuilder sb = new StringBuilder();
            int totalLines = 0;
            int found = 0;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    totalLines++;
                    if (found < 120 && line.length() <= 240 && symPat.matcher(line).find()) {
                        String clean = line.trim();
                        if (clean.length() > 95) clean = clean.substring(0, 95) + "...";
                        sb.append("L").append(totalLines).append(": ").append(clean).append('\n');
                        found++;
                    }
                }
            }
            String header = "=== OUTLINE " + f.getName() + " (" + totalLines + " baris, " + (f.length() / 1024) + " KB | " + found + " simbol) ===\n";
            if (found == 0) return header + "(Tidak ada simbol fungsi/kelas standar; gunakan grep <kata> " + f.getName() + ")";
            return CodebaseIntelligence.redactSecrets((header + sb.toString()).trim());
        } catch (Exception e) {
            return "[outline error] " + e.getMessage();
        }
    }

    private String execWebScreenshot(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "Format: web_screenshot <url>";
        String target = unquote(rawUrl).trim();
        if (!target.startsWith("http://") && !target.startsWith("https://")) target = "https://" + target;
        try {
            if (!isPublicUrl(new URL(target))) return "[BLOCKED] URL lokal/privat tidak diizinkan.";
            String enc = URLEncoder.encode(target, "UTF-8");
            String[] providers = {
                "https://api.microlink.io/?url=" + enc + "&screenshot=true&meta=false&embed=screenshot.url",
                "https://image.thum.io/get/width/1280/crop/800/noanimate/" + target,
                "https://s.wordpress.com/mshots/v1/" + enc + "?w=1280&h=800"
            };
            String[] names = {"Microlink", "Thum.io", "WordPress mShots"};
            for (int i = 0; i < providers.length; i++) {
                HttpURLConnection conn = null;
                try {
                    URL curUrl = new URL(providers[i]);
                    int code = -1;
                    for (int hop = 0; hop < 4; hop++) {
                        if (conn != null) conn.disconnect();
                        try {
                            conn = openPinnedConnection(curUrl, 12000, 22000);
                        } catch (SecurityException se) {
                            code = -1;
                            break;
                        }
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36");
                        code = conn.getResponseCode();
                        if (code >= 300 && code < 400) {
                            String loc = conn.getHeaderField("Location");
                            if (loc == null || loc.trim().isEmpty()) {
                                code = -1;
                                break;
                            }
                            curUrl = new URL(curUrl, loc.trim());
                            continue;
                        }
                        break;
                    }
                    String ct = (conn != null && conn.getContentType() != null) ? conn.getContentType().toLowerCase(java.util.Locale.ROOT) : "";
                    if (conn != null && code >= 200 && code < 300 && (ct.startsWith("image/") || ct.contains("octet-stream"))) {
                        String ext = ct.contains("jpeg") || ct.contains("jpg") ? ".jpg" : ".png";
                        String fname = "webshot_" + (System.currentTimeMillis() % 1000000L) + ext;
                        File outFile = new File(getSandboxDir(), fname);
                        final long maxShotBytes = 5L * 1024L * 1024L;
                        long total = 0;
                        boolean exceeded = false;
                        try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(outFile)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = is.read(buf)) != -1) {
                                if (total + n > maxShotBytes) {
                                    exceeded = true;
                                    break;
                                }
                                fos.write(buf, 0, n);
                                total += n;
                            }
                        }
                        if (!exceeded && total >= 8192L) {
                            return "WEBSHOT_OK:" + fname + " | Screenshot " + target + " berhasil diambil via " + names[i] + " (" + (total / 1024L) + " KB).";
                        }
                        try { outFile.delete(); } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
            return "Gagal mengambil screenshot web dari Microlink, Thum.io, maupun WordPress mShots untuk: " + target;
        } catch (Exception e) {
            return "[web_screenshot error] " + e.getMessage();
        }
    }
}
