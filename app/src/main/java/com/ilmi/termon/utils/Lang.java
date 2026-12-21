package com.ilmi.termon.utils;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import java.util.Locale;

public final class Lang {
    private Lang() {}

    private static Locale resolveLocale(Context ctx) {
        Locale loc = null;
        if (ctx != null) {
            try {
                Configuration cfg = ctx.getResources().getConfiguration();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !cfg.getLocales().isEmpty()) {
                    loc = cfg.getLocales().get(0);
                } else {
                    loc = cfg.locale;
                }
            } catch (Throwable ignored) {}
        }
        if (loc == null) {
            loc = Locale.getDefault();
        }
        return loc;
    }

    public static String getCode(Context ctx) {
        Locale loc = resolveLocale(ctx);
        if (loc == null) return "en";
        String lang = loc.getLanguage();
        if ("in".equalsIgnoreCase(lang) || "id".equalsIgnoreCase(lang)) return "id";
        if ("pt".equalsIgnoreCase(lang)) return "pt-BR";
        return "en";
    }

    public static boolean isIndonesian(Context ctx) {
        return "id".equals(getCode(ctx));
    }

    public static boolean isIndonesian() {
        Locale loc = Locale.getDefault();
        if (loc == null) return false;
        String lang = loc.getLanguage();
        return "in".equalsIgnoreCase(lang) || "id".equalsIgnoreCase(lang);
    }

    public static boolean isPortuguese(Context ctx) {
        return "pt-BR".equals(getCode(ctx));
    }

    public static boolean isPortuguese() {
        Locale loc = Locale.getDefault();
        return loc != null && "pt".equalsIgnoreCase(loc.getLanguage());
    }

    public static String t(Context ctx, String en, String id) {
        return isIndonesian(ctx) ? id : en;
    }

    public static String t(Context ctx, String en, String id, String ptBr) {
        String code = getCode(ctx);
        if ("id".equals(code)) return id;
        if ("pt-BR".equals(code)) return ptBr != null && !ptBr.isEmpty() ? ptBr : en;
        return en;
    }

    public static String t(String en, String id) {
        return isIndonesian() ? id : en;
    }

    public static String t(String en, String id, String ptBr) {
        if (isIndonesian()) return id;
        if (isPortuguese()) return ptBr != null && !ptBr.isEmpty() ? ptBr : en;
        return en;
    }
}
