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

final class SandboxSearchAndGit {
    private final AISandboxTerminal term;

    SandboxSearchAndGit(AISandboxTerminal term) {
        this.term = term;
    }

    String getGithubToken() {
        if (term.appContext == null) return "";
        return com.ilmi.termon.config.AIConfig.getGithubToken(term.appContext);
    }

    String githubPull(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: gh_pull <owner/repo> <path_file> [branch]";
        String repo = parts[0];
        String path = parts[1];
        if (!term.isValidGhTarget(repo, path)) return "[BLOCKED] Format repo/path GitHub tidak valid.";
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
            String raw = term.readLimitedText(conn.getInputStream(), 262144);
            JSONObject obj = new JSONObject(raw);
            String b64 = obj.optString("content", "").replace("\n", "").replace("\r", "");
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            String localName = new File(path).getName();
            File dst = term.resolveSafePath(localName);
            if (term.isProtectedTrajectoryPath(localName, dst) || term.isProtectedTrajectoryPath(path, dst)) {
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

    String githubPush(String args) {
        String[] parts = args.split("\\s+", 4);
        if (parts.length < 4) return "Format: gh_push <owner/repo> <remote_path> <local_file> <pesan_commit>";
        String tok = getGithubToken();
        if (tok.isEmpty()) return "GitHub Token belum diisi. Buka Pengaturan AI -> GitHub Token dulu.";
        String repo = parts[0];
        String remotePath = parts[1];
        if (!term.isValidGhTarget(repo, remotePath)) return "[BLOCKED] Format repo/path GitHub tidak valid.";
        String msg = parts[3];
        HttpURLConnection conn = null;
        try {
            File local = term.resolveSafePath(term.unquote(parts[2]));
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
                    sha = new JSONObject(term.readLimitedText(gc.getInputStream(), 65536)).optString("sha", "");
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


    String grepSandbox(String args) {
        if (args == null || args.trim().isEmpty()) return "Format: grep <pola> [file_atau_folder]";
        String trimmed = args.trim();
        boolean afterDoubleDash = false;
        while (!afterDoubleDash && trimmed.startsWith("-")) {
            String[] fl = trimmed.split("\\s+", 2);
            if ("--".equals(fl[0])) afterDoubleDash = true;
            if (fl.length < 2) return "Format: grep [flag] <pola> [file_atau_folder]";
            trimmed = fl[1].trim();
        }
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
                rawPattern = term.unquote(p[0]);
                rawTarget = p.length > 1 ? p[1].trim() : "";
            }
        } else {
            String[] p = trimmed.split("\\s+", 2);
            rawPattern = term.unquote(p[0]);
            rawTarget = p.length > 1 ? p[1].trim() : "";
        }
        File target;
        try {
            target = rawTarget.isEmpty() ? term.getSandboxDir() : term.resolveSafePath(rawTarget);
            if (!term.isInsideSandbox(target)) return "Akses di luar sandbox ditolak.";
        } catch (Exception e) {
            return "Path tidak valid.";
        }
        String normalizedPattern = rawPattern.contains("\\|") ? rawPattern.replace("\\|", "|") : rawPattern;
        Pattern pat;
        try {
            pat = Pattern.compile(normalizedPattern, Pattern.CASE_INSENSITIVE);
        } catch (Exception e) {
            pat = Pattern.compile(rawPattern, Pattern.CASE_INSENSITIVE | Pattern.LITERAL);
        }
        StringBuilder out = new StringBuilder();
        int[] hits = {0};
        grepWalk(target, pat, out, hits, 0, new HashSet<String>());
        return hits[0] == 0 ? ("Tidak ada kecocokan untuk '" + rawPattern + "'.") : CodebaseIntelligence.redactSecrets(out.toString().trim());
    }

    void grepWalk(File f, Pattern pat, StringBuilder out, int[] hits, int depth, Set<String> visitedCanon) {
        if (hits[0] >= 40 || depth > 8 || f == null || !f.exists()) return;
        String canon;
        try {
            if (!term.isInsideSandbox(f)) return;
            canon = f.getCanonicalPath();
            if (java.nio.file.Files.isSymbolicLink(f.toPath()) && (!term.isInsideSandbox(f) || visitedCanon.contains(canon))) return;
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
            String rel = canon.replace(term.getSandboxDir().getCanonicalPath(), "").replaceFirst("^/", "");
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

    String findSandbox(String pattern) {
        String needle = pattern == null ? "" : pattern.trim().toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder();
        int[] count = {0};
        findWalk(term.getSandboxDir(), needle, out, count, 0, new HashSet<String>());
        return count[0] == 0 ? "Tidak ada file ditemukan." : out.toString().trim();
    }

    void findWalk(File dir, String needle, StringBuilder out, int[] count, int depth, Set<String> visitedCanon) {
        if (count[0] >= 60 || depth > 8 || dir == null || !dir.exists()) return;
        try {
            if (!term.isInsideSandbox(dir)) return;
            String dirCanon = dir.getCanonicalPath();
            if (java.nio.file.Files.isSymbolicLink(dir.toPath()) && (!term.isInsideSandbox(dir) || visitedCanon.contains(dirCanon))) return;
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
                if (!term.isInsideSandbox(k)) continue;
                kCanon = k.getCanonicalPath();
                if (java.nio.file.Files.isSymbolicLink(k.toPath()) && (!term.isInsideSandbox(k) || visitedCanon.contains(kCanon))) continue;
            } catch (Exception e) {
                continue;
            }
            if (needle.isEmpty() || k.getName().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                try {
                    String rel = kCanon.replace(term.getSandboxDir().getCanonicalPath(), "").replaceFirst("^/", "");
                    out.append(k.isDirectory() ? "[DIR] " : "[FILE] ").append(rel).append("\n");
                    count[0]++;
                } catch (Exception ignored) {}
            }
            if (k.isDirectory()) findWalk(k, needle, out, count, depth + 1, visitedCanon);
        }
    }

    String diffSandbox(String args) {
        String[] parts = args.split("\\s+");
        if (parts.length < 2) return "Format: diff <fileA> <fileB>";
        File f1 = new File(term.getSandboxDir(), term.unquote(parts[0]));
        File f2 = new File(term.getSandboxDir(), term.unquote(parts[1]));
        try {
            if (!term.isInsideSandbox(f1) || !term.isInsideSandbox(f2)) {
                return "Akses di luar sandbox ditolak.";
            }
            if (CodebaseIntelligence.isSensitivePath(f1.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(f2.getCanonicalPath())
                || CodebaseIntelligence.isSensitivePath(parts[0]) || CodebaseIntelligence.isSensitivePath(parts[1])) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk di-diff.";
            }
            String[] a = term.readFileText(f1, 131072).split("\n", -1);
            String[] b = term.readFileText(f2, 131072).split("\n", -1);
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

    String hashSandboxFile(String relPath) {
        try {
            File f = new File(term.getSandboxDir(), term.unquote(relPath));
            if (!term.isInsideSandbox(f) || !f.isFile()) return "File tidak ditemukan di sandbox.";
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

    String formatJsonFile(String relPath) {
        try {
            File f = new File(term.getSandboxDir(), term.unquote(relPath));
            if (!term.isInsideSandbox(f) || !f.isFile()) return "File tidak ditemukan.";
            if (CodebaseIntelligence.isSensitivePath(f.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
            }
            String raw = term.readFileText(f, 131072).trim();
            String formatted = raw.startsWith("[") ? new org.json.JSONArray(raw).toString(2) : new org.json.JSONObject(raw).toString(2);
            String safeFormatted = CodebaseIntelligence.redactSecrets(formatted);
            return "JSON valid (" + safeFormatted.length() + " karakter):\n" + (safeFormatted.length() > 2400 ? safeFormatted.substring(0, 2400) + "\n..." : safeFormatted);
        } catch (Exception e) {
            return "JSON tidak valid: " + e.getMessage();
        }
    }

}
