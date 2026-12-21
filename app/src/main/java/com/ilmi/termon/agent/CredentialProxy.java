package com.ilmi.termon.agent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class CredentialProxy {
    private static final String TOKEN_PREFIX = "[[CRED_REF_";
    private static final String TOKEN_SUFFIX = "]]";
    private static final int MAX_ENTRIES = 64;
    private static final AtomicInteger COUNTER = new AtomicInteger(1);
    private static final ConcurrentHashMap<String, String> TOKEN_TO_SECRET = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> SECRET_TO_TOKEN = new ConcurrentHashMap<>();

    private CredentialProxy() {
    }

    public static String registerSecret(String rawSecret) {
        if (rawSecret == null) return "";
        String trimmed = rawSecret.trim();
        if (trimmed.length() < 8) return "";
        String existing = SECRET_TO_TOKEN.get(trimmed);
        if (existing != null) return existing;
        if (TOKEN_TO_SECRET.size() >= MAX_ENTRIES) {
            clear();
        }
        String token = TOKEN_PREFIX + COUNTER.getAndIncrement() + TOKEN_SUFFIX;
        String prev = SECRET_TO_TOKEN.putIfAbsent(trimmed, token);
        if (prev != null) return prev;
        TOKEN_TO_SECRET.put(token, trimmed);
        return token;
    }

    public static String injectForExecution(String command) {
        if (command == null || command.isEmpty() || !command.contains(TOKEN_PREFIX)) {
            return command;
        }
        String out = command;
        for (Map.Entry<String, String> entry : TOKEN_TO_SECRET.entrySet()) {
            String tok = entry.getKey();
            if (out.contains(tok)) {
                out = out.replace(tok, entry.getValue());
            }
        }
        return out;
    }

    public static String sanitizeForContext(String text) {
        if (text == null || text.isEmpty()) return "";
        String out = text;
        for (Map.Entry<String, String> entry : SECRET_TO_TOKEN.entrySet()) {
            String secret = entry.getKey();
            if (!secret.isEmpty() && out.contains(secret)) {
                out = out.replace(secret, entry.getValue());
            }
        }
        out = CodebaseIntelligence.redactSecrets(out);
        out = SentinelPolicy.redactSensitiveUrls(out);
        return out;
    }

    public static boolean containsSurrogate(String text) {
        return text != null && text.contains(TOKEN_PREFIX);
    }

    public static int size() {
        return TOKEN_TO_SECRET.size();
    }

    public static void clear() {
        TOKEN_TO_SECRET.clear();
        SECRET_TO_TOKEN.clear();
        COUNTER.set(1);
    }
}
