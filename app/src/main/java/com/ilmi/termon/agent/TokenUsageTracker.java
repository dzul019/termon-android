package com.ilmi.termon.agent;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;

public class TokenUsageTracker {
    private static final String PREFS = "termon_token_usage_v1";
    private static final String KEY_TOTAL_IN = "total_in";
    private static final String KEY_TOTAL_OUT = "total_out";
    private static final String KEY_SESSION_IN = "session_in";
    private static final String KEY_SESSION_OUT = "session_out";
    private static final String KEY_TOTAL_COST_MICRO_IDR = "total_cost_micro_idr";
    private static final String KEY_EXACT_COUNT = "exact_api_count";
    private static final String KEY_CACHE_READ_TOTAL = "cache_read_total";
    private static final double IDR_PER_USD = 16200.0;
    private static final Object LOCK = new Object();

    public static void recordExact(Context ctx, String modelId, int promptTokens, int completionTokens) {
        recordExact(ctx, modelId, promptTokens, completionTokens, 0, 0);
    }

    public static void recordExact(Context ctx, String modelId, int promptTokens, int completionTokens, int cacheReadTokens, int cacheCreateTokens) {
        if (ctx == null) return;
        int inTok = Math.max(0, promptTokens);
        int outTok = Math.max(0, completionTokens);
        if (inTok == 0 && outTok == 0) return;
        int cachedRead = Math.max(0, Math.min(inTok, cacheReadTokens));
        int cachedCreate = Math.max(0, cacheCreateTokens);
        int uncachedIn = Math.max(0, inTok - cachedRead);
        double[] rates = ratesUsdPerMillion(modelId);
        double usd = (uncachedIn / 1_000_000.0) * rates[0]
            + (cachedRead / 1_000_000.0) * (rates[0] * 0.10)
            + (cachedCreate / 1_000_000.0) * (rates[0] * 0.25)
            + (outTok / 1_000_000.0) * rates[1];
        long microIdr = Math.round(usd * IDR_PER_USD * 1000.0);
        synchronized (LOCK) {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit()
                .putLong(KEY_TOTAL_IN, sp.getLong(KEY_TOTAL_IN, 0L) + inTok)
                .putLong(KEY_TOTAL_OUT, sp.getLong(KEY_TOTAL_OUT, 0L) + outTok)
                .putLong(KEY_SESSION_IN, sp.getLong(KEY_SESSION_IN, 0L) + inTok)
                .putLong(KEY_SESSION_OUT, sp.getLong(KEY_SESSION_OUT, 0L) + outTok)
                .putLong(KEY_TOTAL_COST_MICRO_IDR, sp.getLong(KEY_TOTAL_COST_MICRO_IDR, 0L) + microIdr)
                .putLong(KEY_EXACT_COUNT, sp.getLong(KEY_EXACT_COUNT, 0L) + 1L)
                .putLong(KEY_CACHE_READ_TOTAL, sp.getLong(KEY_CACHE_READ_TOTAL, 0L) + cachedRead)
                .apply();
        }
    }

    public static void record(Context ctx, int promptChars, int completionChars) {
        record(ctx, "", promptChars, completionChars);
    }

    public static void record(Context ctx, String modelId, int promptChars, int completionChars) {
        if (ctx == null) return;
        int inTok = Math.max(1, promptChars / 4);
        int outTok = Math.max(1, completionChars / 4);
        double[] rates = ratesUsdPerMillion(modelId);
        double usd = (inTok / 1_000_000.0) * rates[0] + (outTok / 1_000_000.0) * rates[1];
        long microIdr = Math.round(usd * IDR_PER_USD * 1000.0);
        synchronized (LOCK) {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit()
                .putLong(KEY_TOTAL_IN, sp.getLong(KEY_TOTAL_IN, 0L) + inTok)
                .putLong(KEY_TOTAL_OUT, sp.getLong(KEY_TOTAL_OUT, 0L) + outTok)
                .putLong(KEY_SESSION_IN, sp.getLong(KEY_SESSION_IN, 0L) + inTok)
                .putLong(KEY_SESSION_OUT, sp.getLong(KEY_SESSION_OUT, 0L) + outTok)
                .putLong(KEY_TOTAL_COST_MICRO_IDR, sp.getLong(KEY_TOTAL_COST_MICRO_IDR, 0L) + microIdr)
                .apply();
        }
    }

    private static double[] ratesUsdPerMillion(String modelId) {
        String m = modelId == null ? "" : modelId.toLowerCase(Locale.US);
        if (m.contains(":free") || (m.contains("llama-3") && m.contains("groq"))) return new double[]{0.0, 0.0};
        if (m.contains("claude") && m.contains("opus")) return new double[]{15.0, 75.0};
        if (m.contains("claude") && m.contains("sonnet")) return new double[]{3.0, 15.0};
        if (m.contains("claude") && m.contains("haiku")) return new double[]{0.80, 4.0};
        if (m.contains("gemini") && m.contains("pro")) return new double[]{1.25, 10.0};
        if (m.contains("gemini") && m.contains("flash")) return new double[]{0.15, 0.60};
        if (m.contains("gpt-4o-mini") || m.contains("o3-mini") || m.contains("o4-mini") || m.contains("gpt-4.1-mini")) return new double[]{0.15, 0.60};
        if (m.contains("gpt-4o") || m.contains("gpt-4.1") || m.contains("gpt-5")) return new double[]{2.50, 10.0};
        if (m.contains("o1") || m.contains("o3")) return new double[]{10.0, 40.0};
        if (m.contains("deepseek") && (m.contains("r1") || m.contains("reasoner"))) return new double[]{0.55, 2.19};
        if (m.contains("deepseek")) return new double[]{0.27, 1.10};
        if (m.contains("qwen")) return new double[]{0.20, 0.60};
        return new double[]{0.30, 1.20};
    }

    public static void resetSession(Context ctx) {
        if (ctx == null) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_SESSION_IN, 0L).putLong(KEY_SESSION_OUT, 0L).apply();
    }

    public static String getCompactSummary(Context ctx) {
        if (ctx == null) return "0 tok · Rp0";
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long tin = sp.getLong(KEY_TOTAL_IN, 0L);
        long tout = sp.getLong(KEY_TOTAL_OUT, 0L);
        long total = tin + tout;
        long microIdr = sp.getLong(KEY_TOTAL_COST_MICRO_IDR, -1L);
        long estRp;
        if (microIdr >= 0L) {
            estRp = Math.round(microIdr / 1000.0);
        } else {
            double estUsd = (tin / 1_000_000.0) * 0.30 + (tout / 1_000_000.0) * 1.20;
            estRp = Math.round(estUsd * IDR_PER_USD);
        }
        long cacheRead = sp.getLong(KEY_CACHE_READ_TOTAL, 0L);
        long savedEst = ToolOutputCompressor.getTotalSavedTokensEstimate();
        String prefix = sp.getLong(KEY_EXACT_COUNT, 0L) > 0L ? "Rp" : "~Rp";
        String base = formatCount(total) + " tok · " + prefix + String.format(Locale.US, "%,d", estRp);
        if (cacheRead > 0L) {
            base += " · cache " + formatCount(cacheRead);
        }
        if (savedEst > 0L) {
            base += " · hemat " + formatCount(savedEst);
        }
        return base;
    }

    private static String formatCount(long n) {
        if (n >= 1_000_000L) return String.format(Locale.US, "%.1fM", n / 1_000_000.0);
        if (n >= 1_000L) return String.format(Locale.US, "%.1fk", n / 1_000.0);
        return String.valueOf(n);
    }
}
