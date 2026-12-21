package com.ilmi.termon.agent;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CodebaseIntelligence {

    private static final Pattern SECRET_PATTERN = Pattern.compile(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----[\\s\\S]*?(?:-----END [A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----|$)"
        + "|(?<![A-Za-z0-9])(?:AKIA|ASIA)[0-9A-Z]{16}(?![A-Za-z0-9])"
        + "|(?<![A-Za-z0-9])gh[pousr]_[A-Za-z0-9]{36,}"
        + "|(?<![A-Za-z0-9])github_pat_[A-Za-z0-9_]{22,}"
        + "|(?<![A-Za-z0-9])xox[abeoprs]-[A-Za-z0-9-]{10,}"
        + "|(?<![A-Za-z0-9])[sr]k_(?:live|test)_[A-Za-z0-9]{10,}"
        + "|(?<![A-Za-z0-9])sk-(?:ant-|proj-)?(?=[A-Za-z0-9_-]*[0-9])[A-Za-z0-9_-]{20,}"
        + "|(?<![A-Za-z0-9])AIza[0-9A-Za-z_-]{35}"
        + "|(?<![A-Za-z0-9])(?:gsk_|hf_|xai-|nvapi-)[A-Za-z0-9_-]{16,}"
        + "|(?<![A-Za-z0-9])eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{2,}\\.[A-Za-z0-9_-]{10,}"
        + "|(?<=\\bBearer )[A-Za-z0-9._~+/=-]{16,}"
        + "|(?<=://)[^\\s/@]*:[^\\s?#]*(?=@[^\\s@/?#]+)"
    );

    private static final Pattern SENSITIVE_FILE_PATTERN = Pattern.compile(
        "(^|[\\\\/])\\.env(rc)?(\\.|$)"
        + "|\\.(pem|key|p12|pfx|jks|keystore|p8)$"
        + "|(^|[^A-Za-z0-9])(id_rsa|id_dsa|id_ecdsa|id_ed25519)(\\.pub)?$"
        + "|(^|[\\\\/])(\\.netrc|\\.pgpass|\\.htpasswd|\\.npmrc|\\.pypirc|\\.git-credentials)$"
        + "|(^|[\\\\/])(service[_.-]?account|secrets|keystore)\\.(json|properties|ya?ml)$",
        Pattern.CASE_INSENSITIVE
    );

    private static final Pattern JAVA_IMPORT_PATTERN = Pattern.compile(
        "^\\s*import\\s+(?:static\\s+)?([A-Za-z0-9_.]+)\\s*;"
    );
    private static final Pattern PY_IMPORT_PATTERN = Pattern.compile(
        "^\\s*(?:from\\s+([A-Za-z0-9_.]+)\\s+import|import\\s+([A-Za-z0-9_.]+))"
    );
    private static final Pattern JS_IMPORT_PATTERN = Pattern.compile(
        "(?:import\\s+[^'\"]*from\\s+|require\\s*\\(\\s*)['\"]([^'\"]+)['\"]"
    );
    private static final Pattern XML_LAYOUT_PATTERN = Pattern.compile(
        "@layout/([A-Za-z0-9_]+)"
    );
    private static final Pattern XML_CLASS_PATTERN = Pattern.compile(
        "(com\\.[A-Za-z0-9_.]+)"
    );

    private static final Set<String> IGNORED_DIRS = new HashSet<>();
    static {
        Collections.addAll(
            IGNORED_DIRS,
            "build", ".gradle", "node_modules", ".git", "__pycache__", ".cxx", ".idea", "captures"
        );
    }

    private static final int MAX_FILE_HASH_ENTRIES = 128;
    private static final long FILE_HASH_TTL_MS = 5L * 60L * 1000L;
    private static final long MAX_HASH_BYTES = 4L * 1024L * 1024L;

    private static final class FileHashEntry {
        final String sha256;
        final long recordedAt;

        FileHashEntry(String sha256, long recordedAt) {
            this.sha256 = sha256;
            this.recordedAt = recordedAt;
        }
    }

    private static final LinkedHashMap<String, FileHashEntry> FILE_HASH_CACHE =
        new LinkedHashMap<String, FileHashEntry>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, FileHashEntry> eldest) {
                return size() > MAX_FILE_HASH_ENTRIES;
            }
        };

    private static final class GraphCache {
        final String root;
        final DepGraph graph;
        final long at;

        GraphCache(String root, DepGraph graph, long at) {
            this.root = root;
            this.graph = graph;
            this.at = at;
        }
    }

    private static volatile GraphCache graphCache = null;

    private static final class DepGraph {
        final List<String> files = new ArrayList<>();
        final Map<String, Set<String>> forward = new HashMap<>();
        final Map<String, Set<String>> reverse = new HashMap<>();
    }

    private CodebaseIntelligence() {}

    public static String redactSecrets(String text) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        if (text.length() <= 300_000) {
            return SECRET_PATTERN.matcher(text).replaceAll("[redacted]");
        }
        int len = text.length();
        int chunkSize = 250_000;
        StringBuilder out = new StringBuilder(len);
        int pos = 0;
        while (pos < len) {
            int end = Math.min(len, pos + chunkSize);
            if (end < len) {
                int nl = text.lastIndexOf('\n', end);
                if (nl >= pos + (chunkSize / 2)) {
                    end = nl + 1;
                }
                String slice = text.substring(pos, end);
                int lastBegin = slice.lastIndexOf("-----BEGIN ");
                if (lastBegin >= 0 && slice.indexOf("-----END ", lastBegin) < 0) {
                    int endMarker = text.indexOf("-----END ", end);
                    if (endMarker >= 0 && endMarker - end <= 16384) {
                        int endNl = text.indexOf('\n', endMarker);
                        end = endNl >= 0 ? endNl + 1 : Math.min(len, endMarker + 64);
                    }
                }
            }
            out.append(SECRET_PATTERN.matcher(text.substring(pos, end)).replaceAll("[redacted]"));
            pos = end;
        }
        return out.toString();
    }

    public static boolean isSensitivePath(String pathOrName) {
        if (pathOrName == null || pathOrName.trim().isEmpty()) return false;
        String norm = pathOrName.trim().replace('\\', '/');
        return SENSITIVE_FILE_PATTERN.matcher(norm).find();
    }

    public static boolean isIgnoredDir(String dirName) {
        if (dirName == null) return false;
        return dirName.startsWith(".") || IGNORED_DIRS.contains(dirName);
    }

    public static String computeFileSha256(File f) {
        if (f == null || !f.exists() || !f.isFile() || f.length() > MAX_HASH_BYTES) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            try (FileInputStream fis = new FileInputStream(f)) {
                int n;
                while ((n = fis.read(buf)) != -1) {
                    md.update(buf, 0, n);
                }
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static synchronized String checkOrRecordRead(File f, int startLine, int endLine) {
        if (f == null || !f.isFile()) return null;
        String sha = computeFileSha256(f);
        if (sha.isEmpty()) return null;
        String key = f.getAbsolutePath() + ":" + startLine + "-" + endLine;
        long now = System.currentTimeMillis();
        FileHashEntry existing = FILE_HASH_CACHE.get(key);
        if (existing != null && sha.equals(existing.sha256) && (now - existing.recordedAt) < FILE_HASH_TTL_MS) {
            return "[CACHE_UNCHANGED] File '" + f.getName() + "' baris " + startLine + "-" + endLine
                + " (sha256:" + sha.substring(0, 8) + ") tidak berubah sejak pembacaan terakhir. Gunakan isi yang sudah kamu miliki atau langsung patch.";
        }
        FILE_HASH_CACHE.put(key, new FileHashEntry(sha, now));
        return null;
    }

    public static synchronized void invalidateFileHash(File f) {
        if (f == null) return;
        String prefix = f.getAbsolutePath() + ":";
        Iterator<String> it = FILE_HASH_CACHE.keySet().iterator();
        while (it.hasNext()) {
            if (it.next().startsWith(prefix)) {
                it.remove();
            }
        }
        graphCache = null;
    }

    public static double similarityScore(String a, String b) {
        if (a == null || b == null) return 0.0;
        String na = a.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
        String nb = b.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
        if (na.isEmpty() || nb.isEmpty()) return 0.0;
        if (na.equals(nb)) return 1.0;
        Set<String> sa = buildShingles(na);
        Set<String> sb = buildShingles(nb);
        if (sa.isEmpty() || sb.isEmpty()) return 0.0;
        int inter = 0;
        for (String s : sa) {
            if (sb.contains(s)) inter++;
        }
        int union = sa.size() + sb.size() - inter;
        return union <= 0 ? 0.0 : ((double) inter / (double) union);
    }

    private static Set<String> buildShingles(String norm) {
        Set<String> set = new HashSet<>();
        String[] words = norm.split(" ");
        for (String w : words) {
            if (w.length() >= 3) set.add("w:" + w);
        }
        String compact = norm.replace(" ", "");
        if (compact.length() <= 3) {
            set.add("g:" + compact);
        } else {
            for (int i = 0; i <= compact.length() - 3; i++) {
                set.add("g:" + compact.substring(i, i + 3));
            }
        }
        return set;
    }

    private static DepGraph getOrBuildGraph(File root) {
        if (root == null || !root.isDirectory()) return new DepGraph();
        String rootKey = root.getAbsolutePath();
        long now = System.currentTimeMillis();
        GraphCache snap = graphCache;
        if (snap != null && rootKey.equals(snap.root) && snap.graph != null && (now - snap.at) < 20_000L) {
            return snap.graph;
        }
        DepGraph g = new DepGraph();
        List<File> sourceFiles = new ArrayList<>();
        String sandboxCanon;
        try {
            sandboxCanon = root.getCanonicalPath();
        } catch (IOException e) {
            return g;
        }
        Set<String> visitedCanon = new HashSet<>();
        visitedCanon.add(sandboxCanon);
        collectGraphFiles(root, sourceFiles, 160, 0, visitedCanon, sandboxCanon);
        String base = root.getAbsolutePath();
        Map<String, String> stemToRel = new HashMap<>();
        Map<String, String> fqcnToRel = new HashMap<>();
        Map<String, String> fileToRel = new HashMap<>();

        for (File f : sourceFiles) {
            String rel = toRelative(base, f);
            g.files.add(rel);
            g.forward.put(rel, new LinkedHashSet<>());
            g.reverse.put(rel, new LinkedHashSet<>());
            fileToRel.put(rel, rel);
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            String stem = dot > 0 ? name.substring(0, dot) : name;
            stemToRel.putIfAbsent(stem, rel);
            if (name.endsWith(".java") || name.endsWith(".kt")) {
                int idx = rel.indexOf("com/");
                if (idx >= 0) {
                    String fq = rel.substring(idx).replace('/', '.');
                    if (fq.endsWith(".java")) fq = fq.substring(0, fq.length() - 5);
                    else if (fq.endsWith(".kt")) fq = fq.substring(0, fq.length() - 3);
                    fqcnToRel.put(fq, rel);
                }
            }
        }

        for (File f : sourceFiles) {
            String srcRel = toRelative(base, f);
            Set<String> targets = extractImportTargets(f, stemToRel, fqcnToRel);
            for (String tgtRel : targets) {
                if (!tgtRel.equals(srcRel) && fileToRel.containsKey(tgtRel)) {
                    g.forward.get(srcRel).add(tgtRel);
                    g.reverse.get(tgtRel).add(srcRel);
                }
            }
        }

        graphCache = new GraphCache(rootKey, g, now);
        return g;
    }

    private static void collectGraphFiles(File dir, List<File> out, int limit, int depth, Set<String> visitedCanon, String sandboxCanon) {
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
            if (f.isDirectory()) {
                if (!isIgnoredDir(n)) collectGraphFiles(f, out, limit, depth + 1, visitedCanon, sandboxCanon);
            } else if (f.isFile() && f.length() <= 256 * 1024L && !isSensitivePath(canon)) {
                String low = n.toLowerCase(Locale.US);
                if (low.endsWith(".java") || low.endsWith(".kt") || low.endsWith(".py")
                    || low.endsWith(".js") || low.endsWith(".ts") || low.endsWith(".xml")) {
                    out.add(f);
                }
            }
        }
    }

    private static String toRelative(String basePath, File f) {
        String abs = f.getAbsolutePath();
        if (abs.startsWith(basePath)) {
            String r = abs.substring(basePath.length());
            return r.startsWith("/") ? r.substring(1) : r;
        }
        return f.getName();
    }

    private static Set<String> extractImportTargets(
        File f, Map<String, String> stemToRel, Map<String, String> fqcnToRel
    ) {
        Set<String> out = new LinkedHashSet<>();
        String low = f.getName().toLowerCase(Locale.US);
        boolean isXml = low.endsWith(".xml");
        boolean isPy = low.endsWith(".py");
        boolean isJs = low.endsWith(".js") || low.endsWith(".ts");
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            int lineCount = 0;
            while ((line = br.readLine()) != null && lineCount < 220) {
                lineCount++;
                if (isXml) {
                    Matcher ml = XML_LAYOUT_PATTERN.matcher(line);
                    while (ml.find()) {
                        String tgt = stemToRel.get(ml.group(1));
                        if (tgt != null) out.add(tgt);
                    }
                    Matcher mc = XML_CLASS_PATTERN.matcher(line);
                    while (mc.find()) {
                        String fq = mc.group(1);
                        String tgt = fqcnToRel.get(fq);
                        if (tgt == null) {
                            int dot = fq.lastIndexOf('.');
                            if (dot > 0) tgt = stemToRel.get(fq.substring(dot + 1));
                        }
                        if (tgt != null) out.add(tgt);
                    }
                } else if (isPy) {
                    Matcher mp = PY_IMPORT_PATTERN.matcher(line);
                    if (mp.find()) {
                        String mod = mp.group(1) != null ? mp.group(1) : mp.group(2);
                        if (mod != null) {
                            String[] parts = mod.split("\\.");
                            if (parts.length > 0) {
                                String tgt = stemToRel.get(parts[parts.length - 1]);
                                if (tgt != null) out.add(tgt);
                            }
                        }
                    }
                } else if (isJs) {
                    Matcher mj = JS_IMPORT_PATTERN.matcher(line);
                    if (mj.find()) {
                        String imp = mj.group(1);
                        String base = imp.substring(imp.lastIndexOf('/') + 1).replaceAll("\\.(js|ts|jsx|tsx)$", "");
                        String tgt = stemToRel.get(base);
                        if (tgt != null) out.add(tgt);
                    }
                } else {
                    Matcher m = JAVA_IMPORT_PATTERN.matcher(line);
                    if (m.find()) {
                        String fq = m.group(1);
                        String tgt = fqcnToRel.get(fq);
                        if (tgt == null) {
                            int dot = fq.lastIndexOf('.');
                            if (dot > 0) tgt = stemToRel.get(fq.substring(dot + 1));
                        }
                        if (tgt != null) out.add(tgt);
                    }
                    Matcher ml = XML_LAYOUT_PATTERN.matcher(line);
                    while (ml.find()) {
                        String tgt = stemToRel.get(ml.group(1));
                        if (tgt != null) out.add(tgt);
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static String getCentralHubsSummary(File root, int topN) {
        DepGraph g = getOrBuildGraph(root);
        if (g.files.isEmpty()) return "Belum ada file kode yang terindeks.";
        List<Map.Entry<String, Set<String>>> ranked = new ArrayList<>(g.reverse.entrySet());
        ranked.sort(new Comparator<Map.Entry<String, Set<String>>>() {
            @Override
            public int compare(Map.Entry<String, Set<String>> a, Map.Entry<String, Set<String>> b) {
                return Integer.compare(b.getValue().size(), a.getValue().size());
            }
        });
        StringBuilder sb = new StringBuilder();
        sb.append("[HUB DEPENDENSI SENTRAL] (").append(g.files.size()).append(" file terindeks):\n");
        int shown = 0;
        for (Map.Entry<String, Set<String>> e : ranked) {
            if (e.getValue().isEmpty() || shown >= topN) break;
            int outDeg = g.forward.containsKey(e.getKey()) ? g.forward.get(e.getKey()).size() : 0;
            sb.append("- ").append(e.getKey())
              .append(" (dipakai ").append(e.getValue().size()).append(" file, impor ").append(outDeg).append(")\n");
            shown++;
        }
        if (shown == 0) {
            sb.append("- Belum ada relasi import lintas file.\n");
        }
        List<String> cycles = new ArrayList<>();
        Set<String> seenPairs = new HashSet<>();
        for (Map.Entry<String, Set<String>> e : g.forward.entrySet()) {
            String u = e.getKey();
            for (String v : e.getValue()) {
                Set<String> back = g.forward.get(v);
                if (back != null && back.contains(u)) {
                    String pair = u.compareTo(v) < 0 ? (u + " <-> " + v) : (v + " <-> " + u);
                    if (seenPairs.add(pair)) cycles.add(pair);
                }
            }
        }
        if (!cycles.isEmpty()) {
            sb.append("[IMPORT CYCLES]:\n");
            for (int i = 0; i < Math.min(5, cycles.size()); i++) {
                sb.append("- ").append(cycles.get(i)).append("\n");
            }
        }
        return sb.toString().trim();
    }

    public static String findDependentFiles(File root, String targetQuery, int maxDepth) {
        if (targetQuery == null || targetQuery.trim().isEmpty()) {
            return "Format: dep_impact <nama_file_atau_class>";
        }
        DepGraph g = getOrBuildGraph(root);
        if (g.files.isEmpty()) return "Belum ada file kode yang terindeks di sandbox.";
        String q = targetQuery.trim().toLowerCase(Locale.US);
        List<String> seeds = new ArrayList<>();
        for (String f : g.files) {
            String low = f.toLowerCase(Locale.US);
            String base = new File(f).getName().toLowerCase(Locale.US);
            if (low.equals(q) || base.equals(q) || base.startsWith(q + ".")) {
                seeds.add(f);
            }
        }
        if (seeds.isEmpty()) {
            for (String f : g.files) {
                if (f.toLowerCase(Locale.US).contains(q)) {
                    seeds.add(f);
                }
            }
        }
        if (seeds.isEmpty()) {
            return "Target '" + targetQuery.trim() + "' tidak ditemukan dalam indeks dependensi.";
        }
        int depthCap = Math.max(1, Math.min(maxDepth, 4));
        Map<String, Integer> dist = new LinkedHashMap<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (String s : seeds) {
            dist.put(s, 0);
            queue.add(s);
        }
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            int d = dist.get(cur);
            if (d >= depthCap) continue;
            Set<String> deps = g.reverse.get(cur);
            if (deps == null) continue;
            for (String nxt : deps) {
                if (!dist.containsKey(nxt)) {
                    dist.put(nxt, d + 1);
                    queue.add(nxt);
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[DAMPAK DEPENDENSI] Target: ").append(String.join(", ", seeds)).append("\n");
        int hitCount = 0;
        for (Map.Entry<String, Integer> e : dist.entrySet()) {
            if (e.getValue() == 0) continue;
            sb.append("  [hop ").append(e.getValue()).append("] ").append(e.getKey()).append("\n");
            hitCount++;
            if (hitCount >= 35) {
                sb.append("  ... (dan file terdampak lainnya)\n");
                break;
            }
        }
        if (hitCount == 0) {
            sb.append("  Tidak ada file dependen lain yang terdeteksi (aman untuk diubah lokal).\n");
        }
        return sb.toString().trim();
    }

    public static String symbolRefs(File root, String symbol) {
        if (root == null || symbol == null || symbol.trim().isEmpty()) {
            return "Format: symbol_refs <nama_simbol>";
        }
        String sym = symbol.trim();
        DepGraph g = getOrBuildGraph(root);
        StringBuilder sb = new StringBuilder("[SYMBOL REFS] ").append(sym).append(":\n");
        int hits = 0;
        for (String rel : g.files) {
            File f = new File(root, rel);
            if (!f.isFile()) continue;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                int ln = 0;
                while ((line = br.readLine()) != null) {
                    ln++;
                    if (line.contains(sym)) {
                        sb.append("  ").append(rel).append(":").append(ln).append("  ").append(line.trim()).append("\n");
                        if (++hits >= 40) return sb.append("  ... (dipotong 40 hasil)").toString().trim();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return hits == 0 ? ("Tidak ada referensi untuk '" + sym + "'.") : sb.toString().trim();
    }

    public static String sandboxDiffSummary() {
        return SandboxDiffEngine.buildSummaryText();
    }

    public static String xmlIdCheckAndManifestAudit(File root) {
        if (root == null || !root.exists()) return "[ERROR] Direktori sandbox tidak valid.";
        Set<String> declaredIds = new HashSet<>();
        Set<String> usedIds = new HashSet<>();
        Pattern declPat = Pattern.compile("@\\+id/([A-Za-z0-9_]+)");
        Pattern usePat = Pattern.compile("R\\.id\\.([A-Za-z0-9_]+)");
        int exportedCount = 0;
        DepGraph g = getOrBuildGraph(root);
        for (String rel : g.files) {
            File f = new File(root, rel);
            if (!f.isFile()) continue;
            String low = rel.toLowerCase(Locale.US);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (low.endsWith(".xml")) {
                        Matcher md = declPat.matcher(line);
                        while (md.find()) declaredIds.add(md.group(1));
                        if (low.endsWith("androidmanifest.xml") && line.contains("android:exported=\"true\"")) {
                            exportedCount++;
                        }
                    } else if (low.endsWith(".java") || low.endsWith(".kt")) {
                        Matcher mu = usePat.matcher(line);
                        while (mu.find()) usedIds.add(mu.group(1));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        List<String> missing = new ArrayList<>();
        for (String id : usedIds) {
            if (!declaredIds.contains(id)) missing.add(id);
        }
        StringBuilder sb = new StringBuilder("[XML ID & MANIFEST AUDIT]\n");
        sb.append("- ID dideklarasikan: ").append(declaredIds.size()).append("\n");
        sb.append("- ID dipakai kode: ").append(usedIds.size()).append("\n");
        sb.append("- Komponen manifest exported=true: ").append(exportedCount).append("\n");
        if (missing.isEmpty()) {
            sb.append("- Status ID: OK");
        } else {
            sb.append("- ID belum ditemukan di XML: ").append(String.join(", ", missing.subList(0, Math.min(20, missing.size()))));
        }
        return sb.toString().trim();
    }

    public static String deadCodeScan(File root) {
        DepGraph g = getOrBuildGraph(root);
        List<String> unreferenced = new ArrayList<>();
        for (String f : g.files) {
            String low = f.toLowerCase(Locale.US);
            if (!low.endsWith(".java") && !low.endsWith(".kt")) continue;
            Set<String> rev = g.reverse.get(f);
            if (rev == null || rev.isEmpty()) {
                unreferenced.add(f);
            }
        }
        if (unreferenced.isEmpty()) return "[DEAD CODE SCAN] Tidak ada file kode yatim terdeteksi.";
        StringBuilder sb = new StringBuilder("[DEAD CODE SCAN] File tanpa referensi masuk (").append(unreferenced.size()).append("):\n");
        for (int i = 0; i < Math.min(25, unreferenced.size()); i++) {
            sb.append("  - ").append(unreferenced.get(i)).append("\n");
        }
        return sb.toString().trim();
    }

    public static String secretScan(File root) {
        DepGraph g = getOrBuildGraph(root);
        List<String> findings = new ArrayList<>();
        Pattern keyPat = Pattern.compile("(?:sk-[A-Za-z0-9]{16,}|ghp_[A-Za-z0-9]{20,}|AIza[0-9A-Za-z_\\-]{30,})");
        for (String rel : g.files) {
            File f = new File(root, rel);
            if (!f.isFile()) continue;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                int ln = 0;
                while ((line = br.readLine()) != null) {
                    ln++;
                    if (keyPat.matcher(line).find()) {
                        findings.add(rel + ":" + ln);
                        if (findings.size() >= 20) break;
                    }
                }
            } catch (Exception ignored) {
            }
            if (findings.size() >= 20) break;
        }
        if (findings.isEmpty()) return "[SECRET SCAN] Bersih, tidak ditemukan pola API key / token mentah.";
        return "[SECRET SCAN] Potensi secret terdeteksi di:\n  - " + String.join("\n  - ", findings);
    }
}
