package com.ilmi.termon.agent;

import android.content.Context;
import android.content.SharedPreferences;
import com.ilmi.termon.Logger;
import java.util.ArrayList;
import java.util.List;
import java.util.Iterator;
import java.util.Locale;

public class SmartMemory {
    private static volatile SharedPreferences prefs;
    private static final String KEY_PERMANENT = "permanent_memory";
    private static final String KEY_SHORT_TERM = "short_term_memory";
    private static final String KEY_USER_NAME = "user_name";

    public static void init(Context ctx) {
        if (ctx == null) return;
        prefs = ctx.getSharedPreferences("smart_memory", Context.MODE_PRIVATE);
        cleanupExpired();
    }

    public static void saveUserName(String name) {
        if (prefs == null || name == null) return;
        prefs.edit().putString(KEY_USER_NAME, name).apply();
    }

    public static String getUserName() {
        if (prefs == null) return "User";
        return prefs.getString(KEY_USER_NAME, "User");
    }

    public static void savePermanent(String key, String value) {
        if (prefs == null || key == null) return;
        prefs.edit().putString(key, value).apply();
    }

    public static String getPermanent(String key) {
        if (prefs == null || key == null) return "";
        return prefs.getString(key, "");
    }

    public static synchronized void addShortTerm(String memory) {
        if (prefs == null || memory == null || memory.isEmpty()) return;
        memory = memory.replace("\r", " ").replace("\n", " ").trim();
        if (memory.isEmpty()) return;

        List<String> memories = getShortTermList();
        memories.add(System.currentTimeMillis() + "|" + extractImportantPoint(memory));

        if(memories.size() > 100) {
            memories.remove(0);
        }

        saveShortTermList(memories);
    }

    public static synchronized void cleanupExpired() {
        if (prefs == null) return;
        long now = System.currentTimeMillis();
        List<String> memories = getShortTermList();
        Iterator<String> it = memories.iterator();

        while(it.hasNext()) {
            String mem = it.next();
            String[] parts = mem.split("\\|", 2);
            if(parts.length > 1) {
                try {
                    long time = Long.parseLong(parts[0]);
                    if(now - time > 4 * 24 * 60 * 60 * 1000L) {
                        it.remove();
                    }
                } catch(Exception e) {
                    Logger.add("[Smart] Clean error: " + e.getMessage());
                }
            }
        }

        saveShortTermList(memories);
    }

    public static String extractImportantPoint(String text) {
        if (text == null) return "";
        text = text.toLowerCase(Locale.ROOT);

        if(text.contains("nama") || text.contains("anggil") || text.contains("panggil")) {
            return "Nama user diperbarui";
        }
        if(text.contains("bypass")) {
            return "Preferensi bypass charging";
        }
        if(text.contains("gaming") || text.contains("game")) {
            return "Mode gaming sering digunakan";
        }
        if(text.contains("cool")) {
            return "Preferensi mode cool";
        }
        if(text.contains("performance")) {
            return "Preferensi performa tinggi";
        }

        if(text.length() > 50) {
            return text.substring(0, 47) + "...";
        }
        return text;
    }

    public static String getSummary() {
        List<String> memories = getShortTermList();
        if(memories.isEmpty()) return "";

        int count = Math.min(memories.size(), 5);
        StringBuilder sb = new StringBuilder();

        for(int i = memories.size() - count; i < memories.size(); i++) {
            String[] parts = memories.get(i).split("\\|", 2);
            if(parts.length > 1) {
                String ts = "";
                try { ts = CortexMemory.formatMemTs(Long.parseLong(parts[0])); } catch (Exception ignored) {}
                sb.append("- ").append(ts).append(parts[1]).append("\n");
            }
        }

        return sb.toString();
    }

    public static String buildContext() {
        String name = getUserName();
        String summary = getSummary();

        String context = "Nama user: " + name + "\n";
        if(!summary.isEmpty()) {
            context += "Pola penggunaan:\n" + summary;
        }
        return context;
    }

    private static List<String> getShortTermList() {
        if (prefs == null) return new ArrayList<>();
        String data = prefs.getString(KEY_SHORT_TERM, "");
        List<String> list = new ArrayList<>();
        if(!data.isEmpty()) {
            for(String s : data.split("\\n")) {
                if(!s.isEmpty()) list.add(s);
            }
        }
        return list;
    }

    private static void saveShortTermList(List<String> list) {
        if (prefs == null || list == null) return;
        StringBuilder sb = new StringBuilder();
        for(String s : list) {
            sb.append(s).append("\n");
        }
        prefs.edit().putString(KEY_SHORT_TERM, sb.toString()).apply();
    }
}
