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

public class AgentFragment extends Fragment {
    private final AgentSheetsController sheetsController = new AgentSheetsController(this);
    private final AgentVoiceNoteController voiceNoteController = new AgentVoiceNoteController(this);
    private final AgentTtsController ttsController = new AgentTtsController(this);
    private final AgentAttachmentHelper attachmentHelper = new AgentAttachmentHelper(this);
    View btnOpenDrawer, btnNewChat, skillMentionPopup;
    LinearLayout skillMentionList;
    TextView btnModelPicker, tvWelcomeGreeting, btnSkillTrigger;
    View tabChat, tabSense, welcomeContainer, attachmentBar, aiStatusDot, aiStatusRow, headerDivider;
    View sidebarScrim, chatSidebar, btnSidebarOpenApi, btnSidebarGuide;
    TextView txtAiStatus, txtAttachmentName, btnScrollBottom;
    android.widget.ImageView imgAttachmentThumb;
    AnimatedTermonLogoView welcomeLogo3d;
    boolean autoSpeakReplies = false;
    View btnRemoveAttachment, btnCloseSidebar, btnSidebarManageSkills, btnCreateCustomSkill;
    View vnRecordBar, vnRecordDot, btnVnCancel, btnVnSend;
    TextView tvVnRecordTimer;
    android.media.MediaRecorder vnRecorder = null;
    java.io.File activeVnFile = null;
    long vnStartMs = 0L;
    boolean vnRecording = false;
    android.speech.SpeechRecognizer vnSpeechRecognizer = null;
    final StringBuilder vnTranscriptBuf = new StringBuilder();
    String activeTtsEnginePkg = "";
    TextView btnSidebarNewChat, txtSidebarEmpty, tvSidebarApiStatus, btnSidebarExport, btnSidebarClearAll, btnSidebarIncognito, tvSidebarTokenUsage;
    LinearLayout sidebarProjectRow;
    boolean incognitoMode = false;
    String selectedProjectTag = "Semua";
    volatile boolean userFollowingBottom = true;
    EditText sidebarSearchInput;
    RecyclerView chatList, sidebarSessionList;
    SessionAdapter sidebarAdapter;
    boolean sidebarOpen = false;
    EditText chatInput;
    View btnAiTools;
    TextView chipActiveMode, tvStudioModeLabel, btnExitStudioMode, chipSidebarA11y, chipSidebarNotif;
    View studioModeBanner;
    String activeStudioKey = "";
    View headerCardRef;
    ImageButton btnAttach, btnMic, btnSend;
    com.ilmi.termon.ui.ContextRingView ctxRingView;
    MaterialButton btnScanAllSense, btnRefreshContext, btnRefreshNetwork, btnRefreshAudio, btnStartSensors, btnStopSensors, btnBackFromSense;
    TextView txtContext, txtNetwork, txtAudio, txtSensors;

    ChatAdapter chatAdapter;
    ChatSessionStore sessionStore;
    AISandboxTerminal sandboxTerminal;
    String currentSessionId;
    final Handler mainHandler = new Handler(Looper.getMainLooper());
    static final Interpolator EASE_OUT = new PathInterpolator(0.22f, 1.00f, 0.36f, 1.00f);
    static final Interpolator EASE_EXIT = new PathInterpolator(0.40f, 0.00f, 1.00f, 1.00f);
    ObjectAnimator enhancePulse;
    Runnable refreshModeToggleRunnable;
    boolean btnScrollBottomHiding = false;
    final List<Uri> attachedUris = new ArrayList<>();
    final List<String> attachedNames = new ArrayList<>();
    Uri attachedUri = null;
    String attachedName = null;
    ActivityResultLauncher<String> filePickerLauncher;
    TextView btnModeObrolan, btnModeTugas, btnDepthClean, btnDepthDeep;
    View taskDepthBar;
    View modeSwitchBar, btnTaskProgress;
    final List<String> liveTaskSteps = new ArrayList<>();
    int taskStepCounter = 0;
    ActivityResultLauncher<Intent> voiceLauncher;
    volatile boolean isBusy = false;
    volatile boolean streamCancelled = false;
    final java.util.concurrent.atomic.AtomicLong activeRequestSeq = new java.util.concurrent.atomic.AtomicLong(0L);
    final java.util.List<android.app.Dialog> activeDialogs = new ArrayList<>();
    private android.app.Dialog termuxPromptDialog;
    private boolean termuxPromptDismissedSession = false;
    Runnable activeStreamTick = null;
    int activeStreamingPos = -1;
    String lastUserPrompt = "";
    final List<Uri> lastUserUris = new ArrayList<>();
    final List<String> lastUserNames = new ArrayList<>();
    TextToSpeech tts;
    boolean ttsReady = false;
    int speakingPosition = -1;
    final java.util.concurrent.atomic.AtomicLong ttsSeq = new java.util.concurrent.atomic.AtomicLong(0L);
    final java.util.concurrent.atomic.AtomicReference<java.net.HttpURLConnection> activeWhisperConn = new java.util.concurrent.atomic.AtomicReference<>(null);

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        voiceLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
            if (res.getResultCode() == Activity.RESULT_OK && res.getData() != null && isAdded()) {
                ArrayList<String> matches = res.getData().getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (matches != null && !matches.isEmpty() && chatInput != null) {
                    String spoken = matches.get(0);
                    String cur = chatInput.getText().toString();
                    chatInput.setText(cur.isEmpty() ? spoken : cur + " " + spoken);
                    chatInput.setSelection(chatInput.getText().length());
                }
            }
        });
        filePickerLauncher = registerForActivityResult(new ActivityResultContracts.GetMultipleContents(), uris -> {
            if (uris != null && !uris.isEmpty() && isAdded()) {
                for (Uri u : uris) {
                    if (u != null && !attachedUris.contains(u)) {
                        attachedUris.add(u);
                        attachedNames.add(resolveFileName(u));
                    }
                }
                if (!attachedUris.isEmpty()) {
                    attachedUri = attachedUris.get(0);
                    attachedName = attachedNames.get(0);
                    if (txtAttachmentName != null) {
                        txtAttachmentName.setText(attachedUris.size() == 1
                            ? attachedName
                            : (attachedUris.size() + " file: " + String.join(", ", attachedNames)));
                    }
                    updateAttachmentThumb(attachedUri);
                    if (attachmentBar != null) attachmentBar.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_agent, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            int bottom = Math.max(sys.bottom, ime.bottom);
            v.setPadding(sys.left, sys.top, sys.right, bottom);
            if (ime.bottom > 0 && chatList != null && chatAdapter != null && chatAdapter.getItemCount() > 0) {
                chatList.post(() -> chatList.scrollToPosition(chatAdapter.getItemCount() - 1));
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(view);

        headerCardRef = view.findViewById(R.id.card_agent_header);
        btnOpenDrawer = view.findViewById(R.id.btnOpenDrawer);
        btnModelPicker = view.findViewById(R.id.btnModelPicker);
        btnAiTools = view.findViewById(R.id.btnAiTools);
        chipActiveMode = view.findViewById(R.id.chipActiveMode);
        studioModeBanner = view.findViewById(R.id.studioModeBanner);
        tvStudioModeLabel = view.findViewById(R.id.tvStudioModeLabel);
        btnExitStudioMode = view.findViewById(R.id.btnExitStudioMode);
        chipSidebarA11y = view.findViewById(R.id.chipSidebarA11y);
        chipSidebarNotif = view.findViewById(R.id.chipSidebarNotif);
        modeSwitchBar = view.findViewById(R.id.modeSwitchBar);
        btnModeObrolan = view.findViewById(R.id.btnModeObrolan);
        btnModeTugas = view.findViewById(R.id.btnModeTugas);
        taskDepthBar = view.findViewById(R.id.taskDepthBar);
        btnDepthClean = view.findViewById(R.id.btnDepthClean);
        btnDepthDeep = view.findViewById(R.id.btnDepthDeep);
        btnTaskProgress = view.findViewById(R.id.btnTaskProgress);
        if (btnTaskProgress != null) {
            AnimationHelper.attachPressScale(btnTaskProgress);
            btnTaskProgress.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                showTaskProgressSheet();
            });
        }
        AgentBrain.INCOGNITO_MODE = incognitoMode;
        AgentBrain.ACTIVE_STUDIO_MODE = activeStudioKey;
        Runnable refreshModeToggle = () -> {
            Context c = getContext();
            if (c == null) return;
            boolean isTask = AgentBrain.TASK_MODE;
            boolean isDeep = AgentBrain.DEEP_MODE;
            styleQuietSegment(btnModeObrolan, c, !isTask);
            styleQuietSegment(btnModeTugas, c, isTask);
            if (taskDepthBar != null) {
                boolean hasChatMsgs = chatAdapter != null && chatAdapter.getItemCount() > 0;
                int targetVis = (isTask && !hasChatMsgs) ? View.VISIBLE : View.GONE;
                if (taskDepthBar.getVisibility() != targetVis) {
                    if (modeSwitchBar instanceof ViewGroup && modeSwitchBar.isLaidOut() && AnimationHelper.animationsEnabled()) {
                        AutoTransition tr = new AutoTransition();
                        tr.setDuration(180);
                        tr.setInterpolator(AnimationHelper.EASE_OUT);
                        TransitionManager.beginDelayedTransition((ViewGroup) modeSwitchBar, tr);
                    }
                    taskDepthBar.setVisibility(targetVis);
                }
            }
            styleQuietSegment(btnDepthClean, c, !isDeep);
            styleQuietSegment(btnDepthDeep, c, isDeep);
            if (chatInput != null && (activeStudioKey == null || activeStudioKey.isEmpty())) {
                chatInput.setHint(isTask
                    ? (isDeep ? Lang.t(getContext(), "Deep Mode active: inspect APK, binary, web, system...", "Mode Deep aktif: inspeksi APK, binary, web, sistem...") : Lang.t(getContext(), "Describe project task (Study -> Build -> Check)...", "Jelaskan tugas proyek (Study -> Build -> Check)..."))
                    : Lang.t(getContext(), "Write a message or phone command...", "Tulis pesan atau perintah HP..."));
            }
        };
        refreshModeToggleRunnable = refreshModeToggle;
        refreshModeToggle.run();
        if (btnDepthClean != null) {
            AnimationHelper.attachPressScale(btnDepthClean);
            btnDepthClean.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                AgentBrain.DEEP_MODE = false;
                refreshModeToggle.run();
                AnimationHelper.popView(btnDepthClean);
            });
        }
        if (btnDepthDeep != null) {
            AnimationHelper.attachPressScale(btnDepthDeep);
            btnDepthDeep.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                AgentBrain.DEEP_MODE = true;
                refreshModeToggle.run();
                AnimationHelper.popView(btnDepthDeep);
                maybePromptTermuxForDeepMode();
            });
        }
        if (btnModeObrolan != null) {
            AnimationHelper.attachPressScale(btnModeObrolan);
            btnModeObrolan.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                AgentBrain.TASK_MODE = false;
                refreshModeToggle.run();
            });
        }
        if (btnModeTugas != null) {
            AnimationHelper.attachPressScale(btnModeTugas);
            btnModeTugas.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                AgentBrain.TASK_MODE = true;
                refreshModeToggle.run();
            });
        }
        if (btnExitStudioMode != null) {
            AnimationHelper.attachPressScale(btnExitStudioMode);
            btnExitStudioMode.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                exitStudioMode();
            });
        }
        if (chipSidebarA11y != null) {
            AnimationHelper.attachPressScale(chipSidebarA11y);
            chipSidebarA11y.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (getContext() != null) com.ilmi.termon.service.TermonAccessibilityService.openAccessibilitySettings(getContext());
            });
        }
        if (chipSidebarNotif != null) {
            AnimationHelper.attachPressScale(chipSidebarNotif);
            chipSidebarNotif.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (getContext() != null) com.ilmi.termon.service.TermonNotificationListener.openNotificationSettings(getContext());
            });
        }
        setupQuickFeatureChips();
        btnNewChat = view.findViewById(R.id.btnNewChat);

        tabChat = view.findViewById(R.id.tabChat);
        tabSense = view.findViewById(R.id.tabSense);
        welcomeContainer = view.findViewById(R.id.welcomeContainer);
        welcomeLogo3d = view.findViewById(R.id.welcomeLogo3d);
        imgAttachmentThumb = view.findViewById(R.id.imgAttachmentThumb);
        if (getContext() != null) {
            autoSpeakReplies = getContext().getSharedPreferences("termon_ai_ui", Context.MODE_PRIVATE).getBoolean("auto_tts", false);
        }
        if (welcomeLogo3d != null) {
            welcomeLogo3d.post(() -> welcomeLogo3d.startLogoAnimation(1150L));
        }

        bindStudioTopicCard(view.findViewById(R.id.cardPromptDebug), "DEBUG", Lang.t(getContext(), "Debug Lab", "Lab Debug"), Lang.t(getContext(), "Paste an error or code to inspect...", "Tempel error atau kode yang ingin diperiksa..."), R.color.card2, R.color.orange);
        bindStudioTopicCard(view.findViewById(R.id.cardPromptGithub), "RESEARCH", Lang.t(getContext(), "GitHub Research", "Riset GitHub"), Lang.t(getContext(), "Search starred GitHub repos, datasets, or news...", "Cari repo GitHub berbintang, dataset, atau berita..."), R.color.card2, R.color.positive);
        bindStudioTopicCard(view.findViewById(R.id.cardPromptUi), "WEB_STUDIO", Lang.t(getContext(), "Web & UI Studio", "Studio Web & UI"), Lang.t(getContext(), "Describe a website, landing page, or UI component to build...", "Jelaskan web, landing page, atau komponen UI yang ingin dibuat..."), R.color.card2, R.color.blue);
        bindStudioTopicCard(view.findViewById(R.id.cardPromptThermal), "DEVICE", Lang.t(getContext(), "Phone Control", "Kontrol HP"), Lang.t(getContext(), "Ask AI to open apps, send chats, or check device status...", "Perintahkan AI buka aplikasi, kirim chat, atau cek perangkat..."), R.color.card2, R.color.red);
        View btnEnhance = view.findViewById(R.id.btnEnhancePrompt);
        if (btnEnhance != null) {
            AnimationHelper.attachPressScale(btnEnhance);
            btnEnhance.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (chatInput == null || isBusy) return;
                String raw = chatInput.getText() != null ? chatInput.getText().toString().trim() : "";
                if (raw.isEmpty()) {
                    Toast.makeText(getContext(), Lang.t(getContext(), "Write a short prompt idea first", "Tulis dulu ide prompt singkatmu"), Toast.LENGTH_SHORT).show();
                    return;
                }
                btnEnhance.setEnabled(false);
                btnEnhance.animate().cancel();
                if (enhancePulse != null) {
                    enhancePulse.cancel();
                    enhancePulse = null;
                }
                if (AnimationHelper.animationsEnabled()) {
                    enhancePulse = ObjectAnimator.ofFloat(btnEnhance, "alpha", 1f, 0.38f);
                    enhancePulse.setDuration(520L);
                    enhancePulse.setRepeatMode(ValueAnimator.REVERSE);
                    enhancePulse.setRepeatCount(ValueAnimator.INFINITE);
                    enhancePulse.start();
                } else {
                    btnEnhance.setAlpha(0.5f);
                }
                Context ctx = getContext();
                new Thread(() -> {
                    String aiOut = "";
                    try {
                        if (ctx != null) {
                            AIConfig.load(ctx);
                            com.ilmi.termon.ai.WorkerAI w = new com.ilmi.termon.ai.WorkerAI(ctx);
                            String sys = AgentBrain.TASK_MODE
                                ? "Rapikan ide pengguna menjadi 1 prompt tugas singkat, padat, dan jelas (maks 3 kalimat). WAJIB arahkan untuk langsung mengedit file di sandbox tanpa komentar kode dan membungkus hasil ke file/.zip. DILARANG menulis 'berikan kode lengkap di chat' atau 'diberi komentar'. Langsung tulis teks promptnya saja."
                                : "Rapikan ide pengguna menjadi 1 prompt singkat dan jelas sesuai maksud aslinya (maks 2 kalimat). DILARANG menambah instruksi 'berikan kode lengkap' atau 'beri komentar'. Langsung tulis teks promptnya saja.";
                            aiOut = w.complete(sys + "\nIde pengguna: " + raw, 220);
                        }
                    } catch (Throwable ignored) {}
                    String finalOut = (aiOut != null && !aiOut.trim().isEmpty() && !aiOut.startsWith("Gagal") && !aiOut.startsWith("API Key"))
                        ? aiOut.trim()
                        : enhancePromptQuick(raw);
                    mainHandler.post(() -> {
                        if (!isAdded()) return;
                        btnEnhance.setEnabled(true);
                        if (enhancePulse != null) {
                            enhancePulse.cancel();
                            enhancePulse = null;
                        }
                        btnEnhance.animate().cancel();
                        btnEnhance.animate().alpha(1f).rotation(0f).setDuration(160L).setInterpolator(EASE_OUT).start();
                        if (chatInput != null) {
                            chatInput.setText(finalOut);
                            chatInput.setSelection(finalOut.length());
                        }
                    });
                }).start();
            });
        }
        tvWelcomeGreeting = view.findViewById(R.id.tvWelcomeGreeting);
        skillMentionPopup = view.findViewById(R.id.skillMentionPopup);
        skillMentionList = view.findViewById(R.id.skillMentionList);
        btnSkillTrigger = view.findViewById(R.id.btnSkillTrigger);
        btnCreateCustomSkill = view.findViewById(R.id.btnCreateCustomSkill);
        btnSidebarManageSkills = view.findViewById(R.id.btnSidebarManageSkills);
        if (btnCreateCustomSkill != null) {
            btnCreateCustomSkill.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (skillMentionPopup != null) skillMentionPopup.setVisibility(View.GONE);
                showCustomSkillManagerSheet();
            });
        }
        if (btnSidebarManageSkills != null) {
            AnimationHelper.attachPressScale(btnSidebarManageSkills);
            btnSidebarManageSkills.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                closeSidebar();
                showCustomSkillManagerSheet();
            });
        }
        updateTimeGreeting();
        attachmentBar = view.findViewById(R.id.attachmentBar);
        aiStatusDot = view.findViewById(R.id.aiStatusDot);
        aiStatusRow = view.findViewById(R.id.aiStatusRow);
        headerDivider = view.findViewById(R.id.headerDivider);
        txtAiStatus = view.findViewById(R.id.txtAiStatus);
        sidebarScrim = view.findViewById(R.id.sidebarScrim);
        chatSidebar = view.findViewById(R.id.chatSidebar);
        btnCloseSidebar = view.findViewById(R.id.btnCloseSidebar);
        btnSidebarNewChat = view.findViewById(R.id.btnSidebarNewChat);
        sidebarSearchInput = view.findViewById(R.id.sidebarSearchInput);
        sidebarSessionList = view.findViewById(R.id.sidebarSessionList);
        txtSidebarEmpty = view.findViewById(R.id.txtSidebarEmpty);
        btnSidebarOpenApi = view.findViewById(R.id.btnSidebarOpenApi);
        tvSidebarApiStatus = view.findViewById(R.id.tvSidebarApiStatus);
        btnSidebarGuide = view.findViewById(R.id.btnSidebarGuide);
        btnSidebarExport = view.findViewById(R.id.btnSidebarExport);
        btnSidebarClearAll = view.findViewById(R.id.btnSidebarClearAll);
        btnSidebarIncognito = view.findViewById(R.id.btnSidebarIncognito);
        tvSidebarTokenUsage = view.findViewById(R.id.tvSidebarTokenUsage);
        sidebarProjectRow = view.findViewById(R.id.sidebarProjectRow);
        txtAttachmentName = view.findViewById(R.id.txtAttachmentName);
        btnRemoveAttachment = view.findViewById(R.id.btnRemoveAttachment);
        btnScrollBottom = view.findViewById(R.id.btnScrollBottom);

        chatList = view.findViewById(R.id.chatList);
        chatInput = view.findViewById(R.id.chatInput);
        setupSkillMentionTrigger();
        btnAttach = view.findViewById(R.id.btnAttach);
        ctxRingView = view.findViewById(R.id.ctxRingView);
        if (ctxRingView != null) {
            AnimationHelper.attachPressScale(ctxRingView);
            ctxRingView.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (sheetsController != null) sheetsController.showContextWindowSheet();
            });
            refreshContextRing();
        }
        btnMic = view.findViewById(R.id.btnMic);
        vnRecordBar = view.findViewById(R.id.vnRecordBar);
        vnRecordDot = view.findViewById(R.id.vnRecordDot);
        tvVnRecordTimer = view.findViewById(R.id.tvVnRecordTimer);
        btnVnCancel = view.findViewById(R.id.btnVnCancel);
        btnVnSend = view.findViewById(R.id.btnVnSend);
        btnSend = view.findViewById(R.id.btnSend);

        btnScanAllSense = view.findViewById(R.id.btnScanAllSense);
        btnRefreshContext = view.findViewById(R.id.btnRefreshContext);
        btnRefreshNetwork = view.findViewById(R.id.btnRefreshNetwork);
        btnRefreshAudio = view.findViewById(R.id.btnRefreshAudio);
        btnStartSensors = view.findViewById(R.id.btnStartSensors);
        btnStopSensors = view.findViewById(R.id.btnStopSensors);
        btnBackFromSense = view.findViewById(R.id.btnBackFromSense);

        txtContext = view.findViewById(R.id.txtContext);
        txtNetwork = view.findViewById(R.id.txtNetwork);
        txtAudio = view.findViewById(R.id.txtAudio);
        txtSensors = view.findViewById(R.id.txtSensors);

        if (getContext() != null) {
            AIConfig.load(getContext());
            sessionStore = new ChatSessionStore(getContext());
            sandboxTerminal = AgentBrain.getSandbox(getContext());
        }

        AnimationHelper.attachPressScale(btnSend);
        AnimationHelper.attachPressScale(btnAttach);
        AnimationHelper.attachPressScale(btnNewChat);
        AnimationHelper.attachPressScale(btnModelPicker);
        AnimationHelper.attachPressScale(btnOpenDrawer);

        if (view instanceof ViewGroup) {
            AnimationHelper.welcomePage((ViewGroup) view);
        }
        setupHeader();
        setupSidebar();
        setupChat();
        setupSense();
        refreshModelPill();
        refreshSidebarApiBadge();
        setAiStatus("Siap", false);
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (sidebarOpen) {
                    closeSidebar();
                } else {
                    setEnabled(false);
                    requireActivity().getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            }
        });
    }

    android.app.Dialog activeSentinelDialog;

    final com.ilmi.termon.agent.SentinelPolicy.ConfirmationHandler sentinelHandler = new com.ilmi.termon.agent.SentinelPolicy.ConfirmationHandler() {
        @Override
        public boolean isUiActive() {
            return isAdded() && getActivity() != null && !getActivity().isFinishing() && !getActivity().isDestroyed();
        }

        @Override
        public void requestConfirmation(com.ilmi.termon.agent.SentinelPolicy.Tier tier, String commandName, String summary, com.ilmi.termon.agent.SentinelPolicy.ConfirmationCallback callback) {
            Context c = getContext();
            if (c == null || !isUiActive()) {
                callback.onResult(false);
                return;
            }
            float d = c.getResources().getDisplayMetrics().density;
            boolean sensitive = tier == com.ilmi.termon.agent.SentinelPolicy.Tier.TIER3_SENSITIVE
                || tier == com.ilmi.termon.agent.SentinelPolicy.Tier.BLOCKED;
            int badgeCol = sensitive ? 0xFFF43F5E : 0xFFF59E0B;
            int badgeBgCol = sensitive ? 0x1FF43F5E : 0x1FF59E0B;
            String badgeLabel = sensitive ? "SENSITIF" : "HATI-HATI";

            final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean(false);
            final android.app.Dialog dlg = new android.app.Dialog(c);
            dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            dlg.setCancelable(false);
            dlg.setCanceledOnTouchOutside(false);

            LinearLayout root = new LinearLayout(c);
            root.setOrientation(LinearLayout.VERTICAL);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(20f * d);
            bg.setColor(ContextCompat.getColor(c, R.color.card));
            bg.setStroke(Math.round(1 * d), ContextCompat.getColor(c, R.color.stroke));
            root.setBackground(bg);
            root.setPadding(Math.round(20 * d), Math.round(18 * d), Math.round(20 * d), Math.round(16 * d));

            LinearLayout topRow = new LinearLayout(c);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(android.view.Gravity.CENTER_VERTICAL);

            TextView badge = new TextView(c);
            badge.setText(badgeLabel);
            badge.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9.5f);
            badge.setTypeface(null, android.graphics.Typeface.BOLD);
            badge.setLetterSpacing(0.08f);
            badge.setTextColor(badgeCol);
            android.graphics.drawable.GradientDrawable bBg = new android.graphics.drawable.GradientDrawable();
            bBg.setCornerRadius(6f * d);
            bBg.setColor(badgeBgCol);
            badge.setBackground(bBg);
            badge.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
            topRow.addView(badge);

            TextView cmdPill = new TextView(c);
            cmdPill.setText(commandName != null ? commandName : "action");
            cmdPill.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
            cmdPill.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
            cmdPill.setTextColor(ContextCompat.getColor(c, R.color.text_secondary));
            android.graphics.drawable.GradientDrawable pBg = new android.graphics.drawable.GradientDrawable();
            pBg.setCornerRadius(6f * d);
            pBg.setColor(ContextCompat.getColor(c, R.color.card2));
            cmdPill.setBackground(pBg);
            cmdPill.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pillLp.leftMargin = Math.round(8 * d);
            cmdPill.setLayoutParams(pillLp);
            topRow.addView(cmdPill);
            root.addView(topRow);

            TextView title = new TextView(c);
            title.setText(c.getString(R.string.sentinel_confirm_title));
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setTextColor(ContextCompat.getColor(c, R.color.text));
            title.setPadding(0, Math.round(12 * d), 0, Math.round(6 * d));
            root.addView(title);

            TextView msg = new TextView(c);
            msg.setText(summary != null ? summary : "");
            msg.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            msg.setLineSpacing(0f, 1.32f);
            msg.setTextColor(ContextCompat.getColor(c, R.color.text_secondary));
            android.graphics.drawable.GradientDrawable mBg = new android.graphics.drawable.GradientDrawable();
            mBg.setCornerRadius(12f * d);
            mBg.setColor(ContextCompat.getColor(c, R.color.bg));
            mBg.setStroke(Math.round(1 * d), ContextCompat.getColor(c, R.color.stroke));
            msg.setBackground(mBg);
            msg.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
            LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            msgLp.bottomMargin = Math.round(16 * d);
            msg.setLayoutParams(msgLp);
            root.addView(msg);

            LinearLayout actions = new LinearLayout(c);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);

            TextView denyBtn = new TextView(c);
            denyBtn.setText(c.getString(R.string.sentinel_deny));
            denyBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
            denyBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            denyBtn.setTextColor(ContextCompat.getColor(c, R.color.text_secondary));
            android.graphics.drawable.GradientDrawable denyBg = new android.graphics.drawable.GradientDrawable();
            denyBg.setCornerRadius(12f * d);
            denyBg.setColor(ContextCompat.getColor(c, R.color.card2));
            denyBtn.setBackground(denyBg);
            denyBtn.setPadding(Math.round(16 * d), Math.round(9 * d), Math.round(16 * d), Math.round(9 * d));
            denyBtn.setOnClickListener(v -> {
                if (answered.compareAndSet(false, true)) callback.onResult(false);
                dlg.dismiss();
            });
            LinearLayout.LayoutParams denyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            denyLp.rightMargin = Math.round(8 * d);
            denyBtn.setLayoutParams(denyLp);
            actions.addView(denyBtn);

            TextView allowBtn = new TextView(c);
            allowBtn.setText(c.getString(R.string.sentinel_approve));
            allowBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
            allowBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            allowBtn.setTextColor(sensitive ? 0xFFFFFFFF : ContextCompat.getColor(c, R.color.on_accent));
            android.graphics.drawable.GradientDrawable allowBg = new android.graphics.drawable.GradientDrawable();
            allowBg.setCornerRadius(12f * d);
            allowBg.setColor(sensitive ? 0xFFF43F5E : ContextCompat.getColor(c, R.color.accent));
            allowBtn.setBackground(allowBg);
            allowBtn.setPadding(Math.round(16 * d), Math.round(9 * d), Math.round(16 * d), Math.round(9 * d));
            allowBtn.setOnClickListener(v -> {
                if (answered.compareAndSet(false, true)) callback.onResult(true);
                dlg.dismiss();
            });
            actions.addView(allowBtn);

            root.addView(actions);
            dlg.setOnDismissListener(dv -> {
                if (activeSentinelDialog == dv) activeSentinelDialog = null;
                if (answered.compareAndSet(false, true)) callback.onResult(false);
            });
            dlg.setContentView(root);
            if (dlg.getWindow() != null) {
                dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                int dlgW = Math.round(c.getResources().getDisplayMetrics().widthPixels * 0.86f);
                dlg.getWindow().setLayout(dlgW, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            activeSentinelDialog = dlg;
            dlg.show();
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        com.ilmi.termon.agent.SentinelPolicy.setConfirmationHandler(sentinelHandler);
        if (getContext() != null) AIConfig.load(getContext());
        refreshModelPill();
        reloadSidebarSessions();
    }

    void refreshModelPill() {
        if (btnModelPicker != null) {
            String prefix = incognitoMode ? "Incognito · " : "";
            btnModelPicker.setText(prefix + AIConfig.getActiveModelLabel());
        }
        refreshFeatureChipBar();
    }

    void setupQuickFeatureChips() {
        if (btnAiTools != null) {
            AnimationHelper.attachPressScale(btnAiTools);
            btnAiTools.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                showAiToolsSheet();
            });
        }
        if (chipActiveMode != null) {
            AnimationHelper.attachPressScale(chipActiveMode);
            chipActiveMode.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                showAiToolsSheet();
            });
        }
        refreshFeatureChipBar();
    }

    void showAiToolsSheet() { sheetsController.showAiToolsSheet(); }
    void refreshFeatureChipBar() {
        Context ctx = getContext();
        if (ctx == null || chipActiveMode == null) return;
        boolean supportsThink = AIConfig.modelSupportsThinking(AIConfig.USER_MODEL);
        List<String> parts = new ArrayList<>();
        if (AIConfig.IMAGE_GEN_MODE) {
            parts.add(Lang.t(getContext(), "Image", "Gambar"));
        }
        if (AIConfig.STYLE_TEMPERATURE < 0.4f) {
            parts.add(Lang.t(getContext(), "Precise", "Presisi"));
        } else if (AIConfig.STYLE_TEMPERATURE > 0.85f) {
            parts.add(Lang.t(getContext(), "Creative", "Kreatif"));
        }
        if (supportsThink) {
            if ("high".equals(AIConfig.THINKING_LEVEL)) {
                parts.add(Lang.t(getContext(), "Deep", "Mendalam"));
            } else if ("low".equals(AIConfig.THINKING_LEVEL)) {
                parts.add(Lang.t(getContext(), "Brief", "Ringkas"));
            } else if ("off".equals(AIConfig.THINKING_LEVEL)) {
                parts.add(Lang.t(getContext(), "Fast", "Cepat"));
            }
        }
        if (incognitoMode) {
            parts.add("Incognito");
        } else if (!AIConfig.CORTEX_ENABLED) {
            parts.add("Cortex Off");
        }
        if (parts.isEmpty()) {
            chipActiveMode.setVisibility(View.GONE);
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) sb.append(" · ");
                sb.append(parts.get(i));
            }
            chipActiveMode.setText(sb.toString());
            chipActiveMode.setVisibility(View.VISIBLE);
        }
    }

    void setAiStatus(String label, boolean busy) {
        if (txtAiStatus != null) txtAiStatus.setText(label);
        if (aiStatusRow != null) {
            aiStatusRow.setVisibility(View.GONE);
        }
    }

    void setupHeader() {
        btnOpenDrawer.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            openSidebar();
        });
        btnModelPicker.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            showModelPickerSheet();
        });
        btnNewChat.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            stopTtsPlayback();
            startNewSession();
            tabSense.setVisibility(View.GONE);
            tabChat.setVisibility(View.VISIBLE);
        });
        boolean openSenseMode = getActivity() != null && getActivity().getIntent() != null
            && getActivity().getIntent().getBooleanExtra("open_sense", false);
        if (openSenseMode) {
            View hdr = getView() != null ? getView().findViewById(R.id.card_agent_header) : null;
            if (hdr != null) hdr.setVisibility(View.GONE);
            if (headerDivider != null) headerDivider.setVisibility(View.GONE);
            tabChat.setVisibility(View.GONE);
            tabSense.setVisibility(View.VISIBLE);
        }
        if (btnBackFromSense != null) {
            btnBackFromSense.setOnClickListener(v -> {
                if (openSenseMode && getActivity() != null) {
                    getActivity().finish();
                } else {
                    tabSense.setVisibility(View.GONE);
                    tabChat.setVisibility(View.VISIBLE);
                }
            });
        }
    }

    void hideSoftKeyboard() {
        Context ctx = getContext();
        if (ctx == null || chatInput == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(chatInput.getWindowToken(), 0);
        } catch (Exception ignored) {}
    }

    void showModelPickerSheet() { sheetsController.showModelPickerSheet(); }
    void setupSidebar() {
        Context ctx = getContext();
        if (ctx == null || chatSidebar == null || sidebarSessionList == null) return;
        sidebarAdapter = new SessionAdapter();
        sidebarSessionList.setLayoutManager(new LinearLayoutManager(ctx));
        sidebarSessionList.setAdapter(sidebarAdapter);

        sidebarAdapter.setOnSessionClickListener(s -> {
            closeSidebar();
            openSession(s);
        });
        sidebarAdapter.setOnSessionLongClickListener(s -> {
            com.ilmi.termon.ui.BottomSheetHelper.showInputWithValue(
                ctx,
                Lang.t(ctx, "Rename Chat", "Ganti Judul Obrolan"),
                Lang.t(ctx, "Give it a new name so it is easier to find later.", "Kasih nama baru biar lebih gampang dicari nanti."),
                Lang.t(ctx, "Chat title", "Judul obrolan"),
                s.title != null ? s.title : "",
                Lang.t(ctx, "Save", "Simpan"),
                newTitle -> {
                    sessionStore.renameSession(s.id, newTitle);
                    reloadSidebarSessions();
                }
            );
        });
        sidebarAdapter.setOnSessionDeleteListener(s -> {
            sessionStore.deleteSession(s.id);
            if (getContext() != null) {
                final Context delAppCtx = getContext().getApplicationContext();
                final String delSessionId = s.id;
                Thread delSandboxThread = new Thread(() -> {
                    try {
                        com.ilmi.termon.agent.AISandboxTerminal.deleteSessionSandbox(delAppCtx, delSessionId);
                    } catch (Throwable ignored) {}
                }, "termon-del-sandbox");
                delSandboxThread.setDaemon(true);
                delSandboxThread.start();
                android.content.SharedPreferences sp = delAppCtx.getSharedPreferences("termon_task_sessions", Context.MODE_PRIVATE);
                java.util.Set<String> cur = sp.getStringSet("ids", null);
                if (cur != null && cur.contains(s.id)) {
                    java.util.Set<String> next = new java.util.HashSet<>(cur);
                    next.remove(s.id);
                    sp.edit().putStringSet("ids", next).apply();
                }
            }
            if (s.id.equals(currentSessionId)) startNewSession();
            reloadSidebarSessions();
        });

        if (sidebarSearchInput != null) {
            sidebarSearchInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) { reloadSidebarSessions(); }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        if (sidebarScrim != null) {
            sidebarScrim.setOnClickListener(v -> closeSidebar());
        }
        if (btnCloseSidebar != null) {
            AnimationHelper.attachPressScale(btnCloseSidebar);
            btnCloseSidebar.setOnClickListener(v -> closeSidebar());
        }
        if (btnSidebarNewChat != null) {
            AnimationHelper.attachPressScale(btnSidebarNewChat);
            btnSidebarNewChat.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                closeSidebar();
                stopTtsPlayback();
                startNewSession();
                tabSense.setVisibility(View.GONE);
                tabChat.setVisibility(View.VISIBLE);
            });
        }
        if (btnSidebarOpenApi != null) {
            AnimationHelper.attachPressScale(btnSidebarOpenApi);
            btnSidebarOpenApi.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                closeSidebar();
                startActivity(new Intent(ctx, AISettingsActivity.class));
            });
        }
        if (btnSidebarGuide != null) {
            AnimationHelper.attachPressScale(btnSidebarGuide);
            btnSidebarGuide.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                closeSidebar();
                showInteractiveChatGuide(ctx.getApplicationContext().getSharedPreferences("termon_guides", Context.MODE_PRIVATE));
            });
        }
        if (btnSidebarExport != null) {
            AnimationHelper.attachPressScale(btnSidebarExport);
            btnSidebarExport.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                closeSidebar();
                String exp = sessionStore != null ? sessionStore.exportSessionText(currentSessionId) : "";
                if (exp.isEmpty()) Toast.makeText(ctx, Lang.t(ctx, "No chat messages to export yet", "Belum ada isi obrolan untuk diekspor"), Toast.LENGTH_SHORT).show();
                else {
                    Intent sh = new Intent(Intent.ACTION_SEND);
                    sh.setType("text/plain");
                    if (exp.length() > 200_000) {
                        Uri fileUri = null;
                        try {
                            File shareDir = new File(requireContext().getCacheDir(), "share");
                            if (!shareDir.exists()) shareDir.mkdirs();
                            File[] prevExports = shareDir.listFiles();
                            if (prevExports != null) {
                                for (File prev : prevExports) {
                                    if (prev != null && prev.isFile()) {
                                        String prevName = prev.getName();
                                        if (prevName.startsWith("termon_chat_export_") && prevName.endsWith(".txt")) {
                                            prev.delete();
                                        }
                                    }
                                }
                            }
                            File tmpFile = File.createTempFile("termon_chat_export_", ".txt", shareDir);
                            try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
                                fos.write(exp.getBytes(StandardCharsets.UTF_8));
                            }
                            fileUri = FileProvider.getUriForFile(requireContext(), requireContext().getPackageName() + ".provider", tmpFile);
                        } catch (Exception ignored) {
                            fileUri = null;
                        }
                        if (fileUri != null) {
                            sh.putExtra(Intent.EXTRA_STREAM, fileUri);
                            sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } else {
                            sh.putExtra(Intent.EXTRA_TEXT, exp.substring(0, 200_000));
                        }
                    } else {
                        sh.putExtra(Intent.EXTRA_TEXT, exp);
                    }
                    try {
                        startActivity(Intent.createChooser(sh, Lang.t(ctx, "Export Termon Chat", "Ekspor Obrolan Termon")));
                    } catch (Exception e) {
                        Toast.makeText(ctx, Lang.t(ctx, "Unable to export chat", "Tidak dapat mengekspor obrolan"), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
        if (btnSidebarIncognito != null) {
            AnimationHelper.attachPressScale(btnSidebarIncognito);
            btnSidebarIncognito.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                incognitoMode = !incognitoMode;
                AgentBrain.INCOGNITO_MODE = incognitoMode;
                btnSidebarIncognito.setText(incognitoMode ? "Incognito · ON" : "Incognito");
                btnSidebarIncognito.setBackgroundResource(incognitoMode ? R.drawable.sidebar_btn_primary_bg : R.drawable.sidebar_btn_subtle_bg);
                btnSidebarIncognito.setTextColor(ContextCompat.getColor(ctx, incognitoMode ? R.color.bg : R.color.text_secondary));
                refreshModelPill();
                refreshFeatureChipBar();
                Toast.makeText(ctx, incognitoMode ? Lang.t(ctx, "Incognito Mode active (chats & memory not saved)", "Mode Incognito aktif (obrolan & memori tidak disimpan)") : Lang.t(ctx, "Incognito Mode off", "Mode Incognito mati"), Toast.LENGTH_SHORT).show();
            });
        }
        renderSidebarProjectTags();
        if (btnSidebarClearAll != null) {
            AnimationHelper.attachPressScale(btnSidebarClearAll);
            btnSidebarClearAll.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                com.ilmi.termon.ui.BottomSheetHelper.showConfirm(
                    ctx,
                    Lang.t(ctx, "Delete All History?", "Hapus Semua Riwayat?"),
                    Lang.t(ctx, "All chat sessions will be permanently deleted from this device.", "Semua sesi obrolan bakal dihapus permanen dari perangkat ini."),
                    Lang.t(ctx, "Delete All", "Hapus Semua"),
                    true,
                    () -> {
                        if (sessionStore != null) sessionStore.clearAll();
                        final Context clearAppCtx = ctx.getApplicationContext();
                        Thread clearSandboxesThread = new Thread(() -> {
                            try {
                                com.ilmi.termon.agent.AISandboxTerminal.clearAllSessionSandboxes(clearAppCtx);
                            } catch (Throwable ignored) {}
                        }, "termon-clear-sandboxes");
                        clearSandboxesThread.setDaemon(true);
                        clearSandboxesThread.start();
                        clearAppCtx.getSharedPreferences("termon_task_sessions", Context.MODE_PRIVATE).edit().clear().apply();
                        stopTtsPlayback();
                        if (chatAdapter != null) chatAdapter.stopVoiceNotePlayback();
                        startNewSession();
                        reloadSidebarSessions();
                    }
                );
            });
        }
    }

    void renderSidebarProjectTags() {
        Context ctx = getContext();
        if (ctx == null || sidebarProjectRow == null) return;
        sidebarProjectRow.setVisibility(View.VISIBLE);
        sidebarProjectRow.removeAllViews();
        if (!"Obrolan".equals(selectedProjectTag) && !"Tugas".equals(selectedProjectTag)) selectedProjectTag = "Obrolan";
        String[] tags = {"Obrolan", "Tugas"};
        float d = getResources().getDisplayMetrics().density;
        for (String tag : tags) {
            boolean sel = tag.equals(selectedProjectTag);
            TextView chip = new TextView(ctx);
            chip.setText("Tugas".equals(tag) ? Lang.t(ctx, "Tasks", "Tugas") : Lang.t(ctx, "Chats", "Obrolan"));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            chip.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            chip.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
            chip.setBackgroundResource(sel ? R.drawable.active_pill_bg : R.drawable.input_field_bg);
            chip.setTextColor(ContextCompat.getColor(ctx, sel ? R.color.bg : R.color.text_secondary));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(Math.round(6 * d));
            chip.setLayoutParams(lp);
            AnimationHelper.attachPressScale(chip);
            chip.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                selectedProjectTag = tag;
                renderSidebarProjectTags();
                reloadSidebarSessions();
            });
            sidebarProjectRow.addView(chip);
        }
    }

    void markSessionAsTask(String sessionId) {
        Context ctx = getContext();
        if (ctx == null || sessionId == null || sessionId.isEmpty()) return;
        android.content.SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("termon_task_sessions", Context.MODE_PRIVATE);
        java.util.Set<String> cur = new java.util.HashSet<>(sp.getStringSet("ids", new java.util.HashSet<>()));
        cur.add(sessionId);
        sp.edit().putStringSet("ids", cur).apply();
    }

    boolean isStoredTaskSession(String sessionId) {
        Context ctx = getContext();
        if (ctx == null || sessionId == null || sessionId.isEmpty()) return false;
        android.content.SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("termon_task_sessions", Context.MODE_PRIVATE);
        java.util.Set<String> cur = sp.getStringSet("ids", null);
        return cur != null && cur.contains(sessionId);
    }

    boolean matchesProjectTag(ChatSessionStore.Session s, String tag) {
        boolean isTaskSession = isStoredTaskSession(s.id);
        if (!isTaskSession) {
            String t = s.title != null ? s.title.toLowerCase() : "";
            isTaskSession = t.contains("[tugas]") || t.contains(".zip") || t.contains(".js") || t.contains(".py")
                || t.contains(".java") || t.contains(".html");
        }
        if ("Tugas".equals(tag)) return isTaskSession;
        return !isTaskSession;
    }

    void reloadSidebarSessions() {
        if (tvSidebarTokenUsage != null && getContext() != null) {
            String rawTok = TokenUsageTracker.getCompactSummary(getContext());
            int dotRp = rawTok != null ? rawTok.indexOf("·") : -1;
            tvSidebarTokenUsage.setText(dotRp > 0 ? rawTok.substring(0, dotRp).trim() : (rawTok != null ? rawTok : "0 tok"));
        }
        if (sessionStore == null || sidebarAdapter == null) {
            refreshSidebarApiBadge(0);
            return;
        }
        String q = sidebarSearchInput != null ? sidebarSearchInput.getText().toString().trim().toLowerCase() : "";
        List<ChatSessionStore.Session> all = sessionStore.listSessions();
        List<ChatSessionStore.Session> filtered = new ArrayList<>();
        for (ChatSessionStore.Session s : all) {
            if (!matchesProjectTag(s, selectedProjectTag)) continue;
            if (q.isEmpty() || (s.title != null && s.title.toLowerCase().contains(q))) filtered.add(s);
        }
        sidebarAdapter.setActiveSessionId(currentSessionId);
        sidebarAdapter.setSessions(filtered);
        if (txtSidebarEmpty != null) txtSidebarEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        if (sidebarSessionList != null) sidebarSessionList.setVisibility(filtered.isEmpty() ? View.GONE : View.VISIBLE);
        refreshSidebarApiBadge(all.size());
    }

    void refreshSidebarApiBadge() {
        int totalChats = sessionStore != null ? sessionStore.listSessions().size() : 0;
        refreshSidebarApiBadge(totalChats);
    }

    void refreshSidebarApiBadge(int totalChats) {
        Context ctx = getContext();
        if (chipSidebarA11y != null && ctx != null) {
            boolean a11yOn = com.ilmi.termon.service.TermonAccessibilityService.isReady();
            chipSidebarA11y.setText(a11yOn ? "● Accessibility" : "○ Accessibility");
            chipSidebarA11y.setTextColor(a11yOn ? 0xFF059669 : ContextCompat.getColor(ctx, R.color.text_secondary));
        }
        if (chipSidebarNotif != null && ctx != null) {
            boolean notifOn = com.ilmi.termon.service.TermonNotificationListener.isReady();
            chipSidebarNotif.setText(notifOn ? Lang.t(ctx, "● Notifications", "● Notifikasi") : Lang.t(ctx, "○ Notifications", "○ Notifikasi"));
            chipSidebarNotif.setTextColor(notifOn ? 0xFF059669 : ContextCompat.getColor(ctx, R.color.text_secondary));
        }
        if (tvSidebarApiStatus == null) return;
        String prov = AIConfig.getEffectiveProvider();
        boolean hasComp = ctx != null && com.ilmi.termon.config.ScreenApiConfig.isConfigured(ctx);
        if (prov.isEmpty()) {
            tvSidebarApiStatus.setText((hasComp ? Lang.t(ctx, "Companion Active · ", "Pendamping Aktif · ") : Lang.t(ctx, "API Key not set · ", "API Key belum diatur · ")) + totalChats + Lang.t(ctx, " chats", " obrolan"));
        } else {
            tvSidebarApiStatus.setText(prov.toUpperCase() + (hasComp ? Lang.t(ctx, " + Companion", " + Pendamping") : "") + " · " + totalChats + Lang.t(ctx, " chats", " obrolan"));
        }
    }

    void openSidebar() {
        if (chatSidebar == null || sidebarScrim == null || sidebarOpen) return;
        hideSoftKeyboard();
        sidebarOpen = true;
        reloadSidebarSessions();
        float d = getResources().getDisplayMetrics().density;
        float widthPx = chatSidebar.getWidth() > 0 ? chatSidebar.getWidth() : (304f * d);
        sidebarScrim.setAlpha(0f);
        sidebarScrim.setVisibility(View.VISIBLE);
        sidebarScrim.animate().alpha(1f).setDuration(220L).start();
        chatSidebar.setTranslationX(-widthPx);
        chatSidebar.setVisibility(View.VISIBLE);
        chatSidebar.animate()
            .translationX(0f)
            .setDuration(280L)
            .setInterpolator(EASE_OUT)
            .start();
        if (sidebarSessionList != null && AnimationHelper.animationsEnabled()) {
            sidebarSessionList.setAlpha(0.55f);
            sidebarSessionList.setTranslationX(-10f * d);
            sidebarSessionList.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(240L)
                .setStartDelay(50L)
                .setInterpolator(EASE_OUT)
                .start();
        }
    }

    void closeSidebar() {
        if (chatSidebar == null || sidebarScrim == null || !sidebarOpen) return;
        sidebarOpen = false;
        float d = getResources().getDisplayMetrics().density;
        float widthPx = chatSidebar.getWidth() > 0 ? chatSidebar.getWidth() : (304f * d);
        sidebarScrim.animate()
            .alpha(0f)
            .setDuration(190L)
            .withEndAction(() -> {
                if (!sidebarOpen && sidebarScrim != null) sidebarScrim.setVisibility(View.GONE);
            }).start();
        chatSidebar.animate()
            .translationX(-widthPx)
            .setDuration(180L)
            .setInterpolator(EASE_EXIT)
            .withEndAction(() -> {
                if (!sidebarOpen && chatSidebar != null) chatSidebar.setVisibility(View.GONE);
            }).start();
    }

    void startNewSession() {
        activeRequestSeq.incrementAndGet();
        streamCancelled = true;
        if (activeStreamTick != null) {
            mainHandler.removeCallbacks(activeStreamTick);
            activeStreamTick = null;
        }
        activeStreamingPos = -1;
        cancelActiveWhisperConnection();
        AgentBrain.cancelActiveRequest();
        setBusyMode(false);
        currentSessionId = "s_" + System.currentTimeMillis();
        com.ilmi.termon.agent.AISandboxTerminal.setActiveSessionId(getContext(), currentSessionId);
        AgentBrain.clearChatHistory();
        AgentBrain.setActiveSessionId(currentSessionId);
        refreshContextRing();
        stopTtsPlayback();
        if (chatAdapter != null) {
            chatAdapter.stopVoiceNotePlayback();
            chatAdapter.clearMessages();
        }
        if (chatList != null) chatList.setVisibility(View.GONE);
        if (welcomeContainer != null) welcomeContainer.setVisibility(View.VISIBLE);
        if (modeSwitchBar != null) modeSwitchBar.setVisibility(View.VISIBLE);
        if (refreshModeToggleRunnable != null) refreshModeToggleRunnable.run();
        lastUserPrompt = "";
        taskStepCounter = 0;
        liveTaskSteps.clear();
        if (btnTaskProgress != null) btnTaskProgress.setVisibility(View.GONE);
        setAiStatus("Siap", false);
    }

    void openSession(ChatSessionStore.Session s) {
        if (s == null || chatAdapter == null) return;
        activeRequestSeq.incrementAndGet();
        streamCancelled = true;
        if (activeStreamTick != null) {
            mainHandler.removeCallbacks(activeStreamTick);
            activeStreamTick = null;
        }
        activeStreamingPos = -1;
        cancelActiveWhisperConnection();
        AgentBrain.cancelActiveRequest();
        setBusyMode(false);
        currentSessionId = s.id;
        AgentBrain.TASK_MODE = isStoredTaskSession(s.id);
        com.ilmi.termon.agent.AISandboxTerminal.setActiveSessionId(getContext(), currentSessionId);
        AgentBrain.loadHistoryFromSession(s);
        refreshContextRing();
        stopTtsPlayback();
        chatAdapter.stopVoiceNotePlayback();
        chatAdapter.clearMessages();
        lastUserPrompt = "";
        java.util.List<ChatSessionStore.MessageItem> sessMsgs = s.messages != null ? s.messages : java.util.Collections.emptyList();
        for (ChatSessionStore.MessageItem m : sessMsgs) {
            if (m == null) continue;
            if ("user".equals(m.role)) lastUserPrompt = m.content;
            chatAdapter.addMessage(m.content, "user".equals(m.role), m.trace, m.fileOut);
        }
        boolean hasMsgs = !sessMsgs.isEmpty();
        if (welcomeContainer != null) welcomeContainer.setVisibility(hasMsgs ? View.GONE : View.VISIBLE);
        if (modeSwitchBar != null) modeSwitchBar.setVisibility(hasMsgs ? View.GONE : View.VISIBLE);
        if (refreshModeToggleRunnable != null) refreshModeToggleRunnable.run();
        if (taskDepthBar != null && hasMsgs) taskDepthBar.setVisibility(View.GONE);
        liveTaskSteps.clear();
        String lastTrace = "";
        for (ChatSessionStore.MessageItem m : sessMsgs) {
            if (m != null && m.trace != null && !m.trace.trim().isEmpty()) lastTrace = m.trace.trim();
        }
        if (!lastTrace.isEmpty()) {
            for (String part : lastTrace.split("->")) {
                String p = part.trim();
                if (p.startsWith("Berpikir:")) continue;
                if (!p.isEmpty()) recordTaskMacroPhase(p);
            }
        }
        if (btnTaskProgress != null) {
            boolean hasSavedPipe = !com.ilmi.termon.agent.TaskPipelineTracker.getInstance().snapshot().stages.isEmpty();
            btnTaskProgress.setVisibility((!liveTaskSteps.isEmpty() || hasSavedPipe) ? View.VISIBLE : View.GONE);
        }
        if (chatList != null) {
            chatList.setVisibility(hasMsgs ? View.VISIBLE : View.GONE);
            if (hasMsgs) chatList.scrollToPosition(Math.max(0, chatAdapter.getItemCount() - 1));
        }
        boolean openSenseOnly = getActivity() != null && getActivity().getIntent() != null
            && getActivity().getIntent().getBooleanExtra("open_sense", false);
        if (openSenseOnly) {
            View rootV = getView();
            View hdr = rootV != null ? rootV.findViewById(R.id.card_agent_header) : null;
            if (hdr != null) hdr.setVisibility(View.GONE);
            tabChat.setVisibility(View.GONE);
            tabSense.setVisibility(View.VISIBLE);
        } else {
            tabSense.setVisibility(View.GONE);
            tabChat.setVisibility(View.VISIBLE);
        }
    }

    void setupChat() {
        chatAdapter = new ChatAdapter();
        chatAdapter.setMessageActionListener(new ChatAdapter.MessageActionListener() {
            @Override public void onRegenerate() {
                if (!isBusy && lastUserPrompt != null && !lastUserPrompt.isEmpty()) {
                    if (attachedUris.isEmpty() && !lastUserUris.isEmpty()) {
                        attachedUris.addAll(lastUserUris);
                        attachedNames.addAll(lastUserNames);
                        attachedUri = attachedUris.get(0);
                        attachedName = attachedNames.isEmpty() ? "file" : attachedNames.get(0);
                    }
                    stopTtsPlayback();
                    if (chatAdapter != null) {
                        chatAdapter.stopVoiceNotePlayback();
                        chatAdapter.removeLastAssistantIfPresent();
                    }
                    if (sessionStore != null && currentSessionId != null && !incognitoMode) {
                        sessionStore.removeLastAssistantIfPresent(currentSessionId);
                        ChatSessionStore.Session s = sessionStore.getSession(currentSessionId);
                        if (s != null) { AgentBrain.loadHistoryFromSession(s); refreshContextRing(); }
                    }
                    sendUserPrompt(lastUserPrompt, true);
                }
            }
            @Override public void onSaveAiFile(String fileName) { saveSandboxFileToDownloads(fileName); }
            @Override public void onShareAiFile(String fileName) { shareSandboxFile(fileName); }
            @Override public void onSpeak(int position, String text) { toggleSpeakMessage(position, text); }
            @Override public void onOpenVoicePicker() { showVoicePickerDialog(); }
            @Override public boolean onSubmitInteractive(String replyText) {
                if (!isAdded() || getView() == null || chatAdapter == null || chatInput == null) return false;
                if (!isBusy && replyText != null && !replyText.trim().isEmpty()) {
                    sendUserPrompt(replyText.trim(), false);
                    return true;
                }
                return false;
            }
            @Override public void onDeleteMessage(int position) {
                if (isBusy || chatAdapter == null) return;
                chatAdapter.stopVoiceNotePlayback();
                chatAdapter.removeMessageAt(position);
                if (sessionStore != null && currentSessionId != null && !incognitoMode) {
                    sessionStore.deleteMessageAt(currentSessionId, position);
                    ChatSessionStore.Session s = sessionStore.getSession(currentSessionId);
                    if (s != null) {
                        AgentBrain.loadHistoryFromSession(s);
                        refreshContextRing();
                        lastUserPrompt = "";
                        for (ChatSessionStore.MessageItem m : s.messages) {
                            if (m != null && "user".equals(m.role)) lastUserPrompt = m.content;
                        }
                    }
                }
                if (chatAdapter.getItemCount() == 0) {
                    if (chatList != null) chatList.setVisibility(View.GONE);
                    if (welcomeContainer != null) welcomeContainer.setVisibility(View.VISIBLE);
                    if (modeSwitchBar != null) modeSwitchBar.setVisibility(View.VISIBLE);
                    if (refreshModeToggleRunnable != null) refreshModeToggleRunnable.run();
                    if (btnTaskProgress != null) btnTaskProgress.setVisibility(View.GONE);
                    liveTaskSteps.clear();
                }
            }
        });
        initTts();
        maybeShowFirstTimeGuide();
        LinearLayoutManager lm = new LinearLayoutManager(getContext());
        lm.setStackFromEnd(false);
        chatList.setLayoutManager(lm);
        chatList.setItemAnimator(null);
        chatList.setAdapter(chatAdapter);
        chatAdapter.setOnUserEditListener((pos, oldText) -> {
            Context c = getContext();
            if (c == null || isBusy) return;
            com.ilmi.termon.ui.BottomSheetHelper.showInputWithValue(c, Lang.t(c, "Edit Message", "Edit Pesan"), Lang.t(c, "Modify your message and resend.", "Ubah pesan lalu kirim ulang."), Lang.t(c, "Write a message...", "Tulis pesan..."), oldText, Lang.t(c, "Resend", "Kirim Ulang"), edited -> {
                if (edited == null || edited.trim().isEmpty()) return;
                stopTtsPlayback();
                chatAdapter.stopVoiceNotePlayback();
                chatAdapter.trimFrom(pos);
                if (sessionStore != null && currentSessionId != null && !incognitoMode) {
                    sessionStore.trimFrom(currentSessionId, pos);
                    ChatSessionStore.Session s = sessionStore.getSession(currentSessionId);
                    if (s != null) { AgentBrain.loadHistoryFromSession(s); refreshContextRing(); }
                }
                sendUserPrompt(edited.trim(), false);
            });
        });
        if (btnScrollBottom != null) {
            AnimationHelper.attachPressScale(btnScrollBottom);
            btnScrollBottom.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                userFollowingBottom = true;
                scrollChatToExactBottom();
            });
            chatList.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING && rv.canScrollVertically(1)) {
                        userFollowingBottom = false;
                    }
                }
                @Override
                public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                    boolean canDown = rv.canScrollVertically(1);
                    if (!canDown) userFollowingBottom = true;
                    if (canDown && (btnScrollBottom.getVisibility() != View.VISIBLE || btnScrollBottomHiding)) {
                        btnScrollBottomHiding = false;
                        btnScrollBottom.animate().cancel();
                        btnScrollBottom.setAlpha(0f);
                        btnScrollBottom.setScaleX(0.76f);
                        btnScrollBottom.setScaleY(0.76f);
                        btnScrollBottom.setVisibility(View.VISIBLE);
                        btnScrollBottom.animate().alpha(1f).setDuration(140L).setInterpolator(EASE_OUT).start();
                        SpringAnimation sx = new SpringAnimation(btnScrollBottom, DynamicAnimation.SCALE_X, 1f);
                        sx.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.62f);
                        sx.start();
                        SpringAnimation sy = new SpringAnimation(btnScrollBottom, DynamicAnimation.SCALE_Y, 1f);
                        sy.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.62f);
                        sy.start();
                    } else if (!canDown && btnScrollBottom.getVisibility() == View.VISIBLE && !btnScrollBottomHiding) {
                        hideScrollBottomButton();
                    }
                }
            });
        }

        stopTtsPlayback();
        startNewSession();
        if (getActivity() != null && getActivity().getIntent() != null) {
            String prefill = getActivity().getIntent().getStringExtra("prefill_prompt");
            if (prefill != null && !prefill.trim().isEmpty() && chatInput != null) {
                chatInput.setText(prefill);
                chatInput.setSelection(prefill.length());
                getActivity().getIntent().removeExtra("prefill_prompt");
            }
        }

        btnAttach.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            try {
                filePickerLauncher.launch("*/*");
            } catch (ActivityNotFoundException e) {
                Toast.makeText(v.getContext(), Lang.t(v.getContext(), "File picker unavailable", "Pemilih berkas tidak tersedia"), Toast.LENGTH_SHORT).show();
            }
        });
        btnRemoveAttachment.setOnClickListener(v -> clearAttachment());
        if (btnMic != null) {
            AnimationHelper.attachPressScale(btnMic);
            btnMic.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (vnRecording) {
                    stopAndSendVoiceNote();
                } else {
                    startVoiceNoteRecording();
                }
            });
            btnMic.setOnLongClickListener(v -> {
                HapticFeedback.tap(v);
                try {
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID");
                    i.putExtra(RecognizerIntent.EXTRA_PROMPT, Lang.t(getContext(), "Voice dictation...", "Dikte suara ke teks..."));
                    voiceLauncher.launch(i);
                } catch (Exception e) {
                    Toast.makeText(getContext(), Lang.t(getContext(), "Voice input is not available on this device", "Input dikte tidak tersedia di perangkat ini"), Toast.LENGTH_SHORT).show();
                }
                return true;
            });
        }
        if (btnVnCancel != null) {
            btnVnCancel.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                cancelVoiceNoteRecording();
        stopTtsPlayback();
            });
        }
        if (btnVnSend != null) {
            AnimationHelper.attachPressScale(btnVnSend);
            btnVnSend.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                stopAndSendVoiceNote();
            });
        }
        btnSend.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            if (isBusy) {
                activeRequestSeq.incrementAndGet();
                streamCancelled = true;
                cancelActiveWhisperConnection();
                AgentBrain.cancelActiveRequest();
                if (activeStreamTick != null) {
                    mainHandler.removeCallbacks(activeStreamTick);
                    activeStreamTick = null;
                }
                if (chatAdapter != null && activeStreamingPos >= 0) {
                    chatAdapter.setMessageStreaming(activeStreamingPos, false);
                    activeStreamingPos = -1;
                }
                stopTtsPlayback();
                if (chatAdapter != null) chatAdapter.stopVoiceNotePlayback();
                chatAdapter.hideTyping();
                setBusyMode(false);
                setAiStatus("Dihentikan", false);
                return;
            }
            String msg = chatInput.getText().toString().trim();
            if (msg.isEmpty() && attachedUri == null) return;
            if (AIConfig.IMAGE_GEN_MODE && !msg.isEmpty()) {
                generateImageFromPrompt(msg);
                return;
            }
            sendUserPrompt(msg);
        });
    }

    void hideScrollBottomButton() {
        if (btnScrollBottom == null || btnScrollBottom.getVisibility() != View.VISIBLE) return;
        if (!AnimationHelper.animationsEnabled()) {
            btnScrollBottomHiding = false;
            btnScrollBottom.setVisibility(View.GONE);
            btnScrollBottom.setAlpha(1f);
            btnScrollBottom.setScaleX(1f);
            btnScrollBottom.setScaleY(1f);
            return;
        }
        btnScrollBottomHiding = true;
        btnScrollBottom.animate().cancel();
        btnScrollBottom.animate()
            .alpha(0f)
            .scaleX(0.76f)
            .scaleY(0.76f)
            .setDuration(130L)
            .setInterpolator(EASE_EXIT)
            .withEndAction(() -> {
                if (btnScrollBottomHiding && btnScrollBottom != null) {
                    btnScrollBottomHiding = false;
                    btnScrollBottom.setVisibility(View.GONE);
                    btnScrollBottom.setAlpha(1f);
                    btnScrollBottom.setScaleX(1f);
                    btnScrollBottom.setScaleY(1f);
                }
            })
            .start();
    }

    void scrollChatToBottomDuringStream() {
        if (chatList == null || chatAdapter == null || chatAdapter.getItemCount() == 0) return;
        if (!userFollowingBottom) return;
        if (chatList.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
        int last = chatAdapter.getItemCount() - 1;
        RecyclerView.LayoutManager lm = chatList.getLayoutManager();
        if (lm instanceof LinearLayoutManager) {
            ((LinearLayoutManager) lm).scrollToPositionWithOffset(last, -100000);
        } else {
            chatList.scrollToPosition(last);
        }
    }

    void scrollChatToExactBottom() {
        if (chatList == null || chatAdapter == null || chatAdapter.getItemCount() == 0) return;
        if (chatList.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) {
            chatList.stopScroll();
        }
        int last = chatAdapter.getItemCount() - 1;
        RecyclerView.LayoutManager lm = chatList.getLayoutManager();
        if (lm instanceof LinearLayoutManager) {
            ((LinearLayoutManager) lm).scrollToPositionWithOffset(last, -100000);
        } else {
            chatList.scrollToPosition(last);
        }
        chatList.post(() -> {
            if (chatList != null && userFollowingBottom && chatList.getScrollState() == RecyclerView.SCROLL_STATE_IDLE && chatList.canScrollVertically(1)) {
                chatList.scrollBy(0, 100000);
            }
            if (btnScrollBottom != null && chatList != null && !chatList.canScrollVertically(1)) {
                hideScrollBottomButton();
            }
        });
    }

    void clearAttachment() {
        attachedUris.clear();
        attachedNames.clear();
        attachedUri = null;
        attachedName = null;
        if (imgAttachmentThumb != null) imgAttachmentThumb.setImageResource(R.drawable.ic_attach_file_doc);
        if (attachmentBar != null) attachmentBar.setVisibility(View.GONE);
    }

    static String enhancePromptQuick(String raw) {
        String clean = raw.replaceAll("\\s+", " ").trim();
        if (clean.length() > 260) return clean;
        String low = clean.toLowerCase(Locale.ROOT);
        if (low.contains("bug") || low.contains("error") || low.contains("eror") || low.contains("fix") || low.contains("debug")) {
            return "Lacak akar bug sampai ke baris & pemicunya, lalu berikan perbaikan minimal yang aman: " + clean;
        }
        if (low.contains("ui") || low.contains("desain") || low.contains("tampilan") || low.contains("layout")) {
            return "Rancang UI modern bersih dengan hirarki tipografi jelas dan tanpa elemen tumpang tindih untuk: " + clean;
        }
        if (low.contains("github") || low.contains("repo") || low.contains("cari")) {
            return "Cari referensi repo GitHub paling populer dan terverifikasi lengkap dengan tautannya untuk: " + clean;
        }
        return "Jelaskan secara ringkas, terstruktur, dan langsung ke inti: " + clean;
    }

    void updateAttachmentThumb(Uri uri) { attachmentHelper.updateAttachmentThumb(uri); }
    String resolveFileName(Uri uri) { return attachmentHelper.resolveFileName(uri); }
    String resolveFileName(Context ctx, Uri uri) { return attachmentHelper.resolveFileName(ctx, uri); }
    String copyUriToSandboxSync(Uri uri, String name) { return attachmentHelper.copyUriToSandboxSync(uri, name); }
    String readTextSnippet(Uri uri, String name) { return attachmentHelper.readTextSnippet(uri, name); }
    void setBusyMode(boolean busy) {
        isBusy = busy;
        if (btnSend != null) {
            int nextIcon = busy ? R.drawable.ic_stop : R.drawable.ic_send;
            btnSend.animate().cancel();
            if (AnimationHelper.animationsEnabled()) {
                btnSend.animate().scaleX(0.78f).scaleY(0.78f).alpha(0.6f).setDuration(90L).setInterpolator(EASE_EXIT).withEndAction(() -> {
                    if (btnSend == null) return;
                    btnSend.setImageResource(nextIcon);
                    btnSend.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140L).setInterpolator(EASE_OUT).start();
                }).start();
            } else {
                btnSend.setAlpha(1f);
                btnSend.setScaleX(1f);
                btnSend.setScaleY(1f);
                btnSend.setImageResource(nextIcon);
            }
        }
    }

    String[] encodeImageIfApplicable(Uri uri) { return attachmentHelper.encodeImageIfApplicable(uri); }
    void saveSandboxFileToDownloads(String fileName) { attachmentHelper.saveSandboxFileToDownloads(fileName); }
    void shareSandboxFile(String fileName) { attachmentHelper.shareSandboxFile(fileName); }
    private void scrollChatToBottomSafe() {
        if (chatList == null || chatAdapter == null) return;
        int last = Math.max(0, chatAdapter.getItemCount() - 1);
        RecyclerView.LayoutManager lm = chatList.getLayoutManager();
        if (lm instanceof LinearLayoutManager) {
            ((LinearLayoutManager) lm).scrollToPositionWithOffset(last, -100000);
        } else {
            chatList.scrollToPosition(last);
        }
    }

    void streamAiResponse(String fullText, String trace, String fileOut) {
        final long streamReqSeq = activeRequestSeq.get();
        final String safe = (fullText != null && !fullText.isEmpty()) ? fullText : Lang.t(getContext(), "No response from AI.", "Tidak ada balasan dari AI.");
        final int pos = chatAdapter.addMessage("", false, trace, fileOut);
        activeStreamingPos = pos;
        chatAdapter.setMessageStreaming(pos, true);
        setAiStatus("Menulis jawaban...", true);
        final int len = safe.length();
        final int baseStep = len > 2400 ? Math.max(48, len / 32) : (len > 600 ? Math.max(16, len / 38) : Math.max(6, len / 30));
        final int[] cursor = {0};

        if (activeStreamTick != null) {
            mainHandler.removeCallbacks(activeStreamTick);
            activeStreamTick = null;
        }
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (activeRequestSeq.get() != streamReqSeq) {
                    if (activeStreamTick == this) activeStreamTick = null;
                    return;
                }
                if (!isAdded() || getActivity() == null || streamCancelled) {
                    if (chatAdapter != null) chatAdapter.setMessageStreaming(pos, false);
                    if (activeStreamingPos == pos) activeStreamingPos = -1;
                    if (activeStreamTick == this) activeStreamTick = null;
                    setBusyMode(false);
                    setAiStatus("Siap", false);
                    return;
                }
                int next = Math.min(len, cursor[0] + baseStep);
                if (next < len) {
                    int sp = safe.indexOf(' ', next);
                    if (sp > next && sp - next <= 10) next = sp + 1;
                }
                cursor[0] = next;
                chatAdapter.updateMessageAt(pos, safe.substring(0, cursor[0]));
                scrollChatToBottomDuringStream();
                if (cursor[0] < len) mainHandler.postDelayed(this, 16L);
                else {
                    chatAdapter.setMessageStreaming(pos, false);
                    if (activeStreamingPos == pos) activeStreamingPos = -1;
                    if (activeStreamTick == this) activeStreamTick = null;
                    chatAdapter.setMessageMetrics(pos, AgentBrain.getLastMetricsSummary());
                    setBusyMode(false);
                    setAiStatus("Siap", false);
                    if (autoSpeakReplies && !streamCancelled) {
                        toggleSpeakMessage(pos, safe);
                    }
                }
            }
        };
        activeStreamTick = tick;
        mainHandler.post(tick);
    }

    void styleQuietSegment(TextView tv, Context c, boolean active) {
        if (tv == null || c == null) return;
        if (active) {
            float d = c.getResources().getDisplayMetrics().density;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(10f * d);
            bg.setColor(ContextCompat.getColor(c, R.color.card3));
            bg.setStroke(Math.max(1, (int) (0.75f * d)), ContextCompat.getColor(c, R.color.stroke));
            tv.setBackground(bg);
            tv.setTextColor(ContextCompat.getColor(c, R.color.text));
        } else {
            tv.setBackgroundResource(android.R.color.transparent);
            tv.setTextColor(ContextCompat.getColor(c, R.color.text_secondary));
        }
    }

    void sendUserPrompt(String rawMsg) {
        sendUserPrompt(rawMsg, false);
    }

    void sendUserPrompt(String rawMsg, boolean skipAddUserBubble) {
        if (currentSessionId == null) currentSessionId = "s_" + System.currentTimeMillis();
        com.ilmi.termon.agent.AISandboxTerminal.setActiveSessionId(getContext(), currentSessionId);
        AgentBrain.setActiveSessionId(currentSessionId);
        if (welcomeContainer != null) welcomeContainer.setVisibility(View.GONE);
        if (modeSwitchBar != null) modeSwitchBar.setVisibility(View.GONE);
        if (taskDepthBar != null) taskDepthBar.setVisibility(View.GONE);
        if (chatList != null) chatList.setVisibility(View.VISIBLE);

        final List<Uri> pendingUris = new ArrayList<>(attachedUris);
        final List<String> pendingNames = new ArrayList<>(attachedNames);
        if (pendingUris.isEmpty() && attachedUri != null) {
            pendingUris.add(attachedUri);
            pendingNames.add(attachedName != null ? attachedName : "file");
        }
        final Uri pendingUri = pendingUris.isEmpty() ? null : pendingUris.get(0);
        final String pendingName = pendingNames.isEmpty() ? "" : pendingNames.get(0);
        String displayMsg = rawMsg;
        if (!pendingUris.isEmpty()) {
            StringBuilder hdr = new StringBuilder();
            for (int fi = 0; fi < pendingNames.size(); fi++) {
                String fn = pendingNames.get(fi) != null ? pendingNames.get(fi) : "file";
                if (hdr.length() > 0) hdr.append("\n");
                hdr.append("[File: ").append(fn).append("]");
            }
            lastUserUris.clear();
            lastUserNames.clear();
            lastUserUris.addAll(pendingUris);
            lastUserNames.addAll(pendingNames);
            displayMsg = (rawMsg.isEmpty() ? "" : rawMsg + "\n") + hdr.toString();
            clearAttachment();
        } else {
            lastUserUris.clear();
            lastUserNames.clear();
        }
        chatInput.setText("");
        if (!skipAddUserBubble) {
            chatAdapter.addMessage(displayMsg, true);
        }
        lastUserPrompt = rawMsg;
        final long myReqSeq = activeRequestSeq.incrementAndGet();
        streamCancelled = false;
        setBusyMode(true);
        userFollowingBottom = true;
        if (!skipAddUserBubble && sessionStore != null && !incognitoMode) sessionStore.appendMessage(currentSessionId, "user", displayMsg, "", "");
        chatAdapter.resetLiveSteps();
        chatAdapter.showTyping();
        chatAdapter.setTypingStatus(pendingUri != null ? Lang.t(getContext(), "Copying file to Sandbox...", "Menyalin file ke Sandbox...") : Lang.t(getContext(), "Understanding message...", "Memahami pesan..."));
        taskStepCounter = 0;
        liveTaskSteps.clear();
        boolean hasNonImageAttachment = false;
        Context attachCtx = getContext();
        for (int fi = 0; fi < pendingUris.size(); fi++) {
            Uri u = pendingUris.get(fi);
            String fn = fi < pendingNames.size() && pendingNames.get(fi) != null ? pendingNames.get(fi).toLowerCase(Locale.ROOT) : "";
            String mime = attachCtx != null && u != null ? attachCtx.getContentResolver().getType(u) : null;
            boolean isImg = (mime != null && mime.startsWith("image/"))
                || fn.endsWith(".jpg") || fn.endsWith(".jpeg") || fn.endsWith(".png") || fn.endsWith(".webp") || fn.endsWith(".gif");
            if (!isImg) {
                hasNonImageAttachment = true;
                break;
            }
        }
        boolean isTaskRun = AgentBrain.TASK_MODE || isStoredTaskSession(currentSessionId) || hasNonImageAttachment;
        if (isTaskRun) {
            if (!AgentBrain.TASK_MODE) {
                AgentBrain.TASK_MODE = true;
                if (refreshModeToggleRunnable != null) refreshModeToggleRunnable.run();
            }
            markSessionAsTask(currentSessionId);
            liveTaskSteps.add(Lang.t(getContext(), "Reading & mapping project files", "Membaca & memetakan file proyek"));
            if (btnTaskProgress != null) btnTaskProgress.setVisibility(View.VISIBLE);
        } else if (btnTaskProgress != null) {
            boolean hasSavedPipe = !com.ilmi.termon.agent.TaskPipelineTracker.getInstance().snapshot().stages.isEmpty();
            btnTaskProgress.setVisibility(hasSavedPipe ? View.VISIBLE : View.GONE);
        }
        setAiStatus(pendingUri != null ? Lang.t(getContext(), "Copying file...", "Menyalin file...") : Lang.t(getContext(), "Understanding message...", "Memahami pesan..."), true);
        chatList.scrollToPosition(Math.max(0, chatAdapter.getItemCount() - 1));

        Thread agentWorkerThread = new Thread(() -> {
            final boolean[] tickerRunning = {false};
            final Runnable[] streamTicker = new Runnable[1];
            try {
            String finalPrompt = rawMsg;
            String[] imgData = null;
            if (!pendingUris.isEmpty()) {
                StringBuilder promptSb = new StringBuilder(rawMsg.isEmpty() ? "Analisis file ini." : rawMsg);
                for (int fi = 0; fi < pendingUris.size(); fi++) {
                    Uri curUri = pendingUris.get(fi);
                    String origName = fi < pendingNames.size() && pendingNames.get(fi) != null ? pendingNames.get(fi) : "file";
                    String sandboxFile = copyUriToSandboxSync(curUri, origName);
                    if (imgData == null) imgData = encodeImageIfApplicable(curUri);
                    String snippet = (sandboxFile != null && pendingUris.size() <= 10) ? readTextSnippet(curUri, origName) : "";
                    String outline = "";
                    boolean isZipAttach = sandboxFile != null && sandboxFile.toLowerCase(Locale.US).endsWith(".zip");
                    if (sandboxFile != null && sandboxTerminal != null) {
                        if (isZipAttach) {
                            outline = sandboxTerminal.autoPreloadSmallZip(sandboxFile, 100000);
                        } else if (!snippet.isEmpty()) {
                            outline = sandboxTerminal.buildFileOutline(sandboxFile, snippet);
                        }
                    }
                    if (sandboxFile != null) {
                        if (isZipAttach) {
                            promptSb.append("\n[File arsip tersimpan di sandbox: ").append(sandboxFile).append("]")
                                .append(outline);
                        } else {
                            promptSb.append("\n[File tersimpan di sandbox dengan nama persis: ").append(sandboxFile)
                                .append(", gunakan [[RUN]] outline/read/patch ").append(sandboxFile).append("]")
                                .append(outline).append(snippet);
                        }
                    } else if (!snippet.isEmpty()) {
                        promptSb.append(snippet);
                    } else if (imgData == null || imgData[0] == null) {
                        promptSb.append("\n[Gagal menyalin lampiran '").append(origName).append("' ke sandbox — izin file kedaluwarsa atau ukuran melebihi 100MB. Minta pengguna melampirkan ulang.]");
                    }
                }
                finalPrompt = promptSb.toString();
                postUi(() -> {
                    if (chatAdapter != null && chatAdapter.getItemCount() >= 2) {
                        chatAdapter.notifyItemChanged(chatAdapter.getItemCount() - 2);
                    }
                });
            }
            String imgB64 = imgData != null ? imgData[0] : null;
            String imgMime = imgData != null ? imgData[1] : null;
            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
            final int[] livePos = {-1};
            final boolean[] followStream = {true};
            final String[] streamTarget = {""};
            final int[] streamShownLen = {0};
            streamTicker[0] = new Runnable() {
                @Override
                public void run() {
                    if (streamCancelled || activeRequestSeq.get() != myReqSeq || !isAdded() || getView() == null) {
                        tickerRunning[0] = false;
                        return;
                    }
                    String target = streamTarget[0];
                    int cur = streamShownLen[0];
                    if (target == null || cur >= target.length()) {
                        tickerRunning[0] = false;
                        return;
                    }
                    int rem = target.length() - cur;
                    int stepChars = Math.max(4, Math.min(28, rem / 4 + 3));
                    int next = Math.min(target.length(), cur + stepChars);
                    if (next < target.length()) {
                        int sp = target.indexOf(' ', next);
                        if (sp > next && sp - next <= 10) next = sp + 1;
                    }
                    streamShownLen[0] = next;
                    String slice = target.substring(0, next);
                    chatAdapter.hideTyping();
                    if (livePos[0] < 0) {
                        livePos[0] = chatAdapter.addMessage(slice, false, "", "");
                        activeStreamingPos = livePos[0];
                        chatAdapter.setMessageStreaming(livePos[0], true);
                    } else {
                        chatAdapter.updateMessageAt(livePos[0], slice);
                    }
                    scrollChatToBottomDuringStream();
                    if (streamShownLen[0] < target.length()) {
                        mainHandler.postDelayed(this, 16L);
                    } else {
                        tickerRunning[0] = false;
                    }
                }
            };
            AgentBrain.processFull(
                finalPrompt, imgB64, imgMime,
                step -> {
                    if (!streamCancelled && activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                            mainHandler.removeCallbacks(streamTicker[0]);
                            tickerRunning[0] = false;
                            streamTarget[0] = "";
                            streamShownLen[0] = 0;
                            if (livePos[0] >= 0) {
                                chatAdapter.removeLastAssistantIfPresent();
                                if (activeStreamingPos == livePos[0]) activeStreamingPos = -1;
                                livePos[0] = -1;
                            }
                            boolean isThinkLive = step != null && step.startsWith("[THINK_LIVE] ");
                            boolean isThinkFinal = step != null && step.startsWith("Berpikir: ");
                            boolean isLiveBeat = step != null && step.startsWith("[LIVE] ");
                            chatAdapter.showTyping();
                            if (isThinkLive) {
                                String liveThought = step.substring(13).trim();
                                setAiStatus(Lang.t("Thinking...", "Berpikir..."), true);
                                chatAdapter.setLiveThought(liveThought);
                                if (chatList != null && !chatAdapter.isLiveExpanded() && !chatList.canScrollVertically(1)) {
                                    scrollChatToBottomSafe();
                                }
                                return;
                            }
                            if (isThinkFinal) {
                                String finalThought = step.substring(9).trim();
                                chatAdapter.commitLiveThought(finalThought);
                                if (chatList != null && !chatAdapter.isLiveExpanded() && !chatList.canScrollVertically(1)) {
                                    scrollChatToBottomSafe();
                                }
                                return;
                            }
                            String displayStep = isLiveBeat ? step.substring(7).trim() : (step != null ? step.trim() : "");
                            setAiStatus(displayStep, true);
                            if (isLiveBeat) {
                                chatAdapter.setTypingHeaderOnly(displayStep);
                            } else {
                                chatAdapter.setTypingStatus(displayStep);
                            }
                            if ((AgentBrain.TASK_MODE || isStoredTaskSession(currentSessionId)) && !isLiveBeat && !displayStep.isEmpty()) {
                                taskStepCounter++;
                                recordTaskMacroPhase(displayStep);
                                if (btnTaskProgress != null) btnTaskProgress.setVisibility(View.VISIBLE);
                            }
                            refreshContextRing();
                            if (chatList != null && !chatAdapter.isLiveExpanded() && !chatList.canScrollVertically(1)) {
                                scrollChatToBottomSafe();
                            }
                        });
                    }
                },
                partial -> {
                    if (!streamCancelled && activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                            String nextTarget = partial != null ? partial : "";
                            if (nextTarget.length() < streamShownLen[0]) {
                                streamShownLen[0] = 0;
                            }
                            streamTarget[0] = nextTarget;
                            if (!AnimationHelper.animationsEnabled()) {
                                streamShownLen[0] = nextTarget.length();
                                chatAdapter.hideTyping();
                                if (livePos[0] < 0) {
                                    livePos[0] = chatAdapter.addMessage(nextTarget, false, "", "");
                                    activeStreamingPos = livePos[0];
                                    chatAdapter.setMessageStreaming(livePos[0], true);
                                } else {
                                    chatAdapter.updateMessageAt(livePos[0], nextTarget);
                                }
                                scrollChatToBottomDuringStream();
                            } else if (!tickerRunning[0] && streamShownLen[0] < nextTarget.length()) {
                                tickerRunning[0] = true;
                                mainHandler.post(streamTicker[0]);
                            }
                        });
                    }
                },
                (reply, trace, fileOut) -> {
                    if (activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (activeRequestSeq.get() != myReqSeq) return;
                            mainHandler.removeCallbacks(streamTicker[0]);
                            tickerRunning[0] = false;
                            chatAdapter.hideTyping();
                            if (streamCancelled) {
                                if (livePos[0] >= 0) {
                                    chatAdapter.setMessageStreaming(livePos[0], false);
                                }
                                if (activeStreamingPos >= 0) {
                                    chatAdapter.setMessageStreaming(activeStreamingPos, false);
                                    activeStreamingPos = -1;
                                }
                                setBusyMode(false);
                                setAiStatus("Siap", false);
                                return;
                            }
                            refreshContextRing();
                            String safeReply = reply != null ? reply : Lang.t(getContext(), "No response from AI.", "Tidak ada balasan dari AI.");
                            if (sessionStore != null && !incognitoMode) sessionStore.appendMessage(currentSessionId, "assistant", safeReply, trace, fileOut);
                            if (livePos[0] >= 0) {
                                int finalPos = livePos[0];
                                chatAdapter.finalizeStreamedMessage(finalPos, safeReply, trace, fileOut, AgentBrain.getLastMetricsSummary());
                                if (activeStreamingPos == finalPos) activeStreamingPos = -1;
                                scrollChatToBottomDuringStream();
                                setBusyMode(false);
                                setAiStatus("Siap", false);
                                if (autoSpeakReplies && !streamCancelled) {
                                    toggleSpeakMessage(finalPos, safeReply);
                                }
                            } else {
                                streamAiResponse(safeReply, trace, fileOut);
                            }
                        });
                    }
                }
            );
            } catch (Throwable err) {
                postUi(() -> {
                    if (activeRequestSeq.get() != myReqSeq) return;
                    if (streamTicker[0] != null) mainHandler.removeCallbacks(streamTicker[0]);
                    tickerRunning[0] = false;
                    if (chatAdapter != null) {
                        chatAdapter.hideTyping();
                        chatAdapter.addMessage(Lang.t(getContext(), "Unexpected error: ", "Terjadi kesalahan tak terduga: ") + err.getMessage(), false);
                    }
                    setBusyMode(false);
                    setAiStatus("Siap", false);
                });
            }
        });
        agentWorkerThread.setDaemon(true);
        agentWorkerThread.start();
    }

    void setupSense() {
        Context ctx = getContext();
        if (ctx == null) return;
        try { ContextProbe.getInstance().init(ctx); } catch (Throwable ignored) {}
        try { NetworkMonitor.getInstance().init(ctx); } catch (Throwable ignored) {}
        try { AudioCapture.getInstance().init(ctx); } catch (Throwable ignored) {}
        try { SensorFusion.getInstance().init(ctx); } catch (Throwable ignored) {}

        btnRefreshContext.setOnClickListener(v -> scanContext());
        btnRefreshNetwork.setOnClickListener(v -> scanNetwork());
        btnRefreshAudio.setOnClickListener(v -> scanAudio());
        btnScanAllSense.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            scanContext();
            scanNetwork();
            scanAudio();
        });
        btnStartSensors.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            SensorFusion.getInstance().startListening();
            txtSensors.setText("Listening to IMU sensors...");
            mainHandler.removeCallbacks(sensorUpdateRunnable);
            mainHandler.post(sensorUpdateRunnable);
        });
        btnStopSensors.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            SensorFusion.getInstance().stopListening();
            mainHandler.removeCallbacks(sensorUpdateRunnable);
            txtSensors.setText("Sensors stopped");
        });
    }

    void scanContext() {
        txtContext.setText("Scanning...");
        new Thread(() -> {
            String res = null;
            try {
                res = ContextProbe.getInstance().getFullContext();
            } catch (Throwable ignored) {}
            final String out = res != null ? res : "Unavailable";
            postUi(() -> { if (txtContext != null) txtContext.setText(out); });
        }).start();
    }

    void scanNetwork() {
        txtNetwork.setText("Scanning...");
        new Thread(() -> {
            String res = null;
            try {
                res = NetworkMonitor.getInstance().getNetworkState();
            } catch (Throwable ignored) {}
            final String out = res != null ? res : "Unavailable";
            postUi(() -> { if (txtNetwork != null) txtNetwork.setText(out); });
        }).start();
    }

    void scanAudio() {
        txtAudio.setText("Scanning...");
        new Thread(() -> {
            String res = null;
            try {
                res = AudioCapture.getInstance().getAudioState();
            } catch (Throwable ignored) {}
            final String out = res != null ? res : "Unavailable";
            postUi(() -> { if (txtAudio != null) txtAudio.setText(out); });
        }).start();
    }

    final Runnable sensorUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            if (getActivity() != null && isAdded() && txtSensors != null) {
                txtSensors.setText(SensorFusion.getInstance().getSensorState());
                mainHandler.removeCallbacks(this);
                mainHandler.postDelayed(this, 1000);
            }
        }
    };


    void initTts() { ttsController.initTts(); }
    void applySelectedVoice() { ttsController.applySelectedVoice(); }
    void showVoicePickerDialog() { ttsController.showVoicePickerDialog(); }
    void maybeShowFirstTimeGuide() { sheetsController.maybeShowFirstTimeGuide(); }
    void showInteractiveChatGuide(android.content.SharedPreferences gp) { sheetsController.showInteractiveChatGuide(gp); }
    void stopTtsPlayback() { ttsController.stopTtsPlayback(); }
    void toggleSpeakMessage(int position, String rawText) { ttsController.toggleSpeakMessage(position, rawText); }
    void speakWithNarrator(String rawText, int position) { ttsController.speakWithNarrator(rawText, position); }
    void speakDeviceFallback(String rawText, int position) { ttsController.speakDeviceFallback(rawText, position); }
    final Runnable vnTimerTick = new Runnable() {
        @Override public void run() {
            if (!vnRecording) return;
            long sec = Math.max(0L, (System.currentTimeMillis() - vnStartMs) / 1000L);
            if (tvVnRecordTimer != null) {
                String timerStr = String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L);
                String preview = vnTranscriptBuf.toString().trim();
                if (!preview.isEmpty()) {
                    if (preview.length() > 26) preview = "…" + preview.substring(preview.length() - 25);
                    tvVnRecordTimer.setText(timerStr + " · " + preview);
                } else {
                    tvVnRecordTimer.setText(Lang.t(getContext(), "Recording Voice Note · ", "Merekam Voice Note · ") + timerStr);
                }
            }
            if (vnRecordDot != null) {
                float ampScale = 1.0f;
                try {
                    if (vnRecorder != null) {
                        int amp = vnRecorder.getMaxAmplitude();
                        ampScale = 0.85f + Math.min(0.65f, (amp / 14000f) * 0.65f);
                    }
                } catch (Throwable ignored) {}
                vnRecordDot.animate().scaleX(ampScale).scaleY(ampScale).alpha(ampScale > 1.05f ? 1f : 0.55f).setDuration(55L).start();
            }
            mainHandler.postDelayed(this, 60L);
        }
    };

    void hideVnRecordBar() { voiceNoteController.hideVnRecordBar(); }
    void startVoiceNoteRecording() { voiceNoteController.startVoiceNoteRecording(); }
    void startSilentVnSpeechListener(Context ctx) { voiceNoteController.startSilentVnSpeechListener(ctx); }
    void stopSilentVnSpeechListener() { voiceNoteController.stopSilentVnSpeechListener(); }
    void cancelVoiceNoteRecording() { voiceNoteController.cancelVoiceNoteRecording(); }
    void cancelActiveWhisperConnection() { voiceNoteController.cancelActiveWhisperConnection(); }
    String transcribeVoiceNoteViaWhisper(Context ctx, String provider, java.io.File audioFile) { return voiceNoteController.transcribeVoiceNoteViaWhisper(ctx, provider, audioFile); }
    void stopAndSendVoiceNote() { voiceNoteController.stopAndSendVoiceNote(); }
    void updateTimeGreeting() {
        if (tvWelcomeGreeting == null) return;
        Context ctx = getContext();
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        String greet;
        if (hour >= 4 && hour < 11) {
            greet = Lang.t(ctx, "Morning, what are we working on?", "Pagi, mau garap apa?");
        } else if (hour >= 11 && hour < 15) {
            greet = Lang.t(ctx, "Afternoon, what are we working on?", "Siang, mau garap apa?");
        } else if (hour >= 15 && hour < 18) {
            greet = Lang.t(ctx, "Good afternoon, what are we working on?", "Sore, mau garap apa?");
        } else {
            greet = Lang.t(ctx, "Evening, what are we working on?", "Malam, mau garap apa?");
        }
        tvWelcomeGreeting.setText(greet);
    }

    void setupSkillMentionTrigger() {
        if (btnSkillTrigger != null) {
            AnimationHelper.attachPressScale(btnSkillTrigger);
            btnSkillTrigger.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (skillMentionPopup != null && skillMentionPopup.getVisibility() == View.VISIBLE) {
                    skillMentionPopup.setVisibility(View.GONE);
                } else {
                    renderSkillMentionPopup("");
                }
            });
        }
        if (chatInput == null) return;
        chatInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (s == null) return;
                String txt = s.toString();
                int cursor = Math.max(0, chatInput.getSelectionStart());
                if (cursor > txt.length()) cursor = txt.length();
                String beforeCursor = txt.substring(0, cursor);
                int atIdx = beforeCursor.lastIndexOf('@');
                if (atIdx >= 0 && (atIdx == 0 || Character.isWhitespace(beforeCursor.charAt(atIdx - 1)))) {
                    String query = beforeCursor.substring(atIdx + 1);
                    if (!query.contains(" ") && !query.contains("\n")) {
                        renderSkillMentionPopup(query);
                        return;
                    }
                }
                if (skillMentionPopup != null) skillMentionPopup.setVisibility(View.GONE);
            }
        });
    }

    void renderSkillMentionPopup(String filter) {
        Context ctx = getContext();
        if (ctx == null || skillMentionPopup == null || skillMentionList == null) return;
        java.util.ArrayList<String[]> skills = new java.util.ArrayList<>();
        for (com.ilmi.termon.agent.CustomSkillStore.CustomSkill cs : com.ilmi.termon.agent.CustomSkillStore.list(ctx)) {
            skills.add(new String[]{cs.tag, cs.title, "Custom"});
        }
        skills.add(new String[]{"@remotion", Lang.t(ctx, "React Animated Video (Remotion)", "Video Animasi React (Remotion)"), ""});
        skills.add(new String[]{"@storyboard", Lang.t(ctx, "Script, 3-Second Hook & Timing", "Naskah, Hook 3 Detik & Timing"), ""});
        skills.add(new String[]{"@motion-html", "Motion Graphics HTML5 (Live Preview)", ""});
        skills.add(new String[]{"@ffmpeg", Lang.t(ctx, "Precision FFmpeg Video Edit Script", "Skrip Edit Video FFmpeg Presisi"), ""});
        skills.add(new String[]{"@scroll-craft", Lang.t(ctx, "Premium Web Scroll Animation", "Animasi Scroll Web Premium"), ""});
        skills.add(new String[]{"@ui", Lang.t(ctx, "Clean UI Design & Audit", "Desain & Audit UI Bersih"), ""});
        skills.add(new String[]{"@debug", Lang.t(ctx, "Deep Bug Trace & Fix", "Lacak & Perbaiki Bug Mendalam"), ""});
        skills.add(new String[]{"@audit", Lang.t(ctx, "Code Security & Performance Audit", "Audit Keamanan & Performa Kode"), ""});
        String q = filter == null ? "" : filter.toLowerCase(Locale.US).trim();
        skillMentionList.removeAllViews();
        float d = ctx.getResources().getDisplayMetrics().density;
        int shown = 0;
        for (String[] sk : skills) {
            if (!q.isEmpty() && !sk[0].toLowerCase(Locale.US).contains(q) && !sk[1].toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Math.round(14 * d), Math.round(10 * d), Math.round(14 * d), Math.round(10 * d));
            android.util.TypedValue outVal = new android.util.TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outVal, true);
            row.setBackgroundResource(outVal.resourceId);

            LinearLayout top = new LinearLayout(ctx);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(android.view.Gravity.CENTER_VERTICAL);

            TextView tvTag = new TextView(ctx);
            tvTag.setText(sk[0]);
            tvTag.setTextColor(ContextCompat.getColor(ctx, R.color.accent));
            tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvTag.setTypeface(null, Typeface.BOLD);
            android.graphics.drawable.GradientDrawable tagBg = new android.graphics.drawable.GradientDrawable();
            tagBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
            tagBg.setCornerRadius(6f * d);
            tvTag.setBackground(tagBg);
            tvTag.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
            top.addView(tvTag);

            if ("Custom".equals(sk[2])) {
                TextView tvModel = new TextView(ctx);
                tvModel.setText("Custom");
                tvModel.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                tvModel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                tvModel.setGravity(android.view.Gravity.END);
                tvModel.setLayoutParams(mlp);
                top.addView(tvModel);
            }
            row.addView(top);

            TextView tvDesc = new TextView(ctx);
            tvDesc.setText(sk[1]);
            tvDesc.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvDesc.setPadding(0, Math.round(2 * d), 0, 0);
            row.addView(tvDesc);

            final String tagInsert = sk[0];
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (chatInput != null) {
                    String cur = chatInput.getText() != null ? chatInput.getText().toString() : "";
                    int cursor = Math.max(0, chatInput.getSelectionStart());
                    if (cursor > cur.length()) cursor = cur.length();
                    String before = cur.substring(0, cursor);
                    String after = cur.substring(cursor);
                    int atIdx = before.lastIndexOf('@');
                    String updated;
                    int newPos;
                    if (atIdx >= 0 && (atIdx == 0 || Character.isWhitespace(before.charAt(atIdx - 1))) && !before.substring(atIdx).contains(" ")) {
                        updated = before.substring(0, atIdx) + tagInsert + " " + after;
                        newPos = atIdx + tagInsert.length() + 1;
                        chatInput.setText(updated);
                        chatInput.setSelection(Math.min(newPos, updated.length()));
                    } else {
                        boolean hasTagToken = java.util.regex.Pattern.compile("(^|\\s)" + java.util.regex.Pattern.quote(tagInsert) + "(\\s|$)").matcher(cur).find();
                        if (!hasTagToken) {
                            String sep = (before.isEmpty() || before.endsWith(" ")) ? "" : " ";
                            updated = before + sep + tagInsert + " " + after;
                            newPos = before.length() + sep.length() + tagInsert.length() + 1;
                            chatInput.setText(updated);
                            chatInput.setSelection(Math.min(newPos, updated.length()));
                        }
                    }
                }
                skillMentionPopup.setVisibility(View.GONE);
            });
            if (shown > 0) {
                View div = new View(ctx);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.75f * d)));
                dlp.setMargins(Math.round(14 * d), 0, Math.round(14 * d), 0);
                div.setLayoutParams(dlp);
                div.setBackgroundColor(ContextCompat.getColor(ctx, R.color.card3));
                skillMentionList.addView(div);
            }
            skillMentionList.addView(row);
            shown++;
        }
        if (shown > 0) {
            View scrollParent = (View) skillMentionList.getParent();
            if (scrollParent instanceof android.widget.ScrollView) {
                android.graphics.Rect visFrame = new android.graphics.Rect();
                View rootView = getView();
                if (rootView != null) rootView.getWindowVisibleDisplayFrame(visFrame);
                int visH = visFrame.height() > 0 ? visFrame.height() : ctx.getResources().getDisplayMetrics().heightPixels;
                int maxScrollPx = Math.min(Math.round(210f * d), Math.round(visH * 0.28f));
                int widthSpec = View.MeasureSpec.makeMeasureSpec(Math.max(1, ctx.getResources().getDisplayMetrics().widthPixels - Math.round(24f * d)), View.MeasureSpec.AT_MOST);
                int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                skillMentionList.measure(widthSpec, heightSpec);
                int targetH = skillMentionList.getMeasuredHeight() > maxScrollPx ? maxScrollPx : ViewGroup.LayoutParams.WRAP_CONTENT;
                ViewGroup.LayoutParams slp = scrollParent.getLayoutParams();
                if (slp != null && slp.height != targetH) {
                    slp.height = targetH;
                    scrollParent.setLayoutParams(slp);
                }
            }
            boolean wasHidden = skillMentionPopup.getVisibility() != View.VISIBLE;
            skillMentionPopup.setVisibility(View.VISIBLE);
            if (wasHidden && AnimationHelper.animationsEnabled()) {
                skillMentionPopup.setAlpha(0f);
                skillMentionPopup.setTranslationY(8f * d);
                skillMentionPopup.animate().alpha(1f).translationY(0f).setDuration(180L)
                    .setInterpolator(EASE_OUT).start();
            }
        } else {
            skillMentionPopup.setVisibility(View.GONE);
        }
    }

    void showCustomSkillManagerSheet() { sheetsController.showCustomSkillManagerSheet(); }
    void postUi(Runnable action) {
        if (action == null) return;
        mainHandler.post(() -> {
            if (!isAdded() || getView() == null) return;
            android.app.Activity act = getActivity();
            if (act == null || act.isFinishing() || act.isDestroyed()) return;
            action.run();
        });
    }

    @Override
    public void onStop() {
        super.onStop();
        stopTtsPlayback();
        if (chatAdapter != null) chatAdapter.stopVoiceNotePlayback();
        cancelVoiceNoteRecording();
        mainHandler.removeCallbacks(sensorUpdateRunnable);
        try { SensorFusion.getInstance().stopListening(); } catch (Throwable ignored) {}
    }

    BottomSheetDialog trackDialog(BottomSheetDialog dlg) {
        trackGenericDialog(dlg);
        return dlg;
    }

    void trackGenericDialog(android.app.Dialog dlg) {
        if (dlg != null) {
            java.util.Iterator<android.app.Dialog> it = activeDialogs.iterator();
            while (it.hasNext()) {
                android.app.Dialog cur = it.next();
                if (cur == null || !cur.isShowing()) it.remove();
            }
            activeDialogs.add(dlg);
            dlg.setOnDismissListener(d -> activeDialogs.remove(dlg));
        }
    }

    void dismissTrackedDialogs() {
        for (android.app.Dialog dlg : new ArrayList<>(activeDialogs)) {
            if (dlg != null) {
                try { if (dlg.isShowing()) dlg.dismiss(); } catch (Throwable ignored) {}
            }
        }
        activeDialogs.clear();
    }

    @Override
    public void onDestroyView() {
        com.ilmi.termon.agent.SentinelPolicy.clearConfirmationHandler(sentinelHandler);
        if (activeSentinelDialog != null) {
            try { activeSentinelDialog.dismiss(); } catch (Throwable ignored) {}
            activeSentinelDialog = null;
        }
        streamCancelled = true;
        activeRequestSeq.incrementAndGet();
        activeStreamTick = null;
        activeStreamingPos = -1;
        dismissTrackedDialogs();
        cancelActiveWhisperConnection();
        AgentBrain.cancelActiveRequest();
        try { SensorFusion.getInstance().stopListening(); } catch (Throwable ignored) {}
        stopTtsPlayback();
        if (chatAdapter != null) {
            chatAdapter.hideTyping();
            chatAdapter.stopVoiceNotePlayback();
        }
        cancelVoiceNoteRecording();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroyView();
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
            tts = null;
            ttsReady = false;
        }
        if (enhancePulse != null) {
            enhancePulse.cancel();
            enhancePulse = null;
        }
    }

    void generateImageFromPrompt(String prompt) {
        Context ctx = getContext();
        if (ctx == null) return;
        final long myReqSeq = activeRequestSeq.incrementAndGet();
        streamCancelled = false;
        chatInput.setText("");
        chatAdapter.addMessage(prompt, true);
        chatAdapter.showTyping(); chatAdapter.setTypingStatus(Lang.t(getContext(), "Generating image...", "Membuat gambar..."));
        setBusyMode(true);
        scrollChatToExactBottom();
        final Context appCtx = ctx.getApplicationContext();
        Thread imgThread = new Thread(() -> {
            java.io.File out = null;
            String err = "";
            try {
                com.ilmi.termon.ai.WorkerAI wai = new com.ilmi.termon.ai.WorkerAI(appCtx);
                out = wai.generateImageToFile(appCtx, prompt);
                err = wai.getLastProviderError();
            } catch (Throwable t) {
                err = t.getMessage() != null ? t.getMessage() : "Error";
            }
            final java.io.File finalOut = out;
            final String finalErr = err;
            postUi(() -> {
                if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                chatAdapter.hideTyping();
                setBusyMode(false);
                AIConfig.IMAGE_GEN_MODE = false;
                if (chatInput != null) chatInput.setHint(Lang.t(getContext(), "Write a message...", "Tulis pesan..."));
                refreshFeatureChipBar();
                if (finalOut != null && finalOut.exists()) {
                    chatAdapter.addMessage(Lang.t(getContext(), "Image generated.", "Gambar selesai dibuat."), false, Lang.t(getContext(), "Generating image", "Membuat gambar"), finalOut.getName());
                } else {
                    String msg = (finalErr != null && !finalErr.isEmpty()) ? finalErr : Lang.t(getContext(), "Failed to generate image. Make sure the selected Model supports image generation.", "Gagal membuat gambar. Pastikan Model yang dipilih mendukung gambar.");
                    chatAdapter.addMessage(msg, false);
                }
                scrollChatToExactBottom();
            });
        });
        imgThread.setDaemon(true);
        imgThread.start();
    }

    void maybePromptTermuxForDeepMode() {
        Context ctx = getContext();
        if (ctx == null || !isAdded()) return;
        if (termuxPromptDismissedSession) return;
        if (termuxPromptDialog != null && termuxPromptDialog.isShowing()) return;
        android.content.SharedPreferences tp = ctx.getSharedPreferences("termon_ai_prefs", Context.MODE_PRIVATE);
        if (tp.getBoolean("termux_prompt_never_ask", false)) return;
        if (!com.ilmi.termon.agent.TermuxBridge.isTermuxInstalled(ctx)) return;
        if (com.ilmi.termon.agent.TermuxBridge.hasRunCommandPermission(ctx)) return;
        float d = ctx.getResources().getDisplayMetrics().density;
        android.app.Dialog dlg = new android.app.Dialog(ctx);
        termuxPromptDialog = dlg;
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(20 * d), Math.round(20 * d), Math.round(16 * d));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(20f * d);
        bg.setColor(ContextCompat.getColor(ctx, R.color.card));
        bg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
        box.setBackground(bg);

        TextView title = new TextView(ctx);
        title.setText(Lang.t(ctx, "Enable Termux in Deep Mode?", "Aktifkan Termux di Mode Deep?"));
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        box.addView(title);

        TextView body = new TextView(ctx);
        body.setText(Lang.t(ctx,
            "Allow Termon to run safe isolated commands in Termux ($HOME/.termon_work) so Deep Mode can install missing packages (pkg/pip/npm) and run real code tests without root.",
            "Izinkan Termon menjalankan perintah terisolasi di Termux ($HOME/.termon_work) agar Mode Deep bisa install tool yang kurang (pkg/pip/npm) dan menguji kode secara nyata tanpa root."));
        body.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
        body.setLineSpacing(0f, 1.35f);
        body.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        body.setPadding(0, Math.round(10 * d), 0, Math.round(12 * d));
        box.addView(body);

        LinearLayout setupRow = new LinearLayout(ctx);
        setupRow.setOrientation(LinearLayout.HORIZONTAL);
        setupRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        setupRow.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(10 * d), Math.round(10 * d));
        setupRow.setMinimumHeight(Math.round(56 * d));
        setupRow.setClickable(true);
        setupRow.setFocusable(true);
        AnimationHelper.attachPressScale(setupRow);
        android.graphics.drawable.GradientDrawable cmdBg = new android.graphics.drawable.GradientDrawable();
        cmdBg.setCornerRadius(12f * d);
        cmdBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
        cmdBg.setStroke(Math.max(1, Math.round(1f * d)), ContextCompat.getColor(ctx, R.color.stroke));
        setupRow.setBackground(cmdBg);

        LinearLayout setupTextCol = new LinearLayout(ctx);
        setupTextCol.setOrientation(LinearLayout.VERTICAL);
        setupTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView setupLbl = new TextView(ctx);
        setupLbl.setText(Lang.t(ctx, "Enable allow-external-apps", "Aktifkan allow-external-apps"));
        setupLbl.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        setupLbl.setTypeface(null, Typeface.BOLD);
        setupLbl.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        setupLbl.setPadding(0, 0, Math.round(8 * d), 0);
        setupTextCol.addView(setupLbl);

        TextView setupSub = new TextView(ctx);
        setupSub.setText("~/.termux/termux.properties");
        setupSub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f);
        setupSub.setTypeface(Typeface.MONOSPACE);
        setupSub.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
        setupSub.setSingleLine(true);
        setupSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        setupSub.setPadding(0, Math.round(2 * d), Math.round(8 * d), 0);
        setupTextCol.addView(setupSub);

        TextView setupPill = new TextView(ctx);
        setupPill.setText(Lang.t(ctx, "Copy & Open", "Salin & Buka"));
        setupPill.setSingleLine(true);
        setupPill.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
        setupPill.setTypeface(null, Typeface.BOLD);
        setupPill.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        setupPill.setGravity(android.view.Gravity.CENTER);
        setupPill.setMinHeight(Math.round(36 * d));
        setupPill.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
        android.graphics.drawable.GradientDrawable pillBg = new android.graphics.drawable.GradientDrawable();
        pillBg.setCornerRadius(10f * d);
        pillBg.setColor(ContextCompat.getColor(ctx, R.color.card));
        pillBg.setStroke(Math.max(1, Math.round(1f * d)), ContextCompat.getColor(ctx, R.color.stroke));
        setupPill.setBackground(pillBg);

        setupRow.addView(setupTextCol);
        setupRow.addView(setupPill);
        setupRow.setContentDescription(Lang.t(ctx, "Copy allow-external-apps setup command and open Termux", "Salin perintah allow-external-apps lalu buka Termux"));
        setupRow.setOnClickListener(v -> {
            boolean copied = false;
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("termux_setup", com.ilmi.termon.agent.TermuxBridge.ALLOW_EXTERNAL_SETUP_CMD));
                    copied = true;
                }
            } catch (Throwable ignored) {}
            boolean opened = false;
            try {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(com.ilmi.termon.agent.TermuxBridge.TERMUX_PKG);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                    opened = true;
                }
            } catch (Throwable ignored) {}
            String toastMsg;
            if (copied && opened) {
                toastMsg = Lang.t(ctx, "Copied. Paste in Termux and press Enter.", "Disalin. Tempel di Termux lalu tekan Enter.");
            } else if (copied) {
                toastMsg = Lang.t(ctx, "Command copied. Open Termux manually and paste.", "Perintah disalin. Buka Termux manual lalu tempel.");
            } else if (opened) {
                toastMsg = Lang.t(ctx, "Termux opened, but clipboard copy failed.", "Termux dibuka, tapi gagal menyalin perintah.");
            } else {
                toastMsg = Lang.t(ctx, "Could not copy command or open Termux.", "Gagal menyalin perintah maupun membuka Termux.");
            }
            Toast.makeText(ctx, toastMsg, Toast.LENGTH_LONG).show();
        });
        box.addView(setupRow);

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        actions.setPadding(0, Math.round(16 * d), 0, 0);

        TextView btnLater = new TextView(ctx);
        btnLater.setText(Lang.t(ctx, "Later", "Nanti"));
        btnLater.setMaxLines(2);
        btnLater.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
        btnLater.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        btnLater.setPadding(Math.round(14 * d), Math.round(10 * d), Math.round(14 * d), Math.round(10 * d));
        btnLater.setMinHeight(Math.round(48 * d));
        btnLater.setGravity(android.view.Gravity.CENTER);
        btnLater.setClickable(true);
        btnLater.setFocusable(true);
        AnimationHelper.attachPressScale(btnLater);
        btnLater.setOnClickListener(v -> {
            termuxPromptDismissedSession = true;
            dlg.dismiss();
        });
        actions.addView(btnLater);

        TextView btnAllow = new TextView(ctx);
        btnAllow.setText(Lang.t(ctx, "Allow Termux", "Izinkan Termux"));
        btnAllow.setMaxLines(2);
        btnAllow.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
        btnAllow.setTypeface(null, Typeface.BOLD);
        btnAllow.setTextColor(ContextCompat.getColor(ctx, R.color.bg));
        btnAllow.setPadding(Math.round(16 * d), Math.round(10 * d), Math.round(16 * d), Math.round(10 * d));
        btnAllow.setMinHeight(Math.round(48 * d));
        btnAllow.setGravity(android.view.Gravity.CENTER);
        btnAllow.setClickable(true);
        btnAllow.setFocusable(true);
        AnimationHelper.attachPressScale(btnAllow);
        android.graphics.drawable.GradientDrawable allowBg = new android.graphics.drawable.GradientDrawable();
        allowBg.setCornerRadius(12f * d);
        allowBg.setColor(ContextCompat.getColor(ctx, R.color.text));
        btnAllow.setBackground(allowBg);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMarginStart(Math.round(8 * d));
        btnAllow.setLayoutParams(alp);
        btnAllow.setOnClickListener(v -> {
            dlg.dismiss();
            try {
                requestPermissions(new String[]{com.ilmi.termon.agent.TermuxBridge.PERMISSION_RUN_COMMAND}, 9142);
            } catch (Throwable t) {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()));
                    startActivity(i);
                } catch (Throwable ignored) {}
            }
        });
        actions.addView(btnAllow);
        box.addView(actions);

        TextView btnNever = new TextView(ctx);
        btnNever.setText(Lang.t(ctx, "Don't ask again", "Jangan tanya lagi"));
        btnNever.setSingleLine(true);
        btnNever.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
        btnNever.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
        btnNever.setPadding(Math.round(4 * d), Math.round(6 * d), Math.round(4 * d), Math.round(2 * d));
        btnNever.setMinHeight(Math.round(48 * d));
        btnNever.setGravity(android.view.Gravity.CENTER);
        btnNever.setClickable(true);
        btnNever.setFocusable(true);
        AnimationHelper.attachPressScale(btnNever);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.gravity = android.view.Gravity.END;
        nlp.topMargin = Math.round(2 * d);
        btnNever.setLayoutParams(nlp);
        btnNever.setOnClickListener(v -> {
            tp.edit().putBoolean("termux_prompt_never_ask", true).apply();
            dlg.dismiss();
        });
        box.addView(btnNever);

        android.widget.ScrollView sv = new android.widget.ScrollView(ctx);
        sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        sv.addView(box);
        dlg.setContentView(sv);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            dlg.getWindow().setLayout(Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.90f), LinearLayout.LayoutParams.WRAP_CONTENT);
        }
        trackGenericDialog(dlg);
        dlg.setOnDismissListener(d2 -> {
            activeDialogs.remove(dlg);
            if (termuxPromptDialog == dlg) termuxPromptDialog = null;
        });
        dlg.show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults != null && grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (requestCode == 9142) {
            Context ctx = getContext();
            if (ctx == null || !isAdded()) return;
            if (granted) {
                Toast.makeText(ctx, Lang.t(ctx, "Termux access enabled for Deep Mode", "Akses Termux aktif untuk Mode Deep"), Toast.LENGTH_SHORT).show();
            } else if (!shouldShowRequestPermissionRationale(com.ilmi.termon.agent.TermuxBridge.PERMISSION_RUN_COMMAND)) {
                Toast.makeText(ctx, Lang.t(ctx, "Enable 'Run commands in Termux' under App Settings -> Permissions", "Aktifkan izin 'Run commands in Termux' di Info Aplikasi -> Izin"), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == 4102) {
            if (granted && isAdded()) {
                startVoiceNoteRecording();
            }
        }
    }

    void bindStudioTopicCard(View card, String modeKey, String label, String hintText, int bgTint, int accentColor) {
        if (card == null) return;
        AnimationHelper.attachPressScale(card);
        card.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            enterStudioMode(modeKey, label, hintText, bgTint, accentColor);
        });
    }

    void enterStudioMode(String modeKey, String label, String hintText, int bgTint, int accentColor) {
        activeStudioKey = "";
        AgentBrain.ACTIVE_STUDIO_MODE = "";
        if (studioModeBanner != null) studioModeBanner.setVisibility(View.GONE);
        if (chatInput != null) {
            if (hintText != null && !hintText.isEmpty()) chatInput.setHint(hintText);
            chatInput.requestFocus();
        }
    }

    void exitStudioMode() {
        activeStudioKey = "";
        AgentBrain.ACTIVE_STUDIO_MODE = "";
        if (headerCardRef != null && getContext() != null) {
            headerCardRef.setBackgroundColor(ContextCompat.getColor(getContext(), R.color.bg));
        }
        if (chatInput != null) chatInput.setHint(Lang.t(getContext(), "Write a message...", "Tulis pesan..."));
        if (studioModeBanner != null) studioModeBanner.setVisibility(View.GONE);
        if (chipActiveMode != null) {
            chipActiveMode.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                showAiToolsSheet();
            });
        }
        refreshFeatureChipBar();
        if (chatAdapter != null && chatAdapter.getItemCount() == 0) {
            if (chatList != null) chatList.setVisibility(View.GONE);
            if (welcomeContainer != null) {
                welcomeContainer.setVisibility(View.VISIBLE);
                welcomeContainer.bringToFront();
            }
        }
    }

    void recordTaskMacroPhase(String rawStep) {
        if (rawStep == null) return;
        String low = rawStep.toLowerCase(java.util.Locale.ROOT);
        if (low.startsWith("berpikir:")) return;
        String phase;
        if (low.contains("membungkus") || (low.contains("zip") && !low.contains("unzip"))) {
            phase = Lang.t(getContext(), "Packaging & preparing final files", "Membungkus & menyiapkan file akhir");
        } else if (low.contains("uji kode") || low.contains("check_code") || low.contains("review") || low.contains("audit") || low.contains("rollback")) {
            phase = Lang.t(getContext(), "Auditing, checking syntax & finding root bugs", "Audit, cek syntax & cari akar bug");
        } else if (low.contains("tulis") || low.contains("patch") || low.contains("write") || low.contains("menyusun")) {
            phase = Lang.t(getContext(), "Writing & updating code", "Menulis & memperbarui kode");
        } else {
            phase = Lang.t(getContext(), "Reading & mapping project files", "Membaca & memetakan file proyek");
        }
        if (liveTaskSteps.isEmpty() || !liveTaskSteps.get(liveTaskSteps.size() - 1).equals(phase)) {
            if (!liveTaskSteps.contains(phase)) {
                liveTaskSteps.add(phase);
            } else {
                liveTaskSteps.remove(phase);
                liveTaskSteps.add(phase);
            }
        }
    }

    void refreshContextRing() {
        if (ctxRingView == null) return;
        AgentBrain.ContextSnapshot cs = AgentBrain.getContextSnapshot();
        if (ctxRingView.getVisibility() != View.VISIBLE) {
            ctxRingView.setVisibility(View.VISIBLE);
        }
        if (cs == null || cs.usedTokens <= 0) {
            ctxRingView.setPercent(0, false);
            return;
        }
        ctxRingView.setPercent(cs.percent, true);
    }

    void showTaskProgressSheet() { sheetsController.showTaskProgressSheet(); }
}
