package com.ilmi.termon.monitor;

import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.widget.EditText;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.R;
import com.ilmi.termon.utils.Lang;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.BatteryDrainTracker;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.TermonModuleManager;
import com.ilmi.termon.core.AntiFpsDropEngine;
import com.ilmi.termon.core.ChargingManager;
import com.ilmi.termon.core.NodeCapability;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.ThermalMap;
import com.ilmi.termon.tile.GamingTile;
import com.ilmi.termon.security.SecurityToolkit;
import com.ilmi.termon.service.TermonAccessibilityService;
import com.ilmi.termon.ui.widget.MiniTermonLogoView;
import com.ilmi.termon.utils.HapticFeedback;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public class FloatingMonitorService extends Service {
    private final FloatingOverlayExtras overlayExtras = new FloatingOverlayExtras(this);
    private final FloatingMacBarController macBarController = new FloatingMacBarController(this);
    private final FloatingAppTrayController appTrayController = new FloatingAppTrayController(this);
    public static final String EXTRA_SHOW_HUD = "show_hud";
    public static final String EXTRA_SHOW_SIDEBAR = "show_sidebar";
    public static volatile boolean sSidebarActive = false;
    public static volatile boolean sidebarRunning = false;
    public static volatile boolean hudRunning = false;
    static volatile FloatingMonitorService activeInstance;

    public static boolean isServiceAlive() {
        return activeInstance != null;
    }

    public static void dismissWindowBar() {
        FloatingMonitorService inst = activeInstance;
        if (inst != null) inst.handler.post(inst::removeMacWindowBar);
    }

    static final String CHANNEL_ID = "float_mon";
    static final String THERMAL_ALERT_CHANNEL_ID = "termon_thermal_alert";
    static final String SIDEBAR_PREFS = "termon_sidebar_prefs";
    static final String KEY_PINNED_APPS = "pinned_popup_apps";
    static final int NOTIF_ID = 9003;
    static final int THERMAL_ALERT_NOTIF_ID = 9005;
    static final PathInterpolator MAC_SPRING = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    static final PathInterpolator MAC_CLOSE_EASE = new PathInterpolator(0.16f, 1.0f, 0.30f, 1.0f);

    static final int COL_BLADE_BG = 0xFA090B0E;
    static final int COL_SURFACE = 0xFF12161D;
    static final int COL_TEXT_PRI = 0xFFFAFAFA;
    static final int COL_TEXT_SEC = 0xFFA1A1AA;
    static final int COL_TEXT_DIM = 0xFF71717A;

    static final int COL_ACCENT_SMART = ProfileState.getModeOverlayAccentColor(ProfileState.SLOT_SMART);
    static final int COL_ACCENT_ECO = ProfileState.getModeOverlayAccentColor(ProfileState.SLOT_COOL);
    static final int COL_ACCENT_BAL = ProfileState.getModeOverlayAccentColor(ProfileState.SLOT_BALANCED);
    static final int COL_ACCENT_TURBO = ProfileState.getModeOverlayAccentColor(ProfileState.SLOT_TURBO);
    static final int COL_WARN_AMBER = 0xFFF59E0B;
    static final int COL_RING_CORAL = 0xFFF43F5E;
    static final int COL_RING_CYAN = 0xFF38BDF8;

    WindowManager windowManager;
    WindowManager.LayoutParams hudParams, handleParams, panelParams, afkParams, winBarParams;

    LinearLayout hudView, metricsExtra;
    TextView tvFps, tvCpu, tvGpu, tvBat;
    FloatingOverlayViews.ChevronIconView hudChevron;
    ImageView ivFps, ivCpu, ivGpu, ivBat;
    boolean collapsed = false;

    FrameLayout edgeHandleView;
    View edgeHandlePill;
    FrameLayout sidebarScrimView;
    FloatingOverlayViews.BeveledBladeContainer bladeRoot;
    FloatingOverlayViews.TelemetryStripView telemetryView;
    FloatingOverlayViews.MedallionWheelView rotaryWheel;
    TextView sbBatPill;
    TextView sbPingPill;
    FrameLayout modeTrack;
    View modeIndicator;
    ObjectAnimator modeIndicatorAnim;
    ValueAnimator accentTransitionAnim;
    GradientDrawable modeIndicatorBg;
    TextView sbModeSmart, sbModeEco, sbModeBal, sbModeTurbo;
    LinearLayout brightnessPopup;
    ImageView sbBrightAutoBtn;
    ImageView sbBrightLockIcon;
    boolean sliderLocked = false;
    boolean userDraggingBrightness = false;
    long lastSidebarBrightWriteMs = 0L;
    android.database.ContentObserver brightnessObserver;
    long lastSmartRamTrimMs = 0L;
    volatile boolean smartThermalActive = false;
    FloatingOverlayViews.ChamferedRailContainer floatingAppRail;
    int maxDeviceBrightness = 255;
    Runnable afkDimBackRunnable;
    Runnable afkPixelShiftRunnable;
    Runnable searchDebounceRunnable;
    long lastThermalAlertMs = 0L;
    final LruCache<String, Bitmap> iconCache = new LruCache<String, Bitmap>(2560) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    volatile List<AppEntry> cachedAllApps = null;
    volatile boolean appsLoading = false;
    volatile boolean fpsIsKernelReal = false;
    volatile int displayRefreshHz = 60;
    FloatingOverlayViews.ChamferedPopupContainer appTrayPopup;
    FloatingOverlayViews.ChamferedPopupContainer activeAudioPicker;
    View crosshairOverlayView;
    WindowManager.LayoutParams crosshairLp;
    int crosshairMode = 0;
    int crosshairColorIdx = 0;
    int crosshairSizeIdx = 1;
    int crosshairOffX = 0;
    int crosshairOffY = 0;
    static final int[] CROSSHAIR_COLORS = {0xFF00FF66, 0xFFFFFFFF, 0xFFFF2A4A, 0xFFFFD600, 0xFF00E5FF};
    static final String[] CROSSHAIR_STYLE_NAMES = {"Mati", "Dot", "Plus", "T-Post", "Cross-Dot", "Hipfire"};
    static final float[] CROSSHAIR_SCALES = {0.82f, 1.00f, 1.28f};

    android.media.audiofx.Equalizer gameEqualizer;
    android.media.audiofx.LoudnessEnhancer gameLoudness;
    int audioEqMode = 0;
    static final String[] AUDIO_EQ_NAMES = {"Normal", "Footstep", "Bass", "Vokal"};

    View visualFilterView;
    int visualFilterMode = 0;
    static final String[] VISUAL_FILTER_NAMES = {"Mati", "Hangat", "Redup", "Gelap"};
    static final int[] VISUAL_FILTER_COLORS = {0x00000000, 0x12FF8A2B, 0x24000000, 0x42000000};

    View pingOverlayView;
    TextView tvPingOverlayText;
    volatile boolean pingActive = false;
    volatile int lastPingMs = -1;
    volatile int pingGen = 0;
    volatile java.net.Socket activePingSocket;
    Thread pingWorkerThread;

    View edgeGuardLeft;
    View edgeGuardRight;
    int edgeGuardMode = 0;
    static final String[] EDGE_GUARD_NAMES = {"Mati", "Tipis", "Sedang", "Tebal"};
    static final int[] EDGE_GUARD_DP = {0, 12, 20, 28};
    LinearLayout appSearchBar;
    TextView appTrayTitle, appTrayAddBtn;
    EditText appSearchInput;
    String appSearchQuery = "";
    TextView sbBrightLockBtn;
    SeekBar sbBrightSeek;
    volatile int pendingShzBright = -1;
    volatile boolean shzBrightRunning = false;
    volatile boolean writeSettingsAutoGrantTried = false;
    final Runnable shzBrightTask = new Runnable() {
        @Override
        public void run() {
            if (shzBrightRunning) return;
            final int target = pendingShzBright;
            if (target < 0) return;
            pendingShzBright = -1;
            shzBrightRunning = true;
            try {
                AntiFpsDropEngine.setBrightnessRoot(target);
            } catch (Throwable ignored) {
            } finally {
                shzBrightRunning = false;
                if (pendingShzBright >= 0 && bgHandler != null) {
                    bgHandler.removeCallbacks(this);
                    bgHandler.postDelayed(this, 40L);
                }
            }
        }
    };
    FrameLayout afkOverlayView;
    View closingAfkOverlayView;
    View closingSidebarScrimView;
    View closingSidebarBladeView;
    final java.util.concurrent.atomic.AtomicLong modeSwitchGen = new java.util.concurrent.atomic.AtomicLong(0L);
    final java.util.concurrent.atomic.AtomicBoolean resToggleInFlight = new java.util.concurrent.atomic.AtomicBoolean(false);
    final AtomicBoolean bypassToggleInFlight = new AtomicBoolean(false);
    Runnable sidebarReopenRunnable;
    View screenshotFlashView;
    TextView afkClockView, afkBatView;

    LinearLayout winBarView;
    boolean winBarMini = false;
    volatile String activeFloatingPkg = "";
    volatile String lastGameBannerPkg = "";
    volatile int bannerNonGameTicks = 0;
    volatile long lastGameBannerShownMs = 0L;
    volatile String lastGameBannerShownPkg = "";
    volatile String lastShieldedFgPkg = "";
    GameLaunchBannerOverlay gameLaunchBanner;
    GameSessionSummaryOverlay gameSessionSummary;
    volatile long sessionStartMs = 0L;
    volatile int sessionStartBatPct = -1;
    volatile int sessionLastBatPct = -1;
    volatile long sessionFpsSum = 0L;
    volatile int sessionFpsCount = 0;
    volatile int sessionMinLow1 = 0;
    volatile int sessionPeakCpu = 0;
    volatile int sessionPeakBat = 0;
    boolean handleDraggedByUser = false;
    volatile boolean resDownscaled = false;
    volatile boolean bgFrozen = false;

    volatile boolean wantHud = false;
    volatile boolean wantSidebar = false;
    volatile boolean sidebarOpen = false;
    boolean dockRight = false;
    volatile boolean dndBlocked = false;
    volatile boolean brightLocked = false;
    volatile boolean fpsStabilityOn = false;
    boolean brightnessOpen = false;
    boolean appTrayOpen = false;
    boolean appPickerMode = false;
    volatile boolean fpsTrackingActive = false;
    volatile boolean fgStarted = false;
    volatile boolean isRooted = false;
    volatile boolean rootProbeSettled = false;
    int currentAccentColor = COL_ACCENT_BAL;

    final List<WheelAction> wheelActions = new ArrayList<>();

    final Handler handler = new Handler(Looper.getMainLooper());
    HandlerThread workerThread;
    volatile Handler bgHandler;
    volatile boolean serviceDestroyed = false;

    void postBg(Runnable r) {
        Handler h = bgHandler;
        if (h != null && r != null && !serviceDestroyed) {
            h.post(r);
        }
    }

    final Runnable fadeHandleTask = () -> {
        if (edgeHandlePill != null && !sidebarOpen) {
            edgeHandlePill.animate().alpha(0.68f).setDuration(320L).start();
        }
    };

    volatile int currentFps = 0;
    volatile int currentFpsLow1 = 0;
    volatile int fpsMissCount = 0;
    volatile long winBarShownAtMs = 0L;

    int readKernelFpsIfRoot(String knownFg) {
        boolean shz = com.ilmi.termon.core.ShizukuBridge.isReady();
        if (!isRooted && !shz) {
            fpsIsKernelReal = false;
            currentFps = 0;
            return -1;
        }
        if (!isRooted) {
            String fg = (knownFg != null && !knownFg.isEmpty()) ? knownFg : com.ilmi.termon.core.GameDetector.getForegroundPackage(this);
            int[] sfStats = AntiFpsDropEngine.readRealForegroundFpsStats(this, fg);
            if (sfStats[0] > 0) {
                int cap = Math.max(30, displayRefreshHz);
                int clampedFps = Math.min(cap, sfStats[0]);
                int clampedLow = Math.min(clampedFps, sfStats[1] > 0 ? sfStats[1] : clampedFps);
                fpsIsKernelReal = true;
                fpsMissCount = 0;
                currentFpsLow1 = clampedLow;
                return clampedFps;
            }
            fpsMissCount++;
            if (fpsMissCount >= 3) {
                fpsIsKernelReal = false;
                currentFpsLow1 = 0;
                currentFps = 0;
            }
            return -1;
        }
        String[] paths = new String[]{
            "/sys/class/drm/sde-crtc-0/measured_fps",
            "/sys/class/graphics/fb0/measured_fps",
            "/sys/module/ged/parameters/gpu_fps",
            "/sys/kernel/fpsgo/common/fpsgo_status"
        };
        for (String p : paths) {
            try {
                java.io.File f = new java.io.File(p);
                if (f.canRead()) {
                    try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f))) {
                        String line = br.readLine();
                        if (line != null) {
                            int parsed = parseFpsNumber(line);
                            if (parsed >= 5 && parsed <= 165) {
                                fpsIsKernelReal = true;
                                return parsed;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        try {
            String out = RootHandler.executeCommand("cat /sys/class/drm/sde-crtc-0/measured_fps /sys/class/graphics/fb0/measured_fps /sys/module/ged/parameters/gpu_fps 2>/dev/null | head -n 1");
            if (out != null && !out.trim().isEmpty()) {
                int parsed = parseFpsNumber(out);
                if (parsed >= 5 && parsed <= 165) {
                    fpsIsKernelReal = true;
                    return parsed;
                }
            }
        } catch (Throwable ignored) {}
        String fgRoot = com.ilmi.termon.core.GameDetector.getForegroundPackage(this);
        int[] sfRootStats = AntiFpsDropEngine.readRealForegroundFpsStats(this, fgRoot);
        if (sfRootStats[0] > 0) {
            int cap = Math.max(30, displayRefreshHz);
            int clampedFps = Math.min(cap, sfRootStats[0]);
            int clampedLow = Math.min(clampedFps, sfRootStats[1] > 0 ? sfRootStats[1] : clampedFps);
            fpsIsKernelReal = true;
            fpsMissCount = 0;
            currentFpsLow1 = clampedLow;
            return clampedFps;
        }
        fpsMissCount++;
        if (fpsMissCount >= 3) {
            fpsIsKernelReal = false;
            currentFpsLow1 = 0;
            currentFps = 0;
        }
        return -1;
    }

    int parseFpsNumber(String raw) {
        if (raw == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3})(?:\\.\\d+)?").matcher(raw);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (Throwable ignored) {}
        }
        return -1;
    }

    void loadIconAsync(final String pkg, final ImageView target, final int sizeDp) {
        if (pkg == null || target == null) return;
        target.setTag(pkg);
        Bitmap cached = iconCache.get(pkg);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }
        if (bgHandler == null) return;
        postBg(() -> {
            Bitmap bmp = iconCache.get(pkg);
            if (bmp == null || bmp.isRecycled()) {
                try {
                    Drawable d = getPackageManager().getApplicationIcon(pkg);
                    int px = Math.max(24, dp(sizeDp));
                    Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(b);
                    d.setBounds(0, 0, px, px);
                    d.draw(c);
                    iconCache.put(pkg, b);
                    bmp = b;
                } catch (Throwable ignored) {}
            }
            final Bitmap finalBmp = bmp;
            if (finalBmp != null) {
                handler.post(() -> {
                    if (pkg.equals(target.getTag())) {
                        target.setImageBitmap(finalBmp);
                    }
                });
            }
        });
    }

    static class WheelAction {
        final String id;
        final String title;
        final int iconRes;
        final int ringColor;
        Drawable cachedDrawable;
        String subtitle;
        boolean active;
        boolean needRoot;
        boolean partialMode;
        float tapPop = 0f;
        float ripple = 0f;
        final Runnable onClick;
        Runnable onLongClick;

        WheelAction(String id, String title, int iconRes, int ringColor, String subtitle, Runnable onClick) {
            this.id = id;
            this.title = title;
            this.iconRes = iconRes;
            this.ringColor = ringColor;
            this.subtitle = subtitle;
            this.onClick = onClick;
        }
    }

    static class AppEntry {
        final String pkg;
        final String label;
        AppEntry(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, buildNotification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, buildNotification());
            }
            fgStarted = true;
        } catch (Throwable t) {
            fgStarted = false;
            stopSelf();
            return;
        }
        activeInstance = this;
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        workerThread = new HandlerThread("termon-telemetry");
        workerThread.start();
        bgHandler = new Handler(workerThread.getLooper());

        SharedPreferences sp = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE);
        dockRight = sp.getBoolean("dock_right", false);
        dndBlocked = sp.getBoolean("dnd_blocked", false);
        brightLocked = sp.getBoolean("bright_locked", false);
        bgFrozen = sp.getBoolean("bg_frozen", false);
        crosshairMode = Math.max(0, Math.min(5, sp.getInt("crosshair_mode", 0)));
        crosshairColorIdx = Math.max(0, Math.min(CROSSHAIR_COLORS.length - 1, sp.getInt("crosshair_color", 0)));
        crosshairSizeIdx = Math.max(0, Math.min(CROSSHAIR_SCALES.length - 1, sp.getInt("crosshair_size", 1)));
        crosshairOffX = Math.max(-20, Math.min(20, sp.getInt("crosshair_off_x", 0)));
        crosshairOffY = Math.max(-20, Math.min(20, sp.getInt("crosshair_off_y", 0)));
        if (crosshairMode > 0) handler.post(this::ensureCrosshairOverlay);
        audioEqMode = Math.max(0, Math.min(AUDIO_EQ_NAMES.length - 1, sp.getInt("audio_eq_mode", 0)));
        visualFilterMode = Math.max(0, Math.min(VISUAL_FILTER_COLORS.length - 1, sp.getInt("visual_filter_mode", 0)));
        edgeGuardMode = Math.max(0, Math.min(EDGE_GUARD_DP.length - 1, sp.getInt("edge_guard_mode", 0)));
        if (audioEqMode > 0) {
            final int savedEq = audioEqMode;
            handler.post(() -> { if (!serviceDestroyed) applyAudioEqMode(savedEq); });
        }
        if (visualFilterMode > 0) {
            final int savedFilter = visualFilterMode;
            handler.post(() -> { if (!serviceDestroyed) applyVisualFilterMode(savedFilter); });
        }
        if (edgeGuardMode > 0) {
            final int savedEdge = edgeGuardMode;
            handler.post(() -> { if (!serviceDestroyed) applyEdgeGuardMode(savedEdge); });
        }
        fpsStabilityOn = ProfileState.isAllCoresEnabled(this);
        try {
            int maxPanel = com.ilmi.termon.core.ShizukuBridge.getPanelMaxRefreshHz(this);
            if (maxPanel >= 30 && maxPanel <= 165) displayRefreshHz = maxPanel;
            SharedPreferences hspInit = getSharedPreferences("termon_hz_prefs", MODE_PRIVATE);
            if (hspInit.getInt("refresh_hz", 60) > displayRefreshHz) {
                hspInit.edit().putInt("refresh_hz", displayRefreshHz).apply();
            }
        } catch (Throwable ignored) {}
        postBg(() -> {
            boolean rooted = false;
            try {
                rooted = SecurityToolkit.isRootAvailable();
            } catch (Throwable ignored) {}
            isRooted = rooted;
            rootProbeSettled = true;
            if (rooted) {
                try {
                    int myPid = android.os.Process.myPid();
                    new Thread(() -> RootHandler.executeCommand("echo -900 > /proc/" + myPid + "/oom_score_adj 2>/dev/null")).start();
                } catch (Throwable ignored) {}
            }
            handler.post(() -> {
                if (serviceDestroyed) return;
                updateFpsTrackingState();
                syncWheelStates();
            });
        });
        try {
            android.content.IntentFilter sf = new android.content.IntentFilter("com.ilmi.termon.ACTION_SYNC_SURFACES");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(surfaceSyncReceiver, sf, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(surfaceSyncReceiver, sf);
            }
        } catch (Throwable ignored) {}
        try {
            android.content.IntentFilter scrFilter = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOnReceiver, scrFilter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenOnReceiver, scrFilter);
            }
        } catch (Throwable ignored) {}
        if (bgHandler != null) {
            postBg(() -> {
                if (RootHandler.isRooted() || com.ilmi.termon.core.ShizukuBridge.isReady()) {
                    com.ilmi.termon.core.ShizukuBridge.whitelistBatteryAndBackground(FloatingMonitorService.this);
                }
            });
        }
        scheduleTelemetryTick();
    }

    final android.content.BroadcastReceiver surfaceSyncReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handler.post(() -> {
                if (serviceDestroyed) return;
                int slot = activeModeSlot();
                positionModeIndicator(slot, true);
                animateAccentTransition(accentForSlot(slot));
                syncWheelStates();
            });
        }
    };

    volatile Runnable telemetryTickRunnable;
    final android.content.BroadcastReceiver screenOnReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (serviceDestroyed) return;
            Handler h = bgHandler;
            Runnable r = telemetryTickRunnable;
            if (h != null && r != null) {
                h.removeCallbacks(r);
                h.post(r);
            }
        }
    };

    void updateFpsTrackingState() {
        if (wantHud && rootProbeSettled && !isRooted && !com.ilmi.termon.core.ShizukuBridge.isReady()) {
            wantHud = false;
            hudRunning = false;
            ProfileState.setMonitorOverlayEnabled(this, false);
            removeHud();
        }
        boolean needFps = wantHud || sidebarOpen;
        fpsTrackingActive = needFps;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!fgStarted) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            if (intent.hasExtra(EXTRA_SHOW_HUD)) wantHud = intent.getBooleanExtra(EXTRA_SHOW_HUD, false);
            if (intent.hasExtra(EXTRA_SHOW_SIDEBAR)) {
                wantSidebar = intent.getBooleanExtra(EXTRA_SHOW_SIDEBAR, false);
                getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putBoolean("sidebar_enabled", wantSidebar).apply();
            }
            if (!intent.hasExtra(EXTRA_SHOW_HUD) && !intent.hasExtra(EXTRA_SHOW_SIDEBAR)) {
                wantHud = true;
            }
        } else {
            wantHud = ProfileState.isMonitorOverlayEnabled(this);
            wantSidebar = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("sidebar_enabled", false);
        }

        hudRunning = wantHud;
        sidebarRunning = wantSidebar;
        GamingTile.requestSync(this);

        if (wantHud) ensureHudShown(); else removeHud();
        if (wantSidebar) ensureEdgeHandleShown(); else removeSidebarAll();
        updateFpsTrackingState();
        ProfileState.syncAllSurfaces(this);

        bgFrozen = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("bg_frozen", false);
        boolean keepBgGuard = com.ilmi.termon.core.DailyPerfEngine.isChargeAlarmEnabled(this)
            || com.ilmi.termon.core.DailyPerfEngine.isThermalGuardEnabled(this)
            || com.ilmi.termon.core.DailyPerfEngine.isAntiFcEnabled(this)
            || getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("ratio43_active", false)
            || bgFrozen;
        if (!wantHud && !wantSidebar && !keepBgGuard) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (bgHandler != null) {
            postBg(() -> {
                try {
                    if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
                        com.ilmi.termon.core.ShizukuBridge.whitelistBatteryAndBackground(FloatingMonitorService.this);
                    }
                } catch (Throwable ignored) {}
            });
        }
        return START_STICKY;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            iconCache.evictAll();
            cachedAllApps = null;
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (wantSidebar || wantHud) {
            try {
                Intent restart = new Intent(getApplicationContext(), FloatingMonitorService.class);
                restart.putExtra(EXTRA_SHOW_HUD, wantHud);
                restart.putExtra(EXTRA_SHOW_SIDEBAR, wantSidebar);
                int pFlags = PendingIntent.FLAG_ONE_SHOT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
                boolean canBgFgs = Build.VERSION.SDK_INT < Build.VERSION_CODES.S;
                if (!canBgFgs) {
                    android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                    canBgFgs = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
                }
                if (!canBgFgs) return;
                PendingIntent pi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? PendingIntent.getForegroundService(getApplicationContext(), 8401, restart, pFlags)
                    : PendingIntent.getService(getApplicationContext(), 8401, restart, pFlags);
                AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                if (am != null) {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1200L, pi);
                }
            } catch (Throwable ignored) {}
        }
    }

    void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Termon Overlay", NotificationManager.IMPORTANCE_LOW);
            NotificationChannel alertCh = new NotificationChannel(THERMAL_ALERT_CHANNEL_ID, Lang.t(this, "Termon Thermal Alerts", "Peringatan Suhu Termon"), NotificationManager.IMPORTANCE_HIGH);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(ch);
                nm.createNotificationChannel(alertCh);
            }
        }
    }

    void maybeNotifyThermalAlert(int cpuTemp) {
        if (cpuTemp <= 0 || serviceDestroyed) return;
        int limit = ProfileState.getThermalAlertLimit(this);
        if (limit <= 0 || cpuTemp < limit) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastThermalAlertMs < 120_000L) return;
        if (Build.VERSION.SDK_INT >= 33
            && ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        lastThermalAlertMs = now;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                Notification n = new NotificationCompat.Builder(this, THERMAL_ALERT_CHANNEL_ID)
                    .setContentTitle(Lang.t(this, "CPU Thermal Alert " + cpuTemp + "°C", "Peringatan Suhu CPU " + cpuTemp + "°C"))
                    .setContentText(Lang.t(this, "Temperature exceeded " + limit + "°C limit. Consider reducing load or enabling Cooling Mode.", "Suhu melebihi batas " + limit + "°C. Pertimbangkan turunkan beban atau aktifkan Mode Cooling."))
                    .setSmallIcon(R.drawable.ic_notif_termon)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .build();
                nm.notify(THERMAL_ALERT_NOTIF_ID, n);
            }
        } catch (Throwable ignored) {}
    }

    Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(Lang.t(this, "Game Sidebar active", "Panel Pintasan Game aktif"))
            .setContentText(Lang.t(this, "FPS HUD and screen shortcuts are running in the background", "HUD FPS dan pintasan layar berjalan di latar belakang"))
            .setSmallIcon(R.drawable.ic_notif_termon)
            .setOngoing(true)
            .build();
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    boolean canDrawOverlayNow() {
        return windowManager != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this));
    }

    int[] getSafeOverlayInsets() {
        int left = 0;
        int top = 0;
        int right = 0;
        int bottom = 0;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
                android.view.WindowInsets wi = windowManager.getCurrentWindowMetrics().getWindowInsets();
                android.graphics.Insets ins = wi.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.systemBars()
                );
                left = Math.max(0, ins.left);
                top = Math.max(0, ins.top);
                right = Math.max(0, ins.right);
                bottom = Math.max(0, ins.bottom);
            }
        } catch (Throwable ignored) {}
        return new int[]{left, top, right, bottom};
    }

    int[] getDisplayCutoutInsets() {
        int left = 0, top = 0, right = 0, bottom = 0;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
                android.view.WindowInsets wi = windowManager.getMaximumWindowMetrics().getWindowInsets();
                android.graphics.Insets ins = wi.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.displayCutout());
                left = Math.max(0, ins.left);
                top = Math.max(0, ins.top);
                right = Math.max(0, ins.right);
                bottom = Math.max(0, ins.bottom);
            }
        } catch (Throwable ignored) {}
        return new int[]{left, top, right, bottom};
    }

    int[] getRealScreenSize() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
                android.graphics.Rect b = windowManager.getMaximumWindowMetrics().getBounds();
                if (b.width() > 0 && b.height() > 0) {
                    return new int[]{b.width(), b.height()};
                }
            }
            if (windowManager != null && windowManager.getDefaultDisplay() != null) {
                android.graphics.Point p = new android.graphics.Point();
                windowManager.getDefaultDisplay().getRealSize(p);
                if (p.x > 0 && p.y > 0) {
                    return new int[]{p.x, p.y};
                }
            }
        } catch (Throwable ignored) {}
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    void applyCutoutEdge(WindowManager.LayoutParams lp) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
    }

    GradientDrawable roundedBox(int fill, int stroke, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        if (stroke != 0) gd.setStroke(dp(1), stroke);
        return gd;
    }

    int withAlpha(int color, int alpha0to255) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, alpha0to255))) << 24);
    }

    int activeModeSlot() {
        if (ProfileState.isSmartModeEnabled(this)) return 0;
        int m = ProfileState.getMode(this);
        if (m == ProfileState.MODE_COOL) return 1;
        if (m == ProfileState.MODE_TURBO) return 3;
        return 2;
    }

    int accentForSlot(int slot) {
        if (slot == 0) return COL_ACCENT_SMART;
        if (slot == 1) return COL_ACCENT_ECO;
        if (slot == 3) return COL_ACCENT_TURBO;
        return COL_ACCENT_BAL;
    }

    @SuppressLint("ClickableViewAccessibility")
    void attachBounce(View v) {
        v.setOnTouchListener((view, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90L).start();
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(170L).setInterpolator(MAC_SPRING).start();
            }
            return false;
        });
    }

    LinearLayout buildMetricSlot(int iconRes, boolean first) {
        LinearLayout slot = new LinearLayout(this);
        slot.setOrientation(LinearLayout.HORIZONTAL);
        slot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        if (!first) slp.leftMargin = dp(8);
        slot.setLayoutParams(slp);

        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(12), dp(12));
        ilp.rightMargin = dp(3);
        iv.setLayoutParams(ilp);
        slot.addView(iv);

        TextView tv = new TextView(this);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            tv.setFontFeatureSettings("tnum");
        }
        tv.setIncludeFontPadding(false);
        tv.setText("--");
        slot.addView(tv);
        return slot;
    }

    @SuppressLint("ClickableViewAccessibility")
    void ensureHudShown() {
        if (hudView != null || !canDrawOverlayNow()) return;

        hudView = new LinearLayout(this);
        hudView.setOrientation(LinearLayout.HORIZONTAL);
        hudView.setGravity(Gravity.CENTER_VERTICAL);
        hudView.setPadding(dp(10), dp(6), dp(9), dp(6));
        hudView.setBackground(roundedBox(0xE80A0E15, 0x33FFFFFF, 22f));

        LinearLayout fpsSlot = buildMetricSlot(R.drawable.ic_hud_fps, true);
        ivFps = (ImageView) fpsSlot.getChildAt(0);
        tvFps = (TextView) fpsSlot.getChildAt(1);
        tvFps.setText("--");
        tvFps.setTextColor(COL_ACCENT_ECO);
        ivFps.setColorFilter(0xD8FFFFFF);
        hudView.addView(fpsSlot);

        metricsExtra = new LinearLayout(this);
        metricsExtra.setOrientation(LinearLayout.HORIZONTAL);
        metricsExtra.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout cpuSlot = buildMetricSlot(R.drawable.ic_hud_cpu, false);
        ivCpu = (ImageView) cpuSlot.getChildAt(0);
        tvCpu = (TextView) cpuSlot.getChildAt(1);
        metricsExtra.addView(cpuSlot);

        LinearLayout gpuSlot = buildMetricSlot(R.drawable.ic_hud_gpu, false);
        ivGpu = (ImageView) gpuSlot.getChildAt(0);
        tvGpu = (TextView) gpuSlot.getChildAt(1);
        metricsExtra.addView(gpuSlot);

        LinearLayout batSlot = buildMetricSlot(R.drawable.ic_hud_bat, false);
        ivBat = (ImageView) batSlot.getChildAt(0);
        tvBat = (TextView) batSlot.getChildAt(1);
        metricsExtra.addView(batSlot);
        hudView.addView(metricsExtra);

        hudChevron = new FloatingOverlayViews.ChevronIconView(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(12), dp(14));
        clp.leftMargin = dp(5);
        hudChevron.setLayoutParams(clp);
        hudChevron.setPointRight(collapsed);
        hudView.addView(hudChevron);

        hudParams = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        applyCutoutEdge(hudParams);
        int[] safeIns = getSafeOverlayInsets();
        hudParams.gravity = Gravity.TOP | Gravity.START;
        hudParams.x = Math.max(dp(12), safeIns[0] + dp(8));
        hudParams.y = Math.max(dp(48), safeIns[1] + dp(8));

        hudView.setOnTouchListener(new View.OnTouchListener() {
            private int ix, iy;
            private float tx, ty;
            private boolean dragged;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        ix = hudParams.x;
                        iy = hudParams.y;
                        tx = e.getRawX();
                        ty = e.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - tx);
                        int dy = Math.round(e.getRawY() - ty);
                        if (Math.abs(dx) > dp(12) || Math.abs(dy) > dp(12)) dragged = true;
                        hudParams.x = ix + dx;
                        hudParams.y = iy + dy;
                        clampHudCoords();
                        try { if (hudView != null && hudView.isAttachedToWindow()) windowManager.updateViewLayout(hudView, hudParams); } catch (Throwable ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) toggleHudCollapse();
                        else {
                            clampHudCoords();
                            try { if (hudView != null && hudView.isAttachedToWindow()) windowManager.updateViewLayout(hudView, hudParams); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        dragged = false;
                        clampHudCoords();
                        try { if (hudView != null && hudView.isAttachedToWindow()) windowManager.updateViewLayout(hudView, hudParams); } catch (Throwable ignored) {}
                        return true;
                }
                return false;
            }
        });

        try {
            windowManager.addView(hudView, hudParams);
        } catch (Throwable ignored) {
            clearHudViewRefs();
        }
    }

    void clearHudViewRefs() {
        hudView = null;
        metricsExtra = null;
        tvFps = null;
        tvCpu = null;
        tvGpu = null;
        tvBat = null;
        ivFps = null;
        ivCpu = null;
        ivGpu = null;
        ivBat = null;
        hudChevron = null;
    }

    void removeHud() {
        View hv = hudView;
        clearHudViewRefs();
        if (hv != null) {
            try { hv.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && hv.isAttachedToWindow()) windowManager.removeView(hv); } catch (Throwable ignored) {}
        }
    }

    void clampHudCoords() {
        if (hudParams == null) return;
        int[] realSz = getRealScreenSize();
        int[] safeIns = getSafeOverlayInsets();
        int w = (hudView != null && hudView.getWidth() > 0) ? hudView.getWidth() : dp(120);
        int h = (hudView != null && hudView.getHeight() > 0) ? hudView.getHeight() : dp(30);
        int minX = Math.max(dp(6), safeIns[0] + dp(4));
        int maxX = Math.max(minX, realSz[0] - safeIns[2] - w - dp(6));
        int minY = Math.max(dp(6), safeIns[1] + dp(4));
        int maxY = Math.max(minY, realSz[1] - safeIns[3] - h - dp(6));
        hudParams.x = Math.max(minX, Math.min(maxX, hudParams.x));
        hudParams.y = Math.max(minY, Math.min(maxY, hudParams.y));
    }

    void toggleHudCollapse() {
        collapsed = !collapsed;
        if (hudChevron != null) hudChevron.setPointRight(collapsed);
        if (metricsExtra != null) {
            metricsExtra.animate().cancel();
            if (collapsed) {
                metricsExtra.setPivotX(0f);
                metricsExtra.animate()
                    .alpha(0f)
                    .scaleX(0.86f)
                    .scaleY(0.92f)
                    .setDuration(140L)
                    .setInterpolator(MAC_CLOSE_EASE)
                    .withEndAction(() -> {
                        if (collapsed && metricsExtra != null) {
                            metricsExtra.setVisibility(View.GONE);
                        }
                    })
                    .start();
            } else {
                metricsExtra.setVisibility(View.VISIBLE);
                metricsExtra.setPivotX(0f);
                metricsExtra.setAlpha(0f);
                metricsExtra.setScaleX(0.86f);
                metricsExtra.setScaleY(0.92f);
                metricsExtra.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(MAC_SPRING)
                    .start();
            }
        }
    }

    void styleEdgeHandlePill() {
        if (edgeHandlePill == null) return;
        float r = dp(8);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0xF0E4E4E7);
        pillBg.setStroke(dp(1.2f), withAlpha(currentAccentColor, 235));
        if (dockRight) {
            pillBg.setCornerRadii(new float[]{r, r, 0f, 0f, 0f, 0f, r, r});
        } else {
            pillBg.setCornerRadii(new float[]{0f, 0f, r, r, r, r, 0f, 0f});
        }
        edgeHandlePill.setBackground(pillBg);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) edgeHandlePill.getLayoutParams();
        if (lp != null) {
            lp.gravity = Gravity.CENTER_VERTICAL | (dockRight ? Gravity.END : Gravity.START);
            edgeHandlePill.setLayoutParams(lp);
        }
    }

    void scheduleHandleIdleFade() {
        handler.removeCallbacks(fadeHandleTask);
        if (edgeHandlePill != null) {
            edgeHandlePill.animate().alpha(0.92f).setDuration(140L).start();
        }
        handler.postDelayed(fadeHandleTask, 3200L);
    }

    @SuppressLint("ClickableViewAccessibility")
    void ensureEdgeHandleShown() {
        if (!canDrawOverlayNow()) return;
        if (edgeHandleView != null) {
            updateHandleGravity();
            return;
        }
        currentAccentColor = accentForSlot(activeModeSlot());
        edgeHandleView = new FrameLayout(this);

        edgeHandlePill = new View(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(5.5f), dp(56));
        plp.gravity = Gravity.CENTER_VERTICAL | (dockRight ? Gravity.END : Gravity.START);
        edgeHandlePill.setLayoutParams(plp);
        edgeHandleView.addView(edgeHandlePill);
        styleEdgeHandlePill();

        handleParams = new WindowManager.LayoutParams(
            dp(26),
            dp(80),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            handleParams.setFitInsetsTypes(0);
        }
        applyCutoutEdge(handleParams);
        handleParams.gravity = Gravity.TOP | (dockRight ? Gravity.END : Gravity.START);
        handleParams.x = 0;
        handleParams.y = computeHandleYForCurrentOrientation();

        edgeHandleView.setOnTouchListener(new View.OnTouchListener() {
            private int iy;
            private float tx, ty;
            private boolean draggedVert;
            private boolean swipedOpen;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        iy = handleParams.y;
                        tx = e.getRawX();
                        ty = e.getRawY();
                        draggedVert = false;
                        swipedOpen = false;
                        handler.removeCallbacks(fadeHandleTask);
                        if (edgeHandlePill != null) {
                            edgeHandlePill.animate().alpha(1f).scaleY(1.12f).scaleX(1.25f).setDuration(110L).start();
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - tx;
                        float dy = e.getRawY() - ty;
                        float inward = dockRight ? -dx : dx;
                        if (inward > 0 && edgeHandlePill != null && !swipedOpen) {
                            float pull = Math.min(dp(8), inward * 0.35f);
                            edgeHandlePill.setTranslationX(dockRight ? -pull : pull);
                        }
                        if (inward > dp(12) && Math.abs(inward) > Math.abs(dy) && !swipedOpen) {
                            swipedOpen = true;
                            if (edgeHandlePill != null) edgeHandlePill.setTranslationX(0f);
                            HapticFeedback.tap(v);
                            openGameSidebarPanel();
                            return true;
                        }
                        if (Math.abs(dy) > dp(10) && !swipedOpen) {
                            draggedVert = true;
                            handleDraggedByUser = true;
                            int screenH = getResources().getDisplayMetrics().heightPixels;
                            int minY = isLandscapeNow() ? dp(12) : dp(56);
                            int maxY = Math.max(minY + dp(20), screenH - dp(96));
                            handleParams.y = Math.max(minY, Math.min(maxY, iy + Math.round(dy)));
                            saveHandleYForCurrentOrientation(handleParams.y);
                            try { if (edgeHandleView != null && edgeHandleView.isAttachedToWindow()) windowManager.updateViewLayout(edgeHandleView, handleParams); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (edgeHandlePill != null) {
                            edgeHandlePill.animate().scaleY(1f).scaleX(1f).translationX(0f).setDuration(150L).setInterpolator(MAC_SPRING).start();
                        }
                        if (!draggedVert && !swipedOpen && e.getAction() == MotionEvent.ACTION_UP) {
                            HapticFeedback.tap(v);
                            openGameSidebarPanel();
                        } else {
                            scheduleHandleIdleFade();
                        }
                        return true;
                }
                return false;
            }
        });

        try {
            windowManager.addView(edgeHandleView, handleParams);
            sSidebarActive = true;
            scheduleHandleIdleFade();
            ProfileState.syncAllSurfaces(this);
        } catch (Throwable ignored) {
            edgeHandleView = null;
            edgeHandlePill = null;
        }
    }

    boolean isLandscapeNow() {
        android.content.res.Configuration cfg = getResources().getConfiguration();
        if (cfg.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) return true;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.widthPixels > dm.heightPixels;
    }

    int computeHandleYForCurrentOrientation() {
        boolean land = isLandscapeNow();
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int minY = land ? dp(12) : dp(56);
        int maxY = Math.max(minY + dp(20), screenH - dp(96));
        int defY = land ? dp(16) : Math.round(screenH * 0.34f);
        SharedPreferences sp = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE);
        int saved = sp.getInt(land ? "handle_y_land" : "handle_y_port", -1);
        int target = saved >= 0 ? saved : defY;
        return Math.max(minY, Math.min(maxY, target));
    }

    void saveHandleYForCurrentOrientation(int yPx) {
        boolean land = isLandscapeNow();
        getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putInt(land ? "handle_y_land" : "handle_y_port", yPx).apply();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (fgStarted && !serviceDestroyed) {
            try {
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) nm.notify(NOTIF_ID, buildNotification());
            } catch (Throwable ignored) {}
        }
        handler.post(() -> {
            if (edgeGuardMode > 0) {
                removeEdgeGuardOverlays();
                ensureEdgeGuardOverlays();
            }
            if (hudView != null && hudParams != null && hudView.isAttachedToWindow()) {
                clampHudCoords();
                try { windowManager.updateViewLayout(hudView, hudParams); } catch (Throwable ignored) {}
            }
            updateHandleGravity();
            if (sidebarOpen) {
                closeGameSidebarPanel();
                if (sidebarReopenRunnable != null) {
                    handler.removeCallbacks(sidebarReopenRunnable);
                }
                sidebarReopenRunnable = () -> {
                    sidebarReopenRunnable = null;
                    if (!serviceDestroyed) openGameSidebarPanel();
                };
                handler.postDelayed(sidebarReopenRunnable, 120L);
            } else if (edgeHandlePill != null) {
                edgeHandlePill.setAlpha(0.68f);
            }
        });
    }

    void updateHandleGravity() {
        if (edgeHandleView == null || handleParams == null) return;
        handleParams.gravity = Gravity.TOP | (dockRight ? Gravity.END : Gravity.START);
        handleParams.x = 0;
        handleParams.y = computeHandleYForCurrentOrientation();
        styleEdgeHandlePill();
        try {
            if (edgeHandleView.isAttachedToWindow()) {
                windowManager.updateViewLayout(edgeHandleView, handleParams);
            }
        } catch (Throwable ignored) {}
    }

    @SuppressLint("ClickableViewAccessibility")
    void showMacWindowBar(String pkg, String appLabel, Rect bounds) { macBarController.showMacWindowBar(pkg, appLabel, bounds); }
    void removeGameLaunchBanner() { macBarController.removeGameLaunchBanner(); }
    void showCyberGameLaunchBanner(final String pkg, final int cpuPctNow, final int ramPctNow) { macBarController.showCyberGameLaunchBanner(pkg, cpuPctNow, ramPctNow); }
    void removeMacWindowBar() { macBarController.removeMacWindowBar(); }
    int resolveDeviceMaxBrightness() {
        int maxB = 255;
        try {
            int resId = android.content.res.Resources.getSystem().getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android");
            if (resId != 0) {
                int v = android.content.res.Resources.getSystem().getInteger(resId);
                if (v >= 255 && v <= 16383) maxB = v;
            }
        } catch (Throwable ignored) {}
        try {
            int cur = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
            if (cur > maxB) {
                if (cur <= 1023) maxB = 1023;
                else if (cur <= 2047) maxB = 2047;
                else if (cur <= 4095) maxB = 4095;
                else maxB = Math.max(maxB, cur);
            }
        } catch (Throwable ignored) {}
        return maxB;
    }

    int sliderToBrightness(int progress) {
        int minB = Math.max(4, Math.round(maxDeviceBrightness * 0.02f));
        double norm = Math.max(0.0, Math.min(1.0, progress / 1000.0));
        double curved = Math.pow(norm, 1.8);
        return Math.max(minB, Math.min(maxDeviceBrightness, minB + (int) Math.round(curved * (maxDeviceBrightness - minB))));
    }

    int brightnessToSlider(int bri) {
        int minB = Math.max(4, Math.round(maxDeviceBrightness * 0.02f));
        double norm = Math.max(0.0, Math.min(1.0, (bri - minB) / (double) Math.max(1, maxDeviceBrightness - minB)));
        return Math.max(0, Math.min(1000, (int) Math.round(Math.pow(norm, 1.0 / 1.8) * 1000.0)));
    }

    void syncBrightnessFromSystem(boolean animate) {
        if (sbBrightSeek == null || userDraggingBrightness) return;
        if ((SystemClock.uptimeMillis() - lastSidebarBrightWriteMs) < 350L) return;
        try {
            int liveB = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            if (liveB < 0) return;
            if (liveB > maxDeviceBrightness) {
                if (liveB <= 1023) maxDeviceBrightness = 1023;
                else if (liveB <= 2047) maxDeviceBrightness = 2047;
                else if (liveB <= 4095) maxDeviceBrightness = 4095;
                else maxDeviceBrightness = liveB;
            }
            boolean autoNow = isAutoBrightnessEnabled();
            if (brightLocked == autoNow) {
                brightLocked = !autoNow;
                boolean autoOn = !brightLocked && !sliderLocked;
                if (sbBrightAutoBtn != null) {
                    sbBrightAutoBtn.setColorFilter(autoOn ? currentAccentColor : COL_TEXT_SEC);
                    sbBrightAutoBtn.setBackground(autoOn
                        ? roundedBox(withAlpha(currentAccentColor, 42), withAlpha(currentAccentColor, 160), 6f)
                        : roundedBox(0x12FFFFFF, 0x1AFFFFFF, 6f));
                }
            }
            int targetProg = brightnessToSlider(liveB);
            int curProg = sbBrightSeek.getProgress();
            if (Math.abs(curProg - targetProg) >= 4) {
                if (animate) {
                    ObjectAnimator.ofInt(sbBrightSeek, "progress", curProg, targetProg).setDuration(180L).start();
                } else {
                    sbBrightSeek.setProgress(targetProg);
                }
            }
        } catch (Throwable ignored) {}
    }

    void registerBrightnessObserver() {
        unregisterBrightnessObserver();
        try {
            brightnessObserver = new android.database.ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    if (sidebarOpen) syncBrightnessFromSystem(true);
                }
            };
            getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, brightnessObserver);
            getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false, brightnessObserver);
            getContentResolver().registerContentObserver(
                Settings.System.getUriFor("screen_brightness_float"), false, brightnessObserver);
        } catch (Throwable ignored) {}
    }

    void unregisterBrightnessObserver() {
        if (brightnessObserver != null) {
            try {
                getContentResolver().unregisterContentObserver(brightnessObserver);
            } catch (Throwable ignored) {}
            brightnessObserver = null;
        }
    }

    void setSystemLowPowerMode(boolean enable) {
        final String val = enable ? "1" : "0";
        if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
            Runnable task = () -> {
                try {
                    if (isRooted) {
                        RootHandler.executeCommand("settings put global low_power " + val);
                    } else if (com.ilmi.termon.core.ShizukuBridge.isReady()) {
                        com.ilmi.termon.core.ShizukuBridge.exec("settings put global low_power " + val);
                    }
                } catch (Throwable ignored) {}
            };
            if (bgHandler != null) postBg(task);
            else new Thread(task).start();
            return;
        }
        try {
            if (checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
                Settings.Global.putInt(getContentResolver(), "low_power", enable ? 1 : 0);
            }
        } catch (Throwable ignored) {}
    }

    void prewarmAppListAsync() {
        if (cachedAllApps != null || appsLoading || bgHandler == null) return;
        appsLoading = true;
        postBg(() -> {
            List<AppEntry> loaded = new ArrayList<>();
            try {
                Intent main = new Intent(Intent.ACTION_MAIN, null);
                main.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolved = getPackageManager().queryIntentActivities(main, 0);
                Set<String> seen = new LinkedHashSet<>();
                seen.add(getPackageName());
                for (ResolveInfo ri : resolved) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null || seen.contains(pkg)) continue;
                    seen.add(pkg);
                    CharSequence cs = ri.loadLabel(getPackageManager());
                    String lbl = cs != null ? cs.toString() : pkg;
                    loaded.add(new AppEntry(pkg, lbl));
                }
            } catch (Throwable ignored) {}
            cachedAllApps = loaded;
            appsLoading = false;
            handler.post(() -> {
                if (appTrayOpen && appPickerMode) renderAppTray();
            });
        });
    }

    void launchScreenRecordWithAudio(int audioMode) {
        getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putInt("rec_audio_mode", audioMode).apply();
        closeGameSidebarPanel();
        if (ScreenRecordService.hasCachedProjectionToken()) {
            handler.postDelayed(() -> ScreenRecordService.startWithCachedToken(this, audioMode), 180L);
            return;
        }
        handler.postDelayed(() -> {
            try {
                Intent i = new Intent(this, ScreenRecordPermissionActivity.class);
                i.putExtra(ScreenRecordService.EXTRA_AUDIO_MODE, audioMode);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                startActivity(i);
            } catch (Throwable ignored) {}
        }, 200L);
    }

    void saveCrosshairPrefs() { overlayExtras.saveCrosshairPrefs(); }
    void applyCrosshairState() { overlayExtras.applyCrosshairState(); }
    void ensureCrosshairOverlay() { overlayExtras.ensureCrosshairOverlay(); }
    void removeCrosshairOverlay() { overlayExtras.removeCrosshairOverlay(); }
    void openCrosshairPicker() { overlayExtras.openCrosshairPicker(); }
    void releaseAudioEq() { overlayExtras.releaseAudioEq(); }
    void applyAudioEqMode(int mode) { overlayExtras.applyAudioEqMode(mode); }
    void openAudioEqPicker() { overlayExtras.openAudioEqPicker(); }
    void applyVisualFilterMode(int mode) { overlayExtras.applyVisualFilterMode(mode); }
    boolean ensureVisualFilterOverlay() { return overlayExtras.ensureVisualFilterOverlay(); }
    void removeVisualFilterOverlay() { overlayExtras.removeVisualFilterOverlay(); }
    void openVisualFilterPicker() { overlayExtras.openVisualFilterPicker(); }
    void togglePingOverlay() { overlayExtras.togglePingOverlay(); }
    void startSidebarPing() { overlayExtras.startSidebarPing(); }
    void updateSidebarPingUi(int ms) { overlayExtras.updateSidebarPingUi(ms); }
    void startPingOverlay() { overlayExtras.startPingOverlay(); }
    void stopPingOverlay() { overlayExtras.stopPingOverlay(); }
    void toggleEdgeGuard() { overlayExtras.toggleEdgeGuard(); }
    void applyEdgeGuardMode(int mode) { overlayExtras.applyEdgeGuardMode(mode); }
    void ensureEdgeGuardOverlays() { overlayExtras.ensureEdgeGuardOverlays(); }
    void removeEdgeGuardOverlays() { overlayExtras.removeEdgeGuardOverlays(); }
    void openEdgeGuardPicker() { overlayExtras.openEdgeGuardPicker(); }
    void toggleScreenRecord() {
        if (ScreenRecordService.isRecording) {
            ScreenRecordService.stopRecording(this);
            handler.postDelayed(this::syncWheelStates, 250L);
            return;
        }
        int savedMode = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getInt("rec_audio_mode", ScreenRecordService.AUDIO_INTERNAL);
        launchScreenRecordWithAudio(savedMode);
    }

    void openAudioSourcePicker() {
        if (ScreenRecordService.isRecording) return;
        if (sidebarScrimView == null) {
            launchScreenRecordWithAudio(ScreenRecordService.AUDIO_INTERNAL);
            return;
        }
        if (activeAudioPicker != null) {
            dismissAudioPicker(true);
            return;
        }
        setSidebarShellVisible(false);

        final FrameLayout scrim = (FrameLayout) sidebarScrimView;
        final FloatingOverlayViews.ChamferedPopupContainer audioPick = new FloatingOverlayViews.ChamferedPopupContainer(this);
        audioPick.setAccentColor(0xFFEF4444);
        audioPick.setOrientation(LinearLayout.VERTICAL);
        audioPick.setPadding(dp(15), dp(13), dp(15), dp(14));
        audioPick.setClickable(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(278), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        audioPick.setLayoutParams(lp);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(11);
        hdr.setLayoutParams(hlp);

        FrameLayout hBadge = new FrameLayout(this);
        hBadge.setBackground(roundedBox(0x28EF4444, 0x88EF4444, 7f));
        LinearLayout.LayoutParams hblp = new LinearLayout.LayoutParams(dp(28), dp(28));
        hblp.rightMargin = dp(9);
        hBadge.setLayoutParams(hblp);
        ImageView hIc = new ImageView(this);
        hIc.setImageResource(R.drawable.ic_gs_rec);
        hIc.setColorFilter(0xFFEF4444);
        FrameLayout.LayoutParams hilp = new FrameLayout.LayoutParams(dp(15), dp(15));
        hilp.gravity = Gravity.CENTER;
        hIc.setLayoutParams(hilp);
        hBadge.addView(hIc);
        hdr.addView(hBadge);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView ttl = new TextView(this);
        ttl.setText(Lang.t(this, "Screen Record", "Rekam Layar"));
        ttl.setTextColor(COL_TEXT_PRI);
        ttl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        ttl.setTypeface(null, Typeface.BOLD);
        titleCol.addView(ttl);
        TextView subTtl = new TextView(this);
        subTtl.setText(Lang.t(this, "Choose audio source", "Pilih sumber audio"));
        subTtl.setTextColor(COL_TEXT_SEC);
        subTtl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        titleCol.addView(subTtl);
        hdr.addView(titleCol);

        FrameLayout btnClose = new FrameLayout(this);
        btnClose.setBackground(roundedBox(0x18FFFFFF, 0x2FFFFFFF, 8f));
        btnClose.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
        ImageView xIc = new ImageView(this);
        xIc.setImageResource(R.drawable.ic_close_small);
        xIc.setColorFilter(COL_TEXT_PRI);
        FrameLayout.LayoutParams xilp = new FrameLayout.LayoutParams(dp(14), dp(14));
        xilp.gravity = Gravity.CENTER;
        xIc.setLayoutParams(xilp);
        btnClose.addView(xIc);
        attachBounce(btnClose);
        btnClose.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            dismissAudioPicker(true);
        });
        hdr.addView(btnClose);
        audioPick.addView(hdr);

        View div = new View(this);
        div.setBackgroundColor(0x1EFFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dlp.bottomMargin = dp(10);
        div.setLayoutParams(dlp);
        audioPick.addView(div);

        String[] labels = {Lang.t(this, "Internal Audio", "Audio Internal"), Lang.t(this, "Microphone", "Mikrofon"), Lang.t(this, "Muted", "Bisu")};
        String[] descs = {Lang.t(this, "Game and system audio", "Suara game dan sistem"), Lang.t(this, "Mic audio & Voice Changer", "Suara mic & Voice Changer"), Lang.t(this, "Record video without audio", "Rekam video tanpa suara")};
        int[] icons = {R.drawable.ic_gs_speaker, R.drawable.ic_gs_voice, R.drawable.ic_gs_dnd};
        int[] cols = {0xFF38BDF8, 0xFF2DD4BF, 0xFF94A3B8};
        int[] modes = {ScreenRecordService.AUDIO_INTERNAL, ScreenRecordService.AUDIO_MIC, ScreenRecordService.AUDIO_OFF};

        for (int idx = 0; idx < labels.length; idx++) {
            final int m = modes[idx];
            final int col = cols[idx];
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(10), dp(9), dp(11), dp(9));
            card.setBackground(roundedBox(COL_SURFACE, withAlpha(col, 85), 9f));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (idx < labels.length - 1) clp.bottomMargin = dp(7);
            card.setLayoutParams(clp);

            FrameLayout ib = new FrameLayout(this);
            ib.setBackground(roundedBox(withAlpha(col, 32), withAlpha(col, 110), 8f));
            LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(dp(34), dp(34));
            iblp.rightMargin = dp(10);
            ib.setLayoutParams(iblp);
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[idx]);
            iv.setColorFilter(col);
            FrameLayout.LayoutParams ivlp = new FrameLayout.LayoutParams(dp(17), dp(17));
            ivlp.gravity = Gravity.CENTER;
            iv.setLayoutParams(ivlp);
            ib.addView(iv);
            card.addView(ib);

            LinearLayout txtCol = new LinearLayout(this);
            txtCol.setOrientation(LinearLayout.VERTICAL);
            txtCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView tvT = new TextView(this);
            tvT.setText(labels[idx]);
            tvT.setTextColor(COL_TEXT_PRI);
            tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvT.setTypeface(null, Typeface.BOLD);
            txtCol.addView(tvT);
            TextView tvD = new TextView(this);
            tvD.setText(descs[idx]);
            tvD.setTextColor(COL_TEXT_SEC);
            tvD.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            txtCol.addView(tvD);
            card.addView(txtCol);

            TextView arr = new TextView(this);
            arr.setText("›");
            arr.setTextColor(col);
            arr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            arr.setTypeface(null, Typeface.BOLD);
            card.addView(arr);

            attachBounce(card);
            card.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                activeAudioPicker = null;
                scrim.removeView(audioPick);
                launchScreenRecordWithAudio(m);
            });
            audioPick.addView(card);
        }

        activeAudioPicker = audioPick;
        audioPick.setAlpha(0f);
        audioPick.setScaleX(0.92f);
        audioPick.setScaleY(0.92f);
        scrim.addView(audioPick);
        audioPick.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(MAC_SPRING).start();
    }

    boolean isAutoBrightnessEnabled() {
        try {
            int mode = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            return mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (Throwable ignored) {
            return false;
        }
    }

    boolean applyBrightnessNonRootOrPrompt(int val, boolean allowPrompt) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
            try {
                if (isAutoBrightnessEnabled()) {
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    brightLocked = true;
                    getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putBoolean("bright_locked", true).apply();
                    syncModeAndBrightUi(false);
                }
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
                return true;
            } catch (Throwable ignored) {}
        }
        if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
            if (!writeSettingsAutoGrantTried && bgHandler != null) {
                writeSettingsAutoGrantTried = true;
                final String pkg = getPackageName();
                postBg(() -> com.ilmi.termon.core.ShizukuBridge.runPriv("appops set " + pkg + " WRITE_SETTINGS allow 2>/dev/null; true"));
            }
            int scaled = maxDeviceBrightness > 255 ? Math.max(10, Math.min(255, Math.round(val * 255f / maxDeviceBrightness))) : val;
            pendingShzBright = scaled;
            if (bgHandler != null) {
                bgHandler.removeCallbacks(shzBrightTask);
                bgHandler.postDelayed(shzBrightTask, 45L);
            }
            return true;
        }
        if (allowPrompt) openWriteSettingsPermission();
        return false;
    }

    void openWriteSettingsPermission() {
        closeGameSidebarPanel();
        try { HapticFeedback.tap(bladeRoot != null ? bladeRoot : edgeHandleView); } catch (Throwable ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    void toggleDndMode() {
        boolean next = !dndBlocked;
        if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
            dndBlocked = next;
            getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putBoolean("dnd_blocked", next).apply();
            ProfileState.syncAllSurfaces(this);
            syncWheelStates();
            ProfileState.syncAllSurfaces(this);
            postBg(() -> {
                AntiFpsDropEngine.setHeadsUpBlocked(next);
                handler.post(this::syncWheelStates);
            });
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.isNotificationPolicyAccessGranted()) {
            try {
                nm.setInterruptionFilter(next
                    ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    : NotificationManager.INTERRUPTION_FILTER_ALL);
                dndBlocked = next;
                getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putBoolean("dnd_blocked", next).apply();
                syncWheelStates();
                return;
            } catch (Throwable ignored) {}
        }
        closeGameSidebarPanel();
        try { HapticFeedback.tap(bladeRoot != null ? bladeRoot : edgeHandleView); } catch (Throwable ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    void showScreenshotFeedback(final String savedPath) {
        try {
            if (savedPath != null && !savedPath.isEmpty()) {
                android.media.MediaScannerConnection.scanFile(
                    this, new String[]{savedPath}, new String[]{"image/png"}, null);
            }
        } catch (Throwable ignored) {}
        handler.post(() -> {
            if (savedPath == null || savedPath.isEmpty()) {
                android.widget.Toast.makeText(this, Lang.t(this, "Failed to take Screenshot", "Gagal mengambil Screenshot"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                if (am == null || am.getRingerMode() == android.media.AudioManager.RINGER_MODE_NORMAL) {
                    final android.media.MediaActionSound sound = new android.media.MediaActionSound();
                    sound.play(android.media.MediaActionSound.SHUTTER_CLICK);
                    handler.postDelayed(() -> {
                        try { sound.release(); } catch (Throwable ignored) {}
                    }, 600L);
                }
            } catch (Throwable ignored) {}
            try {
                android.os.Vibrator vib = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (vib != null && vib.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vib.vibrate(android.os.VibrationEffect.createOneShot(25L, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                    } else {
                        vib.vibrate(25L);
                    }
                }
            } catch (Throwable ignored) {}
            try {
                if (canDrawOverlayNow() && !serviceDestroyed) {
                    removeScreenshotFlashOverlay();
                    final View flash = new View(this);
                    flash.setBackgroundColor(0xD8FFFFFF);
                    int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                    WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        type,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                    applyCutoutEdge(lp);
                    screenshotFlashView = flash;
                    try {
                        windowManager.addView(flash, lp);
                    } catch (Throwable addErr) {
                        if (screenshotFlashView == flash) screenshotFlashView = null;
                        throw addErr;
                    }
                    flash.animate().alpha(0f).setDuration(200L).withEndAction(() -> {
                        if (screenshotFlashView == flash) screenshotFlashView = null;
                        try { if (windowManager != null && flash.isAttachedToWindow()) windowManager.removeView(flash); } catch (Throwable ignored) {}
                    }).start();
                }
            } catch (Throwable ignored) {}
            android.widget.Toast.makeText(this, Lang.t(this, "Screenshot saved to Gallery", "Screenshot tersimpan di Galeri"), android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    void triggerScreenshot() {
        if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
            closeGameSidebarPanel();
            handler.postDelayed(() -> postBg(() -> {
                String saved = AntiFpsDropEngine.takeScreenshotRoot();
                showScreenshotFeedback(saved);
            }), 260L);
            return;
        }
        if (TermonAccessibilityService.isReady()) {
            closeGameSidebarPanel();
            handler.postDelayed(() -> {
                boolean ok = TermonAccessibilityService.takeScreenshot();
                if (!ok) {
                    android.widget.Toast.makeText(this, Lang.t(this, "Failed to take Screenshot", "Gagal mengambil Screenshot"), android.widget.Toast.LENGTH_SHORT).show();
                }
            }, 260L);
            return;
        }
        closeGameSidebarPanel();
            try { HapticFeedback.tap(bladeRoot != null ? bladeRoot : edgeHandleView); } catch (Throwable ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    void buildWheelActions() {
        wheelActions.clear();
        wheelActions.add(new WheelAction("ram", Lang.t(this, "Clean RAM", "Bersihkan RAM"), R.drawable.ic_gs_ram, 0, Lang.t(this, "Ready", "Siap"), () -> {
            setActionSubtitle("ram", Lang.t(this, "Working...", "Proses..."));
            postBg(() -> {
                String res = AntiFpsDropEngine.runQuickMemoryAndTrim(this);
                int ramPct = AntiFpsDropEngine.readRamUsedPercent(this);
                String ramSub = Lang.t(this, "Already optimal", "Sudah optimal");
                if (res != null) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\+(\\d+)\\s*MB").matcher(res);
                    if (m.find()) {
                        ramSub = "+" + m.group(1) + " MB";
                    }
                }
                final String finalSub = ramSub;
                handler.post(() -> {
                    setActionSubtitle("ram", finalSub);
                    if (telemetryView != null) telemetryView.setRamImmediate(ramPct);
                });
            });
        }));
        wheelActions.add(new WheelAction("dnd", Lang.t(this, "Block Notifs", "Blokir Notif"), R.drawable.ic_gs_dnd, 0, Lang.t(this, "Off", "Mati"), this::toggleDndMode));
        wheelActions.add(new WheelAction("shot", "Screenshot", R.drawable.ic_gs_shot, 0, "", this::triggerScreenshot));
        WheelAction recAct = new WheelAction("rec", Lang.t(this, "Screen Record", "Rekam Layar"), R.drawable.ic_gs_rec, 0xFFEF4444, Lang.t(this, "Ready", "Siap"), this::toggleScreenRecord);
        recAct.onLongClick = this::openAudioSourcePicker;
        wheelActions.add(recAct);
        wheelActions.add(new WheelAction("crosshair", "Crosshair", R.drawable.ic_gs_crosshair, 0, Lang.t(this, "Off", "Mati"), this::openCrosshairPicker));
        wheelActions.add(new WheelAction("afk", Lang.t(this, "AFK Mode", "Mode AFK"), R.drawable.ic_gs_afk, 0, Lang.t(this, "Screen Lock", "Kunci Layar"), () -> {
            closeGameSidebarPanel();
            handler.postDelayed(this::openAfkOverlay, 170L);
        }));
        wheelActions.add(new WheelAction("fps", Lang.t(this, "FPS Stability", "Stabilitas FPS"), R.drawable.ic_gs_fps, 0, Lang.t(this, "Off", "Mati"), () -> {
            boolean canPriv = isRooted || com.ilmi.termon.core.ShizukuBridge.isReady();
            if (!canPriv) {
                android.widget.Toast.makeText(this, Lang.t(this, "Enable Shizuku or Root for FPS Stability", "Aktifkan Shizuku atau Root untuk Stabilitas FPS"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            boolean next = !ProfileState.isAllCoresEnabled(this);
            fpsStabilityOn = next;
            ProfileState.setAllCoresEnabled(this, next);
            getSharedPreferences("termon_gaming_prefs", MODE_PRIVATE).edit().putBoolean("fps_stability_lock", next).apply();
            syncWheelStates();
            ProfileState.syncAllSurfaces(this);
            postBg(() -> {
                boolean ok = AntiFpsDropEngine.applyGameStability(this, next);
                String fgPkg = (activeFloatingPkg != null && !activeFloatingPkg.isEmpty())
                    ? activeFloatingPkg
                    : com.ilmi.termon.core.GameDetector.getForegroundPackage(this);
                if (fgPkg != null && com.ilmi.termon.core.GameDetector.isGamePackage(this, fgPkg)) {
                    AntiFpsDropEngine.applyForegroundGamePriority(fgPkg, next);
                }
                if (!ok) {
                    fpsStabilityOn = !next;
                    ProfileState.setAllCoresEnabled(this, !next);
                    getSharedPreferences("termon_gaming_prefs", MODE_PRIVATE).edit().putBoolean("fps_stability_lock", !next).apply();
                    ProfileState.syncAllSurfaces(this);
                }
                handler.post(this::syncWheelStates);
            });
        }));
        wheelActions.add(new WheelAction("bypass", "Bypass Charging", R.drawable.ic_gs_bypass, 0, Lang.t(this, "Off", "Mati"), () -> {
            if (!isRooted) {
                android.widget.Toast.makeText(this, Lang.t(this, "Bypass Charging requires Root access", "Bypass Charging memerlukan akses Root"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            if (!bypassToggleInFlight.compareAndSet(false, true)) return;
            postBg(() -> {
                try {
                    boolean next = !ProfileState.isBypassEnabled(this);
                    if (next) {
                        boolean ok = false;
                        try {
                            ok = ChargingManager.isBypassSupported(true) && ChargingManager.bypass(true);
                        } catch (Throwable ignored) {
                            ok = false;
                        }
                        if (!ok) {
                            ProfileState.setBypassEnabled(this, false);
                            ProfileState.syncAllSurfaces(this);
                            handler.post(() -> {
                                android.widget.Toast.makeText(this, Lang.t(this, "This device does not support Bypass Charging", "Perangkat ini tidak mendukung Bypass Charging"), android.widget.Toast.LENGTH_SHORT).show();
                                syncWheelStates();
                            });
                            return;
                        }
                        ProfileState.setBypassEnabled(this, true);
                        ProfileState.syncAllSurfaces(this);
                        handler.post(this::syncWheelStates);
                    } else {
                        try {
                            ChargingManager.bypass(false);
                        } catch (Throwable ignored) {}
                        ProfileState.setBypassEnabled(this, false);
                        ProfileState.syncAllSurfaces(this);
                        handler.post(this::syncWheelStates);
                    }
                } finally {
                    bypassToggleInFlight.set(false);
                }
            });
        }));
        wheelActions.add(new WheelAction("hz", "Refresh Rate", R.drawable.ic_gs_hz, 0, "60 Hz", () -> {
            boolean canPriv = isRooted || com.ilmi.termon.core.ShizukuBridge.isReady();
            if (!canPriv) {
                android.widget.Toast.makeText(this, Lang.t(this, "Enable Shizuku or Root for Refresh Rate", "Aktifkan Shizuku atau Root untuk Refresh Rate"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            int maxPanel = com.ilmi.termon.core.ShizukuBridge.getPanelMaxRefreshHz(this);
            SharedPreferences hsp = getSharedPreferences("termon_hz_prefs", MODE_PRIVATE);
            if (maxPanel <= 65) {
                hsp.edit().putInt("refresh_hz", 60).apply();
                android.widget.Toast.makeText(this, Lang.t(this, "This device display maxes out at 60 Hz", "Layar perangkat ini maksimal 60 Hz"), android.widget.Toast.LENGTH_SHORT).show();
                syncWheelStates();
                return;
            }
            String activePkg = AntiFpsDropEngine.getActiveFasGamePkg();
            int perGameCur = (activePkg != null && !activePkg.isEmpty())
                ? com.ilmi.termon.core.ShizukuBridge.getSavedGameTargetHz(this, activePkg)
                : 0;
            int curHz = perGameCur > 0 ? perGameCur : hsp.getInt("refresh_hz", 60);
            int nextHz;
            if (curHz < 85 && maxPanel >= 85) {
                nextHz = 90;
            } else if (curHz < 115 && maxPanel >= 115) {
                nextHz = 120;
            } else if (curHz < maxPanel - 5 && maxPanel > 125) {
                nextHz = maxPanel;
            } else if (curHz < 65 && maxPanel > 65) {
                nextHz = maxPanel;
            } else {
                nextHz = 60;
            }
            hsp.edit().putInt("refresh_hz", nextHz).apply();
            if (activePkg != null && !activePkg.isEmpty()) {
                com.ilmi.termon.core.ShizukuBridge.setSavedGameTargetHz(this, activePkg, nextHz);
            }
            syncWheelStates();
            ProfileState.syncAllSurfaces(this);
            postBg(() -> {
                AntiFpsDropEngine.setRefreshRateRoot(nextHz);
                handler.post(this::syncWheelStates);
            });
        }));
        wheelActions.add(new WheelAction("eq", "Audio EQ", R.drawable.ic_gs_speaker, 0, "Normal", this::openAudioEqPicker));
        wheelActions.add(new WheelAction("vfilter", Lang.t(this, "Screen Filter", "Filter Layar"), R.drawable.ic_gs_sun, 0, Lang.t(this, "Off", "Mati"), this::openVisualFilterPicker));
        WheelAction edgeAct = new WheelAction("edgeguard", "Edge Guard", R.drawable.ic_gs_lock, 0, Lang.t(this, "Off", "Mati"), this::toggleEdgeGuard);
        edgeAct.onLongClick = this::openEdgeGuardPicker;
        wheelActions.add(edgeAct);
        wheelActions.add(new WheelAction("hud", Lang.t(this, "FPS HUD", "HUD FPS"), R.drawable.ic_hud_fps, 0, Lang.t(this, "Off", "Mati"), () -> {
            boolean canFps = isRooted || com.ilmi.termon.core.ShizukuBridge.isReady();
            if (!wantHud && !canFps) {
                android.widget.Toast.makeText(this, Lang.t(this, "Enable Shizuku or Root for real display FPS reader", "Aktifkan Shizuku atau Root untuk pembaca FPS layar asli"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            wantHud = !wantHud;
            hudRunning = wantHud;
            ProfileState.setMonitorOverlayEnabled(this, wantHud);
            if (wantHud) ensureHudShown();
            else removeHud();
            updateFpsTrackingState();
            ProfileState.syncAllSurfaces(this);
            syncWheelStates();
        }));
        wheelActions.add(new WheelAction("res", Lang.t(this, "Resolution", "Resolusi"), R.drawable.ic_game_res, 0, Lang.t(this, "Default", "Bawaan"), () -> {
            boolean canPriv = isRooted || com.ilmi.termon.core.ShizukuBridge.isReady();
            if (!canPriv) {
                android.widget.Toast.makeText(this, Lang.t(this, "Enable Shizuku or Root for Resolution", "Aktifkan Shizuku atau Root untuk Resolusi"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            if (!resDownscaled && !com.ilmi.termon.core.ShizukuBridge.isResolutionSafeToDownscale(this)) {
                android.widget.Toast.makeText(this, Lang.t(this, "Resolution is already at minimum safe limit", "Resolusi sudah mentok, tidak bisa diturunkan lagi"), android.widget.Toast.LENGTH_SHORT).show();
                syncWheelStates();
                return;
            }
            if (!resToggleInFlight.compareAndSet(false, true)) return;
            boolean next = !resDownscaled;
            postBg(() -> {
                try {
                    String msg = com.ilmi.termon.core.ShizukuBridge.applySafeResolutionDownscale(this, next);
                    resDownscaled = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("res_downscaled", false);
                    handler.post(() -> {
                        if (msg != null && (msg.startsWith("Gagal") || msg.startsWith("Butuh") || msg.startsWith("Failed") || msg.startsWith("Requires"))) {
                            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
                        }
                        syncWheelStates();
                    });
                } finally {
                    resToggleInFlight.set(false);
                }
            });
        }));


        for (WheelAction a : wheelActions) {
            Drawable d = ContextCompat.getDrawable(this, a.iconRes);
            if (d != null) a.cachedDrawable = d.mutate();
        }
    }

    void setActionSubtitle(String id, String text) {
        for (WheelAction a : wheelActions) {
            if (a.id.equals(id)) {
                a.subtitle = text;
                break;
            }
        }
        if (rotaryWheel != null) rotaryWheel.invalidate();
    }

    void syncWheelStates() {
        boolean needRoot = !isRooted;
        boolean bypass = ProfileState.isBypassEnabled(this);
        String activeGameForHz = AntiFpsDropEngine.getActiveFasGamePkg();
        int gameTargetHz = (activeGameForHz != null && !activeGameForHz.isEmpty())
            ? com.ilmi.termon.core.ShizukuBridge.getSavedGameTargetHz(this, activeGameForHz)
            : 0;
        int hz = gameTargetHz > 0
            ? gameTargetHz
            : getSharedPreferences("termon_hz_prefs", MODE_PRIVATE).getInt("refresh_hz", 60);


        boolean shzReady = com.ilmi.termon.core.ShizukuBridge.isReady();
        boolean partialPriv = !isRooted && shzReady;
        SharedPreferences sbSp = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE);
        fpsStabilityOn = ProfileState.isAllCoresEnabled(this) || getSharedPreferences("termon_gaming_prefs", MODE_PRIVATE).getBoolean("fps_stability_lock", false);
        dndBlocked = sbSp.getBoolean("dnd_blocked", false);
        resDownscaled = sbSp.getBoolean("res_downscaled", false);
        bgFrozen = sbSp.getBoolean("bg_frozen", false);
        wantHud = ProfileState.isMonitorOverlayEnabled(this);

        for (WheelAction a : wheelActions) {
            if ("ram".equals(a.id)) {
                a.needRoot = false;
                a.partialMode = !isRooted;
                a.subtitle = isRooted ? Lang.t(this, "Ready", "Siap") : (shzReady ? "Shizuku" : "Cache");
            } else if ("dnd".equals(a.id)) {
                android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                boolean hasDndPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    || (nm != null && nm.isNotificationPolicyAccessGranted());
                boolean canDnd = isRooted || shzReady || hasDndPerm;
                a.needRoot = !canDnd;
                a.active = canDnd && dndBlocked;
                a.partialMode = false;
                a.subtitle = !canDnd ? Lang.t(this, "Permission", "Izin") : (dndBlocked ? Lang.t(this, "On", "Aktif") : Lang.t(this, "Off", "Mati"));
            } else if ("shot".equals(a.id)) {
                a.active = false;
                a.needRoot = false;
                a.partialMode = !isRooted;
                a.subtitle = (isRooted || shzReady || TermonAccessibilityService.isReady()) ? Lang.t(this, "Ready", "Siap") : Lang.t(this, "Permission", "Izin");
            } else if ("rec".equals(a.id)) {
                boolean recOn = ScreenRecordService.isRecording;
                a.active = recOn;
                a.needRoot = false;
                a.partialMode = false;
                a.subtitle = recOn ? ScreenRecordService.getElapsedFormatted() : Lang.t(this, "Ready", "Siap");
            } else if ("crosshair".equals(a.id)) {
                a.active = crosshairMode > 0;
                int chIdx = Math.max(0, Math.min(CROSSHAIR_STYLE_NAMES.length - 1, crosshairMode));
                a.subtitle = chIdx == 0 ? Lang.t(this, "Off", "Mati") : CROSSHAIR_STYLE_NAMES[chIdx];
            } else if ("afk".equals(a.id)) {
                a.active = false;
                a.needRoot = false;
                a.partialMode = false;
                a.subtitle = Lang.t(this, "Screen Lock", "Kunci Layar");
            } else if ("fps".equals(a.id)) {
                boolean needPriv = needRoot && !shzReady;
                a.needRoot = needPriv;
                a.active = !needPriv && fpsStabilityOn;
                a.partialMode = partialPriv;
                a.subtitle = needPriv ? Lang.t(this, "Needs Shizuku", "Perlu Shizuku") : (fpsStabilityOn ? Lang.t(this, "On", "Aktif") : Lang.t(this, "Off", "Mati"));
            } else if ("bypass".equals(a.id)) {
                a.needRoot = needRoot;
                a.partialMode = false;
                a.active = !needRoot && bypass;
                a.subtitle = needRoot ? Lang.t(this, "Needs Root", "Perlu Root") : (bypass ? Lang.t(this, "On", "Aktif") : Lang.t(this, "Off", "Mati"));
            } else if ("hz".equals(a.id)) {
                boolean needPriv = needRoot && !shzReady;
                int maxPanel = com.ilmi.termon.core.ShizukuBridge.getPanelMaxRefreshHz(this);
                a.needRoot = needPriv;
                a.partialMode = partialPriv;
                a.active = !needPriv && maxPanel > 65 && hz > 60;
                a.subtitle = needPriv ? Lang.t(this, "Needs Shizuku", "Perlu Shizuku") : (maxPanel <= 65 ? Lang.t(this, "60 Hz · Max", "60 Hz · Maks") : (hz + " Hz"));
            } else if ("eq".equals(a.id)) {
                a.needRoot = false;
                a.partialMode = false;
                a.active = audioEqMode > 0;
                int eqIdx = Math.max(0, Math.min(AUDIO_EQ_NAMES.length - 1, audioEqMode));
                a.subtitle = eqIdx == 3 ? Lang.t(this, "Vocal", "Vokal") : AUDIO_EQ_NAMES[eqIdx];
            } else if ("vfilter".equals(a.id)) {
                a.needRoot = false;
                a.partialMode = false;
                a.active = visualFilterMode > 0;
                int vfIdx = Math.max(0, Math.min(VISUAL_FILTER_NAMES.length - 1, visualFilterMode));
                a.subtitle = vfIdx == 0 ? Lang.t(this, "Off", "Mati") : (vfIdx == 1 ? Lang.t(this, "Warm", "Hangat") : (vfIdx == 2 ? Lang.t(this, "Dim", "Redup") : Lang.t(this, "Dark", "Gelap")));
            } else if ("edgeguard".equals(a.id)) {
                a.needRoot = false;
                a.partialMode = false;
                a.active = edgeGuardMode > 0;
                a.subtitle = edgeGuardMode > 0 ? Lang.t(this, "On", "Aktif") : Lang.t(this, "Off", "Mati");
            } else if ("hud".equals(a.id)) {
                boolean needPriv = !isRooted && !shzReady;
                boolean hudLive = hudRunning;
                a.needRoot = needPriv;
                a.partialMode = partialPriv;
                a.active = !needPriv && hudLive;
                a.subtitle = needPriv ? Lang.t(this, "Needs Permission", "Perlu Izin") : (hudLive ? Lang.t(this, "On", "Aktif") : Lang.t(this, "Off", "Mati"));
            } else if ("res".equals(a.id)) {
                boolean needPriv = needRoot && !shzReady;
                boolean safeRes = com.ilmi.termon.core.ShizukuBridge.isResolutionSafeToDownscale(this);
                a.needRoot = needPriv;
                a.partialMode = partialPriv;
                a.active = !needPriv && resDownscaled;
                a.subtitle = needPriv ? Lang.t(this, "Needs Shizuku", "Perlu Shizuku") : (!safeRes ? Lang.t(this, "720p Max", "720p Mentok") : (resDownscaled ? Lang.t(this, "Down · Safe", "Turun · Aman") : Lang.t(this, "Default", "Bawaan")));

            }
        }
        if (rotaryWheel != null) rotaryWheel.invalidate();
    }

    List<String> loadPinnedApps() { return appTrayController.loadPinnedApps(); }
    void savePinnedApps(List<String> pkgs) { appTrayController.savePinnedApps(pkgs); }
    void setSidebarShellVisible(boolean show) {
        if (bladeRoot != null) {
            bladeRoot.animate().cancel();
            if (show) {
                bladeRoot.setVisibility(View.VISIBLE);
                bladeRoot.animate()
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(230L)
                    .setInterpolator(MAC_SPRING)
                    .start();
            } else {
                bladeRoot.animate()
                    .translationX(dockRight ? dp(34) : -dp(34))
                    .scaleX(0.94f)
                    .scaleY(0.95f)
                    .alpha(0f)
                    .setDuration(170L)
                    .setInterpolator(MAC_CLOSE_EASE)
                    .withEndAction(() -> {
                        if (bladeRoot != null && (appTrayOpen || activeAudioPicker != null)) {
                            bladeRoot.setVisibility(View.INVISIBLE);
                        }
                    })
                    .start();
            }
        }
        if (floatingAppRail != null) {
            floatingAppRail.animate().cancel();
            if (show) {
                floatingAppRail.setVisibility(View.VISIBLE);
                floatingAppRail.animate()
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(240L)
                    .setInterpolator(MAC_SPRING)
                    .start();
            } else {
                floatingAppRail.animate()
                    .translationX(dockRight ? dp(30) : -dp(30))
                    .scaleX(0.94f)
                    .scaleY(0.95f)
                    .alpha(0f)
                    .setDuration(160L)
                    .setInterpolator(MAC_CLOSE_EASE)
                    .withEndAction(() -> {
                        if (floatingAppRail != null && (appTrayOpen || activeAudioPicker != null)) {
                            floatingAppRail.setVisibility(View.INVISIBLE);
                        }
                    })
                    .start();
            }
        }
    }

    void dismissAudioPicker(boolean restoreSidebar) {
        if (activeAudioPicker == null) return;
        final View ap = activeAudioPicker;
        activeAudioPicker = null;
        ap.animate()
            .alpha(0f)
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(180L)
            .setInterpolator(MAC_CLOSE_EASE)
            .withEndAction(() -> {
                if (ap.getParent() instanceof ViewGroup) {
                    ((ViewGroup) ap.getParent()).removeView(ap);
                }
            })
            .start();
        if (restoreSidebar) setSidebarShellVisible(true);
    }

    void hideSubPopups() {
        brightnessOpen = false;
        boolean restored = false;
        if (activeAudioPicker != null) {
            dismissAudioPicker(true);
            restored = true;
        }
        if (appTrayOpen && appTrayPopup != null) {
            appTrayOpen = false;
            appPickerMode = false;
            final View pop = appTrayPopup;
            pop.animate()
                .alpha(0f)
                .scaleX(0.90f)
                .scaleY(0.90f)
                .setDuration(210L)
                .setInterpolator(MAC_CLOSE_EASE)
                .withEndAction(() -> {
                    if (!appTrayOpen) pop.setVisibility(View.GONE);
                })
                .start();
            if (!restored) setSidebarShellVisible(true);
        }
    }

    void toggleBrightnessPopup() {
        if (brightnessPopup == null) return;
        boolean next = !brightnessOpen;
        hideSubPopups();
        brightnessOpen = next;
        if (brightnessOpen) {
            syncBrightnessFromSystem(false);
            brightnessPopup.setVisibility(View.VISIBLE);
            brightnessPopup.setAlpha(0f);
            brightnessPopup.setScaleX(0.96f);
            brightnessPopup.setScaleY(0.96f);
            brightnessPopup.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L).setInterpolator(MAC_SPRING).start();
        }
        syncWheelStates();
    }

    void toggleAppTrayPopup() {
        if (appTrayPopup == null) return;
        boolean next = !appTrayOpen;
        hideSubPopups();
        appTrayOpen = next;
        appPickerMode = false;
        if (appTrayOpen) {
            setSidebarShellVisible(false);
            renderAppTray();
            appTrayPopup.setVisibility(View.VISIBLE);
            appTrayPopup.setAlpha(0f);
            appTrayPopup.setScaleX(0.96f);
            appTrayPopup.setScaleY(0.96f);
            appTrayPopup.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(MAC_SPRING).start();
        }
        syncWheelStates();
    }

    void attachScrollDepthMotion(final ScrollView sv, final LinearLayout container) { appTrayController.attachScrollDepthMotion(sv, container); }
    void renderFloatingAppRail() { appTrayController.renderFloatingAppRail(); }
    void renderAppTray() { appTrayController.renderAppTray(); }
    void openGameSidebarPanel() {
        if (sidebarOpen || sidebarScrimView != null || !canDrawOverlayNow()) return;
        View lingeringScrim = closingSidebarScrimView;
        View lingeringBlade = closingSidebarBladeView;
        closingSidebarScrimView = null;
        closingSidebarBladeView = null;
        if (lingeringBlade != null) {
            try { lingeringBlade.animate().cancel(); } catch (Throwable ignored) {}
        }
        if (lingeringScrim != null) {
            try { lingeringScrim.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && lingeringScrim.isAttachedToWindow()) windowManager.removeView(lingeringScrim); } catch (Throwable ignored) {}
        }
        removeMacWindowBar();
        sidebarOpen = true;
        brightnessOpen = false;
        appTrayOpen = false;
        appPickerMode = false;
        updateFpsTrackingState();
        if (edgeHandleView != null) edgeHandleView.setVisibility(View.INVISIBLE);

        postBg(() -> {
            boolean r = SecurityToolkit.isRootAvailable();
            if (r != isRooted) {
                isRooted = r;
                handler.post(this::syncWheelStates);
            }
        });

        int[] screenSz = getRealScreenSize();
        int screenW = screenSz[0];
        int screenH = screenSz[1];
        boolean landscape = screenW > screenH;
        currentAccentColor = accentForSlot(activeModeSlot());
        buildWheelActions();

        panelParams = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        panelParams.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            panelParams.setFitInsetsTypes(0);
        }
        applyCutoutEdge(panelParams);

        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(Color.TRANSPARENT);
        scrim.setAlpha(1f);
        scrim.setOnClickListener(v -> {
            if (activeAudioPicker != null || appTrayOpen) {
                hideSubPopups();
            } else {
                closeGameSidebarPanel();
            }
        });

        int[] cutoutIns = getDisplayCutoutInsets();
        int edgeCutout = landscape ? (dockRight ? cutoutIns[2] : cutoutIns[0]) : 0;
        int edgeMargin = edgeCutout > 0 ? Math.max(dp(6), Math.min(edgeCutout, dp(10))) : dp(6);
        boolean tightLand = landscape && screenH < dp(360);
        int vMargin = tightLand ? dp(2) : (landscape ? dp(6) : 0);
        int bladeW = landscape
            ? Math.min(dp(264), Math.max(dp(248), Math.round(screenW * 0.34f)))
            : Math.min(dp(260), Math.max(dp(240), Math.round(screenW * 0.68f)));
        bladeW = Math.min(bladeW, Math.max(dp(180), screenW - dp(16)));
        int bladeH = landscape
            ? ViewGroup.LayoutParams.MATCH_PARENT
            : Math.min(dp(440), Math.max(dp(280), Math.round(screenH * 0.62f)));

        int safeTop = tightLand ? dp(6) : dp(11);
        int safeBottom = tightLand ? dp(6) : dp(11);

        bladeRoot = new FloatingOverlayViews.BeveledBladeContainer(this, dockRight);
        bladeRoot.setAccentColor(currentAccentColor);
        bladeRoot.setClickable(true);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(bladeW, bladeH);
        blp.gravity = Gravity.CENTER_VERTICAL | (dockRight ? Gravity.END : Gravity.START);
        blp.leftMargin = dockRight ? 0 : edgeMargin;
        blp.rightMargin = dockRight ? edgeMargin : 0;
        blp.topMargin = vMargin;
        blp.bottomMargin = vMargin;
        bladeRoot.setLayoutParams(blp);

        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setPadding(dp(12), safeTop, dp(12), safeBottom);
        stack.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(9);
        header.setLayoutParams(hlp);

        TextView btnSide = new TextView(this);
        btnSide.setText("⇄");
        btnSide.setTextColor(COL_TEXT_SEC);
        btnSide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnSide.setGravity(Gravity.CENTER);
        btnSide.setBackground(roundedBox(COL_SURFACE, 0x2AFFFFFF, 6f));
        LinearLayout.LayoutParams sideLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        if (dockRight) sideLp.rightMargin = dp(5);
        btnSide.setLayoutParams(sideLp);
        attachBounce(btnSide);
        btnSide.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(this, true);
            dockRight = !dockRight;
            getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit().putBoolean("dock_right", dockRight).apply();
            updateHandleGravity();
            closeGameSidebarPanel();
        });

        MiniTermonLogoView tmLogo = new MiniTermonLogoView(this);
        LinearLayout.LayoutParams tmlp = new LinearLayout.LayoutParams(dp(20), dp(20));
        tmlp.rightMargin = dp(5);
        tmLogo.setLayoutParams(tmlp);

        TextView brandTv = new TextView(this);
        brandTv.setText("TERMON");
        brandTv.setSingleLine(true);
        brandTv.setMaxLines(1);
        brandTv.setEllipsize(TextUtils.TruncateAt.END);
        brandTv.setLetterSpacing(0.05f);
        brandTv.setTextColor(COL_TEXT_PRI);
        brandTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        brandTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        brandTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sbBatPill = new TextView(this);
        sbBatPill.setText("--° · --%");
        sbBatPill.setSingleLine(true);
        sbBatPill.setMaxLines(1);
        sbBatPill.setTextColor(COL_TEXT_SEC);
        sbBatPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        sbBatPill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        sbBatPill.setPadding(dp(5), dp(3f), dp(5), dp(3f));
        sbBatPill.setBackground(roundedBox(COL_SURFACE, 0x2AFFFFFF, 5f));
        LinearLayout.LayoutParams batLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        batLp.rightMargin = dp(4);
        sbBatPill.setLayoutParams(batLp);

        sbPingPill = new TextView(this);
        sbPingPill.setText(lastPingMs > 0 ? (lastPingMs + "ms") : "--ms");
        sbPingPill.setSingleLine(true);
        sbPingPill.setMaxLines(1);
        sbPingPill.setTextColor(lastPingMs > 0 ? (lastPingMs < 60 ? 0xFF22C55E : (lastPingMs < 120 ? COL_WARN_AMBER : 0xFFEF4444)) : COL_TEXT_DIM);
        sbPingPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        sbPingPill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        sbPingPill.setPadding(dp(5), dp(3f), dp(5), dp(3f));
        sbPingPill.setBackground(roundedBox(COL_SURFACE, 0x2AFFFFFF, 5f));
        LinearLayout.LayoutParams pingLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!dockRight) pingLp.rightMargin = dp(4);
        sbPingPill.setLayoutParams(pingLp);
        startSidebarPing();

        if (dockRight) {
            header.addView(btnSide);
            header.addView(tmLogo);
            header.addView(brandTv);
            header.addView(sbBatPill);
            header.addView(sbPingPill);
        } else {
            header.addView(tmLogo);
            header.addView(brandTv);
            header.addView(sbBatPill);
            header.addView(sbPingPill);
            header.addView(btnSide);
        }
        stack.addView(header);

        telemetryView = new FloatingOverlayViews.TelemetryStripView(this);
        telemetryView.setAccentColor(currentAccentColor);
        telemetryView.setClickable(true);
        LinearLayout.LayoutParams tvlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(86));
        tvlp.bottomMargin = dp(9);
        telemetryView.setLayoutParams(tvlp);
        stack.addView(telemetryView);

        modeTrack = new FrameLayout(this);
        modeTrack.setPadding(dp(2.5f), dp(2.5f), dp(2.5f), dp(2.5f));
        modeTrack.setBackground(roundedBox(COL_SURFACE, 0x22FFFFFF, 12f));
        LinearLayout.LayoutParams mtlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
        mtlp.bottomMargin = dp(7);
        modeTrack.setLayoutParams(mtlp);

        modeIndicator = new View(this);
        modeIndicatorBg = roundedBox(withAlpha(currentAccentColor, 54), withAlpha(currentAccentColor, 150), 9.5f);
        modeIndicator.setBackground(modeIndicatorBg);
        modeIndicator.setLayoutParams(new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        modeTrack.addView(modeIndicator);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sbModeSmart = buildModeSegment("Smart", 0);
        sbModeEco = buildModeSegment(Lang.t(this, "Cooling", "Cooling"), 1);
        sbModeBal = buildModeSegment(Lang.t(this, "Balanced", "Balanced"), 2);
        sbModeTurbo = buildModeSegment("Turbo", 3);
        modeRow.addView(sbModeSmart);
        modeRow.addView(sbModeEco);
        modeRow.addView(sbModeBal);
        modeRow.addView(sbModeTurbo);
        modeTrack.addView(modeRow);
        stack.addView(modeTrack);

        maxDeviceBrightness = resolveDeviceMaxBrightness();
        boolean autoBriNow = isAutoBrightnessEnabled();
        brightLocked = !autoBriNow;
        sliderLocked = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("slider_locked", false);

        brightnessPopup = new LinearLayout(this);
        brightnessPopup.setOrientation(LinearLayout.HORIZONTAL);
        brightnessPopup.setGravity(Gravity.CENTER_VERTICAL);
        brightnessPopup.setPadding(dp(6), dp(3), dp(6), dp(3));
        brightnessPopup.setBackground(roundedBox(COL_SURFACE, 0x20FFFFFF, 7f));
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        brlp.bottomMargin = dp(7);
        brightnessPopup.setLayoutParams(brlp);

        sbBrightAutoBtn = new ImageView(this);
        sbBrightAutoBtn.setImageResource(R.drawable.ic_gs_sun);
        sbBrightAutoBtn.setPadding(dp(5), dp(5), dp(5), dp(5));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(26), dp(26));
        slp.rightMargin = dp(2);
        sbBrightAutoBtn.setLayoutParams(slp);
        attachBounce(sbBrightAutoBtn);
        sbBrightAutoBtn.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(this, !isAutoBrightnessEnabled());
            boolean enableAuto = !isAutoBrightnessEnabled();
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
                try {
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                        enableAuto ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    brightLocked = !enableAuto;
                    if (enableAuto) sliderLocked = false;
                    getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit()
                        .putBoolean("bright_locked", brightLocked)
                        .putBoolean("slider_locked", sliderLocked)
                        .apply();
                    syncModeAndBrightUi(false);
                    return;
                } catch (Throwable ignored) {}
            }
            if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
                brightLocked = !enableAuto;
                if (enableAuto) sliderLocked = false;
                getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit()
                    .putBoolean("bright_locked", brightLocked)
                    .putBoolean("slider_locked", sliderLocked)
                    .apply();
                postBg(() -> AntiFpsDropEngine.setAutoBrightnessLocked(brightLocked));
                syncModeAndBrightUi(false);
            } else {
                openWriteSettingsPermission();
            }
        });
        brightnessPopup.addView(sbBrightAutoBtn);

        sbBrightSeek = new SeekBar(this);
        sbBrightSeek.setBackground(null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            sbBrightSeek.setSplitTrack(false);
        }
        GradientDrawable briThumb = new GradientDrawable();
        briThumb.setShape(GradientDrawable.OVAL);
        briThumb.setSize(dp(13), dp(13));
        briThumb.setColor(currentAccentColor);
        briThumb.setStroke(dp(2), Color.WHITE);
        sbBrightSeek.setThumb(briThumb);
        sbBrightSeek.setMax(1000);
        int curBri = maxDeviceBrightness / 2;
        try {
            curBri = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, curBri);
        } catch (Throwable ignored) {}
        sbBrightSeek.setProgress(brightnessToSlider(curBri));
        sbBrightSeek.setEnabled(!sliderLocked);
        sbBrightSeek.setAlpha(sliderLocked ? 0.45f : 1f);
        sbBrightSeek.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sbBrightSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean prompted = false;
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || sliderLocked) return;
                lastSidebarBrightWriteMs = SystemClock.uptimeMillis();
                int val = sliderToBrightness(progress);
                if (!applyBrightnessNonRootOrPrompt(val, !prompted)) prompted = true;
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { prompted = false; userDraggingBrightness = true; lastSidebarBrightWriteMs = SystemClock.uptimeMillis(); }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                userDraggingBrightness = false;
                lastSidebarBrightWriteMs = SystemClock.uptimeMillis();
                if (pendingShzBright >= 0 && bgHandler != null) {
                    bgHandler.removeCallbacks(shzBrightTask);
                    postBg(shzBrightTask);
                }
            }
        });
        brightnessPopup.addView(sbBrightSeek);

        sbBrightLockBtn = null;
        sbBrightLockIcon = new ImageView(this);
        sbBrightLockIcon.setImageResource(R.drawable.ic_gs_lock);
        sbBrightLockIcon.setPadding(dp(5), dp(5), dp(5), dp(5));
        LinearLayout.LayoutParams lklp = new LinearLayout.LayoutParams(dp(26), dp(26));
        lklp.leftMargin = dp(2);
        sbBrightLockIcon.setLayoutParams(lklp);
        attachBounce(sbBrightLockIcon);
        sbBrightLockIcon.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(this, !sliderLocked);
            boolean nextLock = !sliderLocked;
            sliderLocked = nextLock;
            if (nextLock) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
                    try {
                        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                        brightLocked = true;
                    } catch (Throwable ignored) {}
                } else if (isRooted || com.ilmi.termon.core.ShizukuBridge.isReady()) {
                    brightLocked = true;
                    postBg(() -> AntiFpsDropEngine.setAutoBrightnessLocked(true));
                }
            }
            getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).edit()
                .putBoolean("slider_locked", sliderLocked)
                .putBoolean("bright_locked", brightLocked)
                .apply();
            syncModeAndBrightUi(false);
        });
        brightnessPopup.addView(sbBrightLockIcon);
        stack.addView(brightnessPopup);
        registerBrightnessObserver();

        header.setOnTouchListener(new View.OnTouchListener() {
            private float sx;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    sx = e.getRawX();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    float dx = e.getRawX() - sx;
                    float outward = dockRight ? dx : -dx;
                    if (outward > 0 && bladeRoot != null) {
                        bladeRoot.setTranslationX(dockRight ? outward * 0.55f : -outward * 0.55f);
                    }
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                    float dx = e.getRawX() - sx;
                    float outward = dockRight ? dx : -dx;
                    if (outward > dp(38)) {
                        closeGameSidebarPanel();
                    } else if (bladeRoot != null) {
                        bladeRoot.animate().translationX(0f).setDuration(180L).setInterpolator(MAC_SPRING).start();
                    }
                    return true;
                }
                return false;
            }
        });

        GameSpaceAudio.preload(this);
        rotaryWheel = new FloatingOverlayViews.MedallionWheelView(this, dockRight);
        rotaryWheel.setAccentColor(currentAccentColor);
        rotaryWheel.setMinimumHeight(dp(110));
        rotaryWheel.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        stack.addView(rotaryWheel);

        bladeRoot.addView(stack);

        floatingAppRail = new FloatingOverlayViews.ChamferedRailContainer(this);
        floatingAppRail.setAccentColor(currentAccentColor);
        floatingAppRail.setOrientation(LinearLayout.VERTICAL);
        floatingAppRail.setGravity(Gravity.CENTER_HORIZONTAL);
        floatingAppRail.setPadding(dp(6), dp(9), dp(6), dp(9));
        floatingAppRail.setClickable(true);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.gravity = Gravity.CENTER_VERTICAL | (dockRight ? Gravity.END : Gravity.START);
        if (dockRight) rlp.rightMargin = edgeMargin + bladeW + dp(6);
        else rlp.leftMargin = edgeMargin + bladeW + dp(6);
        floatingAppRail.setLayoutParams(rlp);

        int resolvedBladeH = landscape ? Math.round(screenH * 0.82f) : bladeH;
        int maxScrollH = Math.max(dp(120), resolvedBladeH - dp(62));

        androidx.recyclerview.widget.RecyclerView railRv = new androidx.recyclerview.widget.RecyclerView(this);
        railRv.setTag("rail_rv");
        railRv.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this, androidx.recyclerview.widget.LinearLayoutManager.VERTICAL, false));
        railRv.setVerticalScrollBarEnabled(false);
        railRv.setVerticalFadingEdgeEnabled(true);
        railRv.setFadingEdgeLength(dp(18));
        railRv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        railRv.setItemAnimator(null);
        railRv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        floatingAppRail.addView(railRv);

        TextView railAddBtn = new TextView(this);
        railAddBtn.setText("+");
        railAddBtn.setTextColor(currentAccentColor);
        railAddBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        railAddBtn.setTypeface(null, Typeface.BOLD);
        railAddBtn.setGravity(Gravity.CENTER);
        railAddBtn.setBackground(roundedBox(withAlpha(currentAccentColor, 28), withAlpha(currentAccentColor, 130), 8f));
        LinearLayout.LayoutParams raddLp = new LinearLayout.LayoutParams(dp(36), dp(34));
        raddLp.topMargin = dp(4);
        raddLp.gravity = Gravity.CENTER_HORIZONTAL;
        railAddBtn.setLayoutParams(raddLp);
        attachBounce(railAddBtn);
        railAddBtn.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(this, true);
            if (appTrayPopup == null) return;
            if (appTrayOpen && appPickerMode) {
                hideSubPopups();
            } else {
                if (activeAudioPicker != null) dismissAudioPicker(false);
                setSidebarShellVisible(false);
                appTrayOpen = true;
                appPickerMode = true;
                renderAppTray();
                appTrayPopup.setVisibility(View.VISIBLE);
                appTrayPopup.setAlpha(0f);
                appTrayPopup.setScaleX(0.92f);
                appTrayPopup.setScaleY(0.92f);
                appTrayPopup.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(MAC_SPRING).start();
            }
        });
        floatingAppRail.addView(railAddBtn);
        floatingAppRail.setTag(maxScrollH);
        renderFloatingAppRail();

        appTrayPopup = new FloatingOverlayViews.ChamferedPopupContainer(this);
        appTrayPopup.setAccentColor(currentAccentColor);
        appTrayPopup.setOrientation(LinearLayout.VERTICAL);
        appTrayPopup.setPadding(dp(15), dp(13), dp(15), dp(13));
        appTrayPopup.setVisibility(View.GONE);
        appTrayPopup.setClickable(true);
        int trayW = Math.min(dp(landscape ? 280 : 288), Math.round(screenW * (landscape ? 0.56f : 0.86f)));
        FrameLayout.LayoutParams aplp = new FrameLayout.LayoutParams(trayW, ViewGroup.LayoutParams.WRAP_CONTENT);
        aplp.gravity = Gravity.CENTER;
        appTrayPopup.setLayoutParams(aplp);

        LinearLayout trayHeader = new LinearLayout(this);
        trayHeader.setOrientation(LinearLayout.HORIZONTAL);
        trayHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams thp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        thp.bottomMargin = dp(10);
        trayHeader.setLayoutParams(thp);

        FrameLayout appBadge = new FrameLayout(this);
        appBadge.setBackground(roundedBox(withAlpha(currentAccentColor, 34), withAlpha(currentAccentColor, 130), 7f));
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(dp(28), dp(28));
        ablp.rightMargin = dp(9);
        appBadge.setLayoutParams(ablp);
        ImageView appIc = new ImageView(this);
        appIc.setImageResource(R.drawable.ic_gs_apps);
        appIc.setColorFilter(currentAccentColor);
        FrameLayout.LayoutParams ailp = new FrameLayout.LayoutParams(dp(15), dp(15));
        ailp.gravity = Gravity.CENTER;
        appIc.setLayoutParams(ailp);
        appBadge.addView(appIc);
        trayHeader.addView(appBadge);

        appTrayTitle = new TextView(this);
        appTrayTitle.setText(Lang.t(this, "Select Apps", "Pilih Aplikasi"));
        appTrayTitle.setTextColor(COL_TEXT_PRI);
        appTrayTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        appTrayTitle.setTypeface(null, Typeface.BOLD);
        appTrayTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        trayHeader.addView(appTrayTitle);

        appTrayAddBtn = new TextView(this);
        appTrayAddBtn.setText(Lang.t(this, "Done", "Selesai"));
        appTrayAddBtn.setTextColor(currentAccentColor);
        appTrayAddBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        appTrayAddBtn.setTypeface(null, Typeface.BOLD);
        appTrayAddBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        appTrayAddBtn.setBackground(roundedBox(withAlpha(currentAccentColor, 34), withAlpha(currentAccentColor, 125), 8f));
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.rightMargin = dp(6);
        appTrayAddBtn.setLayoutParams(addLp);
        attachBounce(appTrayAddBtn);
        appTrayAddBtn.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            if (appPickerMode) {
                hideSubPopups();
            } else {
                appPickerMode = true;
                renderAppTray();
            }
        });
        trayHeader.addView(appTrayAddBtn);

        FrameLayout btnCloseApps = new FrameLayout(this);
        btnCloseApps.setBackground(roundedBox(0x18FFFFFF, 0x2FFFFFFF, 8f));
        btnCloseApps.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
        ImageView xAppIc = new ImageView(this);
        xAppIc.setImageResource(R.drawable.ic_close_small);
        xAppIc.setColorFilter(COL_TEXT_PRI);
        FrameLayout.LayoutParams xailp = new FrameLayout.LayoutParams(dp(14), dp(14));
        xailp.gravity = Gravity.CENTER;
        xAppIc.setLayoutParams(xailp);
        btnCloseApps.addView(xAppIc);
        attachBounce(btnCloseApps);
        btnCloseApps.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            hideSubPopups();
        });
        trayHeader.addView(btnCloseApps);
        appTrayPopup.addView(trayHeader);

        appSearchBar = new LinearLayout(this);
        appSearchBar.setOrientation(LinearLayout.HORIZONTAL);
        appSearchBar.setGravity(Gravity.CENTER_VERTICAL);
        appSearchBar.setPadding(dp(10), dp(4), dp(8), dp(4));
        appSearchBar.setBackground(roundedBox(COL_SURFACE, 0x26FFFFFF, 9f));
        appSearchBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.bottomMargin = dp(9);
        appSearchBar.setLayoutParams(sblp);

        ImageView searchIc = new ImageView(this);
        searchIc.setImageResource(R.drawable.ic_search_small);
        searchIc.setColorFilter(COL_TEXT_DIM);
        LinearLayout.LayoutParams siclp = new LinearLayout.LayoutParams(dp(15), dp(15));
        siclp.rightMargin = dp(7);
        searchIc.setLayoutParams(siclp);
        appSearchBar.addView(searchIc);

        appSearchInput = new EditText(this);
        appSearchInput.setHint(Lang.t(this, "Search apps...", "Cari aplikasi..."));
        appSearchInput.setHintTextColor(COL_TEXT_DIM);
        appSearchInput.setTextColor(COL_TEXT_PRI);
        appSearchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        appSearchInput.setSingleLine(true);
        appSearchInput.setBackground(null);
        appSearchInput.setPadding(0, dp(4), 0, dp(4));
        appSearchInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        appSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                appSearchQuery = s != null ? s.toString() : "";
                if (searchDebounceRunnable != null) handler.removeCallbacks(searchDebounceRunnable);
                searchDebounceRunnable = () -> {
                    if (appPickerMode && appTrayOpen) renderAppTray();
                };
                handler.postDelayed(searchDebounceRunnable, 120L);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        appSearchBar.addView(appSearchInput);

        ImageView clearSearchIc = new ImageView(this);
        clearSearchIc.setImageResource(R.drawable.ic_close_small);
        clearSearchIc.setColorFilter(COL_TEXT_DIM);
        clearSearchIc.setPadding(dp(4), dp(4), dp(4), dp(4));
        clearSearchIc.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
        clearSearchIc.setOnClickListener(v -> {
            if (appSearchInput != null) appSearchInput.setText("");
        });
        appSearchBar.addView(clearSearchIc);
        appTrayPopup.addView(appSearchBar);

        ScrollView trayScroll = new ScrollView(this);
        trayScroll.setVerticalScrollBarEnabled(false);
        trayScroll.setVerticalFadingEdgeEnabled(true);
        trayScroll.setFadingEdgeLength(dp(18));
        int trayScrollH = Math.min(dp(landscape ? 200 : 220), Math.round(screenH * (landscape ? 0.50f : 0.40f)));
        trayScroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, trayScrollH));
        LinearLayout gridHost = new LinearLayout(this);
        gridHost.setOrientation(LinearLayout.VERTICAL);
        gridHost.setTag("app_grid_host");
        trayScroll.addView(gridHost);
        trayScroll.setTag("app_tray_scroll");
        appTrayPopup.addView(trayScroll);
        attachScrollDepthMotion(trayScroll, gridHost);

        scrim.addView(bladeRoot);
        scrim.addView(floatingAppRail);
        scrim.addView(appTrayPopup);
        sidebarScrimView = scrim;

        syncWheelStates();
        syncModeAndBrightUi(false);
        try {
            windowManager.addView(sidebarScrimView, panelParams);
        } catch (Throwable ignored) {
            unregisterBrightnessObserver();
            clearSidebarPanelRefs();
            sidebarOpen = false;
            if (edgeHandleView != null) {
                edgeHandleView.setVisibility(View.VISIBLE);
            }
            return;
        }

        bladeRoot.setPivotX(dockRight ? bladeW : 0f);
        bladeRoot.setPivotY(landscape ? (screenH * 0.5f) : (bladeH * 0.5f));
        bladeRoot.setTranslationX(dockRight ? dp(48) : -dp(48));
        bladeRoot.setScaleX(0.96f);
        bladeRoot.setScaleY(0.98f);
        bladeRoot.setAlpha(0f);

        floatingAppRail.setTranslationX(dockRight ? dp(36) : -dp(36));
        floatingAppRail.setAlpha(0f);

        bladeRoot.animate().alpha(1f).setDuration(180L).start();
        SpringAnimation bladeTx = new SpringAnimation(bladeRoot, DynamicAnimation.TRANSLATION_X, 0f);
        bladeTx.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.76f);
        bladeTx.start();
        SpringAnimation bladeSx = new SpringAnimation(bladeRoot, DynamicAnimation.SCALE_X, 1f);
        bladeSx.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.78f);
        bladeSx.start();
        SpringAnimation bladeSy = new SpringAnimation(bladeRoot, DynamicAnimation.SCALE_Y, 1f);
        bladeSy.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.78f);
        bladeSy.start();
        View[] animTargets = {telemetryView, modeTrack, brightnessPopup, rotaryWheel};
        for (int ai = 0; ai < animTargets.length; ai++) {
            View av = animTargets[ai];
            if (av == null) continue;
            av.setAlpha(0f);
            av.setTranslationY(dp(12));
            av.setScaleX(0.96f);
            av.setScaleY(0.96f);
            av.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(35L * (ai + 1))
                .setDuration(240L)
                .setInterpolator(MAC_SPRING)
                .start();
        }

        floatingAppRail.animate().alpha(1f).setStartDelay(30L).setDuration(190L).start();
        SpringAnimation railTx = new SpringAnimation(floatingAppRail, DynamicAnimation.TRANSLATION_X, 0f);
        railTx.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.75f);
        railTx.start();

        rotaryWheel.playIntroSpin();
        prewarmAppListAsync();
        modeTrack.post(() -> positionModeIndicator(activeModeSlot(), false));
    }

    TextView buildModeSegment(String label, int slotIdx) {
        TextView tv = new TextView(this);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        tv.setGravity(Gravity.CENTER);
        tv.setText(label);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(this, true);
            if (slotIdx == 0) {
                ProfileState.setSmartModeEnabled(this, true);
                ProfileState.setMode(this, ProfileState.MODE_BALANCED);
                ProfileState.setGamingBoostEnabled(this, false);
            } else {
                ProfileState.setSmartModeEnabled(this, false);
                int modeVal = slotIdx == 1 ? ProfileState.MODE_COOL
                    : (slotIdx == 3 ? ProfileState.MODE_TURBO : ProfileState.MODE_BALANCED);
                ProfileState.setMode(this, modeVal);
                ProfileState.setGamingBoostEnabled(this, modeVal == ProfileState.MODE_TURBO);
            }
            final long gen = modeSwitchGen.incrementAndGet();
            postBg(() -> {
                if (modeSwitchGen.get() != gen) return;
                SharedPreferences spEco = getSharedPreferences("termon_eco_prefs", MODE_PRIVATE);
                if (slotIdx != 1 && spEco.contains("saved_bri")) {
                    int prevB = spEco.getInt("saved_bri", -1);
                    spEco.edit().remove("saved_bri").apply();
                    if (prevB > 0 && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this))) {
                        try {
                            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, prevB);
                            handler.post(() -> {
                                if (sbBrightSeek != null) sbBrightSeek.setProgress(brightnessToSlider(prevB));
                            });
                        } catch (Throwable ignored) {}
                    }
                }
                setSystemLowPowerMode(slotIdx == 1);
                TermonModuleManager.applyPerformanceMode(this, slotIdx);
                if (isRooted) {
                    try {
                        if (slotIdx == 3) {
                            RootHandler.executeCommand("for p in /sys/devices/system/cpu/cpufreq/policy*; do m=$(cat $p/cpuinfo_max_freq 2>/dev/null); if [ -n \"$m\" ]; then echo $m > $p/scaling_max_freq 2>/dev/null; fi; done");
                            GovernorEngine.gaming();
                            AntiFpsDropEngine.applyGameStability(this, true);
                            fpsStabilityOn = true;
                            getSharedPreferences("termon_gaming_prefs", MODE_PRIVATE).edit().putBoolean("fps_stability_lock", true).apply();
                        } else if (slotIdx == 1) {
                            GovernorEngine.cool();
                            RootHandler.executeCommand("for p in /sys/devices/system/cpu/cpufreq/policy*; do m=$(cat $p/cpuinfo_max_freq 2>/dev/null); if [ -n \"$m\" ]; then cap=$((m * 65 / 100)); echo $cap > $p/scaling_max_freq 2>/dev/null; fi; done; settings put system min_refresh_rate 60.0; settings put system peak_refresh_rate 60.0");
                            AntiFpsDropEngine.applyGameStability(this, false);
                            fpsStabilityOn = false;
                            getSharedPreferences("termon_gaming_prefs", MODE_PRIVATE).edit().putBoolean("fps_stability_lock", false).apply();
                        } else {
                            RootHandler.executeCommand("for p in /sys/devices/system/cpu/cpufreq/policy*; do m=$(cat $p/cpuinfo_max_freq 2>/dev/null); if [ -n \"$m\" ]; then echo $m > $p/scaling_max_freq 2>/dev/null; fi; done");
                            GovernorEngine.balanced();
                            AntiFpsDropEngine.applyGameStability(this, false);
                            fpsStabilityOn = false;
                            getSharedPreferences("termon_gaming_prefs", MODE_PRIVATE).edit().putBoolean("fps_stability_lock", false).apply();
                        }
                    } catch (Throwable ignored) {}
                } else if (com.ilmi.termon.core.ShizukuBridge.isReady()) {
                    try {
                        String fgNow = com.ilmi.termon.core.GameDetector.getForegroundPackage(this);
                        String fgGame = (fgNow != null && com.ilmi.termon.core.GameDetector.isGamePackage(this, fgNow)) ? fgNow : "";
                        com.ilmi.termon.core.ShizukuBridge.applyTurboShizuku(slotIdx == 3, fgGame);
                    } catch (Throwable ignored) {}
                } else if (slotIdx == 1) {
                    AntiFpsDropEngine.runQuickMemoryAndTrim(this);
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(this)) {
                        try {
                            int curB = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, maxDeviceBrightness / 2);
                            if (!spEco.contains("saved_bri")) spEco.edit().putInt("saved_bri", curB).apply();
                            int nextB = Math.max(18, Math.round(curB * 0.78f));
                            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, nextB);
                            handler.post(() -> {
                                if (sbBrightSeek != null) sbBrightSeek.setProgress(brightnessToSlider(nextB));
                            });
                        } catch (Throwable ignored) {}
                    }
                } else if (slotIdx == 2) {
                    long[] r = AntiFpsDropEngine.readRamInfo(this);
                    if (r[2] >= 75L) AntiFpsDropEngine.runQuickMemoryAndTrim(this);
                } else if (slotIdx == 3) {
                    AntiFpsDropEngine.runQuickMemoryAndTrim(this);
                } else if (slotIdx == 0) {
                    smartThermalActive = false;
                    long[] r = AntiFpsDropEngine.readRamInfo(this);
                    if (r[2] >= 80L) AntiFpsDropEngine.runQuickMemoryAndTrim(this);
                }
                if (modeSwitchGen.get() != gen) return;
                handler.post(this::syncWheelStates);
            });
            syncModeAndBrightUi(true);
            ProfileState.syncAllSurfaces(this);
        });
        return tv;
    }

    void positionModeIndicator(int slot, boolean animate) {
        if (modeTrack == null || modeIndicator == null) return;
        int trackW = modeTrack.getWidth() - modeTrack.getPaddingLeft() - modeTrack.getPaddingRight();
        if (trackW <= 0) return;
        int segW = trackW / 4;
        ViewGroup.LayoutParams lp = modeIndicator.getLayoutParams();
        if (lp.width != segW) {
            lp.width = segW;
            modeIndicator.setLayoutParams(lp);
        }
        float targetX = slot * segW;
        if (modeIndicatorAnim != null) {
            modeIndicatorAnim.cancel();
            modeIndicatorAnim = null;
        }
        if (animate) {
            modeIndicatorAnim = ObjectAnimator.ofFloat(modeIndicator, "translationX", modeIndicator.getTranslationX(), targetX);
            modeIndicatorAnim.setDuration(250L);
            modeIndicatorAnim.setInterpolator(MAC_SPRING);
            modeIndicatorAnim.start();
        } else {
            modeIndicator.setTranslationX(targetX);
        }
    }

    void animateAccentTransition(int newAccent) {
        if (newAccent == currentAccentColor) return;
        int oldAccent = currentAccentColor;
        currentAccentColor = newAccent;
        if (accentTransitionAnim != null) {
            accentTransitionAnim.cancel();
            accentTransitionAnim = null;
        }
        accentTransitionAnim = ValueAnimator.ofObject(new ArgbEvaluator(), oldAccent, newAccent);
        accentTransitionAnim.setDuration(260L);
        accentTransitionAnim.addUpdateListener(anim -> {
            int col = (int) anim.getAnimatedValue();
            if (bladeRoot != null) bladeRoot.setAccentColor(col);
            if (telemetryView != null) telemetryView.setAccentColor(col);
            if (rotaryWheel != null) rotaryWheel.setAccentColor(col);
            if (modeIndicatorBg != null) {
                modeIndicatorBg.setColor(withAlpha(col, 54));
                modeIndicatorBg.setStroke(dp(1), withAlpha(col, 150));
            }
        });
        accentTransitionAnim.start();
        styleEdgeHandlePill();
    }

    void syncModeAndBrightUi(boolean animateMode) {
        int slot = activeModeSlot();
        int targetAccent = accentForSlot(slot);
        if (animateMode) {
            animateAccentTransition(targetAccent);
        } else {
            currentAccentColor = targetAccent;
            if (bladeRoot != null) bladeRoot.setAccentColor(targetAccent);
            if (telemetryView != null) telemetryView.setAccentColor(targetAccent);
            if (rotaryWheel != null) rotaryWheel.setAccentColor(targetAccent);
            if (modeIndicatorBg != null) {
                modeIndicatorBg.setColor(withAlpha(targetAccent, 54));
                modeIndicatorBg.setStroke(dp(1), withAlpha(targetAccent, 150));
            }
        }
        positionModeIndicator(slot, animateMode);

                if (sbModeSmart != null) sbModeSmart.setTextColor(slot == 0 ? COL_TEXT_PRI : COL_TEXT_SEC);
        if (sbModeEco != null) {
            sbModeEco.setText(Lang.t(this, "Cooling", "Cooling"));
            sbModeEco.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            sbModeEco.setTextColor(slot == 1 ? COL_TEXT_PRI : COL_TEXT_SEC);
        }
        if (sbModeBal != null) sbModeBal.setTextColor(slot == 2 ? COL_TEXT_PRI : COL_TEXT_SEC);
        if (sbModeTurbo != null) {
            sbModeTurbo.setText("Turbo");
            sbModeTurbo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            sbModeTurbo.setTextColor(slot == 3 ? COL_TEXT_PRI : COL_TEXT_SEC);
        }

        boolean autoOn = !brightLocked && !sliderLocked;
        if (sbBrightAutoBtn != null) {
            sbBrightAutoBtn.setColorFilter(autoOn ? currentAccentColor : COL_TEXT_SEC);
            sbBrightAutoBtn.setBackground(autoOn
                ? roundedBox(withAlpha(currentAccentColor, 42), withAlpha(currentAccentColor, 160), 6f)
                : roundedBox(0x12FFFFFF, 0x1AFFFFFF, 6f));
        }
        if (sbBrightLockIcon != null) {
            sbBrightLockIcon.setColorFilter(sliderLocked ? currentAccentColor : COL_TEXT_SEC);
            sbBrightLockIcon.setBackground(sliderLocked
                ? roundedBox(withAlpha(currentAccentColor, 42), withAlpha(currentAccentColor, 160), 6f)
                : roundedBox(0x12FFFFFF, 0x1AFFFFFF, 6f));
        }
        if (sbBrightSeek != null) {
            sbBrightSeek.setEnabled(!sliderLocked);
            sbBrightSeek.setAlpha(sliderLocked ? 0.45f : 1f);
            android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(currentAccentColor);
            sbBrightSeek.setProgressTintList(tint);
            Drawable th = sbBrightSeek.getThumb();
            if (th instanceof GradientDrawable) {
                ((GradientDrawable) th).setColor(currentAccentColor);
            } else {
                sbBrightSeek.setThumbTintList(tint);
            }
            sbBrightSeek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x36FFFFFF));
        }
        if (floatingAppRail != null) {
            floatingAppRail.setAccentColor(currentAccentColor);
        }
        if (appTrayPopup != null) {
            appTrayPopup.setAccentColor(currentAccentColor);
        }
    }

    void closeGameSidebarPanel() {
        if (!sidebarOpen || sidebarScrimView == null) return;
        sidebarOpen = false;
        brightnessOpen = false;
        appTrayOpen = false;
        appPickerMode = false;
        updateFpsTrackingState();
        final View scrim = sidebarScrimView;
        final View blade = bladeRoot;
        final View rail = floatingAppRail;
        final View pop = appTrayPopup;
        sidebarScrimView = null;
        bladeRoot = null;
        floatingAppRail = null;
        stopPingOverlay();
        unregisterBrightnessObserver();
        sbPingPill = null;
        sbBrightSeek = null;
        telemetryView = null;
        rotaryWheel = null;
        clearSidebarPanelRefs();
        if (pop != null && pop.getVisibility() == View.VISIBLE) {
            pop.animate()
                .alpha(0f)
                .scaleX(0.88f)
                .scaleY(0.88f)
                .setDuration(260L)
                .setInterpolator(MAC_CLOSE_EASE)
                .withLayer()
                .start();
        }
        if (rail != null) {
            rail.animate()
                .translationX(dockRight ? dp(56) : -dp(56))
                .scaleX(0.86f)
                .scaleY(0.88f)
                .alpha(0f)
                .setDuration(260L)
                .setInterpolator(MAC_CLOSE_EASE)
                .withLayer()
                .start();
        }
        if (blade != null) {
            closingSidebarScrimView = scrim;
            closingSidebarBladeView = blade;
            scrim.animate().alpha(0f).setDuration(220L).setInterpolator(new DecelerateInterpolator()).start();
            blade.animate()
                .translationX(dockRight ? dp(58) : -dp(58))
                .scaleX(0.92f)
                .scaleY(0.94f)
                .alpha(0f)
                .setDuration(260L)
                .setInterpolator(MAC_CLOSE_EASE)
                .withEndAction(() -> {
                    if (closingSidebarScrimView == scrim) closingSidebarScrimView = null;
                    if (closingSidebarBladeView == blade) closingSidebarBladeView = null;
                    try { if (windowManager != null && scrim.isAttachedToWindow()) windowManager.removeView(scrim); } catch (Throwable ignored) {}
                    if (edgeHandleView != null && wantSidebar && !serviceDestroyed && !sidebarOpen) {
                        edgeHandleView.setVisibility(View.VISIBLE);
                        updateHandleGravity();
                        scheduleHandleIdleFade();
                    }
                })
                .start();
        } else {
            try { if (windowManager != null && scrim.isAttachedToWindow()) windowManager.removeView(scrim); } catch (Throwable ignored) {}
            if (edgeHandleView != null && wantSidebar && !serviceDestroyed) {
                edgeHandleView.setVisibility(View.VISIBLE);
                updateHandleGravity();
                scheduleHandleIdleFade();
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    void openAfkOverlay() {
        if (afkOverlayView != null || !canDrawOverlayNow()) return;
        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            | WindowManager.LayoutParams.FLAG_FULLSCREEN;
        afkParams = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            flags,
            PixelFormat.OPAQUE
        );
        afkParams.screenBrightness = 0.05f;
        applyCutoutEdge(afkParams);

        final Runnable wakeAfkDisplay = () -> {
            if (afkOverlayView == null || afkParams == null) return;
            try {
                afkParams.screenBrightness = 0.22f;
                windowManager.updateViewLayout(afkOverlayView, afkParams);
            } catch (Throwable ignored) {}
            if (afkDimBackRunnable != null) handler.removeCallbacks(afkDimBackRunnable);
            afkDimBackRunnable = () -> {
                if (afkOverlayView == null || afkParams == null) return;
                try {
                    afkParams.screenBrightness = 0.05f;
                    windowManager.updateViewLayout(afkOverlayView, afkParams);
                } catch (Throwable ignored) {}
            };
            handler.postDelayed(afkDimBackRunnable, 3000L);
        };

        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(Color.BLACK);
        overlay.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                wakeAfkDisplay.run();
            }
            return true;
        });
        overlay.setAlpha(0f);
        overlay.setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        center.setLayoutParams(clp);

        afkClockView = new TextView(this);
        afkClockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        afkClockView.setTextColor(0xFFF4F6FA);
        afkClockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 58f);
        afkClockView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            afkClockView.setFontFeatureSettings("tnum");
        }
        afkClockView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clkLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clkLp.gravity = Gravity.CENTER_HORIZONTAL;
        afkClockView.setLayoutParams(clkLp);
        center.addView(afkClockView);

        afkBatView = new TextView(this);
        afkBatView.setText("--% · --°C");
        afkBatView.setTextColor(0xFF8A94A6);
        afkBatView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            afkBatView.setFontFeatureSettings("tnum");
        }
        afkBatView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.CENTER_HORIZONTAL;
        blp.topMargin = dp(6);
        blp.bottomMargin = dp(34);
        afkBatView.setLayoutParams(blp);
        center.addView(afkBatView);

        final float[] holdProg = {0f};
        final ValueAnimator[] holdAnim = {null};
        final View unlockCapsule = new View(this) {
            private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint strokeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint txtP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF r = new RectF();
            private final Path clipPath = new Path();
            {
                bgP.setColor(0xFF12151C);
                fillP.setColor(withAlpha(currentAccentColor, 200));
                strokeP.setStyle(Paint.Style.STROKE);
                strokeP.setStrokeWidth(dp(1.2f));
                strokeP.setColor(0xFF2B3140);
                txtP.setColor(0xFFF1F5F9);
                txtP.setTextSize(dp(12.5f));
                txtP.setTypeface(Typeface.DEFAULT_BOLD);
                txtP.setTextAlign(Paint.Align.CENTER);
            }
            @Override
            protected void onDraw(Canvas c) {
                float w = getWidth();
                float h = getHeight();
                float rad = h * 0.5f;
                r.set(dp(1), dp(1), w - dp(1), h - dp(1));
                c.drawRoundRect(r, rad, rad, bgP);
                if (holdProg[0] > 0.01f) {
                    c.save();
                    clipPath.reset();
                    clipPath.addRoundRect(r, rad, rad, Path.Direction.CW);
                    c.clipPath(clipPath);
                    c.drawRect(0f, 0f, w * holdProg[0], h, fillP);
                    c.restore();
                }
                c.drawRoundRect(r, rad, rad, strokeP);
                String lbl = holdProg[0] > 0.05f ? Lang.t(FloatingMonitorService.this, "Unlocking...", "Membuka...") : Lang.t(FloatingMonitorService.this, "Hold to unlock", "Tahan untuk buka");
                Paint.FontMetrics fm = txtP.getFontMetrics();
                float ty = h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
                c.drawText(lbl, w * 0.5f, ty, txtP);
            }
            @Override
            protected void onDetachedFromWindow() {
                if (holdAnim[0] != null) {
                    try { holdAnim[0].cancel(); } catch (Throwable ignored) {}
                    holdAnim[0] = null;
                }
                try { animate().cancel(); } catch (Throwable ignored) {}
                super.onDetachedFromWindow();
            }
        };
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(dp(236), dp(46));
        ulp.gravity = Gravity.CENTER_HORIZONTAL;
        unlockCapsule.setLayoutParams(ulp);

        unlockCapsule.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                wakeAfkDisplay.run();
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(100L).start();
                if (holdAnim[0] != null) holdAnim[0].cancel();
                holdAnim[0] = ValueAnimator.ofFloat(holdProg[0], 1f);
                holdAnim[0].setDuration(Math.max(150L, Math.round(900L * (1f - holdProg[0]))));
                holdAnim[0].setInterpolator(new LinearInterpolator());
                holdAnim[0].addUpdateListener(a -> {
                    holdProg[0] = (float) a.getAnimatedValue();
                    v.invalidate();
                    if (holdProg[0] >= 0.999f) {
                        if (holdAnim[0] != null) {
                            holdAnim[0].cancel();
                            holdAnim[0] = null;
                        }
                        HapticFeedback.tap(v);
                        closeAfkOverlay();
                    }
                });
                holdAnim[0].start();
                return true;
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(180L).setInterpolator(MAC_SPRING).start();
                if (holdAnim[0] != null) holdAnim[0].cancel();
                holdAnim[0] = ValueAnimator.ofFloat(holdProg[0], 0f);
                holdAnim[0].setDuration(220L);
                holdAnim[0].setInterpolator(MAC_SPRING);
                holdAnim[0].addUpdateListener(a -> {
                    holdProg[0] = (float) a.getAnimatedValue();
                    v.invalidate();
                });
                holdAnim[0].start();
                return true;
            }
            return false;
        });
        center.addView(unlockCapsule);
        overlay.addView(center);

        final int[][] shiftSteps = {{0, 0}, {6, -4}, {-5, 5}, {4, 6}, {-6, -3}};
        final int[] shiftIdx = {0};
        if (afkPixelShiftRunnable != null) handler.removeCallbacks(afkPixelShiftRunnable);
        afkPixelShiftRunnable = new Runnable() {
            @Override
            public void run() {
                if (afkOverlayView != overlay) return;
                shiftIdx[0] = (shiftIdx[0] + 1) % shiftSteps.length;
                center.animate()
                    .translationX(dp(shiftSteps[shiftIdx[0]][0]))
                    .translationY(dp(shiftSteps[shiftIdx[0]][1]))
                    .setDuration(600L)
                    .setInterpolator(MAC_SPRING)
                    .start();
                handler.postDelayed(this, 60_000L);
            }
        };

        afkOverlayView = overlay;
        try {
            windowManager.addView(afkOverlayView, afkParams);
            overlay.animate().alpha(1f).setDuration(220L).start();
            handler.postDelayed(afkPixelShiftRunnable, 60_000L);
        } catch (Throwable ignored) {
            afkOverlayView = null;
            afkClockView = null;
            afkBatView = null;
        }
    }

    void removeScreenshotFlashOverlay() {
        View fv = screenshotFlashView;
        screenshotFlashView = null;
        if (fv != null) {
            try { fv.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && fv.isAttachedToWindow()) windowManager.removeView(fv); } catch (Throwable ignored) {}
        }
    }

    void removeAfkOverlayImmediate() {
        if (afkDimBackRunnable != null) {
            handler.removeCallbacks(afkDimBackRunnable);
            afkDimBackRunnable = null;
        }
        if (afkPixelShiftRunnable != null) {
            handler.removeCallbacks(afkPixelShiftRunnable);
            afkPixelShiftRunnable = null;
        }
        View ov = afkOverlayView;
        afkOverlayView = null;
        afkClockView = null;
        afkBatView = null;
        if (ov != null) {
            try { ov.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && ov.isAttachedToWindow()) windowManager.removeView(ov); } catch (Throwable ignored) {}
        }
        View closingOv = closingAfkOverlayView;
        closingAfkOverlayView = null;
        if (closingOv != null && closingOv != ov) {
            try { closingOv.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && closingOv.isAttachedToWindow()) windowManager.removeView(closingOv); } catch (Throwable ignored) {}
        }
    }

    void clearSidebarPanelRefs() {
        if (modeIndicatorAnim != null) {
            try { modeIndicatorAnim.cancel(); } catch (Throwable ignored) {}
            modeIndicatorAnim = null;
        }
        if (accentTransitionAnim != null) {
            try { accentTransitionAnim.cancel(); } catch (Throwable ignored) {}
            accentTransitionAnim = null;
        }
        sidebarScrimView = null;
        bladeRoot = null;
        floatingAppRail = null;
        telemetryView = null;
        sbBatPill = null;
        sbPingPill = null;
        sbBrightSeek = null;
        rotaryWheel = null;
        brightnessPopup = null;
        appTrayPopup = null;
        activeAudioPicker = null;
        modeTrack = null;
        modeIndicator = null;
        modeIndicatorBg = null;
        sbModeSmart = null;
        sbModeEco = null;
        sbModeBal = null;
        sbModeTurbo = null;
        sbBrightAutoBtn = null;
        sbBrightLockIcon = null;
        appSearchBar = null;
        appTrayTitle = null;
        appTrayAddBtn = null;
        appSearchInput = null;
    }

    void closeAfkOverlay() {
        if (afkDimBackRunnable != null) {
            handler.removeCallbacks(afkDimBackRunnable);
            afkDimBackRunnable = null;
        }
        if (afkPixelShiftRunnable != null) {
            handler.removeCallbacks(afkPixelShiftRunnable);
            afkPixelShiftRunnable = null;
        }
        if (afkOverlayView == null) return;
        final View ov = afkOverlayView;
        afkOverlayView = null;
        afkClockView = null;
        afkBatView = null;
        closingAfkOverlayView = ov;
        ov.animate().cancel();
        ov.animate().alpha(0f).setDuration(160L).withEndAction(() -> {
            if (closingAfkOverlayView == ov) closingAfkOverlayView = null;
            try { if (windowManager != null && ov.isAttachedToWindow()) windowManager.removeView(ov); } catch (Throwable ignored) {}
        }).start();
    }

    void removeSidebarAll() {
        if (sidebarReopenRunnable != null) {
            handler.removeCallbacks(sidebarReopenRunnable);
            sidebarReopenRunnable = null;
        }
        removeAfkOverlayImmediate();
        removeScreenshotFlashOverlay();
        removeMacWindowBar();
        View scrim = sidebarScrimView;
        clearSidebarPanelRefs();
        unregisterBrightnessObserver();
        sidebarOpen = false;
        if (scrim != null) {
            try { scrim.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && scrim.isAttachedToWindow()) windowManager.removeView(scrim); } catch (Throwable ignored) {}
        }
        View closingScrim = closingSidebarScrimView;
        View closingBlade = closingSidebarBladeView;
        closingSidebarScrimView = null;
        closingSidebarBladeView = null;
        if (closingBlade != null) {
            try { closingBlade.animate().cancel(); } catch (Throwable ignored) {}
        }
        if (closingScrim != null && closingScrim != scrim) {
            try { closingScrim.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && closingScrim.isAttachedToWindow()) windowManager.removeView(closingScrim); } catch (Throwable ignored) {}
        }
        View eh = edgeHandleView;
        View ehp = edgeHandlePill;
        edgeHandleView = null;
        edgeHandlePill = null;
        if (ehp != null) {
            try { ehp.animate().cancel(); } catch (Throwable ignored) {}
        }
        if (eh != null) {
            try { eh.animate().cancel(); } catch (Throwable ignored) {}
            try { if (windowManager != null && eh.isAttachedToWindow()) windowManager.removeView(eh); } catch (Throwable ignored) {}
        }
        sSidebarActive = false;
        ProfileState.syncAllSurfaces(this);
        updateFpsTrackingState();
    }

    int tempColor(int temp) {
        if (temp >= 52) return 0xFFF87171;
        if (temp >= 43) return COL_WARN_AMBER;
        return Color.WHITE;
    }

    void scheduleTelemetryTick() {
        if (bgHandler == null) return;
        telemetryTickRunnable = new Runnable() {
            @Override
            public void run() {
                if (winBarView != null && activeFloatingPkg != null && !activeFloatingPkg.isEmpty()
                    && (System.currentTimeMillis() - winBarShownAtMs) > 2500L) {
                    String fgNow = com.ilmi.termon.core.GameDetector.getForegroundPackage(FloatingMonitorService.this);
                    if (fgNow != null && !fgNow.isEmpty()
                        && !fgNow.equals(activeFloatingPkg)
                        && !fgNow.equals(getPackageName())) {
                        handler.post(FloatingMonitorService.this::removeMacWindowBar);
                    }
                }
                String curFgAny = com.ilmi.termon.core.GameDetector.getForegroundPackage(FloatingMonitorService.this);
                if (fpsStabilityOn) {
                    int fasCpu = ThermalMap.cpuTemp();
                    if (fasCpu <= 0 && com.ilmi.termon.core.ShizukuBridge.isReady()) {
                        fasCpu = AntiFpsDropEngine.readCpuTempViaShizuku();
                    }
                    AntiFpsDropEngine.applyFrameAwareTick(FloatingMonitorService.this, curFgAny, currentFps, currentFpsLow1, fasCpu);
                }
                if (curFgAny != null && !curFgAny.isEmpty()) {
                    String lowFg = curFgAny.toLowerCase(Locale.US);
                    boolean isTransientSys = curFgAny.equals(getPackageName())
                        || sidebarOpen
                        || appTrayOpen
                        || (activeFloatingPkg != null && !activeFloatingPkg.isEmpty())
                        || lowFg.contains("systemui")
                        || lowFg.contains("inputmethod")
                        || lowFg.contains("keyboard")
                        || lowFg.contains("permissioncontroller")
                        || lowFg.contains("packageinstaller")
                        || lowFg.contains("incallui")
                        || lowFg.contains("telecom")
                        || lowFg.startsWith("com.transsion.")
                        || lowFg.startsWith("com.mediatek.")
                        || lowFg.startsWith("com.miui.")
                        || lowFg.startsWith("com.coloros.")
                        || lowFg.startsWith("com.oplus.")
                        || lowFg.startsWith("com.vivo.")
                        || lowFg.startsWith("com.samsung.android.")
                        || lowFg.startsWith("com.google.android.ext.")
                        || lowFg.equals("com.android.shell")
                        || lowFg.startsWith("moe.shizuku.")
                        || lowFg.equals("android")
                        || lowFg.equals("com.google.android.gms");
                    if (!isTransientSys && !lowFg.contains("launcher") && !lowFg.contains("trebuchet") && !lowFg.contains("home") && !curFgAny.equals(lastShieldedFgPkg)) {
                        lastShieldedFgPkg = curFgAny;
                        AntiFpsDropEngine.onActiveAppOpened(FloatingMonitorService.this, curFgAny);
                    }
                    if (com.ilmi.termon.core.GameDetector.isGamePackage(FloatingMonitorService.this, curFgAny)) {
                        bannerNonGameTicks = 0;
                        if (!curFgAny.equals(lastGameBannerPkg)) {
                            lastGameBannerPkg = curFgAny;
                            sessionStartMs = android.os.SystemClock.uptimeMillis();
                            sessionFpsSum = 0L;
                            sessionFpsCount = 0;
                            sessionMinLow1 = 0;
                            sessionPeakCpu = 0;
                            sessionPeakBat = 0;
                            sessionStartBatPct = -1;
                            sessionLastBatPct = -1;
                            final String gPkg = curFgAny;
                            int gMode = com.ilmi.termon.core.ShizukuBridge.getSavedGameMode(FloatingMonitorService.this, gPkg);
                            if (gMode >= 0) {
                                ProfileState.setSmartModeEnabled(FloatingMonitorService.this, gMode == 0);
                                int mVal = gMode == 1 ? ProfileState.MODE_COOL : (gMode == 3 ? ProfileState.MODE_TURBO : ProfileState.MODE_BALANCED);
                                ProfileState.setMode(FloatingMonitorService.this, mVal);
                                ProfileState.setGamingBoostEnabled(FloatingMonitorService.this, gMode == 3);
                                ProfileState.syncAllSurfaces(FloatingMonitorService.this);
                                if (isRooted) {
                                    if (gMode == 3) { GovernorEngine.gaming(); com.ilmi.termon.core.GPUManager.gaming(); }
                                    else if (gMode == 1) { GovernorEngine.cool(); com.ilmi.termon.core.GPUManager.cool(); }
                                    else { GovernorEngine.balanced(); com.ilmi.termon.core.GPUManager.balanced(); }
                                } else if (com.ilmi.termon.core.ShizukuBridge.isReady()) {
                                    com.ilmi.termon.core.ShizukuBridge.applyTurboShizuku(gMode == 3, "");
                                }
                            }
                            int savedDisp = com.ilmi.termon.core.ShizukuBridge.getSavedGameDisplayMode(FloatingMonitorService.this, gPkg);
                            SharedPreferences transSbSp = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE);
                            boolean r43 = transSbSp.getBoolean("ratio43_active", false);
                            boolean wantsSpecialDisp = savedDisp != com.ilmi.termon.core.ShizukuBridge.DISPLAY_MODE_NORMAL;
                            if (wantsSpecialDisp && !r43) {
                                com.ilmi.termon.core.ShizukuBridge.applyDisplayMode(FloatingMonitorService.this, savedDisp);
                            } else if (!wantsSpecialDisp && r43) {
                                boolean resetOk = com.ilmi.termon.core.ShizukuBridge.applyDisplayMode(FloatingMonitorService.this, com.ilmi.termon.core.ShizukuBridge.DISPLAY_MODE_NORMAL);
                                if (resetOk) {
                                    transSbSp.edit().putBoolean("res_downscaled", false).apply();
                                    resDownscaled = false;
                                }
                            }
                            final int bgCpuPct = AntiFpsDropEngine.readCpuUsagePercent();
                            final long[] bgRam = AntiFpsDropEngine.readRamInfo(FloatingMonitorService.this);
                            final int bgRamPct = (int) bgRam[2];
                            long nowBannerMs = android.os.SystemClock.uptimeMillis();
                            boolean samePkgRecent = gPkg.equals(lastGameBannerShownPkg) && (nowBannerMs - lastGameBannerShownMs) < 600_000L;
                            if (!samePkgRecent && !sidebarOpen && !appTrayOpen) {
                                lastGameBannerShownPkg = gPkg;
                                lastGameBannerShownMs = nowBannerMs;
                                handler.post(() -> showCyberGameLaunchBanner(gPkg, bgCpuPct, bgRamPct));
                            }

                        }
                    } else if (!isTransientSys) {
                        bannerNonGameTicks++;
                        boolean isHomeOrTermon = curFgAny.equals(getPackageName())
                            || lowFg.contains("launcher")
                            || lowFg.contains("trebuchet")
                            || lowFg.contains("home");
                        if ((isHomeOrTermon || bannerNonGameTicks >= 2)
                                && !com.ilmi.termon.core.ShizukuBridge.isWithinDisplayGraceWindow(FloatingMonitorService.this)) {
                            SharedPreferences exitSbSp = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE);
                            if (exitSbSp.getBoolean("ratio43_active", false)) {
                                com.ilmi.termon.core.ShizukuBridge.applyDisplayMode(FloatingMonitorService.this, com.ilmi.termon.core.ShizukuBridge.DISPLAY_MODE_NORMAL);
                            }
                            if (exitSbSp.getBoolean("res_downscaled", false)) {
                                com.ilmi.termon.core.ShizukuBridge.applySafeResolutionDownscale(getApplicationContext(), false);
                                resDownscaled = exitSbSp.getBoolean("res_downscaled", false);
                            }
                        }
                        if (bannerNonGameTicks >= 10) {
                            boolean hadBgFrozen = bgFrozen || getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("bg_frozen", false);
                            if (hadBgFrozen) {
                                final Context appCtx = getApplicationContext();
                                boolean unfrozen = false;
                                try {
                                    unfrozen = com.ilmi.termon.core.ShizukuBridge.applyBackgroundFreezeAndAntiStutter(appCtx, false, null);
                                } catch (Throwable ignored) {}
                                if (unfrozen) {
                                    bgFrozen = false;
                                }
                                try {
                                    AntiFpsDropEngine.restoreAfterGameExit(appCtx);
                                } catch (Throwable ignored) {}
                            }
                            if (!lastGameBannerPkg.isEmpty()) {
                                final String endedPkg = lastGameBannerPkg;
                                lastGameBannerPkg = "";
                                com.ilmi.termon.core.ShizukuBridge.applyDisplayMode(FloatingMonitorService.this, com.ilmi.termon.core.ShizukuBridge.DISPLAY_MODE_NORMAL);
                                if (!hadBgFrozen) {
                                    try {
                                        AntiFpsDropEngine.restoreAfterGameExit(getApplicationContext());
                                    } catch (Throwable ignored) {}
                                }
                                final long durMs = sessionStartMs > 0L ? (android.os.SystemClock.uptimeMillis() - sessionStartMs) : 0L;
                                if (durMs >= 20_000L && windowManager != null) {
                                    final int fAvg = sessionFpsCount > 0 ? Math.round((float) sessionFpsSum / (float) sessionFpsCount) : 0;
                                    final int fLow = sessionMinLow1;
                                    final int fCpu = sessionPeakCpu;
                                    final int fBat = sessionPeakBat;
                                    final int fBatDelta = (sessionStartBatPct >= 0 && sessionLastBatPct >= 0) ? (sessionStartBatPct - sessionLastBatPct) : 0;
                                    handler.post(() -> {
                                        if (serviceDestroyed || windowManager == null) return;
                                        if (gameSessionSummary == null) {
                                            gameSessionSummary = new GameSessionSummaryOverlay(FloatingMonitorService.this, windowManager, handler);
                                        }
                                        gameSessionSummary.show(endedPkg, durMs, fAvg, fLow, fCpu, fBat, fBatDelta, overlayType());
                                    });
                                }
                                sessionStartMs = 0L;
                            }
                        }
                        AntiFpsDropEngine.applyAppLaunchBoost(FloatingMonitorService.this, curFgAny);
                        com.ilmi.termon.core.DailyPerfEngine.applyPerAppRefreshIfConfigured(FloatingMonitorService.this, curFgAny);
                    }
                }
                com.ilmi.termon.core.ShizukuBridge.pingAndRecover();
                boolean isScrNow = true;
                try {
                    android.os.PowerManager pmgr = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                    if (pmgr != null) isScrNow = pmgr.isInteractive();
                } catch (Throwable ignored) {}
                com.ilmi.termon.core.DailyPerfEngine.checkSmartRamAndAntiFc(FloatingMonitorService.this, curFgAny, isScrNow);
                Intent batIntent = null;
                boolean screenIdle = !isScrNow && afkOverlayView == null;
                try {
                    batIntent = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (batIntent != null) {
                        int bgLv = batIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                        int bgSc = batIntent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                        int bgPct = (bgLv >= 0 && bgSc > 0) ? Math.round((bgLv * 100f) / bgSc) : -1;
                        int bgTenth = batIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                        int bgBatC = bgTenth > 0 ? (bgTenth / 10) : NativeBridge.readBatteryTemp();
                        int bgSt = batIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                        boolean bgChg = bgSt == BatteryManager.BATTERY_STATUS_CHARGING || bgSt == BatteryManager.BATTERY_STATUS_FULL;
                        int bgCpuC = ThermalMap.cpuTemp();
                        boolean inGameNow = isScrNow && ((curFgAny != null && com.ilmi.termon.core.GameDetector.isGamePackage(FloatingMonitorService.this, curFgAny)) || (!lastGameBannerPkg.isEmpty() && bannerNonGameTicks < 6));
                        if (inGameNow && !lastGameBannerPkg.isEmpty()) {
                            if (sessionStartBatPct < 0 && bgPct >= 0) sessionStartBatPct = bgPct;
                            if (bgPct >= 0) sessionLastBatPct = bgPct;
                            if (bgCpuC > sessionPeakCpu) sessionPeakCpu = bgCpuC;
                            if (bgBatC > sessionPeakBat) sessionPeakBat = bgBatC;
                            if (currentFps > 0) {
                                sessionFpsSum += currentFps;
                                sessionFpsCount++;
                            }
                            if (currentFpsLow1 > 0 && (sessionMinLow1 == 0 || currentFpsLow1 < sessionMinLow1)) {
                                sessionMinLow1 = currentFpsLow1;
                            }
                        }
                        com.ilmi.termon.core.DailyPerfEngine.checkChargingAndThermalGuard(
                            FloatingMonitorService.this, bgPct, bgBatC, bgChg, bgCpuC, inGameNow);
                    }
                } catch (Throwable ignored) {}
                boolean activeUi = (isScrNow && (wantHud || sidebarOpen)) || afkOverlayView != null;
                if (activeUi) {
                    int kFps = readKernelFpsIfRoot(curFgAny);
                    if (kFps > 0) currentFps = kFps;
                    final int fps = currentFps;
                    int cTemp = ThermalMap.cpuTemp();
                    if (cTemp <= 0) {
                        try { cTemp = NativeBridge.readCPUTemp(); } catch (Throwable ignored) {}
                    }
                    if (cTemp <= 0 && com.ilmi.termon.core.ShizukuBridge.isReady()) {
                        cTemp = AntiFpsDropEngine.readCpuTempViaShizuku();
                    }
                    final int cpu = cTemp > 0 ? cTemp : 0;
                    if (cpu > 0) maybeNotifyThermalAlert(cpu);
                    int gTemp = ThermalMap.gpuTemp();
                    if (gTemp <= 0) {
                        try { gTemp = NativeBridge.readGPUTemp(); } catch (Throwable ignored) {}
                    }
                    if (gTemp <= 0 && com.ilmi.termon.core.ShizukuBridge.isReady()) {
                        gTemp = AntiFpsDropEngine.readGpuTempViaShizuku();
                    }
                    final int gpu = gTemp > 0 ? gTemp : 0;
                    int bat = NativeBridge.readBatteryTemp();
                    int batPct = -1;
                    Intent bi = batIntent != null ? batIntent : registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (bi != null) {
                        if (bat <= 0) {
                            int tenth = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                            if (tenth > 0) bat = tenth / 10;
                        }
                        int lv = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                        int sc = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                        int st = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                        boolean isChg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
                        if (lv >= 0 && sc > 0) {
                            batPct = Math.round((lv * 100f) / sc);
                            BatteryDrainTracker.recordSample(FloatingMonitorService.this, batPct, isChg);
                        }
                    }

                    final int fBat = bat;
                    final int fBatPct = batPct;
                    boolean needFreq = sidebarOpen || wantHud;
                    final int[] cpuF = needFreq ? AntiFpsDropEngine.readCpuFreqKhz() : new int[]{0, 0};
                    final int[] gpuF = needFreq ? AntiFpsDropEngine.readGpuFreqMhz() : new int[]{0, 0};
                    final int fCpuPct = needFreq ? AntiFpsDropEngine.readCpuUsagePercent() : -1;
                    final int fGpuPct = sidebarOpen ? AntiFpsDropEngine.readGpuUsagePercent(gpuF[0], gpuF[1]) : -1;
                    final long[] fRamInfo = sidebarOpen ? AntiFpsDropEngine.readRamInfo(FloatingMonitorService.this) : new long[]{0L, 0L, 0L};
                    final int fRam = (int) fRamInfo[2];

                    handler.post(() -> {
                        if (tvFps != null && hudView != null) {
                            boolean realNow = fpsIsKernelReal && fps > 0;
                            tvFps.setText(realNow ? String.valueOf(fps) : "--");
                            int fc = !realNow ? COL_TEXT_SEC : (fps >= 50 ? COL_ACCENT_ECO : (fps >= 30 ? COL_WARN_AMBER : 0xFFF87171));
                            tvFps.setTextColor(fc);
                            if (ivFps != null) ivFps.setColorFilter(0xD8FFFFFF);
                            if (!collapsed) {
                                if (tvCpu != null) {
                                    String cpuTxt = cpu > 0 ? (cpu + "°") : (fCpuPct > 0 ? (fCpuPct + "%") : "--");
                                    tvCpu.setText(cpuTxt);
                                    int cc = cpu > 0 ? tempColor(cpu) : (fCpuPct > 0 ? COL_ACCENT_BAL : COL_TEXT_SEC);
                                    tvCpu.setTextColor(cc);
                                    if (ivCpu != null) ivCpu.setColorFilter(0xD8FFFFFF);
                                }
                                if (tvGpu != null) {
                                    String gpuTxt = gpu > 0 ? (gpu + "°") : (gpuF[0] > 0 ? (gpuF[0] + "M") : "--");
                                    tvGpu.setText(gpuTxt);
                                    int gc = gpu > 0 ? tempColor(gpu) : (gpuF[0] > 0 ? COL_ACCENT_ECO : COL_TEXT_SEC);
                                    tvGpu.setTextColor(gc);
                                    if (ivGpu != null) ivGpu.setColorFilter(0xD8FFFFFF);
                                }
                                if (tvBat != null) {
                                    tvBat.setText(fBat > 0 ? (fBat + "°") : "--");
                                    int bc = fBat >= 42 ? 0xFFF87171 : (fBat >= 38 ? COL_WARN_AMBER : Color.WHITE);
                                    tvBat.setTextColor(bc);
                                    if (ivBat != null) ivBat.setColorFilter(0xD8FFFFFF);
                                }
                            }
                        }
                        if (sidebarOpen) {
                            if (sbBatPill != null) {
                                sbBatPill.setText((fBat > 0 ? fBat + "°C" : "--°C") + (fBatPct >= 0 ? " · " + fBatPct + "%" : ""));
                            }
                            if (telemetryView != null) {
                                telemetryView.pushSample(fps, fCpuPct, cpuF[0], cpuF[1], cpu, fGpuPct, gpuF[0], gpuF[1], gpu, fRam, fRamInfo[0], fRamInfo[1]);
                            }
                            syncBrightnessFromSystem(true);
                            if (ScreenRecordService.isRecording) {
                                syncWheelStates();
                            }
                        }
                        if (afkOverlayView != null) {
                            if (afkClockView != null) {
                                afkClockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
                            }
                            if (afkBatView != null && fBatPct >= 0) {
                                afkBatView.setText((fBatPct >= 0 ? fBatPct + "%" : "--%") + (fBat > 0 ? " · " + fBat + "°C" : ""));
                            }
                        }
                    });
                }
                int curSlot = activeModeSlot();
                if (curSlot == 0 && !screenIdle) {
                    long nowMs = SystemClock.elapsedRealtime();
                    int hotCpu = ThermalMap.cpuTemp();
                    if (hotCpu <= 0 && com.ilmi.termon.core.ShizukuBridge.isReady()) {
                        hotCpu = AntiFpsDropEngine.readCpuTempViaShizuku();
                    }
                    int hotBat = NativeBridge.readBatteryTemp();
                    boolean inGameSmart = !lastGameBannerPkg.isEmpty() && bannerNonGameTicks < 2;
                    int cpuHotLim = inGameSmart ? 68 : 54;
                    int batHotLim = inGameSmart ? 46 : 42;
                    int cpuCoolLim = inGameSmart ? 58 : 47;
                    int batCoolLim = inGameSmart ? 42 : 39;
                    boolean overHot = hotCpu >= cpuHotLim || hotBat >= batHotLim;
                    if (overHot && !smartThermalActive) {
                        smartThermalActive = true;
                        if (isRooted) {
                            try { GovernorEngine.cool(); } catch (Throwable ignored) {}
                        } else if (!inGameSmart && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(FloatingMonitorService.this))) {
                            try {
                                int curB = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, maxDeviceBrightness / 2);
                                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(20, Math.round(curB * 0.85f)));
                            } catch (Throwable ignored) {}
                        }
                    } else if (!overHot && smartThermalActive && hotCpu > 0 && hotCpu <= cpuCoolLim && hotBat <= batCoolLim) {
                        smartThermalActive = false;
                        if (isRooted) {
                            try { GovernorEngine.balanced(); } catch (Throwable ignored) {}
                        }
                    }
                    long[] rNow = AntiFpsDropEngine.readRamInfo(FloatingMonitorService.this);
                    if (rNow[2] >= 90L && (nowMs - lastSmartRamTrimMs) >= 180000L) {
                        lastSmartRamTrimMs = nowMs;
                        AntiFpsDropEngine.runQuickMemoryAndTrim(FloatingMonitorService.this, false);
                    }
                }
                boolean ecoSlow = curSlot == 1 || smartThermalActive;
                long nextDelay = screenIdle ? 30000L : (activeUi ? (ecoSlow ? 3500L : 2000L) : (fpsStabilityOn ? 5000L : 7000L));
                Handler h = bgHandler;
                if (!serviceDestroyed && h != null) h.postDelayed(this, nextDelay);
            }
        };
        postBg(telemetryTickRunnable);
    }

    @Override
    public void onDestroy() {
        try { VirtualPopupWindow.dismiss(); } catch (Throwable ignored) {}
        try { unregisterReceiver(surfaceSyncReceiver); } catch (Throwable ignored) {}
        try { unregisterReceiver(screenOnReceiver); } catch (Throwable ignored) {}
        final Context appCtx = getApplicationContext();
        boolean prefsFrozen = false;
        try { prefsFrozen = getSharedPreferences(SIDEBAR_PREFS, MODE_PRIVATE).getBoolean("bg_frozen", false); } catch (Throwable ignored) {}
        final boolean wasFrozen = bgFrozen || prefsFrozen;
        Thread svcCleanup = new Thread(() -> {
            try { com.ilmi.termon.core.ShizukuBridge.applyRatio43(appCtx, false); } catch (Throwable ignored) {}
            if (wasFrozen) {
                try { com.ilmi.termon.core.ShizukuBridge.applyBackgroundFreezeAndAntiStutter(appCtx, false, null); } catch (Throwable ignored) {}
            }
            try { AntiFpsDropEngine.restoreAfterGameExit(appCtx); } catch (Throwable ignored) {}
        }, "termon-svc-cleanup");
        svcCleanup.setDaemon(true);
        svcCleanup.start();
        fpsTrackingActive = false;
        serviceDestroyed = true;
        if (sidebarReopenRunnable != null) {
            handler.removeCallbacks(sidebarReopenRunnable);
            sidebarReopenRunnable = null;
        }
        handler.removeCallbacksAndMessages(null);
        Handler hBg = bgHandler;
        bgHandler = null;
        if (hBg != null) hBg.removeCallbacksAndMessages(null);
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
        }
        removeGameLaunchBanner();
        if (gameSessionSummary != null) gameSessionSummary.dismiss();
        removeHud();
        removeAfkOverlayImmediate();
        removeScreenshotFlashOverlay();
        removeSidebarAll();
        removeCrosshairOverlay();
        releaseAudioEq();
        removeVisualFilterOverlay();
        stopPingOverlay();
        removeEdgeGuardOverlays();
        try { removeMacWindowBar(); } catch (Throwable ignored) {}
        activeInstance = null;
        hudRunning = false;
        sidebarRunning = false;
        sSidebarActive = false;
        GamingTile.requestSync(this);
        ProfileState.syncAllSurfaces(this);
        try { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

}
