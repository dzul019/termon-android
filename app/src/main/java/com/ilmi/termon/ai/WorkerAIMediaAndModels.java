package com.ilmi.termon.ai;

import android.content.Context;
import com.ilmi.termon.Logger;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.agent.CodebaseIntelligence;
import com.ilmi.termon.config.AIConfig;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

final class WorkerAIMediaAndModels {
    private final WorkerAI worker;

    WorkerAIMediaAndModels(WorkerAI worker) {
        this.worker = worker;
    }

    int findHeaderEnd(byte[] data) {
        for (int i = 0; i <= data.length - 4; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') return i;
        }
        return -1;
    }

    int parseStatusCode(String headers) {
        try {
            int firstSpace = headers.indexOf(' ');
            if (firstSpace > 0 && firstSpace + 4 <= headers.length()) {
                return Integer.parseInt(headers.substring(firstSpace + 1, firstSpace + 4).trim());
            }
        } catch (Exception ignored) {}
        return 0;
    }

    String decodeChunked(byte[] data) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int pos = 0;
            while (pos < data.length) {
                int crlf = -1;
                for (int i = pos; i < data.length - 1; i++) {
                    if (data[i] == '\r' && data[i + 1] == '\n') { crlf = i; break; }
                }
                if (crlf < 0) break;
                String lenHex = new String(data, pos, crlf - pos, StandardCharsets.US_ASCII).trim();
                int semi = lenHex.indexOf(';');
                if (semi >= 0) lenHex = lenHex.substring(0, semi).trim();
                int chunkLen = Integer.parseInt(lenHex, 16);
                pos = crlf + 2;
                if (chunkLen == 0) break;
                int copyLen = Math.min(chunkLen, data.length - pos);
                out.write(data, pos, copyLen);
                if (copyLen < chunkLen) break;
                pos += copyLen + 2;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    String extractText(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(trimmed);
            worker.recordUsageFromOpenAiJson(obj);
            if (obj.has("response")) return obj.optString("response");
            if (obj.has("reply")) return obj.optString("reply");
            if (obj.has("text")) return obj.optString("text");
            if (obj.has("content")) return obj.optString("content");
            if (obj.has("choices")) {
                JSONArray choices = obj.getJSONArray("choices");
                if (choices.length() > 0) {
                    JSONObject choice0 = choices.getJSONObject(0);
                    JSONObject msg = choice0.optJSONObject("message");
                    if (msg != null) {
                        String content = msg.optString("content", "");
                        if (content != null && !content.trim().isEmpty() && !"null".equalsIgnoreCase(content.trim())) {
                            return content;
                        }
                        String reasoning = msg.optString("reasoning_content", "");
                        if (reasoning.isEmpty()) reasoning = msg.optString("reasoning", "");
                        if (!reasoning.isEmpty()) {
                            worker.lastProviderError = "Model kehabisan token saat berpikir. Coba kirim ulang atau pilih model lebih ringan.";
                            return null;
                        }
                    }
                }
                return null;
            }
        } catch (Exception ignored) {}
        return trimmed;
    }

    public List<String> fetchAvailableModels(String provider, String apiKey, String customBase) {
        List<String> freeList = new ArrayList<>();
        List<String> paidList = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            String urlStr = null;
            String headerKey = null;
            String headerVal = null;
            if (AIConfig.PROVIDER_GROQ.equals(provider)) {
                urlStr = "https://api.groq.com/openai/v1/models";
                headerKey = "Authorization";
                headerVal = "Bearer " + apiKey;
            } else if (AIConfig.PROVIDER_OPENROUTER.equals(provider)) {
                urlStr = "https://openrouter.ai/api/v1/models";
                if (apiKey != null && !apiKey.trim().isEmpty()) {
                    headerKey = "Authorization";
                    headerVal = "Bearer " + apiKey.trim();
                }
            } else if (AIConfig.PROVIDER_OPENAI.equals(provider)) {
                urlStr = "https://api.openai.com/v1/models";
                headerKey = "Authorization";
                headerVal = "Bearer " + apiKey;
            } else if (AIConfig.PROVIDER_DEEPSEEK.equals(provider)) {
                urlStr = "https://api.deepseek.com/models";
                headerKey = "Authorization";
                headerVal = "Bearer " + apiKey;
            } else if (AIConfig.PROVIDER_GEMINI.equals(provider)) {
                urlStr = "https://generativelanguage.googleapis.com/v1beta/models";
                headerKey = "x-goog-api-key";
                headerVal = apiKey;
            } else if (AIConfig.PROVIDER_CUSTOM.equals(provider) && customBase != null && !customBase.trim().isEmpty()) {
                String b = customBase.trim();
                if (b.endsWith("/chat/completions")) b = b.substring(0, b.length() - "/chat/completions".length());
                if (b.endsWith("/")) b = b.substring(0, b.length() - 1);
                urlStr = b + "/models";
                headerKey = "Authorization";
                headerVal = "Bearer " + apiKey;
            }
            if (urlStr == null) return paidList;

            URL url = worker.validateEndpointUrl(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "TermonAI/1.0");
            if (headerKey != null && headerVal != null && !headerVal.trim().isEmpty()) {
                conn.setRequestProperty(headerKey, headerVal);
            }
            if (conn.getResponseCode() != 200) return paidList;
            String raw = worker.readAll(conn.getInputStream());
            JSONObject root = new JSONObject(raw);
            if (AIConfig.PROVIDER_GEMINI.equals(provider)) {
                JSONArray arr = root.optJSONArray("models");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject m = arr.optJSONObject(i);
                        if (m == null) continue;
                        String name = m.optString("name", "").replace("models/", "");
                        String methods = m.optString("supportedGenerationMethods", "");
                        if (name.isEmpty() || !methods.contains("generateContent")) continue;
                        if (name.contains("embedding") || name.contains("aqa")) continue;
                        int ctxLim = m.optInt("inputTokenLimit", 0);
                        if (ctxLim >= 2048) AIConfig.recordModelContextLength(worker.appContext, name, ctxLim);
                        paidList.add(name);
                    }
                }
            } else {
                JSONArray arr = root.optJSONArray("data");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject m = arr.optJSONObject(i);
                        if (m == null) continue;
                        String id = m.optString("id", "").trim();
                        if (id.isEmpty()) continue;
                        String low = id.toLowerCase();
                        if (low.contains("whisper") || low.contains("tts") || low.contains("embed") || low.contains("moderation") || low.contains("dall-e") || low.contains("guard")) continue;
                        int ctxLim = m.optInt("context_length", m.optInt("context_window", m.optInt("max_model_len", 0)));
                        if (ctxLim <= 0 && m.has("top_provider")) {
                            JSONObject tp = m.optJSONObject("top_provider");
                            if (tp != null) ctxLim = tp.optInt("context_length", 0);
                        }
                        if (ctxLim >= 2048) AIConfig.recordModelContextLength(worker.appContext, id, ctxLim);
                        if (low.endsWith(":free") || low.equals("openrouter/free")) {
                            freeList.add(id);
                        } else {
                            paidList.add(id);
                        }
                    }
                }
            }
            java.util.Collections.sort(freeList, String.CASE_INSENSITIVE_ORDER);
            java.util.Collections.sort(paidList, String.CASE_INSENSITIVE_ORDER);
            List<String> combined = new ArrayList<>();
            combined.addAll(freeList);
            combined.addAll(paidList);
            return combined;
        } catch (Exception e) {
            return paidList;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public boolean isAvailable() { return true; }
    public boolean useOpenRouter() { return false; }
    public void resetOpenRouter() {}

    public java.io.File generateImageToFile(android.content.Context ctx, String prompt) {
        worker.lastProviderError = "";
        if (ctx == null || prompt == null || prompt.trim().isEmpty()) return null;
        AIConfig.Snapshot snap = AIConfig.getSnapshot();
        String apiKey = snap.apiKey.trim();
        String provider = snap.provider;
        if (provider.isEmpty() || AIConfig.PROVIDER_FREE.equals(provider)) {
            String det = AIConfig.detectProviderFromKey(apiKey);
            provider = AIConfig.PROVIDER_FREE.equals(det) ? "" : det;
        }
        String model = AIConfig.getModelForProvider(ctx, provider);
        if (apiKey.isEmpty()) {
            worker.lastProviderError = "API Key belum diatur.";
            return null;
        }
        String baseUrl;
        if (AIConfig.PROVIDER_OPENAI.equals(provider)) {
            baseUrl = "https://api.openai.com/v1";
        } else if (AIConfig.PROVIDER_OPENROUTER.equals(provider)) {
            baseUrl = "https://openrouter.ai/api/v1";
        } else if (AIConfig.PROVIDER_CUSTOM.equals(provider) && !snap.baseUrl.trim().isEmpty()) {
            baseUrl = snap.baseUrl.trim();
            if (baseUrl.endsWith("/chat/completions")) baseUrl = baseUrl.substring(0, baseUrl.length() - 17);
            if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        } else {
            worker.lastProviderError = "Provider ini belum mendukung pembuatan gambar.";
            return null;
        }
        WorkerAI.RequestToken prev = WorkerAI.CURRENT_TOKEN.get();
        WorkerAI.RequestToken token = worker.beginRequestToken();
        try {
            JSONObject body = new JSONObject();
            String imgModel = (model != null && (model.toLowerCase().contains("image") || model.toLowerCase().contains("seedream") || model.toLowerCase().contains("dall-e") || model.toLowerCase().contains("banana")))
                ? model : "dall-e-3";
            body.put("model", imgModel);
            body.put("prompt", prompt.trim());
            body.put("n", 1);
            body.put("response_format", "b64_json");

            String raw = worker.postJson(baseUrl + "/images/generations", body.toString(), "Authorization", "Bearer " + apiKey);
            byte[] imgBytes = extractImageBytesFromResponse(raw);
            if (imgBytes == null) {
                body.remove("response_format");
                raw = worker.postJson(baseUrl + "/images/generations", body.toString(), "Authorization", "Bearer " + apiKey);
                imgBytes = extractImageBytesFromResponse(raw);
            }
            if (imgBytes == null || imgBytes.length < 200) {
                if (worker.lastProviderError.isEmpty()) worker.lastProviderError = "Model aktif tidak mengembalikan data gambar. Pilih model gambar (mis. seedream / gemini-image).";
                return null;
            }
            java.io.File dir = new java.io.File(ctx.getFilesDir(), "ai_sandbox");
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, "gambar_" + System.currentTimeMillis() + ".png");
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                fos.write(imgBytes);
            }
            return out;
        } catch (Throwable e) {
            worker.lastProviderError = CodebaseIntelligence.redactSecrets(e.getClass().getSimpleName() + ": " + e.getMessage());
            return null;
        } finally {
            WorkerAI.endRequestToken(token, prev);
        }
    }

    byte[] extractImageBytesFromResponse(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(raw);
            JSONArray data = obj.optJSONArray("data");
            if (data != null && data.length() > 0) {
                JSONObject first = data.optJSONObject(0);
                if (first != null) {
                    String b64 = first.optString("b64_json", "");
                    if (!b64.isEmpty()) {
                        return android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                    }
                    String urlStr = first.optString("url", "");
                    if (urlStr.startsWith("https://") || urlStr.startsWith("http://")) {
                        URL imgUrl = worker.validateEndpointUrl(urlStr);
                        final String origHost = imgUrl.getHost();
                        java.net.InetAddress[] addrs = java.net.InetAddress.getAllByName(origHost);
                        if (addrs == null || addrs.length == 0) return null;
                        java.net.InetAddress pinned = null;
                        for (java.net.InetAddress addr : addrs) {
                            byte[] addrBytes = addr.getAddress();
                            boolean blocked = addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                                || addr.isSiteLocalAddress() || addr.isLinkLocalAddress() || addr.isMulticastAddress();
                            if (!blocked && addrBytes.length == 4) {
                                int b0 = addrBytes[0] & 0xFF;
                                int b1 = addrBytes[1] & 0xFF;
                                if (b0 == 0 || b0 == 10 || b0 == 127 || (b0 == 100 && b1 >= 64 && b1 <= 127)
                                    || (b0 == 169 && b1 == 254) || (b0 == 172 && b1 >= 16 && b1 <= 31)
                                    || (b0 == 192 && b1 == 168) || b0 >= 224) {
                                    blocked = true;
                                }
                            } else if (!blocked && addrBytes.length == 16) {
                                int b0 = addrBytes[0] & 0xFF;
                                if ((b0 & 0xFE) == 0xFC || (b0 == 0x20 && (addrBytes[1] & 0xFF) == 0x01 && (addrBytes[2] & 0xFF) == 0x00 && (addrBytes[3] & 0xFF) == 0x00)
                                    || (b0 == 0x20 && (addrBytes[1] & 0xFF) == 0x02)
                                    || (b0 == 0x00 && (addrBytes[1] & 0xFF) == 0x64 && (addrBytes[2] & 0xFF) == 0xFF && (addrBytes[3] & 0xFF) == 0x9B)) {
                                    blocked = true;
                                }
                            }
                            if (blocked) return null;
                            if (pinned == null) pinned = addr;
                        }
                        if (pinned == null) return null;
                        String ipLit = pinned.getHostAddress();
                        if (ipLit.contains(":") && !ipLit.startsWith("[")) ipLit = "[" + ipLit + "]";
                        int port = imgUrl.getPort();
                        String pinnedFile = imgUrl.getFile().isEmpty() ? "/" : imgUrl.getFile();
                        URL pinnedUrl = new URL(imgUrl.getProtocol(), ipLit, port, pinnedFile);
                        HttpURLConnection c = (HttpURLConnection) pinnedUrl.openConnection(java.net.Proxy.NO_PROXY);
                        c.setRequestProperty("Host", port > 0 ? (origHost + ":" + port) : origHost);
                        if (c instanceof HttpsURLConnection) {
                            HttpsURLConnection hc = (HttpsURLConnection) c;
                            hc.setHostnameVerifier((h, s) -> HttpsURLConnection.getDefaultHostnameVerifier().verify(origHost, s));
                            final javax.net.ssl.SSLSocketFactory baseFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
                            hc.setSSLSocketFactory(new javax.net.ssl.SSLSocketFactory() {
                                @Override public String[] getDefaultCipherSuites() { return baseFactory.getDefaultCipherSuites(); }
                                @Override public String[] getSupportedCipherSuites() { return baseFactory.getSupportedCipherSuites(); }
                                private java.net.Socket withSni(java.net.Socket s) {
                                    if (s instanceof javax.net.ssl.SSLSocket && origHost != null && !origHost.isEmpty()
                                        && !origHost.matches("^[0-9.]+$") && !origHost.contains(":")) {
                                        javax.net.ssl.SSLParameters sp = ((javax.net.ssl.SSLSocket) s).getSSLParameters();
                                        sp.setServerNames(java.util.Collections.singletonList(new javax.net.ssl.SNIHostName(origHost)));
                                        ((javax.net.ssl.SSLSocket) s).setSSLParameters(sp);
                                    }
                                    return s;
                                }
                                @Override public java.net.Socket createSocket(java.net.Socket s, String host, int p2, boolean ac) throws java.io.IOException { return withSni(baseFactory.createSocket(s, origHost, p2, ac)); }
                                @Override public java.net.Socket createSocket(String host, int p2) throws java.io.IOException { return withSni(baseFactory.createSocket(host, p2)); }
                                @Override public java.net.Socket createSocket(String host, int p2, java.net.InetAddress lh, int lp) throws java.io.IOException { return withSni(baseFactory.createSocket(host, p2, lh, lp)); }
                                @Override public java.net.Socket createSocket(java.net.InetAddress host, int p2) throws java.io.IOException { return withSni(baseFactory.createSocket(host, p2)); }
                                @Override public java.net.Socket createSocket(java.net.InetAddress a, int p2, java.net.InetAddress la, int lp) throws java.io.IOException { return withSni(baseFactory.createSocket(a, p2, la, lp)); }
                            });
                        }
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(12000);
                        c.setReadTimeout(25000);
                        try (InputStream in = c.getInputStream(); java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
                            byte[] buf = new byte[8192];
                            int r;
                            int total = 0;
                            final int maxImgBytes = 15 * 1024 * 1024;
                            while ((r = in.read(buf)) != -1) {
                                total += r;
                                if (total > maxImgBytes) return null;
                                baos.write(buf, 0, r);
                            }
                            return baos.toByteArray();
                        } finally {
                            c.disconnect();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
