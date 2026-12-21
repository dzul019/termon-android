package com.ilmi.termon.ai;

import android.content.Context;
import android.media.MediaPlayer;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class EdgeTtsClient {
    public static final String VOICE_XIAOXIAO = "zh-CN-XiaoxiaoMultilingualNeural";
    public static final String VOICE_GADIS = VOICE_XIAOXIAO;
    public static final String VOICE_ARDI = VOICE_XIAOXIAO;
    private static final String TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final String SEC_MS_GEC_VERSION = "2-143.0.3650.75";

    private static final int[] SHA256_INITIAL = {
        0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A,
        0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19
    };
    private static final int[] SHA256_STATE = {
        0xFD9FBEA2, 0x91243CE7, 0xBE499094, 0xCD2E1E0A,
        0x6C006F49, 0x04BD35AB, 0xFEB0A7E4, 0x03EFFBD2
    };
    private static final int[] SHA256_SCHEDULE = {
        0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA, 0xA622EE8C, 0xD1DD9491, 0xC0DD25A0,
        0xF9E70AB6, 0xF0C31573, 0x7058CE4E, 0x7188E606, 0x00E5AB33, 0xD258B060, 0x72766564
    };
    private static final int[] SHA256_K = {
        0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5, 0x3956C25B, 0x59F111F1, 0x923F82A4, 0xAB1C5ED5,
        0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3, 0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174,
        0xE49B69C1, 0xEFBE4786, 0x0FC19DC6, 0x240CA1CC, 0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
        0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7, 0xC6E00BF3, 0xD5A79147, 0x06CA6351, 0x14292967,
        0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13, 0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85,
        0xA2BFE8A1, 0xA81A664B, 0xC24B8B70, 0xC76C51A3, 0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
        0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5, 0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
        0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208, 0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2
    };
    private static final int SHA256_ADJ = 0xC9DC06A7;
    private static final int SHA256_S0_ADJ = 0x059C0B80;
    private static final int SHA256_S1_ADJ = 0x000B92C0;

    private static final int[][] CS64_COEFFS = {
        {0xE82E91B1, 0xB32700D0}, {0x44DE24C6, 0x88DFF51D}, {0x3BEB65BC, 0x29514038},
        {0xC89C5933, 0xB328CBDF}, {0x8D1EC211, 0xD405B4D5}, {0x314EF5D5, 0x26E55F3C},
        {0xE92491B1, 0x607801C6}, {0xF0A5B9D5, 0x82B2C1FB}, {0x06064CF3, 0xFA51A3DA},
        {0xDA79FA60, 0x207CC464}, {0xBED20560, 0x3C3C74F3}, {0x89F9C9F8, 0xD2D14B61},
        {0x35FA38C6, 0xBB04A2C1}, {0xCB49E3C6, 0xC5626167}
    };
    private static final int CS64_FACTOR = 0x82893933;
    private static final int CS64_ADJ0 = 0xF2F90B1A;
    private static final int CS64_ADJ1 = 0x0B1A0000;

    private static volatile long clockSkewSec = 0L;
    public static volatile String lastError = "";
    private volatile String attemptError = "";
    private final Object playerLock = new Object();
    private MediaPlayer player;
    private File activePlayFile;
    private long playGeneration = 0L;
    private volatile boolean cancelled = false;
    private volatile SSLSocket activeSocket = null;

    public interface Callback {
        void onStarted();
        void onCompleted();
        void onFallbackNeeded();
    }

    private static void releasePlayerQuietly(MediaPlayer mp) {
        if (mp == null) return;
        try {
            if (mp.isPlaying()) mp.stop();
        } catch (Throwable ignored) {}
        try {
            mp.reset();
        } catch (Throwable ignored) {}
        try {
            mp.release();
        } catch (Throwable ignored) {}
    }

    private static void closeSocketQuietly(SSLSocket sock) {
        if (sock == null) return;
        try {
            sock.close();
        } catch (Throwable ignored) {}
    }

    private boolean isCancelled() {
        return cancelled || Thread.currentThread().isInterrupted();
    }

    private boolean isGenerationStale(long gen) {
        synchronized (playerLock) {
            return cancelled || playGeneration != gen;
        }
    }

    public void stop() {
        MediaPlayer old;
        File oldFile;
        SSLSocket oldSock;
        synchronized (playerLock) {
            cancelled = true;
            playGeneration++;
            old = player;
            player = null;
            oldFile = activePlayFile;
            activePlayFile = null;
            oldSock = activeSocket;
            activeSocket = null;
        }
        closeSocketQuietly(oldSock);
        releasePlayerQuietly(old);
        if (oldFile != null) {
            try { oldFile.delete(); } catch (Throwable ignored) {}
        }
    }

    public boolean isPlaying() {
        synchronized (playerLock) {
            try {
                return player != null && player.isPlaying();
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    public void speakAsync(Context ctx, String text, String voiceName, float rate, float pitch, Callback cb) {
        speakAsync(ctx, text, voiceName, rate, pitch, true, cb);
    }

    public void speakAsync(Context ctx, String text, String voiceName, float rate, float pitch, boolean breathPauses, Callback cb) {
        MediaPlayer old;
        File oldFile;
        SSLSocket oldSock;
        final long myGen;
        synchronized (playerLock) {
            playGeneration++;
            myGen = playGeneration;
            cancelled = false;
            old = player;
            player = null;
            oldFile = activePlayFile;
            activePlayFile = null;
            oldSock = activeSocket;
            activeSocket = null;
        }
        closeSocketQuietly(oldSock);
        releasePlayerQuietly(old);
        if (oldFile != null) {
            try { oldFile.delete(); } catch (Throwable ignored) {}
        }
        if (ctx == null || text == null || text.trim().isEmpty()) {
            if (cb != null) cb.onFallbackNeeded();
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final String voice = VOICE_XIAOXIAO;
        new Thread(() -> {
            File mp3 = null;
            MediaPlayer mp = null;
            boolean handedOff = false;
            try {
                byte[] audio = synthesizeMp3(text, voice, rate, pitch, breathPauses);
                if (isGenerationStale(myGen) || audio == null || audio.length < 256) {
                    if (!isGenerationStale(myGen) && cb != null) cb.onFallbackNeeded();
                    return;
                }
                mp3 = new File(appCtx.getCacheDir(), "edge_tts_" + System.currentTimeMillis() + "_" + myGen + ".mp3");
                try (FileOutputStream fos = new FileOutputStream(mp3)) {
                    fos.write(audio);
                }
                if (isGenerationStale(myGen)) {
                    mp3.delete();
                    return;
                }
                final File playFile = mp3;
                mp = new MediaPlayer();
                mp.setDataSource(playFile.getAbsolutePath());
                mp.setOnCompletionListener(m -> {
                    boolean active;
                    synchronized (playerLock) {
                        active = (player == m);
                        if (active) {
                            player = null;
                            if (activePlayFile == playFile) activePlayFile = null;
                        }
                    }
                    releasePlayerQuietly(m);
                    try { playFile.delete(); } catch (Throwable ignored) {}
                    if (active && cb != null) cb.onCompleted();
                });
                mp.setOnErrorListener((m, what, extra) -> {
                    boolean active;
                    synchronized (playerLock) {
                        active = (player == m);
                        if (active) {
                            player = null;
                            if (activePlayFile == playFile) activePlayFile = null;
                        }
                    }
                    releasePlayerQuietly(m);
                    try { playFile.delete(); } catch (Throwable ignored) {}
                    if (active && cb != null) cb.onFallbackNeeded();
                    return true;
                });
                mp.prepare();
                MediaPlayer previous = null;
                File previousFile = null;
                synchronized (playerLock) {
                    if (cancelled || playGeneration != myGen) {
                        releasePlayerQuietly(mp);
                        mp = null;
                        try { playFile.delete(); } catch (Throwable ignored) {}
                        return;
                    }
                    previous = player;
                    previousFile = activePlayFile;
                    player = mp;
                    activePlayFile = playFile;
                    handedOff = true;
                    mp.start();
                }
                if (previous != null && previous != mp) {
                    releasePlayerQuietly(previous);
                }
                if (previousFile != null && previousFile != playFile) {
                    try { previousFile.delete(); } catch (Throwable ignored) {}
                }
                if (cb != null) cb.onStarted();
            } catch (Throwable t) {
                MediaPlayer toRelease = null;
                synchronized (playerLock) {
                    if (mp != null && player == mp) {
                        player = null;
                        if (activePlayFile == mp3) activePlayFile = null;
                        toRelease = mp;
                    } else if (mp != null && !handedOff) {
                        toRelease = mp;
                    }
                }
                releasePlayerQuietly(toRelease);
                if (mp3 != null) mp3.delete();
                if (!isGenerationStale(myGen) && cb != null) cb.onFallbackNeeded();
            }
        }).start();
    }

    private static int rotr(int v, int bits) {
        return Integer.rotateRight(v, bits);
    }

    private static int sigma0(int v) {
        return rotr(v, 7) ^ rotr(v, 18) ^ (v >>> 3);
    }

    private static int sigma1(int v) {
        return rotr(v, 17) ^ rotr(v, 19) ^ (v >>> 10);
    }

    private static int rol16(int v) {
        return (v << 16) | (v >>> 16);
    }

    private static int[] sha256Rounds(int[] state, int[] words, int firstRound) {
        int a = state[0], b = state[1], c = state[2], d = state[3];
        int e = state[4], f = state[5], g = state[6], h = state[7];
        for (int idx = firstRound; idx < 64; idx++) {
            int k = (firstRound == 14 && idx == 14) ? SHA256_ADJ : SHA256_K[idx];
            int s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
            int ch = g ^ (e & (f ^ g));
            int t1 = h + s1 + ch + k + words[idx];
            int s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
            int maj = (a & b) | (c & (a | b));
            int t2 = s0 + maj;
            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }
        return new int[]{a, b, c, d, e, f, g, h};
    }

    private static void expandSchedule(int[] w, int from) {
        for (int i = from; i < 64; i++) {
            w[i] = sigma1(w[i - 2]) + w[i - 7] + sigma0(w[i - 15]) + w[i - 16];
        }
    }

    private static int[] sha256Init(byte[] data7) {
        int[] w = new int[64];
        w[14] = ((data7[0] & 0xFF) << 16) | ((data7[1] & 0xFF) << 8) | (data7[2] & 0xFF);
        w[15] = ((data7[3] & 0xFF) << 24) | ((data7[4] & 0xFF) << 16) | ((data7[5] & 0xFF) << 8) | (data7[6] & 0xFF);
        for (int idx = 16; idx < 30; idx++) {
            int val = SHA256_SCHEDULE[idx - 16];
            if (idx - 2 >= 14) val += (idx == 16) ? (sigma1(w[idx - 2]) ^ SHA256_S1_ADJ) : sigma1(w[idx - 2]);
            if (idx - 7 >= 14) val += w[idx - 7];
            if (idx - 15 >= 14) val += (idx == 29) ? (sigma0(w[idx - 15]) ^ SHA256_S0_ADJ) : sigma0(w[idx - 15]);
            w[idx] = val;
        }
        w[30] = sigma1(w[28]) + w[23] + sigma0(w[15]) + w[14] + SHA256_ADJ - SHA256_K[14];
        expandSchedule(w, 31);
        int[] working = sha256Rounds(SHA256_STATE, w, 14);
        int[] out = new int[8];
        for (int i = 0; i < 8; i++) out[i] = SHA256_INITIAL[i] + working[i];
        return out;
    }

    private static byte[] customSha256(byte[] data) {
        int totalLen = 57 + data.length;
        int remLen = data.length - 7;
        int zeroPad = ((55 - totalLen) % 64 + 64) % 64;
        ByteBuffer buf = ByteBuffer.allocate(remLen + 1 + zeroPad + 8).order(ByteOrder.BIG_ENDIAN);
        buf.put(data, 7, remLen);
        buf.put((byte) 0x80);
        for (int i = 0; i < zeroPad; i++) buf.put((byte) 0);
        buf.putLong((long) totalLen * 8L);
        byte[] padded = buf.array();

        byte[] d7 = new byte[7];
        System.arraycopy(data, 0, d7, 0, 7);
        int[] state = sha256Init(d7);

        for (int off = 0; off < padded.length; off += 64) {
            int[] w = new int[64];
            for (int j = 0; j < 16; j++) {
                int p = off + j * 4;
                w[j] = ((padded[p] & 0xFF) << 24) | ((padded[p + 1] & 0xFF) << 16)
                    | ((padded[p + 2] & 0xFF) << 8) | (padded[p + 3] & 0xFF);
            }
            expandSchedule(w, 16);
            int[] working = sha256Rounds(state, w, 0);
            for (int j = 0; j < 8; j++) state[j] += working[j];
        }
        ByteBuffer out = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN);
        for (int s : state) out.putInt(s);
        return out.array();
    }

    private static int[] cs64Digest(byte[] data, byte[] digest) {
        ByteBuffer db = ByteBuffer.wrap(digest).order(ByteOrder.LITTLE_ENDIAN);
        int keyA = db.getInt() | 1;
        int keyB = db.getInt() | 1;
        int facA = keyA * CS64_FACTOR;
        int facB = keyB * CS64_FACTOR;

        byte[] prefixed = new byte[1 + data.length];
        System.arraycopy(data, 0, prefixed, 1, data.length);
        int padLen = ((4 - (prefixed.length % 4)) % 4);
        int wordCount = (prefixed.length + padLen) / 4;
        int evenCount = (wordCount % 2 == 1) ? wordCount + 1 : wordCount;
        byte[] leBytes = new byte[evenCount * 4];
        System.arraycopy(prefixed, 0, leBytes, 0, prefixed.length);
        ByteBuffer wb = ByteBuffer.wrap(leBytes).order(ByteOrder.LITTLE_ENDIAN);

        int nTotal = CS64_COEFFS.length + evenCount;
        int[] terms = new int[nTotal];
        int[] offsets = new int[nTotal];
        for (int i = 0; i < CS64_COEFFS.length; i++) {
            terms[i] = CS64_COEFFS[i][0] * (i % 2 == 0 ? facA : facB);
            offsets[i] = CS64_COEFFS[i][1];
        }
        for (int i = 0; i < evenCount; i++) {
            int w = wb.getInt();
            int term = w * (i % 2 == 0 ? keyA : keyB);
            int off = rol16(w) * (i % 2 == 0 ? 0xEF0569FB : 0xC31713DB);
            if (i == 0) {
                term += CS64_ADJ0 * facA;
                off += CS64_ADJ1;
            }
            terms[CS64_COEFFS.length + i] = term;
            offsets[CS64_COEFFS.length + i] = off;
        }

        int swapAcc = 0, swapLast = 0, st = 0, acc = 0;
        for (int i = 0; i < nTotal; i += 2) {
            int x = terms[i], y = terms[i + 1];
            int t = rol16(offsets[i] + x);
            int q = t * 0x76F50F34;
            swapAcc += rol16(q) * 0xC3EFEA97 + q;
            t = rol16(offsets[i + 1] + y);
            q = t * 0x1881CE3C;
            swapLast = rol16(q) * 0x35BD1EC9 + q;
            swapAcc += swapLast;

            st = st * keyA + x;
            st = rol16(st) * 0xCF98B111;
            st = rol16(st) * 0x87085B9F;
            st = rol16(st) * 0x12CEB96D;
            st = rol16(st) * 0x257E1D83;
            acc += st;

            t = st * keyB + y;
            t = rol16(t) * 0xA27416F5;
            t = rol16(t) * 0xD38396FF;
            st = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69;
            acc += st;
        }
        return new int[]{swapLast ^ st, swapAcc ^ acc};
    }

    private static String generateSecMsGecV2() {
        long unixSec = (System.currentTimeMillis() / 1000L) + clockSkewSec;
        long winSec = unixSec + 11644473600L;
        winSec -= (winSec % 300L);
        long ticks100ns = winSec * 10000000L;
        byte[] data = (ticks100ns + TRUSTED_TOKEN).getBytes(StandardCharsets.US_ASCII);
        byte[] sha = customSha256(data);
        int[] cs = cs64Digest(data, sha);
        ByteBuffer csBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        csBuf.putInt(cs[0]).putInt(cs[1]);
        StringBuilder csHex = new StringBuilder(16);
        for (byte b : csBuf.array()) csHex.append(String.format(Locale.US, "%02X", b));
        StringBuilder shaHex = new StringBuilder(64);
        for (byte b : sha) shaHex.append(String.format(Locale.US, "%02X", b));
        return csHex.toString() + "-" + shaHex.toString();
    }

    private static String generateMuid() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder(32);
        for (byte x : b) sb.append(String.format(Locale.US, "%02X", x));
        return sb.toString();
    }

    private static void adjustClockSkewFromHeaders(String headers) {
        if (headers == null) return;
        for (String ln : headers.split("\r?\n")) {
            if (ln.toLowerCase(Locale.US).startsWith("date:")) {
                String val = ln.substring(5).trim();
                try {
                    SimpleDateFormat rfc = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US);
                    java.util.Date srv = rfc.parse(val);
                    if (srv != null) {
                        long srvSec = srv.getTime() / 1000L;
                        long locSec = System.currentTimeMillis() / 1000L;
                        clockSkewSec = srvSec - locSec;
                    }
                } catch (Throwable ignored) {}
                break;
            }
        }
    }

    private static final String[][] VOICE_FALLBACK_CHAIN = {
        {"Microsoft Server Speech Text to Speech Voice (zh-CN, XiaoxiaoMultilingualNeural)", "zh-CN"},
        {"Microsoft Server Speech Text to Speech Voice (id-ID, GadisNeural)", "id-ID"},
        {"Microsoft Server Speech Text to Speech Voice (en-US, EmmaMultilingualNeural)", "en-US"},
        {"Microsoft Server Speech Text to Speech Voice (zh-CN, XiaoxiaoNeural)", "zh-CN"}
    };
    private static volatile int cachedWorkingVoiceIdx = 0;

    public static byte[] synthesizeXiaoxiaoMp3(String text, float rate, float pitch, boolean breathPauses) {
        return new EdgeTtsClient().synthesizeXiaoxiaoInternal(text, rate, pitch, breathPauses);
    }

    public byte[] synthesizeXiaoxiao(String text, float rate, float pitch, boolean breathPauses) {
        return synthesizeXiaoxiaoInternal(text, rate, pitch, breathPauses);
    }

    private byte[] synthesizeXiaoxiaoInternal(String text, float rate, float pitch, boolean breathPauses) {
        attemptError = "";
        lastError = "";
        int start = cachedWorkingVoiceIdx;
        for (int step = 0; step < VOICE_FALLBACK_CHAIN.length; step++) {
            if (isCancelled()) return null;
            int vIdx = (start + step) % VOICE_FALLBACK_CHAIN.length;
            String fullVoice = VOICE_FALLBACK_CHAIN[vIdx][0];
            String lang = VOICE_FALLBACK_CHAIN[vIdx][1];
            for (int attempt = 0; attempt < 2; attempt++) {
                if (isCancelled()) return null;
                attemptError = "";
                try {
                    byte[] res = this.synthesizeMp3WithLang(text, fullVoice, lang, rate, pitch, breathPauses);
                    if (isCancelled()) return null;
                    if (res != null && res.length >= 256) {
                        cachedWorkingVoiceIdx = vIdx;
                        return res;
                    }
                    if (attemptError.isEmpty()) {
                        attemptError = "Audio kosong (0 byte)";
                        lastError = attemptError;
                    }
                    if (!attemptError.contains("403")) break;
                } catch (Throwable t) {
                    if (isCancelled()) return null;
                    attemptError = t.getClass().getSimpleName() + ": " + (t.getMessage() != null ? t.getMessage() : "");
                    lastError = attemptError;
                    break;
                }
            }
        }
        return null;
    }

    private byte[] synthesizeMp3(String text, String voice, float rate, float pitch, boolean breathPauses) throws Exception {
        return synthesizeXiaoxiaoInternal(text, rate, pitch, breathPauses);
    }

    private byte[] synthesizeMp3WithLang(String text, String voice, String xmlLang, float rate, float pitch, boolean breathPauses) throws Exception {
        if (isCancelled()) return null;
        long deadlineMs = System.currentTimeMillis() + 20_000L;
        String connId = UUID.randomUUID().toString().replace("-", "");
        String gec = generateSecMsGecV2();
        String host = "speech.platform.bing.com";
        String path = "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=" + TRUSTED_TOKEN
            + "&Sec-MS-GEC=" + gec
            + "&Sec-MS-GEC-Version=" + SEC_MS_GEC_VERSION
            + "&ConnectionId=" + connId;

        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        try (SSLSocket sock = (SSLSocket) factory.createSocket()) {
            activeSocket = sock;
            if (isCancelled()) return null;
            try {
            long remConnect = deadlineMs - System.currentTimeMillis();
            if (remConnect <= 0L || isCancelled()) return null;
            sock.connect(new java.net.InetSocketAddress(host, 443), (int) Math.min(8000L, remConnect));
            long remRead = deadlineMs - System.currentTimeMillis();
            if (remRead <= 0L || isCancelled()) return null;
            sock.setSoTimeout((int) Math.min(15000L, remRead));
            sock.startHandshake();
            if (!javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(host, sock.getSession())) {
                throw new javax.net.ssl.SSLPeerUnverifiedException("Hostname verification failed for " + host);
            }

            byte[] keyBytes = new byte[16];
            new SecureRandom().nextBytes(keyBytes);
            String wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP);

            String hs = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Pragma: no-cache\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Accept-Encoding: gzip, deflate, br\r\n"
                + "Accept-Language: en-US,en;q=0.9\r\n"
                + "Cookie: muid=" + generateMuid() + ";\r\n"
                + "Origin: chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold\r\n"
                + "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.3650.75\r\n\r\n";

            OutputStream os = sock.getOutputStream();
            os.write(hs.getBytes(StandardCharsets.US_ASCII));
            os.flush();

            InputStream is = sock.getInputStream();
            String respHeaders = readHttpHeaders(is, deadlineMs);
            String firstLine = respHeaders.split("\r?\n")[0].trim();
            if (!firstLine.startsWith("HTTP/") || !firstLine.contains(" 101")) {
                attemptError = firstLine.isEmpty() ? "Empty WS response" : firstLine;
                lastError = attemptError;
                adjustClockSkewFromHeaders(respHeaders);
                return null;
            }

            SimpleDateFormat sdf = new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US);
            sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
            String ts = sdf.format(new java.util.Date());

            String cfg = "X-Timestamp:" + ts + "\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n"
                + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}";
            sendWsText(os, cfg);

            int ratePct = Math.max(-35, Math.min(45, Math.round((rate - 1.0f) * 100f)));
            int pitchHz = Math.max(-20, Math.min(25, Math.round((pitch - 1.0f) * 100f)));
            String rateStr = (ratePct >= 0 ? "+" : "") + ratePct + "%";
            String pitchStr = (pitchHz >= 0 ? "+" : "") + pitchHz + "Hz";

            String cleanText = text.trim().replaceAll("\\s+", " ");
            String escaped = escapeXml(cleanText);
            String langAttr = escapeXml((xmlLang != null && !xmlLang.isEmpty()) ? xmlLang : "en-US");
            String safeVoice = escapeXml(voice != null ? voice : "");
            String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='" + langAttr + "'>"
                + "<voice name='" + safeVoice + "'>"
                + "<prosody pitch='" + pitchStr + "' rate='" + rateStr + "' volume='+0%'>"
                + escaped
                + "</prosody></voice></speak>";

            String reqId = UUID.randomUUID().toString().replace("-", "");
            String ssmlMsg = "X-RequestId:" + reqId + "\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:" + ts + "Z\r\nPath:ssml\r\n\r\n" + ssml;
            sendWsText(os, ssmlMsg);

            ByteArrayOutputStream audioOut = new ByteArrayOutputStream();
            final int maxAudioBytes = 12 * 1024 * 1024;
            boolean inBinary = false;
            boolean turnEnded = false;
            while (!isCancelled() && !Thread.currentThread().isInterrupted() && System.currentTimeMillis() < deadlineMs && audioOut.size() < maxAudioBytes) {
                long leftMs = deadlineMs - System.currentTimeMillis();
                if (leftMs <= 0L) break;
                sock.setSoTimeout((int) Math.max(1L, Math.min(15000L, leftMs)));
                WsFrame f = readWsFrame(is, deadlineMs);
                if (f == null) break;
                if (f.opcode == 8) {
                    if (f.payload.length >= 2) {
                        int closeCode = ((f.payload[0] & 0xFF) << 8) | (f.payload[1] & 0xFF);
                        String reason = f.payload.length > 2 ? new String(f.payload, 2, f.payload.length - 2, StandardCharsets.UTF_8) : "";
                        attemptError = "WS closed (" + closeCode + ")" + (reason.isEmpty() ? "" : (": " + reason));
                        lastError = attemptError;
                    }
                    break;
                }
                if (f.opcode == 9) {
                    sendWsPong(os, f.payload);
                    continue;
                }
                if (f.opcode == 1) {
                    inBinary = false;
                    String txt = new String(f.payload, StandardCharsets.UTF_8);
                    if (txt.contains("Path:turn.end")) {
                        turnEnded = true;
                        break;
                    }
                } else if (f.opcode == 2 && f.payload.length > 2) {
                    inBinary = true;
                    int hdrLen = ((f.payload[0] & 0xFF) << 8) | (f.payload[1] & 0xFF);
                    int start = 2 + hdrLen;
                    if (start < f.payload.length) {
                        audioOut.write(f.payload, start, f.payload.length - start);
                    }
                } else if (f.opcode == 0 && inBinary && f.payload.length > 0) {
                    audioOut.write(f.payload, 0, f.payload.length);
                }
            }
            if (isCancelled() || Thread.currentThread().isInterrupted()) return null;
            if (!turnEnded && System.currentTimeMillis() >= deadlineMs) {
                attemptError = "TTS deadline exceeded";
                lastError = attemptError;
                return null;
            }
            return audioOut.toByteArray();
            } finally {
                if (activeSocket == sock) activeSocket = null;
            }
        }
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;");
    }

    private static String readHttpHeaders(InputStream is, long deadlineMs) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev3 = 0, prev2 = 0, prev1 = 0, b;
        while (!Thread.currentThread().isInterrupted() && System.currentTimeMillis() < deadlineMs && (b = is.read()) != -1) {
            baos.write(b);
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') break;
            prev3 = prev2; prev2 = prev1; prev1 = b;
            if (baos.size() > 8192) break;
        }
        return new String(baos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static void sendWsText(OutputStream os, String text) throws Exception {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int len = data.length;
        ByteArrayOutputStream hdr = new ByteArrayOutputStream();
        hdr.write(0x81);
        if (len <= 125) {
            hdr.write(0x80 | len);
        } else if (len <= 65535) {
            hdr.write(0x80 | 126);
            hdr.write((len >> 8) & 0xFF);
            hdr.write(len & 0xFF);
        } else {
            hdr.write(0x80 | 127);
            long longLen = len;
            for (int i = 7; i >= 0; i--) hdr.write((int) ((longLen >>> (8 * i)) & 0xFFL));
        }
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        hdr.write(mask);
        byte[] masked = new byte[len];
        for (int i = 0; i < len; i++) masked[i] = (byte) (data[i] ^ mask[i % 4]);
        os.write(hdr.toByteArray());
        os.write(masked);
        os.flush();
    }

    private static void sendWsPong(OutputStream os, byte[] payload) {
        try {
            int len = payload != null ? Math.min(125, payload.length) : 0;
            byte[] mask = new byte[4];
            new SecureRandom().nextBytes(mask);
            ByteArrayOutputStream hdr = new ByteArrayOutputStream();
            hdr.write(0x8A);
            hdr.write(0x80 | len);
            hdr.write(mask);
            for (int i = 0; i < len; i++) hdr.write(payload[i] ^ mask[i % 4]);
            os.write(hdr.toByteArray());
            os.flush();
        } catch (Throwable ignored) {}
    }

    private static class WsFrame {
        final int opcode;
        final byte[] payload;
        WsFrame(int opcode, byte[] payload) {
            this.opcode = opcode;
            this.payload = payload;
        }
    }

    private static WsFrame readWsFrame(InputStream is, long deadlineMs) throws Exception {
        if (Thread.currentThread().isInterrupted() || System.currentTimeMillis() >= deadlineMs) return null;
        int b1 = is.read();
        if (Thread.currentThread().isInterrupted() || System.currentTimeMillis() >= deadlineMs) return null;
        int b2 = is.read();
        if (b1 < 0 || b2 < 0) return null;
        int opcode = b1 & 0x0F;
        boolean masked = (b2 & 0x80) != 0;
        long len = b2 & 0x7F;
        if (len == 126) {
            int hi = is.read();
            int lo = is.read();
            if (hi < 0 || lo < 0) return null;
            len = ((hi & 0xFF) << 8) | (lo & 0xFF);
        } else if (len == 127) {
            len = 0L;
            for (int i = 0; i < 8; i++) {
                if (Thread.currentThread().isInterrupted() || System.currentTimeMillis() >= deadlineMs) return null;
                int v = is.read();
                if (v < 0) return null;
                len = (len << 8) | (v & 0xFFL);
            }
        }
        byte[] mask = new byte[4];
        if (masked) {
            readFully(is, mask, 4, deadlineMs);
        }
        if (len < 0L || len > 4L * 1024L * 1024L) return null;
        byte[] payload = new byte[(int) len];
        readFully(is, payload, (int) len, deadlineMs);
        if (masked) {
            for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
        }
        return new WsFrame(opcode, payload);
    }

    private static void readFully(InputStream is, byte[] buf, int len, long deadlineMs) throws Exception {
        int off = 0;
        while (off < len) {
            if (Thread.currentThread().isInterrupted() || System.currentTimeMillis() >= deadlineMs) {
                throw new java.net.SocketTimeoutException("TTS read deadline exceeded");
            }
            int r = is.read(buf, off, len - off);
            if (r < 0) throw new java.io.EOFException("Unexpected EOF");
            off += r;
        }
    }
}
