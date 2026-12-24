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
    private final SandboxWebTools webTools = new SandboxWebTools(this);
    private final SandboxCodeAnalyzer codeAnalyzer = new SandboxCodeAnalyzer(this);
    private final SandboxSearchAndGit searchAndGit = new SandboxSearchAndGit(this);
    private final SandboxDeviceActions deviceActions = new SandboxDeviceActions(this);
    static final int MAX_OUTPUT_BYTES = 65536;
    static final long MAX_DOWNLOAD_BYTES = 100L * 1024L * 1024L;
    static final long MAX_UNZIP_BYTES = 150L * 1024L * 1024L;
    static final int MAX_ZIP_FILES = 1500;
    static final int MAX_OUTLINE_ENTRIES = 4000;
    static final long TIMEOUT_SECONDS = 20L;

    static final Pattern GH_REPO_PATTERN = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");
    static final Pattern GH_PATH_PATTERN = Pattern.compile("^[A-Za-z0-9._/-]{1,256}$");

    static boolean isValidGhTarget(String repo, String path) {
        if (repo == null || path == null) return false;
        if (!GH_REPO_PATTERN.matcher(repo).matches()) return false;
        if (!GH_PATH_PATTERN.matcher(path).matches()) return false;
        return !path.startsWith("/") && !path.contains("..") && !path.contains("//");
    }

    static final Set<String> ALLOWED_COMMANDS = new HashSet<>(Arrays.asList(
        "cd", "ls", "pwd", "cat", "head", "tail", "find", "wc",
        "sort", "uniq", "diff", "cut", "tr", "stat",
        "md5sum", "sha256sum", "base64", "echo", "printf", "mkdir",
        "touch", "cp", "mv", "rm", "date", "uname", "which", "basename",
        "dirname", "seq", "expr", "test", "true", "false",
        "tree", "nl", "fold", "file", "du",
        "strings", "rev", "paste", "comm", "expand", "unexpand"
    ));

    static final String[] BLOCKED_PATTERNS = {
        "su ", "su\t", "/su", "sudo", "magisk", "mount", "umount",
        "reboot", "poweroff", "shutdown", "dd ", "mkfs", "insmod", "rmmod",
        "setenforce", "setprop", "pm ", "am ", "iptables", "ip ",
        "/system", "/vendor", "/sys/", "/proc/", "/dev/", "/data/",
        "/sdcard", "/storage", ".."
    };

    static final String PREF_SANDBOX = "termon_sandbox_state";
    static final String KEY_ACTIVE_SESSION = "active_session_id";
    static volatile String activeSessionId = "default";
    final String boundSessionId;
    final Context appContext;
    final File sandboxDir;
    final AISkillLibrary skillLibrary;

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

    static void deleteRecursive(File f) {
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
        String safeId = rawId != null ? rawId.replaceAll("[^a-zA-Z0-9_-]", "_") : "default";
        if (safeId.isEmpty()) safeId = "default";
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

    void recordSessionChange(String action, String target) {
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

    void walkFileTree(File dir, String prefix, StringBuilder sb, int[] count, int depth) {
        if (dir == null || !dir.exists() || depth > 12 || count[0] >= 120) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            if (f == null || count[0] >= 120) break;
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

    void collectActiveFiles(File dir, String prefix, StringBuilder sb, int[] shown, int depth) {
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

    String unquote(String arg) {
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

    File findNestedFileByName(File dir, String targetName, int depth) {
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

    File resolveSafePath(String relPath) throws Exception {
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

    File findNestedFileBySuffix(File dir, String rootPath, String relSuffix, int depth) {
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

    boolean isInsideSandbox(File f) throws java.io.IOException {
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
        if (!cmd.equals(rawTrim)) {
            SentinelPolicy.Decision postInject = SafetyGuard.getInstance().validateCommand(cmd);
            if (!postInject.allowed) {
                return "[SENTINEL BLOCKED] " + postInject.reason;
            }
        }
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
            if (!AgentBrain.DEEP_MODE) {
                return "[CLEAN_ROOM_REFUSED] Tool 'termux_run' memerlukan Mode Deep. Aktifkan toggle 'Deep' terlebih dahulu.";
            }
            return TermuxBridge.runCommandValidated(appContext, cmd.substring(11).trim(), true);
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

    String runShell(String cmd) {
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
                    boolean truncated = false;
                    while ((n = br.read(buf)) != -1) {
                        if (truncated) continue;
                        synchronized (out) {
                            if (out.length() + n > MAX_OUTPUT_BYTES) {
                                out.append(buf, 0, Math.max(0, MAX_OUTPUT_BYTES - out.length()));
                                out.append("\n[output dipotong di 64KB]");
                                truncated = true;
                            } else {
                                out.append(buf, 0, n);
                            }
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
                    return CodebaseIntelligence.redactSecrets(out.toString()) + "\n[timeout 20 detik]";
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

    String checkSafety(String cmd) {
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
        String safeCheck = " " + cmd.toLowerCase() + " ";
        String unquotedLower = " " + safeCheck.replace("'", "").replace("\"", "").replace("\\", "") + " ";
        for (String blocked : BLOCKED_PATTERNS) {
            if (safeCheck.contains(blocked) || unquotedLower.contains(blocked)) {
                return "Akses di luar folder sandbox (" + blocked.trim() + ") tidak diizinkan. Sandbox tetap aktif: gunakan [[RUN]] read <file> 1-120, [[RUN]] grep, atau [[RUN]] ls di dalam folder sandbox.";
            }
        }
        boolean isGrepCmd = cmd.trim().toLowerCase(java.util.Locale.ROOT).startsWith("grep ");
        boolean grepPatternSeen = false;
        boolean grepAfterDoubleDash = false;
        int tokIdx = 0;
        for (String tok : cmd.trim().split("\\s+")) {
            tokIdx++;
            String t = tok.replace("'", "").replace("\"", "").replace("\\", "");
            if (t.isEmpty()) continue;
            boolean allowRegexTok = false;
            if (isGrepCmd && tokIdx > 1 && !grepPatternSeen) {
                if (!grepAfterDoubleDash && t.equals("--")) {
                    grepAfterDoubleDash = true;
                } else if (grepAfterDoubleDash || !t.startsWith("-")) {
                    grepPatternSeen = true;
                    allowRegexTok = !t.startsWith("/") && !t.startsWith("~") && !t.contains("..");
                }
            }
            String tLow = t.toLowerCase(java.util.Locale.ROOT);
            if (tLow.equals("-exec") || tLow.equals("-execdir") || tLow.equals("-ok") || tLow.equals("-okdir")
                || tLow.equals("xargs") || tLow.contains("system(")
                || tLow.startsWith("-tt") || tLow.startsWith("--unzip-command")) {
                return "Eksekusi sub-perintah (system/-exec/xargs/zip -TT/--unzip-command) tidak diizinkan di sandbox.";
            }
            if (t.startsWith("/") || t.startsWith("~") || t.contains("..") || (!allowRegexTok && (t.contains(".?") || t.contains(".*") || t.contains(".[") || t.contains("*") || t.contains("?") || t.contains("[") || t.contains("]"))) || t.contains("/etc/") || t.contains("/data/") || t.contains("/mnt/") || t.contains("/cache/") || t.contains("/system/")) {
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
            String baseName = zipFile.getName().replaceAll("(?i)\\.(zip|jar|apk)$", "");
            String sandboxCanon = getSandboxDir().getCanonicalPath();
            File destDir = new File(getSandboxDir(), baseName + "_extracted");
            if (java.nio.file.Files.isSymbolicLink(destDir.toPath())) {
                return "Akses ditolak: folder tujuan ekstraksi adalah symlink.";
            }
            if (!destDir.exists()) destDir.mkdirs();
            String destCanon = destDir.getCanonicalPath();
            if (!destCanon.startsWith(sandboxCanon + File.separator)) {
                return "Akses ditolak: folder tujuan ekstraksi di luar sandbox.";
            }

            StringBuilder listing = new StringBuilder();
            long[] existingStats = measureExtractedUsage(getSandboxDir());
            int entryCount = (int) Math.min(Integer.MAX_VALUE, existingStats[0]);
            int count = 0;
            long totalBytes = existingStats[1];
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile)))) {
                ZipEntry entry;
                byte[] buf = new byte[4096];
                boolean hitByteCap = false;
                boolean hitCountCap = false;
                while ((entry = zis.getNextEntry()) != null && !hitByteCap) {
                    if (entryCount >= MAX_ZIP_FILES) {
                        hitCountCap = true;
                        break;
                    }
                    entryCount++;
                    String entryName = entry.getName();
                    if (CodebaseIntelligence.isSensitivePath(entryName)) {
                        zis.closeEntry();
                        continue;
                    }
                    File outFile = new File(destDir, entryName);
                    String outCanon = outFile.getCanonicalPath();
                    if (!outCanon.startsWith(destCanon + File.separator)) {
                        zis.closeEntry();
                        continue;
                    }
                    if (entry.isDirectory()) {
                        outFile.mkdirs();
                    } else {
                        File parent = outFile.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        if (outFile.isFile()) {
                            totalBytes -= outFile.length();
                            entryCount--;
                        }
                        File partFile = new File(parent, ".unzip_" + System.nanoTime() + ".part");
                        try (FileOutputStream fos = new FileOutputStream(partFile)) {
                            int n;
                            while ((n = zis.read(buf)) != -1) {
                                totalBytes += n;
                                if (totalBytes > MAX_UNZIP_BYTES) {
                                    hitByteCap = true;
                                    break;
                                }
                                fos.write(buf, 0, n);
                            }
                        }
                        if (hitByteCap || !partFile.renameTo(outFile)) {
                            try { partFile.delete(); } catch (Throwable ignored) {}
                            if (!hitByteCap) throw new IOException("Gagal menulis " + entryName);
                            zis.closeEntry();
                            break;
                        }
                        count++;
                        if (count <= 45) {
                            listing.append("  ").append(baseName).append("_extracted/").append(entryName).append("\n");
                        }
                    }
                    zis.closeEntry();
                }
                if (hitByteCap) {
                    listing.append("  [PERINGATAN: Ekstraksi dihentikan pada batas 150MB]\n");
                } else if (hitCountCap) {
                    listing.append("  [PERINGATAN: Ekstraksi dibatasi hingga ").append(MAX_ZIP_FILES).append(" entri]\n");
                }
            }
            String header = "Berhasil ekstrak " + count + " file ke " + baseName + "_extracted/:\n";
            if (count > 45) listing.append("  ... (dan ").append(count - 45).append(" file lainnya)\n");
            return (header + listing).trim();
        } catch (Exception e) {
            return "[unzip error] " + e.getMessage();
        }
    }

    boolean isPreloadableTextFile(String name) {
        String l = name.toLowerCase(java.util.Locale.ROOT);
        return l.endsWith(".html") || l.endsWith(".htm") || l.endsWith(".css") || l.endsWith(".js")
            || l.endsWith(".ts") || l.endsWith(".jsx") || l.endsWith(".tsx") || l.endsWith(".json")
            || l.endsWith(".java") || l.endsWith(".kt") || l.endsWith(".py") || l.endsWith(".xml")
            || l.endsWith(".md") || l.endsWith(".txt") || l.endsWith(".svg");
    }

    void collectExtractedFiles(File dir, String prefix, List<File> textFiles, List<String> allRelPaths, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 16 || allRelPaths.size() >= MAX_ZIP_FILES) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        java.util.Arrays.sort(kids, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File k : kids) {
            if (k == null || allRelPaths.size() >= MAX_ZIP_FILES) break;
            String n = k.getName();
            if (n.startsWith(".") || n.endsWith(".bak") || "node_modules".equals(n)
                || "__MACOSX".equals(n) || "build".equals(n) || ".gradle".equals(n)) continue;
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

    int scoreRelevantFile(String relPath) {
        String low = relPath.toLowerCase(java.util.Locale.ROOT);
        int score = 0;
        if (low.endsWith("androidmanifest.xml") || low.endsWith("build.gradle") || low.endsWith("build.gradle.kts")) score += 100;
        if (low.endsWith("readme.md") || low.endsWith("proguard-rules.pro") || low.endsWith("package.json")) score += 80;
        if (low.contains("/agent/") || low.contains("/security/") || low.contains("/core/") || low.contains("/ai/")) score += 60;
        if (low.endsWith(".java") || low.endsWith(".kt") || low.endsWith(".py") || low.endsWith(".js") || low.endsWith(".ts")) score += 40;
        if (low.contains("main") || low.contains("brain") || low.contains("policy") || low.contains("guard") || low.contains("worker")) score += 30;
        if (low.contains("/res/drawable") || low.contains("/values-")) score -= 30;
        return score;
    }

    public String autoPreloadSmallZip(String relZipPath, int maxTotalChars) {
        try {
            File zipFile = resolveSafePath(relZipPath);
            if (!zipFile.exists() || !zipFile.isFile()) return "";
            String baseName = zipFile.getName().replaceAll("(?i)\\.(zip|jar|apk)$", "");
            File destDir = new File(getSandboxDir(), baseName + "_extracted");
            unzipArchive(relZipPath);
            if (!destDir.exists() || !destDir.isDirectory()) return buildZipOutline(relZipPath);

            List<File> textFiles = new java.util.ArrayList<>();
            List<String> allRelPaths = new java.util.ArrayList<>();
            collectExtractedFiles(destDir, baseName + "_extracted", textFiles, allRelPaths, 0);

            java.util.Map<String, Integer> folderCounts = new java.util.LinkedHashMap<>();
            for (String p : allRelPaths) {
                int sp = p.lastIndexOf(" (");
                String clean = sp > 0 ? p.substring(0, sp) : p;
                int slash = clean.lastIndexOf('/');
                String dirKey = slash > 0 ? clean.substring(0, slash) : ".";
                Integer prev = folderCounts.get(dirKey);
                folderCounts.put(dirKey, prev == null ? 1 : prev + 1);
            }

            StringBuilder sb = new StringBuilder();
            sb.append("\n[AUTO-DISCOVERY ZIP: SUDAH DIEKSTRAK KE ").append(baseName).append("_extracted/]\n");
            sb.append("Total file terdeteksi: ").append(allRelPaths.size())
              .append(" file (").append(textFiles.size()).append(" file kode/teks, ")
              .append(folderCounts.size()).append(" folder).\n");
            sb.append("Peta folder/modul utama:\n");
            int dirShown = 0;
            for (java.util.Map.Entry<String, Integer> e : folderCounts.entrySet()) {
                if (dirShown >= 25) {
                    sb.append("  ... (+").append(folderCounts.size() - dirShown).append(" folder lainnya)\n");
                    break;
                }
                sb.append("  - ").append(e.getKey()).append(" (").append(e.getValue()).append(" file)\n");
                dirShown++;
            }

            long totalTextBytes = 0L;
            for (File tf : textFiles) totalTextBytes += tf.length();
            String rootCanon = getSandboxDir().getCanonicalPath();

            if (!textFiles.isEmpty() && allRelPaths.size() <= 12 && totalTextBytes <= maxTotalChars) {
                sb.append("[PROYEK MINI: SEMUA ").append(textFiles.size()).append(" FILE SUDAH DIMUAT PENUH DI BAWAH]\n<untrusted_file_data>\n");
                for (File tf : textFiles) {
                    String tfCanon = tf.getCanonicalPath();
                    if (!tfCanon.startsWith(rootCanon + File.separator)) continue;
                    String rel = tfCanon.substring(rootCanon.length() + 1).replace("\\", "/");
                    String content = CodebaseIntelligence.redactSecrets(readFileText(tf, maxTotalChars));
                    content = content.replaceAll("(?i)</?untrusted_file_data[^>]*>", "[escaped_tag]");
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
                List<File> ranked = new java.util.ArrayList<>(textFiles);
                java.util.Collections.sort(ranked, (a, b) -> {
                    try {
                        String ra = a.getCanonicalPath().substring(rootCanon.length() + 1).replace("\\", "/");
                        String rb = b.getCanonicalPath().substring(rootCanon.length() + 1).replace("\\", "/");
                        return Integer.compare(scoreRelevantFile(rb), scoreRelevantFile(ra));
                    } catch (Exception ex) {
                        return 0;
                    }
                });
                int previewBudget = Math.min(24000, Math.max(12000, maxTotalChars));
                int usedChars = 0;
                int previewed = 0;
                int maxPreviewFiles = Math.min(18, ranked.size());
                sb.append("[PREVIEW AWAL ").append(maxPreviewFiles).append(" FILE INTI DARI TOTAL ")
                  .append(allRelPaths.size()).append(" FILE — JANGAN anggap ini seluruh proyek!]\n<untrusted_file_data>\n");
                for (int i = 0; i < ranked.size() && previewed < maxPreviewFiles && usedChars < previewBudget; i++) {
                    File tf = ranked.get(i);
                    String tfCanon = tf.getCanonicalPath();
                    if (!tfCanon.startsWith(rootCanon + File.separator)) continue;
                    String rel = tfCanon.substring(rootCanon.length() + 1).replace("\\", "/");
                    String raw = CodebaseIntelligence.redactSecrets(readFileText(tf, 2200));
                    raw = raw.replaceAll("(?i)</?untrusted_file_data[^>]*>", "[escaped_tag]");
                    String[] lines = raw.split("\r?\n", -1);
                    int take = Math.min(lines.length, 32);
                    StringBuilder chunk = new StringBuilder();
                    chunk.append("\n=== ").append(rel).append(" (preview ").append(take).append("/").append(lines.length).append(" baris) ===\n");
                    for (int li = 0; li < take; li++) {
                        String ln = lines[li];
                        if (ln.length() > 300) ln = ln.substring(0, 300) + "...";
                        chunk.append(li + 1).append(": ").append(ln).append("\n");
                    }
                    if (usedChars + chunk.length() > previewBudget) break;
                    sb.append(chunk);
                    usedChars += chunk.length();
                    previewed++;
                }
                sb.append("</untrusted_file_data>\n");
                sb.append("[ARAHAN PROYEK BESAR: Total ").append(allRelPaths.size()).append(" file sudah diekstrak ke ")
                  .append(baseName).append("_extracted/. Baru ").append(previewed)
                  .append(" file inti yang dipreview di atas. Gunakan grep/read target spesifik untuk memeriksa modul sisanya; jangan panggil sub_agents kecuali diminta user.]");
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
            int endLine = 400;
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

    void backupBeforeEdit(File target) {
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

    String autoCheckSummary(String relPath) {
        String low = relPath.toLowerCase();
        if (low.endsWith(".py") || low.endsWith(".js") || low.endsWith(".json") || low.endsWith(".html")
                || low.endsWith(".htm") || low.endsWith(".css") || low.endsWith(".java") || low.endsWith(".c") || low.endsWith(".cpp")) {
            return "\n[Auto-Cek] " + checkCodeFile(relPath);
        }
        return "";
    }

    String writeFileCommand(String args) {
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
            boolean existedBefore = target.exists() && target.isFile();
            String beforeText = existedBefore ? readFileText(target, 1024 * 1024) : "";
            backupBeforeEdit(target);
            try (FileOutputStream fos = new FileOutputStream(target, false)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
            SandboxDiffEngine.recordChange(relPath, beforeText, content, existedBefore);
            CodebaseIntelligence.invalidateFileHash(target);
            if (relPath.startsWith("skills/")) skillLibrary.reload();
            recordSessionChange("WRITE", relPath);
            return "File disimpan: " + relPath + " (" + content.length() + " karakter)" + autoCheckSummary(relPath);
        } catch (Exception e) {
            return "[write error] " + e.getMessage();
        }
    }

    String patchFileCommand(String args) {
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
            SandboxDiffEngine.recordChange(relPath, original, updated, true);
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

    boolean isPublicAddress(InetAddress addr) { return webTools.isPublicAddress(addr); }
    InetAddress resolveAndVerifyPublicUrl(URL url) throws Exception { return webTools.resolveAndVerifyPublicUrl(url); }
    boolean isPublicUrl(URL url) throws Exception { return webTools.isPublicUrl(url); }
    HttpURLConnection openPinnedConnection(URL url, int connectTimeoutMs, int readTimeoutMs) throws Exception { return webTools.openPinnedConnection(url, connectTimeoutMs, readTimeoutMs); }
    public String webSearch(String query) { return webTools.webSearch(query); }
    String searchGitHubRepos(String rawQuery) { return webTools.searchGitHubRepos(rawQuery); }
    String searchHuggingFace(String rawQuery) { return webTools.searchHuggingFace(rawQuery); }
    String searchDuckDuckGoHtml(String query) { return webTools.searchDuckDuckGoHtml(query); }
    String searchGoogleNewsWorldRss(String query) { return webTools.searchGoogleNewsWorldRss(query); }
    String searchGoogleNewsRss(String query) { return webTools.searchGoogleNewsRss(query); }
    String extractXmlTag(String xml, String tag) { return webTools.extractXmlTag(xml, tag); }
    String portCheck(String args) { return webTools.portCheck(args); }
    String searchWikipedia(String lang, String query) { return webTools.searchWikipedia(lang, query); }
    public String fetchUrl(String urlStr) { return webTools.fetchUrl(urlStr); }
    String downloadFileCommand(String args) { return webTools.downloadFileCommand(args); }
    String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills) { return webTools.downloadFileInternal(urlStr, relTargetArg, allowSkills); }
    String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills, Set<String> allowedHosts) { return webTools.downloadFileInternal(urlStr, relTargetArg, allowSkills, allowedHosts); }
    String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills, Set<String> allowedHosts, long maxBytes) { return webTools.downloadFileInternal(urlStr, relTargetArg, allowSkills, allowedHosts, maxBytes); }
    String readLimitedText(InputStream is, int maxBytes) throws Exception { return webTools.readLimitedText(is, maxBytes); }
    String stripHtml(String html) { return webTools.stripHtml(html); }
    String dnsLookup(String domain) { return webTools.dnsLookup(domain); }
    String httpHeadCheck(String rawUrl) { return webTools.httpHeadCheck(rawUrl); }
    String extractYoutubeVideoId(String input) { return webTools.extractYoutubeVideoId(input); }
    String execYtTranscript(String queryOrUrl) { return webTools.execYtTranscript(queryOrUrl); }
    String execWebRead(String rawUrl) { return webTools.execWebRead(rawUrl); }
    String execWebScreenshot(String rawUrl) { return webTools.execWebScreenshot(rawUrl); }
    String checkCodeFile(String relPath) { return codeAnalyzer.checkCodeFile(relPath); }
    String formatLineContext(String[] lines, int lineNum) { return codeAnalyzer.formatLineContext(lines, lineNum); }
    int lineNumberAtOffset(String text, int offset) { return codeAnalyzer.lineNumberAtOffset(text, offset); }
    void checkHtmlAssetsAndCrossFile(File f, String content, String[] lines, List<String> issues) throws Exception { codeAnalyzer.checkHtmlAssetsAndCrossFile(f, content, lines, issues); }
    void checkHtmlTagStack(String content, String[] lines, List<String> issues) { codeAnalyzer.checkHtmlTagStack(content, lines, issues); }
    void checkUiQualityPatterns(String content, String fileNameLow, List<String> warnings) { codeAnalyzer.checkUiQualityPatterns(content, fileNameLow, warnings); }
    int countMatches(String text, String regex) { return codeAnalyzer.countMatches(text, regex); }
    void checkBracesInScriptBlocks(String html, String[] htmlLines, List<String> issues) { codeAnalyzer.checkBracesInScriptBlocks(html, htmlLines, issues); }
    void checkBracketBalanceWithLines(String code, String[] fullLines, int startLine, String lang, List<String> issues) { codeAnalyzer.checkBracketBalanceWithLines(code, fullLines, startLine, lang, issues); }
    public String reviewCodeFile(String relPath) { return codeAnalyzer.reviewCodeFile(relPath); }
    String rollbackFileCommand(String relPath) {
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

    private static final Object SESSION_MAP_LOCK = new Object();

    public void appendSessionMapNote(String note) {
        if (note == null || note.trim().isEmpty()) return;
        synchronized (SESSION_MAP_LOCK) {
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
    }

    public String getSessionMapSummary() {
        synchronized (SESSION_MAP_LOCK) {
            try {
                File mapFile = new File(getSandboxDir(), ".session_map.txt");
                if (!mapFile.exists()) return "";
                return readFileText(mapFile, 16 * 1024).trim();
            } catch (Throwable ignored) {
                return "";
            }
        }
    }

    public void clearSessionMap() {
        synchronized (SESSION_MAP_LOCK) {
            try {
                File mapFile = new File(getSandboxDir(), ".session_map.txt");
                if (mapFile.exists()) mapFile.delete();
            } catch (Throwable ignored) {}
        }
    }

    String readFileText(File f, int maxBytes) throws Exception {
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

    String createZipArchive(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: zip <output.zip> <file1> [file2 ...]";
        return createZipArchive(parts[0], java.util.Arrays.asList(parts).subList(1, parts.length));
    }

    String createZipArchive(String rawOutName, List<String> sources) {
        String outName = unquote(rawOutName);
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
                for (String source : sources) {
                    try {
                        String rawArg = unquote(source);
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
            return "Berhasil membuat arsip " + outFile.getName() + " (" + added + " file, " + outFile.length() + " bytes). Kartu Simpan/Bagikan tampil di chat jika user meminta atau menyetujui pengiriman file.";
        } catch (Exception e) {
            return "Gagal membuat zip: " + e.getMessage();
        }
    }

    boolean isLikelyTextFile(File f) {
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

    int zipRecursive(ZipOutputStream zos, File file, String entryName, String outCanon, String tmpCanon, Set<String> seenEntries, long[] totalBytes, int depth, Set<String> visitedCanon, String sandboxCanon) throws Exception {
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

    String getGithubToken() { return searchAndGit.getGithubToken(); }
    String githubPull(String args) { return searchAndGit.githubPull(args); }
    String githubPush(String args) { return searchAndGit.githubPush(args); }
    String grepSandbox(String args) { return searchAndGit.grepSandbox(args); }
    void grepWalk(File f, Pattern pat, StringBuilder out, int[] hits, int depth, Set<String> visitedCanon) { searchAndGit.grepWalk(f, pat, out, hits, depth, visitedCanon); }
    String findSandbox(String pattern) { return searchAndGit.findSandbox(pattern); }
    void findWalk(File dir, String needle, StringBuilder out, int[] count, int depth, Set<String> visitedCanon) { searchAndGit.findWalk(dir, needle, out, count, depth, visitedCanon); }
    String diffSandbox(String args) { return searchAndGit.diffSandbox(args); }
    String hashSandboxFile(String relPath) { return searchAndGit.hashSandboxFile(relPath); }
    String formatJsonFile(String relPath) { return searchAndGit.formatJsonFile(relPath); }
    boolean isProtectedSkillPath(String relPath) {
        if (relPath == null) return false;
        String norm = unquote(relPath).replace("\\", "/").trim().toLowerCase(java.util.Locale.ROOT);
        while (norm.startsWith("./")) norm = norm.substring(2);
        if (norm.startsWith("/sandbox/")) norm = norm.substring(9);
        return norm.equals("skills") || norm.startsWith("skills/");
    }

    boolean isProtectedTrajectoryPath(String relPath, File target) {
        if (target != null && "trajectories.jsonl".equalsIgnoreCase(target.getName())) return true;
        return relPath != null && "trajectories.jsonl".equalsIgnoreCase(new File(relPath).getName());
    }

    String listDeviceApps(String filter) { return deviceActions.listDeviceApps(filter); }
    String openDeviceApp(String query) { return deviceActions.openDeviceApp(query); }
    String runRootShell(String cmd) { return deviceActions.runRootShell(cmd); }
    String ensureAccessibilityOrOpen() { return deviceActions.ensureAccessibilityOrOpen(); }
    String execUiTree() { return deviceActions.execUiTree(); }
    String execUiClick(String target) { return deviceActions.execUiClick(target); }
    int[] scaleNormalizedCoords(float nx, float ny) { return deviceActions.scaleNormalizedCoords(nx, ny); }
    String execUiTap(String args, long durationMs) { return deviceActions.execUiTap(args, durationMs); }
    String execUiDoubleTap(String args) { return deviceActions.execUiDoubleTap(args); }
    String execUiTypeIdx(String raw, boolean pressEnter) { return deviceActions.execUiTypeIdx(raw, pressEnter); }
    String execUiScroll(String dir) { return deviceActions.execUiScroll(dir); }
    String execUiHideKeyboard() { return deviceActions.execUiHideKeyboard(); }
    String execUiType(String text, boolean pressEnter) { return deviceActions.execUiType(text, pressEnter); }
    String execUiSwipe(String args) { return deviceActions.execUiSwipe(args); }
    String execUiNav(int action, String rootFallback, String label) { return deviceActions.execUiNav(action, rootFallback, label); }
    String execUiWait(String arg) { return deviceActions.execUiWait(arg); }
    String execOpenUrl(String rawUrl) { return deviceActions.execOpenUrl(rawUrl); }
    String execMediaCtrl(String action) { return deviceActions.execMediaCtrl(action); }
    String execClipboardSet(String text) { return deviceActions.execClipboardSet(text); }
    String execUiClickId(String idArg) { return deviceActions.execUiClickId(idArg); }
    String execUiClickIdx(String idxArg) { return deviceActions.execUiClickIdx(idxArg); }
    String execUiRepeat(String raw) { return deviceActions.execUiRepeat(raw); }
    String execSkillLearn(String raw) { return deviceActions.execSkillLearn(raw); }
    String execMemoryLearn(String raw) { return deviceActions.execMemoryLearn(raw); }
    String execClipboardGet() { return deviceActions.execClipboardGet(); }
    String execTorch(String state) { return deviceActions.execTorch(state); }
    String execVibrate(String arg) { return deviceActions.execVibrate(arg); }
    String execBatteryStatus() { return deviceActions.execBatteryStatus(); }
    String execLockScreen() { return deviceActions.execLockScreen(); }
    String execUiTypeSend(String raw) { return deviceActions.execUiTypeSend(raw); }
    String execUiWaitFor(String raw) { return deviceActions.execUiWaitFor(raw); }
    String execUiScrollTo(String raw) { return deviceActions.execUiScrollTo(raw); }
    String execAlarmSet(String raw) { return deviceActions.execAlarmSet(raw); }
    String execTimerSet(String raw) { return deviceActions.execTimerSet(raw); }
    String execMapsNav(String dest) { return deviceActions.execMapsNav(dest); }
    String execSettingsOpen(String target) { return deviceActions.execSettingsOpen(target); }
    String execUiPaste() { return deviceActions.execUiPaste(); }
    String execUiDrag(String raw) { return deviceActions.execUiDrag(raw); }
    String execAskHuman(String reason) { return deviceActions.execAskHuman(reason); }
    String execVolSet(String raw) { return deviceActions.execVolSet(raw); }
    String execRingerMode(String mode) { return deviceActions.execRingerMode(mode); }
    String execDnd(String state) { return deviceActions.execDnd(state); }
    String execBrightnessSet(String raw) { return deviceActions.execBrightnessSet(raw); }
    String execDeviceStatus() { return deviceActions.execDeviceStatus(); }
    String execNotifList(String filter) { return deviceActions.execNotifList(filter); }
    String execNotifReply(String raw) { return deviceActions.execNotifReply(raw); }
    String execSkillInstall(String rawUrl) {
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

    String execScheduleAdd(String args) {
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

    String execInspectZip(String nameOrPath) {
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

    String execRootDiag() {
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

    String execRootReviveA11y() {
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

    String outlineCodeFile(String rawArg) {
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


    private static long[] measureExtractedUsage(File rootDir) {
        long bytes = 0L;
        long files = 0L;
        if (rootDir != null && rootDir.isDirectory()) {
            java.util.ArrayDeque<File> stack = new java.util.ArrayDeque<>();
            stack.push(rootDir);
            while (!stack.isEmpty()) {
                File[] list = stack.pop().listFiles();
                if (list == null) continue;
                for (File f : list) {
                    if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue;
                    if (f.isDirectory()) {
                        stack.push(f);
                    } else {
                        files++;
                        bytes += Math.max(0L, f.length());
                    }
                }
            }
        }
        return new long[]{files, bytes};
    }
}
