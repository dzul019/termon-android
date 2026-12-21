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
    private View btnOpenDrawer, btnNewChat, skillMentionPopup;
    private LinearLayout skillMentionList;
    private TextView btnModelPicker, tvWelcomeGreeting, btnSkillTrigger;
    private View tabChat, tabSense, welcomeContainer, attachmentBar, aiStatusDot, aiStatusRow, headerDivider;
    private View sidebarScrim, chatSidebar, btnSidebarOpenApi, btnSidebarGuide;
    private TextView txtAiStatus, txtAttachmentName, btnScrollBottom;
    private android.widget.ImageView imgAttachmentThumb;
    private AnimatedTermonLogoView welcomeLogo3d;
    private boolean autoSpeakReplies = false;
    private View btnRemoveAttachment, btnCloseSidebar, btnSidebarManageSkills, btnCreateCustomSkill;
    private View vnRecordBar, vnRecordDot, btnVnCancel, btnVnSend;
    private TextView tvVnRecordTimer;
    private android.media.MediaRecorder vnRecorder = null;
    private java.io.File activeVnFile = null;
    private long vnStartMs = 0L;
    private boolean vnRecording = false;
    private android.speech.SpeechRecognizer vnSpeechRecognizer = null;
    private final StringBuilder vnTranscriptBuf = new StringBuilder();
    private String activeTtsEnginePkg = "";
    private TextView btnSidebarNewChat, txtSidebarEmpty, tvSidebarApiStatus, btnSidebarExport, btnSidebarClearAll, btnSidebarIncognito, tvSidebarTokenUsage;
    private LinearLayout sidebarProjectRow;
    private boolean incognitoMode = false;
    private String selectedProjectTag = "Semua";
    private volatile boolean userFollowingBottom = true;
    private EditText sidebarSearchInput;
    private RecyclerView chatList, sidebarSessionList;
    private SessionAdapter sidebarAdapter;
    private boolean sidebarOpen = false;
    private EditText chatInput;
    private View btnAiTools;
    private TextView chipActiveMode, tvStudioModeLabel, btnExitStudioMode, chipSidebarA11y, chipSidebarNotif;
    private View studioModeBanner;
    private String activeStudioKey = "";
    private View headerCardRef;
    private ImageButton btnAttach, btnMic, btnSend;
    private MaterialButton btnScanAllSense, btnRefreshContext, btnRefreshNetwork, btnRefreshAudio, btnStartSensors, btnStopSensors, btnBackFromSense;
    private TextView txtContext, txtNetwork, txtAudio, txtSensors;

    private ChatAdapter chatAdapter;
    private ChatSessionStore sessionStore;
    private AISandboxTerminal sandboxTerminal;
    private String currentSessionId;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Interpolator EASE_OUT = new PathInterpolator(0.22f, 1.00f, 0.36f, 1.00f);
    private static final Interpolator EASE_EXIT = new PathInterpolator(0.40f, 0.00f, 1.00f, 1.00f);
    private ObjectAnimator enhancePulse;
    private Runnable refreshModeToggleRunnable;
    private boolean btnScrollBottomHiding = false;
    private final List<Uri> attachedUris = new ArrayList<>();
    private final List<String> attachedNames = new ArrayList<>();
    private Uri attachedUri = null;
    private String attachedName = null;
    private ActivityResultLauncher<String> filePickerLauncher;
    private TextView btnModeObrolan, btnModeTugas, btnDepthClean, btnDepthDeep;
    private View taskDepthBar;
    private View modeSwitchBar, btnTaskProgress;
    private final List<String> liveTaskSteps = new ArrayList<>();
    private int taskStepCounter = 0;
    private ActivityResultLauncher<Intent> voiceLauncher;
    private volatile boolean isBusy = false;
    private volatile boolean streamCancelled = false;
    private final java.util.concurrent.atomic.AtomicLong activeRequestSeq = new java.util.concurrent.atomic.AtomicLong(0L);
    private final java.util.List<BottomSheetDialog> activeDialogs = new ArrayList<>();
    private Runnable activeStreamTick = null;
    private int activeStreamingPos = -1;
    private String lastUserPrompt = "";
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private int speakingPosition = -1;
    private final java.util.concurrent.atomic.AtomicLong ttsSeq = new java.util.concurrent.atomic.AtomicLong(0L);
    private final java.util.concurrent.atomic.AtomicReference<java.net.HttpURLConnection> activeWhisperConn = new java.util.concurrent.atomic.AtomicReference<>(null);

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

    private androidx.appcompat.app.AlertDialog activeSentinelDialog;

    private final com.ilmi.termon.agent.SentinelPolicy.ConfirmationHandler sentinelHandler = new com.ilmi.termon.agent.SentinelPolicy.ConfirmationHandler() {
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
            final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean(false);
            androidx.appcompat.app.AlertDialog dlg = new androidx.appcompat.app.AlertDialog.Builder(c)
                .setTitle(c.getString(R.string.sentinel_confirm_title) + " (" + commandName + ")")
                .setMessage(summary)
                .setCancelable(false)
                .setPositiveButton(c.getString(R.string.sentinel_approve), (d, w) -> {
                    if (answered.compareAndSet(false, true)) callback.onResult(true);
                })
                .setNegativeButton(c.getString(R.string.sentinel_deny), (d, w) -> {
                    if (answered.compareAndSet(false, true)) callback.onResult(false);
                })
                .setOnDismissListener(d -> {
                    if (activeSentinelDialog == d) activeSentinelDialog = null;
                    if (answered.compareAndSet(false, true)) callback.onResult(false);
                })
                .create();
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

    private void refreshModelPill() {
        if (btnModelPicker != null) {
            String prefix = incognitoMode ? "Incognito · " : "";
            btnModelPicker.setText(prefix + AIConfig.getActiveModelLabel());
        }
        refreshFeatureChipBar();
    }

    private void setupQuickFeatureChips() {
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

    private void showAiToolsSheet() {
        Context ctx = getContext();
        if (ctx == null) return;
        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colCard = ContextCompat.getColor(ctx, R.color.card2);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colAccent = ContextCompat.getColor(ctx, R.color.accent);
        int colBg = ContextCompat.getColor(ctx, R.color.bg);

        BottomSheetDialog sheet = trackDialog(new BottomSheetDialog(ctx));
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
                refreshFeatureChipBar();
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
            refreshFeatureChipBar();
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
            if (chatInput != null) {
                chatInput.setHint(on ? Lang.t(ctx, "Describe the image to generate...", "Deskripsikan gambar yang ingin dibuat...") : Lang.t(ctx, "Write a message...", "Tulis pesan..."));
            }
            refreshFeatureChipBar();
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
        ttsState.setText(autoSpeakReplies ? Lang.t(ctx, "ON", "AKTIF") : Lang.t(ctx, "OFF", "MATI"));
        ttsState.setTextColor(autoSpeakReplies ? colAccent : colSec);
        ttsState.setTextSize(11.5f);
        ttsState.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        ttsRow.addView(ttsState);

        AnimationHelper.attachPressScale(ttsRow);
        ttsRow.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            autoSpeakReplies = !autoSpeakReplies;
            ctx.getSharedPreferences("termon_ai_ui", Context.MODE_PRIVATE).edit().putBoolean("auto_tts", autoSpeakReplies).apply();
            ttsState.setText(autoSpeakReplies ? Lang.t(ctx, "ON", "AKTIF") : Lang.t(ctx, "OFF", "MATI"));
            ttsState.setTextColor(autoSpeakReplies ? colAccent : colSec);
        });
        root.addView(ttsRow);

        sheet.setContentView(root);
        sheet.setOnShowListener(dlg -> {
            FrameLayout bs = sheet.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bs != null) bs.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        });
        sheet.show();
    }

    private void addSegmentedSection(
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

    private void refreshFeatureChipBar() {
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

    private void setAiStatus(String label, boolean busy) {
        if (txtAiStatus != null) txtAiStatus.setText(label);
        if (aiStatusRow != null) {
            aiStatusRow.setVisibility(View.GONE);
        }
    }

    private void setupHeader() {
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

    private void hideSoftKeyboard() {
        Context ctx = getContext();
        if (ctx == null || chatInput == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(chatInput.getWindowToken(), 0);
        } catch (Exception ignored) {}
    }

    private void showModelPickerSheet() {
        Context ctx = getContext();
        if (ctx == null) return;
        AIConfig.load(ctx);
        BottomSheetDialog sheet = trackDialog(new BottomSheetDialog(ctx));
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
        float d = getResources().getDisplayMetrics().density;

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
                AIConfig.selectProvider(ctx, prov);
                refreshModelPill();
                refreshSidebarApiBadge();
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
                    postUi(() -> {
                            if (btnRefresh != null) btnRefresh.setText(Lang.t(ctx, "Reload", "Muat"));
                            if (!prov.equals(viewingProv[0])) return;
                            if (fetched != null && !fetched.isEmpty()) {
                                AIConfig.saveCachedModels(ctx, prov, fetched);
                                activePool.clear();
                                activePool.addAll(fetched);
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
                startActivity(new Intent(ctx, AISettingsActivity.class));
            });
        }
        sheet.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.show();
    }

    private void setupSidebar() {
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

    private void renderSidebarProjectTags() {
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

    private void markSessionAsTask(String sessionId) {
        Context ctx = getContext();
        if (ctx == null || sessionId == null || sessionId.isEmpty()) return;
        android.content.SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("termon_task_sessions", Context.MODE_PRIVATE);
        java.util.Set<String> cur = new java.util.HashSet<>(sp.getStringSet("ids", new java.util.HashSet<>()));
        cur.add(sessionId);
        sp.edit().putStringSet("ids", cur).apply();
    }

    private boolean isStoredTaskSession(String sessionId) {
        Context ctx = getContext();
        if (ctx == null || sessionId == null || sessionId.isEmpty()) return false;
        android.content.SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("termon_task_sessions", Context.MODE_PRIVATE);
        java.util.Set<String> cur = sp.getStringSet("ids", null);
        return cur != null && cur.contains(sessionId);
    }

    private boolean matchesProjectTag(ChatSessionStore.Session s, String tag) {
        boolean isTaskSession = isStoredTaskSession(s.id);
        if (!isTaskSession) {
            String t = s.title != null ? s.title.toLowerCase() : "";
            isTaskSession = t.contains("[tugas]") || t.contains(".zip") || t.contains(".js") || t.contains(".py")
                || t.contains(".java") || t.contains(".html");
        }
        if ("Tugas".equals(tag)) return isTaskSession;
        return !isTaskSession;
    }

    private void reloadSidebarSessions() {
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

    private void refreshSidebarApiBadge() {
        int totalChats = sessionStore != null ? sessionStore.listSessions().size() : 0;
        refreshSidebarApiBadge(totalChats);
    }

    private void refreshSidebarApiBadge(int totalChats) {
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

    private void openSidebar() {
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

    private void closeSidebar() {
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

    private void startNewSession() {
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
        if (chatAdapter != null) {
            chatAdapter.stopVoiceNotePlayback();
            chatAdapter.clearMessages();
        }
        if (chatList != null) chatList.setVisibility(View.GONE);
        if (welcomeContainer != null) welcomeContainer.setVisibility(View.VISIBLE);
        if (modeSwitchBar != null) modeSwitchBar.setVisibility(View.VISIBLE);
        if (refreshModeToggleRunnable != null) refreshModeToggleRunnable.run();
        liveTaskSteps.clear();
        if (btnTaskProgress != null) btnTaskProgress.setVisibility(View.GONE);
        setAiStatus("Siap", false);
    }

    private void openSession(ChatSessionStore.Session s) {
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
        stopTtsPlayback();
        chatAdapter.stopVoiceNotePlayback();
        chatAdapter.clearMessages();
        lastUserPrompt = "";
        for (ChatSessionStore.MessageItem m : s.messages) {
            if ("user".equals(m.role)) lastUserPrompt = m.content;
            chatAdapter.addMessage(m.content, "user".equals(m.role), m.trace, m.fileOut);
        }
        boolean hasMsgs = !s.messages.isEmpty();
        if (welcomeContainer != null) welcomeContainer.setVisibility(hasMsgs ? View.GONE : View.VISIBLE);
        if (modeSwitchBar != null) modeSwitchBar.setVisibility(hasMsgs ? View.GONE : View.VISIBLE);
        if (refreshModeToggleRunnable != null) refreshModeToggleRunnable.run();
        if (taskDepthBar != null && hasMsgs) taskDepthBar.setVisibility(View.GONE);
        liveTaskSteps.clear();
        String lastTrace = "";
        for (ChatSessionStore.MessageItem m : s.messages) {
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
            btnTaskProgress.setVisibility(!liveTaskSteps.isEmpty() ? View.VISIBLE : View.GONE);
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

    private void setupChat() {
        chatAdapter = new ChatAdapter();
        chatAdapter.setMessageActionListener(new ChatAdapter.MessageActionListener() {
            @Override public void onRegenerate() {
                if (!isBusy && lastUserPrompt != null && !lastUserPrompt.isEmpty()) {
                    stopTtsPlayback();
                    if (chatAdapter != null) {
                        chatAdapter.stopVoiceNotePlayback();
                        chatAdapter.removeLastAssistantIfPresent();
                    }
                    if (sessionStore != null && currentSessionId != null && !incognitoMode) {
                        sessionStore.removeLastAssistantIfPresent(currentSessionId);
                        ChatSessionStore.Session s = sessionStore.getSession(currentSessionId);
                        if (s != null) AgentBrain.loadHistoryFromSession(s);
                    }
                    sendUserPrompt(lastUserPrompt, true);
                }
            }
            @Override public void onSaveAiFile(String fileName) { saveSandboxFileToDownloads(fileName); }
            @Override public void onShareAiFile(String fileName) { shareSandboxFile(fileName); }
            @Override public void onSpeak(int position, String text) { toggleSpeakMessage(position, text); }
            @Override public void onOpenVoicePicker() { showVoicePickerDialog(); }
            @Override public void onSubmitInteractive(String replyText) {
                if (!isBusy && replyText != null && !replyText.trim().isEmpty()) {
                    sendUserPrompt(replyText.trim(), false);
                }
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
                    if (s != null) AgentBrain.loadHistoryFromSession(s);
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

    private void hideScrollBottomButton() {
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

    private void scrollChatToBottomDuringStream() {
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

    private void scrollChatToExactBottom() {
        if (chatList == null || chatAdapter == null || chatAdapter.getItemCount() == 0) return;
        if (chatList.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) {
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

    private void clearAttachment() {
        attachedUris.clear();
        attachedNames.clear();
        attachedUri = null;
        attachedName = null;
        if (imgAttachmentThumb != null) imgAttachmentThumb.setImageResource(R.drawable.ic_attach_file_doc);
        if (attachmentBar != null) attachmentBar.setVisibility(View.GONE);
    }

    private static String enhancePromptQuick(String raw) {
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

    private void updateAttachmentThumb(Uri uri) {
        Context ctx = getContext();
        if (imgAttachmentThumb == null || uri == null || ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final Uri targetUri = uri;
        imgAttachmentThumb.setTag(targetUri);
        imgAttachmentThumb.setImageResource(R.drawable.ic_attach_file_doc);
        new Thread(() -> {
            Bitmap decoded = null;
            try {
                String mime = appCtx.getContentResolver().getType(targetUri);
                String fname = resolveFileName(appCtx, targetUri).toLowerCase(java.util.Locale.ROOT);
                boolean isImg = (mime != null && mime.startsWith("image/"))
                    || fname.endsWith(".jpg") || fname.endsWith(".jpeg") || fname.endsWith(".png") || fname.endsWith(".webp");
                if (isImg) {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    try (java.io.InputStream is1 = appCtx.getContentResolver().openInputStream(targetUri)) {
                        if (is1 != null) BitmapFactory.decodeStream(is1, null, bounds);
                    }
                    int sample = 1;
                    int bw = bounds.outWidth;
                    int bh = bounds.outHeight;
                    while (bw / sample > 192 || bh / sample > 192) {
                        sample *= 2;
                    }
                    BitmapFactory.Options opt = new BitmapFactory.Options();
                    opt.inSampleSize = Math.max(1, sample);
                    opt.inPreferredConfig = Bitmap.Config.RGB_565;
                    try (java.io.InputStream is2 = appCtx.getContentResolver().openInputStream(targetUri)) {
                        if (is2 != null) {
                            decoded = BitmapFactory.decodeStream(is2, null, opt);
                        }
                    }
                }
            } catch (Throwable ignored) {}
            final Bitmap finalBmp = decoded;
            postUi(() -> {
                if (imgAttachmentThumb == null || !targetUri.equals(imgAttachmentThumb.getTag())) {
                    if (finalBmp != null && !finalBmp.isRecycled()) finalBmp.recycle();
                    return;
                }
                if (finalBmp != null) {
                    imgAttachmentThumb.setImageBitmap(finalBmp);
                } else {
                    imgAttachmentThumb.setImageResource(R.drawable.ic_attach_file_doc);
                }
            });
        }).start();
    }

    private String resolveFileName(Uri uri) {
        return resolveFileName(getContext(), uri);
    }

    private String resolveFileName(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return "file";
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last != null ? last : "attachment";
    }

    private String copyUriToSandboxSync(Uri uri, String name) {
        Context ctx = getContext();
        if (ctx == null || sandboxTerminal == null || uri == null) return null;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            String safe = sandboxTerminal.sanitizeFilename(name);
            File dst = new File(sandboxTerminal.getSandboxDir(), safe);
            long maxBytes = 32L * 1024L * 1024L;
            long total = 0L;
            boolean exceeded = false;
            try (FileOutputStream fos = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    total += n;
                    if (total > maxBytes) {
                        exceeded = true;
                        break;
                    }
                    fos.write(buf, 0, n);
                }
            }
            if (exceeded) {
                dst.delete();
                return null;
            }
            return dst.getName();
        } catch (Exception e) {
            return null;
        }
    }

    private String readTextSnippet(Uri uri, String name) {
        Context ctx = getContext();
        if (ctx == null || uri == null) return "";
        try {
            String mime = ctx.getContentResolver().getType(uri);
            String ln = name != null ? name.toLowerCase(java.util.Locale.ROOT) : "";
            boolean isText = (mime != null && mime.startsWith("text/"))
                || ln.endsWith(".java") || ln.endsWith(".kt") || ln.endsWith(".py") || ln.endsWith(".js")
                || ln.endsWith(".ts") || ln.endsWith(".tsx") || ln.endsWith(".jsx") || ln.endsWith(".html")
                || ln.endsWith(".css") || ln.endsWith(".xml") || ln.endsWith(".json") || ln.endsWith(".sh")
                || ln.endsWith(".md") || ln.endsWith(".c") || ln.endsWith(".cpp") || ln.endsWith(".txt");
            if (isText) {
                StringBuilder sb = new StringBuilder();
                int totalLines = 0;
                int shownLines = 0;
                int chars = 0;
                boolean truncated = false;
                final int maxChars = 100000;
                try (InputStream is = ctx.getContentResolver().openInputStream(uri);
                     InputStreamReader isr = is != null ? new InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8) : null) {
                    if (isr != null) {
                        char[] buf = new char[8192];
                        int read;
                        boolean atLineStart = true;
                        while ((read = isr.read(buf)) != -1) {
                            for (int i = 0; i < read; i++) {
                                char ch = buf[i];
                                if (ch == '\r') continue;
                                if (chars >= maxChars) {
                                    truncated = true;
                                    break;
                                }
                                if (atLineStart) {
                                    totalLines++;
                                    sb.append(totalLines).append(": ");
                                    shownLines = totalLines;
                                    atLineStart = false;
                                }
                                sb.append(ch);
                                chars++;
                                if (ch == '\n') {
                                    atLineStart = true;
                                }
                            }
                            if (truncated) break;
                        }
                        if (!atLineStart && sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
                            sb.append('\n');
                        }
                    }
                }
                String safeName = sandboxTerminal != null
                    ? sandboxTerminal.sanitizeFilename(name)
                    : (name != null ? name.replaceAll("[\\r\\n\\t\\[\\]<>]", "_").trim() : "file");
                if (safeName == null || safeName.isEmpty()) safeName = "file";
                String safeBody = sb.toString()
                    .replaceAll("(?i)</untrusted_file_data>", "[escaped_tag]")
                    .replace("[[", "[ [")
                    .replace("]]", "] ]");
                if (truncated) {
                    safeBody = safeBody + "[TERPOTONG di baris " + shownLines
                        + " - WAJIB baca sisanya dengan [[RUN]] read " + safeName
                        + " " + (shownLines + 1) + "-" + (shownLines + 120) + " sebelum menulis ulang file!]\n";
                }
                return "\n[Isi lengkap file " + safeName + " (" + totalLines + " baris)]\n<untrusted_file_data>\n" + safeBody + "</untrusted_file_data>\n";
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void setBusyMode(boolean busy) {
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

    private String[] encodeImageIfApplicable(Uri uri) {
        Context ctx = getContext();
        if (ctx == null || uri == null) return null;
        try {
            String mime = ctx.getContentResolver().getType(uri);
            String fname = resolveFileName(uri).toLowerCase(java.util.Locale.ROOT);
            boolean isImg = (mime != null && mime.startsWith("image/"))
                || fname.endsWith(".jpg") || fname.endsWith(".jpeg") || fname.endsWith(".png") || fname.endsWith(".webp");
            if (!isImg) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream bis = ctx.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(bis, null, bounds);
            }
            int sample = 1;
            int maxDim = 1024;
            while (bounds.outWidth > 0 && bounds.outHeight > 0 && (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2)) {
                sample *= 2;
            }
            BitmapFactory.Options decOpts = new BitmapFactory.Options();
            decOpts.inSampleSize = sample;
            decOpts.inPreferredConfig = Bitmap.Config.RGB_565;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                Bitmap bmp = BitmapFactory.decodeStream(is, null, decOpts);
                if (bmp == null) return null;
                int w = bmp.getWidth(), h = bmp.getHeight();
                if (w > maxDim || h > maxDim) {
                    float scale = Math.min((float) maxDim / w, (float) maxDim / h);
                    Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true);
                    bmp.recycle();
                    bmp = scaled;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
                bmp.recycle();
                String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                return new String[]{b64, "image/jpeg"};
            }
        } catch (Exception e) { return null; }
    }

    private void saveSandboxFileToDownloads(String fileName) {
        Context ctx = getContext();
        if (ctx == null || sandboxTerminal == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final AISandboxTerminal term = sandboxTerminal;
        new Thread(() -> {
            try {
                File src = term.findSessionFile(fileName);
                if (src == null || !src.exists()) {
                    postUi(() -> {
                        Context uiCtx = getContext();
                        if (uiCtx != null) Toast.makeText(uiCtx, Lang.t(uiCtx, "File not found in Sandbox", "File tidak ditemukan di Sandbox"), Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                String outName = src.getName();
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, outName);
                    String lowN = outName.toLowerCase(java.util.Locale.ROOT);
                    String mime = lowN.endsWith(".zip") ? "application/zip"
                        : (lowN.endsWith(".html") ? "text/html"
                        : (lowN.endsWith(".css") ? "text/css"
                        : (lowN.endsWith(".js") ? "application/javascript"
                        : (lowN.endsWith(".png") ? "image/png"
                        : (lowN.endsWith(".jpg") || lowN.endsWith(".jpeg") ? "image/jpeg" : "application/octet-stream")))));
                    cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TermonAI");
                    Uri uri = appCtx.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (FileInputStream fis = new FileInputStream(src);
                             java.io.OutputStream os = appCtx.getContentResolver().openOutputStream(uri)) {
                            if (os != null) {
                                byte[] buf = new byte[16384];
                                int n;
                                while ((n = fis.read(buf)) != -1) os.write(buf, 0, n);
                            }
                        }
                        final String savedName = outName;
                        postUi(() -> {
                            Context uiCtx = getContext();
                            if (uiCtx != null) Toast.makeText(uiCtx, Lang.t(uiCtx, "Saved to Download/TermonAI/", "Disimpan ke Download/TermonAI/") + savedName, Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                }
                File dlDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "TermonAI");
                if (!dlDir.exists()) dlDir.mkdirs();
                File dst = new File(dlDir, outName);
                try (FileInputStream fis = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
                }
                final String savedName = dst.getName();
                postUi(() -> {
                    Context uiCtx = getContext();
                    if (uiCtx != null) Toast.makeText(uiCtx, Lang.t(uiCtx, "Saved to Download/TermonAI/", "Disimpan ke Download/TermonAI/") + savedName, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                postUi(() -> {
                    Context uiCtx = getContext();
                    if (uiCtx != null) {
                        Toast.makeText(uiCtx, Lang.t(uiCtx, "Auto-save failed, opening share menu...", "Gagal menyimpan otomatis, membuka menu bagikan..."), Toast.LENGTH_SHORT).show();
                        shareSandboxFile(fileName);
                    }
                });
            }
        }).start();
    }

    private void shareSandboxFile(String fileName) {
        Context ctx = getContext();
        if (ctx == null || sandboxTerminal == null) return;
        try {
            File src = sandboxTerminal.findSessionFile(fileName);
            if (src == null || !src.exists()) { Toast.makeText(ctx, Lang.t(ctx, "File not found", "File tidak ditemukan"), Toast.LENGTH_SHORT).show(); return; }
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", src);
            Intent sh = new Intent(Intent.ACTION_SEND);
            sh.setType("*/*");
            sh.putExtra(Intent.EXTRA_STREAM, uri);
            sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(sh, Lang.t(ctx, "Share ", "Bagikan ") + src.getName()));
        } catch (Exception e) {
            Toast.makeText(ctx, Lang.t(ctx, "Failed to share file", "Gagal membagikan file"), Toast.LENGTH_SHORT).show();
        }
    }

    private void streamAiResponse(String fullText, String trace, String fileOut) {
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

    private void styleQuietSegment(TextView tv, Context c, boolean active) {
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

    private void sendUserPrompt(String rawMsg) {
        sendUserPrompt(rawMsg, false);
    }

    private void sendUserPrompt(String rawMsg, boolean skipAddUserBubble) {
        if (currentSessionId == null) currentSessionId = "s_" + System.currentTimeMillis();
        com.ilmi.termon.agent.AISandboxTerminal.setActiveSessionId(getContext(), currentSessionId);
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
            displayMsg = (rawMsg.isEmpty() ? "" : rawMsg + "\n") + hdr.toString();
            clearAttachment();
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
            btnTaskProgress.setVisibility(View.GONE);
        }
        setAiStatus(pendingUri != null ? Lang.t(getContext(), "Copying file...", "Menyalin file...") : Lang.t(getContext(), "Understanding message...", "Memahami pesan..."), true);
        chatList.scrollToPosition(Math.max(0, chatAdapter.getItemCount() - 1));

        new Thread(() -> {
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
            AgentBrain.processFull(
                finalPrompt, imgB64, imgMime,
                step -> {
                    if (!streamCancelled && activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                            if (livePos[0] >= 0) {
                                chatAdapter.removeLastAssistantIfPresent();
                                livePos[0] = -1;
                            }
                            boolean isLiveBeat = step != null && step.startsWith("[LIVE] ");
                            String displayStep = isLiveBeat ? step.substring(7).trim() : (step != null ? step.trim() : "");
                            chatAdapter.showTyping();
                            setAiStatus(displayStep, true);
                            chatAdapter.setTypingStatus(displayStep);
                            if ((AgentBrain.TASK_MODE || isStoredTaskSession(currentSessionId)) && !isLiveBeat && !displayStep.isEmpty()) {
                                taskStepCounter++;
                                recordTaskMacroPhase(displayStep);
                                if (btnTaskProgress != null) btnTaskProgress.setVisibility(View.VISIBLE);
                            }
                            if (chatList != null && !chatList.canScrollVertically(1)) {
                                chatList.scrollToPosition(Math.max(0, chatAdapter.getItemCount() - 1));
                            }
                        });
                    }
                },
                partial -> {
                    if (!streamCancelled && activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                            chatAdapter.hideTyping();
                            if (livePos[0] < 0) {
                                livePos[0] = chatAdapter.addMessage(partial, false, "", "");
                                activeStreamingPos = livePos[0];
                                chatAdapter.setMessageStreaming(livePos[0], true);
                            } else {
                                chatAdapter.updateMessageAt(livePos[0], partial);
                            }
                            scrollChatToBottomDuringStream();
                        });
                    }
                },
                (reply, trace, fileOut) -> {
                    if (activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (activeRequestSeq.get() != myReqSeq) return;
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
        }).start();
    }

    private void setupSense() {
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

    private void scanContext() {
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

    private void scanNetwork() {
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

    private void scanAudio() {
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

    private final Runnable sensorUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            if (getActivity() != null && isAdded() && txtSensors != null) {
                txtSensors.setText(SensorFusion.getInstance().getSensorState());
                mainHandler.removeCallbacks(this);
                mainHandler.postDelayed(this, 1000);
            }
        }
    };


    private void initTts() {
        Context ctx = getContext();
        if (ctx == null || tts != null) return;
        tts = new TextToSpeech(ctx.getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                int res = tts.setLanguage(new Locale("id", "ID"));
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.getDefault());
                }
                applySelectedVoice();
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) {
                        if (utteranceId != null && utteranceId.startsWith("termon_chunk_")) return;
                        mainHandler.post(() -> {
                            speakingPosition = -1;
                            if (chatAdapter != null) chatAdapter.setSpeakingPosition(-1);
                        });
                    }
                    @Override public void onError(String utteranceId) {
                        mainHandler.post(() -> {
                            speakingPosition = -1;
                            if (chatAdapter != null) chatAdapter.setSpeakingPosition(-1);
                        });
                    }
                });
                ttsReady = true;
            }
        });
    }

    private void applySelectedVoice() {
        Context ctx = getContext();
        if (tts == null || ctx == null) return;
        android.content.SharedPreferences sp = ctx.getApplicationContext()
            .getSharedPreferences("termon_tts_prefs", Context.MODE_PRIVATE);
        String savedName = sp.getString("voice_name", "");
        float rate = sp.getFloat("voice_rate", 1.0f);
        float pitch = sp.getFloat("voice_pitch", 1.00f);
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null || voices.isEmpty()) return;
            if (!savedName.isEmpty()) {
                for (Voice v : voices) {
                    if (savedName.equals(v.getName())) {
                        tts.setVoice(v);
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
            if (best != null) tts.setVoice(best);
        } catch (Throwable ignored) {}
    }

    private void showVoicePickerDialog() {
        Context ctx = getContext();
        if (ctx == null) return;
        BottomSheetDialog sheet = trackDialog(new BottomSheetDialog(ctx));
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
        sheet.show();
    }

    private void maybeShowFirstTimeGuide() {
        Context ctx = getContext();
        if (ctx == null) return;
        boolean openSenseMode = getActivity() != null && getActivity().getIntent() != null
            && getActivity().getIntent().getBooleanExtra("open_sense", false);
        if (openSenseMode) return;
        android.content.SharedPreferences gp = ctx.getApplicationContext()
            .getSharedPreferences("termon_guides", Context.MODE_PRIVATE);
        if (gp.getBoolean("chat_guide_v1_done", false)) return;

        mainHandler.postDelayed(() -> {
            Activity act = getActivity();
            if (!isAdded() || act == null || act.isFinishing() || act.isDestroyed()) return;
            try {
                showInteractiveChatGuide(gp);
            } catch (android.view.WindowManager.BadTokenException ignored) {}
        }, 420L);
    }

    private void showInteractiveChatGuide(android.content.SharedPreferences gp) {
        Activity act = getActivity();
        Context ctx = getContext();
        if (!isAdded() || ctx == null || act == null || act.isFinishing() || act.isDestroyed()) return;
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

        BottomSheetDialog guide = trackDialog(new BottomSheetDialog(ctx));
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
                    .setInterpolator(EASE_OUT).start();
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
        guide.setOnDismissListener(dLog -> gp.edit().putBoolean("chat_guide_v1_done", true).apply());
        try {
            if (isAdded() && !act.isFinishing() && !act.isDestroyed()) {
                guide.show();
            }
        } catch (android.view.WindowManager.BadTokenException ignored) {}
    }

    private void stopTtsPlayback() {
        ttsSeq.incrementAndGet();
        CloudTtsPlayer.stop();
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) {}
        }
        speakingPosition = -1;
        if (chatAdapter != null) chatAdapter.setSpeakingPosition(-1);
    }

    private void toggleSpeakMessage(int position, String rawText) {
        Context ctx = getContext();
        if (ctx == null) return;
        if (speakingPosition == position && (CloudTtsPlayer.isPlaying() || (tts != null && tts.isSpeaking()))) {
            stopTtsPlayback();
            return;
        }
        stopTtsPlayback();
        speakWithNarrator(rawText, position);
    }

    private void speakWithNarrator(String rawText, int position) {
        Context ctx = getContext();
        if (ctx == null) return;
        final long myTtsSeq = ttsSeq.incrementAndGet();
        android.content.SharedPreferences sp = ctx.getApplicationContext()
            .getSharedPreferences("termon_tts_prefs", Context.MODE_PRIVATE);
        String mode = sp.getString("voice_mode", CloudTtsPlayer.MODE_CLOUD_ID);
        float rate = sp.getFloat("voice_rate", 1.0f);

        if (!CloudTtsPlayer.MODE_DEVICE.equals(mode)) {
            if (position >= 0) {
                speakingPosition = position;
                if (chatAdapter != null) chatAdapter.setSpeakingPosition(position);
            }
            CloudTtsPlayer.speakAsync(ctx, rawText, mode, rate, new CloudTtsPlayer.Callback() {
                @Override public void onStarted() {}
                @Override public void onCompleted() {
                    mainHandler.post(() -> {
                        if (ttsSeq.get() != myTtsSeq) return;
                        if (speakingPosition == position) {
                            speakingPosition = -1;
                            if (chatAdapter != null) chatAdapter.setSpeakingPosition(-1);
                        }
                    });
                }
                @Override public void onFallbackDevice() {
                    postUi(() -> {
                        if (ttsSeq.get() != myTtsSeq) return;
                        if (position >= 0 && speakingPosition != position) return;
                        if (speakingPosition == position) {
                            speakingPosition = -1;
                            if (chatAdapter != null) chatAdapter.setSpeakingPosition(-1);
                        }
                        speakDeviceFallback(rawText, position);
                    });
                }
            });
            return;
        }
        speakDeviceFallback(rawText, position);
    }

    private void speakDeviceFallback(String rawText, int position) {
        Context ctx = getContext();
        if (ctx == null || tts == null || !ttsReady) {
            if (position >= 0) {
                speakingPosition = -1;
                if (chatAdapter != null) chatAdapter.setSpeakingPosition(-1);
            }
            return;
        }
        java.util.List<SpokenNarrator.Segment> segs = SpokenNarrator.buildSegments(ctx, rawText, true);
        if (segs.isEmpty()) return;
        applySelectedVoice();
        tts.stop();
        if (position >= 0) {
            speakingPosition = position;
            if (chatAdapter != null) chatAdapter.setSpeakingPosition(position);
        }
        for (int i = 0; i < segs.size(); i++) {
            SpokenNarrator.Segment seg = segs.get(i);
            boolean last = (i == segs.size() - 1);
            int mode = (i == 0) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
            String uid = (position >= 0)
                ? (last ? ("termon_end_" + position) : ("termon_chunk_" + position + "_" + i))
                : ("termon_preview_" + i);
            tts.speak(seg.text, mode, null, uid);
            if (!last && seg.pauseAfterMs > 0) {
                tts.playSilentUtterance(seg.pauseAfterMs, TextToSpeech.QUEUE_ADD, "termon_chunk_pause_" + i);
            }
        }
    }

    private final Runnable vnTimerTick = new Runnable() {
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

    private void hideVnRecordBar() {
        if (vnRecordDot != null) {
            vnRecordDot.animate().cancel();
            vnRecordDot.setScaleX(1f);
            vnRecordDot.setScaleY(1f);
            vnRecordDot.setAlpha(1f);
        }
        if (vnRecordBar == null || vnRecordBar.getVisibility() != View.VISIBLE) return;
        if (!AnimationHelper.animationsEnabled()) {
            vnRecordBar.setVisibility(View.GONE);
            vnRecordBar.setAlpha(1f);
            vnRecordBar.setScaleX(1f);
            vnRecordBar.setScaleY(1f);
            vnRecordBar.setTranslationY(0f);
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        vnRecordBar.animate().cancel();
        vnRecordBar.animate()
            .alpha(0f)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .translationY(6f * d)
            .setDuration(150L)
            .setInterpolator(EASE_EXIT)
            .withEndAction(() -> {
                if (!vnRecording && vnRecordBar != null) {
                    vnRecordBar.setVisibility(View.GONE);
                    vnRecordBar.setAlpha(1f);
                    vnRecordBar.setScaleX(1f);
                    vnRecordBar.setScaleY(1f);
                    vnRecordBar.setTranslationY(0f);
                }
            })
            .start();
    }

    private void startVoiceNoteRecording() {
        if (vnRecording || vnRecorder != null) return;
        Context ctx = getContext();
        if (ctx == null) return;
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 4102);
            Toast.makeText(ctx, Lang.t(ctx, "Allow microphone permission, then tap the mic icon again to record a Voice Note", "Izinkan mikrofon lalu ketuk ikon mic lagi untuk rekam Voice Note"), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            java.io.File dir = new java.io.File(ctx.getFilesDir(), "voice_notes");
            if (!dir.exists()) dir.mkdirs();
            activeVnFile = new java.io.File(dir, "vn_" + System.currentTimeMillis() + ".m4a");
            vnRecorder = new android.media.MediaRecorder();
            vnRecorder.setAudioSource(android.media.MediaRecorder.AudioSource.MIC);
            vnRecorder.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
            vnRecorder.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
            vnRecorder.setAudioSamplingRate(24000);
            vnRecorder.setAudioEncodingBitRate(64000);
            vnRecorder.setOutputFile(activeVnFile.getAbsolutePath());
            vnRecorder.prepare();
            vnRecorder.start();
            vnRecording = true;
            vnStartMs = System.currentTimeMillis();
            vnTranscriptBuf.setLength(0);
            if (vnRecordDot != null) {
                vnRecordDot.animate().cancel();
                vnRecordDot.setScaleX(1f);
                vnRecordDot.setScaleY(1f);
                vnRecordDot.setAlpha(1f);
            }
            if (vnRecordBar != null) {
                vnRecordBar.animate().cancel();
                vnRecordBar.setVisibility(View.VISIBLE);
                if (AnimationHelper.animationsEnabled()) {
                    vnRecordBar.setAlpha(0f);
                    vnRecordBar.setScaleX(0.96f);
                    vnRecordBar.setScaleY(0.96f);
                    vnRecordBar.setTranslationY(8f * ctx.getResources().getDisplayMetrics().density);
                    vnRecordBar.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(180L).setInterpolator(EASE_OUT).start();
                } else {
                    vnRecordBar.setAlpha(1f);
                    vnRecordBar.setScaleX(1f);
                    vnRecordBar.setScaleY(1f);
                    vnRecordBar.setTranslationY(0f);
                }
            }
            mainHandler.post(vnTimerTick);
            startSilentVnSpeechListener(ctx);
        } catch (Throwable ex) {
            cancelVoiceNoteRecording();
            Toast.makeText(ctx, Lang.t(ctx, "Failed to start Voice Note recording", "Gagal mulai rekam Voice Note"), Toast.LENGTH_SHORT).show();
        }
    }

    private void startSilentVnSpeechListener(Context ctx) {
        try {
            if (!android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)) return;
            stopSilentVnSpeechListener();
            vnSpeechRecognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(ctx.getApplicationContext());
            vnSpeechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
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
                        vnTranscriptBuf.setLength(0);
                        vnTranscriptBuf.append(list.get(0));
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    if (partialResults == null) return;
                    ArrayList<String> list = partialResults.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        vnTranscriptBuf.setLength(0);
                        vnTranscriptBuf.append(list.get(0));
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
            Intent si = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            si.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            si.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID");
            si.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            vnSpeechRecognizer.startListening(si);
        } catch (Throwable ignored) {}
    }

    private void stopSilentVnSpeechListener() {
        if (vnSpeechRecognizer != null) {
            try { vnSpeechRecognizer.stopListening(); } catch (Throwable ignored) {}
            try { vnSpeechRecognizer.destroy(); } catch (Throwable ignored) {}
            vnSpeechRecognizer = null;
        }
    }

    private void cancelVoiceNoteRecording() {
        vnRecording = false;
        mainHandler.removeCallbacks(vnTimerTick);
        stopSilentVnSpeechListener();
        if (vnRecorder != null) {
            try { vnRecorder.stop(); } catch (Throwable ignored) {}
            try { vnRecorder.release(); } catch (Throwable ignored) {}
            vnRecorder = null;
        }
        if (activeVnFile != null && activeVnFile.exists()) {
            activeVnFile.delete();
        }
        activeVnFile = null;
        hideVnRecordBar();
    }

    private void cancelActiveWhisperConnection() {
        final java.net.HttpURLConnection c = activeWhisperConn.getAndSet(null);
        if (c != null) {
            Thread t = new Thread(() -> {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }, "termon-whisper-cancel");
            t.setDaemon(true);
            t.start();
        }
    }

    private String transcribeVoiceNoteViaWhisper(Context ctx, String provider, java.io.File audioFile) {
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
            java.net.HttpURLConnection prev = activeWhisperConn.getAndSet(conn);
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
                activeWhisperConn.compareAndSet(conn, null);
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
        return "";
    }

    private void stopAndSendVoiceNote() {
        Context ctx = getContext();
        if (!vnRecording || ctx == null) return;
        vnRecording = false;
        mainHandler.removeCallbacks(vnTimerTick);
        long durSec = Math.max(1L, (System.currentTimeMillis() - vnStartMs) / 1000L);
        stopSilentVnSpeechListener();
        if (vnRecorder != null) {
            try { vnRecorder.stop(); } catch (Throwable ignored) {}
            try { vnRecorder.release(); } catch (Throwable ignored) {}
            vnRecorder = null;
        }
        hideVnRecordBar();
        final java.io.File vnFile = activeVnFile;
        activeVnFile = null;
        if (vnFile == null || !vnFile.exists() || vnFile.length() < 200L) {
            if (vnFile != null && vnFile.exists()) {
                try { vnFile.delete(); } catch (Throwable ignored) {}
            }
            Toast.makeText(ctx, Lang.t(ctx, "Voice Note recording is too short", "Rekaman Voice Note terlalu pendek"), Toast.LENGTH_SHORT).show();
            return;
        }
        String durLabel = String.format(Locale.US, "%d:%02d", durSec / 60L, durSec % 60L);
        String caption = chatInput != null && chatInput.getText() != null ? chatInput.getText().toString().trim() : "";
        if (chatInput != null) chatInput.setText("");
        String displayMsg = "[VN: " + vnFile.getName() + " | " + durLabel + "]" + (caption.isEmpty() ? "" : ("\n" + caption));
        if (welcomeContainer != null) welcomeContainer.setVisibility(View.GONE);
        if (chatList != null) chatList.setVisibility(View.VISIBLE);
        if (sessionStore != null && !incognitoMode) {
            sessionStore.appendMessage(currentSessionId, "user", displayMsg, "", "");
        }
        chatAdapter.addMessage(displayMsg, true, "", "");
        scrollChatToExactBottom();
        if (activeStreamTick != null) {
            mainHandler.removeCallbacks(activeStreamTick);
            activeStreamTick = null;
        }
        if (activeStreamingPos >= 0 && chatAdapter != null) {
            chatAdapter.setMessageStreaming(activeStreamingPos, false);
            activeStreamingPos = -1;
        }
        final long myReqSeq = activeRequestSeq.incrementAndGet();
        AgentBrain.cancelActiveRequest();
        cancelActiveWhisperConnection();
        final int[] vnLivePos = {-1};
        setBusyMode(true);
        streamCancelled = false;
        chatAdapter.resetLiveSteps();
        chatAdapter.showTyping();
        chatAdapter.setTypingStatus(Lang.t(getContext(), "Listening to Voice Note...", "Mendengarkan Voice Note..."));
        setAiStatus("Memproses VN...", true);

        final Context appCtx = ctx.getApplicationContext();
        final String initialTranscript = vnTranscriptBuf.toString().trim();
        new Thread(() -> {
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
            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
            AgentBrain.processFull(
                promptForAi, sendAudio, sendMime,
                step -> {
                    if (!streamCancelled && activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                            if (vnLivePos[0] >= 0) {
                                chatAdapter.removeLastAssistantIfPresent();
                                vnLivePos[0] = -1;
                            }
                            chatAdapter.showTyping();
                            chatAdapter.setTypingStatus(step);
                            setAiStatus(step, true);
                        });
                    }
                },
                partial -> {
                    if (!streamCancelled && activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                            chatAdapter.hideTyping();
                            if (vnLivePos[0] < 0) {
                                vnLivePos[0] = chatAdapter.addMessage(partial, false, "", "");
                                activeStreamingPos = vnLivePos[0];
                                chatAdapter.setMessageStreaming(vnLivePos[0], true);
                            } else {
                                chatAdapter.updateMessageAt(vnLivePos[0], partial);
                            }
                            scrollChatToBottomDuringStream();
                        });
                    }
                },
                (reply, trace, fileOut) -> {
                    if (activeRequestSeq.get() == myReqSeq) {
                        postUi(() -> {
                            if (activeRequestSeq.get() != myReqSeq) return;
                            chatAdapter.hideTyping();
                            if (!streamCancelled) {
                                String safeReply = reply != null ? reply : Lang.t(getContext(), "No response from AI.", "Tidak ada balasan dari AI.");
                                if (sessionStore != null && !incognitoMode) {
                                    sessionStore.appendMessage(currentSessionId, "assistant", safeReply, trace, fileOut);
                                }
                                int finalPos;
                                if (vnLivePos[0] >= 0) {
                                    finalPos = vnLivePos[0];
                                    chatAdapter.finalizeStreamedMessage(finalPos, safeReply, trace, fileOut, AgentBrain.getLastMetricsSummary());
                                } else {
                                    finalPos = chatAdapter.addMessage(safeReply, false, trace, fileOut);
                                    chatAdapter.setMessageMetrics(finalPos, AgentBrain.getLastMetricsSummary());
                                }
                                if (activeStreamingPos == finalPos || activeStreamingPos == vnLivePos[0]) activeStreamingPos = -1;
                                scrollChatToBottomDuringStream();
                            } else if (vnLivePos[0] >= 0) {
                                chatAdapter.setMessageStreaming(vnLivePos[0], false);
                                if (activeStreamingPos == vnLivePos[0]) activeStreamingPos = -1;
                            }
                            setBusyMode(false);
                            setAiStatus("Siap", false);
                        });
                    }
                }
            );
        }).start();
    }

    private void updateTimeGreeting() {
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

    private void setupSkillMentionTrigger() {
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

    private void renderSkillMentionPopup(String filter) {
        Context ctx = getContext();
        if (ctx == null || skillMentionPopup == null || skillMentionList == null) return;
        java.util.ArrayList<String[]> skills = new java.util.ArrayList<>();
        for (com.ilmi.termon.agent.CustomSkillStore.CustomSkill cs : com.ilmi.termon.agent.CustomSkillStore.list(ctx)) {
            skills.add(new String[]{cs.tag, cs.title, "Custom"});
        }
        skills.add(new String[]{"@remotion", Lang.t(ctx, "React Animated Video (Remotion)", "Video Animasi React (Remotion)"), "Claude Opus / Sonnet 4"});
        skills.add(new String[]{"@storyboard", Lang.t(ctx, "Script, 3-Second Hook & Timing", "Naskah, Hook 3 Detik & Timing"), "Claude Sonnet 4 / GPT-4o"});
        skills.add(new String[]{"@motion-html", "Motion Graphics HTML5 (Live Preview)", "Claude Sonnet 4 / Gemini 2.5 Pro"});
        skills.add(new String[]{"@ffmpeg", Lang.t(ctx, "Precision FFmpeg Video Edit Script", "Skrip Edit Video FFmpeg Presisi"), "Claude Sonnet 4 / DeepSeek V3"});
        skills.add(new String[]{"@scroll-craft", Lang.t(ctx, "Premium Web Scroll Animation", "Animasi Scroll Web Premium"), "Claude Sonnet 4 / Gemini 2.5 Pro"});
        skills.add(new String[]{"@ui", Lang.t(ctx, "Clean UI Design & Audit", "Desain & Audit UI Bersih"), "Claude Opus / Sonnet 4"});
        skills.add(new String[]{"@debug", Lang.t(ctx, "Deep Bug Trace & Fix", "Lacak & Perbaiki Bug Mendalam"), "Claude Sonnet 4 / DeepSeek R1"});
        skills.add(new String[]{"@audit", Lang.t(ctx, "Code Security & Performance Audit", "Audit Keamanan & Performa Kode"), "Claude Opus / Sonnet 4"});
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
            row.setPadding(Math.round(14 * d), Math.round(9 * d), Math.round(14 * d), Math.round(9 * d));
            android.util.TypedValue outVal = new android.util.TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outVal, true);
            row.setBackgroundResource(outVal.resourceId);

            LinearLayout top = new LinearLayout(ctx);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(android.view.Gravity.CENTER_VERTICAL);

            TextView tvTag = new TextView(ctx);
            tvTag.setText(sk[0]);
            tvTag.setTextColor(ContextCompat.getColor(ctx, R.color.accent));
            tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvTag.setTypeface(null, Typeface.BOLD);

            TextView tvModel = new TextView(ctx);
            tvModel.setText("Custom".equals(sk[2]) ? "Custom" : (Lang.t(ctx, "Recommended: ", "Rekomendasi: ") + sk[2]));
            tvModel.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
            tvModel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tvModel.setGravity(android.view.Gravity.END);
            tvModel.setLayoutParams(mlp);

            top.addView(tvTag);
            top.addView(tvModel);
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
                    } else {
                        String sep = (before.isEmpty() || before.endsWith(" ")) ? "" : " ";
                        updated = before + sep + tagInsert + " " + after;
                        newPos = before.length() + sep.length() + tagInsert.length() + 1;
                    }
                    chatInput.setText(updated);
                    chatInput.setSelection(Math.min(newPos, updated.length()));
                }
                skillMentionPopup.setVisibility(View.GONE);
            });
            skillMentionList.addView(row);
            shown++;
        }
        if (shown > 0) {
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

    private void showCustomSkillManagerSheet() {
        Context ctx = getContext();
        if (ctx == null) return;
        BottomSheetDialog sheet = trackDialog(new BottomSheetDialog(ctx));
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
        root.addView(etTag);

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
        root.addView(etTitle);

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
        root.addView(etInst);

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
        root.addView(btnSave);

        LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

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
        sheet.show();
    }

    private void postUi(Runnable action) {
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

    private BottomSheetDialog trackDialog(BottomSheetDialog dlg) {
        if (dlg != null) {
            java.util.Iterator<BottomSheetDialog> it = activeDialogs.iterator();
            while (it.hasNext()) {
                BottomSheetDialog cur = it.next();
                if (cur == null || !cur.isShowing()) it.remove();
            }
            activeDialogs.add(dlg);
        }
        return dlg;
    }

    private void dismissTrackedDialogs() {
        for (BottomSheetDialog dlg : new ArrayList<>(activeDialogs)) {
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
        super.onDestroyView();
        mainHandler.removeCallbacksAndMessages(null);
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

    private void generateImageFromPrompt(String prompt) {
        Context ctx = getContext();
        if (ctx == null) return;
        final long myReqSeq = activeRequestSeq.incrementAndGet();
        streamCancelled = false;
        chatInput.setText("");
        chatAdapter.addMessage(prompt, true);
        chatAdapter.showTyping(); chatAdapter.setTypingStatus(Lang.t(getContext(), "Generating image...", "Membuat gambar..."));
        setBusyMode(true);
        scrollChatToExactBottom();
        new Thread(() -> {
            com.ilmi.termon.ai.WorkerAI wai = new com.ilmi.termon.ai.WorkerAI(ctx);
            java.io.File out = wai.generateImageToFile(ctx, prompt);
            String err = wai.getLastProviderError();
            mainHandler.post(() -> {
                if (!isAdded() || streamCancelled || activeRequestSeq.get() != myReqSeq) return;
                chatAdapter.hideTyping();
                setBusyMode(false);
                AIConfig.IMAGE_GEN_MODE = false;
                if (chatInput != null) chatInput.setHint(Lang.t(getContext(), "Write a message...", "Tulis pesan..."));
                refreshFeatureChipBar();
                if (out != null && out.exists()) {
                    chatAdapter.addMessage(Lang.t(getContext(), "Image generated.", "Gambar selesai dibuat."), false, Lang.t(getContext(), "Generating image", "Membuat gambar"), out.getName());
                } else {
                    String msg = (err != null && !err.isEmpty()) ? err : Lang.t(getContext(), "Failed to generate image. Make sure the selected Model supports image generation.", "Gagal membuat gambar. Pastikan Model yang dipilih mendukung gambar.");
                    chatAdapter.addMessage(msg, false);
                }
                scrollChatToExactBottom();
            });
        }).start();
    }

    private void bindStudioTopicCard(View card, String modeKey, String label, String hintText, int bgTint, int accentColor) {
        if (card == null) return;
        AnimationHelper.attachPressScale(card);
        card.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            enterStudioMode(modeKey, label, hintText, bgTint, accentColor);
        });
    }

    private void enterStudioMode(String modeKey, String label, String hintText, int bgTint, int accentColor) {
        activeStudioKey = "";
        AgentBrain.ACTIVE_STUDIO_MODE = "";
        if (studioModeBanner != null) studioModeBanner.setVisibility(View.GONE);
        if (chatInput != null) {
            if (hintText != null && !hintText.isEmpty()) chatInput.setHint(hintText);
            chatInput.requestFocus();
        }
    }

    private void exitStudioMode() {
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

    private void recordTaskMacroPhase(String rawStep) {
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

    private void showTaskProgressSheet() {
        Context ctx = getContext();
        if (ctx == null) return;
        BottomSheetDialog sheet = trackDialog(new BottomSheetDialog(ctx));
        float d = getResources().getDisplayMetrics().density;
        com.ilmi.termon.agent.TaskPipelineTracker.RunSnapshot snap = com.ilmi.termon.agent.TaskPipelineTracker.getInstance().snapshot();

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
        hdrLp.bottomMargin = Math.round(10 * d);
        header.setLayoutParams(hdrLp);

        TextView title = new TextView(ctx);
        title.setText(Lang.t(ctx, "Task Pipeline", "Pipeline Tugas"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);

        TextView modeBadge = new TextView(ctx);
        boolean deepOn = snap.hasRun ? snap.deepMode : AgentBrain.DEEP_MODE;
        modeBadge.setText(deepOn ? "DEEP" : Lang.t(ctx, "STANDARD", "STANDAR"));
        modeBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        modeBadge.setTypeface(null, Typeface.BOLD);
        modeBadge.setLetterSpacing(0.08f);
        modeBadge.setPadding(Math.round(9 * d), Math.round(4 * d), Math.round(9 * d), Math.round(4 * d));
        android.graphics.drawable.GradientDrawable mbg = new android.graphics.drawable.GradientDrawable();
        mbg.setCornerRadius(8f * d);
        mbg.setColor(deepOn ? ContextCompat.getColor(ctx, R.color.accent) : ContextCompat.getColor(ctx, R.color.card2));
        mbg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
        modeBadge.setBackground(mbg);
        modeBadge.setTextColor(ContextCompat.getColor(ctx, deepOn ? R.color.on_accent : R.color.text_secondary));
        header.addView(modeBadge);

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("×");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        closeBtn.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        closeBtn.setPadding(Math.round(12 * d), Math.round(2 * d), Math.round(4 * d), Math.round(2 * d));
        closeBtn.setOnClickListener(v -> sheet.dismiss());
        header.addView(closeBtn);
        root.addView(header);

        TextView metricsLine = new TextView(ctx);
        metricsLine.setFontFeatureSettings("tnum");
        metricsLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        metricsLine.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        if (!snap.hasRun) {
            metricsLine.setText(Lang.t(ctx, "4-stage measured cycle (Study -> Build -> Check -> Ready) ready to run.", "Siklus 4 tahap terukur (Study -> Build -> Check -> Ready) siap dijalankan."));
        } else {
            String durStr = String.format(java.util.Locale.US, "%.1fs", snap.totalElapsedMs / 1000.0);
            metricsLine.setText(String.format(java.util.Locale.US,
                "Study %d · Build %d · Check %d/%d · Deep %d · %s",
                snap.filesStudied, snap.filesBuilt, snap.checksPassed,
                snap.checksPassed + snap.checksFailed, snap.deepToolsUsed, durStr));
        }
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlLp.bottomMargin = Math.round(12 * d);
        metricsLine.setLayoutParams(mlLp);
        root.addView(metricsLine);

        android.widget.ScrollView sv = new android.widget.ScrollView(ctx);
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);

        for (com.ilmi.termon.agent.TaskPipelineTracker.StageSnapshot st : snap.stages) {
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

            TextView codeTv = new TextView(ctx);
            codeTv.setText((st.index + 1) + ". " + st.code);
            codeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            codeTv.setTypeface(null, Typeface.BOLD);
            codeTv.setLetterSpacing(0.08f);
            codeTv.setFontFeatureSettings("tnum");
            codeTv.setTextColor(ContextCompat.getColor(ctx, (running || done) ? R.color.text : R.color.text_secondary));
            codeTv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            topRow.addView(codeTv);

            if (st.elapsedMs > 0L) {
                TextView durTv = new TextView(ctx);
                durTv.setText(String.format(java.util.Locale.US, "%.1fs", st.elapsedMs / 1000.0));
                durTv.setFontFeatureSettings("tnum");
                durTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                durTv.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                durTv.setPadding(0, 0, Math.round(8 * d), 0);
                topRow.addView(durTv);
            }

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

        java.util.List<com.ilmi.termon.agent.SandboxDiffEngine.FileDiffSummary> diffs = com.ilmi.termon.agent.SandboxDiffEngine.listSummaries();
        if (!diffs.isEmpty()) {
            TextView diffHeader = new TextView(ctx);
            diffHeader.setText(ctx.getString(R.string.pipeline_live_diff_title) + " (" + diffs.size() + ")");
            diffHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            diffHeader.setTypeface(null, Typeface.BOLD);
            diffHeader.setTextColor(ContextCompat.getColor(ctx, R.color.text));
            diffHeader.setPadding(0, Math.round(8 * d), 0, Math.round(6 * d));
            list.addView(diffHeader);

            for (com.ilmi.termon.agent.SandboxDiffEngine.FileDiffSummary df : diffs) {
                LinearLayout dCard = new LinearLayout(ctx);
                dCard.setOrientation(LinearLayout.VERTICAL);
                android.graphics.drawable.GradientDrawable dbg = new android.graphics.drawable.GradientDrawable();
                dbg.setCornerRadius(12f * d);
                dbg.setColor(ContextCompat.getColor(ctx, R.color.card));
                dbg.setStroke(Math.round(1 * d), ContextCompat.getColor(ctx, R.color.stroke));
                dCard.setBackground(dbg);
                dCard.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                dlp.bottomMargin = Math.round(8 * d);
                dCard.setLayoutParams(dlp);

                LinearLayout dTop = new LinearLayout(ctx);
                dTop.setOrientation(LinearLayout.HORIZONTAL);
                dTop.setGravity(android.view.Gravity.CENTER_VERTICAL);

                TextView pathTv = new TextView(ctx);
                pathTv.setText(df.relPath);
                pathTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                pathTv.setTypeface(null, Typeface.BOLD);
                pathTv.setTextColor(ContextCompat.getColor(ctx, R.color.text));
                pathTv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                dTop.addView(pathTv);

                TextView statTv = new TextView(ctx);
                statTv.setFontFeatureSettings("tnum");
                statTv.setText("+" + df.addedLines + " -" + df.removedLines);
                statTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                statTv.setTextColor(0xFF10B981);
                dTop.addView(statTv);
                dCard.addView(dTop);

                final TextView diffBody = new TextView(ctx);
                diffBody.setVisibility(View.GONE);
                diffBody.setTypeface(Typeface.MONOSPACE);
                diffBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                diffBody.setPadding(Math.round(6 * d), Math.round(6 * d), Math.round(6 * d), Math.round(6 * d));

                LinearLayout btnRow = new LinearLayout(ctx);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                btnRow.setPadding(0, Math.round(6 * d), 0, 0);

                TextView loadBtn = new TextView(ctx);
                loadBtn.setText(ctx.getString(R.string.pipeline_load_diff));
                loadBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                loadBtn.setTypeface(null, Typeface.BOLD);
                loadBtn.setTextColor(ContextCompat.getColor(ctx, R.color.accent));
                loadBtn.setPadding(0, Math.round(4 * d), Math.round(16 * d), Math.round(4 * d));
                loadBtn.setOnClickListener(v -> {
                    if (diffBody.getVisibility() == View.VISIBLE) {
                        diffBody.setVisibility(View.GONE);
                        loadBtn.setText(ctx.getString(R.string.pipeline_load_diff));
                    } else {
                        String raw = com.ilmi.termon.agent.SandboxDiffEngine.loadUnifiedDiff(df.relPath);
                        android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder();
                        String[] lines = raw.split("\\r?\\n");
                        for (int i = 0; i < lines.length; i++) {
                            String ln = lines[i];
                            int stIdx = ssb.length();
                            ssb.append(ln).append("\n");
                            if (ln.startsWith("+") && !ln.startsWith("+++")) {
                                ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFF10B981), stIdx, ssb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            } else if (ln.startsWith("-") && !ln.startsWith("---")) {
                                ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFFF43F5E), stIdx, ssb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            }
                        }
                        diffBody.setText(ssb);
                        diffBody.setVisibility(View.VISIBLE);
                        loadBtn.setText(ctx.getString(R.string.pipeline_hide_diff));
                    }
                });
                btnRow.addView(loadBtn);

                TextView rbBtn = new TextView(ctx);
                rbBtn.setText(ctx.getString(R.string.pipeline_rollback));
                rbBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                rbBtn.setTypeface(null, Typeface.BOLD);
                rbBtn.setTextColor(0xFFF43F5E);
                rbBtn.setPadding(Math.round(8 * d), Math.round(4 * d), Math.round(8 * d), Math.round(4 * d));
                rbBtn.setOnClickListener(v -> {
                    java.io.File sbDir = new com.ilmi.termon.agent.AISandboxTerminal(ctx, currentSessionId).getSandboxDir();
                    String res = com.ilmi.termon.agent.SandboxDiffEngine.rollback(sbDir, df.relPath);
                    Toast.makeText(ctx, res, Toast.LENGTH_SHORT).show();
                    sheet.dismiss();
                });
                btnRow.addView(rbBtn);

                dCard.addView(btnRow);
                dCard.addView(diffBody);
                list.addView(dCard);
            }
        }

        sv.addView(list);
        root.addView(sv);
        sheet.setContentView(root);
        sheet.show();
    }
}
