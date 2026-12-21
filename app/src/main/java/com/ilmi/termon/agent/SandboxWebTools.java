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

final class SandboxWebTools {
    private final AISandboxTerminal term;

    SandboxWebTools(AISandboxTerminal term) {
        this.term = term;
    }

    boolean isPublicAddress(InetAddress addr) {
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

    InetAddress resolveAndVerifyPublicUrl(URL url) throws Exception {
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

    boolean isPublicUrl(URL url) throws Exception {
        return resolveAndVerifyPublicUrl(url) != null;
    }

    HttpURLConnection openPinnedConnection(URL url, int connectTimeoutMs, int readTimeoutMs) throws Exception {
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

    String searchGitHubRepos(String rawQuery) {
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
            String tok = com.ilmi.termon.config.AIConfig.getGithubToken(term.appContext);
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

    String searchHuggingFace(String rawQuery) {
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

    String searchDuckDuckGoHtml(String query) {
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

    String searchGoogleNewsWorldRss(String query) {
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

    String searchGoogleNewsRss(String query) {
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

    static String sanitizeSearchField(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\r\\n]+", " ").trim();
    }

    static String sanitizeSearchLabel(String s) {
        return sanitizeSearchField(s).replace('[', '(').replace(']', ')');
    }

    String extractXmlTag(String xml, String tag) {
        Matcher m = Pattern.compile("<" + tag + "[^>]*>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?<" + "/" + tag + ">").matcher(xml);
        if (m.find()) {
            return stripHtml(m.group(1)).trim();
        }
        return "";
    }


    String portCheck(String args) {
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

    String searchWikipedia(String lang, String query) {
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


    String downloadFileCommand(String args) {
        if (args == null || args.trim().isEmpty()) return "[download error] URL kosong.";
        String[] parts = args.trim().split("\\s+", 2);
        String urlStr = term.unquote(parts[0]);
        String relTarget = parts.length > 1 ? term.unquote(parts[1]) : null;
        return downloadFileInternal(urlStr, relTarget, false);
    }

    String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills) {
        return downloadFileInternal(urlStr, relTargetArg, allowSkills, null, AISandboxTerminal.MAX_DOWNLOAD_BYTES);
    }

    String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills, Set<String> allowedHosts) {
        return downloadFileInternal(urlStr, relTargetArg, allowSkills, allowedHosts, AISandboxTerminal.MAX_DOWNLOAD_BYTES);
    }

    String downloadFileInternal(String urlStr, String relTargetArg, boolean allowSkills, Set<String> allowedHosts, long maxBytes) {
        HttpURLConnection conn = null;
        try {
            if (urlStr == null || urlStr.isEmpty() || urlStr.matches(".*\\s.*")) {
                return "[BLOCKED] URL tidak valid.";
            }
            URL currentUrl = new URL(urlStr);
            String relTarget = (relTargetArg != null && !relTargetArg.trim().isEmpty())
                ? term.unquote(relTargetArg)
                : term.sanitizeFilename(currentUrl.getPath());
            if (!allowSkills && term.isProtectedSkillPath(relTarget)) {
                return "[BLOCKED] Mengunduh langsung ke folder skills/ tidak diizinkan. Gunakan skill_install <url_github_raw>.";
            }
            File outFile = term.resolveSafePath(relTarget);
            if (term.isProtectedTrajectoryPath(relTarget, outFile)) {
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

            long limitBytes = maxBytes > 0L ? Math.min(maxBytes, AISandboxTerminal.MAX_DOWNLOAD_BYTES) : AISandboxTerminal.MAX_DOWNLOAD_BYTES;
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

    String readLimitedText(InputStream is, int maxBytes) throws Exception {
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

    String stripHtml(String html) {
        String s = html.replaceAll("(?is)<script.*?</script>", " ");
        s = s.replaceAll("(?is)<style.*?</style>", " ");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
        return s.replaceAll("[ \\t\\r]+", " ").replaceAll("\\n\\s+\\n", "\n").trim();
    }


    String dnsLookup(String domain) {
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

    String httpHeadCheck(String rawUrl) {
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


    String extractYoutubeVideoId(String input) {
        if (input == null) return "";
        String s = input.trim();
        Matcher m1 = Pattern.compile("(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{11})").matcher(s);
        if (m1.find()) return m1.group(1);
        if (s.matches("^[A-Za-z0-9_-]{11}$")) return s;
        return "";
    }

    String execYtTranscript(String queryOrUrl) {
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

    String execWebRead(String rawUrl) {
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


    String execWebScreenshot(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "Format: web_screenshot <url>";
        String target = term.unquote(rawUrl).trim();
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
                        File outFile = new File(term.getSandboxDir(), fname);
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
