package com.ilmi.termon.agent;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public class ChatSessionStore {
    private static final String PREFS = "termon_chat_sessions_v1";
    private static final String KEY_SESSIONS = "sessions_json";
    private static final String ARCHIVE_FILE = "chat_sessions.json.gz";
    private static final Object FILE_LOCK = new Object();
    private static final Object DISK_LOCK = new Object();
    private static final int MAX_CONTENT_CHARS = 16384;
    private static final int MAX_TRACE_CHARS = 32768;

    private static String truncateTracePreserveTools(String trace, int maxChars) {
        if (trace == null || trace.length() <= maxChars) return trace != null ? trace : "";
        String[] parts = trace.split(" -> ");
        java.util.List<String> list = new java.util.ArrayList<>(parts.length);
        int total = 0;
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            list.add(p);
            total += p.length() + 4;
        }
        while (total > maxChars && list.size() > 1) {
            int dropIdx = -1;
            for (int i = 0; i < list.size() - 1; i++) {
                if (list.get(i).startsWith("Berpikir:")) {
                    dropIdx = i;
                    break;
                }
            }
            if (dropIdx < 0) break;
            total -= (list.remove(dropIdx).length() + 4);
        }
        while (total > maxChars && list.size() > 1) {
            total -= (list.remove(0).length() + 4);
        }
        String joined = String.join(" -> ", list);
        if (joined.length() > maxChars) {
            joined = joined.substring(joined.length() - maxChars);
        }
        return joined;
    }
    private static List<Session> cachedSessions = null;
    private static boolean cacheLoaded = false;
    private static final java.util.concurrent.ExecutorService WRITE_EXEC =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "termon-chat-store-io");
            t.setDaemon(false);
            return t;
        });

    public static class MessageItem {
        public final String role;
        public final String content;
        public final String trace;
        public final String fileOut;
        public MessageItem(String role, String content, String trace, String fileOut) {
            this.role = role != null ? role : "assistant";
            this.content = content != null ? content : "";
            this.trace = trace != null ? trace : "";
            this.fileOut = fileOut != null ? fileOut : "";
        }
    }

    public static class Session {
        public String id;
        public String title;
        public long updatedAt;
        public final List<MessageItem> messages = new ArrayList<>();
    }

    private final SharedPreferences prefs;
    private final File archiveFile;

    public ChatSessionStore(Context ctx) {
        Context app = ctx.getApplicationContext();
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.archiveFile = new File(app.getFilesDir(), ARCHIVE_FILE);
        migrateLegacyIfNeeded();
    }

    private void migrateLegacyIfNeeded() {
        synchronized (FILE_LOCK) {
            if (!archiveFile.exists()) {
                String legacy = prefs.getString(KEY_SESSIONS, "");
                if (legacy != null && legacy.startsWith("[") && legacy.length() > 2) {
                    try (JsonReader reader = new JsonReader(new StringReader(legacy))) {
                        List<Session> parsed = parseSessions(reader);
                        if (!parsed.isEmpty()) {
                            List<Session> sorted = deepCopySessions(parsed);
                            Collections.sort(sorted, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
                            synchronized (DISK_LOCK) {
                                writeGzipAtomic(sorted);
                            }
                            if (archiveFile.exists() && archiveFile.length() > 0L) {
                                cachedSessions = sorted;
                                cacheLoaded = true;
                                prefs.edit().remove(KEY_SESSIONS).apply();
                            }
                        }
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private void backupCorruptArchive() {
        if (!archiveFile.exists() || archiveFile.length() == 0L) return;
        File parent = archiveFile.getParentFile();
        File bak = new File(parent, ARCHIVE_FILE + ".corrupt." + System.currentTimeMillis() + ".bak");
        try (FileInputStream fis = new FileInputStream(archiveFile);
             FileOutputStream fos = new FileOutputStream(bak)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.getFD().sync();
        } catch (Exception ignored) {}
    }

    private List<Session> parseSessions(JsonReader reader) throws IOException {
        List<Session> list = new ArrayList<>();
        int idx = 0;
        reader.beginArray();
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue();
                continue;
            }
            Session s = new Session();
            s.id = "s_" + idx;
            s.title = "Obrolan Baru";
            s.updatedAt = System.currentTimeMillis();
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if ("id".equals(name) && reader.peek() == JsonToken.STRING) {
                    s.id = reader.nextString();
                } else if ("title".equals(name) && reader.peek() == JsonToken.STRING) {
                    s.title = reader.nextString();
                } else if ("updatedAt".equals(name) && reader.peek() == JsonToken.NUMBER) {
                    s.updatedAt = reader.nextLong();
                } else if ("messages".equals(name) && reader.peek() == JsonToken.BEGIN_ARRAY) {
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                            reader.skipValue();
                            continue;
                        }
                        String role = "user";
                        String content = "";
                        String trace = "";
                        String fileOut = "";
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String mName = reader.nextName();
                            if ("role".equals(mName) && reader.peek() == JsonToken.STRING) {
                                role = reader.nextString();
                            } else if ("content".equals(mName) && reader.peek() == JsonToken.STRING) {
                                content = reader.nextString();
                            } else if ("trace".equals(mName) && reader.peek() == JsonToken.STRING) {
                                trace = reader.nextString();
                            } else if ("fileOut".equals(mName) && reader.peek() == JsonToken.STRING) {
                                fileOut = reader.nextString();
                            } else {
                                reader.skipValue();
                            }
                        }
                        reader.endObject();
                        s.messages.add(new MessageItem(role, content, trace, fileOut));
                    }
                    reader.endArray();
                } else {
                    reader.skipValue();
                }
            }
            reader.endObject();
            list.add(s);
            idx++;
        }
        reader.endArray();
        Collections.sort(list, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return list;
    }

    private List<Session> readSessionsStrict() throws IOException {
        if (!archiveFile.exists() || archiveFile.length() == 0L) {
            return new ArrayList<>();
        }
        try (FileInputStream fis = new FileInputStream(archiveFile);
             BufferedInputStream bis = new BufferedInputStream(fis, 8192);
             GZIPInputStream gis = new GZIPInputStream(bis, 8192);
             InputStreamReader isr = new InputStreamReader(gis, StandardCharsets.UTF_8);
             JsonReader reader = new JsonReader(isr)) {
            return parseSessions(reader);
        } catch (IOException e) {
            backupCorruptArchive();
            throw e;
        } catch (RuntimeException e) {
            backupCorruptArchive();
            throw new IOException("Corrupt chat session archive", e);
        }
    }

    private void writeGzipAtomic(List<Session> sorted) throws IOException {
        File parent = archiveFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(parent, ARCHIVE_FILE + ".tmp");
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp);
                 BufferedOutputStream bos = new BufferedOutputStream(fos, 8192);
                 GZIPOutputStream gos = new GZIPOutputStream(bos, 8192);
                 OutputStreamWriter osw = new OutputStreamWriter(gos, StandardCharsets.UTF_8);
                 BufferedWriter bw = new BufferedWriter(osw, 8192);
                 JsonWriter writer = new JsonWriter(bw)) {
                writer.beginArray();
                int limit = Math.min(sorted.size(), 40);
                for (int i = 0; i < limit; i++) {
                    Session s = sorted.get(i);
                    writer.beginObject();
                    writer.name("id").value(s.id != null ? s.id : ("s_" + i));
                    writer.name("title").value(s.title != null ? s.title : "Obrolan Baru");
                    writer.name("updatedAt").value(s.updatedAt);
                    writer.name("messages");
                    writer.beginArray();
                    int mStart = Math.max(0, s.messages.size() - 80);
                    for (int m = mStart; m < s.messages.size(); m++) {
                        MessageItem mi = s.messages.get(m);
                        writer.beginObject();
                        writer.name("role").value(mi.role);
                        String c = mi.content != null ? mi.content : "";
                        if (c.length() > MAX_CONTENT_CHARS) c = c.substring(0, MAX_CONTENT_CHARS);
                        writer.name("content").value(c);
                        if (!mi.trace.isEmpty()) {
                            String t = truncateTracePreserveTools(mi.trace, MAX_TRACE_CHARS);
                            writer.name("trace").value(t);
                        }
                        if (!mi.fileOut.isEmpty()) {
                            writer.name("fileOut").value(mi.fileOut);
                        }
                        writer.endObject();
                    }
                    writer.endArray();
                    writer.endObject();
                }
                writer.endArray();
                writer.flush();
                bw.flush();
                osw.flush();
                gos.finish();
                gos.flush();
                bos.flush();
                fos.getFD().sync();
            }
            if (!tmp.renameTo(archiveFile)) {
                tmp.delete();
                throw new IOException("Atomic rename failed for " + ARCHIVE_FILE);
            }
        } catch (IOException e) {
            if (tmp.exists()) tmp.delete();
            throw e;
        }
    }

    private static Session copySession(Session src) {
        Session c = new Session();
        c.id = src.id;
        c.title = src.title;
        c.updatedAt = src.updatedAt;
        c.messages.addAll(src.messages);
        return c;
    }

    private static List<Session> deepCopySessions(List<Session> src) {
        List<Session> out = new ArrayList<>(src != null ? src.size() : 0);
        if (src != null) {
            for (Session s : src) {
                if (s != null) out.add(copySession(s));
            }
        }
        return out;
    }

    private List<Session> ensureCacheLoadedLocked() {
        if (!cacheLoaded) {
            synchronized (DISK_LOCK) {
                try {
                    cachedSessions = readSessionsStrict();
                } catch (Exception ignored) {
                    cachedSessions = new ArrayList<>();
                }
            }
            cacheLoaded = true;
        }
        if (cachedSessions == null) {
            cachedSessions = new ArrayList<>();
        }
        return cachedSessions;
    }

    public List<Session> listSessions() {
        synchronized (FILE_LOCK) {
            return deepCopySessions(ensureCacheLoadedLocked());
        }
    }

    public Session createSession(String title) {
        synchronized (FILE_LOCK) {
            Session s = new Session();
            s.id = "s_" + System.currentTimeMillis();
            s.title = (title != null && !title.trim().isEmpty()) ? title.trim() : "Obrolan Baru";
            s.updatedAt = System.currentTimeMillis();
            List<Session> all = ensureCacheLoadedLocked();
            all.add(0, s);
            saveAll(all, false);
            return copySession(s);
        }
    }

    public Session getSession(String id) {
        synchronized (FILE_LOCK) {
            if (id == null) return null;
            for (Session s : ensureCacheLoadedLocked()) {
                if (id.equals(s.id)) return copySession(s);
            }
            return null;
        }
    }

    public void appendMessage(String sessionId, String role, String content, String trace, String fileOut) {
        synchronized (FILE_LOCK) {
            List<Session> all = ensureCacheLoadedLocked();
            Session target = null;
            for (Session s : all) {
                if (s.id.equals(sessionId)) {
                    target = s;
                    break;
                }
            }
            if (target == null) {
                target = new Session();
                target.id = sessionId != null ? sessionId : ("s_" + System.currentTimeMillis());
                target.title = "Obrolan Baru";
                all.add(0, target);
            }
            String safeContent = content != null ? content : "";
            target.messages.add(new MessageItem(role, safeContent, trace, fileOut));
            if ("user".equals(role) && ("Obrolan Baru".equals(target.title) || target.title.isEmpty())) {
                String clean = safeContent.replaceAll("\\s+", " ").trim();
                target.title = clean.length() > 36 ? clean.substring(0, 36) + "…" : clean;
            }
            target.updatedAt = System.currentTimeMillis();
            saveAll(all, false);
        }
    }

    public void renameSession(String sessionId, String newTitle) {
        synchronized (FILE_LOCK) {
            if (newTitle == null || newTitle.trim().isEmpty()) return;
            List<Session> all = ensureCacheLoadedLocked();
            for (Session s : all) {
                if (s.id.equals(sessionId)) {
                    s.title = newTitle.trim();
                    break;
                }
            }
            saveAll(all, false);
        }
    }

    public void deleteMessageAt(String sessionId, int index) {
        synchronized (FILE_LOCK) {
            if (sessionId == null || index < 0) return;
            List<Session> all = ensureCacheLoadedLocked();
            for (Session s : all) {
                if (sessionId.equals(s.id)) {
                    if (index < s.messages.size()) {
                        s.messages.remove(index);
                        s.updatedAt = System.currentTimeMillis();
                        saveAll(all, false);
                    }
                    return;
                }
            }
        }
    }

    public void trimFrom(String sessionId, int index) {
        synchronized (FILE_LOCK) {
            if (sessionId == null || index < 0) return;
            List<Session> all = ensureCacheLoadedLocked();
            for (Session s : all) {
                if (sessionId.equals(s.id)) {
                    if (index < s.messages.size()) {
                        while (s.messages.size() > index) {
                            s.messages.remove(s.messages.size() - 1);
                        }
                        s.updatedAt = System.currentTimeMillis();
                        saveAll(all, false);
                    }
                    return;
                }
            }
        }
    }

    public void removeLastAssistantIfPresent(String sessionId) {
        synchronized (FILE_LOCK) {
            if (sessionId == null) return;
            List<Session> all = ensureCacheLoadedLocked();
            for (Session s : all) {
                if (sessionId.equals(s.id)) {
                    if (!s.messages.isEmpty()) {
                        MessageItem last = s.messages.get(s.messages.size() - 1);
                        if (last != null && !"user".equals(last.role)) {
                            s.messages.remove(s.messages.size() - 1);
                            s.updatedAt = System.currentTimeMillis();
                            saveAll(all, false);
                        }
                    }
                    return;
                }
            }
        }
    }

    public void deleteSession(String sessionId) {
        synchronized (FILE_LOCK) {
            List<Session> all = ensureCacheLoadedLocked();
            boolean removed = all.removeIf(s -> s.id.equals(sessionId));
            if (removed) {
                saveAll(all, true);
            }
        }
    }

    public void clearAll() {
        synchronized (FILE_LOCK) {
            cachedSessions = new ArrayList<>();
            cacheLoaded = true;
            prefs.edit().remove(KEY_SESSIONS).apply();
            WRITE_EXEC.execute(() -> {
                synchronized (DISK_LOCK) {
                    if (archiveFile.exists()) archiveFile.delete();
                }
            });
        }
    }

    public void flushSync() {
        try {
            WRITE_EXEC.submit(() -> {}).get();
        } catch (Exception ignored) {}
    }

    public String exportSessionText(String sessionId) {
        synchronized (FILE_LOCK) {
            Session s = getSession(sessionId);
            if (s == null || s.messages.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            sb.append(s.title).append("\n\n");
            for (MessageItem m : s.messages) {
                sb.append("user".equals(m.role) ? "Anda: " : "Termon AI: ").append(m.content).append("\n\n");
            }
            return sb.toString().trim();
        }
    }

    private void saveAll(List<Session> list, boolean allowEmpty) {
        if (list == null) return;
        if (list.isEmpty() && !allowEmpty && archiveFile.exists() && archiveFile.length() > 0L) {
            return;
        }
        List<Session> sorted = deepCopySessions(list);
        Collections.sort(sorted, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        cachedSessions = sorted;
        cacheLoaded = true;
        final List<Session> snapshot = deepCopySessions(sorted);
        WRITE_EXEC.execute(() -> {
            synchronized (DISK_LOCK) {
                try {
                    writeGzipAtomic(snapshot);
                } catch (Exception ignored) {}
            }
        });
    }
}
