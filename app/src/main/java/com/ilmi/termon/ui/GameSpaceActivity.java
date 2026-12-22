package com.ilmi.termon.ui;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSnapHelper;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.R;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.AntiFpsDropEngine;
import com.ilmi.termon.core.DailyPerfEngine;
import com.ilmi.termon.core.GPUManager;
import com.ilmi.termon.core.GameDetector;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.core.ThermalMap;
import com.ilmi.termon.monitor.FloatingMonitorService;
import com.ilmi.termon.monitor.GameSpaceAudio;
import com.ilmi.termon.ui.widget.AnimatedTermonLogoView;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class GameSpaceActivity extends AppCompatActivity {
    private final GameSpacePresetSheet presetSheet = new GameSpacePresetSheet(this);
    private final GameSpaceControlsController controlsController = new GameSpaceControlsController(this);
    static final PathInterpolator SMOOTH_OUT = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    static final int COL_BG = 0xFF090A0C;
    static final int COL_SURFACE = 0xFF111317;
    static final int COL_ELEVATED = 0xFF181B21;
    static final int COL_BORDER = 0xFF2A2F38;
    static final int COL_ACCENT_SURFACE = 0xFF262B35;
    static final int COL_TITANIUM = 0xFFD0D7E2;
    static final int COL_GLOSS_HI = 0xFFEAEFF6;
    static final int COL_GLOSS_INK = 0xFF0A0C0F;
    static final int COL_TEXT = 0xFFF4F6F9;
    static final int COL_MUTED = 0xFF94A3B8;

    final Handler handler = new Handler(Looper.getMainLooper());
    TextView tvEngineStatus, btnSfx;
    GameSpaceViews.TeleGaugeView gaugeCpu, gaugeGpu, gaugeRam, gaugeBat;
    GameSpaceViews.TeleSparklineView teleSparkline;
    RecyclerView gameCarousel;
    GameCarouselAdapter carouselAdapter;
    LinearSnapHelper snapHelper;
    LinearLayout controlsStrip;
    DockChipHolder chipFps, chipHz, chipSidebar, chipDnd, chipRam, chipDesk;
    final List<ApplicationInfo> installedGames = new ArrayList<>();
    final Map<String, Integer> gameAccentCache = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<String, String> gameLabelCache = new java.util.concurrent.ConcurrentHashMap<>();
    final android.util.LruCache<String, Drawable> gameIconCache = new android.util.LruCache<>(32);
    TextView emptyGamesView;
    GameSpaceViews.AmbientBackdropLayout rootBackdrop;
    int currentAmbientColor = 0xFF38BDF8;
    ValueAnimator ambientAnim;
    BottomSheetDialog activePresetDialog;
    int selectedGameIdx = 0;
    int panelMaxHz = 60;
    boolean panelSupports90Hz = false;
    int cardWidthPx = 0;
    volatile boolean isLaunchingGame = false;
    volatile long lastLaunchClickMs = 0L;
    volatile Boolean liveAospDeskState = null;
    volatile boolean destroyed = false;
    volatile boolean activityVisible = false;
    final java.util.concurrent.atomic.AtomicLong hzChangeGen = new java.util.concurrent.atomic.AtomicLong(0L);
    final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong> resChangeGenMap = new java.util.concurrent.ConcurrentHashMap<>();

    long nextResGen(String pkg) {
        java.util.concurrent.atomic.AtomicLong counter = resChangeGenMap.get(pkg);
        if (counter == null) {
            java.util.concurrent.atomic.AtomicLong created = new java.util.concurrent.atomic.AtomicLong(0L);
            java.util.concurrent.atomic.AtomicLong existing = resChangeGenMap.putIfAbsent(pkg, created);
            counter = existing != null ? existing : created;
        }
        return counter.incrementAndGet();
    }

    long currentResGen(String pkg) {
        java.util.concurrent.atomic.AtomicLong counter = resChangeGenMap.get(pkg);
        return counter != null ? counter.get() : 0L;
    }
    final java.util.concurrent.atomic.AtomicLong deskChangeGen = new java.util.concurrent.atomic.AtomicLong(0L);
    final java.util.concurrent.atomic.AtomicBoolean ramFreeInFlight = new java.util.concurrent.atomic.AtomicBoolean(false);
    final Map<String, Float> committedResMap = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<String, Integer> committedDispMap = new java.util.concurrent.ConcurrentHashMap<>();
    volatile int committedHz = -1;
    volatile Boolean committedDesk = null;

    final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!destroyed) {
                handler.post(() -> {
                    if (!destroyed && !isFinishing() && !isDestroyed()) renderGamingControls();
                });
            }
        }
    };

    final java.util.concurrent.ExecutorService teleExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "gs-tele");
            t.setDaemon(true);
            return t;
        });
    final java.util.concurrent.ExecutorService actionExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "gs-action");
            t.setDaemon(true);
            return t;
        });

    final Runnable telemetryLoop = new Runnable() {
        @Override
        public void run() {
            if (destroyed || isFinishing() || isDestroyed()) return;
            refreshLiveTelemetry();
            handler.postDelayed(this, 2500L);
        }
    };

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    GradientDrawable box(int fill, int stroke, float rDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(rDp));
        if (stroke != 0) gd.setStroke(dp(1), stroke);
        return gd;
    }

    void styleBox(GradientDrawable gd, int fill, int stroke) {
        if (gd == null) return;
        gd.setColor(fill);
        gd.setStroke(stroke != 0 ? dp(1) : 0, stroke);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        WindowCompat.setDecorFitsSystemWindows(w, false);
        w.setStatusBarColor(COL_BG);
        w.setNavigationBarColor(COL_BG);
        WindowInsetsControllerCompat ctrl = WindowCompat.getInsetsController(w, w.getDecorView());
        if (ctrl != null) {
            ctrl.setAppearanceLightStatusBars(false);
            ctrl.setAppearanceLightNavigationBars(false);
            ctrl.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            ctrl.hide(WindowInsetsCompat.Type.systemBars());
        }

        panelMaxHz = ShizukuBridge.getPanelMaxRefreshHz(this);
        panelSupports90Hz = ShizukuBridge.panelSupportsHz(this, 90);
        GameSpaceAudio.preload(this);

        try {
            IntentFilter f = new IntentFilter("com.ilmi.termon.ACTION_SYNC_SURFACES");
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(syncReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(syncReceiver, f);
            }
        } catch (Throwable ignored) {}

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        cardWidthPx = Math.min(dp(360), Math.max(dp(240), Math.min(screenW - dp(32), Math.round(screenW * 0.54f))));

        rootBackdrop = new GameSpaceViews.AmbientBackdropLayout(this);
        final FrameLayout rootWrap = rootBackdrop;

        LinearLayout consoleRoot = new LinearLayout(this);
        consoleRoot.setOrientation(LinearLayout.VERTICAL);
        consoleRoot.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        consoleRoot.setPadding(dp(16), dp(8), dp(16), dp(8));
        rootWrap.addView(consoleRoot);

        ViewCompat.setOnApplyWindowInsetsListener(consoleRoot, (v, insets) -> {
            androidx.core.graphics.Insets cut = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(dp(16) + cut.left, dp(8) + cut.top, dp(16) + cut.right, dp(8) + cut.bottom);
            return insets;
        });

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.bottomMargin = dp(6);
        topBar.setLayoutParams(tblp);

        TextView btnBack = new TextView(this);
        btnBack.setText(Lang.t(this, "‹  Exit", "‹  Keluar"));
        btnBack.setTextColor(COL_TEXT);
        btnBack.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnBack.setTypeface(null, Typeface.BOLD);
        btnBack.setPadding(dp(12), dp(6), dp(12), dp(6));
        btnBack.setBackground(box(0xE012151A, COL_BORDER, 8f));
        AnimationHelper.attachPressScale(btnBack);
        btnBack.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(this, false);
            finish();
        });
        topBar.addView(btnBack);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(12), 0, dp(10), 0);
        TextView titleTv = new TextView(this);
        titleTv.setText("GAME SPACE");
        titleTv.setTextColor(COL_TEXT);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        titleTv.setTypeface(null, Typeface.BOLD);
        titleTv.setLetterSpacing(0.11f);
        titleCol.addView(titleTv);

        boolean rNow = RootHandler.isRooted();
        boolean sNow = ShizukuBridge.isReady();
        tvEngineStatus = new TextView(this);
        tvEngineStatus.setText(rNow ? "ROOT" : (sNow ? "SHIZUKU" : Lang.t(this, "STANDARD", "STANDAR")));
        tvEngineStatus.setTextColor(COL_TITANIUM);
        tvEngineStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        tvEngineStatus.setTypeface(null, Typeface.BOLD);
        tvEngineStatus.setLetterSpacing(0.10f);
        titleCol.addView(tvEngineStatus);
        topBar.addView(titleCol);

        LinearLayout telePill = new LinearLayout(this);
        telePill.setOrientation(LinearLayout.HORIZONTAL);
        telePill.setGravity(Gravity.CENTER_VERTICAL);
        telePill.setPadding(dp(12), dp(5), dp(12), dp(5));
        telePill.setBackground(box(0xE412151A, COL_BORDER, 10f));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = dp(8);
        telePill.setLayoutParams(tlp);
        gaugeCpu = addTeleGauge(telePill, "CPU");
        gaugeGpu = addTeleGauge(telePill, "GPU");
        gaugeRam = addTeleGauge(telePill, "RAM");
        gaugeBat = addTeleGauge(telePill, "BAT");
        teleSparkline = new GameSpaceViews.TeleSparklineView(this);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(dp(58), dp(34));
        splp.leftMargin = dp(4);
        teleSparkline.setLayoutParams(splp);
        telePill.addView(teleSparkline);
        topBar.addView(telePill);

        btnSfx = new TextView(this);
        btnSfx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnSfx.setTypeface(null, Typeface.BOLD);
        btnSfx.setPadding(dp(11), dp(6), dp(11), dp(6));
        AnimationHelper.attachPressScale(btnSfx);
        btnSfx.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            boolean nextMuted = !GameSpaceAudio.isMuted(this);
            GameSpaceAudio.setMuted(this, nextMuted);
            if (!nextMuted) GameSpaceAudio.playUiClick(this, true);
            updateSfxButton();
        });
        updateSfxButton();
        topBar.addView(btnSfx);
        consoleRoot.addView(topBar);

        FrameLayout stageWrap = new FrameLayout(this);
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stageWrap.setLayoutParams(swlp);

        emptyGamesView = new TextView(this);
        emptyGamesView.setText(Lang.t(this, "No games detected yet. Add games from App Profiles in Settings.", "Belum ada game terdeteksi. Tambah game dari Profil Aplikasi di Pengaturan."));
        emptyGamesView.setTextColor(COL_MUTED);
        emptyGamesView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        emptyGamesView.setGravity(Gravity.CENTER);
        emptyGamesView.setPadding(dp(20), dp(20), dp(20), dp(20));
        emptyGamesView.setBackground(box(COL_SURFACE, COL_BORDER, 10f));
        emptyGamesView.setVisibility(View.GONE);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.gravity = Gravity.CENTER;
        stageWrap.addView(emptyGamesView, elp);

        gameCarousel = new RecyclerView(this);
        gameCarousel.setOverScrollMode(View.OVER_SCROLL_NEVER);
        gameCarousel.setClipToPadding(false);
        gameCarousel.setClipChildren(false);
        gameCarousel.setHasFixedSize(true);
        gameCarousel.setItemAnimator(null);
        gameCarousel.setItemViewCacheSize(6);
        gameCarousel.setNestedScrollingEnabled(false);
        int sidePad = Math.max(dp(12), (screenW - cardWidthPx) / 2 - dp(16));
        gameCarousel.setPadding(sidePad, dp(4), sidePad, dp(4));
        LinearLayoutManager lm = new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false);
        gameCarousel.setLayoutManager(lm);
        carouselAdapter = new GameCarouselAdapter();
        gameCarousel.setAdapter(carouselAdapter);
        snapHelper = new LinearSnapHelper();
        snapHelper.attachToRecyclerView(gameCarousel);
        gameCarousel.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                applyCoverflowTransform();
                checkSnappedIndex();
            }
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    applyCoverflowTransform();
                    checkSnappedIndex();
                }
            }
        });
        FrameLayout.LayoutParams rvlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        stageWrap.addView(gameCarousel, rvlp);
        loadInstalledGamesAsync();
        consoleRoot.addView(stageWrap);

        LinearLayout bottomDock = new LinearLayout(this);
        bottomDock.setOrientation(LinearLayout.HORIZONTAL);
        bottomDock.setGravity(Gravity.CENTER_VERTICAL);
        bottomDock.setPadding(dp(10), dp(6), dp(10), dp(6));
        bottomDock.setBackground(box(0xE4111419, COL_BORDER, 10f));
        LinearLayout.LayoutParams bdlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bdlp.topMargin = dp(6);
        bottomDock.setLayoutParams(bdlp);

        HorizontalScrollView ctrlScroll = new HorizontalScrollView(this);
        ctrlScroll.setHorizontalScrollBarEnabled(false);
        ctrlScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        ctrlScroll.setFillViewport(true);
        ctrlScroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        controlsStrip = new LinearLayout(this);
        controlsStrip.setOrientation(LinearLayout.HORIZONTAL);
        controlsStrip.setGravity(Gravity.CENTER);
        controlsStrip.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        ctrlScroll.addView(controlsStrip);
        bottomDock.addView(ctrlScroll);
        consoleRoot.addView(bottomDock);

        renderGamingControls();

        final FrameLayout introOverlay = buildStealthIntro(rootWrap, consoleRoot);
        rootWrap.addView(introOverlay);

        setContentView(rootWrap);
        handler.post(telemetryLoop);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityVisible = true;
        isLaunchingGame = false;
        committedHz = getSharedPreferences("termon_hz_prefs", MODE_PRIVATE).getInt("refresh_hz", 60);
        handler.removeCallbacks(telemetryLoop);
        handler.post(telemetryLoop);
        android.content.SharedPreferences sbSp = getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE);
        boolean needRatioReset = sbSp.getBoolean("ratio43_active", false);
        boolean needResReset = sbSp.getBoolean("res_downscaled", false);
        if ((needRatioReset || needResReset)
                && !isLaunchingGame
                && !ShizukuBridge.isWithinDisplayGraceWindow(this)) {
            final Context appCtx = getApplicationContext();
            if (!actionExecutor.isShutdown()) {
                actionExecutor.execute(() -> {
                    if (needRatioReset) ShizukuBridge.applyRatio43(appCtx, false);
                    if (needResReset) ShizukuBridge.applySafeResolutionDownscale(appCtx, false);
                });
            }
        }
        boolean canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        if (!canOverlay) {
            FloatingMonitorService.sSidebarActive = false;
            FloatingMonitorService.sidebarRunning = false;
            getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE).edit().putBoolean("sidebar_enabled", false).apply();
        }
        android.app.NotificationManager dndNm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && dndNm != null && dndNm.isNotificationPolicyAccessGranted()) {
            boolean sysDnd = dndNm.getCurrentInterruptionFilter() != android.app.NotificationManager.INTERRUPTION_FILTER_ALL;
            boolean prefDnd = getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE).getBoolean("dnd_blocked", false);
            if (prefDnd != sysDnd) {
                getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE).edit().putBoolean("dnd_blocked", sysDnd).apply();
                ProfileState.setGamingBoostEnabled(this, sysDnd);
            }
        }
        refreshLiveDesktopFlagStateAsync();
        updateSfxButton();
        renderGamingControls();
        if (carouselAdapter != null) carouselAdapter.notifyDataSetChanged();
        if (!installedGames.isEmpty() && selectedGameIdx >= 0 && selectedGameIdx < installedGames.size()) {
            updateAmbientForIndex(selectedGameIdx, false);
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        cardWidthPx = Math.min(dp(360), Math.max(dp(240), Math.min(screenW - dp(32), Math.round(screenW * 0.54f))));
        if (gameCarousel != null) {
            int sidePad = Math.max(dp(12), (screenW - cardWidthPx) / 2 - dp(16));
            gameCarousel.setPadding(sidePad, dp(4), sidePad, dp(4));
            if (carouselAdapter != null) {
                carouselAdapter.notifyDataSetChanged();
            }
            gameCarousel.post(this::applyCoverflowTransform);
        }
    }

    void refreshLiveDesktopFlagStateAsync() {
        if (destroyed || teleExecutor.isShutdown()) return;
        if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) {
            liveAospDeskState = null;
            return;
        }
        teleExecutor.execute(() -> {
            Boolean live = ShizukuBridge.readDesktopSystemFlagsState();
            if (live != null) {
                liveAospDeskState = live;
                committedDesk = live;
                getSharedPreferences("termon_desktop_flags", MODE_PRIVATE).edit().putBoolean("aosp_desk_on", live).apply();
                handler.post(() -> {
                    if (!destroyed && !isFinishing() && !isDestroyed()) renderGamingControls();
                });
            }
        });
    }

    void updateSfxButton() {
        if (btnSfx == null) return;
        boolean muted = GameSpaceAudio.isMuted(this);
        btnSfx.setText(muted ? "SFX OFF" : "SFX ON");
        btnSfx.setTextColor(muted ? COL_MUTED : COL_TITANIUM);
        btnSfx.setBackground(box(muted ? 0xE012151A : 0xFF1F242D, muted ? COL_BORDER : 0xFF9AA4B4, 8f));
    }

    void applyCoverflowTransform() {
        if (gameCarousel == null) return;
        float rvCenter = gameCarousel.getWidth() * 0.5f;
        if (rvCenter <= 0f) return;
        float denom = Math.max(1f, cardWidthPx * 0.96f);
        float camDist = 14000f * getResources().getDisplayMetrics().density;
        int count = gameCarousel.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = gameCarousel.getChildAt(i);
            float childCenter = (child.getLeft() + child.getRight()) * 0.5f;
            float norm = Math.max(-1f, Math.min(1f, (childCenter - rvCenter) / denom));
            float dist = Math.abs(norm);
            float eased = dist * dist * (3f - 2f * dist);
            float scale = 1.0f - 0.10f * eased;
            float alpha = 1.0f - 0.44f * eased;
            child.setCameraDistance(camDist);
            child.setRotationY(-norm * 10f);
            child.setScaleX(scale);
            child.setScaleY(scale);
            child.setTranslationY(dp(8) * eased);
            child.setAlpha(alpha);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                child.setTranslationZ((1f - eased) * dp(12));
            }
        }
    }

    void checkSnappedIndex() {
        if (gameCarousel == null || snapHelper == null) return;
        RecyclerView.LayoutManager lm = gameCarousel.getLayoutManager();
        if (lm == null) return;
        View snapView = snapHelper.findSnapView(lm);
        if (snapView == null) return;
        int pos = lm.getPosition(snapView);
        if (pos >= 0 && pos < installedGames.size() && pos != selectedGameIdx) {
            selectedGameIdx = pos;
            updateAmbientForIndex(pos, true);
            HapticFeedback.tap(gameCarousel);
            GameSpaceAudio.playTick(this);
        }
    }

    FrameLayout buildStealthIntro(final FrameLayout rootWrap, final View content) { return GameSpaceViews.buildStealthIntro(this, rootWrap, content); }
    void loadInstalledGamesAsync() {
        final Context appCtx = getApplicationContext();
        new Thread(() -> {
            PackageManager pm = appCtx.getPackageManager();
            List<ApplicationInfo> found = new ArrayList<>();
            Map<String, String> labels = new HashMap<>();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (ai == null || ai.packageName == null) continue;
                if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
                if (GameDetector.isGamePackage(appCtx, ai.packageName)) {
                    found.add(ai);
                    labels.put(ai.packageName, String.valueOf(pm.getApplicationLabel(ai)));
                }
            }
            Collections.sort(found, (a, b) -> {
                String la = labels.get(a.packageName);
                String lb = labels.get(b.packageName);
                return (la != null ? la : "").compareToIgnoreCase(lb != null ? lb : "");
            });
            for (ApplicationInfo ai : found) {
                try {
                    Drawable ic = pm.getApplicationIcon(ai);
                    if (ic != null) {
                        gameIconCache.put(ai.packageName, ic);
                        computeGameAccentColor(ai.packageName, ic);
                    }
                } catch (Throwable ignored) {}
            }
            handler.post(() -> {
                if (destroyed || isFinishing() || isDestroyed()) return;
                installedGames.clear();
                installedGames.addAll(found);
                gameLabelCache.clear();
                gameLabelCache.putAll(labels);
                if (selectedGameIdx >= installedGames.size()) selectedGameIdx = 0;
                if (emptyGamesView != null) emptyGamesView.setVisibility(installedGames.isEmpty() ? View.VISIBLE : View.GONE);
                if (gameCarousel != null) gameCarousel.setVisibility(installedGames.isEmpty() ? View.GONE : View.VISIBLE);
                if (carouselAdapter != null) carouselAdapter.notifyDataSetChanged();
                if (!installedGames.isEmpty()) {
                    updateAmbientForIndex(selectedGameIdx, false);
                    if (gameCarousel != null) gameCarousel.post(this::applyCoverflowTransform);
                }
            });
        }, "gs-scan").start();
    }

    Drawable tintedIcon(int resId, int color) {
        Drawable d = ContextCompat.getDrawable(this, resId);
        if (d == null) return null;
        Drawable mut = d.mutate();
        mut.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        return mut;
    }

    static final class IconButtonHolder {
        final LinearLayout root;
        final ImageView icon;
        final TextView label;
        final GradientDrawable bg;
        final int iconRes;

        IconButtonHolder(LinearLayout root, ImageView icon, TextView label, GradientDrawable bg, int iconRes) {
            this.root = root;
            this.icon = icon;
            this.label = label;
            this.bg = bg;
            this.iconRes = iconRes;
        }
    }

    IconButtonHolder createIconButtonHolder(int iconRes, String text, int textColor, int bgFill, int strokeColor, int iconDp, int padH, int padV) {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        GradientDrawable bg = box(bgFill, strokeColor, 7f);
        btn.setBackground(bg);
        ImageView iv = null;
        if (iconRes != 0) {
            iv = new ImageView(this);
            iv.setImageDrawable(tintedIcon(iconRes, textColor));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp));
            ilp.rightMargin = dp(5);
            iv.setLayoutParams(ilp);
            btn.addView(iv);
        }
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setSingleLine(true);
        btn.addView(tv);
        AnimationHelper.attachPressScale(btn);
        return new IconButtonHolder(btn, iv, tv, bg, iconRes);
    }

    void updateIconButtonHolder(IconButtonHolder h, String text, int textColor, int bgFill, int strokeColor, float alpha) {
        if (h == null) return;
        h.label.setText(text);
        h.label.setTextColor(textColor);
        if (h.icon != null) {
            h.icon.setColorFilter(textColor, PorterDuff.Mode.SRC_IN);
        }
        styleBox(h.bg, bgFill, strokeColor);
        h.root.setAlpha(alpha);
    }

    LinearLayout makeIconButton(int iconRes, String text, int textColor, int bgFill, int strokeColor, int iconDp, int padH, int padV) {
        return createIconButtonHolder(iconRes, text, textColor, bgFill, strokeColor, iconDp, padH, padV).root;
    }

    static int mixColor(int base, int overlay, float ratio) {
        float inv = 1f - ratio;
        int r = Math.round(Color.red(base) * inv + Color.red(overlay) * ratio);
        int g = Math.round(Color.green(base) * inv + Color.green(overlay) * ratio);
        int b = Math.round(Color.blue(base) * inv + Color.blue(overlay) * ratio);
        return Color.argb(Color.alpha(base), r, g, b);
    }

    static int mixColorHsv(int startColor, int endColor, float ratio) {
        float t = Math.max(0f, Math.min(1f, ratio));
        float[] a = new float[3];
        float[] b = new float[3];
        Color.colorToHSV(startColor, a);
        Color.colorToHSV(endColor, b);
        float dh = b[0] - a[0];
        if (dh > 180f) dh -= 360f;
        else if (dh < -180f) dh += 360f;
        float[] out = new float[3];
        out[0] = (a[0] + dh * t + 360f) % 360f;
        out[1] = a[1] + (b[1] - a[1]) * t;
        out[2] = a[2] + (b[2] - a[2]) * t;
        int alpha = Math.round(Color.alpha(startColor) + (Color.alpha(endColor) - Color.alpha(startColor)) * t);
        return Color.HSVToColor(alpha, out);
    }

    int computeGameAccentColor(String pkg, Drawable d) {
        if (pkg == null) return 0xFF38BDF8;
        Integer cached = gameAccentCache.get(pkg);
        if (cached != null) return cached;
        int fallback = 0xFF38BDF8;
        Bitmap bmp = null;
        try {
            if (d != null) {
                int sz = 24;
                bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                boolean drawn = false;
                if (d instanceof BitmapDrawable) {
                    Bitmap srcBmp = ((BitmapDrawable) d).getBitmap();
                    if (srcBmp != null && !srcBmp.isRecycled()) {
                        c.drawBitmap(srcBmp, null, new Rect(0, 0, sz, sz), null);
                        drawn = true;
                    }
                }
                if (!drawn) {
                    Drawable.ConstantState cs = d.getConstantState();
                    if (cs != null) {
                        Drawable copy = cs.newDrawable().mutate();
                        copy.setBounds(0, 0, sz, sz);
                        copy.draw(c);
                        drawn = true;
                    }
                }
                if (drawn) {
                    final int buckets = 18;
                    float[] weightSum = new float[buckets];
                    float[] cosSum = new float[buckets];
                    float[] sinSum = new float[buckets];
                    float[] satSum = new float[buckets];
                    float[] valSum = new float[buckets];
                    float[] hsv = new float[3];
                    for (int y = 2; y < sz - 2; y += 2) {
                        for (int x = 2; x < sz - 2; x += 2) {
                            int px = bmp.getPixel(x, y);
                            if (Color.alpha(px) < 180) continue;
                            Color.colorToHSV(px, hsv);
                            if (hsv[1] < 0.22f || hsv[2] < 0.22f) continue;
                            int bIdx = ((int) (hsv[0] / 20f)) % buckets;
                            if (bIdx < 0) bIdx += buckets;
                            float w = 0.5f + hsv[1] * 1.2f + hsv[2] * 0.45f;
                            double rad = Math.toRadians(hsv[0]);
                            weightSum[bIdx] += w;
                            cosSum[bIdx] += (float) (Math.cos(rad) * w);
                            sinSum[bIdx] += (float) (Math.sin(rad) * w);
                            satSum[bIdx] += hsv[1] * w;
                            valSum[bIdx] += hsv[2] * w;
                        }
                    }
                    int bestBucket = -1;
                    float bestWeight = 0f;
                    for (int i = 0; i < buckets; i++) {
                        if (weightSum[i] > bestWeight) {
                            bestWeight = weightSum[i];
                            bestBucket = i;
                        }
                    }
                    if (bestBucket >= 0 && bestWeight > 0f) {
                        float meanHue = (float) Math.toDegrees(Math.atan2(sinSum[bestBucket], cosSum[bestBucket]));
                        if (meanHue < 0f) meanHue += 360f;
                        float meanSat = satSum[bestBucket] / bestWeight;
                        float meanVal = valSum[bestBucket] / bestWeight;
                        hsv[0] = meanHue;
                        hsv[1] = Math.max(0.42f, Math.min(0.78f, meanSat));
                        hsv[2] = Math.max(0.58f, Math.min(0.88f, meanVal));
                        fallback = Color.HSVToColor(0xFF, hsv);
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
        gameAccentCache.put(pkg, fallback);
        return fallback;
    }

    int getGameAccentColor(ApplicationInfo ai) {
        if (ai == null || ai.packageName == null) return 0xFF38BDF8;
        Integer cached = gameAccentCache.get(ai.packageName);
        if (cached != null) return cached;
        return 0xFF38BDF8;
    }

    void updateAmbientForIndex(int idx, boolean animate) {
        if (rootBackdrop == null || idx < 0 || idx >= installedGames.size()) return;
        final int target = getGameAccentColor(installedGames.get(idx));
        if (ambientAnim != null) {
            ambientAnim.cancel();
            ambientAnim = null;
        }
        if (!animate) {
            currentAmbientColor = target;
            rootBackdrop.setAmbientColor(target);
            return;
        }
        final int start = currentAmbientColor;
        ambientAnim = ValueAnimator.ofFloat(0f, 1f);
        ambientAnim.setDuration(300L);
        ambientAnim.setInterpolator(SMOOTH_OUT);
        ambientAnim.addUpdateListener(va -> {
            if (destroyed || rootBackdrop == null) return;
            float f = (Float) va.getAnimatedValue();
            currentAmbientColor = mixColorHsv(start, target, f);
            rootBackdrop.setAmbientColor(currentAmbientColor);
        });
        ambientAnim.start();
    }

    class GameCardHolder extends RecyclerView.ViewHolder {
        final GameSpaceViews.ChamferedGameCard card;
        final FrameLayout iconFrame;
        final GradientDrawable iconFrameBg;
        final ImageView ivIcon;
        final TextView tvIndex;
        final TextView tvName;
        final LinearLayout summaryRow;
        final TextView[] summaryChips = new TextView[3];
        final GradientDrawable[] summaryBgs = new GradientDrawable[3];
        final LinearLayout modeRow;
        final TextView[] modePills = new TextView[4];
        final GradientDrawable[] modeBgs = new GradientDrawable[4];
        final LinearLayout quickRow;
        final IconButtonHolder boostBtn;
        final IconButtonHolder hzBtn;
        final IconButtonHolder dispBtn;
        final LinearLayout resRow;
        final TextView[] resPills = new TextView[4];
        final GradientDrawable[] resBgs = new GradientDrawable[4];
        final LinearLayout btnPlay;
        final GradientDrawable playBg;
        final ImageView playIc;
        final TextView playTv;

        GameCardHolder(GameSpaceViews.ChamferedGameCard root) {
            super(root);
            this.card = root;
            card.setPadding(dp(15), dp(12), dp(15), dp(12));
            RecyclerView.LayoutParams rlp = new RecyclerView.LayoutParams(cardWidthPx, ViewGroup.LayoutParams.MATCH_PARENT);
            rlp.leftMargin = dp(8);
            rlp.rightMargin = dp(8);
            card.setLayoutParams(rlp);

            LinearLayout heroRow = new LinearLayout(GameSpaceActivity.this);
            heroRow.setOrientation(LinearLayout.HORIZONTAL);
            heroRow.setGravity(Gravity.CENTER_VERTICAL);

            iconFrame = new FrameLayout(GameSpaceActivity.this);
            iconFrame.setPadding(dp(3), dp(3), dp(3), dp(3));
            iconFrameBg = box(0xFF1A1E26, 0x33FFFFFF, 14f);
            iconFrame.setBackground(iconFrameBg);
            LinearLayout.LayoutParams iflp = new LinearLayout.LayoutParams(dp(50), dp(50));
            iflp.rightMargin = dp(12);
            iconFrame.setLayoutParams(iflp);

            ivIcon = new ImageView(GameSpaceActivity.this);
            ivIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iconFrame.addView(ivIcon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            heroRow.addView(iconFrame);

            LinearLayout info = new LinearLayout(GameSpaceActivity.this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            tvIndex = new TextView(GameSpaceActivity.this);
            tvIndex.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
            tvIndex.setTypeface(null, Typeface.BOLD);
            tvIndex.setLetterSpacing(0.14f);
            tvIndex.setFontFeatureSettings("tnum");
            info.addView(tvIndex);

            tvName = new TextView(GameSpaceActivity.this);
            tvName.setTextColor(COL_TEXT);
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setMaxLines(1);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = dp(1);
            tvName.setLayoutParams(nlp);
            info.addView(tvName);

            summaryRow = new LinearLayout(GameSpaceActivity.this);
            summaryRow.setOrientation(LinearLayout.HORIZONTAL);
            summaryRow.setGravity(Gravity.CENTER_VERTICAL);
            summaryRow.setClickable(true);
            LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srlp.topMargin = dp(4);
            summaryRow.setLayoutParams(srlp);
            for (int i = 0; i < 3; i++) {
                TextView chip = new TextView(GameSpaceActivity.this);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                chip.setTypeface(null, Typeface.BOLD);
                chip.setSingleLine(true);
                chip.setFontFeatureSettings("tnum");
                chip.setPadding(dp(9), dp(4), dp(9), dp(4));
                GradientDrawable bg = box(COL_ELEVATED, COL_BORDER, 7f);
                chip.setBackground(bg);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = dp(6);
                chip.setLayoutParams(clp);
                summaryChips[i] = chip;
                summaryBgs[i] = bg;
                summaryRow.addView(chip);
            }
            info.addView(summaryRow);

            heroRow.addView(info);

            androidx.core.widget.NestedScrollView cardScroll = new androidx.core.widget.NestedScrollView(GameSpaceActivity.this);
            cardScroll.setFillViewport(true);
            cardScroll.setVerticalScrollBarEnabled(false);
            cardScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            cardScroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            LinearLayout scrollInner = new LinearLayout(GameSpaceActivity.this);
            scrollInner.setOrientation(LinearLayout.VERTICAL);
            scrollInner.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scrollInner.addView(heroRow);

            TextView presetLbl = new TextView(GameSpaceActivity.this);
            presetLbl.setText(Lang.t(GameSpaceActivity.this, "GAME PRESET", "PRESET GAME"));
            presetLbl.setTextColor(COL_MUTED);
            presetLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
            presetLbl.setTypeface(null, Typeface.BOLD);
            presetLbl.setLetterSpacing(0.12f);
            LinearLayout.LayoutParams pllp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pllp.topMargin = dp(8);
            pllp.bottomMargin = dp(4);
            presetLbl.setLayoutParams(pllp);
            scrollInner.addView(presetLbl);

            modeRow = new LinearLayout(GameSpaceActivity.this);
            modeRow.setOrientation(LinearLayout.HORIZONTAL);
            modeRow.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            String[] mLabels = {"Global", Lang.t(GameSpaceActivity.this, "Cooling", "Cooling"), Lang.t(GameSpaceActivity.this, "Balanced", "Balanced"), "Turbo"};
            for (int i = 0; i < 4; i++) {
                TextView mp = new TextView(GameSpaceActivity.this);
                mp.setText(mLabels[i]);
                mp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                mp.setTypeface(null, Typeface.BOLD);
                mp.setGravity(Gravity.CENTER);
                mp.setSingleLine(true);
                mp.setPadding(dp(4), dp(7), dp(4), dp(7));
                GradientDrawable bg = box(COL_ELEVATED, COL_BORDER, 7f);
                mp.setBackground(bg);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < 3) mlp.rightMargin = dp(5);
                mp.setLayoutParams(mlp);
                AnimationHelper.attachPressScale(mp);
                modePills[i] = mp;
                modeBgs[i] = bg;
                modeRow.addView(mp);
            }
            scrollInner.addView(modeRow);

            quickRow = new LinearLayout(GameSpaceActivity.this);
            quickRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qrlp.topMargin = dp(6);
            quickRow.setLayoutParams(qrlp);

            boostBtn = createIconButtonHolder(R.drawable.ic_gs_turbo, Lang.t(GameSpaceActivity.this, "Boost: ON", "Boost: Aktif"), COL_TEXT, COL_ACCENT_SURFACE, COL_TITANIUM, 10, 6, 6);
            LinearLayout.LayoutParams bblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f);
            bblp.rightMargin = dp(5);
            boostBtn.root.setLayoutParams(bblp);
            quickRow.addView(boostBtn.root);

            hzBtn = createIconButtonHolder(R.drawable.ic_gs_hz, "Auto Hz", COL_MUTED, COL_ELEVATED, COL_BORDER, 10, 6, 6);
            LinearLayout.LayoutParams hzlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f);
            hzlp.rightMargin = dp(5);
            hzBtn.root.setLayoutParams(hzlp);
            quickRow.addView(hzBtn.root);

            dispBtn = createIconButtonHolder(R.drawable.ic_game_res, "iPad View", COL_MUTED, COL_ELEVATED, COL_BORDER, 10, 6, 6);
            dispBtn.root.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
            quickRow.addView(dispBtn.root);
            scrollInner.addView(quickRow);

            resRow = new LinearLayout(GameSpaceActivity.this);
            resRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams reslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            reslp.topMargin = dp(6);
            resRow.setLayoutParams(reslp);
            String[] rNames = {"100%", "0.75x", "0.65x", "0.50x"};
            for (int i = 0; i < 4; i++) {
                TextView rp = new TextView(GameSpaceActivity.this);
                rp.setText(rNames[i]);
                rp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                rp.setTypeface(null, Typeface.BOLD);
                rp.setGravity(Gravity.CENTER);
                rp.setSingleLine(true);
                rp.setPadding(dp(4), dp(6), dp(4), dp(6));
                GradientDrawable bg = box(COL_ELEVATED, COL_BORDER, 7f);
                rp.setBackground(bg);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < 3) plp.rightMargin = dp(5);
                rp.setLayoutParams(plp);
                AnimationHelper.attachPressScale(rp);
                resPills[i] = rp;
                resBgs[i] = bg;
                resRow.addView(rp);
            }
            scrollInner.addView(resRow);

            cardScroll.addView(scrollInner);
            card.addView(cardScroll);

            btnPlay = new LinearLayout(GameSpaceActivity.this);
            btnPlay.setOrientation(LinearLayout.HORIZONTAL);
            btnPlay.setGravity(Gravity.CENTER);
            btnPlay.setPadding(dp(14), dp(8), dp(16), dp(8));
            playBg = box(COL_GLOSS_HI, 0xFFFFFFFF, 10f);
            btnPlay.setBackground(playBg);
            LinearLayout.LayoutParams bplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
            bplp.topMargin = dp(8);
            btnPlay.setLayoutParams(bplp);
            playIc = new ImageView(GameSpaceActivity.this);
            playIc.setImageDrawable(tintedIcon(R.drawable.ic_gs_play, COL_GLOSS_INK));
            LinearLayout.LayoutParams pilp = new LinearLayout.LayoutParams(dp(14), dp(14));
            pilp.rightMargin = dp(6);
            playIc.setLayoutParams(pilp);
            btnPlay.addView(playIc);
            playTv = new TextView(GameSpaceActivity.this);
            playTv.setText(Lang.t(GameSpaceActivity.this, "PLAY", "MAINKAN"));
            playTv.setTextColor(COL_GLOSS_INK);
            playTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            playTv.setTypeface(null, Typeface.BOLD);
            playTv.setLetterSpacing(0.08f);
            btnPlay.addView(playTv);
            AnimationHelper.attachPressScale(btnPlay);
            card.addView(btnPlay);
        }
    }

    void openGamePresetSheet(final String pkg, final String label, final Drawable icon, final int accent, final int cardPos) { presetSheet.openGamePresetSheet(pkg, label, icon, accent, cardPos); }
    List<Integer> buildGameHzChoices() {
        List<Integer> hzChoices = new ArrayList<>();
        hzChoices.add(0);
        hzChoices.add(60);
        if (panelSupports90Hz || (panelMaxHz >= 85 && panelMaxHz < 115)) hzChoices.add(90);
        if (panelMaxHz >= 115) hzChoices.add(120);
        return hzChoices;
    }

    void refreshVisibleCardInPlace(int pos) {
        if (gameCarousel == null || pos < 0 || pos >= installedGames.size()) return;
        RecyclerView.ViewHolder vh = gameCarousel.findViewHolderForAdapterPosition(pos);
        if (vh instanceof GameCardHolder) {
            ApplicationInfo ai = installedGames.get(pos);
            String pkg = ai.packageName;
            String cachedLabel = gameLabelCache.get(pkg);
            bindGameCardControls((GameCardHolder) vh, ai, pkg, cachedLabel != null ? cachedLabel : pkg);
        } else if (carouselAdapter != null) {
            carouselAdapter.notifyItemChanged(pos);
        }
    }

    TextView makeSheetLabel(String txt) { return presetSheet.makeSheetLabel(txt); }
    void bindGameCardControls(final GameCardHolder h, final ApplicationInfo ai, final String pkg, final String label) { controlsController.bindGameCardControls(h, ai, pkg, label); }
    class GameCarouselAdapter extends RecyclerView.Adapter<GameCardHolder> {
        @NonNull
        @Override
        public GameCardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new GameCardHolder(new GameSpaceViews.ChamferedGameCard(GameSpaceActivity.this));
        }

        @Override
        public void onBindViewHolder(@NonNull GameCardHolder h, int position) {
            ViewGroup.LayoutParams clp = h.card.getLayoutParams();
            if (clp != null && clp.width != cardWidthPx) {
                clp.width = cardWidthPx;
                h.card.setLayoutParams(clp);
            }
            final ApplicationInfo ai = installedGames.get(position);
            final String pkg = ai.packageName;
            String cachedLabel = gameLabelCache.get(pkg);
            final String label = cachedLabel != null ? cachedLabel : pkg;
            final int accent = getGameAccentColor(ai);
            Drawable appIcon = gameIconCache.get(pkg);

            h.card.setCardAccent(accent);
            styleBox(h.iconFrameBg, 0xFF1A1E26, (accent & 0x00FFFFFF) | 0x44000000);
            h.tvIndex.setText(String.format(Locale.US, "%02d / %02d", position + 1, installedGames.size()));
            h.tvIndex.setTextColor(accent);
            h.tvName.setText(label);
            h.ivIcon.setTag(pkg);
            if (appIcon != null) {
                h.ivIcon.setImageDrawable(appIcon);
            } else {
                h.ivIcon.setImageDrawable(null);
                if (!teleExecutor.isShutdown()) {
                    teleExecutor.execute(() -> {
                        try {
                            Drawable loaded = getPackageManager().getApplicationIcon(ai);
                            if (loaded != null) {
                                gameIconCache.put(pkg, loaded);
                                int acc = computeGameAccentColor(pkg, loaded);
                                handler.post(() -> {
                                    if (!destroyed && !isFinishing() && !isDestroyed() && pkg.equals(h.ivIcon.getTag())) {
                                        h.ivIcon.setImageDrawable(loaded);
                                        h.card.setCardAccent(acc);
                                        styleBox(h.iconFrameBg, 0xFF1A1E26, (acc & 0x00FFFFFF) | 0x44000000);
                                        h.tvIndex.setTextColor(acc);
                                    }
                                });
                            }
                        } catch (Throwable ignored) {}
                    });
                }
            }

            bindGameCardControls(h, ai, pkg, label);

            h.playTv.setText(Lang.t(GameSpaceActivity.this, "PLAY", "MAINKAN"));
            h.btnPlay.setAlpha(1f);
            h.btnPlay.setOnClickListener(v -> {
                long now = SystemClock.uptimeMillis();
                if (isLaunchingGame && (now - lastLaunchClickMs) < 1600L) return;
                isLaunchingGame = true;
                lastLaunchClickMs = now;

                HapticFeedback.success(v);
                GameSpaceAudio.playGameLaunchSound(GameSpaceActivity.this);
                h.playTv.setText(Lang.t(GameSpaceActivity.this, "LAUNCHING...", "MEMULAI..."));
                h.btnPlay.setAlpha(0.80f);

                final int gameMode = ShizukuBridge.getSavedGameMode(GameSpaceActivity.this, pkg);
                if (gameMode >= 0) applyModeSlot(gameMode, pkg);

                final int dispMode = ShizukuBridge.getSavedGameDisplayMode(GameSpaceActivity.this, pkg);
                final float savedRes = ShizukuBridge.getSavedGameResolution(GameSpaceActivity.this, pkg);
                final boolean doBoost = ShizukuBridge.getSavedGameAutoBoost(GameSpaceActivity.this, pkg);
                final int targetHz = ShizukuBridge.getSavedGameTargetHz(GameSpaceActivity.this, pkg);

                if (dispMode != ShizukuBridge.DISPLAY_MODE_NORMAL) {
                    try {
                        Intent guardSvc = new Intent(GameSpaceActivity.this, FloatingMonitorService.class);
                        guardSvc.putExtra(FloatingMonitorService.EXTRA_SHOW_SIDEBAR, FloatingMonitorService.sSidebarActive || getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE).getBoolean("sidebar_enabled", false));
                        guardSvc.putExtra(FloatingMonitorService.EXTRA_SHOW_HUD, ProfileState.isMonitorOverlayEnabled(GameSpaceActivity.this));
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(guardSvc);
                        else startService(guardSvc);
                    } catch (Throwable ignored) {}
                }
                new Thread(() -> {
                    if (doBoost) {
                        AntiFpsDropEngine.runQuickMemoryAndTrim(GameSpaceActivity.this);
                    }
                    if (targetHz > 0 && (RootHandler.isRooted() || ShizukuBridge.isReady())) {
                        ShizukuBridge.setAndVerifyRefreshRate(targetHz);
                        ShizukuBridge.applyGameFpsCap(pkg, targetHz);
                    }
                    if (dispMode != ShizukuBridge.DISPLAY_MODE_NORMAL && (RootHandler.isRooted() || ShizukuBridge.isReady())) {
                        boolean dispOk = ShizukuBridge.applyDisplayMode(GameSpaceActivity.this, ShizukuBridge.DISPLAY_MODE_TABLET);
                        if (!dispOk) {
                            handler.post(() -> {
                                if (!destroyed && !isFinishing() && !isDestroyed()) Toast.makeText(GameSpaceActivity.this, Lang.t(GameSpaceActivity.this, "Failed to apply iPad View", "Gagal menerapkan iPad View"), Toast.LENGTH_SHORT).show();
                            });
                        } else {
                            try { Thread.sleep(220L); } catch (Throwable ignored) {}
                        }
                    } else {
                        if (getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE).getBoolean("ratio43_active", false)) {
                            ShizukuBridge.applyDisplayMode(GameSpaceActivity.this, ShizukuBridge.DISPLAY_MODE_NORMAL);
                        }
                        if (savedRes < 0.99f && ShizukuBridge.supportsPerGameResolution() && (RootHandler.isRooted() || ShizukuBridge.isReady())) {
                            ShizukuBridge.applyGameDownscale(pkg, savedRes);
                            try { Thread.sleep(120L); } catch (Throwable ignored) {}
                        }
                    }
                    handler.post(() -> {
                        if (!destroyed && !isFinishing() && !isDestroyed()) {
                            AntiFpsDropEngine.launchFullscreenApp(GameSpaceActivity.this, pkg);
                            if (pkg.equals(h.ivIcon.getTag())) {
                                h.playTv.setText(Lang.t(GameSpaceActivity.this, "PLAY", "MAINKAN"));
                                h.btnPlay.setAlpha(1f);
                            }
                        }
                    });
                }).start();
                handler.postDelayed(() -> {
                    isLaunchingGame = false;
                    if (!destroyed && !isFinishing() && !isDestroyed() && pkg.equals(h.ivIcon.getTag())) {
                        h.playTv.setText(Lang.t(GameSpaceActivity.this, "PLAY", "MAINKAN"));
                        h.btnPlay.setAlpha(1f);
                    }
                }, 1500L);
            });
        }

        @Override
        public int getItemCount() {
            return installedGames.size();
        }
    }

    void applyModeSlot(int slot, String targetPkg) {
        ProfileState.setSmartModeEnabled(this, slot == 0);
        int m = slot == 1 ? ProfileState.MODE_COOL : (slot == 3 ? ProfileState.MODE_TURBO : ProfileState.MODE_BALANCED);
        ProfileState.setMode(this, m);
        ProfileState.syncAllSurfaces(this);
        final String safePkg = targetPkg != null ? targetPkg : "";
        new Thread(() -> {
            if (RootHandler.isRooted()) {
                if (slot == 3) { GovernorEngine.gaming(); GPUManager.gaming(); }
                else if (slot == 1) { GovernorEngine.cool(); GPUManager.cool(); }
                else { GovernorEngine.balanced(); GPUManager.balanced(); }
            } else if (ShizukuBridge.isReady()) {
                ShizukuBridge.applyTurboShizuku(slot == 3, safePkg);
            }
        }).start();
    }

    @Override
    protected void onPause() {
        activityVisible = false;
        handler.removeCallbacks(telemetryLoop);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        activityVisible = false;
        destroyed = true;
        GameSpaceAudio.cancelStartupChime(this);
        if (ambientAnim != null) {
            ambientAnim.cancel();
            ambientAnim = null;
        }
        if (activePresetDialog != null) {
            try { if (activePresetDialog.isShowing()) activePresetDialog.dismiss(); } catch (Throwable ignored) {}
            activePresetDialog = null;
        }
        try { unregisterReceiver(syncReceiver); } catch (Throwable ignored) {}
        handler.removeCallbacksAndMessages(null);
        try { teleExecutor.shutdownNow(); } catch (Throwable ignored) {}
        try { actionExecutor.shutdownNow(); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    void refreshLiveTelemetry() {
        if (destroyed || teleExecutor.isShutdown()) return;
        teleExecutor.execute(() -> {
            int cpuPct = AntiFpsDropEngine.readCpuUsagePercent();
            int cpuC = ThermalMap.cpuTemp();
            if (cpuC <= 0 && ShizukuBridge.isReady()) cpuC = AntiFpsDropEngine.readCpuTempViaShizuku();
            int[] gpuF = AntiFpsDropEngine.readGpuFreqMhz();
            int gpuC = ThermalMap.gpuTemp();
            if (gpuC <= 0 && ShizukuBridge.isReady()) gpuC = AntiFpsDropEngine.readGpuTempViaShizuku();
            long[] ram = AntiFpsDropEngine.readRamInfo(this);

            int batC = NativeBridge.readBatteryTemp();
            int batPct = -1;
            try {
                Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (bi != null) {
                    if (batC <= 0) {
                        int tenth = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                        if (tenth > 0) batC = tenth / 10;
                    }
                    int lv = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int sc = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (lv >= 0 && sc > 0) batPct = Math.round((lv * 100f) / sc);
                }
            } catch (Throwable ignored) {}

            final float cpuFrac = cpuPct >= 0 ? (cpuPct / 100f) : (cpuC > 0 ? Math.min(1f, Math.max(0f, (cpuC - 25f) / 55f)) : 0f);
            final String cpuVal = cpuPct >= 0 ? (cpuPct + "%") : (cpuC > 0 ? (cpuC + "°C") : "--");
            final String cpuSub = (cpuPct >= 0 && cpuC > 0) ? ("CPU " + cpuC + "°") : "CPU";
            final int cpuAlert = (cpuC >= 70 || cpuPct >= 92) ? 2 : ((cpuC >= 58 || cpuPct >= 80) ? 1 : 0);

            final float gpuFrac = gpuF[0] > 0 && gpuF[1] > 0 ? Math.min(1f, gpuF[0] / (float) gpuF[1]) : (gpuC > 0 ? Math.min(1f, Math.max(0f, (gpuC - 25f) / 55f)) : 0f);
            final String gpuVal = gpuF[0] > 0 ? (gpuF[0] + "M") : (gpuC > 0 ? (gpuC + "°C") : "--");
            final String gpuSub = (gpuF[0] > 0 && gpuC > 0) ? ("GPU " + gpuC + "°") : "GPU";
            final int gpuAlert = gpuC >= 68 ? 2 : (gpuC >= 56 ? 1 : 0);

            final float ramFrac = ram[2] > 0 ? Math.min(1f, ram[2] / 100f) : 0f;
            final String ramVal = ram[2] > 0 ? (ram[2] + "%") : "--";
            final int ramAlert = ram[2] >= 90 ? 2 : (ram[2] >= 80 ? 1 : 0);

            final float batFrac = batPct >= 0 ? Math.min(1f, batPct / 100f) : 0f;
            final String batVal = batPct >= 0 ? (batPct + "%") : "--";
            final String batSub = batC > 0 ? ("BAT " + batC + "°") : "BAT";
            final int batAlert = batC >= 46 ? 2 : (batC >= 42 ? 1 : 0);

            final boolean sparkIsCpu = cpuPct >= 0;
            final float sparkVal = sparkIsCpu ? (cpuPct / 100f) : ramFrac;
            final int sparkAlert = sparkIsCpu ? cpuAlert : ramAlert;
            final String sparkLabel = sparkIsCpu ? "CPU" : "RAM";

            handler.post(() -> {
                if (destroyed || isFinishing() || isDestroyed()) return;
                if (gaugeCpu != null) gaugeCpu.update(cpuFrac, cpuVal, cpuSub, cpuAlert);
                if (gaugeGpu != null) gaugeGpu.update(gpuFrac, gpuVal, gpuSub, gpuAlert);
                if (gaugeRam != null) gaugeRam.update(ramFrac, ramVal, "RAM", ramAlert);
                if (gaugeBat != null) gaugeBat.update(batFrac, batVal, batSub, batAlert);
                if (teleSparkline != null) teleSparkline.pushSample(sparkVal, sparkAlert, sparkLabel);
            });
        });
    }

    static final class DockChipHolder {
        final IconButtonHolder btn;
        Runnable action;

        DockChipHolder(IconButtonHolder btn) {
            this.btn = btn;
        }
    }

    DockChipHolder createDockChip(int iconRes, String initialLabel) { return controlsController.createDockChip(iconRes, initialLabel); }
    void updateDockChip(DockChipHolder holder, String label, boolean active, boolean available, Runnable onClick) { controlsController.updateDockChip(holder, label, active, available, onClick); }
    void ensureDockChipsBuilt() { controlsController.ensureDockChipsBuilt(); }
    List<Integer> buildDockHzSteps() { return controlsController.buildDockHzSteps(); }
    void renderGamingControls() { controlsController.renderGamingControls(); }
    GameSpaceViews.TeleGaugeView addTeleGauge(LinearLayout parent, String label) {
        GameSpaceViews.TeleGaugeView g = new GameSpaceViews.TeleGaugeView(this, label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        g.setLayoutParams(lp);
        parent.addView(g);
        return g;
    }

}
