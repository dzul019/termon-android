package com.ilmi.termon.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.ilmi.termon.R;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import com.ilmi.termon.agent.AgentBrain;
import com.ilmi.termon.agent.ChatSessionStore;
import com.ilmi.termon.agent.CortexMemory;
import com.ilmi.termon.agent.SmartMemory;
import com.ilmi.termon.agent.TokenUsageTracker;
import com.ilmi.termon.agent.UserPreferenceTracker;
import com.ilmi.termon.ai.WorkerAI;
import com.ilmi.termon.config.AIConfig;
import com.ilmi.termon.ui.adapter.ModelListAdapter;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class AISettingsActivity extends AppCompatActivity {
    private static final String[] PROVIDER_IDS = {
        AIConfig.PROVIDER_GEMINI,
        AIConfig.PROVIDER_GROQ,
        AIConfig.PROVIDER_OPENROUTER,
        AIConfig.PROVIDER_OPENAI,
        AIConfig.PROVIDER_CLAUDE,
        AIConfig.PROVIDER_DEEPSEEK,
        AIConfig.PROVIDER_CUSTOM
    };
    private static final String[] PROVIDER_LABELS = {
        "Gemini",
        "Groq",
        "OpenRouter",
        "OpenAI",
        "Claude",
        "DeepSeek",
        "Custom"
    };

    private LinearLayout providerChipRow, promptPresetRow;
    private RecyclerView modelRecyclerView;
    private ModelListAdapter modelAdapter;
    private EditText apiKeyInput, baseUrlInput, customModelInput, githubTokenInput, modelSearchInput, systemPromptInput;
    private View apiKeySection, customBaseContainer, customModelLayout, modelFilterBar;
    private TextView tvDetectedProvider, tvVaultBadge, tvVaultHeroModel, tvVaultHeroSub, tvVaultUsageChip, tvModelCount, tvModelEmpty, txtTestResult, btnPasteApiKey, btnToggleApiVis, btnPasteGhToken, btnFetchLiveModels, btnFilterFree;
    private SwitchMaterial aiToggle, cortexToggle;
    private Button saveBtn, btnTestApi, clearMemBtn, clearPrefBtn;
    private View btnBack;

    private String selectedProvider = AIConfig.PROVIDER_GEMINI;
    private String selectedModel = "gemini-2.5-flash";
    private boolean apiKeyVisible = false;
    private boolean filterFreeOnly = false;
    private boolean loadingFields = false;
    private List<String> liveModels = new ArrayList<>();
    private final android.os.Handler debounceHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService saveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
    private Runnable pendingPromptSave;
    private Runnable pendingGithubSave;
    private Runnable pendingScreenSave;
    private Runnable pendingApiKeySave;
    private final java.util.concurrent.atomic.AtomicLong screenSaveGen = new java.util.concurrent.atomic.AtomicLong(0L);
    private final java.util.concurrent.atomic.AtomicLong apiKeySaveGen = new java.util.concurrent.atomic.AtomicLong(0L);
    private final java.util.concurrent.atomic.AtomicBoolean fetchingScreenModels = new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean fetchingLiveModels = new java.util.concurrent.atomic.AtomicBoolean(false);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { getWindow().setHideOverlayWindows(true); } catch (Throwable ignored) {}
        }
        setContentView(R.layout.activity_ai_settings);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        View decorContent = findViewById(android.R.id.content);
        if (decorContent != null) {
            decorContent.setFilterTouchesWhenObscured(true);
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(decorContent, (v, insets) -> {
                androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        AIConfig.load(this);
        SmartMemory.init(this);
        CortexMemory.init(this);
        UserPreferenceTracker.init(this);

        View aiRoot = findViewById(R.id.aiSettingsRoot);
        TextView tabConn = findViewById(R.id.tabAiConn);
        TextView tabModel = findViewById(R.id.tabAiModel);
        TextView tabAdv = findViewById(R.id.tabAiAdv);
        View secConn = findViewById(R.id.secAiConn);
        View secModel = findViewById(R.id.secAiModel);
        View secAdv = findViewById(R.id.secAiAdv);
        TextView[] aiTabs = {tabConn, tabModel, tabAdv};
        View[] aiSecs = {secConn, secModel, secAdv};
        for (int ti = 0; ti < aiTabs.length; ti++) {
            final int selIdx = ti;
            if (aiTabs[ti] == null) continue;
            AnimationHelper.attachPressScale(aiTabs[ti]);
            aiTabs[ti].setOnClickListener(v -> {
                HapticFeedback.tap(v);
                for (int k = 0; k < aiTabs.length; k++) {
                    boolean active = (k == selIdx);
                    if (aiTabs[k] != null) {
                        int tc = ContextCompat.getColor(this, active ? R.color.bg : R.color.text_secondary);
                        aiTabs[k].setBackgroundResource(active ? R.drawable.active_pill_bg : R.drawable.badge_bg);
                        aiTabs[k].setTextColor(tc);
                        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(aiTabs[k], android.content.res.ColorStateList.valueOf(tc));
                    }
                    if (aiSecs[k] != null) {
                        if (active) {
                            if (aiSecs[k].getVisibility() != View.VISIBLE) {
                                aiSecs[k].animate().cancel();
                                aiSecs[k].setAlpha(0f);
                                aiSecs[k].setVisibility(View.VISIBLE);
                                aiSecs[k].animate().alpha(1f).setDuration(150L).start();
                            }
                        } else {
                            aiSecs[k].animate().cancel();
                            aiSecs[k].setVisibility(View.GONE);
                            aiSecs[k].setAlpha(1f);
                        }
                    }
                }
            });
        }
        if (aiRoot instanceof android.view.ViewGroup) {
            AnimationHelper.animateCards((android.view.ViewGroup) aiRoot);
            AnimationHelper.attachInteractiveTree(aiRoot);
        }
        providerChipRow = findViewById(R.id.providerChipRow);
        promptPresetRow = findViewById(R.id.promptPresetRow);
        systemPromptInput = findViewById(R.id.systemPromptInput);
        tvVaultBadge = findViewById(R.id.tvVaultBadge);
        tvVaultHeroModel = findViewById(R.id.tvVaultHeroModel);
        tvVaultHeroSub = findViewById(R.id.tvVaultHeroSub);
        tvVaultUsageChip = findViewById(R.id.tvVaultUsageChip);
        modelRecyclerView = findViewById(R.id.modelRecyclerView);
        tvModelCount = findViewById(R.id.tvModelCount);
        tvModelEmpty = findViewById(R.id.tvModelEmpty);
        apiKeySection = findViewById(R.id.apiKeySection);
        apiKeyInput = findViewById(R.id.apiKeyInput);
        baseUrlInput = findViewById(R.id.baseUrlInput);
        customModelInput = findViewById(R.id.customModelInput);
        githubTokenInput = findViewById(R.id.githubTokenInput);
        customBaseContainer = findViewById(R.id.customBaseContainer);
        customModelLayout = findViewById(R.id.customModelLayout);
        tvDetectedProvider = findViewById(R.id.tvDetectedProvider);
        txtTestResult = findViewById(R.id.txtTestResult);
        btnPasteApiKey = findViewById(R.id.btnPasteApiKey);
        btnToggleApiVis = findViewById(R.id.btnToggleApiVis);
        btnPasteGhToken = findViewById(R.id.btnPasteGhToken);
        btnFetchLiveModels = findViewById(R.id.btnFetchLiveModels);
        btnFilterFree = findViewById(R.id.btnFilterFree);
        modelFilterBar = findViewById(R.id.modelFilterBar);
        modelSearchInput = findViewById(R.id.modelSearchInput);
        aiToggle = null;
        cortexToggle = findViewById(R.id.cortexToggle);
        saveBtn = findViewById(R.id.saveBtn);
        btnTestApi = findViewById(R.id.btnTestApi);
        clearMemBtn = findViewById(R.id.clearMemBtn);
        clearPrefBtn = findViewById(R.id.clearPrefBtn);
        btnBack = findViewById(R.id.btnBack);

        modelAdapter = new ModelListAdapter();
        modelAdapter.setOnModelSelectedListener(m -> {
            selectedModel = m;
            if (customModelInput != null) customModelInput.setText("");
            final String provSnap = selectedProvider;
            final String modelSnap = m;
            if (provSnap.equals(AIConfig.USER_PROVIDER) || !AIConfig.getKeyForProvider(this, provSnap).trim().isEmpty()) {
                AIConfig.USER_MODEL = modelSnap;
            }
            if (tvVaultHeroModel != null) tvVaultHeroModel.setText(AIConfig.getActiveModelLabel());
            saveExecutor.execute(() -> {
                android.content.Context appCtx = getApplicationContext();
                AIConfig.setModelForProvider(appCtx, provSnap, modelSnap);
                if (provSnap.equals(AIConfig.USER_PROVIDER)) {
                    AIConfig.USER_MODEL = modelSnap;
                    AIConfig.save(appCtx);
                }
            });
        });
        if (modelRecyclerView != null) {
            modelRecyclerView.setLayoutManager(new LinearLayoutManager(this));
            modelRecyclerView.setAdapter(modelAdapter);
        }

        selectedProvider = (AIConfig.USER_PROVIDER != null && !AIConfig.USER_PROVIDER.isEmpty() && !AIConfig.PROVIDER_FREE.equals(AIConfig.USER_PROVIDER))
            ? AIConfig.USER_PROVIDER
            : AIConfig.PROVIDER_GEMINI;
        selectedModel = (AIConfig.USER_MODEL != null && !AIConfig.USER_MODEL.isEmpty())
            ? AIConfig.USER_MODEL
            : AIConfig.getModelForProvider(this, selectedProvider);
        liveModels = AIConfig.getCachedModels(this, selectedProvider);

        if (btnBack != null) {
            AnimationHelper.attachPressScale(btnBack);
            btnBack.setOnClickListener(v -> finish());
        }
        AnimationHelper.attachPressScale(btnPasteApiKey);
        AnimationHelper.attachPressScale(btnToggleApiVis);
        AnimationHelper.attachPressScale(btnPasteGhToken);
        AnimationHelper.attachPressScale(btnFetchLiveModels);
        AnimationHelper.attachPressScale(btnFilterFree);

        if (aiToggle != null) aiToggle.setChecked(true);
        loadingFields = true;
        cortexToggle.setChecked(AIConfig.CORTEX_ENABLED);
        loadingFields = false;
        cortexToggle.setOnCheckedChangeListener((btn, isChecked) -> {
            if (loadingFields) return;
            AIConfig.CORTEX_ENABLED = isChecked;
            saveExecutor.execute(() -> {
                AIConfig.CORTEX_ENABLED = isChecked;
                AIConfig.save(getApplicationContext());
            });
        });
        loadingFields = true;
        apiKeyInput.setText(AIConfig.getKeyForProvider(this, selectedProvider));
        baseUrlInput.setText(AIConfig.getBaseUrlForProvider(this, selectedProvider));
        loadingFields = false;
        if (systemPromptInput != null) systemPromptInput.setText(AIConfig.USER_SYSTEM_PROMPT != null ? AIConfig.USER_SYSTEM_PROMPT : "");
        renderPromptPresets();

        if (systemPromptInput != null) {
            systemPromptInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    final String val = s != null ? s.toString().trim() : "";
                    AIConfig.USER_SYSTEM_PROMPT = val;
                    if (pendingPromptSave != null) debounceHandler.removeCallbacks(pendingPromptSave);
                    pendingPromptSave = () -> saveExecutor.execute(() -> {
                        AIConfig.USER_SYSTEM_PROMPT = val;
                        AIConfig.save(getApplicationContext());
                    });
                    debounceHandler.postDelayed(pendingPromptSave, 450L);
                }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        if (githubTokenInput != null) {
            githubTokenInput.setText(AIConfig.getGithubToken(this));
            githubTokenInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    final String val = s != null ? s.toString().trim() : "";
                    if (pendingGithubSave != null) debounceHandler.removeCallbacks(pendingGithubSave);
                    pendingGithubSave = () -> saveExecutor.execute(() -> AIConfig.setGithubToken(getApplicationContext(), val));
                    debounceHandler.postDelayed(pendingGithubSave, 450L);
                }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        final EditText screenKeyEt = findViewById(R.id.screenApiKeyInput);
        final EditText screenUrlEt = findViewById(R.id.screenBaseUrlInput);
        final EditText screenModelEt = findViewById(R.id.screenModelInput);
        if (screenKeyEt != null && screenUrlEt != null && screenModelEt != null) {
            screenKeyEt.setText(com.ilmi.termon.config.ScreenApiConfig.getApiKey(this));
            screenUrlEt.setText(com.ilmi.termon.config.ScreenApiConfig.getBaseUrl(this));
            screenModelEt.setText(com.ilmi.termon.config.ScreenApiConfig.getModel(this));
            TextWatcher screenTw = new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (loadingFields) return;
                    final String sk = screenKeyEt.getText().toString();
                    final String su = screenUrlEt.getText().toString();
                    final String sm = screenModelEt.getText().toString();
                    final long gen = screenSaveGen.incrementAndGet();
                    if (pendingScreenSave != null) debounceHandler.removeCallbacks(pendingScreenSave);
                    pendingScreenSave = () -> saveExecutor.execute(() -> {
                        if (screenSaveGen.get() != gen) return;
                        com.ilmi.termon.config.ScreenApiConfig.save(getApplicationContext(), sk, su, sm);
                    });
                    debounceHandler.postDelayed(pendingScreenSave, 450L);
                }
                @Override public void afterTextChanged(Editable s) {}
            };
            screenKeyEt.addTextChangedListener(screenTw);
            screenUrlEt.addTextChangedListener(screenTw);
            screenModelEt.addTextChangedListener(screenTw);

            View btnPasteScreen = findViewById(R.id.btnPasteScreenKey);
            if (btnPasteScreen != null) {
                AnimationHelper.attachPressScale(btnPasteScreen);
                btnPasteScreen.setOnClickListener(v -> pasteInto(screenKeyEt, Lang.t(this, "Companion API Key pasted", "API Key pendamping ditempel")));
            }
            final TextView btnToggleScreenVis = findViewById(R.id.btnToggleScreenKeyVis);
            if (btnToggleScreenVis != null) {
                final boolean[] screenVis = {false};
                AnimationHelper.attachPressScale(btnToggleScreenVis);
                btnToggleScreenVis.setOnClickListener(v -> {
                    screenVis[0] = !screenVis[0];
                    screenKeyEt.setInputType(screenVis[0]
                        ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                        : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
                    screenKeyEt.setTypeface(Typeface.MONOSPACE);
                    screenKeyEt.setSelection(screenKeyEt.getText().length());
                    btnToggleScreenVis.setText(screenVis[0] ? Lang.t(this, "Hide", "Tutup") : Lang.t(this, "Show", "Lihat"));
                });
            }
            View btnTestScreen = findViewById(R.id.btnTestScreenApi);
            View btnClearScreen = findViewById(R.id.btnClearScreenApi);
            final TextView tvScreenStatusTop = findViewById(R.id.tvScreenModelStatus);
            final View hsvScreenTop = findViewById(R.id.hsvScreenModels);
            if (btnTestScreen != null) {
                btnTestScreen.setOnClickListener(v -> {
                    String k = screenKeyEt.getText().toString().trim();
                    String u = screenUrlEt.getText().toString().trim();
                    String m = screenModelEt.getText().toString().trim();
                    if (k.isEmpty() || u.isEmpty() || m.isEmpty()) {
                        Toast.makeText(AISettingsActivity.this, Lang.t(AISettingsActivity.this, "Enter API Key, Endpoint URL, and Model first", "Isi API Key, URL Endpoint, dan Model dulu"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (tvScreenStatusTop != null) {
                        tvScreenStatusTop.setVisibility(View.VISIBLE);
                        tvScreenStatusTop.setText(Lang.t(AISettingsActivity.this, "Testing companion Model connection...", "Mengetes koneksi Model Pendamping..."));
                    }
                    btnTestScreen.setEnabled(false);
                    new Thread(() -> {
                        String res = new WorkerAI(AISettingsActivity.this).testConnection("custom", k, m, u);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            btnTestScreen.setEnabled(true);
                            if (tvScreenStatusTop != null) {
                                tvScreenStatusTop.setVisibility(View.VISIBLE);
                                tvScreenStatusTop.setText(res);
                            }
                        });
                    }).start();
                });
            }
            if (btnClearScreen != null) {
                btnClearScreen.setOnClickListener(v -> {
                    BottomSheetHelper.showConfirm(
                        AISettingsActivity.this,
                        Lang.t(AISettingsActivity.this, "Remove Companion Model?", "Hapus Model Pendamping?"),
                        Lang.t(AISettingsActivity.this, "The companion API Key, Endpoint URL, and Model in the Advanced tab will be cleared. Your primary API Key remains safe.", "API Key, URL Endpoint, dan Model Pendamping di tab Lanjutan akan dihapus. API Key utama tetap aman."),
                        Lang.t(AISettingsActivity.this, "Remove Companion", "Hapus Pendamping"),
                        true,
                        () -> {
                            if (pendingScreenSave != null) {
                                debounceHandler.removeCallbacks(pendingScreenSave);
                                pendingScreenSave = null;
                            }
                            screenSaveGen.incrementAndGet();
                            final android.content.Context appCtx = getApplicationContext();
                            saveExecutor.execute(() -> com.ilmi.termon.config.ScreenApiConfig.clear(appCtx));
                            loadingFields = true;
                            screenKeyEt.setText("");
                            screenUrlEt.setText("");
                            screenModelEt.setText("");
                            loadingFields = false;
                            if (tvScreenStatusTop != null) tvScreenStatusTop.setVisibility(View.GONE);
                            if (hsvScreenTop != null) hsvScreenTop.setVisibility(View.GONE);
                            Toast.makeText(AISettingsActivity.this, Lang.t(AISettingsActivity.this, "Companion Model removed", "Model Pendamping dihapus"), Toast.LENGTH_SHORT).show();
                        }
                    );
                });
            }
            View btnFetchScreen = findViewById(R.id.btnFetchScreenModels);
            final TextView tvScreenStatus = findViewById(R.id.tvScreenModelStatus);
            final View hsvScreenModels = findViewById(R.id.hsvScreenModels);
            final LinearLayout llScreenChips = findViewById(R.id.llScreenModelChips);
            if (btnFetchScreen != null) {
                btnFetchScreen.setOnClickListener(v -> {
                    String key = screenKeyEt.getText().toString().trim();
                    String base = screenUrlEt.getText().toString().trim();
                    if (base.isEmpty()) {
                        Toast.makeText(AISettingsActivity.this, Lang.t(AISettingsActivity.this, "Enter Endpoint URL first", "Isi URL Endpoint terlebih dulu"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!fetchingScreenModels.compareAndSet(false, true)) return;
                    btnFetchScreen.setEnabled(false);
                    btnFetchScreen.setAlpha(0.55f);
                    if (tvScreenStatus != null) {
                        tvScreenStatus.setVisibility(View.VISIBLE);
                        tvScreenStatus.setText(Lang.t(AISettingsActivity.this, "Fetching model list...", "Mengambil daftar Model..."));
                    }
                    try {
                    new Thread(() -> {
                        java.util.List<String> models = new java.util.ArrayList<>();
                        String errMsg = null;
                        java.net.HttpURLConnection conn = null;
                        try {
                            String cleanBase = base.replaceAll("/+$", "");
                            if (cleanBase.endsWith("/chat/completions")) {
                                cleanBase = cleanBase.substring(0, cleanBase.length() - "/chat/completions".length());
                            }
                            String modelsUrl = cleanBase.endsWith("/models") ? cleanBase : (cleanBase + "/models");
                            java.net.URI modelsUri;
                            try {
                                modelsUri = new java.net.URI(modelsUrl);
                            } catch (java.net.URISyntaxException uriEx) {
                                throw new IllegalArgumentException(Lang.t(AISettingsActivity.this, "Endpoint must use HTTPS or localhost", "Endpoint harus menggunakan HTTPS atau localhost"));
                            }
                            String mScheme = modelsUri.getScheme() != null ? modelsUri.getScheme().toLowerCase(java.util.Locale.US) : "";
                            String mHost = modelsUri.getHost() != null ? modelsUri.getHost().toLowerCase(java.util.Locale.US) : "";
                            boolean modelsUrlAllowed = modelsUri.getUserInfo() == null
                                    && !mHost.isEmpty()
                                    && ("https".equals(mScheme)
                                            || ("http".equals(mScheme) && ("127.0.0.1".equals(mHost) || "localhost".equals(mHost))));
                            if (!modelsUrlAllowed) {
                                throw new IllegalArgumentException(Lang.t(AISettingsActivity.this, "Endpoint must use HTTPS or localhost", "Endpoint harus menggunakan HTTPS atau localhost"));
                            }
                            java.net.URL u = new java.net.URL(modelsUrl);
                            conn = (java.net.HttpURLConnection) u.openConnection();
                            conn.setInstanceFollowRedirects(false);
                            conn.setRequestMethod("GET");
                            conn.setConnectTimeout(10000);
                            conn.setReadTimeout(12000);
                            if (!key.isEmpty()) {
                                conn.setRequestProperty("Authorization", "Bearer " + key);
                            }
                            conn.setRequestProperty("Accept", "application/json");
                            int code = conn.getResponseCode();
                            if (code >= 200 && code < 300) {
                                java.io.InputStream rawIs = conn.getInputStream();
                                if (rawIs != null) {
                                    final int maxBytes = 2 * 1024 * 1024;
                                    java.io.InputStream boundedIs = new java.io.FilterInputStream(rawIs) {
                                        private long totalRead = 0L;
                                        @Override
                                        public int read() throws java.io.IOException {
                                            if (totalRead >= maxBytes) return -1;
                                            int b = super.read();
                                            if (b != -1) totalRead++;
                                            return b;
                                        }
                                        @Override
                                        public int read(byte[] b, int off, int len) throws java.io.IOException {
                                            if (totalRead >= maxBytes) return -1;
                                            int allowed = (int) Math.min(len, maxBytes - totalRead);
                                            int n = super.read(b, off, allowed);
                                            if (n > 0) totalRead += n;
                                            return n;
                                        }
                                    };
                                    try (android.util.JsonReader reader = new android.util.JsonReader(
                                            new java.io.InputStreamReader(boundedIs, java.nio.charset.StandardCharsets.UTF_8))) {
                                        reader.setLenient(true);
                                        if (reader.peek() == android.util.JsonToken.BEGIN_OBJECT) {
                                            reader.beginObject();
                                            while (reader.hasNext() && models.size() < 60) {
                                                String field = reader.nextName();
                                                if (("data".equals(field) || "models".equals(field))
                                                        && reader.peek() == android.util.JsonToken.BEGIN_ARRAY) {
                                                    reader.beginArray();
                                                    while (reader.hasNext() && models.size() < 60) {
                                                        if (reader.peek() == android.util.JsonToken.BEGIN_OBJECT) {
                                                            reader.beginObject();
                                                            String mId = "";
                                                            String mName = "";
                                                            while (reader.hasNext()) {
                                                                String k = reader.nextName();
                                                                if ("id".equals(k) && reader.peek() == android.util.JsonToken.STRING) {
                                                                    mId = reader.nextString().trim();
                                                                } else if ("name".equals(k) && reader.peek() == android.util.JsonToken.STRING) {
                                                                    mName = reader.nextString().trim();
                                                                } else {
                                                                    reader.skipValue();
                                                                }
                                                            }
                                                            reader.endObject();
                                                            String chosen = !mId.isEmpty() ? mId : mName;
                                                            if (!chosen.isEmpty()) models.add(chosen);
                                                        } else {
                                                            reader.skipValue();
                                                        }
                                                    }
                                                    if (models.size() >= 60) break;
                                                    reader.endArray();
                                                } else {
                                                    reader.skipValue();
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                errMsg = "HTTP " + code;
                            }
                        } catch (Exception ex) {
                            errMsg = ex.getMessage();
                        } finally {
                            if (conn != null) conn.disconnect();
                            fetchingScreenModels.set(false);
                        }
                        final String finalErr = errMsg;
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            btnFetchScreen.setEnabled(true);
                            btnFetchScreen.setAlpha(1f);
                            if (models.isEmpty()) {
                                if (tvScreenStatus != null) {
                                    tvScreenStatus.setVisibility(View.VISIBLE);
                                    tvScreenStatus.setText(Lang.t(AISettingsActivity.this, "Failed to fetch models", "Gagal mengambil Model") + (finalErr != null ? (" (" + finalErr + ")") : "") + ".");
                                }
                                if (hsvScreenModels != null) hsvScreenModels.setVisibility(View.GONE);
                                return;
                            }
                            if (tvScreenStatus != null) {
                                tvScreenStatus.setVisibility(View.VISIBLE);
                                tvScreenStatus.setText(Lang.t(AISettingsActivity.this, "Found " + models.size() + " models. Tap to select:", "Ditemukan " + models.size() + " Model. Ketuk untuk memilih:"));
                            }
                            if (hsvScreenModels != null) hsvScreenModels.setVisibility(View.VISIBLE);
                            if (llScreenChips != null) {
                                llScreenChips.removeAllViews();
                                float d = getResources().getDisplayMetrics().density;
                                String cur = screenModelEt.getText().toString().trim();
                                for (final String mId : models) {
                                    TextView chip = new TextView(AISettingsActivity.this);
                                    chip.setText(mId);
                                    chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
                                    boolean sel = mId.equals(cur);
                                    chip.setTypeface(null, sel ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                                    chip.setPadding(Math.round(11 * d), Math.round(6 * d), Math.round(11 * d), Math.round(6 * d));
                                    chip.setBackgroundResource(sel ? R.drawable.active_pill_bg : R.drawable.input_field_bg);
                                    chip.setTextColor(androidx.core.content.ContextCompat.getColor(AISettingsActivity.this, sel ? R.color.bg : R.color.text));
                                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                                    lp.setMarginEnd(Math.round(6 * d));
                                    chip.setLayoutParams(lp);
                                    AnimationHelper.attachPressScale(chip);
                                    chip.setOnClickListener(cv -> {
                                        screenModelEt.setText(mId);
                                        for (int ci = 0; ci < llScreenChips.getChildCount(); ci++) {
                                            View child = llScreenChips.getChildAt(ci);
                                            if (child instanceof TextView) {
                                                TextView tvChip = (TextView) child;
                                                boolean isSelChip = mId.equals(tvChip.getText().toString());
                                                tvChip.setTypeface(null, isSelChip ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                                                tvChip.setBackgroundResource(isSelChip ? R.drawable.active_pill_bg : R.drawable.input_field_bg);
                                                tvChip.setTextColor(androidx.core.content.ContextCompat.getColor(AISettingsActivity.this, isSelChip ? R.color.bg : R.color.text));
                                            }
                                        }
                                        Toast.makeText(AISettingsActivity.this, Lang.t(AISettingsActivity.this, "Companion model: ", "Model pendamping: ") + mId, Toast.LENGTH_SHORT).show();
                                    });
                                    llScreenChips.addView(chip);
                                }
                            }
                        });
                    }).start();
                    } catch (Throwable t) {
                        fetchingScreenModels.set(false);
                        btnFetchScreen.setEnabled(true);
                        btnFetchScreen.setAlpha(1f);
                    }
                });
            }
        }

        View btnGetKey = findViewById(R.id.btnGetApiKey);
        if (btnGetKey != null) {
            AnimationHelper.attachPressScale(btnGetKey);
            btnGetKey.setOnClickListener(v -> openProviderKeyPage());
        }
        if (btnPasteApiKey != null) {
            btnPasteApiKey.setOnClickListener(v -> pasteInto(apiKeyInput, Lang.t(this, "API Key pasted", "API Key ditempel")));
        }
        if (btnPasteGhToken != null) {
            btnPasteGhToken.setOnClickListener(v -> pasteInto(githubTokenInput, Lang.t(this, "GitHub Token pasted", "GitHub Token ditempel")));
        }
        if (btnToggleApiVis != null) {
            btnToggleApiVis.setOnClickListener(v -> {
                apiKeyVisible = !apiKeyVisible;
                apiKeyInput.setInputType(apiKeyVisible
                    ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
                apiKeyInput.setTypeface(Typeface.MONOSPACE);
                apiKeyInput.setSelection(apiKeyInput.getText().length());
                btnToggleApiVis.setText(apiKeyVisible ? Lang.t(this, "Hide", "Tutup") : Lang.t(this, "Show", "Lihat"));
            });
        }

        apiKeyInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (loadingFields) return;
                String k = s.toString().trim();
                String detected = null;
                if (k.startsWith("AIza") && k.length() >= 20) detected = AIConfig.PROVIDER_GEMINI;
                else if (k.startsWith("gsk_") && k.length() >= 20) detected = AIConfig.PROVIDER_GROQ;
                else if (k.startsWith("sk-ant-") && k.length() >= 20) detected = AIConfig.PROVIDER_CLAUDE;
                else if (k.startsWith("sk-or-") && k.length() >= 20) detected = AIConfig.PROVIDER_OPENROUTER;
                if (detected != null && !detected.equals(selectedProvider) && !AIConfig.PROVIDER_CUSTOM.equals(selectedProvider)) {
                    final String detectedProv = detected;
                    selectedProvider = detected;
                    if (pendingApiKeySave != null) {
                        debounceHandler.removeCallbacks(pendingApiKeySave);
                        pendingApiKeySave = null;
                    }
                    apiKeySaveGen.incrementAndGet();
                    final android.content.Context detectCtx = getApplicationContext();
                    saveExecutor.execute(() -> AIConfig.setKeyForProvider(detectCtx, detectedProv, k));
                    loadingFields = true;
                    if (baseUrlInput != null) baseUrlInput.setText(AIConfig.getBaseUrlForProvider(AISettingsActivity.this, detectedProv));
                    selectedModel = AIConfig.getModelForProvider(AISettingsActivity.this, detectedProv);
                    if (customModelInput != null) customModelInput.setText("");
                    loadingFields = false;
                    liveModels = AIConfig.getCachedModels(AISettingsActivity.this, detectedProv);
                    renderProviders();
                    renderModels();
                    fetchLiveModelsAsync();
                    Toast.makeText(AISettingsActivity.this, Lang.t(AISettingsActivity.this, "Provider auto-detected: ", "Provider otomatis terdeteksi: ") + detected.toUpperCase(), Toast.LENGTH_SHORT).show();
                    return;
                }
                final String provSnap = selectedProvider;
                final long gen = apiKeySaveGen.incrementAndGet();
                if (pendingApiKeySave != null) debounceHandler.removeCallbacks(pendingApiKeySave);
                pendingApiKeySave = () -> saveExecutor.execute(() -> {
                    if (apiKeySaveGen.get() != gen) return;
                    AIConfig.setKeyForProvider(getApplicationContext(), provSnap, k);
                });
                debounceHandler.postDelayed(pendingApiKeySave, 450L);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        if (baseUrlInput != null) {
            baseUrlInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (loadingFields) return;
                    if (AIConfig.PROVIDER_CUSTOM.equals(selectedProvider)) {
                        liveModels = new ArrayList<>();
                        renderModels();
                    }
                }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        if (btnFetchLiveModels != null) {
            btnFetchLiveModels.setOnClickListener(v -> fetchLiveModelsAsync());
        }
        if (btnFilterFree != null) {
            btnFilterFree.setOnClickListener(v -> {
                filterFreeOnly = !filterFreeOnly;
                int fc = ContextCompat.getColor(this, filterFreeOnly ? R.color.bg : R.color.text_secondary);
                btnFilterFree.setBackgroundResource(filterFreeOnly ? R.drawable.active_pill_bg : R.drawable.badge_bg);
                btnFilterFree.setTextColor(fc);
                androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(btnFilterFree, android.content.res.ColorStateList.valueOf(fc));
                renderModels();
            });
        }
        if (modelSearchInput != null) {
            modelSearchInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderModels(); }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        renderProviders();
        renderModels();
        fetchLiveModelsAsync();

        btnTestApi.setOnClickListener(v -> {
            final String provSnap = selectedProvider;
            String key = apiKeyInput.getText().toString().trim();
            if (key.isEmpty()) {
                txtTestResult.setVisibility(View.VISIBLE);
                txtTestResult.setText(Lang.t(this, "Paste an API Key for " + provSnap.toUpperCase() + " first.", "Tempel API Key untuk " + provSnap.toUpperCase() + " dulu ya."));
                return;
            }
            String customM = customModelInput.getText().toString().trim();
            String model = !customM.isEmpty() ? customM : selectedModel;
            String base = baseUrlInput.getText().toString().trim();

            txtTestResult.setVisibility(View.VISIBLE);
            txtTestResult.setText(Lang.t(this, "Testing connection to " + provSnap.toUpperCase() + "...", "Mengetes koneksi ke " + provSnap.toUpperCase() + "..."));
            btnTestApi.setEnabled(false);

            new Thread(() -> {
                WorkerAI w = new WorkerAI(this);
                String testModel = model;
                if (AIConfig.PROVIDER_CUSTOM.equals(provSnap)
                        && (testModel == null || testModel.trim().isEmpty() || "openrouter/free".equals(testModel))) {
                    List<String> autoModels = w.fetchAvailableModels(provSnap, key, base);
                    if (autoModels != null && !autoModels.isEmpty()) {
                        testModel = autoModels.get(0);
                        final String picked = testModel;
                        AIConfig.saveCachedModels(this, provSnap, autoModels);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (provSnap.equals(selectedProvider)) {
                                liveModels = autoModels;
                                selectedModel = picked;
                                if (customModelInput != null && customModelInput.getText().toString().trim().isEmpty()) {
                                    customModelInput.setText(picked);
                                }
                                renderModels();
                            }
                            txtTestResult.setText(Lang.t(this, "Found " + autoModels.size() + " models, testing " + picked + "...", "Menemukan " + autoModels.size() + " Model, mengetes " + picked + "..."));
                        });
                    }
                }
                String res = w.testConnection(provSnap, key, testModel, base);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    btnTestApi.setEnabled(true);
                    txtTestResult.setText(res);
                });
            }).start();
        });

        saveBtn.setOnClickListener(v -> {
            AIConfig.AI_ENABLED = true;
            AIConfig.CORTEX_ENABLED = cortexToggle.isChecked();
            String key = apiKeyInput.getText().toString().trim();
            if (key.isEmpty()) {
                Toast.makeText(this, Lang.t(this, "Paste an API Key for " + selectedProvider.toUpperCase() + " first", "Tempel API Key untuk " + selectedProvider.toUpperCase() + " dulu ya"), Toast.LENGTH_SHORT).show();
                return;
            }
            if (pendingScreenSave != null) {
                Runnable r = pendingScreenSave;
                pendingScreenSave = null;
                r.run();
            }
            debounceHandler.removeCallbacksAndMessages(null);
            pendingPromptSave = null;
            pendingGithubSave = null;
            pendingApiKeySave = null;
            final String prov = selectedProvider;
            final String baseUrl = baseUrlInput.getText().toString().trim();
            String customM = customModelInput.getText().toString().trim();
            final String model = !customM.isEmpty() ? customM : selectedModel;
            final String sysPrompt = systemPromptInput != null ? systemPromptInput.getText().toString().trim() : AIConfig.USER_SYSTEM_PROMPT;
            final String ghToken = githubTokenInput != null ? githubTokenInput.getText().toString().trim() : null;
            AIConfig.USER_PROVIDER = prov;
            AIConfig.USER_API_KEY = key;
            AIConfig.USER_BASE_URL = baseUrl;
            AIConfig.USER_MODEL = model;
            AIConfig.USER_SYSTEM_PROMPT = sysPrompt;
            saveBtn.setEnabled(false);
            saveExecutor.execute(() -> {
                android.content.Context appCtx = getApplicationContext();
                String prevBase = AIConfig.getBaseUrlForProvider(appCtx, prov);
                if (AIConfig.PROVIDER_CUSTOM.equals(prov) && !baseUrl.equals(prevBase)) {
                    AIConfig.saveCachedModels(appCtx, prov, java.util.Collections.emptyList());
                }
                AIConfig.setKeyForProvider(appCtx, prov, key);
                AIConfig.setModelForProvider(appCtx, prov, model);
                AIConfig.setBaseUrlForProvider(appCtx, prov, baseUrl);
                AIConfig.save(appCtx);
                if (ghToken != null) {
                    AIConfig.setGithubToken(appCtx, ghToken);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(AISettingsActivity.this, Lang.t(AISettingsActivity.this, "AI settings saved", "Pengaturan AI tersimpan"), Toast.LENGTH_SHORT).show();
                    finish();
                });
            });
        });

        clearMemBtn.setOnClickListener(v -> {
            BottomSheetHelper.showConfirm(
                this,
                Lang.t(this, "Delete All Chat History?", "Hapus Semua Riwayat Chat?"),
                Lang.t(this, "All chat sessions and conversation memory will be cleared.", "Semua sesi obrolan dan memori percakapan akan dibersihkan."),
                Lang.t(this, "Delete", "Hapus"),
                true,
                () -> {
                    new Thread(() -> {
                        new ChatSessionStore(this).clearAll();
                        AgentBrain.clearChatHistory();
                        com.ilmi.termon.agent.AISandboxTerminal.clearAllSessionSandboxes(this);
                        getSharedPreferences("smart_memory", MODE_PRIVATE).edit().clear().apply();
                        getSharedPreferences("cortex_memory", MODE_PRIVATE).edit().clear().apply();
                        File shareDir = new File(getCacheDir(), "share");
                        File[] exports = shareDir.listFiles();
                        if (exports != null) {
                            for (File f : exports) {
                                if (f != null && f.isFile()) {
                                    String name = f.getName();
                                    if (name.startsWith("termon_chat_export_") && name.endsWith(".txt")) {
                                        f.delete();
                                    }
                                }
                            }
                        }
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                Toast.makeText(this, Lang.t(this, "All chat history deleted", "Semua riwayat chat dihapus"), Toast.LENGTH_SHORT).show();
                            }
                        });
                    }).start();
                }
            );
        });

        clearPrefBtn.setOnClickListener(v -> {
            String[] opts = {
                Lang.t(this, "Delete Primary Key (" + selectedProvider.toUpperCase() + ")", "Hapus Kunci Utama (" + selectedProvider.toUpperCase() + ")"),
                Lang.t(this, "Delete Companion Model (Advanced)", "Hapus Model Pendamping (Lanjutan)"),
                Lang.t(this, "Delete GitHub Token", "Hapus Token GitHub")
            };
            BottomSheetHelper.showOptions(this, Lang.t(this, "Choose Key to Delete", "Pilih Kunci yang Dihapus"), Lang.t(this, "Only the selected key will be removed.", "Hanya kunci yang kamu pilih yang akan dihapus."), opts, -1, idx -> {
                if (idx == 0) {
                    if (pendingApiKeySave != null) {
                        debounceHandler.removeCallbacks(pendingApiKeySave);
                        pendingApiKeySave = null;
                    }
                    apiKeySaveGen.incrementAndGet();
                    final String clearProv = selectedProvider;
                    final boolean clearActive = clearProv.equals(AIConfig.USER_PROVIDER);
                    if (clearActive) {
                        AIConfig.USER_API_KEY = "";
                        AIConfig.USER_PROVIDER = "";
                    }
                    final android.content.Context appCtx = getApplicationContext();
                    saveExecutor.execute(() -> {
                        AIConfig.setKeyForProvider(appCtx, clearProv, "");
                        if (clearActive) {
                            AIConfig.save(appCtx);
                        }
                    });
                    loadingFields = true;
                    apiKeyInput.setText("");
                    baseUrlInput.setText("");
                    customModelInput.setText("");
                    loadingFields = false;
                    txtTestResult.setVisibility(View.GONE);
                    renderProviders();
                    renderModels();
                    Toast.makeText(this, Lang.t(this, selectedProvider.toUpperCase() + " API Key deleted", "API Key " + selectedProvider.toUpperCase() + " dihapus"), Toast.LENGTH_SHORT).show();
                } else if (idx == 1) {
                    if (pendingScreenSave != null) {
                        debounceHandler.removeCallbacks(pendingScreenSave);
                        pendingScreenSave = null;
                    }
                    screenSaveGen.incrementAndGet();
                    final android.content.Context appCtx = getApplicationContext();
                    saveExecutor.execute(() -> com.ilmi.termon.config.ScreenApiConfig.clear(appCtx));
                    EditText sk = findViewById(R.id.screenApiKeyInput);
                    EditText su = findViewById(R.id.screenBaseUrlInput);
                    EditText sm = findViewById(R.id.screenModelInput);
                    loadingFields = true;
                    if (sk != null) sk.setText("");
                    if (su != null) su.setText("");
                    if (sm != null) sm.setText("");
                    loadingFields = false;
                    View hsv = findViewById(R.id.hsvScreenModels);
                    View stv = findViewById(R.id.tvScreenModelStatus);
                    if (hsv != null) hsv.setVisibility(View.GONE);
                    if (stv != null) stv.setVisibility(View.GONE);
                    Toast.makeText(this, Lang.t(this, "Companion Model API Key deleted", "API Key Model Pendamping dihapus"), Toast.LENGTH_SHORT).show();
                } else if (idx == 2) {
                    AIConfig.setGithubToken(this, "");
                    if (githubTokenInput != null) githubTokenInput.setText("");
                    Toast.makeText(this, Lang.t(this, "GitHub Token deleted", "Token GitHub dihapus"), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void pasteInto(EditText target, String toastMsg) {
        if (target == null) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            ClipData.Item item = cm.getPrimaryClip().getItemAt(0);
            CharSequence txt = item.coerceToText(this);
            if (txt != null && txt.length() > 0) {
                target.setText(txt.toString().trim());
                target.setSelection(target.getText().length());
                Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        Toast.makeText(this, Lang.t(this, "Clipboard is empty", "Clipboard kosong"), Toast.LENGTH_SHORT).show();
    }

    private void renderProviders() {
        providerChipRow.removeAllViews();
        float d = getResources().getDisplayMetrics().density;
        int padH = Math.round(14 * d);
        int hPx = Math.round(36 * d);
        int gap = Math.round(8 * d);

        for (int i = 0; i < PROVIDER_IDS.length; i++) {
            final String pid = PROVIDER_IDS[i];
            boolean active = pid.equals(selectedProvider);
            TextView tv = new TextView(this);
            boolean hasSavedKey = !AIConfig.getKeyForProvider(this, pid).trim().isEmpty();
            tv.setText(hasSavedKey ? (PROVIDER_LABELS[i] + " ●") : PROVIDER_LABELS[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setTypeface(null, Typeface.BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(padH, 0, padH, 0);
            tv.setBackgroundResource(active ? R.drawable.active_pill_bg : R.drawable.badge_bg);
            tv.setTextColor(ContextCompat.getColor(this, active ? R.color.bg : R.color.text_secondary));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, hPx);
            lp.setMarginEnd(gap);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> {
                if (pendingApiKeySave != null) {
                    debounceHandler.removeCallbacks(pendingApiKeySave);
                    pendingApiKeySave = null;
                }
                apiKeySaveGen.incrementAndGet();
                final String prevProv = selectedProvider;
                final String prevKey = apiKeyInput.getText().toString().trim();
                final String prevBase = baseUrlInput.getText().toString().trim();
                final String cm = customModelInput.getText().toString().trim();
                final String prevModel = !cm.isEmpty() ? cm : selectedModel;
                final android.content.Context appCtx = getApplicationContext();
                saveExecutor.execute(() -> {
                    AIConfig.setKeyForProvider(appCtx, prevProv, prevKey);
                    AIConfig.setBaseUrlForProvider(appCtx, prevProv, prevBase);
                    AIConfig.setModelForProvider(appCtx, prevProv, prevModel);
                });
                selectedProvider = pid;
                loadingFields = true;
                apiKeyInput.setText(AIConfig.getKeyForProvider(this, pid));
                baseUrlInput.setText(AIConfig.getBaseUrlForProvider(this, pid));
                selectedModel = AIConfig.getModelForProvider(this, pid);
                customModelInput.setText("");
                loadingFields = false;
                liveModels = AIConfig.getCachedModels(this, pid);
                renderProviders();
                renderModels();
                fetchLiveModelsAsync();
            });
            AnimationHelper.attachPressScale(tv);
            providerChipRow.addView(tv);
        }
    }

    private void fetchLiveModelsAsync() {
        final String prov = selectedProvider;
        if (AIConfig.PROVIDER_CLAUDE.equals(prov)) return;
        final String key = apiKeyInput != null ? apiKeyInput.getText().toString().trim() : "";
        final String base = baseUrlInput != null ? baseUrlInput.getText().toString().trim() : "";
        if (key.isEmpty() && !AIConfig.PROVIDER_OPENROUTER.equals(prov)) return;
        if (!fetchingLiveModels.compareAndSet(false, true)) return;
        if (btnFetchLiveModels != null) {
            btnFetchLiveModels.setEnabled(false);
            btnFetchLiveModels.setAlpha(0.55f);
            btnFetchLiveModels.setText(Lang.t(this, "Loading...", "Memuat..."));
        }
        if (tvModelCount != null) tvModelCount.setText(Lang.t(this, "Fetching model list...", "Mengambil daftar Model..."));
        try {
            new Thread(() -> {
                List<String> fetched = null;
                try {
                    fetched = new WorkerAI(this).fetchAvailableModels(prov, key, base);
                } finally {
                    fetchingLiveModels.set(false);
                }
                final List<String> finalFetched = fetched;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (btnFetchLiveModels != null) {
                        btnFetchLiveModels.setEnabled(true);
                        btnFetchLiveModels.setAlpha(1f);
                        btnFetchLiveModels.setText(Lang.t(this, "Load", "Muat"));
                    }
                    if (!prov.equals(selectedProvider)) return;
                    if (finalFetched != null && !finalFetched.isEmpty()) {
                        liveModels = finalFetched;
                        AIConfig.saveCachedModels(this, prov, finalFetched);
                        if (selectedModel == null || selectedModel.trim().isEmpty() || !finalFetched.contains(selectedModel)) {
                            selectedModel = finalFetched.get(0);
                            if (customModelInput != null) customModelInput.setText("");
                            final String autoPicked = selectedModel;
                            final android.content.Context appCtx = getApplicationContext();
                            saveExecutor.execute(() -> {
                                AIConfig.setModelForProvider(appCtx, prov, autoPicked);
                                if (prov.equals(AIConfig.USER_PROVIDER)) {
                                    AIConfig.USER_MODEL = autoPicked;
                                    AIConfig.save(appCtx);
                                }
                            });
                        }
                        renderModels();
                        Toast.makeText(this, Lang.t(this, "Loaded all " + finalFetched.size() + " models", "Semua " + finalFetched.size() + " Model berhasil dimuat"), Toast.LENGTH_SHORT).show();
                    } else {
                        renderModels();
                    }
                });
            }).start();
        } catch (Throwable t) {
            fetchingLiveModels.set(false);
            if (btnFetchLiveModels != null) {
                btnFetchLiveModels.setEnabled(true);
                btnFetchLiveModels.setAlpha(1f);
                btnFetchLiveModels.setText(Lang.t(this, "Load", "Muat"));
            }
        }
    }

    private void renderModels() {
        if (apiKeySection != null) apiKeySection.setVisibility(View.VISIBLE);
        if (modelFilterBar != null) modelFilterBar.setVisibility(View.VISIBLE);
        if (btnFetchLiveModels != null) btnFetchLiveModels.setVisibility(View.VISIBLE);

        boolean hasKey = !AIConfig.getKeyForProvider(this, selectedProvider).trim().isEmpty();
        tvDetectedProvider.setText(selectedProvider.toUpperCase() + (hasKey ? Lang.t(this, " · Key saved", " · Kunci tersimpan") : Lang.t(this, " · No key yet", " · Belum ada kunci")));
        if (tvVaultHeroModel != null) tvVaultHeroModel.setText(AIConfig.getActiveModelLabel());
        if (tvVaultHeroSub != null) {
            String eff = AIConfig.getEffectiveProvider();
            tvVaultHeroSub.setText(eff.isEmpty() ? Lang.t(this, "Enter your personal API Key below", "Masukkan API Key pribadi di bawah") : (Lang.t(this, "Active provider: ", "Provider aktif: ") + eff.toUpperCase() + Lang.t(this, " · Encrypted locally", " · Terenkripsi lokal")));
        }
        if (tvVaultUsageChip != null) tvVaultUsageChip.setText(TokenUsageTracker.getCompactSummary(this));
        customBaseContainer.setVisibility(AIConfig.PROVIDER_CUSTOM.equals(selectedProvider) ? View.VISIBLE : View.GONE);
        customModelLayout.setVisibility(View.VISIBLE);

        List<String> source = new ArrayList<>();
        if (!liveModels.isEmpty()) {
            source.addAll(liveModels);
        } else if (AIConfig.PROVIDER_CUSTOM.equals(selectedProvider)) {
            String savedCustomModel = AIConfig.getModelForProvider(this, AIConfig.PROVIDER_CUSTOM);
            String savedCustomKey = AIConfig.getKeyForProvider(this, AIConfig.PROVIDER_CUSTOM);
            if (!savedCustomKey.isEmpty() && !savedCustomModel.isEmpty() && !savedCustomModel.equals("openrouter/free")) {
                source.add(savedCustomModel);
            }
        } else {
            source.addAll(Arrays.asList(AIConfig.getModelsForProvider(selectedProvider)));
        }
        String query = modelSearchInput != null ? modelSearchInput.getText().toString().trim().toLowerCase() : "";

        List<String> filtered = new ArrayList<>();
        for (String m : source) {
            String low = m.toLowerCase();
            if (!query.isEmpty() && !low.contains(query)) continue;
            boolean looksFree = low.endsWith(":free") || low.equals("openrouter/free") || AIConfig.PROVIDER_GROQ.equals(selectedProvider);
            if (filterFreeOnly && !looksFree) continue;
            filtered.add(m);
        }

        if (modelAdapter != null) {
            modelAdapter.submitList(filtered, selectedModel, AIConfig.PROVIDER_GROQ.equals(selectedProvider));
        }
        if (tvModelCount != null) {
            String suffix = filterFreeOnly ? Lang.t(this, " free models", " Model gratis") : Lang.t(this, " models", " Model");
            tvModelCount.setText(Lang.t(this, "Showing " + filtered.size() + " of " + source.size() + suffix, "Menampilkan " + filtered.size() + " dari " + source.size() + suffix));
        }
        if (tvModelEmpty != null && modelRecyclerView != null) {
            boolean isEmpty = filtered.isEmpty();
            if (isEmpty && AIConfig.PROVIDER_CUSTOM.equals(selectedProvider)) {
                tvModelEmpty.setText(Lang.t(this, "No Custom models yet. Fill in Base URL & API Key in the Connection tab and tap Load, or type a model ID manually below.", "Belum ada Model Custom. Isi Base URL & API Key di tab Koneksi lalu ketuk Muat, atau ketik ID Model manual di bawah."));
            } else if (isEmpty) {
                tvModelEmpty.setText(Lang.t(this, "No matching models found.", "Tidak ada Model yang cocok."));
            }
            tvModelEmpty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
            modelRecyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        }
    }

    private void renderPromptPresets() {
        if (promptPresetRow == null) return;
        promptPresetRow.removeAllViews();
        String[] labels = {
            Lang.t(this, "Standard", "Standar"),
            Lang.t(this, "Concise", "Ringkas"),
            Lang.t(this, "Coding", "Koding"),
            Lang.t(this, "Casual", "Santai")
        };
        String[] prompts = {
            "",
            Lang.t(this, "Answer briefly, get straight to the point, use bullet points when helpful, no fluff.", "Jawab singkat, langsung ke intinya, gunakan poin bila perlu, tanpa basa-basi."),
            Lang.t(this, "Focus on precise technical answers, clean ready-to-use code, and concrete debugging steps.", "Fokus pada jawaban teknis yang presisi, kode bersih siap pakai, dan langkah debugging konkret."),
            Lang.t(this, "Use a friendly, relaxed conversational tone while staying honest and clear like a coding buddy.", "Gunakan gaya obrolan akrab, santai, tetap jujur dan jelas seperti teman ngoding.")
        };
        float d = getResources().getDisplayMetrics().density;
        String current = systemPromptInput != null ? systemPromptInput.getText().toString().trim() : "";
        for (int i = 0; i < labels.length; i++) {
            final String val = prompts[i];
            boolean sel = current.equals(val);
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            chip.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            chip.setPadding(Math.round(14 * d), Math.round(8 * d), Math.round(14 * d), Math.round(8 * d));
            chip.setBackgroundResource(sel ? R.drawable.active_pill_bg : R.drawable.badge_bg);
            chip.setTextColor(ContextCompat.getColor(this, sel ? R.color.bg : R.color.text_secondary));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(Math.round(8 * d));
            chip.setLayoutParams(lp);
            AnimationHelper.attachPressScale(chip);
            chip.setOnClickListener(v -> {
                if (systemPromptInput != null) systemPromptInput.setText(val);
                renderPromptPresets();
            });
            promptPresetRow.addView(chip);
        }
    }

    private void openProviderKeyPage() {
        String url;
        if (AIConfig.PROVIDER_GEMINI.equals(selectedProvider)) url = "https://aistudio.google.com/apikey";
        else if (AIConfig.PROVIDER_GROQ.equals(selectedProvider)) url = "https://console.groq.com/keys";
        else if (AIConfig.PROVIDER_OPENROUTER.equals(selectedProvider)) url = "https://openrouter.ai/keys";
        else if (AIConfig.PROVIDER_OPENAI.equals(selectedProvider)) url = "https://platform.openai.com/api-keys";
        else if (AIConfig.PROVIDER_CLAUDE.equals(selectedProvider)) url = "https://console.anthropic.com/settings/keys";
        else if (AIConfig.PROVIDER_DEEPSEEK.equals(selectedProvider)) url = "https://platform.deepseek.com/api_keys";
        else url = "https://aistudio.google.com/apikey";
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, Lang.t(this, "Open in browser: ", "Buka di browser: ") + url, Toast.LENGTH_LONG).show();
        }
    }

    private void flushPendingSaves() {
        debounceHandler.removeCallbacksAndMessages(null);
        if (pendingPromptSave != null) {
            Runnable r = pendingPromptSave;
            pendingPromptSave = null;
            r.run();
        }
        if (pendingGithubSave != null) {
            Runnable r = pendingGithubSave;
            pendingGithubSave = null;
            r.run();
        }
        if (pendingScreenSave != null) {
            Runnable r = pendingScreenSave;
            pendingScreenSave = null;
            r.run();
        }
        if (pendingApiKeySave != null) {
            Runnable r = pendingApiKeySave;
            pendingApiKeySave = null;
            r.run();
        }
    }

    @Override
    protected void onDestroy() {
        flushPendingSaves();
        saveExecutor.shutdown();
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
    }
}
