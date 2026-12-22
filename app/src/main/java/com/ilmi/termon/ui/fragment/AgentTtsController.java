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

final class AgentTtsController {
    private final AgentFragment frag;

    AgentTtsController(AgentFragment frag) {
        this.frag = frag;
    }

    void initTts() {
        Context ctx = frag.getContext();
        if (ctx == null || frag.tts != null) return;
        frag.tts = new TextToSpeech(ctx.getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS && frag.tts != null) {
                int res = frag.tts.setLanguage(new Locale("id", "ID"));
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    frag.tts.setLanguage(Locale.getDefault());
                }
                applySelectedVoice();
                frag.tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) {
                        if (utteranceId != null && utteranceId.startsWith("termon_chunk_")) return;
                        final long cbSeq = parseUtteranceSeq(utteranceId);
                        frag.postUi(() -> {
                            if (cbSeq >= 0 && frag.ttsSeq.get() != cbSeq) return;
                            frag.speakingPosition = -1;
                            if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(-1);
                        });
                    }
                    @Override public void onError(String utteranceId) {
                        final long cbSeq = parseUtteranceSeq(utteranceId);
                        frag.postUi(() -> {
                            if (cbSeq >= 0 && frag.ttsSeq.get() != cbSeq) return;
                            frag.speakingPosition = -1;
                            if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(-1);
                        });
                    }
                });
                frag.ttsReady = true;
            }
        });
    }

    private static long parseUtteranceSeq(String utteranceId) {
        if (utteranceId == null) return -1L;
        int sIdx = utteranceId.indexOf("_s");
        if (sIdx < 0) return -1L;
        int start = sIdx + 2;
        int end = utteranceId.indexOf('_', start);
        String num = end > start ? utteranceId.substring(start, end) : utteranceId.substring(start);
        try {
            return Long.parseLong(num);
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    void applySelectedVoice() {
        Context ctx = frag.getContext();
        if (frag.tts == null || ctx == null) return;
        android.content.SharedPreferences sp = ctx.getApplicationContext()
            .getSharedPreferences("termon_tts_prefs", Context.MODE_PRIVATE);
        String savedName = sp.getString("voice_name", "");
        float rate = sp.getFloat("voice_rate", 1.0f);
        float pitch = sp.getFloat("voice_pitch", 1.00f);
        frag.tts.setSpeechRate(rate);
        frag.tts.setPitch(pitch);
        try {
            Set<Voice> voices = frag.tts.getVoices();
            if (voices == null || voices.isEmpty()) return;
            if (!savedName.isEmpty()) {
                for (Voice v : voices) {
                    if (savedName.equals(v.getName())) {
                        frag.tts.setVoice(v);
                        return;
                    }
                }
            }
            Voice best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                String lang = v.getLocale().getLanguage();
                if (!"id".equalsIgnoreCase(lang) && !"in".equalsIgnoreCase(lang)) continue;
                int score = v.getQuality() + (v.isNetworkConnectionRequired() ? 200 : 0);
                if (score > bestScore) {
                    bestScore = score;
                    best = v;
                }
            }
            if (best != null) frag.tts.setVoice(best);
        } catch (Throwable ignored) {}
    }

    void showVoicePickerDialog() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        BottomSheetDialog sheet = frag.trackDialog(new BottomSheetDialog(ctx));
        View content = LayoutInflater.from(ctx).inflate(R.layout.sheet_voice_picker, null);
        sheet.setContentView(content);

        android.content.SharedPreferences sp = ctx.getApplicationContext()
            .getSharedPreferences("termon_tts_prefs", Context.MODE_PRIVATE);
        TextView btnDone = content.findViewById(R.id.btnCloseVoiceSheet);
        TextView btnTest = content.findViewById(R.id.btnTestVoice);
        TextView tvRateVal = content.findViewById(R.id.tvVoiceRateVal);
        SeekBar seekRate = content.findViewById(R.id.seekVoiceRate);
        LinearLayout listBox = content.findViewById(R.id.voiceListContainer);

        if (btnDone != null) btnDone.setOnClickListener(v -> sheet.dismiss());

        final String[][] modes = {
            {CloudTtsPlayer.MODE_CLOUD_ID, Lang.t(ctx, "Indonesian Cloud Voice", "Suara Cloud Indonesia"), Lang.t(ctx, "Free · Soft & clear", "Gratis · Lembut & jernih")},
            {CloudTtsPlayer.MODE_API_NOVA, "Nova (API Audio)", Lang.t(ctx, "Warm · Uses active API endpoint", "Hangat · Pakai endpoint API aktif")},
            {CloudTtsPlayer.MODE_API_SHIMMER, "Shimmer (API Audio)", Lang.t(ctx, "Smooth · Uses active API endpoint", "Halus · Pakai endpoint API aktif")},
            {CloudTtsPlayer.MODE_API_ONYX, "Onyx (API Audio)", Lang.t(ctx, "Deep · Uses active API endpoint", "Rendah · Pakai endpoint API aktif")},
            {CloudTtsPlayer.MODE_DEVICE, Lang.t(ctx, "Device Voice", "Suara Perangkat"), Lang.t(ctx, "Offline fallback", "Offline cadangan")}
        };

        float curRate = sp.getFloat("voice_rate", 1.0f);
        if (seekRate != null) seekRate.setProgress(Math.max(0, Math.min(50, Math.round((curRate - 0.75f) * 100f))));
        if (tvRateVal != null) tvRateVal.setText(String.format(Locale.US, "%.2fx", curRate));

        Runnable speakPreview = () -> {
            String activeMode = sp.getString("voice_mode", CloudTtsPlayer.MODE_CLOUD_ID);
            String voiceLabel = Lang.t(ctx, "Indonesian Cloud Voice", "Suara Cloud Indonesia");
            for (String[] m : modes) {
                if (activeMode.equals(m[0])) {
                    voiceLabel = m[1];
                    break;
                }
            }
            String sample = Lang.t(ctx, "Hello, this is a preview of " + voiceLabel + " active in Termon.", "Halo, ini pratinjau " + voiceLabel + " yang aktif di Termon.");
            speakWithNarrator(sample, -1);
        };

        if (btnTest != null) {
            AnimationHelper.attachPressScale(btnTest);
            btnTest.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                speakPreview.run();
            });
        }

        if (seekRate != null) {
            seekRate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    float val = 0.75f + (progress / 100f);
                    if (tvRateVal != null) tvRateVal.setText(String.format(Locale.US, "%.2fx", val));
                    if (fromUser) sp.edit().putFloat("voice_rate", val).apply();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) { speakPreview.run(); }
            });
        }

        final float d = ctx.getResources().getDisplayMetrics().density;
        final Runnable[] renderModes = new Runnable[1];
        renderModes[0] = () -> {
            listBox.removeAllViews();
            String activeMode = sp.getString("voice_mode", CloudTtsPlayer.MODE_CLOUD_ID);
            for (String[] m : modes) {
                boolean sel = activeMode.equals(m[0]);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(Math.round(14 * d), Math.round(11 * d), Math.round(14 * d), Math.round(11 * d));
                row.setBackgroundResource(sel ? R.drawable.sidebar_btn_primary_bg : R.drawable.sidebar_btn_subtle_bg);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = Math.round(8 * d);
                row.setLayoutParams(rlp);

                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView t1 = new TextView(ctx);
                t1.setText(m[1]);
                t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                t1.setTypeface(null, Typeface.BOLD);
                t1.setTextColor(ContextCompat.getColor(ctx, sel ? R.color.bg : R.color.text));

                TextView t2 = new TextView(ctx);
                t2.setText(m[2]);
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                t2.setTextColor(ContextCompat.getColor(ctx, sel ? R.color.bg : R.color.text_secondary));
                if (sel) t2.setAlpha(0.8f);

                col.addView(t1);
                col.addView(t2);
                row.addView(col);

                TextView badge = new TextView(ctx);
                badge.setText(sel ? Lang.t(ctx, "Active", "Aktif") : Lang.t(ctx, "Select", "Pilih"));
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                badge.setTextColor(ContextCompat.getColor(ctx, sel ? R.color.bg : R.color.text_secondary));
                row.addView(badge);

                AnimationHelper.attachPressScale(row);
                final String chosen = m[0];
                row.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    sp.edit().putString("voice_mode", chosen).apply();
                    renderModes[0].run();
                    speakPreview.run();
                });
                listBox.addView(row);
            }
        };
        renderModes[0].run();
        com.ilmi.termon.ui.BottomSheetHelper.applyTransparentHost(sheet);
        sheet.show();
    }


    void stopTtsPlayback() {
        frag.ttsSeq.incrementAndGet();
        CloudTtsPlayer.stop();
        if (frag.tts != null) {
            try { frag.tts.stop(); } catch (Throwable ignored) {}
        }
        frag.speakingPosition = -1;
        if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(-1);
    }

    void toggleSpeakMessage(int position, String rawText) {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        if (frag.speakingPosition == position && (CloudTtsPlayer.isPlaying() || (frag.tts != null && frag.tts.isSpeaking()))) {
            stopTtsPlayback();
            return;
        }
        stopTtsPlayback();
        speakWithNarrator(rawText, position);
    }

    void speakWithNarrator(String rawText, int position) {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        final long myTtsSeq = frag.ttsSeq.incrementAndGet();
        android.content.SharedPreferences sp = ctx.getApplicationContext()
            .getSharedPreferences("termon_tts_prefs", Context.MODE_PRIVATE);
        String mode = sp.getString("voice_mode", CloudTtsPlayer.MODE_CLOUD_ID);
        float rate = sp.getFloat("voice_rate", 1.0f);

        if (!CloudTtsPlayer.MODE_DEVICE.equals(mode)) {
            if (position >= 0) {
                frag.speakingPosition = position;
                if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(position);
            }
            CloudTtsPlayer.speakAsync(ctx, rawText, mode, rate, new CloudTtsPlayer.Callback() {
                @Override public void onStarted() {}
                @Override public void onCompleted() {
                    frag.postUi(() -> {
                        if (frag.ttsSeq.get() != myTtsSeq) return;
                        if (frag.speakingPosition == position) {
                            frag.speakingPosition = -1;
                            if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(-1);
                        }
                    });
                }
                @Override public void onFallbackDevice() {
                    frag.postUi(() -> {
                        if (frag.ttsSeq.get() != myTtsSeq) return;
                        if (position >= 0 && frag.speakingPosition != position) return;
                        if (frag.speakingPosition == position) {
                            frag.speakingPosition = -1;
                            if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(-1);
                        }
                        speakDeviceFallback(rawText, position);
                    });
                }
            });
            return;
        }
        speakDeviceFallback(rawText, position);
    }

    void speakDeviceFallback(String rawText, int position) {
        Context ctx = frag.getContext();
        if (ctx == null || frag.tts == null || !frag.ttsReady) {
            if (position >= 0) {
                frag.speakingPosition = -1;
                if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(-1);
            }
            return;
        }
        java.util.List<SpokenNarrator.Segment> segs = SpokenNarrator.buildSegments(ctx, rawText, true);
        if (segs.isEmpty()) return;
        applySelectedVoice();
        frag.tts.stop();
        if (position >= 0) {
            frag.speakingPosition = position;
            if (frag.chatAdapter != null) frag.chatAdapter.setSpeakingPosition(position);
        }
        final long devSeq = frag.ttsSeq.get();
        for (int i = 0; i < segs.size(); i++) {
            SpokenNarrator.Segment seg = segs.get(i);
            boolean last = (i == segs.size() - 1);
            int mode = (i == 0) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
            String uid = (position >= 0)
                ? (last ? ("termon_end_s" + devSeq + "_" + position) : ("termon_chunk_s" + devSeq + "_" + position + "_" + i))
                : ("termon_preview_s" + devSeq + "_" + i);
            frag.tts.speak(seg.text, mode, null, uid);
            if (!last && seg.pauseAfterMs > 0) {
                frag.tts.playSilentUtterance(seg.pauseAfterMs, TextToSpeech.QUEUE_ADD, "termon_chunk_pause_s" + devSeq + "_" + i);
            }
        }
    }

}
