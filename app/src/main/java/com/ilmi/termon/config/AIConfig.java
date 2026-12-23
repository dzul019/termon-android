package com.ilmi.termon.config;

import android.content.Context;
import android.content.SharedPreferences;
import com.ilmi.termon.security.SecurePrefs;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AIConfig {
    public static final int MODE_HYBRID = 2;
    public static int CURRENT_MODE = MODE_HYBRID;
    public static final String DEFAULT_API_URL = "https://openrouter.ai/api/v1/chat/completions";
    private static final String PREFS_NAME = "termon_ai_prefs";

    public static final String PROVIDER_FREE = "free";
    public static final String PROVIDER_GEMINI = "gemini";
    public static final String PROVIDER_OPENAI = "openai";
    public static final String PROVIDER_CLAUDE = "claude";
    public static final String PROVIDER_OPENROUTER = "openrouter";
    public static final String PROVIDER_DEEPSEEK = "deepseek";
    public static final String PROVIDER_GROQ = "groq";
    public static final String PROVIDER_CUSTOM = "custom";

    public static final String[] ALL_PROVIDERS = {
        PROVIDER_GEMINI, PROVIDER_GROQ, PROVIDER_OPENROUTER, PROVIDER_OPENAI,
        PROVIDER_CLAUDE, PROVIDER_DEEPSEEK, PROVIDER_CUSTOM
    };

    public static volatile String USER_PROVIDER = PROVIDER_GEMINI;
    public static volatile String USER_API_KEY = "";
    public static volatile String USER_MODEL = "gemini-2.5-flash";
    public static volatile String USER_BASE_URL = "";
    public static volatile String USER_SYSTEM_PROMPT = "";

    public static volatile boolean AI_ENABLED = true;
    public static volatile String THINKING_LEVEL = "medium";
    public static volatile boolean WEB_SEARCH_ENABLED = false;
    public static volatile float STYLE_TEMPERATURE = 0.7f;
    public static volatile boolean IMAGE_GEN_MODE = false;
    private static volatile SecurePrefs cachedVault;
    private static final Object CONFIG_LOCK = new Object();

    public static final class Snapshot {
        public final boolean aiEnabled;
        public final boolean cortexEnabled;
        public final String provider;
        public final String apiKey;
        public final String model;
        public final String baseUrl;
        public final String systemPrompt;
        public final String thinkingLevel;
        public final boolean webSearchEnabled;
        public final float styleTemperature;
        public final boolean imageGenMode;

        public Snapshot(boolean aiEnabled, boolean cortexEnabled, String provider, String apiKey,
                        String model, String baseUrl, String systemPrompt, String thinkingLevel,
                        boolean webSearchEnabled, float styleTemperature, boolean imageGenMode) {
            this.aiEnabled = aiEnabled;
            this.cortexEnabled = cortexEnabled;
            this.provider = provider != null ? provider : "";
            this.apiKey = apiKey != null ? apiKey : "";
            this.model = model != null ? model : "";
            this.baseUrl = baseUrl != null ? baseUrl : "";
            this.systemPrompt = systemPrompt != null ? systemPrompt : "";
            this.thinkingLevel = thinkingLevel != null ? thinkingLevel : "medium";
            this.webSearchEnabled = webSearchEnabled;
            this.styleTemperature = styleTemperature;
            this.imageGenMode = imageGenMode;
        }
    }

    public static Snapshot getSnapshot() {
        synchronized (CONFIG_LOCK) {
            return new Snapshot(
                AI_ENABLED,
                CORTEX_ENABLED,
                USER_PROVIDER,
                USER_API_KEY,
                USER_MODEL,
                USER_BASE_URL,
                USER_SYSTEM_PROMPT,
                THINKING_LEVEL,
                WEB_SEARCH_ENABLED,
                STYLE_TEMPERATURE,
                IMAGE_GEN_MODE
            );
        }
    }

    public static void applySnapshot(Snapshot snap) {
        if (snap == null) return;
        synchronized (CONFIG_LOCK) {
            AI_ENABLED = snap.aiEnabled;
            CORTEX_ENABLED = snap.cortexEnabled;
            USER_PROVIDER = snap.provider;
            USER_API_KEY = snap.apiKey;
            USER_MODEL = snap.model;
            USER_BASE_URL = snap.baseUrl;
            USER_SYSTEM_PROMPT = snap.systemPrompt;
            THINKING_LEVEL = snap.thinkingLevel;
            WEB_SEARCH_ENABLED = snap.webSearchEnabled;
            STYLE_TEMPERATURE = snap.styleTemperature;
            IMAGE_GEN_MODE = snap.imageGenMode;
        }
    }

    public static boolean modelSupportsThinking(String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) return false;
        String m = modelId.toLowerCase();
        if (m.contains("image") || m.contains("seedream") || m.contains("nano-banana")
            || m.contains("eleven") || m.contains("heygen") || m.contains("scribe")
            || m.contains("tts") || m.contains("whisper") || m.contains("dall-e")
            || m.contains("embed") || m.contains("moderation")
            || m.contains("gemma") || m.contains("gpt-3.5") || m.contains("llama-3.1")) {
            return false;
        }
        return true;
    }
    public static volatile boolean CORTEX_ENABLED = true;

    public static final String[] AVAILABLE_MODELS = {
        "openrouter/free",
        "gemini-2.5-flash",
        "gpt-4o-mini",
        "claude-sonnet-4-5"
    };

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static void load(Context ctx) {
        if (ctx == null) return;
        synchronized (CONFIG_LOCK) {
            SharedPreferences p = prefs(ctx);
            boolean aiEnabled = p.getBoolean("ai_enabled", true);
            boolean cortexEnabled = p.getBoolean("cortex_enabled", true);
            String sysPrompt = p.getString("user_system_prompt", "");
            if (sysPrompt == null) sysPrompt = "";
            String prov = p.contains("user_provider")
                ? p.getString("user_provider", "")
                : PROVIDER_GEMINI;
            if (prov == null) prov = "";
            prov = prov.trim();
            String legacyKey = p.getString("user_api_key", "");
            String legacyModel = p.getString("user_model", "openrouter/free");
            String legacyBase = p.getString("user_base_url", "");

            if (legacyKey != null && !legacyKey.isEmpty()) {
                SharedPreferences.Editor ed = p.edit().remove("user_api_key");
                if (!prov.isEmpty() && !PROVIDER_FREE.equals(prov)) {
                    if (vault(ctx).getString("key_" + prov, "").isEmpty()) {
                        vault(ctx).putString("key_" + prov, legacyKey);
                    }
                    if (p.getString("model_" + prov, "").isEmpty()) {
                        ed.putString("model_" + prov, legacyModel)
                            .putString("base_" + prov, legacyBase);
                    }
                }
                ed.apply();
            }

            String apiKey;
            String model;
            String baseUrl;
            if (PROVIDER_FREE.equals(prov)) {
                apiKey = "";
                model = "openrouter/free";
                baseUrl = "";
            } else if (prov.isEmpty()) {
                apiKey = "";
                model = "";
                baseUrl = "";
            } else {
                apiKey = getKeyForProvider(ctx, prov);
                model = getModelForProvider(ctx, prov);
                baseUrl = getBaseUrlForProvider(ctx, prov);
            }

            AI_ENABLED = aiEnabled;
            CORTEX_ENABLED = cortexEnabled;
            USER_SYSTEM_PROMPT = sysPrompt;
            USER_PROVIDER = prov;
            USER_API_KEY = apiKey;
            USER_MODEL = model;
            USER_BASE_URL = baseUrl;
        }
    }

    public static void save(Context ctx) {
        if (ctx == null) return;
        synchronized (CONFIG_LOCK) {
            String prov = USER_PROVIDER != null ? USER_PROVIDER.trim() : "";
            String key = USER_API_KEY != null ? USER_API_KEY : "";
            String model = USER_MODEL != null ? USER_MODEL : "";
            String baseUrl = USER_BASE_URL != null ? USER_BASE_URL : "";
            String sysPrompt = USER_SYSTEM_PROMPT != null ? USER_SYSTEM_PROMPT : "";
            SharedPreferences.Editor ed = prefs(ctx).edit()
                .putBoolean("ai_enabled", AI_ENABLED)
                .putBoolean("cortex_enabled", CORTEX_ENABLED)
                .putString("user_provider", prov)
                .remove("user_api_key")
                .putString("user_model", model)
                .putString("user_base_url", baseUrl)
                .putString("user_system_prompt", sysPrompt);
            if (!prov.isEmpty() && !PROVIDER_FREE.equals(prov)) {
                vault(ctx).putString("key_" + prov, key);
                if (!model.isEmpty()) {
                    ed.putString("model_" + prov, model);
                }
                ed.putString("base_" + prov, baseUrl);
            }
            ed.apply();
        }
    }

    private static SecurePrefs vault(Context ctx) {
        SecurePrefs v = cachedVault;
        if (v == null) {
            synchronized (AIConfig.class) {
                v = cachedVault;
                if (v == null) {
                    v = new SecurePrefs(ctx.getApplicationContext(), "termon_ai_vault");
                    cachedVault = v;
                }
            }
        }
        return v;
    }

    public static String getKeyForProvider(Context ctx, String provider) {
        if (ctx == null || provider == null || PROVIDER_FREE.equals(provider)) return "";
        String enc = vault(ctx).getString("key_" + provider, "");
        if (enc != null && !enc.isEmpty()) return enc;
        String legacy = prefs(ctx).getString("key_" + provider, "");
        if (legacy != null && !legacy.isEmpty()) {
            vault(ctx).putString("key_" + provider, legacy);
            prefs(ctx).edit().remove("key_" + provider).apply();
            return legacy;
        }
        return "";
    }

    public static void setKeyForProvider(Context ctx, String provider, String key) {
        if (ctx == null || provider == null || PROVIDER_FREE.equals(provider)) return;
        vault(ctx).putString("key_" + provider, key != null ? key.trim() : "");
        prefs(ctx).edit().remove("key_" + provider).remove("user_api_key").apply();
    }

    public static String getGithubToken(Context ctx) {
        if (ctx == null) return "";
        String enc = vault(ctx).getString("github_token", "");
        if (enc != null && !enc.isEmpty()) return enc;
        SharedPreferences legacySp = ctx.getApplicationContext().getSharedPreferences("termon_github_prefs", Context.MODE_PRIVATE);
        String legacy = legacySp.getString("token", "");
        if (legacy != null && !legacy.isEmpty()) {
            vault(ctx).putString("github_token", legacy.trim());
            legacySp.edit().clear().apply();
            return legacy.trim();
        }
        return "";
    }

    public static void setGithubToken(Context ctx, String token) {
        if (ctx == null) return;
        vault(ctx).putString("github_token", token != null ? token.trim() : "");
        ctx.getApplicationContext().getSharedPreferences("termon_github_prefs", Context.MODE_PRIVATE).edit().clear().apply();
    }

    public static String getModelForProvider(Context ctx, String provider) {
        if (ctx == null || provider == null) return "";
        String saved = prefs(ctx).getString("model_" + provider, "");
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        String[] defs = getModelsForProvider(provider);
        return defs.length > 0 ? defs[0] : "";
    }

    public static void setModelForProvider(Context ctx, String provider, String model) {
        if (ctx == null || provider == null || model == null || model.trim().isEmpty()) return;
        prefs(ctx).edit().putString("model_" + provider, model.trim()).apply();
    }

    public static String getBaseUrlForProvider(Context ctx, String provider) {
        if (ctx == null || provider == null) return "";
        return prefs(ctx).getString("base_" + provider, "");
    }

    public static void setBaseUrlForProvider(Context ctx, String provider, String baseUrl) {
        if (ctx == null || provider == null) return;
        prefs(ctx).edit().putString("base_" + provider, baseUrl != null ? baseUrl.trim() : "").apply();
    }

    public static void selectProvider(Context ctx, String provider) {
        if (ctx == null || provider == null) return;
        synchronized (CONFIG_LOCK) {
            String prov = provider.trim();
            String apiKey;
            String model;
            String baseUrl;
            if (PROVIDER_FREE.equals(prov)) {
                apiKey = "";
                model = "openrouter/free";
                baseUrl = "";
            } else if (prov.isEmpty()) {
                apiKey = "";
                model = "";
                baseUrl = "";
            } else {
                apiKey = getKeyForProvider(ctx, prov);
                model = getModelForProvider(ctx, prov);
                baseUrl = getBaseUrlForProvider(ctx, prov);
            }
            USER_PROVIDER = prov;
            USER_API_KEY = apiKey;
            USER_MODEL = model;
            USER_BASE_URL = baseUrl;
            save(ctx);
        }
    }

    public static List<String> getConfiguredProviders(Context ctx) {
        List<String> list = new ArrayList<>();
        if (ctx == null) return list;
        for (String p : ALL_PROVIDERS) {
            if (PROVIDER_FREE.equals(p)) continue;
            if (!getKeyForProvider(ctx, p).trim().isEmpty()) {
                list.add(p);
            }
        }
        return list;
    }

    public static String detectProviderFromKey(String key) {
        if (key == null) return PROVIDER_FREE;
        String k = key.trim();
        if (k.isEmpty()) return PROVIDER_FREE;
        if (k.startsWith("AIza") || k.startsWith("AQ.")) return PROVIDER_GEMINI;
        if (k.startsWith("sk-ant-")) return PROVIDER_CLAUDE;
        if (k.startsWith("sk-or-")) return PROVIDER_OPENROUTER;
        if (k.startsWith("gsk_")) return PROVIDER_GROQ;
        if (k.startsWith("sk-")) return PROVIDER_OPENAI;
        return PROVIDER_CUSTOM;
    }

    public static String getEffectiveProvider() {
        synchronized (CONFIG_LOCK) {
            if (USER_API_KEY == null || USER_API_KEY.trim().isEmpty()) {
                return "";
            }
            if (USER_PROVIDER == null || USER_PROVIDER.isEmpty() || PROVIDER_FREE.equals(USER_PROVIDER)) {
                String det = detectProviderFromKey(USER_API_KEY);
                return PROVIDER_FREE.equals(det) ? "" : det;
            }
            return USER_PROVIDER;
        }
    }

    public static String[] getModelsForProvider(String provider) {
        if (PROVIDER_GEMINI.equals(provider)) {
            return new String[]{
                "gemini-2.5-flash",
                "gemini-2.5-pro",
                "gemma-3-27b-it",
                "gemini-2.0-flash"
            };
        }
        if (PROVIDER_OPENAI.equals(provider)) {
            return new String[]{
                "gpt-4.1-mini",
                "gpt-4.1",
                "o4-mini",
                "gpt-4o-mini",
                "gpt-4o"
            };
        }
        if (PROVIDER_CLAUDE.equals(provider)) {
            return new String[]{
                "claude-sonnet-4-5",
                "claude-opus-4-1",
                "claude-3-7-sonnet-latest",
                "claude-3-5-haiku-latest"
            };
        }
        if (PROVIDER_OPENROUTER.equals(provider)) {
            return new String[]{
                "openrouter/free",
                "google/gemma-3-27b-it:free",
                "qwen/qwen3-235b-a22b:free",
                "deepseek/deepseek-r1:free",
                "meta-llama/llama-3.3-70b-instruct:free",
                "google/gemini-2.5-pro",
                "google/gemini-2.5-flash",
                "anthropic/claude-sonnet-4",
                "openai/gpt-4o-mini"
            };
        }
        if (PROVIDER_DEEPSEEK.equals(provider)) {
            return new String[]{"deepseek-chat", "deepseek-reasoner"};
        }
        if (PROVIDER_GROQ.equals(provider)) {
            return new String[]{
                "openai/gpt-oss-120b",
                "openai/gpt-oss-20b",
                "qwen/qwen3-32b",
                "llama-3.3-70b-versatile",
                "meta-llama/llama-4-scout-17b-16e-instruct",
                "moonshotai/kimi-k2-instruct"
            };
        }
        if (PROVIDER_CUSTOM.equals(provider)) {
            return new String[0];
        }
        return new String[0];
    }

    public static String getActiveModelLabel() {
        String prov;
        String rawM;
        synchronized (CONFIG_LOCK) {
            prov = getEffectiveProvider();
            rawM = (USER_MODEL != null) ? USER_MODEL.trim() : "";
        }
        if (prov.isEmpty() || PROVIDER_FREE.equals(prov)) return "Atur API Key";
        String[] list = getModelsForProvider(prov);
        String fallback = list.length > 0 ? list[0] : "Pilih Model";
        if (rawM.isEmpty() || ("openrouter/free".equals(rawM) && !PROVIDER_OPENROUTER.equals(prov))) {
            return fallback;
        }
        String m = rawM;
        int slash = m.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < m.length()) m = m.substring(slash + 1);
        if (m.length() > 24) m = m.substring(0, 24);
        return m;
    }

    public static void saveCachedModels(Context ctx, String provider, List<String> models) {
        if (ctx == null || provider == null || provider.isEmpty() || models == null || models.isEmpty()) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (String m : models) {
                if (m != null && !m.trim().isEmpty()) arr.put(m.trim());
            }
            ctx.getApplicationContext().getSharedPreferences("termon_model_cache", Context.MODE_PRIVATE)
                .edit().putString("models_" + provider, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static List<String> getCachedModels(Context ctx, String provider) {
        List<String> out = new ArrayList<>();
        if (ctx == null || provider == null || provider.isEmpty()) return out;
        try {
            String raw = ctx.getApplicationContext().getSharedPreferences("termon_model_cache", Context.MODE_PRIVATE)
                .getString("models_" + provider, "");
            if (raw != null && !raw.isEmpty()) {
                org.json.JSONArray arr = new org.json.JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    String m = arr.optString(i, "").trim();
                    if (!m.isEmpty()) out.add(m);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static boolean useUserApi() {
        synchronized (CONFIG_LOCK) {
            return USER_API_KEY != null && !USER_API_KEY.trim().isEmpty();
        }
    }

    public static String getSystemLanguage() {
        String lang = Locale.getDefault().getLanguage();
        if (lang.startsWith("id") || lang.startsWith("in")) return "Indonesian (Bahasa Indonesia)";
        return "English";
    }

    public static String getSystemPrompt() {
        String lang = Locale.getDefault().getLanguage();
        if (lang.startsWith("id") || lang.startsWith("in")) {
            return "Kamu adalah Termon AI, asisten cerdas dalam Bahasa Indonesia.";
        }
        return "You are Termon AI, a smart assistant in English.";
    }

    public static final String SYSTEM_PROMPT = getSystemPrompt();

    private static final String PREFS_CTX_MAP = "termon_model_ctx_v1";
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> MODEL_CTX_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();

    public static void recordModelContextLength(Context ctx, String modelId, int contextTokens) {
        if (modelId == null || modelId.trim().isEmpty() || contextTokens < 2048 || contextTokens > 10_000_000) return;
        String key = modelId.trim().toLowerCase(Locale.US);
        MODEL_CTX_CACHE.put(key, contextTokens);
        if (ctx != null) {
            try {
                SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_CTX_MAP, Context.MODE_PRIVATE);
                if (sp.getAll().size() > 500 && !sp.contains(key)) return;
                sp.edit().putInt(key, contextTokens).apply();
            } catch (Throwable ignored) {}
        }
    }

    public static boolean isContextLengthFromApi(Context ctx, String modelId) {
        return getCachedApiContextLength(ctx, modelId) > 0;
    }

    private static int getCachedApiContextLength(Context ctx, String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) return 0;
        String key = modelId.trim().toLowerCase(Locale.US);
        Integer mem = MODEL_CTX_CACHE.get(key);
        if (mem != null && mem >= 2048) return mem;
        if (ctx != null) {
            try {
                SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_CTX_MAP, Context.MODE_PRIVATE);
                int stored = sp.getInt(key, 0);
                if (stored >= 2048) {
                    MODEL_CTX_CACHE.put(key, stored);
                    return stored;
                }
            } catch (Throwable ignored) {}
        }
        return 0;
    }

    public static int resolveContextWindowTokens(Context ctx, String modelId) {
        int apiVal = getCachedApiContextLength(ctx, modelId);
        if (apiVal >= 2048) return apiVal;
        String m = modelId == null ? "" : modelId.trim().toLowerCase(Locale.US);
        if (m.contains("gpt-6") || m.contains("luna")) return 1_100_000;
        if (m.contains("gemini")) return 1_048_576;
        if (m.contains("gpt-4.1")) return 1_047_576;
        if (m.contains("deepseek") && (m.contains("v4") || m.contains("1m") || m.contains("flash"))) return 1_000_000;
        if (m.contains("claude") && (m.contains("4") || m.contains("1m") || m.contains("haiku") || m.contains("sonnet") || m.contains("opus"))) return 1_000_000;
        if (m.contains("llama-4") || m.contains("llama4")) return 1_000_000;
        if (m.contains("gpt-5")) return 400_000;
        if (m.contains("claude")) return 200_000;
        if (m.contains("qwen")) return 131_072;
        if (m.contains("deepseek")) return 128_000;
        if (m.contains("gpt-4o") || m.contains("o1") || m.contains("o3") || m.contains("o4")) return 128_000;
        return 128_000;
    }
}
