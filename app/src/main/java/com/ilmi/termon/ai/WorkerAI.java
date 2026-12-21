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

public class WorkerAI {
    private static final ThreadLocal<Float> TEMP_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<Float> PENALTY_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<Integer> MAX_TOKENS_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> FAST_EXEC_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<String> CUSTOM_URL_OV = new ThreadLocal<>();
    private static final ThreadLocal<String> CUSTOM_KEY_OV = new ThreadLocal<>();
    private static final ThreadLocal<String> CUSTOM_MODEL_OV = new ThreadLocal<>();
    private static final ThreadLocal<String> SESSION_CACHE_KEY = new ThreadLocal<>();
    public static void setSessionCacheKey(String key) {
        if (key == null || key.trim().isEmpty()) SESSION_CACHE_KEY.remove();
        else {
            String k = key.trim();
            if (k.length() > 64) k = k.substring(0, 64);
            SESSION_CACHE_KEY.set(k);
        }
    }
    public static void setCustomEndpointOverride(String baseUrl, String apiKey, String model) {
        if (baseUrl == null || apiKey == null || model == null || baseUrl.isEmpty() || apiKey.isEmpty() || model.isEmpty()) {
            CUSTOM_URL_OV.remove(); CUSTOM_KEY_OV.remove(); CUSTOM_MODEL_OV.remove();
        } else {
            CUSTOM_URL_OV.set(baseUrl.trim()); CUSTOM_KEY_OV.set(apiKey.trim()); CUSTOM_MODEL_OV.set(model.trim());
        }
    }
    public static void setTempOverride(Float temp) { if (temp == null) TEMP_OVERRIDE.remove(); else TEMP_OVERRIDE.set(temp); }
    public static void setPenaltyOverride(Float pen) { if (pen == null) PENALTY_OVERRIDE.remove(); else PENALTY_OVERRIDE.set(pen); }
    public static void setFastExecOverride(boolean fast, Integer maxTokens) {
        if (!fast) { FAST_EXEC_OVERRIDE.remove(); MAX_TOKENS_OVERRIDE.remove(); }
        else { FAST_EXEC_OVERRIDE.set(Boolean.TRUE); if (maxTokens != null) MAX_TOKENS_OVERRIDE.set(maxTokens); }
    }
    public static void clearTempOverride() {
        TEMP_OVERRIDE.remove(); PENALTY_OVERRIDE.remove(); MAX_TOKENS_OVERRIDE.remove(); FAST_EXEC_OVERRIDE.remove();
        CUSTOM_URL_OV.remove(); CUSTOM_KEY_OV.remove(); CUSTOM_MODEL_OV.remove();
        SESSION_CACHE_KEY.remove();
    }
    private static double resolveTemp() { Float ov = TEMP_OVERRIDE.get(); return ov != null ? ov.doubleValue() : (double) AIConfig.STYLE_TEMPERATURE; }
    private static Double resolvePenalty() { Float ov = PENALTY_OVERRIDE.get(); return ov != null ? Double.valueOf(ov.doubleValue()) : null; }
    private static final String[] DOH_ENDPOINTS = {
        "https://1.1.1.1/dns-query?name=%s&type=A",
        "https://8.8.8.8/resolve?name=%s&type=A",
        "https://1.0.0.1/dns-query?name=%s&type=A"
    };

    private final Context appContext;
    private volatile String lastError = "";
    private volatile String lastProviderError = "";
    private volatile String lastReasoningText = "";

    public String getLastProviderError() {
        return lastProviderError != null ? CodebaseIntelligence.redactSecrets(lastProviderError) : "";
    }

    public String consumeLastReasoning() {
        String r = lastReasoningText;
        lastReasoningText = "";
        return r != null ? r : "";
    }
    private static final int MAX_RESPONSE_BYTES = 6 * 1024 * 1024;
    private static final java.util.Set<RequestToken> ACTIVE_TOKENS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<RequestToken> CURRENT_TOKEN = new ThreadLocal<>();

    private static final class RequestToken {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final java.util.Set<HttpURLConnection> conns = java.util.concurrent.ConcurrentHashMap.newKeySet();

        boolean isCancelled() {
            return cancelled.get();
        }

        void register(HttpURLConnection conn) {
            if (conn == null) return;
            conns.add(conn);
            if (cancelled.get()) {
                conns.remove(conn);
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }

        void unregister(HttpURLConnection conn) {
            if (conn != null) conns.remove(conn);
        }

        void cancel() {
            cancelled.set(true);
            final java.util.List<HttpURLConnection> snapshot = new java.util.ArrayList<>(conns);
            conns.clear();
            if (!snapshot.isEmpty()) {
                new Thread(() -> {
                    for (HttpURLConnection c : snapshot) {
                        if (c != null) {
                            try { c.disconnect(); } catch (Throwable ignored) {}
                        }
                    }
                }).start();
            }
        }
    }

    private static RequestToken beginRequestToken() {
        RequestToken token = new RequestToken();
        ACTIVE_TOKENS.add(token);
        CURRENT_TOKEN.set(token);
        return token;
    }

    private static void endRequestToken(RequestToken token, RequestToken prev) {
        if (token != null) ACTIVE_TOKENS.remove(token);
        if (prev != null) CURRENT_TOKEN.set(prev);
        else CURRENT_TOKEN.remove();
    }

    private static boolean isCurrentCancelled() {
        RequestToken token = CURRENT_TOKEN.get();
        return token != null && token.isCancelled();
    }

    private static void registerConn(HttpURLConnection conn) {
        RequestToken token = CURRENT_TOKEN.get();
        if (token != null) token.register(conn);
    }

    private static void unregisterConn(HttpURLConnection conn) {
        RequestToken token = CURRENT_TOKEN.get();
        if (token != null) token.unregister(conn);
    }

    private static boolean isLoopbackHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(java.util.Locale.US);
        return "localhost".equals(h) || "127.0.0.1".equals(h) || "::1".equals(h) || "[::1]".equals(h);
    }

    private static URL validateEndpointUrl(String rawUrl) throws Exception {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new SecurityException("Endpoint URL kosong.");
        }
        URL url = new URL(rawUrl.trim());
        String proto = url.getProtocol();
        if ("https".equalsIgnoreCase(proto)) {
            return url;
        }
        if ("http".equalsIgnoreCase(proto)) {
            if (isLoopbackHost(url.getHost())) {
                return url;
            }
            throw new SecurityException("Endpoint remote http:// ditolak demi keamanan. Gunakan https:// atau localhost.");
        }
        throw new SecurityException("Protokol endpoint tidak didukung: " + proto);
    }

    public static void resetCancelFlag() {
    }

    private static long computeRetryDelayMs(HttpURLConnection conn, int attempt) {
        try {
            String ra = conn != null ? conn.getHeaderField("Retry-After") : null;
            if (ra != null && !ra.trim().isEmpty()) {
                long sec = Long.parseLong(ra.trim());
                if (sec > 0 && sec <= 15) return sec * 1000L;
            }
        } catch (Throwable ignored) {}
        return Math.min(8000L, (1500L << attempt) + java.util.concurrent.ThreadLocalRandom.current().nextInt(400));
    }
    private volatile int lastPromptTokens = 0;
    private volatile int lastCompletionTokens = 0;

    public int consumeLastPromptTokens() {
        int v = lastPromptTokens;
        lastPromptTokens = 0;
        return v;
    }

    private volatile int lastCacheHitPct = 0;

    public int consumeLastCacheHitPct() {
        int v = lastCacheHitPct;
        lastCacheHitPct = 0;
        return v;
    }

    public int consumeLastCompletionTokens() {
        int v = lastCompletionTokens;
        lastCompletionTokens = 0;
        return v;
    }

    private volatile int lastCacheReadTokens = 0;
    private volatile int lastCacheCreateTokens = 0;

    public int consumeLastCacheReadTokens() {
        int v = lastCacheReadTokens;
        lastCacheReadTokens = 0;
        return v;
    }

    public int consumeLastCacheCreateTokens() {
        int v = lastCacheCreateTokens;
        lastCacheCreateTokens = 0;
        return v;
    }

    private void recordUsageFromOpenAiJson(JSONObject obj) {
        if (obj == null) return;
        JSONObject u = obj.optJSONObject("usage");
        if (u != null) {
            int pt = u.optInt("prompt_tokens", u.optInt("input_tokens", 0));
            int ct = u.optInt("completion_tokens", u.optInt("output_tokens", 0));
            int cacheRead = u.optInt("cache_read_input_tokens", u.optInt("prompt_cache_hit_tokens", 0));
            int cacheCreate = u.optInt("cache_creation_input_tokens", 0);
            boolean anthropicStyle = u.has("input_tokens") || u.has("cache_read_input_tokens") || u.has("cache_creation_input_tokens");
            JSONObject ptd = u.optJSONObject("prompt_tokens_details");
            if (ptd == null) ptd = u.optJSONObject("input_tokens_details");
            if (ptd != null) {
                if (cacheRead <= 0) cacheRead = ptd.optInt("cached_tokens", 0);
                if (cacheCreate <= 0) cacheCreate = ptd.optInt("cache_creation_tokens", ptd.optInt("cache_write_tokens", 0));
            }
            int totalIn = anthropicStyle ? (pt + cacheRead + cacheCreate) : Math.max(pt, cacheRead);
            if (totalIn > 0) {
                lastPromptTokens = totalIn;
                if (cacheRead > 0) {
                    lastCacheReadTokens = cacheRead;
                    lastCacheHitPct = Math.min(100, Math.round((cacheRead * 100f) / totalIn));
                }
                if (cacheCreate > 0) lastCacheCreateTokens = cacheCreate;
            }
            if (ct > 0) lastCompletionTokens = ct;
        }
    }

    private void recordUsageFromGeminiJson(JSONObject obj) {
        if (obj == null) return;
        JSONObject u = obj.optJSONObject("usageMetadata");
        if (u != null) {
            int pt = u.optInt("promptTokenCount", 0);
            int ct = u.optInt("candidatesTokenCount", 0);
            int cached = u.optInt("cachedContentTokenCount", 0);
            if (pt > 0) {
                lastPromptTokens = pt;
                if (cached > 0) {
                    lastCacheReadTokens = cached;
                    lastCacheHitPct = Math.min(100, Math.round((cached * 100f) / pt));
                }
            }
            if (ct > 0) lastCompletionTokens = ct;
        }
    }

    public static void cancelActive() {
        cancelActiveConnection();
    }

    public static void cancelActiveConnection() {
        final java.util.List<RequestToken> snapshot = new java.util.ArrayList<>(ACTIVE_TOKENS);
        ACTIVE_TOKENS.clear();
        for (RequestToken t : snapshot) {
            if (t != null) t.cancel();
        }
    }

    public boolean hadProviderError() {
        return lastProviderError != null && !lastProviderError.isEmpty();
    }

    public WorkerAI(Context context) {
        this.appContext = context != null ? context.getApplicationContext() : null;
        if (this.appContext != null) AIConfig.load(this.appContext);
    }

    public String testConnection(String provider, String apiKey, String model, String customBase) {
        lastProviderError = "";
        String safeProvider = provider != null ? provider.trim() : "";
        String providerLabel = !safeProvider.isEmpty() ? safeProvider.toUpperCase(java.util.Locale.ROOT) : "PROVIDER";
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return "API Key belum diisi. Tempel API key pribadi untuk " + (!safeProvider.isEmpty() ? providerLabel : "provider ini") + ".";
        }
        RequestToken prev = CURRENT_TOKEN.get();
        RequestToken token = beginRequestToken();
        try {
            String res = callUserProvider(safeProvider, apiKey.trim(), model, customBase, "", "Reply with OK only.", null, null, null);
            if (res != null && !res.isEmpty()) {
                return "OK: " + providerLabel + " (" + model + ") terhubung!";
            }
            return "Gagal (" + providerLabel + "): " + (lastProviderError.isEmpty() ? "tidak ada respons" : lastProviderError);
        } finally {
            endRequestToken(token, prev);
        }
    }

    public String chat(String message, String conversationHistory) {
        return chatWithSystem("", message, conversationHistory);
    }

    public String chatWithSystem(String systemPrompt, String message, String conversationHistory) {
        return chatWithSystemAndImage(systemPrompt, message, conversationHistory, null, null);
    }

    public String chatWithSystemAndImage(String systemPrompt, String message, String conversationHistory, String imageBase64, String imageMime) {
        return chatStreamWithSystemAndImage(systemPrompt, message, conversationHistory, imageBase64, imageMime, null);
    }

    public String chatStreamWithSystemAndImage(String systemPrompt, String message, String conversationHistory, String imageBase64, String imageMime, Consumer<String> onDelta) {
        systemPrompt = com.ilmi.termon.agent.ToolOutputCompressor.alignStaticPrefix(systemPrompt);
        lastPromptTokens = 0;
        lastCompletionTokens = 0;
        lastCacheHitPct = 0;
        lastCacheReadTokens = 0;
        lastCacheCreateTokens = 0;
        lastProviderError = "";
        if (appContext != null) AIConfig.load(appContext);
        RequestToken prev = CURRENT_TOKEN.get();
        RequestToken token = beginRequestToken();
        try {
            String ovUrl = CUSTOM_URL_OV.get();
            String ovKey = CUSTOM_KEY_OV.get();
            String ovModel = CUSTOM_MODEL_OV.get();
            if (ovUrl != null && ovKey != null && ovModel != null) {
                String ep = ovUrl.endsWith("/chat/completions") ? ovUrl : (ovUrl.endsWith("/") ? (ovUrl + "chat/completions") : (ovUrl + "/chat/completions"));
                try {
                    String res = callOpenAICompatible(ep, ovKey, ovModel, systemPrompt, message, conversationHistory, imageBase64, imageMime, onDelta);
                    if (token.isCancelled()) {
                        lastProviderError = "Dihentikan oleh pengguna.";
                        return null;
                    }
                    if (res != null && !res.isEmpty()) return res;
                } catch (Throwable t) {
                    lastProviderError = CodebaseIntelligence.redactSecrets("Screen API: " + t.getMessage());
                }
                return "Gagal menghubungi API Khusus Layar (" + (lastProviderError != null ? lastProviderError : "cek konfigurasi") + ")";
            }
            AIConfig.Snapshot snap = AIConfig.getSnapshot();
            String customKey = snap.apiKey.trim();
            if (!customKey.isEmpty()) {
                String provider = snap.provider != null ? snap.provider : "";
                if (provider.isEmpty() || AIConfig.PROVIDER_FREE.equals(provider)) {
                    String det = AIConfig.detectProviderFromKey(customKey);
                    provider = (det == null || AIConfig.PROVIDER_FREE.equals(det)) ? "" : det;
                }
                String[] defModels = AIConfig.getModelsForProvider(provider);
                String fallbackModel = defModels.length > 0 ? defModels[0] : "gpt-4o-mini";
                String model = (snap.model != null && !snap.model.trim().isEmpty()) ? snap.model.trim() : fallbackModel;
                String res = callUserProvider(provider, customKey, model, snap.baseUrl, systemPrompt, message, conversationHistory, imageBase64, imageMime, onDelta);
                if (token.isCancelled()) {
                    lastProviderError = "Dihentikan oleh pengguna.";
                    return null;
                }
                if (res != null && !res.isEmpty()) return res;
                String detail = lastProviderError.isEmpty() ? "Periksa API key, model, atau koneksi." : lastProviderError;
                String provLabel = !provider.isEmpty() ? provider.toUpperCase(java.util.Locale.ROOT) : "PROVIDER";
                return "Gagal menghubungi " + provLabel + " (" + detail + ")";
            }
            lastProviderError = "API Key belum diatur.";
            return "API Key belum diatur. Buka Pengaturan -> Asisten AI & API untuk menempel API key pribadimu (Gemini, Groq, atau OpenRouter).";
        } finally {
            endRequestToken(token, prev);
        }
    }

    public String complete(String prompt, int maxTokens) {
        return chat(prompt, null);
    }

    private String callUserProvider(String provider, String apiKey, String model, String customBase, String systemPrompt, String message, String history, String imageBase64, String imageMime) {
        return callUserProvider(provider, apiKey, model, customBase, systemPrompt, message, history, imageBase64, imageMime, null);
    }

    private String callUserProvider(String provider, String apiKey, String model, String customBase, String systemPrompt, String message, String history, String imageBase64, String imageMime, Consumer<String> onDelta) {
        try {
            if (AIConfig.PROVIDER_GEMINI.equals(provider)) {
                return callGeminiApi(apiKey, model, systemPrompt, message, history, imageBase64, imageMime, onDelta);
            }
            if (AIConfig.PROVIDER_CLAUDE.equals(provider)) {
                return callClaudeApi(apiKey, model, systemPrompt, message, history, imageBase64, imageMime, onDelta);
            }
            String endpoint;
            if (AIConfig.PROVIDER_OPENAI.equals(provider)) {
                endpoint = "https://api.openai.com/v1/chat/completions";
            } else if (AIConfig.PROVIDER_OPENROUTER.equals(provider)) {
                endpoint = "https://openrouter.ai/api/v1/chat/completions";
            } else if (AIConfig.PROVIDER_DEEPSEEK.equals(provider)) {
                endpoint = "https://api.deepseek.com/v1/chat/completions";
            } else if (AIConfig.PROVIDER_GROQ.equals(provider)) {
                endpoint = "https://api.groq.com/openai/v1/chat/completions";
            } else {
                String base = (customBase != null && !customBase.trim().isEmpty()) ? customBase.trim() : "https://api.openai.com/v1/chat/completions";
                if (base.endsWith("/messages")) {
                    return callClaudeApiAt(base, apiKey, model, systemPrompt, message, history, imageBase64, imageMime, onDelta);
                }
                if (base.contains("generateContent")) {
                    return callGeminiApi(apiKey, model, systemPrompt, message, history, imageBase64, imageMime, onDelta);
                }
                if (!base.endsWith("/chat/completions")) {
                    base = base.endsWith("/") ? base + "chat/completions" : base + "/chat/completions";
                }
                endpoint = base;
            }
            return callOpenAICompatible(endpoint, apiKey, model, systemPrompt, message, history, imageBase64, imageMime, onDelta);
        } catch (Exception e) {
            String rawMsg = e.getMessage() != null ? e.getMessage() : "";
            rawMsg = rawMsg.replaceAll("(?i)(key=)[^&\\s]+", "$1[REDACTED]")
                .replaceAll("(?i)(Bearer\\s+)\\S+", "$1[REDACTED]")
                .replaceAll("(?i)(x-api-key\\s*[:=]\\s*)\\S+", "$1[REDACTED]")
                .replaceAll("(?i)(x-goog-api-key\\s*[:=]\\s*)\\S+", "$1[REDACTED]");
            lastProviderError = CodebaseIntelligence.redactSecrets(e.getClass().getSimpleName() + ": " + rawMsg);
            Logger.add("[WorkerAI] User provider error: " + lastProviderError);
            return null;
        }
    }

    private String callGeminiApi(String apiKey, String model, String systemPrompt, String message, String history, String imageBase64, String imageMime, Consumer<String> onDelta) throws Exception {
        boolean isGemma = model != null && model.toLowerCase().contains("gemma");
        JSONArray contents = new JSONArray();
        String lastRole = "";
        if (history != null && !history.isEmpty()) {
            try {
                JSONArray hArr = new JSONArray(history);
                int start = Math.max(0, hArr.length() - 64);
                for (int i = start; i < hArr.length(); i++) {
                    JSONObject item = hArr.optJSONObject(i);
                    if (item == null) continue;
                    String text = item.optString("content", "").trim();
                    if (text.isEmpty()) continue;
                    String role = "assistant".equals(item.optString("role")) ? "model" : "user";
                    if (contents.length() == 0 && "model".equals(role)) continue;
                    if (role.equals(lastRole) && contents.length() > 0) {
                        JSONObject prev = contents.getJSONObject(contents.length() - 1);
                        JSONArray prevParts = prev.getJSONArray("parts");
                        prevParts.getJSONObject(0).put("text", prevParts.getJSONObject(0).optString("text", "") + "\n" + text);
                    } else {
                        JSONObject part = new JSONObject();
                        part.put("text", text);
                        JSONObject c = new JSONObject();
                        c.put("role", role);
                        c.put("parts", new JSONArray().put(part));
                        contents.put(c);
                        lastRole = role;
                    }
                }
            } catch (Exception ex) {
                Logger.add("[WorkerAI] Gemini history parse skip: " + ex.getClass().getSimpleName());
            }
        }
        String finalUserMsg = (isGemma && systemPrompt != null && !systemPrompt.trim().isEmpty())
            ? (systemPrompt.trim() + "\n\nPertanyaan pengguna:\n" + message)
            : message;
        JSONArray curParts = new JSONArray();
        JSONObject curPart = new JSONObject();
        curPart.put("text", finalUserMsg);
        curParts.put(curPart);
        if (imageBase64 != null && !imageBase64.isEmpty()) {
            JSONObject inline = new JSONObject();
            inline.put("mimeType", imageMime != null ? imageMime : "image/jpeg");
            inline.put("data", imageBase64);
            JSONObject imgPart = new JSONObject();
            imgPart.put("inlineData", inline);
            curParts.put(imgPart);
        }
        if ("user".equals(lastRole) && contents.length() > 0 && (imageBase64 == null || imageBase64.isEmpty())) {
            JSONObject prev = contents.getJSONObject(contents.length() - 1);
            JSONArray prevParts = prev.getJSONArray("parts");
            prevParts.getJSONObject(0).put("text", prevParts.getJSONObject(0).optString("text", "") + "\n" + finalUserMsg);
        } else {
            JSONObject cur = new JSONObject();
            cur.put("role", "user");
            cur.put("parts", curParts);
            contents.put(cur);
        }

        JSONObject body = new JSONObject();
        if (!isGemma && systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            JSONObject sysPart = new JSONObject();
            sysPart.put("text", systemPrompt);
            JSONObject sysInst = new JSONObject();
            sysInst.put("parts", new JSONArray().put(sysPart));
            body.put("systemInstruction", sysInst);
        }
        body.put("contents", contents);

        if (model == null || !model.matches("^[a-zA-Z0-9._-]{1,128}$")) {
            throw new IllegalArgumentException("Invalid Gemini model name");
        }
        if (onDelta != null && !apiKey.startsWith("AQ.")) {
            String sseUrl = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":streamGenerateContent?alt=sse";
            String streamed = postGeminiSse(sseUrl, body.toString(), "x-goog-api-key", apiKey, onDelta);
            if (streamed != null && !streamed.isEmpty()) return streamed;
            if (isCurrentCancelled() || hadProviderError()) return null;
        }
        String aiStudioUrl = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
        String raw = postJson(aiStudioUrl, body.toString(), "x-goog-api-key", apiKey);
        String parsed = parseGeminiResponse(raw);
        if (parsed != null && !parsed.isEmpty()) return parsed;

        if (!isCurrentCancelled() && apiKey.startsWith("AQ.")) {
            String vertexUrl = "https://aiplatform.googleapis.com/v1/publishers/google/models/" + model + ":generateContent";
            String rawV = postJson(vertexUrl, body.toString(), "x-goog-api-key", apiKey);
            String parsedV = parseGeminiResponse(rawV);
            if (parsedV != null && !parsedV.isEmpty()) return parsedV;
        }
        return null;
    }

    private String parseGeminiResponse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject json = new JSONObject(raw);
            recordUsageFromGeminiJson(json);
            JSONArray cands = json.optJSONArray("candidates");
            if (cands != null && cands.length() > 0) {
                JSONObject content = cands.getJSONObject(0).optJSONObject("content");
                if (content != null) {
                    JSONArray parts = content.optJSONArray("parts");
                    if (parts != null && parts.length() > 0) {
                        StringBuilder out = new StringBuilder();
                        StringBuilder fallback = new StringBuilder();
                        for (int i = 0; i < parts.length(); i++) {
                            JSONObject p = parts.optJSONObject(i);
                            if (p == null) continue;
                            String txt = p.optString("text", "");
                            if (txt.isEmpty()) continue;
                            fallback.append(txt);
                            if (!p.optBoolean("thought", false)) {
                                out.append(txt);
                            }
                        }
                        String res = out.toString();
                        return !res.isEmpty() ? res : fallback.toString();
                    }
                }
            }
        } catch (Exception ex) {
            Logger.add("[WorkerAI] Gemini response parse skip: " + ex.getClass().getSimpleName());
        }
        return null;
    }

    private String callClaudeApi(String apiKey, String model, String systemPrompt, String message, String history, String imageBase64, String imageMime, Consumer<String> onDelta) throws Exception {
        return callClaudeApiAt("https://api.anthropic.com/v1/messages", apiKey, model, systemPrompt, message, history, imageBase64, imageMime, onDelta);
    }

    private String callClaudeApiAt(String claudeEndpoint, String apiKey, String model, String systemPrompt, String message, String history, String imageBase64, String imageMime, Consumer<String> onDelta) throws Exception {
        JSONArray rawMsgs = buildMessagesArray("", message, history);
        JSONArray msgs = new JSONArray();
        String lastClaudeRole = "";
        for (int i = 0; i < rawMsgs.length(); i++) {
            JSONObject m = rawMsgs.optJSONObject(i);
            if (m == null) continue;
            String r = m.optString("role", "user");
            String c = m.optString("content", "").trim();
            if (c.isEmpty()) continue;
            if (msgs.length() == 0 && !"user".equals(r)) continue;
            if (r.equals(lastClaudeRole) && msgs.length() > 0) {
                JSONObject prev = msgs.getJSONObject(msgs.length() - 1);
                prev.put("content", prev.optString("content", "") + "\n" + c);
            } else {
                JSONObject clean = new JSONObject();
                clean.put("role", r);
                clean.put("content", c);
                msgs.put(clean);
                lastClaudeRole = r;
            }
        }
        if (imageBase64 != null && !imageBase64.isEmpty() && msgs.length() > 0 && (imageMime == null || !imageMime.startsWith("audio/"))) {
            JSONObject last = msgs.getJSONObject(msgs.length() - 1);
            JSONArray arr = new JSONArray();
            JSONObject src = new JSONObject();
            src.put("type", "base64");
            src.put("media_type", imageMime != null ? imageMime : "image/jpeg");
            src.put("data", imageBase64);
            JSONObject imgObj = new JSONObject();
            imgObj.put("type", "image");
            imgObj.put("source", src);
            arr.put(imgObj);
            JSONObject txtObj = new JSONObject();
            txtObj.put("type", "text");
            txtObj.put("text", message);
            arr.put(txtObj);
            last.put("content", arr);
        }
        JSONObject body = new JSONObject();
        body.put("model", model);
        if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            JSONArray sysArr = new JSONArray();
            JSONObject sysBlock = new JSONObject();
            sysBlock.put("type", "text");
            sysBlock.put("text", systemPrompt);
            JSONObject cc = new JSONObject();
            cc.put("type", "ephemeral");
            sysBlock.put("cache_control", cc);
            sysArr.put(sysBlock);
            body.put("system", sysArr);
        }
        Integer maxTokOv = MAX_TOKENS_OVERRIDE.get();
        int claudeMaxTok = maxTokOv != null ? maxTokOv.intValue() : 16384;
        boolean claudeThinkOn = !Boolean.TRUE.equals(FAST_EXEC_OVERRIDE.get())
            && AIConfig.THINKING_LEVEL != null && !"off".equals(AIConfig.THINKING_LEVEL);
        if (claudeThinkOn) {
            int budget = "high".equals(AIConfig.THINKING_LEVEL) ? 4096 : 2048;
            if (claudeMaxTok < budget + 8192) claudeMaxTok = budget + 8192;
            JSONObject thObj = new JSONObject();
            thObj.put("type", "enabled");
            thObj.put("budget_tokens", budget);
            body.put("thinking", thObj);
        }
        if (msgs.length() >= 2) {
            try {
                JSONObject prevMsg = msgs.getJSONObject(msgs.length() - 2);
                Object prevContent = prevMsg.opt("content");
                JSONObject histCc = new JSONObject();
                histCc.put("type", "ephemeral");
                if (prevContent instanceof String) {
                    JSONArray blkArr = new JSONArray();
                    JSONObject blk = new JSONObject();
                    blk.put("type", "text");
                    blk.put("text", (String) prevContent);
                    blk.put("cache_control", histCc);
                    blkArr.put(blk);
                    prevMsg.put("content", blkArr);
                } else if (prevContent instanceof JSONArray && ((JSONArray) prevContent).length() > 0) {
                    JSONArray blkArr = (JSONArray) prevContent;
                    blkArr.getJSONObject(blkArr.length() - 1).put("cache_control", histCc);
                }
            } catch (Throwable ignored) {}
        }
        body.put("max_tokens", claudeMaxTok);
        body.put("messages", msgs);
        boolean wantStream = (onDelta != null);
        if (wantStream) body.put("stream", true);

        HttpURLConnection conn = null;
        try {
            URL url = validateEndpointUrl(claudeEndpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(25000);
            conn.setReadTimeout(180000);
            registerConn(conn);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("x-api-key", apiKey);
            conn.setRequestProperty("anthropic-version", "2023-06-01");
            conn.setRequestProperty("anthropic-beta", "prompt-caching-2024-07-31");
            if (wantStream) conn.setRequestProperty("Accept", "text/event-stream");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (code >= 200 && code < 300 && is != null) {
                if (wantStream) {
                    StringBuilder acc = new StringBuilder();
                    StringBuilder thinkAcc = new StringBuilder();
                    final long[] lastEmit = {0L};
                    readSseEvents(is, payload -> {
                        try {
                            JSONObject ev = new JSONObject(payload);
                            String type = ev.optString("type", "");
                            if ("error".equals(type)) {
                                JSONObject errObj = ev.optJSONObject("error");
                                lastProviderError = CodebaseIntelligence.redactSecrets("Claude SSE: " + (errObj != null ? errObj.optString("message", "error") : "error"));
                                return false;
                            } else if ("message_start".equals(type)) {
                                JSONObject mObj = ev.optJSONObject("message");
                                if (mObj != null) recordUsageFromOpenAiJson(mObj);
                            } else if ("content_block_delta".equals(type)) {
                                JSONObject delta = ev.optJSONObject("delta");
                                if (delta != null) {
                                    String dType = delta.optString("type", "");
                                    if ("text_delta".equals(dType)) {
                                        String piece = delta.optString("text", "");
                                        if (!piece.isEmpty()) {
                                            int rem = MAX_RESPONSE_BYTES - (acc.length() + thinkAcc.length());
                                            if (rem <= 0) return false;
                                            if (piece.length() > rem) piece = piece.substring(0, rem);
                                            acc.append(piece);
                                            long now = System.currentTimeMillis();
                                            if (now - lastEmit[0] >= 45L) {
                                                onDelta.accept(acc.toString());
                                                lastEmit[0] = now;
                                            }
                                        }
                                    } else if ("thinking_delta".equals(dType)) {
                                        String tPiece = delta.optString("thinking", "");
                                        if (!tPiece.isEmpty()) {
                                            int rem = MAX_RESPONSE_BYTES - (acc.length() + thinkAcc.length());
                                            if (rem <= 0) return false;
                                            if (tPiece.length() > rem) tPiece = tPiece.substring(0, rem);
                                            thinkAcc.append(tPiece);
                                        }
                                    }
                                }
                            } else if ("message_delta".equals(type)) {
                                recordUsageFromOpenAiJson(ev);
                            }
                        } catch (Exception ex) {
                            Logger.add("[WorkerAI] Claude SSE parse skip: " + ex.getClass().getSimpleName());
                        }
                        if (acc.length() + thinkAcc.length() >= MAX_RESPONSE_BYTES) return false;
                        return true;
                    });
                    if (thinkAcc.length() > 0) lastReasoningText = thinkAcc.toString().trim();
                    if (!isCurrentCancelled() && acc.length() > 0) {
                        onDelta.accept(acc.toString());
                        return acc.toString();
                    }
                    return null;
                }
                String raw = readAll(is);
                if (raw != null) {
                    JSONObject obj = new JSONObject(raw);
                    recordUsageFromOpenAiJson(obj);
                    JSONArray content = obj.optJSONArray("content");
                    if (content != null && content.length() > 0) {
                        StringBuilder textOut = new StringBuilder();
                        StringBuilder thinkOut = new StringBuilder();
                        for (int ci = 0; ci < content.length(); ci++) {
                            JSONObject blk = content.optJSONObject(ci);
                            if (blk == null) continue;
                            String bType = blk.optString("type", "");
                            if ("thinking".equals(bType)) {
                                thinkOut.append(blk.optString("thinking", ""));
                            } else if ("text".equals(bType) || bType.isEmpty()) {
                                textOut.append(blk.optString("text", ""));
                            }
                        }
                        if (thinkOut.length() > 0) lastReasoningText = thinkOut.toString().trim();
                        return textOut.toString();
                    }
                }
            } else {
                String raw = readAll(is);
                lastProviderError = CodebaseIntelligence.redactSecrets("HTTP " + code + extractErrorMsg(raw));
            }
        } finally {
            if (conn != null) {
                unregisterConn(conn);
                conn.disconnect();
            }
        }
        return null;
    }

    private static boolean isClaudeModelName(String model) {
        if (model == null) return false;
        String m = model.toLowerCase();
        return m.contains("claude") || m.contains("anthropic");
    }

    private static boolean isOpenAiModelName(String model) {
        if (model == null) return false;
        String m = model.toLowerCase();
        return m.contains("gpt") || m.contains("openai") || m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.contains("/o1") || m.contains("/o3") || m.contains("/o4");
    }

    private static boolean applyAnthropicCacheControlToOpenAiMsgs(JSONArray msgs) {
        boolean applied = false;
        try {
            if (msgs.length() > 0) {
                JSONObject first = msgs.optJSONObject(0);
                if (first != null && "system".equals(first.optString("role", ""))) {
                    Object sc = first.opt("content");
                    if (sc instanceof String && !((String) sc).trim().isEmpty()) {
                        JSONArray arr = new JSONArray();
                        JSONObject blk = new JSONObject();
                        blk.put("type", "text");
                        blk.put("text", (String) sc);
                        JSONObject cc = new JSONObject();
                        cc.put("type", "ephemeral");
                        blk.put("cache_control", cc);
                        arr.put(blk);
                        first.put("content", arr);
                        applied = true;
                    }
                }
            }
            if (msgs.length() >= 3) {
                JSONObject prevMsg = msgs.optJSONObject(msgs.length() - 2);
                if (prevMsg != null && !"system".equals(prevMsg.optString("role", ""))) {
                    Object pc = prevMsg.opt("content");
                    JSONObject cc = new JSONObject();
                    cc.put("type", "ephemeral");
                    if (pc instanceof String && !((String) pc).trim().isEmpty()) {
                        JSONArray arr = new JSONArray();
                        JSONObject blk = new JSONObject();
                        blk.put("type", "text");
                        blk.put("text", (String) pc);
                        blk.put("cache_control", cc);
                        arr.put(blk);
                        prevMsg.put("content", arr);
                        applied = true;
                    } else if (pc instanceof JSONArray && ((JSONArray) pc).length() > 0) {
                        JSONArray arr = (JSONArray) pc;
                        arr.getJSONObject(arr.length() - 1).put("cache_control", cc);
                        applied = true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return applied;
    }

    private static void stripCacheControlFromOpenAiMsgs(JSONArray msgs) {
        try {
            for (int i = 0; i < msgs.length(); i++) {
                JSONObject m = msgs.optJSONObject(i);
                if (m == null) continue;
                Object c = m.opt("content");
                if (c instanceof JSONArray) {
                    JSONArray arr = (JSONArray) c;
                    if (arr.length() == 1) {
                        JSONObject blk = arr.optJSONObject(0);
                        if (blk != null && "text".equals(blk.optString("type", ""))) {
                            m.put("content", blk.optString("text", ""));
                            continue;
                        }
                    }
                    for (int j = 0; j < arr.length(); j++) {
                        JSONObject blk = arr.optJSONObject(j);
                        if (blk != null) blk.remove("cache_control");
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private String callOpenAICompatible(String endpoint, String apiKey, String model, String systemPrompt, String message, String history, String imageBase64, String imageMime, Consumer<String> onDelta) throws Exception {
        JSONArray msgs = buildMessagesArray(systemPrompt, message, history);
        if (imageBase64 != null && !imageBase64.isEmpty() && msgs.length() > 0 && (imageMime == null || imageMime.startsWith("image/"))) {
            JSONObject last = msgs.getJSONObject(msgs.length() - 1);
            JSONArray arr = new JSONArray();
            JSONObject txtObj = new JSONObject();
            txtObj.put("type", "text");
            txtObj.put("text", message);
            arr.put(txtObj);
            JSONObject imgUrl = new JSONObject();
            imgUrl.put("url", "data:" + (imageMime != null ? imageMime : "image/jpeg") + ";base64," + imageBase64);
            JSONObject imgObj = new JSONObject();
            imgObj.put("type", "image_url");
            imgObj.put("image_url", imgUrl);
            arr.put(imgObj);
            last.put("content", arr);
        }
        boolean sentCacheControl = false;
        if (isClaudeModelName(model)) {
            sentCacheControl = applyAnthropicCacheControlToOpenAiMsgs(msgs);
        }
        lastReasoningText = "";
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", msgs);
        boolean sentCacheKey = false;
        String sessKey = SESSION_CACHE_KEY.get();
        if (sessKey != null && !sessKey.isEmpty() && isOpenAiModelName(model)) {
            body.put("prompt_cache_key", sessKey);
            sentCacheKey = true;
        }
        body.put("temperature", resolveTemp());
        Double fp = resolvePenalty();
        if (fp != null && fp.doubleValue() > 0.01 && !isClaudeModelName(model)) body.put("frequency_penalty", fp.doubleValue());
        Integer maxTokOai = MAX_TOKENS_OVERRIDE.get();
        boolean fastExec = Boolean.TRUE.equals(FAST_EXEC_OVERRIDE.get());
        boolean sentDefaultMaxTok = false;
        if (maxTokOai != null && maxTokOai.intValue() > 0) {
            body.put("max_tokens", maxTokOai.intValue());
        } else {
            body.put("max_tokens", 32768);
            sentDefaultMaxTok = true;
        }
        boolean sentReasoning = false;
        if (fastExec) {
            if (AIConfig.modelSupportsThinking(model)) {
                body.put("reasoning_effort", "low");
                sentReasoning = true;
            }
        } else if (AIConfig.modelSupportsThinking(model) && AIConfig.THINKING_LEVEL != null && !"off".equals(AIConfig.THINKING_LEVEL)) {
            body.put("reasoning_effort", AIConfig.THINKING_LEVEL);
            sentReasoning = true;
        }
        if (onDelta != null) {
            body.put("stream", true);
            JSONObject sOpt = new JSONObject();
            sOpt.put("include_usage", true);
            body.put("stream_options", sOpt);
            String streamed = postOpenAISse(endpoint, body.toString(), "Authorization", "Bearer " + apiKey, onDelta);
            if ((streamed == null || streamed.isEmpty()) && (sentReasoning || sentCacheControl || sentCacheKey || sentDefaultMaxTok) && !isCurrentCancelled()
                && lastProviderError != null && (lastProviderError.contains("400") || lastProviderError.contains("422"))) {
                String prevErr = lastProviderError.toLowerCase(java.util.Locale.US);
                lastProviderError = "";
                if (sentReasoning) body.remove("reasoning_effort");
                if (sentDefaultMaxTok) body.remove("max_tokens");
                boolean stripCache = prevErr.contains("cache") || (!sentReasoning && !sentDefaultMaxTok);
                if (stripCache && sentCacheKey) body.remove("prompt_cache_key");
                if (stripCache && sentCacheControl) stripCacheControlFromOpenAiMsgs(msgs);
                streamed = postOpenAISse(endpoint, body.toString(), "Authorization", "Bearer " + apiKey, onDelta);
                if ((streamed == null || streamed.isEmpty()) && !stripCache && (sentCacheKey || sentCacheControl) && !isCurrentCancelled()
                    && lastProviderError != null && (lastProviderError.contains("400") || lastProviderError.contains("422"))) {
                    lastProviderError = "";
                    if (sentCacheKey) body.remove("prompt_cache_key");
                    if (sentCacheControl) stripCacheControlFromOpenAiMsgs(msgs);
                    streamed = postOpenAISse(endpoint, body.toString(), "Authorization", "Bearer " + apiKey, onDelta);
                }
            }
            if ((streamed == null || streamed.isEmpty()) && !isCurrentCancelled()
                && lastProviderError != null && lastProviderError.contains("kehabisan token")) {
                lastProviderError = "";
                body.put("max_tokens", 32768);
                if (AIConfig.modelSupportsThinking(model)) {
                    body.put("reasoning_effort", "low");
                }
                streamed = postOpenAISse(endpoint, body.toString(), "Authorization", "Bearer " + apiKey, onDelta);
            }
            if (streamed != null && !streamed.isEmpty()) return streamed;
            return null;
        }
        String raw = postJson(endpoint, body.toString(), "Authorization", "Bearer " + apiKey);
        if ((raw == null || raw.isEmpty()) && (sentReasoning || sentCacheControl || sentCacheKey || sentDefaultMaxTok) && !isCurrentCancelled()
            && lastProviderError != null && (lastProviderError.contains("400") || lastProviderError.contains("422"))) {
            String prevErr = lastProviderError.toLowerCase(java.util.Locale.US);
            lastProviderError = "";
            if (sentReasoning) body.remove("reasoning_effort");
            if (sentDefaultMaxTok) body.remove("max_tokens");
            boolean stripCache = prevErr.contains("cache") || (!sentReasoning && !sentDefaultMaxTok);
            if (stripCache && sentCacheKey) body.remove("prompt_cache_key");
            if (stripCache && sentCacheControl) stripCacheControlFromOpenAiMsgs(msgs);
            raw = postJson(endpoint, body.toString(), "Authorization", "Bearer " + apiKey);
            if ((raw == null || raw.isEmpty()) && !stripCache && (sentCacheKey || sentCacheControl) && !isCurrentCancelled()
                && lastProviderError != null && (lastProviderError.contains("400") || lastProviderError.contains("422"))) {
                lastProviderError = "";
                if (sentCacheKey) body.remove("prompt_cache_key");
                if (sentCacheControl) stripCacheControlFromOpenAiMsgs(msgs);
                raw = postJson(endpoint, body.toString(), "Authorization", "Bearer " + apiKey);
            }
        }
        String extracted = extractText(raw);
        if ((extracted == null || extracted.isEmpty()) && body.has("max_tokens") && !isCurrentCancelled()
            && lastProviderError != null && lastProviderError.contains("kehabisan token")) {
            lastProviderError = "";
            body.remove("max_tokens");
            raw = postJson(endpoint, body.toString(), "Authorization", "Bearer " + apiKey);
            extracted = extractText(raw);
        }
        return extracted;
    }

    private JSONArray buildMessagesArray(String systemPrompt, String message, String history) throws Exception {
        JSONArray msgs = new JSONArray();
        if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", systemPrompt);
            msgs.put(sysMsg);
        }
        if (history != null && !history.isEmpty()) {
            try {
                JSONArray hArr = new JSONArray(history);
                int start = Math.max(0, hArr.length() - 64);
                for (int i = start; i < hArr.length(); i++) msgs.put(hArr.get(i));
            } catch (Exception ex) {
                Logger.add("[WorkerAI] OpenAI history parse skip: " + ex.getClass().getSimpleName());
            }
        }
        JSONObject userMsg = new JSONObject();
        userMsg.put("role", "user");
        userMsg.put("content", message);
        msgs.put(userMsg);
        return msgs;
    }

    private String postJson(String endpoint, String jsonBody, String headerKey, String headerVal) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (isCurrentCancelled()) return null;
            HttpURLConnection conn = null;
            try {
                URL url = validateEndpointUrl(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(180000);
                registerConn(conn);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("User-Agent", "Termon/1.0");
                if (endpoint.contains("openrouter.ai")) {
                    conn.setRequestProperty("HTTP-Referer", "https://termon.app");
                    conn.setRequestProperty("X-Title", "Termon AI");
                }
                if (headerKey != null && headerVal != null) conn.setRequestProperty(headerKey, headerVal);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String raw = readAll(is);
                if (code >= 200 && code < 300) return raw;
                if ((code == 429 || code == 502 || code == 503 || code == 504 || code == 529) && attempt < 2 && !isCurrentCancelled()) {
                    try { Thread.sleep(computeRetryDelayMs(conn, attempt)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return null; }
                    continue;
                }
                lastProviderError = CodebaseIntelligence.redactSecrets("HTTP " + code + extractErrorMsg(raw));
                Logger.add("[WorkerAI] Provider error: " + lastProviderError);
                return null;
            } finally {
                if (conn != null) {
                    unregisterConn(conn);
                    conn.disconnect();
                }
            }
        }
        return null;
    }

    private String postOpenAISse(String endpoint, String jsonBody, String headerKey, String headerVal, Consumer<String> onDelta) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (isCurrentCancelled()) return null;
            HttpURLConnection conn = null;
            final boolean[] streamedRef = {false};
            try {
                URL url = validateEndpointUrl(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(25000);
                conn.setReadTimeout(180000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Accept", "text/event-stream");
                conn.setRequestProperty("User-Agent", "Termon/1.0");
                if (endpoint.contains("openrouter.ai")) {
                    conn.setRequestProperty("HTTP-Referer", "https://termon.app");
                    conn.setRequestProperty("X-Title", "Termon AI");
                }
                if (headerKey != null && headerVal != null) conn.setRequestProperty(headerKey, headerVal);
                registerConn(conn);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if ((code == 429 || code == 502 || code == 503 || code == 504 || code == 529) && attempt < 2 && !isCurrentCancelled()) {
                    try { readAll(conn.getErrorStream()); } catch (Throwable ignored) {}
                    try { Thread.sleep(computeRetryDelayMs(conn, attempt)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return null; }
                    continue;
                }
                if (code < 200 || code >= 300) {
                    String errRaw = readAll(conn.getErrorStream());
                    lastProviderError = CodebaseIntelligence.redactSecrets("HTTP " + code + extractErrorMsg(errRaw));
                    return null;
                }
                String ctype = conn.getContentType();
                if (ctype == null || !ctype.toLowerCase().contains("event-stream")) {
                    String fullRaw = readAll(conn.getInputStream());
                    String txt = extractText(fullRaw);
                    if (txt != null && !txt.isEmpty()) onDelta.accept(txt);
                    return txt;
                }
                StringBuilder acc = new StringBuilder();
                StringBuilder reasoningBuf = new StringBuilder();
                final long[] lastEmit = {0L};
                readSseEvents(conn.getInputStream(), data -> {
                    try {
                        JSONObject obj = new JSONObject(data);
                        recordUsageFromOpenAiJson(obj);
                        JSONArray choices = obj.optJSONArray("choices");
                        if (choices == null || choices.length() == 0) return true;
                        JSONObject c0 = choices.getJSONObject(0);
                        JSONObject delta = c0.optJSONObject("delta");
                        if (delta != null) {
                            String piece = !delta.isNull("content") ? delta.optString("content", "") : "";
                            if (!piece.isEmpty()) {
                                int rem = MAX_RESPONSE_BYTES - (acc.length() + reasoningBuf.length());
                                if (rem <= 0) return false;
                                if (piece.length() > rem) piece = piece.substring(0, rem);
                                streamedRef[0] = true;
                                acc.append(piece);
                                long now = System.currentTimeMillis();
                                if (now - lastEmit[0] >= 45L) {
                                    onDelta.accept(acc.toString());
                                    lastEmit[0] = now;
                                }
                            }
                            String rPiece = !delta.isNull("reasoning_content") ? delta.optString("reasoning_content", "") : "";
                            if (rPiece.isEmpty() && !delta.isNull("reasoning")) rPiece = delta.optString("reasoning", "");
                            if (rPiece.isEmpty() && !delta.isNull("thinking")) rPiece = delta.optString("thinking", "");
                            if (!rPiece.isEmpty()) {
                                int rem = MAX_RESPONSE_BYTES - (acc.length() + reasoningBuf.length());
                                if (rem <= 0) return false;
                                if (rPiece.length() > rem) rPiece = rPiece.substring(0, rem);
                                reasoningBuf.append(rPiece);
                            }
                        }
                    } catch (Exception ex) {
                        Logger.add("[WorkerAI] OpenAI SSE parse skip: " + ex.getClass().getSimpleName());
                    }
                    if (acc.length() + reasoningBuf.length() >= MAX_RESPONSE_BYTES) return false;
                    return true;
                });
                if (reasoningBuf.length() > 0) {
                    lastReasoningText = reasoningBuf.toString().trim();
                }
                String finalTxt = acc.toString();
                if (!isCurrentCancelled() && !finalTxt.isEmpty()) {
                    onDelta.accept(finalTxt);
                    return finalTxt;
                }
                if (reasoningBuf.length() > 0 && !isCurrentCancelled()) {
                    lastProviderError = "Model kehabisan token saat berpikir. Coba kirim ulang atau pilih model lebih ringan.";
                }
                return null;
            } catch (java.net.SocketTimeoutException ste) {
                if (attempt == 0 && !streamedRef[0] && !isCurrentCancelled()) {
                    try { Thread.sleep(1200L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return null; }
                    continue;
                }
                throw ste;
            } finally {
                if (conn != null) {
                    unregisterConn(conn);
                    conn.disconnect();
                }
            }
        }
        return null;
    }

    private String postGeminiSse(String endpoint, String jsonBody, String headerKey, String headerVal, Consumer<String> onDelta) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (isCurrentCancelled()) return null;
            HttpURLConnection conn = null;
            try {
                URL url = validateEndpointUrl(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(25000);
                conn.setReadTimeout(180000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Accept", "text/event-stream");
                if (headerKey != null && headerVal != null) conn.setRequestProperty(headerKey, headerVal);
                registerConn(conn);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if ((code == 429 || code == 502 || code == 503 || code == 504 || code == 529) && attempt < 2 && !isCurrentCancelled()) {
                    try { readAll(conn.getErrorStream()); } catch (Throwable ignored) {}
                    try { Thread.sleep(computeRetryDelayMs(conn, attempt)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return null; }
                    continue;
                }
                if (code < 200 || code >= 300) {
                    String errRaw = readAll(conn.getErrorStream());
                    lastProviderError = CodebaseIntelligence.redactSecrets("HTTP " + code + extractErrorMsg(errRaw));
                    return null;
                }
                StringBuilder acc = new StringBuilder();
                final long[] lastEmit = {0L};
                readSseEvents(conn.getInputStream(), data -> {
                    String chunk = parseGeminiResponse(data);
                    if (chunk != null && !chunk.isEmpty()) {
                        int rem = MAX_RESPONSE_BYTES - acc.length();
                        if (rem <= 0) return false;
                        if (chunk.length() > rem) chunk = chunk.substring(0, rem);
                        acc.append(chunk);
                        long now = System.currentTimeMillis();
                        if (now - lastEmit[0] >= 45L) {
                            onDelta.accept(acc.toString());
                            lastEmit[0] = now;
                        }
                    }
                    if (acc.length() >= MAX_RESPONSE_BYTES) return false;
                    return true;
                });
                String finalTxt = acc.toString();
                if (!isCurrentCancelled() && !finalTxt.isEmpty()) {
                    onDelta.accept(finalTxt);
                    return finalTxt;
                }
                return null;
            } finally {
                if (conn != null) {
                    unregisterConn(conn);
                    conn.disconnect();
                }
            }
        }
        return null;
    }

    private String extractErrorMsg(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        try {
            JSONObject o = new JSONObject(raw);
            JSONObject err = o.optJSONObject("error");
            if (err != null) {
                String msg = CodebaseIntelligence.redactSecrets(err.optString("message", ""));
                if (!msg.isEmpty()) {
                    return ": " + (msg.length() > 110 ? msg.substring(0, 110) : msg);
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private void readSseEvents(InputStream is, java.util.function.Predicate<String> onEvent) throws Exception {
        if (is == null) return;
        StringBuilder dataBuf = new StringBuilder();
        boolean hasData = false;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while (!isCurrentCancelled() && (line = br.readLine()) != null) {
                if (line.isEmpty()) {
                    if (hasData) {
                        String payload = dataBuf.toString().trim();
                        dataBuf.setLength(0);
                        hasData = false;
                        if (!payload.isEmpty()) {
                            if ("[DONE]".equals(payload)) break;
                            if (!onEvent.test(payload)) break;
                        }
                    }
                    continue;
                }
                if (line.charAt(0) == ':') continue;
                if (line.startsWith("data:")) {
                    String part = line.substring(5);
                    if (!part.isEmpty() && part.charAt(0) == ' ') {
                        part = part.substring(1);
                    }
                    if (hasData) dataBuf.append('\n');
                    dataBuf.append(part);
                    hasData = true;
                    if (dataBuf.length() > MAX_RESPONSE_BYTES) {
                        throw new java.io.IOException("SSE event exceeds size limit");
                    }
                }
            }
            if (!isCurrentCancelled() && hasData) {
                String payload = dataBuf.toString().trim();
                if (!payload.isEmpty() && !"[DONE]".equals(payload)) {
                    onEvent.test(payload);
                }
            }
        }
    }

    private String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int r;
        try (InputStream in = is) {
            while ((r = in.read(buf)) != -1) {
                int allow = Math.min(r, MAX_RESPONSE_BYTES - total);
                if (allow > 0) {
                    baos.write(buf, 0, allow);
                    total += allow;
                }
                if (total >= MAX_RESPONSE_BYTES) break;
            }
        }
        return baos.toString(StandardCharsets.UTF_8.name());
    }

    private List<String> resolveCandidateIps(String host) {
        Set<String> ips = new LinkedHashSet<>();
        for (String tmpl : DOH_ENDPOINTS) {
            HttpURLConnection conn = null;
            try {
                URL doh = new URL(String.format(tmpl, host));
                conn = (HttpURLConnection) doh.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setRequestProperty("Accept", "application/dns-json");
                if (conn.getResponseCode() == 200) {
                    String raw = readAll(conn.getInputStream());
                    JSONObject json = new JSONObject(raw);
                    JSONArray answers = json.optJSONArray("Answer");
                    if (answers != null) {
                        for (int i = 0; i < answers.length(); i++) {
                            JSONObject ans = answers.optJSONObject(i);
                            if (ans != null && ans.optInt("type", 0) == 1) {
                                String ip = ans.optString("data", "").trim();
                                if (!ip.isEmpty()) ips.add(ip);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                Logger.add("[WorkerAI] DoH skip: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (!ips.isEmpty()) break;
        }
        return new ArrayList<>(ips);
    }

    private String postToEncryptedWorker(String systemPrompt, String message, String history) {
        String workerUrl = "";
        String workerKey = "";
        try {
            workerUrl = NativeBridge.getNativeConfig(0);
            workerKey = NativeBridge.getNativeConfig(2);
        } catch (Throwable t) {
            return "Layanan AI belum siap. Coba buka ulang aplikasi.";
        }
        if (workerUrl == null || workerUrl.trim().isEmpty()) {
            return "Layanan AI tidak tersedia saat ini.";
        }
        String cleanUrl = workerUrl.trim();
        if (cleanUrl.endsWith("/")) cleanUrl = cleanUrl.substring(0, cleanUrl.length() - 1);

        lastError = "";
        try {
            URL url = new URL(cleanUrl);
            String host = url.getHost();
            String path = (url.getPath() == null || url.getPath().isEmpty()) ? "/" : url.getPath();
            JSONObject body = new JSONObject();
            body.put("prompt", message);
            body.put("message", message);
            body.put("model", "openrouter/free");
            body.put("messages", buildMessagesArray(systemPrompt, message, history));
            String payload = body.toString();

            for (String ip : resolveCandidateIps(host)) {
                String res = executeDirectHttpsPost(ip, host, path, workerKey, payload);
                if (res != null) return res;
            }
        } catch (Exception e) {
            lastError = e.getClass().getSimpleName();
        }
        return "AI tidak dapat dihubungi saat ini. Cek koneksi internet lalu coba lagi.";
    }

    private String executeDirectHttpsPost(String ip, String host, String path, String workerKey, String payload) {
        Socket raw = null;
        SSLSocket ssl = null;
        try {
            raw = new Socket();
            raw.connect(new InetSocketAddress(InetAddress.getByName(ip), 443), 8000);
            raw.setSoTimeout(30000);

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            ssl = (SSLSocket) factory.createSocket(raw, host, 443, true);
            SSLParameters params = ssl.getSSLParameters();
            params.setServerNames(Collections.singletonList(new SNIHostName(host)));
            ssl.setSSLParameters(params);
            ssl.startHandshake();

            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                throw new SecurityException("TLS hostname mismatch");
            }

            byte[] bodyBytes = payload.getBytes(StandardCharsets.UTF_8);
            StringBuilder req = new StringBuilder();
            req.append("POST ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append("\r\n");
            req.append("User-Agent: Termon/1.0\r\n");
            req.append("Content-Type: application/json; charset=UTF-8\r\n");
            req.append("Accept: application/json\r\n");
            req.append("Accept-Encoding: identity\r\n");
            req.append("Connection: close\r\n");
            if (workerKey != null && !workerKey.isEmpty()) {
                req.append("Authorization: Bearer ").append(workerKey).append("\r\n");
                req.append("X-API-Key: ").append(workerKey).append("\r\n");
            }
            req.append("Content-Length: ").append(bodyBytes.length).append("\r\n\r\n");

            OutputStream os = ssl.getOutputStream();
            os.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            os.write(bodyBytes);
            os.flush();

            InputStream is = new BufferedInputStream(ssl.getInputStream());
            ByteArrayOutputStream rawResp = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                if (rawResp.size() + n > 4 * 1024 * 1024) break;
                rawResp.write(buf, 0, n);
            }

            byte[] all = rawResp.toByteArray();
            int split = findHeaderEnd(all);
            if (split < 0) return null;
            String headers = new String(all, 0, split, StandardCharsets.ISO_8859_1);
            byte[] respBody = new byte[all.length - (split + 4)];
            System.arraycopy(all, split + 4, respBody, 0, respBody.length);

            int statusCode = parseStatusCode(headers);
            String bodyStr = headers.toLowerCase().contains("transfer-encoding: chunked")
                ? decodeChunked(respBody)
                : new String(respBody, StandardCharsets.UTF_8);
            if (statusCode >= 200 && statusCode < 300) return extractText(bodyStr);
            lastError = "HTTP " + statusCode;
        } catch (Exception e) {
            lastError = e.getClass().getSimpleName();
        } finally {
            try { if (ssl != null) ssl.close(); } catch (Exception ignored) {}
            try { if (raw != null) raw.close(); } catch (Exception ignored) {}
        }
        return null;
    }

    private int findHeaderEnd(byte[] data) {
        for (int i = 0; i <= data.length - 4; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') return i;
        }
        return -1;
    }

    private int parseStatusCode(String headers) {
        try {
            int firstSpace = headers.indexOf(' ');
            if (firstSpace > 0 && firstSpace + 4 <= headers.length()) {
                return Integer.parseInt(headers.substring(firstSpace + 1, firstSpace + 4).trim());
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private String decodeChunked(byte[] data) {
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

    private String extractText(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(trimmed);
            recordUsageFromOpenAiJson(obj);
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
                            lastProviderError = "Model kehabisan token saat berpikir. Coba kirim ulang atau pilih model lebih ringan.";
                            return null;
                        }
                    }
                }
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

            URL url = validateEndpointUrl(urlStr);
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
            String raw = readAll(conn.getInputStream());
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
        lastProviderError = "";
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
            lastProviderError = "API Key belum diatur.";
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
            lastProviderError = "Provider ini belum mendukung pembuatan gambar.";
            return null;
        }
        RequestToken prev = CURRENT_TOKEN.get();
        RequestToken token = beginRequestToken();
        try {
            JSONObject body = new JSONObject();
            String imgModel = (model != null && (model.toLowerCase().contains("image") || model.toLowerCase().contains("seedream") || model.toLowerCase().contains("dall-e") || model.toLowerCase().contains("banana")))
                ? model : "dall-e-3";
            body.put("model", imgModel);
            body.put("prompt", prompt.trim());
            body.put("n", 1);
            body.put("response_format", "b64_json");

            String raw = postJson(baseUrl + "/images/generations", body.toString(), "Authorization", "Bearer " + apiKey);
            byte[] imgBytes = extractImageBytesFromResponse(raw);
            if (imgBytes == null) {
                body.remove("response_format");
                raw = postJson(baseUrl + "/images/generations", body.toString(), "Authorization", "Bearer " + apiKey);
                imgBytes = extractImageBytesFromResponse(raw);
            }
            if (imgBytes == null || imgBytes.length < 200) {
                if (lastProviderError.isEmpty()) lastProviderError = "Model aktif tidak mengembalikan data gambar. Pilih model gambar (mis. seedream / gemini-image).";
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
            lastProviderError = CodebaseIntelligence.redactSecrets(e.getClass().getSimpleName() + ": " + e.getMessage());
            return null;
        } finally {
            endRequestToken(token, prev);
        }
    }

    private byte[] extractImageBytesFromResponse(String raw) {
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
                        URL imgUrl = validateEndpointUrl(urlStr);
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
