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

final class AgentSheetsController {
    private final AgentFragment frag;

    AgentSheetsController(AgentFragment frag) {
        this.frag = frag;
    }

    void showAiToolsSheet() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colCard = ContextCompat.getColor(ctx, R.color.card2);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colAccent = ContextCompat.getColor(ctx, R.color.accent);
        int colBg = ContextCompat.getColor(ctx, R.color.bg);

        BottomSheetDialog sheet = frag.trackDialog(new BottomSheetDialog(ctx));
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.sheet_bg);
        root.setPadding(Math.round(20 * d), Math.round(12 * d), Math.round(20 * d), Math.round(24 * d));

        View handle = new View(ctx);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Math.round(38 * d), Math.round(4 * d));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Math.round(16 * d);
        handle.setLayoutParams(hlp);
        android.graphics.drawable.GradientDrawable hbg = new android.graphics.drawable.GradientDrawable();
        hbg.setCornerRadius(4 * d);
        hbg.setColor(colStroke);
        handle.setBackground(hbg);
        root.addView(handle);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(Lang.t(ctx, "AI Tools & Style", "Alat & Gaya AI"));
        tvTitle.setTextColor(colText);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        root.addView(tvTitle);

        TextView tvSub = new TextView(ctx);
        tvSub.setText(Lang.t(ctx, "Select directly without leaving the chat.", "Pilih langsung tanpa perlu keluar masuk menu."));
        tvSub.setTextColor(colSec);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Math.round(3 * d);
        slp.bottomMargin = Math.round(16 * d);
        tvSub.setLayoutParams(slp);
        root.addView(tvSub);

        boolean supportsThink = AIConfig.modelSupportsThinking(AIConfig.USER_MODEL);
        if (supportsThink) {
            final String[] tLabels = {Lang.t(ctx, "Off", "Mati"), Lang.t(ctx, "Light", "Ringan"), Lang.t(ctx, "Medium", "Sedang"), Lang.t(ctx, "Deep", "Mendalam")};
            final String[] tVals = {"off", "low", "medium", "high"};
            final String[] tDescs = {
                Lang.t(ctx, "Instant reply, saves tokens.", "Langsung jawab cepat dan hemat token."),
                Lang.t(ctx, "Brief reasoning for everyday questions.", "Penalaran singkat untuk pertanyaan harian."),
                Lang.t(ctx, "Balanced between speed and accuracy.", "Seimbang antara kecepatan dan ketelitian."),
                Lang.t(ctx, "Deep analysis for code or complex problems.", "Analisis panjang untuk kode atau masalah kompleks.")
            };
            int initT = "off".equals(AIConfig.THINKING_LEVEL) ? 0
                : ("low".equals(AIConfig.THINKING_LEVEL) ? 1
                : ("high".equals(AIConfig.THINKING_LEVEL) ? 3 : 2));
            addSegmentedSection(ctx, root, Lang.t(ctx, "Thinking Level", "Tingkat Berpikir"), tLabels, tDescs, initT, colText, colSec, colCard, colStroke, colAccent, colBg, d, idx -> {
                AIConfig.THINKING_LEVEL = tVals[idx];
                frag.refreshFeatureChipBar();
            });
        }

        final String[] sLabels = {Lang.t(ctx, "Precise", "Presisi"), Lang.t(ctx, "Balanced", "Seimbang"), Lang.t(ctx, "Creative", "Kreatif")};
        final float[] sVals = {0.2f, 0.7f, 1.0f};
        final String[] sDescs = {
            Lang.t(ctx, "Fact-focused, structured, great for coding.", "Fokus fakta, struktur rapi, cocok untuk coding."),
            Lang.t(ctx, "Natural and flexible for daily chats.", "Natural dan luwes untuk obrolan sehari-hari."),
            Lang.t(ctx, "More expressive for ideas, writing, and exploration.", "Lebih ekspresif untuk ide, tulisan, dan eksplorasi.")
        };
        int initS = AIConfig.STYLE_TEMPERATURE < 0.4f ? 0 : (AIConfig.STYLE_TEMPERATURE > 0.85f ? 2 : 1);
        addSegmentedSection(ctx, root, Lang.t(ctx, "Response Style", "Gaya Jawaban"), sLabels, sDescs, initS, colText, colSec, colCard, colStroke, colAccent, colBg, d, idx -> {
            AIConfig.STYLE_TEMPERATURE = sVals[idx];
            frag.refreshFeatureChipBar();
        });

        LinearLayout imgRow = new LinearLayout(ctx);
        imgRow.setOrientation(LinearLayout.HORIZONTAL);
        imgRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        imgRow.setPadding(Math.round(14 * d), Math.round(13 * d), Math.round(14 * d), Math.round(13 * d));
        android.graphics.drawable.GradientDrawable imgBg = new android.graphics.drawable.GradientDrawable();
        imgBg.setCornerRadius(16 * d);
        imgBg.setColor(colCard);
        imgBg.setStroke(Math.round(1 * d), colStroke);
        imgRow.setBackground(imgBg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Math.round(4 * d);
        imgRow.setLayoutParams(ilp);

        LinearLayout imgTxt = new LinearLayout(ctx);
        imgTxt.setOrientation(LinearLayout.VERTICAL);
        imgTxt.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView imgTitle = new TextView(ctx);
        imgTitle.setText(Lang.t(ctx, "Image Generation Mode", "Mode Buat Gambar"));
        imgTitle.setTextColor(colText);
        imgTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        imgTitle.setTypeface(null, Typeface.BOLD);
        imgTxt.addView(imgTitle);

        TextView imgSub = new TextView(ctx);
        imgSub.setText(Lang.t(ctx, "Next message generates an image, then automatically resets.", "Pesan berikutnya menghasilkan gambar, lalu otomatis kembali normal."));
        imgSub.setTextColor(colSec);
        imgSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        imgSub.setPadding(0, Math.round(2 * d), Math.round(10 * d), 0);
        imgTxt.addView(imgSub);
        imgRow.addView(imgTxt);

        FrameLayout swTrack = new FrameLayout(ctx);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(Math.round(46 * d), Math.round(26 * d));
        swTrack.setLayoutParams(swLp);
        swTrack.setPadding(Math.round(3 * d), Math.round(3 * d), Math.round(3 * d), Math.round(3 * d));
        android.graphics.drawable.GradientDrawable swTrackBg = new android.graphics.drawable.GradientDrawable();
        swTrackBg.setCornerRadius(13 * d);
        swTrack.setBackground(swTrackBg);

        View swThumb = new View(ctx);
        swThumb.setLayoutParams(new FrameLayout.LayoutParams(Math.round(20 * d), Math.round(20 * d)));
        android.graphics.drawable.GradientDrawable swThumbBg = new android.graphics.drawable.GradientDrawable();
        swThumbBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        swThumbBg.setColor(colBg);
        swThumb.setBackground(swThumbBg);
        swTrack.addView(swThumb);
        imgRow.addView(swTrack);

        Runnable renderImgSwitch = () -> {
            boolean on = AIConfig.IMAGE_GEN_MODE;
            swTrackBg.setColor(on ? colAccent : colStroke);
            swThumb.animate().translationX(on ? (20 * d) : 0f).setDuration(180L).start();
            if (frag.chatInput != null) {
                frag.chatInput.setHint(on ? Lang.t(ctx, "Describe the image to generate...", "Deskripsikan gambar yang ingin dibuat...") : Lang.t(ctx, "Write a message...", "Tulis pesan..."));
            }
            frag.refreshFeatureChipBar();
        };
        renderImgSwitch.run();

        AnimationHelper.attachPressScale(imgRow);
        imgRow.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            AIConfig.IMAGE_GEN_MODE = !AIConfig.IMAGE_GEN_MODE;
            renderImgSwitch.run();
        });
        root.addView(imgRow);

        LinearLayout ttsRow = new LinearLayout(ctx);
        ttsRow.setOrientation(LinearLayout.HORIZONTAL);
        ttsRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable ttsBg = new android.graphics.drawable.GradientDrawable();
        ttsBg.setColor(colCard);
        ttsBg.setCornerRadius(14 * d);
        ttsBg.setStroke(Math.round(1 * d), colStroke);
        ttsRow.setBackground(ttsBg);
        ttsRow.setPadding(Math.round(14 * d), Math.round(12 * d), Math.round(14 * d), Math.round(12 * d));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Math.round(8 * d);
        ttsRow.setLayoutParams(tlp);

        LinearLayout ttsTextCol = new LinearLayout(ctx);
        ttsTextCol.setOrientation(LinearLayout.VERTICAL);
        ttsTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView ttsTitle = new TextView(ctx);
        ttsTitle.setText(Lang.t(ctx, "Auto-Read Replies (TTS)", "Auto-Baca Jawaban (TTS)"));
        ttsTitle.setTextColor(colText);
        ttsTitle.setTextSize(14f);
        ttsTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        ttsTextCol.addView(ttsTitle);
        TextView ttsSub = new TextView(ctx);
        ttsSub.setText(Lang.t(ctx, "Automatically read AI replies aloud when done", "Otomatis bacakan jawaban AI setelah selesai"));
        ttsSub.setTextColor(colSec);
        ttsSub.setTextSize(11.5f);
        ttsTextCol.addView(ttsSub);
        ttsRow.addView(ttsTextCol);

        TextView ttsState = new TextView(ctx);
        ttsState.setText(frag.autoSpeakReplies ? Lang.t(ctx, "ON", "AKTIF") : Lang.t(ctx, "OFF", "MATI"));
        ttsState.setTextColor(frag.autoSpeakReplies ? colAccent : colSec);
        ttsState.setTextSize(11.5f);
        ttsState.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        ttsRow.addView(ttsState);

        AnimationHelper.attachPressScale(ttsRow);
        ttsRow.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            frag.autoSpeakReplies = !frag.autoSpeakReplies;
            ctx.getSharedPreferences("termon_ai_ui", Context.MODE_PRIVATE).edit().putBoolean("auto_tts", frag.autoSpeakReplies).apply();
            ttsState.setText(frag.autoSpeakReplies ? Lang.t(ctx, "ON", "AKTIF") : Lang.t(ctx, "OFF", "MATI"));
            ttsState.setTextColor(frag.autoSpeakReplies ? colAccent : colSec);
        });
        root.addView(ttsRow);

        sheet.setContentView(root);
        sheet.setOnShowListener(dlg -> {
            FrameLayout bs = sheet.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bs != null) bs.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        });
        sheet.show();
    }

    void addSegmentedSection(
        Context ctx, LinearLayout parent, String label, String[] items, String[] descs, int initialIdx,
        int colText, int colSec, int colCard, int colStroke, int colAccent, int colBg, float d,
        com.ilmi.termon.ui.BottomSheetHelper.OnOptionSelected onPick
    ) {
        TextView tvLbl = new TextView(ctx);
        tvLbl.setText(label);
        tvLbl.setTextColor(colText);
        tvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvLbl.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.bottomMargin = Math.round(7 * d);
        tvLbl.setLayoutParams(llp);
        parent.addView(tvLbl);

        FrameLayout track = new FrameLayout(ctx);
        track.setPadding(Math.round(3 * d), Math.round(3 * d), Math.round(3 * d), Math.round(3 * d));
        android.graphics.drawable.GradientDrawable trackBg = new android.graphics.drawable.GradientDrawable();
        trackBg.setCornerRadius(14 * d);
        trackBg.setColor(colCard);
        trackBg.setStroke(Math.round(1 * d), colStroke);
        track.setBackground(trackBg);
        track.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.round(40 * d)));

        View indicator = new View(ctx);
        android.graphics.drawable.GradientDrawable indBg = new android.graphics.drawable.GradientDrawable();
        indBg.setCornerRadius(11 * d);
        indBg.setColor(colAccent);
        indicator.setBackground(indBg);
        indicator.setLayoutParams(new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
        track.addView(indicator);

        LinearLayout segRow = new LinearLayout(ctx);
        segRow.setOrientation(LinearLayout.HORIZONTAL);
        segRow.setLayoutParams(new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        final TextView[] segViews = new TextView[items.length];
        final int[] activeIdx = {initialIdx};

        TextView tvDesc = new TextView(ctx);
        tvDesc.setText(descs[initialIdx]);
        tvDesc.setTextColor(colSec);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Math.round(6 * d);
        dlp.bottomMargin = Math.round(14 * d);
        tvDesc.setLayoutParams(dlp);

        Runnable moveIndicator = () -> {
            int tw = track.getWidth() - track.getPaddingLeft() - track.getPaddingRight();
            if (tw <= 0) return;
            int sw = tw / items.length;
            ViewGroup.LayoutParams ilp = indicator.getLayoutParams();
            if (ilp.width != sw) {
                ilp.width = sw;
                indicator.setLayoutParams(ilp);
            }
            indicator.animate().translationX(activeIdx[0] * sw).setDuration(200L).start();
        };

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView seg = new TextView(ctx);
            seg.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            seg.setGravity(android.view.Gravity.CENTER);
            seg.setText(items[i]);
            seg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            seg.setTypeface(null, i == initialIdx ? Typeface.BOLD : Typeface.NORMAL);
            seg.setTextColor(i == initialIdx ? colBg : colSec);
            seg.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                activeIdx[0] = idx;
                for (int j = 0; j < segViews.length; j++) {
                    segViews[j].setTextColor(j == idx ? colBg : colSec);
                    segViews[j].setTypeface(null, j == idx ? Typeface.BOLD : Typeface.NORMAL);
                }
                tvDesc.setText(descs[idx]);
                moveIndicator.run();
                if (onPick != null) onPick.onSelect(idx);
            });
            segViews[i] = seg;
            segRow.addView(seg);
        }

        track.addView(segRow);
        parent.addView(track);
        parent.addView(tvDesc);
        track.post(() -> {
            int tw = track.getWidth() - track.getPaddingLeft() - track.getPaddingRight();
            if (tw > 0) {
                int sw = tw / items.length;
                ViewGroup.LayoutParams ilp = indicator.getLayoutParams();
                ilp.width = sw;
                indicator.setLayoutParams(ilp);
                indicator.setTranslationX(activeIdx[0] * sw);
            }
        });
    }


    void showModelPickerSheet() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        AIConfig.load(ctx);
        BottomSheetDialog sheet = frag.trackDialog(new BottomSheetDialog(ctx));
        View content = LayoutInflater.from(ctx).inflate(R.layout.sheet_model_picker, null);
        sheet.setContentView(content);

        TextView badge = content.findViewById(R.id.sheetProviderBadge);
        View provScroll = content.findViewById(R.id.sheetProviderScroll);
        LinearLayout provBar = content.findViewById(R.id.sheetProviderBar);
        View searchRow = content.findViewById(R.id.sheetSearchRow);
        EditText searchInput = content.findViewById(R.id.sheetModelSearch);
        TextView btnFree = content.findViewById(R.id.btnSheetFilterFree);
        TextView btnRefresh = content.findViewById(R.id.btnSheetRefreshModels);
        TextView tvCount = content.findViewById(R.id.tvSheetModelCount);
        TextView tvEmpty = content.findViewById(R.id.tvSheetModelEmpty);
        RecyclerView rv = content.findViewById(R.id.sheetModelRecycler);
        MaterialButton manageBtn = content.findViewById(R.id.btnSheetManageApi);
        float d = frag.getResources().getDisplayMetrics().density;

        final List<String> configured = AIConfig.getConfiguredProviders(ctx);
        if (configured.isEmpty()) {
            badge.setText("API");
            if (tvEmpty != null) {
                tvEmpty.setVisibility(View.VISIBLE);
                tvEmpty.setText(Lang.t(ctx, "No API Key saved yet. Paste your own free API Key (Gemini, Groq, or OpenRouter) in settings to unlock all models.", "Belum ada API Key yang tersimpan. Tempel API Key gratis pribadimu (Gemini, Groq, atau OpenRouter) di pengaturan biar semua Model langsung muncul."));
            }
            if (manageBtn != null) manageBtn.setText(Lang.t(ctx, "Set API Key", "Atur API Key"));
        } else {
            String curProv = AIConfig.getEffectiveProvider();
            if (curProv.isEmpty() || !configured.contains(curProv)) curProv = configured.get(0);
            final String[] viewingProv = {curProv};
            final boolean[] freeOnly = {false};
            final List<String> activePool = new ArrayList<>();

            ModelListAdapter adapter = new ModelListAdapter();
            rv.setLayoutManager(new LinearLayoutManager(ctx));
            rv.setAdapter(adapter);
            rv.setVisibility(View.VISIBLE);
            if (searchRow != null) searchRow.setVisibility(View.VISIBLE);
            if (tvCount != null) tvCount.setVisibility(View.VISIBLE);

            adapter.setOnModelSelectedListener(m -> {
                String prov = viewingProv[0];
                AIConfig.setModelForProvider(ctx, prov, m);
                AgentBrain.onModelChanged(m);
                frag.refreshContextRing();
                AIConfig.selectProvider(ctx, prov);
                frag.refreshModelPill();
                frag.refreshSidebarApiBadge();
                sheet.dismiss();
            });

            final Runnable[] applyFilter = new Runnable[1];
            applyFilter[0] = () -> {
                String prov = viewingProv[0];
                String q = searchInput != null ? searchInput.getText().toString().trim().toLowerCase() : "";
                List<String> filtered = new ArrayList<>();
                for (String m : activePool) {
                    String low = m.toLowerCase();
                    if (!q.isEmpty() && !low.contains(q)) continue;
                    boolean looksFree = low.endsWith(":free") || low.equals("openrouter/free");
                    if (freeOnly[0] && !looksFree) continue;
                    filtered.add(m);
                }
                String curEffective = AIConfig.getEffectiveProvider();
                String curSel = prov.equals(curEffective) ? AIConfig.USER_MODEL : AIConfig.getModelForProvider(ctx, prov);
                adapter.submitList(filtered, curSel);
                if (tvCount != null) {
                    tvCount.setText(Lang.t(ctx, "Showing " + filtered.size() + " of " + activePool.size() + (freeOnly[0] ? " free models" : " models"), "Menampilkan " + filtered.size() + " dari " + activePool.size() + (freeOnly[0] ? " Model gratis" : " Model")));
                }
                if (tvEmpty != null) {
                    boolean empty = filtered.isEmpty();
                    tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                    if (empty) tvEmpty.setText(Lang.t(ctx, "No models match your search.", "Tidak ada Model yang cocok dengan pencarian."));
                    rv.setVisibility(empty ? View.GONE : View.VISIBLE);
                }
            };

            final Runnable[] loadPoolForProv = new Runnable[1];
            final Runnable[] fetchLive = new Runnable[1];

            fetchLive[0] = () -> {
                final String prov = viewingProv[0];
                if (AIConfig.PROVIDER_CLAUDE.equals(prov)) return;
                final String key = AIConfig.getKeyForProvider(ctx, prov);
                final String base = AIConfig.getBaseUrlForProvider(ctx, prov);
                if (key.isEmpty() && !AIConfig.PROVIDER_OPENROUTER.equals(prov)) return;
                if (btnRefresh != null) btnRefresh.setText("...");
                if (tvCount != null) tvCount.setText(Lang.t(ctx, "Loading model list...", "Memuat daftar Model..."));
                new Thread(() -> {
                    List<String> fetched = new WorkerAI(ctx).fetchAvailableModels(prov, key, base);
                    frag.postUi(() -> {
                            if (btnRefresh != null) btnRefresh.setText(Lang.t(ctx, "Reload", "Muat"));
                            if (!prov.equals(viewingProv[0])) return;
                            if (fetched != null && !fetched.isEmpty()) {
                                AIConfig.saveCachedModels(ctx, prov, fetched);
                                activePool.clear();
                                activePool.addAll(fetched);
                                if (AIConfig.PROVIDER_CUSTOM.equals(prov)) {
                                    String curM = AIConfig.getModelForProvider(ctx, prov);
                                    if (curM == null || curM.trim().isEmpty() || !fetched.contains(curM)) {
                                        String autoM = fetched.get(0);
                                        AIConfig.setModelForProvider(ctx, prov, autoM);
                AgentBrain.onModelChanged(autoM);
                frag.refreshContextRing();
                                        if (prov.equals(AIConfig.getEffectiveProvider())) {
                                            AIConfig.USER_MODEL = autoM;
                                            AIConfig.save(ctx);
                                        }
                                    }
                                }
                            }
                            applyFilter[0].run();
                    });
                }).start();
            };

            loadPoolForProv[0] = () -> {
                String prov = viewingProv[0];
                badge.setText(prov.toUpperCase());
                activePool.clear();
                List<String> cached = AIConfig.getCachedModels(ctx, prov);
                if (!cached.isEmpty()) {
                    activePool.addAll(cached);
                } else {
                    String savedModel = AIConfig.getModelForProvider(ctx, prov);
                    if (savedModel != null && !savedModel.isEmpty()) activePool.add(savedModel);
                    for (String m : AIConfig.getModelsForProvider(prov)) {
                        if (!activePool.contains(m)) activePool.add(m);
                    }
                }
                if (btnFree != null) {
                    boolean hasFreeTag = false;
                    for (String m : activePool) {
                        String lm = m.toLowerCase(Locale.US);
                        if (lm.endsWith(":free") || lm.equals("openrouter/free")) {
                            hasFreeTag = true;
                            break;
                        }
                    }
                    if (!hasFreeTag) {
                        freeOnly[0] = false;
                        btnFree.setBackgroundResource(R.drawable.badge_bg);
                        btnFree.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                        btnFree.setVisibility(View.GONE);
                    } else {
                        btnFree.setVisibility(View.VISIBLE);
                    }
                }
                applyFilter[0].run();
                if (cached.isEmpty()) {
                    fetchLive[0].run();
                }
            };

            if (configured.size() > 1 && provScroll != null && provBar != null) {
                provScroll.setVisibility(View.VISIBLE);
                final Runnable[] renderProvs = new Runnable[1];
                renderProvs[0] = () -> {
                    provBar.removeAllViews();
                    for (String cp : configured) {
                        boolean activeP = cp.equals(viewingProv[0]);
                        TextView pill = new TextView(ctx);
                        pill.setText(cp.toUpperCase());
                        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        pill.setTypeface(null, Typeface.BOLD);
                        pill.setPadding(Math.round(12 * d), Math.round(7 * d), Math.round(12 * d), Math.round(7 * d));
                        pill.setBackgroundResource(activeP ? R.drawable.active_pill_bg : R.drawable.badge_bg);
                        pill.setTextColor(ContextCompat.getColor(ctx, activeP ? R.color.bg : R.color.text_secondary));
                        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        plp.setMarginEnd(Math.round(6 * d));
                        pill.setLayoutParams(plp);
                        pill.setOnClickListener(v -> {
                            HapticFeedback.tap(v);
                            viewingProv[0] = cp;
                            renderProvs[0].run();
                            loadPoolForProv[0].run();
                        });
                        provBar.addView(pill);
                    }
                };
                renderProvs[0].run();
            }

            if (searchInput != null) {
                searchInput.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                    @Override public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter[0].run(); }
                    @Override public void afterTextChanged(Editable s) {}
                });
            }
            if (btnFree != null) {
                btnFree.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    freeOnly[0] = !freeOnly[0];
                    btnFree.setBackgroundResource(freeOnly[0] ? R.drawable.active_pill_bg : R.drawable.badge_bg);
                    btnFree.setTextColor(ContextCompat.getColor(ctx, freeOnly[0] ? R.color.bg : R.color.text_secondary));
                    applyFilter[0].run();
                });
            }
            if (btnRefresh != null) {
                btnRefresh.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    fetchLive[0].run();
                });
            }

            loadPoolForProv[0].run();
            if (manageBtn != null) manageBtn.setText(Lang.t(ctx, "Manage API Key & Switch Provider", "Kelola API Key & Ganti Provider"));
        }

        if (manageBtn != null) {
            manageBtn.setOnClickListener(v -> {
                sheet.dismiss();
                frag.startActivity(new Intent(ctx, AISettingsActivity.class));
            });
        }
        com.ilmi.termon.ui.BottomSheetHelper.applyExpandableSheet(sheet, content);
        sheet.show();
    }


    void maybeShowFirstTimeGuide() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        boolean openSenseMode = frag.getActivity() != null && frag.getActivity().getIntent() != null
            && frag.getActivity().getIntent().getBooleanExtra("open_sense", false);
        if (openSenseMode) return;
        android.content.SharedPreferences gp = ctx.getApplicationContext()
            .getSharedPreferences("termon_guides", Context.MODE_PRIVATE);
        if (gp.getBoolean("chat_guide_v1_done", false)) return;

        frag.mainHandler.postDelayed(() -> {
            Activity act = frag.getActivity();
            if (!frag.isAdded() || act == null || act.isFinishing() || act.isDestroyed()) return;
            try {
                showInteractiveChatGuide(gp);
            } catch (android.view.WindowManager.BadTokenException ignored) {}
        }, 420L);
    }

    void showInteractiveChatGuide(android.content.SharedPreferences gp) {
        Activity act = frag.getActivity();
        Context ctx = frag.getContext();
        if (!frag.isAdded() || ctx == null || act == null || act.isFinishing() || act.isDestroyed()) return;
        final String[] titles = {
            Lang.t(ctx, "Code Sandbox, Research & Screen Control", "Sandbox Kode, Riset & Kontrol Layar"),
            Lang.t(ctx, "Learn & Plan Faster", "Belajar & Susun Rencana Lebih Cepat"),
            Lang.t(ctx, "Use Your Own API Key & Model", "Pakai API Key & Model Sendiri"),
            Lang.t(ctx, "Attachments, History & Safe Skills", "Lampiran, Riwayat & Skill Aman")
        };
        final String[] descs = {
            Lang.t(ctx, "Edit code files in a local Sandbox, read web pages or GitHub repos, and automate screen taps via Accessibility.", "Edit file kode di ruang kerja lokal, baca halaman web atau repo GitHub, sampai bantu ketuk otomatis di layar lewat Accessibility."),
            Lang.t(ctx, "Chat supports quick option cards, interactive practice quizzes with explanations, and checkable step checklists.", "Obrolan mendukung kartu pilihan cepat, latihan kuis langsung dengan pembahasan, serta checklist langkah kerja yang bisa dicentang."),
            Lang.t(ctx, "Tap the Model name in the top bar to switch providers anytime. You can also set a Companion Model in the Advanced tab.", "Ketuk nama Model di bar atas untuk ganti provider kapan saja. Kamu juga bisa pasang Model Pendamping di tab Lanjutan."),
            Lang.t(ctx, "Open the top-left menu to search chat history, check device permissions, or call a Skill with @.", "Buka menu kiri atas untuk cari riwayat chat, cek izin perangkat, atau panggil Skill lewat tanda @.")
        };
        final int[] icons = {
            R.drawable.ic_nav_ai,
            R.drawable.ic_tile_smart,
            R.drawable.ic_gs_hz,
            R.drawable.ic_security
        };
        final String[][] points = {
            {Lang.t(ctx, "Write, patch, rollback, and zip files right on your phone", "Tulis, patch, rollback, dan zip file langsung di HP"), Lang.t(ctx, "Read web links, YouTube transcripts, and ZIP archives", "Baca tautan web, transkrip YouTube, dan arsip ZIP"), Lang.t(ctx, "Help run screen actions when Accessibility is enabled", "Bantu jalankan aksi layar saat Accessibility aktif")},
            {Lang.t(ctx, "Quick choice cards without long typing", "Kartu pilihan tanpa harus mengetik panjang"), Lang.t(ctx, "Practice quizzes with instant grading", "Latihan kuis dengan koreksi otomatis"), Lang.t(ctx, "Action checklists with clear progress", "Checklist langkah kerja dengan progres yang jelas")},
            {Lang.t(ctx, "Personal API Key stored encrypted on device", "API Key pribadi tersimpan terenkripsi di perangkat"), Lang.t(ctx, "Supports Gemini, Groq, OpenRouter, OpenAI, Claude, DeepSeek", "Dukung Gemini, Groq, OpenRouter, OpenAI, Claude, DeepSeek"), Lang.t(ctx, "Dedicated Companion Model for screen control", "Pisahkan Model Pendamping untuk kontrol layar")},
            {Lang.t(ctx, "Send multiple files, photos, code, or Voice Notes", "Kirim banyak file, foto, kode, atau Voice Note"), Lang.t(ctx, "Filter chat history by topic or task", "Saring riwayat obrolan per topik atau tugas"), Lang.t(ctx, "Custom Skills are automatically security-scanned first", "Skill custom otomatis dipindai keamanannya sebelum aktif")}
        };
        final int[] step = {0};

        BottomSheetDialog guide = frag.trackDialog(new BottomSheetDialog(ctx));
        View content = LayoutInflater.from(ctx).inflate(R.layout.sheet_guide_card, null);
        guide.setContentView(content);
        guide.setCancelable(true);

        TextView tvStep = content.findViewById(R.id.guideStepBadge);
        android.widget.ProgressBar pbGuide = content.findViewById(R.id.guideProgressBar);
        View slideBody = content.findViewById(R.id.guideSlideBody);
        android.widget.ImageView ivIcon = content.findViewById(R.id.guideIcon);
        TextView tvTitle = content.findViewById(R.id.guideTitle);
        TextView tvDesc = content.findViewById(R.id.guideDesc);
        LinearLayout llHighlights = content.findViewById(R.id.guideHighlights);
        TextView btnSkip = content.findViewById(R.id.btnSkipGuide);
        TextView btnPrev = content.findViewById(R.id.btnPrevGuide);
        TextView btnNext = content.findViewById(R.id.btnNextGuide);

        AnimationHelper.attachPressScale(btnNext);
        if (btnPrev != null) AnimationHelper.attachPressScale(btnPrev);

        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = androidx.core.content.ContextCompat.getColor(ctx, R.color.text);
        int colSec = androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary);
        int colCard2 = androidx.core.content.ContextCompat.getColor(ctx, R.color.card2);
        int colStroke = androidx.core.content.ContextCompat.getColor(ctx, R.color.stroke);

        Runnable render = () -> {
            int s = step[0];
            tvStep.setText("0" + (s + 1) + " / 0" + titles.length);
            if (pbGuide != null) AnimationHelper.animateProgress(pbGuide, Math.round(((s + 1) * 100f) / titles.length));
            if (ivIcon != null) ivIcon.setImageResource(icons[s]);
            tvTitle.setText(titles[s]);
            tvDesc.setText(descs[s]);
            if (llHighlights != null) {
                llHighlights.removeAllViews();
                for (String pt : points[s]) {
                    LinearLayout item = new LinearLayout(ctx);
                    item.setOrientation(LinearLayout.HORIZONTAL);
                    item.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                    bg.setColor(colCard2);
                    bg.setCornerRadius(12f * d);
                    bg.setStroke(Math.max(1, Math.round(1f * d)), colStroke);
                    item.setBackground(bg);
                    item.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = Math.round(8 * d);
                    item.setLayoutParams(lp);

                    View dot = new View(ctx);
                    android.graphics.drawable.GradientDrawable dg = new android.graphics.drawable.GradientDrawable();
                    dg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                    dg.setColor(colSec);
                    dot.setBackground(dg);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Math.round(6 * d), Math.round(6 * d));
                    dlp.setMarginEnd(Math.round(10 * d));
                    dot.setLayoutParams(dlp);

                    TextView tvPt = new TextView(ctx);
                    tvPt.setText(pt);
                    tvPt.setTextColor(colText);
                    tvPt.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
                    tvPt.setLineSpacing(0f, 1.24f);
                    tvPt.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    item.addView(dot);
                    item.addView(tvPt);
                    llHighlights.addView(item);
                }
            }
            if (btnPrev != null) btnPrev.setVisibility(s > 0 ? View.VISIBLE : View.GONE);
            btnNext.setText(s == titles.length - 1 ? Lang.t(ctx, "Get Started", "Mulai Sekarang") : Lang.t(ctx, "Next", "Lanjut"));
            if (slideBody != null && AnimationHelper.animationsEnabled()) {
                slideBody.animate().cancel();
                slideBody.setAlpha(0f);
                slideBody.setTranslationX(14f * d);
                slideBody.animate().alpha(1f).translationX(0f).setDuration(200L)
                    .setInterpolator(AgentFragment.EASE_OUT).start();
            }
        };
        render.run();

        btnSkip.setOnClickListener(v -> {
            gp.edit().putBoolean("chat_guide_v1_done", true).apply();
            guide.dismiss();
        });
        if (btnPrev != null) {
            btnPrev.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (step[0] > 0) {
                    step[0]--;
                    render.run();
                }
            });
        }
        btnNext.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            if (step[0] < titles.length - 1) {
                step[0]++;
                render.run();
            } else {
                gp.edit().putBoolean("chat_guide_v1_done", true).apply();
                guide.dismiss();
            }
        });
        com.ilmi.termon.ui.BottomSheetHelper.applyTransparentHost(guide);
        guide.setOnDismissListener(dLog -> {
            frag.activeDialogs.remove(guide);
            gp.edit().putBoolean("chat_guide_v1_done", true).apply();
        });
        try {
            if (frag.isAdded() && !act.isFinishing() && !act.isDestroyed()) {
                guide.show();
            }
        } catch (android.view.WindowManager.BadTokenException ignored) {}
    }


    void showCustomSkillManagerSheet() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        BottomSheetDialog sheet = frag.trackDialog(new BottomSheetDialog(ctx));
        float d = ctx.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.sheet_bg);
        root.setPadding(Math.round(20 * d), Math.round(14 * d), Math.round(20 * d), Math.round(24 * d));

        View handle = new View(ctx);
        handle.setBackgroundResource(R.drawable.sheet_handle_bg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Math.round(38 * d), Math.round(4 * d));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Math.round(14 * d);
        handle.setLayoutParams(hlp);
        root.addView(handle);

        TextView tvHead = new TextView(ctx);
        tvHead.setText(Lang.t(ctx, "Custom Skills (@)", "Skill Custom (@)"));
        tvHead.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        tvHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        tvHead.setTypeface(null, Typeface.BOLD);
        root.addView(tvHead);

        TextView tvSub = new TextView(ctx);
        tvSub.setText(Lang.t(ctx, "Create your own @ commands. Built-in Termon Skills stay active automatically.", "Buat perintah @ sendiri. Skill bawaan Termon tetap aktif otomatis."));
        tvSub.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvSub.setPadding(0, Math.round(3 * d), 0, Math.round(14 * d));
        root.addView(tvSub);

        androidx.core.widget.NestedScrollView skillScroll = new androidx.core.widget.NestedScrollView(ctx);
        skillScroll.setFillViewport(true);
        skillScroll.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout formBody = new LinearLayout(ctx);
        formBody.setOrientation(LinearLayout.VERTICAL);
        skillScroll.addView(formBody);
        root.addView(skillScroll);

        EditText etTag = new EditText(ctx);
        etTag.setHint(Lang.t(ctx, "Skill tag, e.g. @editor or @copy", "Tag Skill, misal: @editor atau @copy"));
        etTag.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        etTag.setHintTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
        etTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        etTag.setBackgroundResource(R.drawable.input_field_bg);
        etTag.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
        etTag.setSingleLine(true);
        LinearLayout.LayoutParams elp1 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp1.bottomMargin = Math.round(8 * d);
        etTag.setLayoutParams(elp1);
        formBody.addView(etTag);

        EditText etTitle = new EditText(ctx);
        etTitle.setHint(Lang.t(ctx, "Short description (optional)", "Deskripsi singkat (opsional)"));
        etTitle.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        etTitle.setHintTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
        etTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        etTitle.setBackgroundResource(R.drawable.input_field_bg);
        etTitle.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
        etTitle.setSingleLine(true);
        LinearLayout.LayoutParams elp2 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp2.bottomMargin = Math.round(8 * d);
        etTitle.setLayoutParams(elp2);
        formBody.addView(etTitle);

        EditText etInst = new EditText(ctx);
        etInst.setHint(Lang.t(ctx, "Instructions for AI when this Skill is invoked...", "Instruksi untuk AI saat Skill ini dipanggil..."));
        etInst.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        etInst.setHintTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
        etInst.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        etInst.setBackgroundResource(R.drawable.input_field_bg);
        etInst.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
        etInst.setMinLines(3);
        etInst.setMaxLines(5);
        etInst.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        LinearLayout.LayoutParams elp3 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp3.bottomMargin = Math.round(10 * d);
        etInst.setLayoutParams(elp3);
        formBody.addView(etInst);

        TextView btnSave = new TextView(ctx);
        btnSave.setText(Lang.t(ctx, "Save Skill", "Simpan Skill"));
        btnSave.setGravity(android.view.Gravity.CENTER);
        btnSave.setTextColor(ContextCompat.getColor(ctx, R.color.bg));
        btnSave.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        btnSave.setTypeface(null, Typeface.BOLD);
        btnSave.setBackgroundResource(R.drawable.sidebar_btn_primary_bg);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.round(40 * d));
        slp.bottomMargin = Math.round(14 * d);
        btnSave.setLayoutParams(slp);
        AnimationHelper.attachPressScale(btnSave);
        formBody.addView(btnSave);

        LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        formBody.addView(listBox);

        final Runnable[] refreshList = new Runnable[1];
        refreshList[0] = () -> {
            listBox.removeAllViews();
            java.util.List<com.ilmi.termon.agent.CustomSkillStore.CustomSkill> items = com.ilmi.termon.agent.CustomSkillStore.list(ctx);
            if (items.isEmpty()) {
                TextView empty = new TextView(ctx);
                empty.setText(Lang.t(ctx, "No custom Skills saved yet.", "Belum ada Skill custom tersimpan."));
                empty.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                listBox.addView(empty);
                return;
            }
            for (com.ilmi.termon.agent.CustomSkillStore.CustomSkill cs : items) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setBackgroundResource(R.drawable.input_field_bg);
                row.setPadding(Math.round(12 * d), Math.round(9 * d), Math.round(8 * d), Math.round(9 * d));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = Math.round(6 * d);
                row.setLayoutParams(rlp);

                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView t1 = new TextView(ctx);
                com.ilmi.termon.agent.SkillSecurityScanner.ScanResult rowScan =
                    com.ilmi.termon.agent.SkillSecurityScanner.scan(cs.tag + " " + cs.title, cs.instruction);
                String riskTag = rowScan.isBlocked() ? Lang.t(ctx, " · [BLOCKED]", " · [BLOKIR]") : (rowScan.hasWarning() ? Lang.t(ctx, " · [WARNING]", " · [PERINGATAN]") : "");
                t1.setText(cs.tag + " · " + cs.title + riskTag);
                t1.setTextColor(ContextCompat.getColor(ctx, R.color.text));
                t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                t1.setTypeface(null, Typeface.BOLD);
                TextView t2 = new TextView(ctx);
                t2.setText(cs.instruction);
                t2.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                t2.setMaxLines(2);
                t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(t1);
                col.addView(t2);
                row.addView(col);

                ImageButton del = new ImageButton(ctx);
                del.setImageResource(R.drawable.ic_close_small);
                del.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                del.setPadding(Math.round(6 * d), Math.round(6 * d), Math.round(6 * d), Math.round(6 * d));
                android.util.TypedValue rip = new android.util.TypedValue();
                ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rip, true);
                del.setBackgroundResource(rip.resourceId);
                del.setLayoutParams(new LinearLayout.LayoutParams(Math.round(32 * d), Math.round(32 * d)));
                del.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    com.ilmi.termon.agent.CustomSkillStore.delete(ctx, cs.tag);
                    refreshList[0].run();
                });
                row.addView(del);
                row.setOnClickListener(v -> {
                    etTag.setText(cs.tag);
                    etTitle.setText(cs.title);
                    etInst.setText(cs.instruction);
                });
                listBox.addView(row);
            }
        };
        refreshList[0].run();

        btnSave.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            String tag = com.ilmi.termon.agent.CustomSkillStore.normalizeTag(etTag.getText().toString());
            String inst = etInst.getText().toString().trim();
            if (tag.isEmpty() || inst.isEmpty()) {
                Toast.makeText(ctx, Lang.t(ctx, "Enter both the Skill tag and instructions first", "Isi tag Skill dan instruksinya dulu"), Toast.LENGTH_SHORT).show();
                return;
            }
            String titleVal = etTitle.getText().toString();
            com.ilmi.termon.agent.CustomSkillStore.SaveResult res =
                com.ilmi.termon.agent.CustomSkillStore.saveWithAudit(ctx, tag, titleVal, inst, false);
            if (res.scan.isBlocked()) {
                BottomSheetHelper.showConfirm(
                    ctx,
                    Lang.t(ctx, "Skill Blocked (Critical Risk)", "Skill Diblokir (Risiko Kritis)"),
                    res.scan.toCompactSummary() + "\n\n" + res.scan.toDetailedReport(),
                    Lang.t(ctx, "Close", "Tutup"),
                    true,
                    null
                );
                return;
            }
            if (res.needsWarningConfirmation) {
                BottomSheetHelper.showConfirm(
                    ctx,
                    Lang.t(ctx, "Skill Security Warning", "Peringatan Keamanan Skill"),
                    res.scan.toCompactSummary() + "\n\n" + res.scan.toDetailedReport(),
                    Lang.t(ctx, "Save Anyway", "Tetap Simpan"),
                    true,
                    () -> {
                        com.ilmi.termon.agent.CustomSkillStore.saveWithAudit(ctx, tag, titleVal, inst, true);
                        etTag.setText("");
                        etTitle.setText("");
                        etInst.setText("");
                        refreshList[0].run();
                        Toast.makeText(ctx, Lang.t(ctx, "Skill " + tag + " saved (with warning)", "Skill " + tag + " tersimpan (dengan peringatan)"), Toast.LENGTH_SHORT).show();
                    }
                );
                return;
            }
            if (res.saved) {
                etTag.setText("");
                etTitle.setText("");
                etInst.setText("");
                refreshList[0].run();
                Toast.makeText(ctx, Lang.t(ctx, "Skill " + tag + " saved", "Skill " + tag + " tersimpan"), Toast.LENGTH_SHORT).show();
            }
        });

        sheet.setContentView(root);
        sheet.getBehavior().setSkipCollapsed(true);
        com.ilmi.termon.ui.BottomSheetHelper.applyExpandableSheet(sheet, root);
        sheet.show();
    }


    private static String fmtTokCount(long tok) {
        if (tok >= 1_000_000L) return String.format(java.util.Locale.US, "%.2fM", tok / 1_000_000.0);
        if (tok >= 1_000L) return String.format(java.util.Locale.US, "%.1fK", tok / 1_000.0);
        return String.valueOf(Math.max(0L, tok));
    }

    private void addContextKvRow(Context ctx, LinearLayout card, float d, String label, String value, int colSec, int colText, int colStroke, boolean withDivider) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Math.round(14 * d), Math.round(11 * d), Math.round(14 * d), Math.round(11 * d));

        TextView tvK = new TextView(ctx);
        tvK.setText(label);
        tvK.setTextColor(colSec);
        tvK.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvK.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tvK);

        TextView tvV = new TextView(ctx);
        tvV.setText(value);
        tvV.setTextColor(colText);
        tvV.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvV.setTypeface(null, Typeface.BOLD);
        tvV.setFontFeatureSettings("tnum");
        row.addView(tvV);

        card.addView(row);
        if (withDivider) {
            View div = new View(ctx);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.75f * d)));
            dlp.leftMargin = Math.round(14 * d);
            dlp.rightMargin = Math.round(14 * d);
            div.setLayoutParams(dlp);
            div.setBackgroundColor(colStroke);
            div.setAlpha(0.55f);
            card.addView(div);
        }
    }

    void showContextWindowSheet() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        AgentBrain.ContextSnapshot cs = AgentBrain.getContextSnapshot();
        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colCard2 = ContextCompat.getColor(ctx, R.color.card2);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int barCol = cs.percent >= 85 ? 0xFFDC2626 : (cs.percent >= 65 ? 0xFFD97706 : colText);

        BottomSheetDialog sheet = frag.trackDialog(new BottomSheetDialog(ctx));
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.sheet_bg);
        root.setPadding(Math.round(20 * d), Math.round(10 * d), Math.round(20 * d), Math.round(24 * d));

        View handle = new View(ctx);
        handle.setBackgroundResource(R.drawable.sheet_handle_bg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Math.round(36 * d), Math.round(4 * d));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Math.round(16 * d);
        handle.setLayoutParams(hlp);
        root.addView(handle);

        TextView title = new TextView(ctx);
        title.setText(Lang.t(ctx, "Context Window", "Konteks Chat Ini"));
        title.setTextColor(colText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextView sub = new TextView(ctx);
        String mdl = (cs.modelId != null && !cs.modelId.isEmpty()) ? cs.modelId : AIConfig.getActiveModelLabel();
        sub.setText(mdl);
        sub.setTextColor(colSec);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, Math.round(2 * d), 0, Math.round(16 * d));
        root.addView(sub);

        LinearLayout heroRow = new LinearLayout(ctx);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(android.view.Gravity.BOTTOM);

        TextView tvPct = new TextView(ctx);
        tvPct.setText(cs.percent + "%");
        tvPct.setTextColor(barCol);
        tvPct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f);
        tvPct.setTypeface(null, Typeface.BOLD);
        tvPct.setFontFeatureSettings("tnum");
        tvPct.setIncludeFontPadding(false);
        tvPct.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        heroRow.addView(tvPct);

        LinearLayout rightCol = new LinearLayout(ctx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setGravity(android.view.Gravity.END);

        TextView tvUsage = new TextView(ctx);
        tvUsage.setText(fmtTokCount(cs.usedTokens) + " / " + fmtTokCount(cs.limitTokens));
        tvUsage.setTextColor(colText);
        tvUsage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvUsage.setTypeface(null, Typeface.BOLD);
        tvUsage.setFontFeatureSettings("tnum");
        rightCol.addView(tvUsage);

        int remTok = Math.max(0, cs.limitTokens - cs.usedTokens);
        TextView tvRem = new TextView(ctx);
        tvRem.setText(Lang.t(ctx, fmtTokCount(remTok) + " remaining", "sisa " + fmtTokCount(remTok) + " token"));
        tvRem.setTextColor(colSec);
        tvRem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvRem.setFontFeatureSettings("tnum");
        rightCol.addView(tvRem);

        heroRow.addView(rightCol);
        root.addView(heroRow);

        FrameLayout track = new FrameLayout(ctx);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.round(6 * d));
        tlp.topMargin = Math.round(12 * d);
        tlp.bottomMargin = Math.round(16 * d);
        track.setLayoutParams(tlp);
        android.graphics.drawable.GradientDrawable trBg = new android.graphics.drawable.GradientDrawable();
        trBg.setColor(colCard2);
        trBg.setCornerRadius(3 * d);
        trBg.setStroke(Math.max(1, Math.round(0.75f * d)), colStroke);
        track.setBackground(trBg);

        View fill = new View(ctx);
        android.graphics.drawable.GradientDrawable flBg = new android.graphics.drawable.GradientDrawable();
        flBg.setColor(barCol);
        flBg.setCornerRadius(3 * d);
        fill.setBackground(flBg);
        track.addView(fill, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
        if (cs.usedTokens > 0) {
            track.post(() -> {
                int tw = track.getWidth();
                if (tw > 0) {
                    ViewGroup.LayoutParams flp = fill.getLayoutParams();
                    int minW = Math.round(6 * d);
                    flp.width = Math.max(minW, Math.round(tw * (Math.min(100, cs.percent) / 100f)));
                    fill.setLayoutParams(flp);
                }
            });
        }
        root.addView(track);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
        cardBg.setColor(colCard2);
        cardBg.setCornerRadius(14 * d);
        cardBg.setStroke(Math.max(1, Math.round(1 * d)), colStroke);
        card.setBackground(cardBg);

        String cacheTxt = cs.cacheHitPct > 0 ? (cs.cacheHitPct + "%") : Lang.t(ctx, "Idle", "Belum aktif");
        String chatTokTxt = (cs.chatInTokens > 0L || cs.chatOutTokens > 0L)
            ? ("In " + fmtTokCount(cs.chatInTokens) + "  /  Out " + fmtTokCount(cs.chatOutTokens))
            : (cs.usedTokens > 0 ? Lang.t(ctx, "Est. from history", "Estimasi riwayat") : "0");
        String srcTxt = cs.fromApi ? "API /models" : Lang.t(ctx, "Auto-detected", "Deteksi otomatis");
        boolean hasChatCache = cs.chatCacheReadTokens > 0L;

        addContextKvRow(ctx, card, d, Lang.t(ctx, "Prompt Cache", "Prompt Cache"), cacheTxt, colSec, colText, colStroke, true);
        addContextKvRow(ctx, card, d, Lang.t(ctx, "Auto-Compact", "Auto-Compact"), cs.compactionCount + "x", colSec, colText, colStroke, true);
        addContextKvRow(ctx, card, d, Lang.t(ctx, "This Chat Tokens", "Token Chat Ini"), chatTokTxt, colSec, colText, colStroke, true);
        if (hasChatCache) {
            addContextKvRow(ctx, card, d, Lang.t(ctx, "Cached This Chat", "Cache Chat Ini"), fmtTokCount(cs.chatCacheReadTokens), colSec, colText, colStroke, true);
        }
        addContextKvRow(ctx, card, d, Lang.t(ctx, "Limit Source", "Sumber Limit"), srcTxt, colSec, colText, colStroke, false);
        root.addView(card);

        sheet.setContentView(root);
        com.ilmi.termon.ui.BottomSheetHelper.applyTransparentHost(sheet);
        sheet.show();
    }

    private android.text.style.LineBackgroundSpan makeDiffLineBg(final int color) {
        return new android.text.style.LineBackgroundSpan() {
            @Override
            public void drawBackground(
                android.graphics.Canvas c,
                android.graphics.Paint p,
                int left,
                int right,
                int top,
                int baseline,
                int bottom,
                CharSequence text,
                int start,
                int end,
                int lnum
            ) {
                int oldColor = p.getColor();
                p.setColor(color);
                c.drawRect(left, top, right, bottom, p);
                p.setColor(oldColor);
            }
        };
    }

    private CharSequence buildColoredDiff(Context ctx, String relPath) {
        String raw = com.ilmi.termon.agent.SandboxDiffEngine.loadUnifiedDiff(relPath);
        android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder();
        String[] lines = raw.split("\\r?\\n");
        int shown = 0;
        for (String ln : lines) {
            if (ln.startsWith("--- ") || ln.startsWith("+++ ")) continue;
            if (shown > 0) ssb.append("\n");
            int stIdx = ssb.length();
            ssb.append(ln);
            int enIdx = ssb.length();
            shown++;
            if (ln.startsWith("+")) {
                ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFF10B981), stIdx, enIdx, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(makeDiffLineBg(0x1F10B981), stIdx, enIdx, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (ln.startsWith("-")) {
                ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFFF43F5E), stIdx, enIdx, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(makeDiffLineBg(0x1FF43F5E), stIdx, enIdx, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (ln.startsWith("@@")) {
                ssb.setSpan(new android.text.style.ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.accent)), stIdx, enIdx, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(makeDiffLineBg(0x1A6366F1), stIdx, enIdx, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ssb;
    }

    void showTaskProgressSheet() {
        Context ctx = frag.getContext();
        if (ctx == null) return;
        BottomSheetDialog sheet = frag.trackDialog(new BottomSheetDialog(ctx));
        float d = frag.getResources().getDisplayMetrics().density;
        com.ilmi.termon.agent.TaskPipelineTracker.getInstance().restoreFromDiskIfNeeded(ctx);
        com.ilmi.termon.agent.SandboxDiffEngine.restoreFromDiskIfNeeded(ctx);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.sheet_bg);
        root.setPadding(Math.round(18 * d), Math.round(12 * d), Math.round(18 * d), Math.round(24 * d));

        View handle = new View(ctx);
        handle.setBackgroundResource(R.drawable.sheet_handle_bg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Math.round(40 * d), Math.round(4 * d));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Math.round(14 * d);
        handle.setLayoutParams(hlp);
        root.addView(handle);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hdrLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hdrLp.bottomMargin = Math.round(8 * d);
        header.setLayoutParams(hdrLp);

        TextView title = new TextView(ctx);
        title.setText(Lang.t(ctx, "Task Pipeline", "Pipeline Tugas"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);

        final TextView liveBadge = new TextView(ctx);
        liveBadge.setText("LIVE");
        liveBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        liveBadge.setTypeface(null, Typeface.BOLD);
        liveBadge.setLetterSpacing(0.08f);
        liveBadge.setTextColor(0xFF10B981);
        liveBadge.setPadding(Math.round(7 * d), Math.round(3 * d), Math.round(7 * d), Math.round(3 * d));
        android.graphics.drawable.GradientDrawable lbg = new android.graphics.drawable.GradientDrawable();
        lbg.setCornerRadius(8f * d);
        lbg.setColor(0x1810B981);
        liveBadge.setBackground(lbg);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lbLp.rightMargin = Math.round(6 * d);
        liveBadge.setLayoutParams(lbLp);
        liveBadge.setVisibility(View.GONE);
        header.addView(liveBadge);

        final TextView modeBadge = new TextView(ctx);
        modeBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        modeBadge.setTypeface(null, Typeface.BOLD);
        modeBadge.setLetterSpacing(0.08f);
        modeBadge.setPadding(Math.round(9 * d), Math.round(4 * d), Math.round(9 * d), Math.round(4 * d));
        header.addView(modeBadge);

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("×");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        closeBtn.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        closeBtn.setPadding(Math.round(12 * d), Math.round(2 * d), Math.round(4 * d), Math.round(2 * d));
        closeBtn.setOnClickListener(v -> sheet.dismiss());
        header.addView(closeBtn);
        root.addView(header);

        final TextView metricsLine = new TextView(ctx);
        metricsLine.setFontFeatureSettings("tnum");
        metricsLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        metricsLine.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlLp.bottomMargin = Math.round(12 * d);
        metricsLine.setLayoutParams(mlLp);
        root.addView(metricsLine);

        final androidx.core.widget.NestedScrollView sv = new androidx.core.widget.NestedScrollView(ctx);
        sv.setNestedScrollingEnabled(true);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        final LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv);

        final java.util.Set<String> expandedPaths = new java.util.HashSet<>();
        final String[] lastSig = new String[] { "" };
        final Handler liveHandler = new Handler(Looper.getMainLooper());
        final boolean[] pulseUp = new boolean[] { true };
        final TextView[] stageDurViews = new TextView[4];

        final Runnable render = () -> {
            com.ilmi.termon.agent.TaskPipelineTracker.RunSnapshot snap = com.ilmi.termon.agent.TaskPipelineTracker.getInstance().snapshot();
            java.util.List<com.ilmi.termon.agent.SandboxDiffEngine.FileDiffSummary> diffs = com.ilmi.termon.agent.SandboxDiffEngine.listSummaries();

            final boolean chatOnly = !AgentBrain.TASK_MODE && !snap.hasRun;
            if (chatOnly) {
                metricsLine.setText(diffs.isEmpty()
                    ? Lang.t(ctx, "No file changes yet.", "Belum ada perubahan file.")
                    : Lang.t(ctx, "File changes in this session.", "Perubahan file di sesi ini."));
            } else if (!snap.hasRun) {
                metricsLine.setText(Lang.t(ctx, "4-stage measured cycle (Study -> Build -> Check -> Ready) ready to run.", "Siklus 4 tahap terukur (Study -> Build -> Check -> Ready) siap dijalankan."));
            } else {
                String durStr = String.format(java.util.Locale.US, "%.1fs", snap.totalElapsedMs / 1000.0);
                metricsLine.setText(String.format(java.util.Locale.US,
                    "Study %d · Build %d · Check %d/%d · Deep %d · %s",
                    snap.filesStudied, snap.filesBuilt, snap.checksPassed,
                    snap.checksPassed + snap.checksFailed, snap.deepToolsUsed, durStr));
            }
            for (com.ilmi.termon.agent.TaskPipelineTracker.StageSnapshot st : snap.stages) {
                if (st.index >= 0 && st.index < 4 && stageDurViews[st.index] != null && st.elapsedMs > 0L) {
                    stageDurViews[st.index].setText(String.format(java.util.Locale.US, "%.1fs", st.elapsedMs / 1000.0));
                }
            }

            if (snap.active) {
                liveBadge.setVisibility(View.VISIBLE);
                liveBadge.animate().alpha(pulseUp[0] ? 0.35f : 1f).setDuration(550L).start();
                pulseUp[0] = !pulseUp[0];
            } else {
                liveBadge.animate().cancel();
                liveBadge.setVisibility(View.GONE);
            }

            StringBuilder sigSb = new StringBuilder();
            sigSb.append(chatOnly).append('|').append(snap.hasRun).append('|').append(snap.active).append('|').append(snap.deepMode)
                 .append('|').append(snap.filesStudied).append('|').append(snap.filesBuilt)
                 .append('|').append(snap.checksPassed).append('|').append(snap.checksFailed)
                 .append('|').append(snap.deepToolsUsed);
            for (com.ilmi.termon.agent.TaskPipelineTracker.StageSnapshot st : snap.stages) {
                sigSb.append(';').append(st.status).append(':').append(st.evidences.size()); for (String evSig : st.evidences) sigSb.append(',').append(evSig); for (String evSig : st.evidences) sigSb.append(',').append(evSig);
            }
            for (com.ilmi.termon.agent.SandboxDiffEngine.FileDiffSummary df : diffs) {
                sigSb.append('#').append(df.relPath).append(':').append(df.addedLines).append(':').append(df.removedLines).append(':').append(df.updatedAtMs);
            }
            String sig = sigSb.toString();
            if (sig.equals(lastSig[0])) return;
            lastSig[0] = sig;

            boolean deepOn = snap.hasRun ? snap.deepMode : AgentBrain.DEEP_MODE;
            modeBadge.setVisibility(chatOnly ? View.GONE : View.VISIBLE);
            modeBadge.setText(deepOn ? "DEEP" : Lang.t(ctx, "STANDARD", "STANDAR"));
            android.graphics.drawable.GradientDrawable mbg = new android.graphics.drawable.GradientDrawable();
            mbg.setCornerRadius(8f * d);
            mbg.setColor(deepOn ? ContextCompat.getColor(ctx, R.color.accent) : ContextCompat.getColor(ctx, R.color.card2));
            mbg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
            modeBadge.setBackground(mbg);
            modeBadge.setTextColor(ContextCompat.getColor(ctx, deepOn ? R.color.on_accent : R.color.text_secondary));

            final int savedScrollY = sv.getScrollY();
            list.removeAllViews();

            for (com.ilmi.termon.agent.TaskPipelineTracker.StageSnapshot st : snap.stages) {
                if (chatOnly) break;
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
                cbg.setCornerRadius(12f * d);
                boolean running = st.status == com.ilmi.termon.agent.TaskPipelineTracker.STATUS_RUNNING;
                boolean done = st.status == com.ilmi.termon.agent.TaskPipelineTracker.STATUS_DONE;
                boolean failed = st.status == com.ilmi.termon.agent.TaskPipelineTracker.STATUS_FAILED;
                cbg.setColor(ContextCompat.getColor(ctx, running ? R.color.card2 : R.color.card));
                int strokeCol = failed ? 0xCCF43F5E : (running ? 0xCC10B981 : ContextCompat.getColor(ctx, R.color.stroke));
                cbg.setStroke(Math.round(1 * d), strokeCol);
                card.setBackground(cbg);
                card.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.bottomMargin = Math.round(8 * d);
                card.setLayoutParams(clp);

                LinearLayout topRow = new LinearLayout(ctx);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

                if (running) {
                    View dot = new View(ctx);
                    android.graphics.drawable.GradientDrawable dbg = new android.graphics.drawable.GradientDrawable();
                    dbg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                    dbg.setColor(0xFF10B981);
                    dot.setBackground(dbg);
                    LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Math.round(7 * d), Math.round(7 * d));
                    dotLp.rightMargin = Math.round(6 * d);
                    dot.setLayoutParams(dotLp);
                    topRow.addView(dot);
                }

                TextView codeTv = new TextView(ctx);
                codeTv.setText((st.index + 1) + ". " + st.code);
                codeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                codeTv.setTypeface(null, Typeface.BOLD);
                codeTv.setLetterSpacing(0.08f);
                codeTv.setFontFeatureSettings("tnum");
                codeTv.setTextColor(ContextCompat.getColor(ctx, (running || done) ? R.color.text : R.color.text_secondary));
                codeTv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                topRow.addView(codeTv);

                TextView durTv = new TextView(ctx);
                durTv.setFontFeatureSettings("tnum");
                durTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                durTv.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                durTv.setPadding(0, 0, Math.round(8 * d), 0);
                if (st.elapsedMs > 0L) {
                    durTv.setText(String.format(java.util.Locale.US, "%.1fs", st.elapsedMs / 1000.0));
                }
                if (st.index >= 0 && st.index < 4) stageDurViews[st.index] = durTv;
                topRow.addView(durTv);

                TextView stateTv = new TextView(ctx);
                stateTv.setText(failed ? Lang.t(ctx, "FAILED", "GAGAL") : (running ? Lang.t(ctx, "RUNNING", "BERJALAN") : (done ? Lang.t(ctx, "DONE", "SELESAI") : Lang.t(ctx, "WAITING", "MENUNGGU"))));
                stateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                stateTv.setTypeface(null, Typeface.BOLD);
                stateTv.setLetterSpacing(0.06f);
                stateTv.setTextColor(failed ? 0xFFF43F5E : (running ? 0xFF10B981 : (done ? ContextCompat.getColor(ctx, R.color.accent) : ContextCompat.getColor(ctx, R.color.text_tertiary))));
                topRow.addView(stateTv);
                card.addView(topRow);

                TextView subTv = new TextView(ctx);
                subTv.setText(st.title);
                subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                subTv.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                subTv.setPadding(0, Math.round(2 * d), 0, st.evidences.isEmpty() ? 0 : Math.round(5 * d));
                card.addView(subTv);

                for (String ev : st.evidences) {
                    TextView evTv = new TextView(ctx);
                    evTv.setText("• " + ev);
                    evTv.setFontFeatureSettings("tnum");
                    evTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    evTv.setTextColor(ev.startsWith("[!]") ? 0xFFF59E0B : ContextCompat.getColor(ctx, R.color.text));
                    evTv.setPadding(Math.round(2 * d), Math.round(1 * d), 0, Math.round(1 * d));
                    card.addView(evTv);
                }
                list.addView(card);
            }

            if (!diffs.isEmpty()) {
                final int[] remainingCount = new int[] { diffs.size() };
                final TextView diffHeader = new TextView(ctx);
                diffHeader.setText(ctx.getString(R.string.pipeline_live_diff_title) + " (" + remainingCount[0] + ")");
                diffHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                diffHeader.setTypeface(null, Typeface.BOLD);
                diffHeader.setTextColor(ContextCompat.getColor(ctx, R.color.text));
                diffHeader.setPadding(0, Math.round(10 * d), 0, Math.round(8 * d));
                list.addView(diffHeader);

                for (final com.ilmi.termon.agent.SandboxDiffEngine.FileDiffSummary df : diffs) {
                    final boolean isNewFile = com.ilmi.termon.agent.SandboxDiffEngine.isNewFile(df.relPath);
                    final LinearLayout dCard = new LinearLayout(ctx);
                    dCard.setOrientation(LinearLayout.VERTICAL);
                    android.graphics.drawable.GradientDrawable dbg = new android.graphics.drawable.GradientDrawable();
                    dbg.setCornerRadius(14f * d);
                    dbg.setColor(ContextCompat.getColor(ctx, R.color.card));
                    dbg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
                    dCard.setBackground(dbg);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    dlp.bottomMargin = Math.round(10 * d);
                    dCard.setLayoutParams(dlp);

                    LinearLayout dTop = new LinearLayout(ctx);
                    dTop.setOrientation(LinearLayout.HORIZONTAL);
                    dTop.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    dTop.setPadding(Math.round(14 * d), Math.round(12 * d), Math.round(12 * d), Math.round(12 * d));

                    TextView pathTv = new TextView(ctx);
                    pathTv.setText(df.relPath);
                    pathTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    pathTv.setTypeface(null, Typeface.BOLD);
                    pathTv.setSingleLine(true);
                    pathTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                    pathTv.setTextColor(ContextCompat.getColor(ctx, R.color.text));
                    LinearLayout.LayoutParams pathLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    pathLp.rightMargin = Math.round(8 * d);
                    pathTv.setLayoutParams(pathLp);
                    dTop.addView(pathTv);

                    if (isNewFile) {
                        TextView newTag = new TextView(ctx);
                        newTag.setText(Lang.t(ctx, "NEW", "BARU"));
                        newTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                        newTag.setTypeface(null, Typeface.BOLD);
                        newTag.setTextColor(0xFF10B981);
                        android.graphics.drawable.GradientDrawable tagBg = new android.graphics.drawable.GradientDrawable();
                        tagBg.setCornerRadius(6f * d);
                        tagBg.setColor(0x1810B981);
                        newTag.setBackground(tagBg);
                        newTag.setPadding(Math.round(6 * d), Math.round(2 * d), Math.round(6 * d), Math.round(2 * d));
                        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        tagLp.rightMargin = Math.round(6 * d);
                        newTag.setLayoutParams(tagLp);
                        dTop.addView(newTag);
                    }

                    TextView statTv = new TextView(ctx);
                    statTv.setFontFeatureSettings("tnum");
                    statTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    statTv.setTypeface(null, Typeface.BOLD);
                    android.text.SpannableStringBuilder statSb = new android.text.SpannableStringBuilder();
                    String addStr = "+" + df.addedLines;
                    String remStr = "-" + df.removedLines;
                    statSb.append(addStr);
                    statSb.setSpan(new android.text.style.ForegroundColorSpan(0xFF10B981), 0, addStr.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    statSb.append("  ");
                    int remStart = statSb.length();
                    statSb.append(remStr);
                    statSb.setSpan(new android.text.style.ForegroundColorSpan(df.removedLines > 0 ? 0xFFF43F5E : ContextCompat.getColor(ctx, R.color.text_tertiary)), remStart, statSb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    statTv.setText(statSb);
                    android.graphics.drawable.GradientDrawable statBg = new android.graphics.drawable.GradientDrawable();
                    statBg.setCornerRadius(8f * d);
                    statBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
                    statTv.setBackground(statBg);
                    statTv.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
                    dTop.addView(statTv);

                    final TextView chevronTv = new TextView(ctx);
                    chevronTv.setText("\u25BE");
                    chevronTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    chevronTv.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                    chevronTv.setPadding(Math.round(8 * d), 0, Math.round(2 * d), 0);
                    dTop.addView(chevronTv);
                    dCard.addView(dTop);

                    final LinearLayout diffWrap = new LinearLayout(ctx);
                    diffWrap.setOrientation(LinearLayout.VERTICAL);
                    boolean isExpanded = expandedPaths.contains(df.relPath);
                    diffWrap.setVisibility(isExpanded ? View.VISIBLE : View.GONE);
                    if (isExpanded) chevronTv.setRotation(180f);
                    android.graphics.drawable.GradientDrawable wrapBg = new android.graphics.drawable.GradientDrawable();
                    wrapBg.setCornerRadius(10f * d);
                    wrapBg.setColor(ContextCompat.getColor(ctx, R.color.bg));
                    wrapBg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
                    diffWrap.setBackground(wrapBg);
                    LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    wrapLp.leftMargin = Math.round(12 * d);
                    wrapLp.rightMargin = Math.round(12 * d);
                    wrapLp.bottomMargin = Math.round(12 * d);
                    diffWrap.setLayoutParams(wrapLp);

                    LinearLayout toolBar = new LinearLayout(ctx);
                    toolBar.setOrientation(LinearLayout.HORIZONTAL);
                    toolBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    toolBar.setPadding(Math.round(10 * d), Math.round(7 * d), Math.round(10 * d), Math.round(7 * d));
                    android.graphics.drawable.GradientDrawable tbBg = new android.graphics.drawable.GradientDrawable();
                    tbBg.setCornerRadii(new float[] { 10f * d, 10f * d, 10f * d, 10f * d, 0f, 0f, 0f, 0f });
                    tbBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
                    toolBar.setBackground(tbBg);

                    TextView metaTv = new TextView(ctx);
                    metaTv.setFontFeatureSettings("tnum");
                    metaTv.setText(Lang.t(ctx, "Diff preview", "Pratinjau diff"));
                    metaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    metaTv.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                    metaTv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    toolBar.addView(metaTv);

                    final boolean[] fullExpanded = new boolean[] { false };
                    final TextView expandBtn = new TextView(ctx);
                    expandBtn.setText(Lang.t(ctx, "Full", "Penuh"));
                    expandBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    expandBtn.setTypeface(null, Typeface.BOLD);
                    expandBtn.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                    expandBtn.setPadding(Math.round(6 * d), Math.round(3 * d), Math.round(6 * d), Math.round(3 * d));
                    expandBtn.setVisibility(View.GONE);
                    toolBar.addView(expandBtn);

                    final TextView copyBtn = new TextView(ctx);
                    copyBtn.setText(Lang.t(ctx, "Copy", "Salin"));
                    copyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    copyBtn.setTypeface(null, Typeface.BOLD);
                    copyBtn.setTextColor(ContextCompat.getColor(ctx, R.color.accent));
                    copyBtn.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
                    copyBtn.setOnClickListener(v -> {
                        String content = com.ilmi.termon.agent.SandboxDiffEngine.loadCurrentContent(df.relPath);
                        if (content == null || content.isEmpty()) {
                            content = com.ilmi.termon.agent.SandboxDiffEngine.loadUnifiedDiff(df.relPath);
                        }
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText(df.relPath, content));
                        }
                        copyBtn.setText(Lang.t(ctx, "Copied", "Tersalin"));
                        copyBtn.setTextColor(0xFF10B981);
                        copyBtn.postDelayed(() -> {
                            copyBtn.setText(Lang.t(ctx, "Copy", "Salin"));
                            copyBtn.setTextColor(ContextCompat.getColor(ctx, R.color.accent));
                        }, 1500L);
                    });
                    toolBar.addView(copyBtn);

                    View tbSep = new View(ctx);
                    tbSep.setBackgroundColor(ContextCompat.getColor(ctx, R.color.stroke));
                    LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(Math.round(1 * d), Math.round(12 * d));
                    sepLp.leftMargin = Math.round(4 * d);
                    sepLp.rightMargin = Math.round(4 * d);
                    tbSep.setLayoutParams(sepLp);
                    toolBar.addView(tbSep);

                    TextView rbBtn = new TextView(ctx);
                    rbBtn.setText(ctx.getString(R.string.pipeline_rollback));
                    rbBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    rbBtn.setTypeface(null, Typeface.BOLD);
                    rbBtn.setTextColor(0xFFF43F5E);
                    rbBtn.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(4 * d), Math.round(3 * d));
                    rbBtn.setOnClickListener(v -> {
                        final android.app.Dialog dlg = new android.app.Dialog(ctx);
                        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
                        LinearLayout dlgRoot = new LinearLayout(ctx);
                        dlgRoot.setOrientation(LinearLayout.VERTICAL);
                        android.graphics.drawable.GradientDrawable dlgBg = new android.graphics.drawable.GradientDrawable();
                        dlgBg.setCornerRadius(20f * d);
                        dlgBg.setColor(ContextCompat.getColor(ctx, R.color.card));
                        dlgBg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
                        dlgRoot.setBackground(dlgBg);
                        dlgRoot.setPadding(Math.round(20 * d), Math.round(20 * d), Math.round(20 * d), Math.round(16 * d));

                        TextView dTitle = new TextView(ctx);
                        dTitle.setText(isNewFile
                            ? Lang.t(ctx, "Delete new file?", "Hapus file baru?")
                            : Lang.t(ctx, "Restore previous version?", "Kembalikan versi lama?"));
                        dTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                        dTitle.setTypeface(null, Typeface.BOLD);
                        dTitle.setTextColor(ContextCompat.getColor(ctx, R.color.text));
                        dlgRoot.addView(dTitle);

                        TextView dMsg = new TextView(ctx);
                        dMsg.setText(isNewFile
                            ? Lang.t(ctx, df.relPath + " (+" + df.addedLines + " lines) will be permanently deleted from sandbox.",
                                df.relPath + " (+" + df.addedLines + " baris) akan dihapus permanen dari sandbox.")
                            : Lang.t(ctx, df.relPath + " (+" + df.addedLines + " -" + df.removedLines + ") will be restored to its snapshot before editing.",
                                df.relPath + " (+" + df.addedLines + " -" + df.removedLines + ") akan dikembalikan ke isi sebelum diedit."));
                        dMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                        dMsg.setLineSpacing(0f, 1.3f);
                        dMsg.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                        dMsg.setPadding(0, Math.round(8 * d), 0, Math.round(18 * d));
                        dlgRoot.addView(dMsg);

                        LinearLayout dActions = new LinearLayout(ctx);
                        dActions.setOrientation(LinearLayout.HORIZONTAL);
                        dActions.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);

                        TextView cancelBtn = new TextView(ctx);
                        cancelBtn.setText(Lang.t(ctx, "Cancel", "Batal"));
                        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                        cancelBtn.setTypeface(null, Typeface.BOLD);
                        cancelBtn.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                        android.graphics.drawable.GradientDrawable cancelBg = new android.graphics.drawable.GradientDrawable();
                        cancelBg.setCornerRadius(12f * d);
                        cancelBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
                        cancelBtn.setBackground(cancelBg);
                        cancelBtn.setPadding(Math.round(16 * d), Math.round(9 * d), Math.round(16 * d), Math.round(9 * d));
                        cancelBtn.setOnClickListener(cv -> dlg.dismiss());
                        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        cancelLp.rightMargin = Math.round(8 * d);
                        cancelBtn.setLayoutParams(cancelLp);
                        dActions.addView(cancelBtn);

                        TextView okBtn = new TextView(ctx);
                        okBtn.setText(isNewFile
                            ? Lang.t(ctx, "Delete", "Hapus")
                            : Lang.t(ctx, "Rollback", "Rollback"));
                        okBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                        okBtn.setTypeface(null, Typeface.BOLD);
                        okBtn.setTextColor(0xFFFFFFFF);
                        android.graphics.drawable.GradientDrawable okBg = new android.graphics.drawable.GradientDrawable();
                        okBg.setCornerRadius(12f * d);
                        okBg.setColor(0xFFF43F5E);
                        okBtn.setBackground(okBg);
                        okBtn.setPadding(Math.round(16 * d), Math.round(9 * d), Math.round(16 * d), Math.round(9 * d));
                        okBtn.setOnClickListener(ov -> {
                            dlg.dismiss();
                            java.io.File sbDir = new com.ilmi.termon.agent.AISandboxTerminal(ctx, frag.currentSessionId).getSandboxDir();
                            String res = com.ilmi.termon.agent.SandboxDiffEngine.rollback(sbDir, df.relPath);
                            Toast.makeText(ctx, res, Toast.LENGTH_SHORT).show();
                            expandedPaths.remove(df.relPath);
                            list.removeView(dCard);
                            remainingCount[0] = Math.max(0, remainingCount[0] - 1);
                            if (remainingCount[0] == 0) {
                                list.removeView(diffHeader);
                            } else {
                                diffHeader.setText(ctx.getString(R.string.pipeline_live_diff_title) + " (" + remainingCount[0] + ")");
                            }
                        });
                        dActions.addView(okBtn);

                        dlgRoot.addView(dActions);
                        dlg.setContentView(dlgRoot);
                        if (dlg.getWindow() != null) {
                            dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                            int dlgW = Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.86f);
                            dlg.getWindow().setLayout(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        dlg.show();
                    });
                    toolBar.addView(rbBtn);
                    diffWrap.addView(toolBar);

                    View tbDiv = new View(ctx);
                    tbDiv.setBackgroundColor(ContextCompat.getColor(ctx, R.color.stroke));
                    tbDiv.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.round(1 * d)));
                    diffWrap.addView(tbDiv);

                    final androidx.core.widget.NestedScrollView vScroll = new androidx.core.widget.NestedScrollView(ctx);
                    vScroll.setFillViewport(false);
                    vScroll.setNestedScrollingEnabled(true);
                    vScroll.setOnTouchListener((tv, ev) -> {
                        int actEv = ev.getActionMasked();
                        if (actEv == android.view.MotionEvent.ACTION_DOWN || actEv == android.view.MotionEvent.ACTION_MOVE) {
                            if (tv.getParent() != null) tv.getParent().requestDisallowInterceptTouchEvent(true);
                        } else if (actEv == android.view.MotionEvent.ACTION_UP || actEv == android.view.MotionEvent.ACTION_CANCEL) {
                            if (tv.getParent() != null) tv.getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        return false;
                    });
                    LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    vScroll.setLayoutParams(vLp);

                    android.widget.HorizontalScrollView hScroll = new android.widget.HorizontalScrollView(ctx);
                    hScroll.setFillViewport(true);
                    hScroll.setHorizontalScrollBarEnabled(false);

                    final TextView diffBody = new TextView(ctx);
                    diffBody.setTypeface(Typeface.MONOSPACE);
                    diffBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    diffBody.setLineSpacing(0f, 1.32f);
                    diffBody.setTextIsSelectable(true);
                    diffBody.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                    diffBody.setPadding(Math.round(10 * d), Math.round(8 * d), Math.round(10 * d), Math.round(8 * d));
                    hScroll.addView(diffBody);
                    vScroll.addView(hScroll);
                    diffWrap.addView(vScroll);

                    final boolean[] loaded = new boolean[] { false };
                    final Runnable loadDiffNow = () -> {
                        CharSequence ssb = buildColoredDiff(ctx, df.relPath);
                        diffBody.setText(ssb);
                        loaded[0] = true;
                        int lineCount = 0;
                        for (int k = 0; k < ssb.length(); k++) {
                            if (ssb.charAt(k) == '\n') lineCount++;
                        }
                        if (lineCount > 14) {
                            vScroll.getLayoutParams().height = Math.round(280 * d);
                            vScroll.requestLayout();
                            expandBtn.setVisibility(View.VISIBLE);
                            expandBtn.setOnClickListener(ev2 -> {
                                fullExpanded[0] = !fullExpanded[0];
                                vScroll.getLayoutParams().height = fullExpanded[0]
                                    ? LinearLayout.LayoutParams.WRAP_CONTENT
                                    : Math.round(280 * d);
                                vScroll.requestLayout();
                                expandBtn.setText(fullExpanded[0]
                                    ? Lang.t(ctx, "Compact", "Ringkas")
                                    : Lang.t(ctx, "Full", "Penuh"));
                            });
                        }
                    };
                    if (isExpanded) loadDiffNow.run();

                    dTop.setOnClickListener(v -> {
                        if (diffWrap.getVisibility() == View.VISIBLE) {
                            expandedPaths.remove(df.relPath);
                            diffWrap.setVisibility(View.GONE);
                            chevronTv.animate().rotation(0f).setDuration(160L).start();
                        } else {
                            expandedPaths.add(df.relPath);
                            if (!loaded[0]) loadDiffNow.run();
                            diffWrap.setVisibility(View.VISIBLE);
                            chevronTv.animate().rotation(180f).setDuration(160L).start();
                            sv.post(() -> sv.smoothScrollTo(0, dCard.getTop()));
                        }
                    });

                    dCard.addView(diffWrap);
                    list.addView(dCard);
                }
            }
            sv.post(() -> sv.scrollTo(0, savedScrollY));
        };

        render.run();

        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!sheet.isShowing()) return;
                render.run();
                liveHandler.postDelayed(this, 1200L);
            }
        };
        sheet.setOnDismissListener(dlg -> {
            liveHandler.removeCallbacks(tick);
            liveBadge.animate().cancel();
        });
        sheet.setContentView(root);
        com.ilmi.termon.ui.BottomSheetHelper.applyExpandableSheet(sheet, root);
        sheet.show();
        liveHandler.postDelayed(tick, 1200L);
    }
}
