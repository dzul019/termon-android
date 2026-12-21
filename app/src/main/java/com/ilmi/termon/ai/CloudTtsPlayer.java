package com.ilmi.termon.ai;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import com.ilmi.termon.config.AIConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

public class CloudTtsPlayer {

    public static final String MODE_CLOUD_ID = "cloud_id";
    public static final String MODE_API_NOVA = "api_nova";
    public static final String MODE_API_SHIMMER = "api_shimmer";
    public static final String MODE_API_ONYX = "api_onyx";
    public static final String MODE_DEVICE = "device";

    private static final ExecutorService PLAY_EXEC = Executors.newSingleThreadExecutor();
    private static final ExecutorService FETCH_EXEC = Executors.newFixedThreadPool(3);
    private static final AtomicBoolean STOPPED = new AtomicBoolean(false);
    private static final java.util.concurrent.atomic.AtomicLong PLAY_GEN = new java.util.concurrent.atomic.AtomicLong(0L);
    private static final Object PLAYER_LOCK = new Object();
    private static final Object STATE_LOCK = new Object();
    private static final Set<EdgeTtsClient> ACTIVE_CLIENTS = ConcurrentHashMap.newKeySet();
    private static final Set<Future<?>> ACTIVE_FUTURES = ConcurrentHashMap.newKeySet();
    private static volatile MediaPlayer activePlayer = null;
    private static volatile Object activeWaitLock = null;
    private static volatile boolean playing = false;

    public interface Callback {
        void onStarted();
        void onCompleted();
        void onFallbackDevice();
    }

    public static boolean isPlaying() {
        return playing;
    }

    public static void stop() {
        synchronized (STATE_LOCK) {
            STOPPED.set(true);
            PLAY_GEN.incrementAndGet();
            playing = false;
        }
        List<EdgeTtsClient> clients = new ArrayList<>(ACTIVE_CLIENTS);
        ACTIVE_CLIENTS.clear();
        for (EdgeTtsClient client : clients) {
            if (client != null) {
                try { client.stop(); } catch (Throwable ignored) {}
            }
        }
        List<Future<?>> futures = new ArrayList<>(ACTIVE_FUTURES);
        ACTIVE_FUTURES.clear();
        for (Future<?> f : futures) {
            if (f != null) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
        }
        synchronized (PLAYER_LOCK) {
            MediaPlayer mp = activePlayer;
            if (mp != null) {
                activePlayer = null;
                try { mp.stop(); } catch (Throwable ignored) {}
                try { mp.release(); } catch (Throwable ignored) {}
            }
        }
        Object wl = activeWaitLock;
        if (wl != null) {
            synchronized (wl) {
                wl.notifyAll();
            }
        }
    }

    public static void speakAsync(Context ctx, String rawMarkdown, String mode, float speed, Callback cb) {
        if (ctx == null) return;
        stop();
        if ("device".equalsIgnoreCase(mode)) {
            if (cb != null) cb.onFallbackDevice();
            return;
        }
        final long myGen;
        synchronized (STATE_LOCK) {
            myGen = PLAY_GEN.incrementAndGet();
            STOPPED.set(false);
        }
        final Context appCtx = ctx.getApplicationContext();
        final float effectiveSpeed = speed > 0.5f ? Math.max(0.85f, Math.min(1.25f, speed)) : 1.00f;
        PLAY_EXEC.execute(() -> {
            Future<File> curFuture = null;
            Future<File> nextFuture = null;
            try {
                if (STOPPED.get() || PLAY_GEN.get() != myGen) return;
                List<SpokenNarrator.Segment> rawSegs = SpokenNarrator.buildSegments(appCtx, rawMarkdown, false);
                List<SpokenNarrator.Segment> segs = mergeFastStartSegments(rawSegs, 95, 240);
                if (STOPPED.get() || PLAY_GEN.get() != myGen) return;
                if (segs.isEmpty()) {
                    if (cb != null && !STOPPED.get() && PLAY_GEN.get() == myGen) cb.onCompleted();
                    return;
                }
                boolean started = false;
                synchronized (STATE_LOCK) {
                    if (STOPPED.get() || PLAY_GEN.get() != myGen) return;
                    playing = true;
                    started = true;
                }
                if (started && cb != null && !STOPPED.get() && PLAY_GEN.get() == myGen) {
                    cb.onStarted();
                }

                curFuture = submitSegmentFetch(appCtx, segs.get(0), mode, effectiveSpeed, myGen);

                for (int i = 0; i < segs.size(); i++) {
                    if (STOPPED.get() || PLAY_GEN.get() != myGen) {
                        discardFuture(curFuture);
                        curFuture = null;
                        discardFuture(nextFuture);
                        nextFuture = null;
                        break;
                    }
                    SpokenNarrator.Segment seg = segs.get(i);
                    if (i + 1 < segs.size()) {
                        nextFuture = submitSegmentFetch(appCtx, segs.get(i + 1), mode, effectiveSpeed, myGen);
                    } else {
                        nextFuture = null;
                    }

                    File audioFile = null;
                    try {
                        audioFile = curFuture != null ? curFuture.get(20, TimeUnit.SECONDS) : null;
                    } catch (Throwable ignored) {
                        if (curFuture != null) {
                            try { curFuture.cancel(true); } catch (Throwable ignored2) {}
                        }
                    } finally {
                        if (curFuture != null) ACTIVE_FUTURES.remove(curFuture);
                    }
                    curFuture = null;

                    if (audioFile == null || STOPPED.get() || PLAY_GEN.get() != myGen) {
                        if (audioFile != null) {
                            try { audioFile.delete(); } catch (Throwable ignored) {}
                        }
                        if (!STOPPED.get() && PLAY_GEN.get() == myGen) {
                            playing = false;
                            if (cb != null) cb.onFallbackDevice();
                        }
                        discardFuture(nextFuture);
                        nextFuture = null;
                        return;
                    }

                    playFileBlocking(audioFile, effectiveSpeed, myGen);
                    try { audioFile.delete(); } catch (Throwable ignored) {}

                    if (!STOPPED.get() && PLAY_GEN.get() == myGen && i + 1 < segs.size()) {
                        try { Thread.sleep(35L); } catch (InterruptedException ignored) {}
                    }
                    curFuture = nextFuture;
                    nextFuture = null;
                }
                if (!STOPPED.get() && PLAY_GEN.get() == myGen) {
                    playing = false;
                    if (cb != null) cb.onCompleted();
                }
            } catch (Throwable ex) {
                if (PLAY_GEN.get() == myGen) {
                    playing = false;
                    if (!STOPPED.get() && cb != null) cb.onFallbackDevice();
                }
            } finally {
                synchronized (STATE_LOCK) {
                    if (PLAY_GEN.get() == myGen || STOPPED.get()) {
                        playing = false;
                    }
                }
                discardFuture(curFuture);
                discardFuture(nextFuture);
            }
        });
    }

    private static void discardFuture(Future<File> f) {
        if (f == null) return;
        ACTIVE_FUTURES.remove(f);
        boolean cancelled = false;
        try {
            cancelled = f.cancel(true);
        } catch (Throwable ignored) {}
        if (!cancelled && f.isDone() && !f.isCancelled()) {
            try {
                File tmp = f.get(1, TimeUnit.SECONDS);
                if (tmp != null) tmp.delete();
            } catch (Throwable ignored) {}
        }
    }

    private static String resolveApiVoice(String mode) {
        if (MODE_API_NOVA.equalsIgnoreCase(mode)) return "nova";
        if (MODE_API_SHIMMER.equalsIgnoreCase(mode)) return "shimmer";
        if (MODE_API_ONYX.equalsIgnoreCase(mode)) return "onyx";
        return null;
    }

    private static Future<File> submitSegmentFetch(Context appCtx, SpokenNarrator.Segment seg, String mode, float speed, long expectedGen) {
        String apiVoice = resolveApiVoice(mode);
        if (apiVoice != null) {
            String rawText = seg != null ? seg.text : null;
            return submitFetch(appCtx, rawText, true, apiVoice, speed, expectedGen);
        }
        return submitXiaoxiaoFetch(appCtx, seg, speed, expectedGen);
    }

    private static Future<File> trackFuture(Future<File> future, long expectedGen) {
        if (future != null) {
            ACTIVE_FUTURES.add(future);
            if (STOPPED.get() || PLAY_GEN.get() != expectedGen) {
                ACTIVE_FUTURES.remove(future);
                try { future.cancel(true); } catch (Throwable ignored) {}
            }
        }
        return future;
    }

    private static Future<File> submitXiaoxiaoFetch(Context appCtx, SpokenNarrator.Segment seg, float speed, long expectedGen) {
        Future<File> future = FETCH_EXEC.submit(() -> {
            if (STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted() || seg == null) return null;
            String chunk = seg.text != null ? seg.text.trim() : "";
            if (chunk.isEmpty()) return null;
            float segRate = Math.max(0.88f, Math.min(1.18f, speed * seg.rateMul));
            float cutePitch = Math.max(0.96f, Math.min(1.03f, seg.pitchMul));
            EdgeTtsClient client = new EdgeTtsClient();
            ACTIVE_CLIENTS.add(client);
            if (STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted()) {
                ACTIVE_CLIENTS.remove(client);
                try { client.stop(); } catch (Throwable ignored) {}
                return null;
            }
            byte[] mp3Bytes;
            try {
                mp3Bytes = client.synthesizeXiaoxiao(chunk, segRate, cutePitch, true);
            } finally {
                ACTIVE_CLIENTS.remove(client);
                try { client.stop(); } catch (Throwable ignored) {}
            }
            if (STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted()) return null;
            if (mp3Bytes != null && mp3Bytes.length >= 256) {
                File out = new File(appCtx.getCacheDir(), "tts_xiao_" + System.nanoTime() + ".mp3");
                try {
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(mp3Bytes);
                    }
                    if (STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted()) {
                        try { out.delete(); } catch (Throwable ignored) {}
                        return null;
                    }
                    return out;
                } catch (Throwable t) {
                    try { out.delete(); } catch (Throwable ignored) {}
                    return null;
                }
            }
            return null;
        });
        return trackFuture(future, expectedGen);
    }

    private static Future<File> submitFetch(Context appCtx, String rawText, boolean useApi, String apiVoice, float speed, long expectedGen) {
        Future<File> future = FETCH_EXEC.submit(() -> {
            if (STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted()) return null;
            String chunk = rawText != null ? rawText.trim() : "";
            if (chunk.isEmpty()) return null;
            if (chunk.length() > 175 && !useApi) {
                chunk = truncateForCloudTts(chunk, 175);
            }
            File f = useApi
                ? fetchApiSpeech(appCtx, chunk, apiVoice, speed, expectedGen)
                : fetchCloudIdSpeech(appCtx, chunk, expectedGen);
            if (f == null && useApi && !STOPPED.get() && PLAY_GEN.get() == expectedGen && !Thread.currentThread().isInterrupted()) {
                f = fetchCloudIdSpeech(appCtx, chunk, expectedGen);
            }
            if (f != null && (STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted() || f.length() <= 300L)) {
                try { f.delete(); } catch (Throwable ignored) {}
                return null;
            }
            return f;
        });
        return trackFuture(future, expectedGen);
    }

    private static String truncateForCloudTts(String text, int maxLen) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.length() <= maxLen) return trimmed;
        int cut = trimmed.lastIndexOf(' ', maxLen);
        if (cut > maxLen / 2) {
            return trimmed.substring(0, cut).trim();
        }
        return trimmed.substring(0, maxLen).trim();
    }

    private static File fetchCloudIdSpeech(Context ctx, String text, long expectedGen) {
        HttpURLConnection conn = null;
        File out = null;
        try {
            String safeText = truncateForCloudTts(text, 175);
            if (safeText.isEmpty()) return null;
            String q = URLEncoder.encode(safeText, "UTF-8");
            String urlStr = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=id&q=" + q;
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)");
            if (conn.getResponseCode() != 200) return null;
            out = new File(ctx.getCacheDir(), "tts_cloud_" + System.nanoTime() + ".mp3");
            long total = 0L;
            boolean exceeded = false;
            try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[8192];
                int r;
                while (!STOPPED.get() && PLAY_GEN.get() == expectedGen && !Thread.currentThread().isInterrupted() && (r = in.read(buf)) != -1) {
                    total += r;
                    if (total > 5L * 1024L * 1024L) {
                        exceeded = true;
                        break;
                    }
                    fos.write(buf, 0, r);
                }
            }
            if (exceeded || STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted() || out.length() <= 300L) {
                try { out.delete(); } catch (Throwable ignored) {}
                return null;
            }
            return out;
        } catch (Throwable ignored) {
            if (out != null) {
                try { out.delete(); } catch (Throwable ignored2) {}
            }
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static File fetchApiSpeech(Context ctx, String text, String voice, float speed, long expectedGen) {
        HttpURLConnection conn = null;
        File out = null;
        try {
            String prov = AIConfig.getEffectiveProvider();
            String key = AIConfig.USER_API_KEY;
            if (key == null || key.trim().isEmpty()) return null;
            String base;
            if (AIConfig.PROVIDER_OPENAI.equals(prov)) {
                base = "https://api.openai.com/v1";
            } else if (AIConfig.PROVIDER_CUSTOM.equals(prov) && AIConfig.USER_BASE_URL != null && !AIConfig.USER_BASE_URL.trim().isEmpty()) {
                base = AIConfig.USER_BASE_URL.trim();
                java.net.URI u = new java.net.URI(base);
                if (!"https".equalsIgnoreCase(u.getScheme())
                        || u.getHost() == null || u.getHost().isEmpty()
                        || u.getUserInfo() != null
                        || u.getQuery() != null
                        || u.getFragment() != null) {
                    return null;
                }
                if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            } else {
                return null;
            }
            conn = (HttpURLConnection) new URL(base + "/audio/speech").openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(18000);
            conn.setRequestProperty("Authorization", "Bearer " + key.trim());
            conn.setRequestProperty("Content-Type", "application/json");
            JSONObject body = new JSONObject();
            body.put("model", "tts-1");
            body.put("voice", voice);
            body.put("input", text);
            body.put("speed", Math.max(0.80, Math.min(1.35, speed)));
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (conn.getResponseCode() != 200) return null;
            out = new File(ctx.getCacheDir(), "tts_api_" + System.nanoTime() + ".mp3");
            long total = 0L;
            boolean exceeded = false;
            try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[8192];
                int r;
                while (!STOPPED.get() && PLAY_GEN.get() == expectedGen && !Thread.currentThread().isInterrupted() && (r = in.read(buf)) != -1) {
                    total += r;
                    if (total > 5L * 1024L * 1024L) {
                        exceeded = true;
                        break;
                    }
                    fos.write(buf, 0, r);
                }
            }
            if (exceeded || STOPPED.get() || PLAY_GEN.get() != expectedGen || Thread.currentThread().isInterrupted() || out.length() <= 300L) {
                try { out.delete(); } catch (Throwable ignored) {}
                return null;
            }
            return out;
        } catch (Throwable ignored) {
            if (out != null) {
                try { out.delete(); } catch (Throwable ignored2) {}
            }
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void playFileBlocking(File file, float speed, long expectedGen) {
        if (STOPPED.get() || PLAY_GEN.get() != expectedGen) return;
        final Object lock = new Object();
        final boolean[] done = {false};
        MediaPlayer mp = new MediaPlayer();
        boolean published = false;
        activeWaitLock = lock;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            try {
                if (android.os.Build.VERSION.SDK_INT >= 23) {
                    android.media.PlaybackParams pp = mp.getPlaybackParams();
                    pp.setSpeed(1.0f);
                    mp.setPlaybackParams(pp);
                }
            } catch (Throwable ignored) {}
            mp.setOnCompletionListener(m -> {
                synchronized (lock) { done[0] = true; lock.notifyAll(); }
            });
            mp.setOnErrorListener((m, w, e) -> {
                synchronized (lock) { done[0] = true; lock.notifyAll(); }
                return true;
            });
            synchronized (PLAYER_LOCK) {
                if (STOPPED.get() || PLAY_GEN.get() != expectedGen) {
                    try { mp.release(); } catch (Throwable ignored) {}
                    return;
                }
                activePlayer = mp;
                published = true;
                mp.start();
            }
            synchronized (lock) {
                while (!done[0] && !STOPPED.get() && PLAY_GEN.get() == expectedGen) {
                    try { lock.wait(100L); } catch (InterruptedException ignored) { break; }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (activeWaitLock == lock) activeWaitLock = null;
            synchronized (PLAYER_LOCK) {
                if (activePlayer == mp) {
                    activePlayer = null;
                    try { mp.stop(); } catch (Throwable ignored) {}
                    try { mp.release(); } catch (Throwable ignored) {}
                } else if (!published) {
                    try { mp.release(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static List<SpokenNarrator.Segment> mergeShortSegments(List<SpokenNarrator.Segment> in, int maxChars) {
        List<SpokenNarrator.Segment> out = new java.util.ArrayList<>();
        if (in == null || in.isEmpty()) return out;
        StringBuilder buf = new StringBuilder();
        for (SpokenNarrator.Segment s : in) {
            if (s == null || s.text == null || s.text.trim().isEmpty()) continue;
            String t = s.text.trim();
            if (buf.length() == 0) {
                buf.append(t);
            } else if (buf.length() + 1 + t.length() <= maxChars) {
                char last = buf.charAt(buf.length() - 1);
                if (last != '.' && last != '!' && last != '?' && last != ',') buf.append(',');
                buf.append(' ').append(t);
            } else {
                out.add(new SpokenNarrator.Segment(buf.toString(), 0, 1.0f, 1.02f));
                buf.setLength(0);
                buf.append(t);
            }
        }
        if (buf.length() > 0) {
            out.add(new SpokenNarrator.Segment(buf.toString(), 0, 1.0f, 1.02f));
        }
        return out;
    }

    private static List<SpokenNarrator.Segment> mergeFastStartSegments(List<SpokenNarrator.Segment> raw, int firstMax, int restMax) {
        java.util.List<SpokenNarrator.Segment> out = new java.util.ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        StringBuilder cur = new StringBuilder();
        float curRate = 1f;
        float curPitch = 1f;
        for (SpokenNarrator.Segment s : raw) {
            if (s == null || s.text == null || s.text.trim().isEmpty()) continue;
            String t = s.text.trim();
            int limit = out.isEmpty() ? firstMax : restMax;
            if (cur.length() > 0 && cur.length() + 1 + t.length() > limit) {
                out.add(new SpokenNarrator.Segment(cur.toString(), 90, curRate, curPitch));
                cur.setLength(0);
            }
            if (cur.length() == 0) {
                curRate = s.rateMul;
                curPitch = s.pitchMul;
                cur.append(t);
            } else {
                cur.append(' ').append(t);
            }
        }
        if (cur.length() > 0) {
            out.add(new SpokenNarrator.Segment(cur.toString(), 90, curRate, curPitch));
        }
        return out;
    }
}
