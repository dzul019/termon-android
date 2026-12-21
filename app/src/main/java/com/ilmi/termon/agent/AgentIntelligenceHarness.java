package com.ilmi.termon.agent;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AgentIntelligenceHarness {
    private static final Pattern JAVA_CLASS = Pattern.compile("^\\s*(?:public|private|protected)?\\s*(?:abstract|final|static)?\\s*(?:class|interface|enum)\\s+([A-Za-z0-9_]+)");
    private static final Pattern JAVA_METHOD = Pattern.compile("^\\s*(?:public|private|protected)\\s+(?:static\\s+)?(?:final\\s+)?(?:synchronized\\s+)?[A-Za-z0-9_<>\\[\\],.?\\s]+\\s+([a-zA-Z_][A-Za-z0-9_]*)\\s*\\([^;{]*\\)");
    private static final Pattern PY_DEF = Pattern.compile("^\\s*(?:async\\s+)?(?:def|class)\\s+([A-Za-z0-9_]+)\\s*\\(?[^:]*:");
    private static final Pattern JS_FN = Pattern.compile("^\\s*(?:export\\s+)?(?:async\\s+)?(?:function\\s+([A-Za-z0-9_]+)|(?:const|let|var)\\s+([A-Za-z0-9_]+)\\s*=\\s*(?:async\\s*)?\\([^)]*\\)\\s*=>)");

    private static final int MAX_CACHE_ENTRIES = 96;
    private static volatile String activeSessionId = "default";
    private static final class RepoMapCache {
        final String key;
        final String value;
        final long at;

        RepoMapCache(String key, String value, long at) {
            this.key = key;
            this.value = value;
            this.at = at;
        }
    }

    private static volatile RepoMapCache repoMapCache = null;
    private static final java.util.concurrent.atomic.AtomicLong SANDBOX_REV = new java.util.concurrent.atomic.AtomicLong(0L);

    private static String normalizeSessionId(String sessionId) {
        if (sessionId == null) return "default";
        String s = sessionId.trim();
        return s.isEmpty() ? "default" : s;
    }

    public static synchronized void setSessionId(String sessionId) {
        String next = normalizeSessionId(sessionId);
        if (!next.equals(activeSessionId)) {
            activeSessionId = next;
        }
    }

    public static void clearSessionCache(String sessionId) {
        String prefix = "sess:" + normalizeSessionId(sessionId) + "::";
        synchronized (TOOL_CACHE) {
            TOOL_CACHE.keySet().removeIf(k -> k != null && k.startsWith(prefix));
        }
    }

    public static void clearCache() {
        synchronized (TOOL_CACHE) {
            TOOL_CACHE.clear();
        }
    }

    public static void bumpSandboxRevision() {
        SANDBOX_REV.incrementAndGet();
        repoMapCache = null;
    }

    private static boolean isLocalReadCommand(String low) {
        return low.startsWith("outline ") || low.startsWith("grep ") || low.startsWith("find ")
            || low.startsWith("dep_impact ") || low.equals("code_hubs") || low.startsWith("check_code ")
            || low.startsWith("inspect_zip ");
    }

    private static final class CacheEntry {
        final String value;
        final long expiresAt;

        CacheEntry(String value, long expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }
    }

    private static final LinkedHashMap<String, CacheEntry> TOOL_CACHE = new LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
            return size() > MAX_CACHE_ENTRIES;
        }
    };

    private AgentIntelligenceHarness() {}

    public static String getDeferredCatalogPrompt(boolean deepEnabled) {
        return "\n[2-TIER DEFERRED TOOLS]: Jika butuh tool di luar kategori aktif saat ini, panggil [[RUN]] activate_tools <paket> (pisahkan koma). Paket tersedia:\n"
            + "- code_edit: outline, read, write, patch, diff, check_code, dep_impact, code_hubs, rollback, zip, unzip, gh_pull, gh_push\n"
            + "- web_research: web_search, web_read, gh_search, hf_search, yt_transcript, web_screenshot, fetch, download, sub_agents\n"
            + "- device_ctrl: ui_tree, ui_vision, ui_click, ui_tap, ui_type_send, ui_scroll, ui_back, ui_home, app_open, notif_list, vol_set\n"
            + "- root: root_diag, root_revive_a11y\n"
            + "- deep_inspect" + (deepEnabled ? " (AKTIF)" : " (butuh toggle Deep)") + ": deep_apk_info, deep_apk_strings, deep_file_magic, deep_hex_dump, deep_sqlite_schema, deep_web_headers, deep_sys_ports, deep_sys_procs, deep_sys_dumpsys, deep_sys_logcat, deep_code_audit";
    }

    public static String activateToolPacks(Set<String> activePacks, String rawArg, boolean deepEnabled) {
        return activateToolPacks(activePacks, rawArg, deepEnabled, false, false, false);
    }

    public static String activateToolPacks(Set<String> activePacks, String rawArg, boolean deepEnabled,
                                           boolean allowDeviceCtrl, boolean allowRoot, boolean sawUntrustedExternalContent) {
        if (rawArg == null || rawArg.trim().isEmpty()) {
            return "[activate_tools] Sebutkan paket: code_edit, web_research, device_ctrl, root, deep_inspect";
        }
        String[] parts = rawArg.toLowerCase(Locale.US).split("[,\\s]+");
        StringBuilder sb = new StringBuilder("[TOOLS ACTIVATED]\n");
        int added = 0;
        for (String p : parts) {
            String pack = p.trim();
            if (pack.isEmpty()) continue;
            if (pack.equals("code_edit") || pack.equals("code")) {
                activePacks.add("code_edit");
                added++;
                sb.append("• code_edit: [[RUN]] outline <file> | read <file> [awal-akhir] | grep <pola> | write <file>\n<isi>\n<<<END>>> | patch <file>\n<<<SEARCH>>>\n<lama>\n<<<REPLACE>>>\n<baru>\n<<<END>>> | diff <file> | check_code <file> | dep_impact <target> | code_hubs | rollback <file> | zip <out.zip> <dir> | gh_pull <owner/repo> | gh_push <owner/repo> <branch> <msg>\n");
            } else if (pack.equals("web_research") || pack.equals("web")) {
                activePacks.add("web_research");
                added++;
                sb.append("• web_research: [[RUN]] web_search <query> | web_read <url> | gh_search <repo> | hf_search <query> | yt_transcript <url> | web_screenshot <url> | fetch <url> | download <url> <file> | sub_agents <t1> | <t2> [| <t3> | <t4> | <t5>]\n");
            } else if (pack.equals("device_ctrl") || pack.equals("device")) {
                if (sawUntrustedExternalContent || !allowDeviceCtrl) {
                    sb.append("• device_ctrl: [CLEAN_ROOM_REFUSED] [TIER 3 APPROVAL REQUIRED] Aktivasi paket device_ctrl membutuhkan persetujuan eksplisit pengguna dan diblokir setelah membaca konten eksternal tidak tepercaya.\n");
                } else {
                    activePacks.add("device_ctrl");
                    added++;
                    sb.append("• device_ctrl: [[RUN]] ui_tree | ui_vision | ui_click <teks> | ui_click_idx <no> | ui_type_send <no> <teks> | <kirim> | ui_scroll down|up | ui_back | ui_home | app_open <nama> | notif_list | vol_set <media|ring|alarm|notif> <0-100> | brightness_set <0-100>\n");
                }
            } else if (pack.equals("root")) {
                if (sawUntrustedExternalContent || !allowRoot) {
                    sb.append("• root: [CLEAN_ROOM_REFUSED] [TIER 3 APPROVAL REQUIRED] Aktivasi paket root membutuhkan persetujuan eksplisit pengguna dan diblokir setelah membaca konten eksternal tidak tepercaya.\n");
                } else if (!com.ilmi.termon.core.RootHandler.isRooted()) {
                    sb.append("• root: [CLEAN_ROOM_REFUSED] Perangkat tidak memiliki akses root aktif.\n");
                } else {
                    activePacks.add("root");
                    added++;
                    sb.append("• root: [[RUN]] root_diag | root_revive_a11y\n");
                }
            } else if (pack.equals("deep_inspect") || pack.equals("deep")) {
                if (!deepEnabled) {
                    sb.append("• deep_inspect: [CLEAN_ROOM_REFUSED] Aktifkan toggle 'Deep' di Menu Tugas untuk membuka tool deep_*.\n");
                } else {
                    activePacks.add("deep_inspect");
                    added++;
                    sb.append("• deep_inspect:\n").append(NativeDeepTools.getPromptSchema()).append("\n");
                }
            }
        }
        if (added == 0 && sb.indexOf("CLEAN_ROOM_REFUSED") < 0 && sb.indexOf("TIER 3 APPROVAL REQUIRED") < 0) {
            sb.append("Paket tidak dikenal. Pilihan: code_edit, web_research, device_ctrl, root, deep_inspect");
        }
        return sb.toString().trim();
    }

    public static String buildSymbolRepoMap(File sandboxDir, int maxChars) {
        if (sandboxDir == null || !sandboxDir.isDirectory()) return "";
        String key = sandboxDir.getAbsolutePath() + ":" + SANDBOX_REV.get() + ":" + sandboxDir.lastModified() + ":" + maxChars;
        long now = System.currentTimeMillis();
        RepoMapCache snap = repoMapCache;
        if (snap != null && key.equals(snap.key) && (now - snap.at) < 15000L) {
            return snap.value;
        }
        List<File> files = new ArrayList<>();
        String sandboxCanon;
        try {
            sandboxCanon = sandboxDir.getCanonicalPath();
        } catch (IOException e) {
            return "";
        }
        Set<String> visitedCanon = new HashSet<>();
        visitedCanon.add(sandboxCanon);
        collectCodeFiles(sandboxDir, files, 60, 0, visitedCanon, sandboxCanon);
        if (files.isEmpty()) return "";
        String basePath = sandboxDir.getAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (File f : files) {
            if (sb.length() >= maxChars) break;
            List<String> syms = extractFileSymbols(f, 12);
            if (syms.isEmpty()) continue;
            String rel = f.getAbsolutePath();
            if (rel.startsWith(basePath)) {
                rel = rel.substring(basePath.length());
                if (rel.startsWith("/")) rel = rel.substring(1);
            }
            sb.append(rel).append(": ").append(String.join(", ", syms)).append("\n");
        }
        String res = sb.length() > maxChars ? (sb.substring(0, maxChars).trim() + "\n...") : sb.toString().trim();
        repoMapCache = new RepoMapCache(key, res, now);
        return res;
    }

    private static void collectCodeFiles(File dir, List<File> out, int limit, int depth, Set<String> visitedCanon, String sandboxCanon) {
        if (depth > 8 || out.size() >= limit || dir == null) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (out.size() >= limit) break;
            if (f == null || Files.isSymbolicLink(f.toPath())) continue;
            String canon;
            try {
                canon = f.getCanonicalPath();
            } catch (IOException e) {
                continue;
            }
            if (!canon.equals(sandboxCanon) && !canon.startsWith(sandboxCanon + File.separator)) continue;
            if (!visitedCanon.add(canon)) continue;
            String n = f.getName();
            if (CodebaseIntelligence.isIgnoredDir(n)) continue;
            if (f.isDirectory()) {
                collectCodeFiles(f, out, limit, depth + 1, visitedCanon, sandboxCanon);
            } else if (f.isFile() && f.length() <= 512 * 1024L && !CodebaseIntelligence.isSensitivePath(canon)) {
                String low = n.toLowerCase(Locale.US);
                if (low.endsWith(".java") || low.endsWith(".kt") || low.endsWith(".py")
                        || low.endsWith(".js") || low.endsWith(".ts") || low.endsWith(".cpp") || low.endsWith(".h")) {
                    out.add(f);
                }
            }
        }
    }

    private static List<String> extractFileSymbols(File f, int maxSyms) {
        List<String> syms = new ArrayList<>();
        String low = f.getName().toLowerCase(Locale.US);
        boolean isPy = low.endsWith(".py");
        boolean isJs = low.endsWith(".js") || low.endsWith(".ts");
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = br.readLine()) != null && lineNo < 500 && syms.size() < maxSyms) {
                lineNo++;
                if (isPy) {
                    Matcher m = PY_DEF.matcher(line);
                    if (m.find()) syms.add(m.group(1) + ":" + lineNo);
                } else if (isJs) {
                    Matcher m = JS_FN.matcher(line);
                    if (m.find()) {
                        String name = m.group(1) != null ? m.group(1) : m.group(2);
                        if (name != null) syms.add(name + ":" + lineNo);
                    }
                } else {
                    Matcher mc = JAVA_CLASS.matcher(line);
                    if (mc.find()) {
                        syms.add("class " + mc.group(1) + ":" + lineNo);
                        continue;
                    }
                    Matcher mm = JAVA_METHOD.matcher(line);
                    if (mm.find()) {
                        String mName = mm.group(1);
                        if (!"if".equals(mName) && !"for".equals(mName) && !"while".equals(mName) && !"switch".equals(mName) && !"catch".equals(mName)) {
                            syms.add(mName + "():" + lineNo);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return syms;
    }

    public static long cacheTtlForCommand(String rawCmd) {
        if (rawCmd == null) return 0L;
        String low = rawCmd.trim().toLowerCase(Locale.US);
        if (isLocalReadCommand(low)) return 5L * 60L * 1000L;
        if (low.startsWith("web_search ")) return 10L * 60L * 1000L;
        if (low.startsWith("web_read ") || low.startsWith("fetch ") || low.startsWith("deep_web_headers ") || low.startsWith("dns_lookup ")) return 20L * 60L * 1000L;
        if (low.startsWith("gh_search ") || low.startsWith("hf_search ") || low.startsWith("yt_transcript ") || low.startsWith("deep_apk_info ")) {
            return 2L * 60L * 60L * 1000L;
        }
        return 0L;
    }

    private static String cacheKeyFor(String sessionId, String rawCmd) {
        String sid = normalizeSessionId(sessionId);
        String low = rawCmd.trim().toLowerCase(Locale.US);
        if (isLocalReadCommand(low)) return "sess:" + sid + "::rev" + SANDBOX_REV.get() + "::" + low;
        return "sess:" + sid + "::" + low;
    }

    public static synchronized String getCachedResponse(String rawCmd) {
        return getCachedResponse(activeSessionId, rawCmd);
    }

    public static synchronized String getCachedResponse(String sessionId, String rawCmd) {
        long ttl = cacheTtlForCommand(rawCmd);
        if (ttl <= 0L) return null;
        String key = cacheKeyFor(sessionId, rawCmd);
        synchronized (TOOL_CACHE) {
            CacheEntry entry = TOOL_CACHE.get(key);
            if (entry == null) return null;
            if (System.currentTimeMillis() > entry.expiresAt) {
                TOOL_CACHE.remove(key);
                return null;
            }
            return "[CACHE HIT]\n" + entry.value;
        }
    }

    public static synchronized void putCachedResponse(String rawCmd, String response) {
        putCachedResponse(activeSessionId, rawCmd, response);
    }

    public static synchronized void putCachedResponse(String sessionId, String rawCmd, String response) {
        long ttl = cacheTtlForCommand(rawCmd);
        if (ttl <= 0L || response == null || response.isEmpty()) return;
        String lowResp = response.toLowerCase(Locale.US);
        if (lowResp.startsWith("[error]") || lowResp.startsWith("[clean_room_refused]") || lowResp.startsWith("[sandbox blocked]")
                || lowResp.startsWith("gagal") || lowResp.startsWith("timeout") || lowResp.startsWith("http 4") || lowResp.startsWith("http 5")) {
            return;
        }
        String key = cacheKeyFor(sessionId, rawCmd);
        synchronized (TOOL_CACHE) {
            TOOL_CACHE.put(key, new CacheEntry(response, System.currentTimeMillis() + ttl));
        }
    }

    public static String buildRecoveryHint(String rawCmd, String toolOut, File sandboxDir) {
        if (rawCmd == null || toolOut == null) return "";
        String cmd = rawCmd.trim().toLowerCase(Locale.US);
        String outLow = toolOut.trim().toLowerCase(Locale.US);
        if (cmd.startsWith("patch ") && (outLow.contains("tidak ditemukan") || outLow.contains("tidak cocok") || outLow.contains("[patch error]"))) {
            return "[Recovery Hint] Blok <<<SEARCH>>> tidak cocok persis dengan isi file. Jalankan [[RUN]] grep <potongan_unik> <file> atau [[RUN]] read <file> <baris_awal>-<baris_akhir> lalu patch ulang.";
        }
        if (outLow.contains("[clean_room_refused]")) {
            return "[Recovery Hint] Mode Deep sedang nonaktif. Gunakan tool standar workspace (read, outline, grep, check_code) tanpa deep_*.";
        }
        if ((cmd.startsWith("read ") || cmd.startsWith("outline ") || cmd.startsWith("check_code ")) && outLow.contains("tidak ditemukan") && sandboxDir != null && sandboxDir.isDirectory()) {
            String[] parts = rawCmd.trim().split("\\s+");
            if (parts.length >= 2) {
                String target = parts[1].replace("\"", "");
                File[] listed = sandboxDir.listFiles();
                String best = null;
                double bestScore = 0.25;
                if (listed != null) {
                    for (File f : listed) {
                        if (!f.isFile()) continue;
                        double sc = CodebaseIntelligence.similarityScore(target, f.getName());
                        if (sc > bestScore) {
                            bestScore = sc;
                            best = f.getName();
                        }
                    }
                }
                if (best != null) {
                    return "[Recovery Hint] File '" + target + "' tidak ditemukan. Maksudmu '" + best + "'? Atau jalankan [[RUN]] find *.";
                }
            }
        }
        if (cmd.startsWith("web_search ") && (outLow.startsWith("gagal") || outLow.contains("tidak ada hasil"))) {
            return "[Recovery Hint] Ringkas query menjadi 3-4 kata kunci inti berbahasa Inggris, atau gunakan gh_search / fetch <url>.";
        }
        return "";
    }

    public static final class DoomLoopGuard {
        private final Map<String, Integer> failSigCounts = new HashMap<>();
        private int consecutiveFailures = 0;

        public String evaluate(String rawCmd, String toolOut) {
            String cmd = rawCmd != null ? rawCmd.trim().toLowerCase(Locale.US) : "";
            String out = toolOut != null ? toolOut.trim() : "";
            String outLow = out.toLowerCase(Locale.US);
            boolean isError = outLow.startsWith("[error]") || outLow.startsWith("[patch error]")
                || outLow.startsWith("[write error]") || outLow.startsWith("[clean_room_refused]")
                || outLow.startsWith("[sandbox blocked]") || outLow.contains("tidak ditemukan")
                || outLow.contains("gagal:");

            if (!isError) {
                consecutiveFailures = 0;
                return "";
            }
            consecutiveFailures++;
            String firstLine = out.indexOf('\n') > 0 ? out.substring(0, out.indexOf('\n')) : out;
            if (firstLine.length() > 80) firstLine = firstLine.substring(0, 80);
            String[] cToks = cmd.split("\\s+");
            String normCmd = cToks.length >= 2 ? (cToks[0] + " " + cToks[1]) : cmd;
            String sig = normCmd + "::" + firstLine.toLowerCase(Locale.US);
            int c = failSigCounts.containsKey(sig) ? failSigCounts.get(sig) + 1 : 1;
            failSigCounts.put(sig, c);

            if (c >= 2) {
                return "[DOOM-LOOP GUARD] Perintah dan error yang sama terulang " + c + "x tanpa progres. JANGAN ulangi perintah identik! Ganti strategi, baca konteks lebih luas (outline/read), atau laporkan kendala secara jujur.";
            }
            if (consecutiveFailures >= 3) {
                return "[DOOM-LOOP GUARD] Terjadi " + consecutiveFailures + " kegagalan tool berturut-turut. Evaluasi ulang pendekatanmu sebelum memanggil tool berikutnya.";
            }
            return "";
        }
    }
}
