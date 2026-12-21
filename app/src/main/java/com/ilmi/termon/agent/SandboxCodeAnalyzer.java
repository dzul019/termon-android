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

final class SandboxCodeAnalyzer {
    private final AISandboxTerminal term;

    SandboxCodeAnalyzer(AISandboxTerminal term) {
        this.term = term;
    }

    String checkCodeFile(String relPath) {
        try {
            File f = term.resolveSafePath(relPath);
            if (CodebaseIntelligence.isSensitivePath(f.getCanonicalPath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk diperiksa.";
            }
            if (!f.exists() || f.isDirectory()) return "ERROR: File tidak ditemukan: " + relPath;
            String content = CodebaseIntelligence.redactSecrets(term.readFileText(f, 4 * 1024 * 1024));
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

    String formatLineContext(String[] lines, int lineNum) {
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

    int lineNumberAtOffset(String text, int offset) {
        int line = 1;
        int limit = Math.min(offset, text.length());
        for (int i = 0; i < limit; i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return line;
    }

    void checkHtmlAssetsAndCrossFile(File f, String content, String[] lines, List<String> issues) throws Exception {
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
                    String jsTxt = term.readFileText(sib, 2 * 1024 * 1024);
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

    void checkHtmlTagStack(String content, String[] lines, List<String> issues) {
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

    void checkUiQualityPatterns(String content, String fileNameLow, List<String> warnings) {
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


    int countMatches(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int c = 0;
        while (m.find()) c++;
        return c;
    }

    void checkBracesInScriptBlocks(String html, String[] htmlLines, List<String> issues) {
        Matcher m = Pattern.compile("<script[^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            int startLine = lineNumberAtOffset(html, m.start(1));
            checkBracketBalanceWithLines(m.group(1), htmlLines, startLine, "cstyle", issues);
        }
    }

    void checkBracketBalanceWithLines(String code, String[] fullLines, int startLine, String lang, List<String> issues) {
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


    public String reviewCodeFile(String relPath) {
        try {
            File f = term.resolveSafePath(relPath);
            if (CodebaseIntelligence.isSensitivePath(f.getAbsolutePath()) || CodebaseIntelligence.isSensitivePath(relPath)) {
                return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
            }
            if (!f.exists() || !f.isFile()) return "File '" + term.unquote(relPath) + "' tidak ditemukan di sandbox.";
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

}
