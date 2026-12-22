package com.ilmi.termon.ui.fragment;

import com.ilmi.termon.ui.BottomSheetHelper;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.ActivityNotFoundException;
import java.nio.charset.StandardCharsets;
import android.content.Intent;
import android.database.Cursor;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.os.Environment;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.Set;
import java.util.Locale;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import androidx.core.content.FileProvider;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import com.ilmi.termon.ui.widget.AnimatedTermonLogoView;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Collections;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.ViewCompat;
import androidx.core.graphics.Insets;
import android.widget.SeekBar;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.ilmi.termon.R;
import com.ilmi.termon.agent.AISandboxTerminal;
import com.ilmi.termon.agent.AgentBrain;
import com.ilmi.termon.agent.ChatSessionStore;
import com.ilmi.termon.agent.TokenUsageTracker;
import com.ilmi.termon.ai.CloudTtsPlayer;
import com.ilmi.termon.ai.SpokenNarrator;
import com.ilmi.termon.config.AIConfig;
import com.ilmi.termon.perception.AudioCapture;
import com.ilmi.termon.perception.ContextProbe;
import com.ilmi.termon.perception.NetworkMonitor;
import com.ilmi.termon.perception.SensorFusion;
import com.ilmi.termon.ui.AISettingsActivity;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.ui.adapter.ChatAdapter;
import android.view.inputmethod.InputMethodManager;
import androidx.activity.OnBackPressedCallback;
import com.ilmi.termon.ai.WorkerAI;
import com.ilmi.termon.ui.adapter.ModelListAdapter;
import com.ilmi.termon.ui.adapter.SessionAdapter;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.List;

final class AgentVoiceNoteController {
    private final AgentFragment frag;

    AgentVoiceNoteController(AgentFragment frag) {
        this.frag = frag;
    }

    void hideVnRecordBar() {
        if (frag.vnRecordDot != null) {
            frag.vnRecordDot.animate().cancel();
            frag.vnRecordDot.setScaleX(1f);
            frag.vnRecordDot.setScaleY(1f);
            frag.vnRecordDot.setAlpha(1f);
        }
        if (frag.vnRecordBar == null || frag.vnRecordBar.getVisibility() != View.VISIBLE) return;
        if (!AnimationHelper.animationsEnabled()) {
            frag.vnRecordBar.setVisibility(View.GONE);
            frag.vnRecordBar.setAlpha(1f);
            frag.vnRecordBar.setScaleX(1f);
            frag.vnRecordBar.setScaleY(1f);
            frag.vnRecordBar.setTranslationY(0f);
            return;
        }
        float d = frag.getResources().getDisplayMetrics().density;
        frag.vnRecordBar.animate().cancel();
        frag.vnRecordBar.animate()
            .alpha(0f)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .translationY(6f * d)
            .setDuration(150L)
            .setInterpolator(AgentFragment.EASE_EXIT)
            .withEndAction(() -> {
                if (!frag.vnRecording && frag.vnRecordBar != null) {
                    frag.vnRecordBar.setVisibility(View.GONE);
                    frag.vnRecordBar.setAlpha(1f);
                    frag.vnRecordBar.setScaleX(1f);
                    frag.vnRecordBar.setScaleY(1f);
                    frag.vnRecordBar.setTranslationY(0f);
                }
            })
            .start();
    }

    void startVoiceNoteRecording() {
        if (frag.vnRecording || frag.vnRecorder != null) return;
        Context ctx = frag.getContext();
        if (ctx == null) return;
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            frag.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 4102);
            Toast.makeText(ctx, Lang.t(ctx, "Allow microphone permission to record a Voice Note", "Izinkan mikrofon untuk merekam Voice Note"), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            java.io.File dir = new java.io.File(ctx.getFilesDir(), "voice_notes");
            if (!dir.exists()) dir.mkdirs();
            frag.activeVnFile = new java.io.File(dir, "vn_" + System.currentTimeMillis() + ".m4a");
            frag.vnRecorder = new android.media.MediaRecorder();
            frag.vnRecorder.setAudioSource(android.media.MediaRecorder.AudioSource.MIC);
            frag.vnRecorder.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
            frag.vnRecorder.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
            frag.vnRecorder.setAudioSamplingRate(24000);
            frag.vnRecorder.setAudioEncodingBitRate(64000);
            frag.vnRecorder.setOutputFile(frag.activeVnFile.getAbsolutePath());
            frag.vnRecorder.prepare();
            frag.vnRecorder.start();
            frag.vnRecording = true;
            frag.vnStartMs = System.currentTimeMillis();
            frag.vnTranscriptBuf.setLength(0);
            if (frag.vnRecordDot != null) {
                frag.vnRecordDot.animate().cancel();
                frag.vnRecordDot.setScaleX(1f);
                frag.vnRecordDot.setScaleY(1f);
                frag.vnRecordDot.setAlpha(1f);
            }
            if (frag.vnRecordBar != null) {
                frag.vnRecordBar.animate().cancel();
                frag.vnRecordBar.setVisibility(View.VISIBLE);
                if (AnimationHelper.animationsEnabled()) {
                    frag.vnRecordBar.setAlpha(0f);
                    frag.vnRecordBar.setScaleX(0.96f);
                    frag.vnRecordBar.setScaleY(0.96f);
                    frag.vnRecordBar.setTranslationY(8f * ctx.getResources().getDisplayMetrics().density);
                    frag.vnRecordBar.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(180L).setInterpolator(AgentFragment.EASE_OUT).start();
                } else {
                    frag.vnRecordBar.setAlpha(1f);
                    frag.vnRecordBar.setScaleX(1f);
                    frag.vnRecordBar.setScaleY(1f);
                    frag.vnRecordBar.setTranslationY(0f);
                }
            }
            frag.mainHandler.post(frag.vnTimerTick);
            startSilentVnSpeechListener(ctx);
        } catch (Throwable ex) {
            cancelVoiceNoteRecording();
            Toast.makeText(ctx, Lang.t(ctx, "Failed to start Voice Note recording", "Gagal mulai rekam Voice Note"), Toast.LENGTH_SHORT).show();
        }
    }

    void startSilentVnSpeechListener(Context ctx) {
        try {
            if (!android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)) return;
            stopSilentVnSpeechListener();
            frag.vnSpeechRecognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(ctx.getApplicationContext());
            frag.vnSpeechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onError(int error) {}
                @Override public void onResults(Bundle results) {
                    if (results == null) return;
                    ArrayList<String> list = results.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        frag.vnTranscriptBuf.setLength(0);
                        frag.vnTranscriptBuf.append(list.get(0));
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    if (partialResults == null) return;
                    ArrayList<String> list = partialResults.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        frag.vnTranscriptBuf.setLength(0);
                        frag.vnTranscriptBuf.append(list.get(0));
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
            Intent si = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            si.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            si.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID");
            si.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            frag.vnSpeechRecognizer.startListening(si);
        } catch (Throwable ignored) {}
    }

    void stopSilentVnSpeechListener() {
        if (frag.vnSpeechRecognizer != null) {
            try { frag.vnSpeechRecognizer.stopListening(); } catch (Throwable ignored) {}
            try { frag.vnSpeechRecognizer.destroy(); } catch (Throwable ignored) {}
            frag.vnSpeechRecognizer = null;
        }
    }

    void cancelVoiceNoteRecording() {
        frag.vnRecording = false;
        frag.mainHandler.removeCallbacks(frag.vnTimerTick);
        stopSilentVnSpeechListener();
        if (frag.vnRecorder != null) {
            try { frag.vnRecorder.stop(); } catch (Throwable ignored) {}
            try { frag.vnRecorder.release(); } catch (Throwable ignored) {}
            frag.vnRecorder = null;
        }
        if (frag.activeVnFile != null && frag.activeVnFile.exists()) {
            frag.activeVnFile.delete();
        }
        frag.activeVnFile = null;
        hideVnRecordBar();
    }

    void cancelActiveWhisperConnection() {
        final java.net.HttpURLConnection c = frag.activeWhisperConn.getAndSet(null);
        if (c != null) {
            Thread t = new Thread(() -> {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }, "termon-whisper-cancel");
            t.setDaemon(true);
            t.start();
        }
    }

    String transcribeVoiceNoteViaWhisper(Context ctx, String provider, java.io.File audioFile) {
        Context appCtx = ctx != null ? ctx.getApplicationContext() : null;
        if (appCtx == null || audioFile == null || !audioFile.exists()) return "";
        java.net.HttpURLConnection conn = null;
        try {
            String apiKey = AIConfig.getKeyForProvider(appCtx, provider);
            String baseUrl = AIConfig.getBaseUrlForProvider(appCtx, provider);
            if (apiKey == null || apiKey.trim().isEmpty() || baseUrl == null || baseUrl.trim().isEmpty()) return "";
            String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            if (cleanBase.endsWith("/chat/completions")) {
                cleanBase = cleanBase.substring(0, cleanBase.length() - "/chat/completions".length());
            }
            String endpoint = cleanBase + "/audio/transcriptions";
            java.net.URI epUri = new java.net.URI(endpoint);
            String epScheme = epUri.getScheme() != null ? epUri.getScheme().toLowerCase(java.util.Locale.ROOT) : "";
            String epHost = epUri.getHost() != null ? epUri.getHost().toLowerCase(java.util.Locale.ROOT) : "";
            boolean epAllowed = epUri.getUserInfo() == null
                && !epHost.isEmpty()
                && ("https".equals(epScheme)
                    || ("http".equals(epScheme) && ("127.0.0.1".equals(epHost) || "localhost".equals(epHost))));
            if (!epAllowed) {
                return "";
            }
            String whisperModel = AIConfig.PROVIDER_GROQ.equals(provider) ? "whisper-large-v3-turbo" : "whisper-1";
            String boundary = "----TermonVnBoundary" + System.currentTimeMillis();
            conn = (java.net.HttpURLConnection) new java.net.URL(endpoint).openConnection();
            java.net.HttpURLConnection prev = frag.activeWhisperConn.getAndSet(conn);
            if (prev != null && prev != conn) {
                try { prev.disconnect(); } catch (Throwable ignored) {}
            }
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            try (java.io.DataOutputStream dos = new java.io.DataOutputStream(conn.getOutputStream())) {
                dos.writeBytes("--" + boundary + "\r\n");
                dos.writeBytes("Content-Disposition: form-data; name=\"model\"\r\n\r\n");
                dos.writeBytes(whisperModel + "\r\n");
                dos.writeBytes("--" + boundary + "\r\n");
                dos.writeBytes("Content-Disposition: form-data; name=\"language\"\r\n\r\n");
                dos.writeBytes("id\r\n");
                dos.writeBytes("--" + boundary + "\r\n");
                dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"voice.m4a\"\r\n");
                dos.writeBytes("Content-Type: audio/mp4\r\n\r\n");
                try (java.io.FileInputStream fis = new java.io.FileInputStream(audioFile)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = fis.read(buf)) > 0) dos.write(buf, 0, n);
                }
                dos.writeBytes("\r\n--" + boundary + "--\r\n");
                dos.flush();
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                final int maxBytes = 256 * 1024;
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                try (InputStream is = conn.getInputStream()) {
                    byte[] rbuf = new byte[4096];
                    int r;
                    int total = 0;
                    while ((r = is.read(rbuf, 0, Math.min(rbuf.length, maxBytes - total))) > 0) {
                        baos.write(rbuf, 0, r);
                        total += r;
                        if (total >= maxBytes) break;
                    }
                }
                org.json.JSONObject jo = new org.json.JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                return jo.optString("text", "").trim();
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) {
                frag.activeWhisperConn.compareAndSet(conn, null);
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
        return "";
    }

    void stopAndSendVoiceNote() {
        Context ctx = frag.getContext();
        if (!frag.vnRecording || ctx == null) return;
        frag.vnRecording = false;
        frag.mainHandler.removeCallbacks(frag.vnTimerTick);
        long durSec = Math.max(1L, (System.currentTimeMillis() - frag.vnStartMs) / 1000L);
        stopSilentVnSpeechListener();
        if (frag.vnRecorder != null) {
            try { frag.vnRecorder.stop(); } catch (Throwable ignored) {}
            try { frag.vnRecorder.release(); } catch (Throwable ignored) {}
            frag.vnRecorder = null;
        }
        hideVnRecordBar();
        final java.io.File vnFile = frag.activeVnFile;
        frag.activeVnFile = null;
        if (vnFile == null || !vnFile.exists() || vnFile.length() < 200L) {
            if (vnFile != null && vnFile.exists()) {
                try { vnFile.delete(); } catch (Throwable ignored) {}
            }
            Toast.makeText(ctx, Lang.t(ctx, "Voice Note recording is too short", "Rekaman Voice Note terlalu pendek"), Toast.LENGTH_SHORT).show();
            return;
        }
        String durLabel = String.format(Locale.US, "%d:%02d", durSec / 60L, durSec % 60L);
        String caption = frag.chatInput != null && frag.chatInput.getText() != null ? frag.chatInput.getText().toString().trim() : "";
        if (frag.chatInput != null) frag.chatInput.setText("");
        String displayMsg = "[VN: " + vnFile.getName() + " | " + durLabel + "]" + (caption.isEmpty() ? "" : ("\n" + caption));
        if (frag.welcomeContainer != null) frag.welcomeContainer.setVisibility(View.GONE);
        if (frag.chatList != null) frag.chatList.setVisibility(View.VISIBLE);
        if (frag.sessionStore != null && !frag.incognitoMode) {
            frag.sessionStore.appendMessage(frag.currentSessionId, "user", displayMsg, "", "");
        }
        frag.chatAdapter.addMessage(displayMsg, true, "", "");
        frag.scrollChatToExactBottom();
        if (frag.activeStreamTick != null) {
            frag.mainHandler.removeCallbacks(frag.activeStreamTick);
            frag.activeStreamTick = null;
        }
        if (frag.activeStreamingPos >= 0 && frag.chatAdapter != null) {
            frag.chatAdapter.setMessageStreaming(frag.activeStreamingPos, false);
            frag.activeStreamingPos = -1;
        }
        final long myReqSeq = frag.activeRequestSeq.incrementAndGet();
        AgentBrain.cancelActiveRequest();
        cancelActiveWhisperConnection();
        final int[] vnLivePos = {-1};
        frag.setBusyMode(true);
        frag.streamCancelled = false;
        frag.chatAdapter.resetLiveSteps();
        frag.chatAdapter.showTyping();
        frag.chatAdapter.setTypingStatus(Lang.t(frag.getContext(), "Listening to Voice Note...", "Mendengarkan Voice Note..."));
        frag.setAiStatus("Memproses VN...", true);

        final Context appCtx = ctx.getApplicationContext();
        final String initialTranscript = frag.vnTranscriptBuf.toString().trim();
        Thread vnThread = new Thread(() -> {
            try {
            String audioB64 = null;
            long vnLen = vnFile.length();
            if (vnLen > 0L && vnLen <= 4L * 1024L * 1024L) {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(vnFile)) {
                    byte[] buf = new byte[(int) vnLen];
                    int off = 0, r;
                    while (off < buf.length && (r = fis.read(buf, off, buf.length - off)) > 0) off += r;
                    audioB64 = android.util.Base64.encodeToString(buf, android.util.Base64.NO_WRAP);
                } catch (Throwable ignored) {}
            }
            String eff = AIConfig.getEffectiveProvider();
            String spokenTranscript = initialTranscript;
            if (!AIConfig.PROVIDER_GEMINI.equals(eff) && spokenTranscript.isEmpty()) {
                spokenTranscript = transcribeVoiceNoteViaWhisper(appCtx, eff, vnFile);
            }
            String promptForAi;
            if (!caption.isEmpty() && !spokenTranscript.isEmpty()) {
                promptForAi = caption + "\n[Isi pesan suara pengguna]: " + spokenTranscript;
            } else if (!spokenTranscript.isEmpty()) {
                promptForAi = spokenTranscript;
            } else if (!caption.isEmpty()) {
                promptForAi = caption;
            } else if (AIConfig.PROVIDER_GEMINI.equals(eff)) {
                promptForAi = "Dengarkan pesan suara pengguna ini lalu jawab dengan alami dan ringkas dalam Bahasa Indonesia.";
            } else {
                promptForAi = "Pengguna mengirim pesan suara (" + durLabel + "), namun provider API aktif tidak mendukung transkripsi audio langsung. Sarankan memakai provider Gemini atau Groq untuk pesan suara, atau tahan lama ikon mic untuk dikte.";
            }
            String sendAudio = AIConfig.PROVIDER_GEMINI.equals(eff) ? audioB64 : null;
            String sendMime = AIConfig.PROVIDER_GEMINI.equals(eff) ? "audio/mp4" : null;
            if (frag.streamCancelled || frag.activeRequestSeq.get() != myReqSeq) return;
            AgentBrain.processFull(
                promptForAi, sendAudio, sendMime,
                step -> {
                    if (!frag.streamCancelled && frag.activeRequestSeq.get() == myReqSeq) {
                        frag.postUi(() -> {
                            if (frag.streamCancelled || frag.activeRequestSeq.get() != myReqSeq) return;
                            if (vnLivePos[0] >= 0) {
                                frag.chatAdapter.removeLastAssistantIfPresent();
                                if (frag.activeStreamingPos == vnLivePos[0]) frag.activeStreamingPos = -1;
                                vnLivePos[0] = -1;
                            }
                            frag.chatAdapter.showTyping();
                            frag.chatAdapter.setTypingStatus(step);
                            frag.setAiStatus(step, true);
                        });
                    }
                },
                partial -> {
                    if (!frag.streamCancelled && frag.activeRequestSeq.get() == myReqSeq) {
                        frag.postUi(() -> {
                            if (frag.streamCancelled || frag.activeRequestSeq.get() != myReqSeq) return;
                            frag.chatAdapter.hideTyping();
                            if (vnLivePos[0] < 0) {
                                vnLivePos[0] = frag.chatAdapter.addMessage(partial, false, "", "");
                                frag.activeStreamingPos = vnLivePos[0];
                                frag.chatAdapter.setMessageStreaming(vnLivePos[0], true);
                            } else {
                                frag.chatAdapter.updateMessageAt(vnLivePos[0], partial);
                            }
                            frag.scrollChatToBottomDuringStream();
                        });
                    }
                },
                (reply, trace, fileOut) -> {
                    if (frag.activeRequestSeq.get() == myReqSeq) {
                        frag.postUi(() -> {
                            if (frag.activeRequestSeq.get() != myReqSeq) return;
                            frag.chatAdapter.hideTyping();
                            if (!frag.streamCancelled) {
                                String safeReply = reply != null ? reply : Lang.t(frag.getContext(), "No response from AI.", "Tidak ada balasan dari AI.");
                                if (frag.sessionStore != null && !frag.incognitoMode) {
                                    frag.sessionStore.appendMessage(frag.currentSessionId, "assistant", safeReply, trace, fileOut);
                                }
                                int finalPos;
                                if (vnLivePos[0] >= 0) {
                                    finalPos = vnLivePos[0];
                                    frag.chatAdapter.finalizeStreamedMessage(finalPos, safeReply, trace, fileOut, AgentBrain.getLastMetricsSummary());
                                } else {
                                    finalPos = frag.chatAdapter.addMessage(safeReply, false, trace, fileOut);
                                    frag.chatAdapter.setMessageMetrics(finalPos, AgentBrain.getLastMetricsSummary());
                                }
                                if (frag.activeStreamingPos == finalPos || frag.activeStreamingPos == vnLivePos[0]) frag.activeStreamingPos = -1;
                                frag.scrollChatToBottomDuringStream();
                            } else if (vnLivePos[0] >= 0) {
                                frag.chatAdapter.setMessageStreaming(vnLivePos[0], false);
                                if (frag.activeStreamingPos == vnLivePos[0]) frag.activeStreamingPos = -1;
                            }
                            frag.setBusyMode(false);
                            frag.setAiStatus("Siap", false);
                        });
                    }
                }
            );
            } catch (Throwable t) {
                frag.postUi(() -> {
                    if (frag.activeRequestSeq.get() != myReqSeq) return;
                    if (frag.chatAdapter != null) {
                        frag.chatAdapter.hideTyping();
                        frag.chatAdapter.addMessage(Lang.t(frag.getContext(), "Voice note failed: ", "Gagal memproses Voice Note: ") + (t.getMessage() != null ? t.getMessage() : "Error"), false);
                    }
                    frag.setBusyMode(false);
                    frag.setAiStatus("Siap", false);
                });
            }
        });
        vnThread.setDaemon(true);
        vnThread.start();
    }

}
