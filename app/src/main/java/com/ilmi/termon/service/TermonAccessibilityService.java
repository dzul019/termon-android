package com.ilmi.termon.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.ilmi.termon.agent.AgentBrain;
import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

public class TermonAccessibilityService extends AccessibilityService {
    private static volatile WeakReference<TermonAccessibilityService> instanceRef = new WeakReference<>(null);
    private static final String SELF_PKG = "com.ilmi.termon";
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean gestureBusy = new AtomicBoolean(false);
    private static final AtomicLong gestureGen = new AtomicLong(0L);
    private static final AtomicLong captureGen = new AtomicLong(0L);
    private static volatile long autoAcceptMediaProjUntilMs = 0L;
    private volatile boolean destroyed = false;

    private static final String[] AD_SKIP_LABELS = {
        "lewati iklan", "skip ad", "skip ads", "lewati", "lain kali",
        "not now", "no thanks", "tidak, terima kasih", "tutup iklan"
    };

    public static class NodeSnapshot {
        public final String label;
        public final String resId;
        public final boolean editable;
        public final boolean clickable;
        public final boolean scrollable;
        public final int cx;
        public final int cy;
        public final int nx;
        public final int ny;
        public final Rect bounds;

        public NodeSnapshot(String label, String resId, boolean editable, boolean clickable, boolean scrollable,
                            int cx, int cy, int nx, int ny, Rect bounds) {
            this.label = label;
            this.resId = resId;
            this.editable = editable;
            this.clickable = clickable;
            this.scrollable = scrollable;
            this.cx = cx;
            this.cy = cy;
            this.nx = nx;
            this.ny = ny;
            this.bounds = bounds;
        }
    }

    private static volatile List<NodeSnapshot> lastSnapshots = new ArrayList<>();
    private static volatile String lastScreenHash = "";
    private static volatile String lastScreenPackage = "";
    private static volatile boolean lastKeyboardOpen = false;
    private static volatile Set<String> lastScreenLabels = new HashSet<>();
    private static volatile String lastRenderedPkg = "";
    private static volatile List<String> lastRenderedLines = new ArrayList<>();

    private WindowManager overlayWm;
    private View pillView;
    private TextView pillText;
    private TextView pillResumeBtn;
    private static final java.util.concurrent.atomic.AtomicReference<CountDownLatch> humanTakeoverLatch = new java.util.concurrent.atomic.AtomicReference<>(null);
    private long lastSidebarReviveMs = 0L;

    private void reviveSidebarIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - lastSidebarReviveMs < 45000L) return;
        lastSidebarReviveMs = now;
        try {
            boolean wantSidebar = getSharedPreferences("termon_sidebar_prefs", MODE_PRIVATE).getBoolean("sidebar_enabled", false);
            boolean wantHud = com.ilmi.termon.config.ProfileState.isMonitorOverlayEnabled(this);
            if ((wantSidebar || wantHud) && !com.ilmi.termon.monitor.FloatingMonitorService.isServiceAlive()) {
                Intent svc = new Intent(this, com.ilmi.termon.monitor.FloatingMonitorService.class);
                svc.putExtra(com.ilmi.termon.monitor.FloatingMonitorService.EXTRA_SHOW_SIDEBAR, wantSidebar);
                svc.putExtra(com.ilmi.termon.monitor.FloatingMonitorService.EXTRA_SHOW_HUD, wantHud);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
                else startService(svc);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instanceRef = new WeakReference<>(this);
        overlayWm = (WindowManager) getSystemService(WINDOW_SERVICE);
        reviveSidebarIfNeeded();
    }

    public static void armAutoAcceptMediaProjection() {
        autoAcceptMediaProjUntilMs = System.currentTimeMillis() + 6500L;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        reviveSidebarIfNeeded();
        long now = System.currentTimeMillis();
        if (autoAcceptMediaProjUntilMs > now) {
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : "";
            if ("com.android.systemui".equals(pkg) || pkg.contains("permission") || pkg.contains("media")) {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null) {
                    boolean clicked = tryAcceptMediaProjectionDialog(root);
                    try { root.recycle(); } catch (Throwable ignored) {}
                    if (clicked) {
                        autoAcceptMediaProjUntilMs = 0L;
                    }
                }
            }
        }
    }

    private boolean tryAcceptMediaProjectionDialog(AccessibilityNodeInfo root) {
        return false;
    }

    private static final Pattern SENSITIVE_BANK_SEGMENT_PAT = Pattern.compile(
        "(?:^|\\.)(bca|bri|bni|bsi|ovo|dana|jago)(?:\\.|$)"
    );

    private static final String[] SENSITIVE_BANK_PREFIXES = {
        "com.bca",
        "id.co.bri.",
        "ovo.id",
        "id.dana",
        "com.jago.",
        "id.co.bankbsi.",
        "src.com.bni",
        "com.bankmandiri.",
        "id.co.bankmandiri.",
        "id.bmri.livin",
        "com.gojek.app",
        "com.shopee.id"
    };

    private static final String[] SENSITIVE_PKG_SUBSTRINGS = {
        "packageinstaller",
        "permissioncontroller",
        "com.topjohnwu.magisk",
        "me.weishu.kernelsu",
        "me.bmax.apatch",
        "supersu",
        "deviceadmin",
        "biometric",
        "com.android.settings",
        "com.android.systemui",
        "mandiri",
        "seabank",
        "gopay",
        "paypal",
        "authenticator",
        "authy",
        "keepass",
        "bitwarden",
        "1password",
        "lastpass",
        "keychain",
        "wallet",
        "sms",
        "mms",
        "messaging",
        "shopeepay",
        "linkaja",
        "bcadigital",
        "btpn",
        "cimb",
        "danamon",
        "permata",
        "ocbc"
    };

    private static final Pattern UI_OTP_AFTER_KW = Pattern.compile(
        "(?i)\\b(otp|kode|code|pin|verif\\w*|cvv|cvc|token|passcode|sandi|auth|2fa)\\b([\\s\\S]{0,48}?)(?<!\\d)(?:\\d{4,8}|\\d{3}[-\\s]\\d{3})(?!\\d)"
    );
    private static final Pattern UI_OTP_CONTEXT_HINT = Pattern.compile(
        "(?i)\\b(otp|kode|code|pin|verif\\w*|passcode|token|sandi|2fa|auth)\\b"
    );
    private static final Pattern UI_STANDALONE_OTP = Pattern.compile(
        "^\\s*(?:\\d{4,8}|\\d{3}[-\\s]\\d{3})\\s*$"
    );
    private static final Pattern UI_OTP_BEFORE_KW = Pattern.compile(
        "(?i)\\b(?:\\d{4,8}|\\d{3}[\\s-]\\d{3})\\b([^0-9]{0,64})\\b(otp|kode|code|pin|verif\\w*|cvv|cvc|token|sandi)\\b"
    );
    private static final Pattern UI_CVV_PATTERN = Pattern.compile(
        "(?i)\\b(cvv|cvc)\\b([^0-9\\n]{0,12})\\b\\d{3,4}\\b"
    );
    private static final Pattern UI_CARD_PATTERN = Pattern.compile(
        "(?<!\\d)(?:(?:\\d{4}[\\s-]){3}\\d{1,7}|\\d{4}[\\s-]\\d{6}[\\s-]\\d{5}|\\d{13,19})(?!\\d)"
    );

    private static String redactSensitiveUiText(String input) {
        if (input == null || input.isEmpty()) return "";
        String out = com.ilmi.termon.agent.SentinelPolicy.redactSensitiveUrls(input);
        out = UI_CARD_PATTERN.matcher(out).replaceAll("[REDACTED]");
        out = UI_OTP_AFTER_KW.matcher(out).replaceAll("$1$2[REDACTED]");
        out = UI_OTP_BEFORE_KW.matcher(out).replaceAll("[REDACTED]$1$2");
        out = UI_CVV_PATTERN.matcher(out).replaceAll("$1$2[REDACTED]");
        return out;
    }

    public static boolean isSensitiveSystemPackage(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (com.ilmi.termon.agent.SentinelPolicy.isSensitivePackageBlocked(pkg)) return true;
        String low = pkg.trim().toLowerCase(Locale.ROOT);
        if (SENSITIVE_BANK_SEGMENT_PAT.matcher(low).find()) return true;
        for (String prefix : SENSITIVE_BANK_PREFIXES) {
            if (low.startsWith(prefix)) return true;
        }
        for (String sub : SENSITIVE_PKG_SUBSTRINGS) {
            if (low.contains(sub)) return true;
        }
        return false;
    }

    private static boolean isScreenSensitive(TermonAccessibilityService svc) {
        String active = getActivePackage();
        if (SELF_PKG.equals(active)
            || isSensitiveSystemPackage(active)
            || isSensitiveSystemPackage(getLastScreenPackage())) {
            return true;
        }
        if (svc == null) return false;
        AccessibilityNodeInfo root = null;
        try {
            root = svc.getRootInActiveWindow();
            if (root != null) {
                String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                if (SELF_PKG.equals(rootPkg) || isSensitiveSystemPackage(rootPkg) || hasVisiblePasswordNode(root, 0)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (root != null) {
                try { root.recycle(); } catch (Throwable ignored) {}
            }
        }
        try {
            DisplayMetrics dm = svc.getResources().getDisplayMetrics();
            int screenW = Math.max(1, dm.widthPixels);
            int screenH = Math.max(1, dm.heightPixels);
            float density = dm.density > 0f ? dm.density : 1f;
            int barMaxPx = Math.round(56f * density);
            List<AccessibilityWindowInfo> wins = svc.getWindows();
            if (wins != null) {
                boolean blocked = false;
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    AccessibilityNodeInfo winRoot = null;
                    try {
                        if (!blocked) {
                            winRoot = w.getRoot();
                            if (winRoot != null) {
                                String winPkg = winRoot.getPackageName() != null ? winRoot.getPackageName().toString() : "";
                                boolean isThinSystemBar = "com.android.systemui".equals(winPkg)
                                    && w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM;
                                if (isThinSystemBar) {
                                    Rect wb = new Rect();
                                    w.getBoundsInScreen(wb);
                                    boolean isStatusBar = wb.top <= 4 && wb.height() <= barMaxPx;
                                    boolean isNavBar = (wb.bottom >= screenH - barMaxPx && wb.height() <= barMaxPx)
                                        || ((wb.left <= 4 || wb.right >= screenW - barMaxPx) && wb.width() <= barMaxPx);
                                    isThinSystemBar = isStatusBar || isNavBar;
                                }
                                if ((!isThinSystemBar && (SELF_PKG.equals(winPkg) || isSensitiveSystemPackage(winPkg)))
                                    || hasVisiblePasswordNode(winRoot, 0)) {
                                    blocked = true;
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (winRoot != null) {
                            try { winRoot.recycle(); } catch (Throwable ignored) {}
                        }
                        try { w.recycle(); } catch (Throwable ignored) {}
                    }
                }
                if (blocked) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isActionBlocked() {
        if (com.ilmi.termon.agent.SentinelPolicy.isEmergencyStopActive()) return true;
        return isScreenSensitive(instanceRef.get());
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && pillView == null) {
            lastSnapshots = new ArrayList<>();
            lastScreenLabels = new HashSet<>();
        }
    }

    @Override
    public void onInterrupt() {
    }

    private void cleanupServiceLifecycle() {
        destroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        clearScreenshotCache();
        captureGen.incrementAndGet();
        captureBusy.set(false);
        gestureGen.incrementAndGet();
        gestureBusy.set(false);
        CountDownLatch l = humanTakeoverLatch.getAndSet(null);
        if (l != null) {
            try { l.countDown(); } catch (Throwable ignored) {}
        }
        removePillInternal();
        TermonAccessibilityService cur = instanceRef.get();
        if (cur == this) instanceRef.clear();
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        cleanupServiceLifecycle();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanupServiceLifecycle();
        super.onDestroy();
    }

    public static boolean isReady() {
        return instanceRef.get() != null;
    }

    public static List<NodeSnapshot> getLastSnapshotsCopy() {
        List<NodeSnapshot> cur = lastSnapshots;
        return cur != null ? new ArrayList<>(cur) : new ArrayList<>();
    }

    public static String getLastScreenHash() {
        return lastScreenHash != null ? lastScreenHash : "";
    }

    public static String getLastScreenPackage() {
        return lastScreenPackage != null ? lastScreenPackage : "";
    }

    public static Set<String> getLastScreenLabels() {
        return new HashSet<>(lastScreenLabels);
    }

    public static boolean isLastKeyboardOpen() {
        return lastKeyboardOpen;
    }

    public static void showAgentPill(final String status) {
        final TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return;
        mainHandler.post(() -> svc.showOrUpdatePillInternal(status));
    }

    public static void updateAgentPill(final String status) {
        showAgentPill(status);
    }

    public static void hideAgentPill() {
        final TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return;
        mainHandler.post(svc::removePillInternal);
    }

    public static void showCompletionToast(final String message) {
        final TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || message == null || message.trim().isEmpty()) return;
        mainHandler.post(() -> {
            try {
                Toast.makeText(svc.getApplicationContext(), message.trim(), Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
        });
    }

    private void showOrUpdatePillInternal(String status) {
        if (destroyed) return;
        String text = (status == null || status.trim().isEmpty()) ? "AI bekerja..." : status.trim();
        if (text.length() > 36) text = text.substring(0, 34) + "..";
        if (pillView != null && pillText != null) {
            pillText.setText(text);
            return;
        }
        if (overlayWm == null) overlayWm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (overlayWm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return;
        try {
            float d = getResources().getDisplayMetrics().density;
            LinearLayout container = new LinearLayout(this);
            container.setOrientation(LinearLayout.HORIZONTAL);
            container.setGravity(Gravity.CENTER_VERTICAL);
            int padH = Math.round(12 * d);
            int padV = Math.round(7 * d);
            container.setPadding(padH, padV, padH, padV);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE6181A1F);
            bg.setCornerRadius(24 * d);
            bg.setStroke(Math.max(1, Math.round(1 * d)), 0x55FFFFFF);
            container.setBackground(bg);

            TextView dot = new TextView(this);
            dot.setText("\u25CF ");
            dot.setTextColor(0xFF10B981);
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            container.addView(dot);

            TextView tv = new TextView(this);
            tv.setText(text);
            tv.setTextColor(0xFFF5F5F4);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setSingleLine(true);
            container.addView(tv);

            TextView resumeBtn = new TextView(this);
            resumeBtn.setText("  Lanjut \u25B6");
            resumeBtn.setTextColor(0xFF38BDF8);
            resumeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            resumeBtn.setPadding(Math.round(6 * d), 0, Math.round(4 * d), 0);
            resumeBtn.setVisibility(View.GONE);
            resumeBtn.setOnClickListener(v -> {
                resumeBtn.setVisibility(View.GONE);
                CountDownLatch l = humanTakeoverLatch.getAndSet(null);
                if (l != null) l.countDown();
            });
            container.addView(resumeBtn);
            pillResumeBtn = resumeBtn;

            TextView stopBtn = new TextView(this);
            stopBtn.setText("  \u25A0");
            stopBtn.setTextColor(0xFFEF4444);
            stopBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            stopBtn.setPadding(Math.round(6 * d), 0, Math.round(2 * d), 0);
            stopBtn.setOnClickListener(v -> {
                CountDownLatch l = humanTakeoverLatch.getAndSet(null);
                if (l != null) l.countDown();
                AgentBrain.cancelActiveRequest();
                removePillInternal();
                try {
                    Toast.makeText(getApplicationContext(), "Termon AI dihentikan", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            });
            container.addView(stopBtn);

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = Math.round(34 * d);

            overlayWm.addView(container, lp);
            pillView = container;
            pillText = tv;
        } catch (Throwable ignored) {
            pillView = null;
            pillText = null;
        }
    }

    private void removePillInternal() {
        if (pillView != null && overlayWm != null) {
            try { overlayWm.removeView(pillView); } catch (Throwable ignored) {}
        }
        pillView = null;
        pillText = null;
        pillResumeBtn = null;
    }

    private static AccessibilityNodeInfo getActiveRootWithRetry(TermonAccessibilityService svc) {
        if (svc == null) return null;
        boolean onMain = Looper.myLooper() == Looper.getMainLooper();
        for (int attempt = 0; attempt < 4; attempt++) {
            AccessibilityNodeInfo r = svc.getRootInActiveWindow();
            if (r != null) return r;
            if (onMain) break;
            try { Thread.sleep(150L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
        }
        return null;
    }

    public static String getActivePackage() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return "";
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return "";
        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
        try { root.recycle(); } catch (Throwable ignored) {}
        return pkg;
    }

    public static boolean isOnSelfApp() {
        return SELF_PKG.equals(getActivePackage());
    }

    public static void openAccessibilitySettings(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static void openBatteryUnrestrictedSettings(Context ctx) {
        if (ctx == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + ctx.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return;
            }
        } catch (Throwable ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static boolean takeScreenshot() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isScreenSensitive(svc)) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return svc.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
        }
        return false;
    }

    public static boolean lockScreen() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return svc.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
        return false;
    }

    public static boolean performNav(int globalAction) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return false;
        return svc.performGlobalAction(globalAction);
    }

    public static boolean hideKeyboard() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return false;
        boolean ime = detectKeyboardOpen(svc);
        if (!ime) return true;
        return svc.performGlobalAction(GLOBAL_ACTION_BACK);
    }

    private static boolean detectKeyboardOpen(TermonAccessibilityService svc) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false;
        boolean found = false;
        try {
            List<AccessibilityWindowInfo> wins = svc.getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    try {
                        if (!found && w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                            found = true;
                        }
                    } finally {
                        try { w.recycle(); } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
        return found;
    }

    public static boolean autoDismissAdsOrPromo() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked()) return false;
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return false;
        try {
            String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if (SELF_PKG.equals(rootPkg) || isSensitiveSystemPackage(rootPkg)) return false;
            for (String label : AD_SKIP_LABELS) {
                AccessibilityNodeInfo target = findNodeByExactOrShortText(root, label, 0);
                if (target != null) {
                    boolean ok = false;
                    try {
                        Rect r = new Rect();
                        target.getBoundsInScreen(r);
                        ok = clickNodeOrParent(target);
                        if (!ok && r.width() > 6 && r.height() > 6) {
                            ok = tapAt(r.centerX(), r.centerY(), 60L);
                        }
                    } finally {
                        if (target != root) {
                            try { target.recycle(); } catch (Throwable ignored) {}
                        }
                    }
                    if (ok) {
                        try { Thread.sleep(420L); } catch (InterruptedException ignored) {}
                        return true;
                    }
                }
            }
        } finally {
            try { root.recycle(); } catch (Throwable ignored) {}
        }
        return false;
    }

    private static AccessibilityNodeInfo findNodeByExactOrShortText(AccessibilityNodeInfo node, String q, int depth) {
        if (node == null || depth > 18) return null;
        if (node.isVisibleToUser() && !node.isEditable()) {
            String t = node.getText() != null ? node.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
            String d = node.getContentDescription() != null ? node.getContentDescription().toString().trim().toLowerCase(Locale.ROOT) : "";
            if (t.equals(q) || d.equals(q)) return node;
            if ((t.length() > 0 && t.length() <= 22 && t.contains(q))
                || (d.length() > 0 && d.length() <= 22 && d.contains(q))) {
                return node;
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findNodeByExactOrShortText(child, q, depth + 1);
            if (found != null) {
                if (found != child) { try { child.recycle(); } catch (Throwable ignored) {} }
                return found;
            }
            try { child.recycle(); } catch (Throwable ignored) {}
        }
        return null;
    }

    public static void resetDiffCache() {
        lastRenderedPkg = "";
        lastRenderedLines = new ArrayList<>();
    }

    public static boolean isVoiceNoteMicSnapshot(NodeSnapshot s) {
        if (s == null) return false;
        String rid = s.resId != null ? s.resId.toLowerCase(Locale.ROOT) : "";
        String lbl = s.label != null ? s.label.toLowerCase(Locale.ROOT) : "";
        if (rid.contains("voice_note") || rid.contains("voice_btn") || rid.contains("audio_record")) return true;
        return s.ny > 800 && (lbl.equals("pesan suara") || lbl.equals("voice message") || lbl.equals("record voice") || lbl.contains("rekam suara"));
    }

    public static String dumpUiTree() {
        return dumpUiTreeSmart(true);
    }

    public static String dumpUiTreeSmart(boolean forceFull) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return null;
        String prePkg = getActivePackage();
        if (isSensitiveSystemPackage(prePkg)) {
            return "Layar sistem sensitif diproteksi.";
        }
        if (!isActionBlocked()) {
            autoDismissAdsOrPromo();
        }
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        int screenW = Math.max(1, dm.widthPixels);
        int screenH = Math.max(1, dm.heightPixels);
        boolean imeOpen = detectKeyboardOpen(svc);
        lastKeyboardOpen = imeOpen;

        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        String primaryPkg = "unknown";
        AccessibilityNodeInfo activeRoot = getActiveRootWithRetry(svc);
        if (activeRoot != null) {
            if (activeRoot.getPackageName() != null) primaryPkg = activeRoot.getPackageName().toString();
            if (isSensitiveSystemPackage(primaryPkg)) {
                try { activeRoot.recycle(); } catch (Throwable ignored) {}
                return "Layar sistem sensitif diproteksi.";
            }
            roots.add(activeRoot);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                List<AccessibilityWindowInfo> wins = svc.getWindows();
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        try {
                            int t = w.getType();
                            if (t == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                                || t == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                            AccessibilityNodeInfo wr = w.getRoot();
                            if (wr == null) continue;
                            String wp = wr.getPackageName() != null ? wr.getPackageName().toString() : "";
                            if (isSensitiveSystemPackage(wp)) {
                                try { wr.recycle(); } catch (Throwable ignored) {}
                                continue;
                            }
                            if (SELF_PKG.equals(wp) && !SELF_PKG.equals(primaryPkg)) {
                                try { wr.recycle(); } catch (Throwable ignored) {}
                                continue;
                            }
                            if ("com.android.systemui".equals(wp) && t == AccessibilityWindowInfo.TYPE_SYSTEM) {
                                Rect wb = new Rect();
                                w.getBoundsInScreen(wb);
                                if (wb.height() < screenH / 3) {
                                    try { wr.recycle(); } catch (Throwable ignored) {}
                                    continue;
                                }
                            }
                            if (activeRoot == null || !wr.equals(activeRoot)) {
                                roots.add(wr);
                            } else {
                                try { wr.recycle(); } catch (Throwable ignored) {}
                            }
                        } finally {
                            try { w.recycle(); } catch (Throwable ignored) {}
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (roots.isEmpty()) {
            return "Layar aktif tidak dapat dibaca (mungkin dialog sistem terproteksi).";
        }

        List<NodeSnapshot> rawSnaps = new ArrayList<>();
        Set<String> dedupKeys = new HashSet<>();
        boolean[] hasScrollable = {false};
        boolean[] otpContextHint = {false};
        try {
            for (AccessibilityNodeInfo r : roots) {
                otpContextHint[0] = false;
                collectNodes(r, rawSnaps, dedupKeys, hasScrollable, otpContextHint, screenW, screenH, 0);
            }
        } finally {
            for (AccessibilityNodeInfo r : roots) {
                try { r.recycle(); } catch (Throwable ignored) {}
            }
        }

        List<NodeSnapshot> snaps = new ArrayList<>();
        Map<String, Integer> repeatCounts = new HashMap<>();
        for (NodeSnapshot s : rawSnaps) {
            if (snaps.size() >= 34) break;
            String normLbl = s.label.toLowerCase(Locale.ROOT);
            if (!normLbl.isEmpty() && !normLbl.equals("putar") && !normLbl.equals("play") && !normLbl.equals("unduh") && !normLbl.equals("download")) {
                int c = repeatCounts.containsKey(normLbl) ? repeatCounts.get(normLbl) : 0;
                if (c >= 2 && !s.editable) continue;
                repeatCounts.put(normLbl, c + 1);
            }
            snaps.add(s);
        }

        lastSnapshots = snaps;
        lastScreenPackage = primaryPkg;
        Set<String> labels = new HashSet<>();
        StringBuilder hashSrc = new StringBuilder(primaryPkg).append("|").append(imeOpen).append("|");

        List<String> topRows = new ArrayList<>();
        List<String> midRows = new ArrayList<>();
        List<String> botRows = new ArrayList<>();

        int n = snaps.size();
        boolean[] used = new boolean[n];
        for (int i = 0; i < n; i++) {
            NodeSnapshot s = snaps.get(i);
            if (!s.label.isEmpty()) labels.add(s.label);
            hashSrc.append(s.label).append(":").append(s.nx / 25).append(",").append(s.ny / 25).append(";");
            if (used[i]) continue;
            used[i] = true;
            StringBuilder row = new StringBuilder();
            row.append("@").append(s.ny / 10).append("%: ").append(formatNodeToken(i + 1, s));
            for (int j = i + 1; j < n; j++) {
                if (used[j]) continue;
                NodeSnapshot other = snaps.get(j);
                if (Math.abs(other.ny - s.ny) <= 55) {
                    used[j] = true;
                    row.append(" | ").append(formatNodeToken(j + 1, other));
                }
            }
            String line = row.toString();
            if (s.ny < 140) topRows.add(line);
            else if (s.ny > 820) botRows.add(line);
            else midRows.add(line);
        }

        lastScreenLabels = labels;
        lastScreenHash = Integer.toHexString(hashSrc.toString().hashCode());

        List<String> allLines = new ArrayList<>();
        if (!topRows.isEmpty()) {
            allLines.add("[ATAS]");
            allLines.addAll(topRows);
        }
        if (!midRows.isEmpty()) {
            allLines.add("[TENGAH]");
            allLines.addAll(midRows);
        }
        if (!botRows.isEmpty()) {
            allLines.add("[BAWAH]");
            allLines.addAll(botRows);
        }

        String header = "Layar:" + primaryPkg + "|KB:" + (imeOpen ? "1" : "0") + "|Scr:" + (hasScrollable[0] ? "1" : "0");
        if (allLines.isEmpty()) {
            lastRenderedPkg = primaryPkg;
            lastRenderedLines = new ArrayList<>();
            return header + "\n(Tidak ada elemen teks/tombol terbaca)";
        }

        if (!forceFull && primaryPkg.equals(lastRenderedPkg) && !lastRenderedLines.isEmpty()) {
            Set<String> prevSet = new HashSet<>(lastRenderedLines);
            List<String> added = new ArrayList<>();
            for (String ln : allLines) {
                if (ln.startsWith("[")) continue;
                if (!prevSet.contains(ln)) added.add(ln);
            }
            if (added.isEmpty() && allLines.size() == lastRenderedLines.size()) {
                return header + " [UNCHANGED]";
            }
            if (!added.isEmpty() && added.size() <= Math.max(4, allLines.size() / 2)) {
                lastRenderedLines = allLines;
                StringBuilder diffSb = new StringBuilder(header).append(" [DIFF]\n");
                for (String a : added) {
                    diffSb.append("+ ").append(a).append("\n");
                }
                return diffSb.toString().trim();
            }
        }

        lastRenderedPkg = primaryPkg;
        lastRenderedLines = allLines;
        StringBuilder sb = new StringBuilder(header).append("\n");
        for (String ln : allLines) {
            sb.append(ln).append("\n");
        }
        return sb.toString().trim();
    }

    private static String formatNodeToken(int idx, NodeSnapshot s) {
        String tag = s.editable ? "I" : (s.clickable ? "B" : "T");
        StringBuilder tok = new StringBuilder();
        tok.append(idx).append(":").append(tag);
        if (!s.label.isEmpty()) tok.append("\"").append(s.label).append("\"");
        else if (!s.resId.isEmpty()) tok.append(s.resId);
        if (isVoiceNoteMicSnapshot(s)) tok.append("(mic)");
        return tok.toString();
    }

    public static boolean clickSendButtonSafely() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked()) return false;
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return false;
        try {
            AccessibilityNodeInfo byId = findNodeById(root, "send", 0);
            if (byId != null) {
                try {
                    String rid = byId.getViewIdResourceName() != null ? byId.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
                    if (!rid.contains("voice") && !rid.contains("audio") && !rid.contains("mic")) {
                        if (clickNodeOrParent(byId)) return true;
                    }
                } finally {
                    if (byId != root) { try { byId.recycle(); } catch (Throwable ignored) {} }
                }
            }
            String[] sendLabels = {"kirim", "send"};
            for (String lbl : sendLabels) {
                AccessibilityNodeInfo n = findNodeByExactOrShortText(root, lbl, 0);
                if (n != null) {
                    try {
                        String rid = n.getViewIdResourceName() != null ? n.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
                        if (!rid.contains("voice") && !rid.contains("mic")) {
                            if (clickNodeOrParent(n)) return true;
                        }
                    } finally {
                        if (n != root) { try { n.recycle(); } catch (Throwable ignored) {} }
                    }
                }
            }
        } finally {
            try { root.recycle(); } catch (Throwable ignored) {}
        }
        return false;
    }

    public static boolean waitForText(String query, int timeoutSec) {
        if (query == null || query.trim().isEmpty()) return false;
        if (isSensitiveSystemPackage(getActivePackage()) || isSensitiveSystemPackage(getLastScreenPackage())) return false;
        String q = query.trim().toLowerCase(Locale.ROOT);
        int cappedSec = Math.max(2, Math.min(45, timeoutSec));
        long deadline = System.currentTimeMillis() + (cappedSec * 1000L);
        while (System.currentTimeMillis() < deadline) {
            TermonAccessibilityService svc = instanceRef.get();
            if (svc == null) return false;
            if (isSensitiveSystemPackage(getActivePackage()) || isSensitiveSystemPackage(getLastScreenPackage())) return false;
            if (!isOnSelfApp()) autoDismissAdsOrPromo();
            AccessibilityNodeInfo root = svc.getRootInActiveWindow();
            if (root != null) {
                String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                if (isSensitiveSystemPackage(rootPkg)) {
                    try { root.recycle(); } catch (Throwable ignored) {}
                    return false;
                }
                AccessibilityNodeInfo found = findNodeByTextAny(root, q, 0);
                boolean matched = found != null;
                if (found != null && found != root) { try { found.recycle(); } catch (Throwable ignored) {} }
                try { root.recycle(); } catch (Throwable ignored) {}
                if (matched) return true;
            }
            try { Thread.sleep(500L); } catch (InterruptedException e) { return false; }
        }
        return false;
    }

    public static boolean scrollToText(String query, int maxScrolls) {
        if (query == null || query.trim().isEmpty() || isActionBlocked()) return false;
        String q = query.trim().toLowerCase(Locale.ROOT);
        int limit = Math.max(1, Math.min(10, maxScrolls));
        String prevHash = "";
        for (int i = 0; i <= limit; i++) {
            TermonAccessibilityService svc = instanceRef.get();
            if (svc == null || isActionBlocked()) return false;
            AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
            if (root != null) {
                String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                if (SELF_PKG.equals(rootPkg) || isSensitiveSystemPackage(rootPkg)) {
                    try { root.recycle(); } catch (Throwable ignored) {}
                    return false;
                }
                AccessibilityNodeInfo found = findNodeByTextAny(root, q, 0);
                boolean matched = found != null;
                if (found != null && found != root) { try { found.recycle(); } catch (Throwable ignored) {} }
                try { root.recycle(); } catch (Throwable ignored) {}
                if (matched) return true;
            }
            if (i == limit) break;
            scrollNative("up");
            try { Thread.sleep(450L); } catch (InterruptedException ignored) {}
            dumpUiTreeSmart(true);
            String curHash = getLastScreenHash();
            if (!prevHash.isEmpty() && prevHash.equals(curHash)) break;
            prevHash = curHash;
        }
        return false;
    }

    private static AccessibilityNodeInfo findNodeByTextAny(AccessibilityNodeInfo node, String q, int depth) {
        if (node == null || depth > 20) return null;
        if (node.isPassword()) return null;
        if (node.isVisibleToUser()) {
            String t = node.getText() != null ? node.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
            String d = node.getContentDescription() != null ? node.getContentDescription().toString().trim().toLowerCase(Locale.ROOT) : "";
            if ((!t.isEmpty() && t.contains(q)) || (!d.isEmpty() && d.contains(q))) return node;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findNodeByTextAny(child, q, depth + 1);
            if (found != null) {
                if (found != child) { try { child.recycle(); } catch (Throwable ignored) {} }
                return found;
            }
            try { child.recycle(); } catch (Throwable ignored) {}
        }
        return null;
    }

    private static String shortResId(String rawId) {
        if (rawId == null || rawId.isEmpty()) return "";
        int slash = rawId.indexOf(":id/");
        if (slash >= 0) return "id/" + rawId.substring(slash + 4);
        return rawId;
    }

    private static void collectNodes(AccessibilityNodeInfo node, List<NodeSnapshot> out, Set<String> dedup,
                                     boolean[] hasScrollable, boolean[] otpContextHint, int screenW, int screenH, int depth) {
        if (node == null || out.size() >= 48 || depth > 20) return;
        if (node.isPassword()) return;
        if (node.isScrollable() && node.isVisibleToUser()) {
            hasScrollable[0] = true;
        }
        if (node.isVisibleToUser()) {
            CharSequence txt = node.getText();
            CharSequence desc = node.getContentDescription();
            CharSequence hint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? node.getHintText() : null;
            String label = "";
            if (txt != null && txt.length() > 0) label = txt.toString().trim();
            else if (desc != null && desc.length() > 0) label = desc.toString().trim();
            else if (hint != null && hint.length() > 0) label = "hint:" + hint.toString().trim();
            if (!label.isEmpty()) {
                if (otpContextHint[0] && UI_STANDALONE_OTP.matcher(label).matches()) {
                    label = "[REDACTED]";
                    otpContextHint[0] = false;
                } else {
                    boolean hasOtpKw = UI_OTP_CONTEXT_HINT.matcher(label).find();
                    label = redactSensitiveUiText(label);
                    otpContextHint[0] = hasOtpKw && !label.contains("[REDACTED]");
                }
            }

            String rid = shortResId(node.getViewIdResourceName());
            boolean editable = node.isEditable();
            boolean clickable = node.isClickable();
            boolean scrollable = node.isScrollable();

            if (!label.isEmpty() || editable || (clickable && !rid.isEmpty())) {
                Rect raw = new Rect();
                node.getBoundsInScreen(raw);
                int left = Math.max(0, raw.left);
                int top = Math.max(0, raw.top);
                int right = Math.min(screenW, raw.right);
                int bottom = Math.min(screenH, raw.bottom);
                if (right - left >= 6 && bottom - top >= 6) {
                    int cx = (left + right) / 2;
                    int cy = (top + bottom) / 2;
                    int nx = Math.max(0, Math.min(1000, Math.round(cx * 1000f / screenW)));
                    int ny = Math.max(0, Math.min(1000, Math.round(cy * 1000f / screenH)));
                    String shortLbl = label.replace("\n", " ").replaceAll("\\s+", " ").trim();
                    if (shortLbl.length() > 34) shortLbl = shortLbl.substring(0, 32) + "..";
                    String key = shortLbl + "|" + (nx / 18) + "|" + (ny / 18) + "|" + editable;
                    if (!dedup.contains(key)) {
                        dedup.add(key);
                        out.add(new NodeSnapshot(shortLbl, rid, editable, clickable, scrollable,
                            cx, cy, nx, ny, new Rect(left, top, right, bottom)));
                    }
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count && out.size() < 48; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                collectNodes(ch, out, dedup, hasScrollable, otpContextHint, screenW, screenH, depth + 1);
                try { ch.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    public static boolean clickByIndex(int oneBasedIdx) {
        if (isActionBlocked()) return false;
        List<NodeSnapshot> snaps = lastSnapshots;
        if (snaps == null || oneBasedIdx < 1 || oneBasedIdx > snaps.size()) return false;
        NodeSnapshot target = snaps.get(oneBasedIdx - 1);
        TermonAccessibilityService svc = instanceRef.get();
        if (svc != null && !target.resId.isEmpty()) {
            AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
            if (root != null) {
                AccessibilityNodeInfo live = findNodeNearCenter(root, target.cx, target.cy, 0);
                if (live != null) {
                    boolean clicked = clickNodeOrParent(live);
                    if (live != root) { try { live.recycle(); } catch (Throwable ignored) {} }
                    try { root.recycle(); } catch (Throwable ignored) {}
                    if (clicked) return true;
                } else {
                    try { root.recycle(); } catch (Throwable ignored) {}
                }
            }
        }
        return tapAt(target.cx, target.cy, 65L);
    }

    private static AccessibilityNodeInfo findNodeNearCenter(AccessibilityNodeInfo node, int cx, int cy, int depth) {
        if (node == null || depth > 18) return null;
        if (node.isVisibleToUser()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.contains(cx, cy) && (node.isClickable() || node.isEditable())) {
                if (Math.abs(r.centerX() - cx) < 60 && Math.abs(r.centerY() - cy) < 60) {
                    return node;
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findNodeNearCenter(child, cx, cy, depth + 1);
            if (found != null) {
                if (found != child) { try { child.recycle(); } catch (Throwable ignored) {} }
                return found;
            }
            try { child.recycle(); } catch (Throwable ignored) {}
        }
        return null;
    }

    public static boolean clickById(String idQuery) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked() || idQuery == null || idQuery.trim().isEmpty()) return false;
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return false;
        String q = idQuery.trim().toLowerCase(Locale.ROOT).replace("id/", "");
        AccessibilityNodeInfo target = findNodeById(root, q, 0);
        if (target == null) {
            try { root.recycle(); } catch (Throwable ignored) {}
            return false;
        }
        Rect r = new Rect();
        target.getBoundsInScreen(r);
        boolean ok = clickNodeOrParent(target);
        if (target != root) { try { target.recycle(); } catch (Throwable ignored) {} }
        try { root.recycle(); } catch (Throwable ignored) {}
        if (!ok && r.width() > 0 && r.height() > 0) return tapAt(r.centerX(), r.centerY(), 65L);
        return ok;
    }

    private static AccessibilityNodeInfo findNodeById(AccessibilityNodeInfo node, String q, int depth) {
        if (node == null || depth > 20) return null;
        if (node.isVisibleToUser()) {
            String rid = node.getViewIdResourceName();
            if (rid != null && rid.toLowerCase(Locale.ROOT).contains(q)) return node;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findNodeById(child, q, depth + 1);
            if (found != null) {
                if (found != child) { try { child.recycle(); } catch (Throwable ignored) {} }
                return found;
            }
            try { child.recycle(); } catch (Throwable ignored) {}
        }
        return null;
    }

    public static boolean clickByText(String query) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked() || query == null || query.trim().isEmpty()) return false;
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return false;
        String q = query.trim().toLowerCase(Locale.ROOT);
        AccessibilityNodeInfo target = findNodeByTextSkipEditable(root, q, 0);
        if (target == null) {
            try { root.recycle(); } catch (Throwable ignored) {}
            return false;
        }
        Rect r = new Rect();
        target.getBoundsInScreen(r);
        boolean ok = clickNodeOrParent(target);
        if (target != root) { try { target.recycle(); } catch (Throwable ignored) {} }
        try { root.recycle(); } catch (Throwable ignored) {}
        if (!ok && r.width() > 0 && r.height() > 0) {
            return tapAt(r.centerX(), r.centerY(), 65L);
        }
        return ok;
    }

    private static boolean clickNodeOrParent(AccessibilityNodeInfo target) {
        AccessibilityNodeInfo cur = target;
        for (int up = 0; up < 6 && cur != null; up++) {
            if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                if (cur != target) { try { cur.recycle(); } catch (Throwable ignored) {} }
                return true;
            }
            AccessibilityNodeInfo next = cur.getParent();
            if (cur != target) { try { cur.recycle(); } catch (Throwable ignored) {} }
            cur = next;
        }
        if (cur != null && cur != target) { try { cur.recycle(); } catch (Throwable ignored) {} }
        return false;
    }

    private static AccessibilityNodeInfo findNodeByTextSkipEditable(AccessibilityNodeInfo node, String q, int depth) {
        if (node == null || depth > 20) return null;
        if (node.isVisibleToUser() && !node.isEditable()) {
            String t = node.getText() != null ? node.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
            String d = node.getContentDescription() != null ? node.getContentDescription().toString().trim().toLowerCase(Locale.ROOT) : "";
            if (t.equals(q) || d.equals(q)) return node;
            if ((!t.isEmpty() && t.contains(q)) || (!d.isEmpty() && d.contains(q))) return node;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findNodeByTextSkipEditable(child, q, depth + 1);
            if (found != null) {
                if (found != child) { try { child.recycle(); } catch (Throwable ignored) {} }
                return found;
            }
            try { child.recycle(); } catch (Throwable ignored) {}
        }
        return null;
    }

    public static boolean typeText(String text) {
        return typeText(text, false, -1);
    }

    public static boolean typeText(String text, boolean pressEnter) {
        return typeText(text, pressEnter, -1);
    }

    public static boolean typeText(String text, boolean pressEnter, int targetIdx) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked() || text == null) return false;
        if (targetIdx > 0) {
            clickByIndex(targetIdx);
            try { Thread.sleep(240L); } catch (InterruptedException ignored) {}
        }
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return false;
        AccessibilityNodeInfo input = null;
        try {
            input = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (input == null || !input.isEditable()) {
                if (input != null && input != root) {
                    try { input.recycle(); } catch (Throwable ignored) {}
                }
                input = findEditableNode(root, 0);
            }
            if (input == null || input.isPassword()) {
                return false;
            }
            input.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            input.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            boolean onMain = Looper.myLooper() == Looper.getMainLooper();
            int len = text.length();
            int step = len <= 24 ? 3 : Math.max(5, len / 8);
            if (!onMain) {
                for (int end = step; end < len; end += step) {
                    Bundle b = new Bundle();
                    b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text.substring(0, end));
                    input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
                    try { Thread.sleep(32L); } catch (InterruptedException ignored) {}
                }
            }
            Bundle finalArgs = new Bundle();
            finalArgs.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean ok = input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, finalArgs);

            if (!ok) {
                final ClipData clip = ClipData.newPlainText("termon_paste", text);
                if (Build.VERSION.SDK_INT >= 33) {
                    PersistableBundle clipExtras = new PersistableBundle();
                    clipExtras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                    clip.getDescription().setExtras(clipExtras);
                }
                if (onMain) {
                    try {
                        ClipboardManager cm = (ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(clip);
                    } catch (Throwable ignored) {}
                } else {
                    final CountDownLatch clipLatch = new CountDownLatch(1);
                    mainHandler.post(() -> {
                        try {
                            ClipboardManager cm = (ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(clip);
                        } catch (Throwable ignored) {}
                        clipLatch.countDown();
                    });
                    try { clipLatch.await(800L, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
                }
                Bundle sel = new Bundle();
                sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 10000);
                input.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel);
                ok = input.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                clearClipboardSafe(svc, onMain);
            }

            if (ok && pressEnter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (!onMain) {
                    try { Thread.sleep(160L); } catch (InterruptedException ignored) {}
                }
                input.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            }
            return ok;
        } finally {
            if (input != null && input != root) {
                try { input.recycle(); } catch (Throwable ignored) {}
            }
            try { root.recycle(); } catch (Throwable ignored) {}
        }
    }

    private static void clearClipboardSafe(final TermonAccessibilityService svc, boolean onMain) {
        Runnable clearTask = () -> {
            try {
                ClipboardManager cm = (ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        cm.clearPrimaryClip();
                    } else {
                        cm.setPrimaryClip(ClipData.newPlainText("", ""));
                    }
                }
            } catch (Throwable ignored) {}
        };
        if (onMain) {
            clearTask.run();
        } else {
            final CountDownLatch clearLatch = new CountDownLatch(1);
            mainHandler.post(() -> {
                clearTask.run();
                clearLatch.countDown();
            });
            try { clearLatch.await(800L, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        }
    }

    private static AccessibilityNodeInfo findEditableNode(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 20) return null;
        if (node.isPassword()) return null;
        if (node.isVisibleToUser() && node.isEditable()) return node;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findEditableNode(child, depth + 1);
            if (found != null) {
                if (found != child) { try { child.recycle(); } catch (Throwable ignored) {} }
                return found;
            }
            try { child.recycle(); } catch (Throwable ignored) {}
        }
        return null;
    }

    public static boolean tapNormalized(float nx, float ny, long durationMs) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked()) return false;
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        float px = (nx >= 0f && nx <= 1000f) ? (nx * dm.widthPixels / 1000f) : nx;
        float py = (ny >= 0f && ny <= 1000f) ? (ny * dm.heightPixels / 1000f) : ny;
        px = Math.max(2f, Math.min(dm.widthPixels - 2f, px));
        py = Math.max(2f, Math.min(dm.heightPixels - 2f, py));
        return tapAt(px, py, durationMs);
    }

    public static boolean doubleTapNormalized(float nx, float ny) {
        boolean first = tapNormalized(nx, ny, 50L);
        if (!first) return false;
        try { Thread.sleep(85L); } catch (InterruptedException ignored) {}
        return tapNormalized(nx, ny, 50L);
    }

    public static boolean tapAt(float x, float y, long durationMs) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked() || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path p = new Path();
        p.moveTo(Math.max(0f, x), Math.max(0f, y));
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(p, 0L, Math.max(45L, durationMs));
        return dispatchSync(svc, new GestureDescription.Builder().addStroke(stroke).build());
    }

    public static boolean scrollNative(String dir) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked()) return false;
        String d = dir != null ? dir.trim().toLowerCase(Locale.ROOT) : "up";
        if ("left".equals(d) || "right".equals(d)) {
            return swipeDirection(d);
        }
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root != null) {
            AccessibilityNodeInfo best = findLargestScrollable(root, 0);
            if (best != null) {
                int action = "down".equals(d)
                    ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                boolean ok = best.performAction(action);
                if (best != root) { try { best.recycle(); } catch (Throwable ignored) {} }
                try { root.recycle(); } catch (Throwable ignored) {}
                if (ok) return true;
            } else {
                try { root.recycle(); } catch (Throwable ignored) {}
            }
        }
        return swipeDirection(d);
    }

    private static AccessibilityNodeInfo findLargestScrollable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 18) return null;
        AccessibilityNodeInfo best = null;
        long bestArea = 0L;
        if (node.isVisibleToUser() && node.isScrollable()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            long area = (long) Math.max(0, r.width()) * Math.max(0, r.height());
            if (area > bestArea) {
                best = node;
                bestArea = area;
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo cand = findLargestScrollable(child, depth + 1);
            if (cand != null) {
                Rect r = new Rect();
                cand.getBoundsInScreen(r);
                long area = (long) Math.max(0, r.width()) * Math.max(0, r.height());
                if (area > bestArea) {
                    if (best != null && best != node) { try { best.recycle(); } catch (Throwable ignored) {} }
                    best = cand;
                    bestArea = area;
                } else if (cand != child) {
                    try { cand.recycle(); } catch (Throwable ignored) {}
                }
            }
            if (child != best) { try { child.recycle(); } catch (Throwable ignored) {} }
        }
        return best;
    }

    public static boolean swipe(float x1, float y1, float x2, float y2, long durationMs) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked() || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        if (x1 <= 1000f && y1 <= 1000f && x2 <= 1000f && y2 <= 1000f && (dm.widthPixels > 1000 || dm.heightPixels > 1000)) {
            x1 = x1 * dm.widthPixels / 1000f;
            y1 = y1 * dm.heightPixels / 1000f;
            x2 = x2 * dm.widthPixels / 1000f;
            y2 = y2 * dm.heightPixels / 1000f;
        }
        x1 = Math.max(0f, x1);
        y1 = Math.max(0f, y1);
        x2 = Math.max(0f, x2);
        y2 = Math.max(0f, y2);
        Path p = new Path();
        p.moveTo(x1, y1);
        float midX = Math.max(0f, (x1 + x2) * 0.5f + ((y2 - y1) * 0.04f));
        float midY = Math.max(0f, (y1 + y2) * 0.5f + ((x1 - x2) * 0.04f));
        p.quadTo(midX, midY, x2, y2);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(p, 0L, Math.max(180L, durationMs));
        return dispatchSync(svc, new GestureDescription.Builder().addStroke(stroke).build());
    }

    public static boolean swipeDirection(String dir) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked()) return false;
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        float w = dm.widthPixels;
        float h = dm.heightPixels;
        String d = dir != null ? dir.trim().toLowerCase(Locale.ROOT) : "up";
        if ("down".equals(d)) return swipeRaw(svc, w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f, 380L);
        if ("left".equals(d)) return swipeRaw(svc, w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f, 320L);
        if ("right".equals(d)) return swipeRaw(svc, w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f, 320L);
        return swipeRaw(svc, w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f, 380L);
    }

    private static boolean swipeRaw(TermonAccessibilityService svc, float x1, float y1, float x2, float y2, long durationMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        x1 = Math.max(0f, x1);
        y1 = Math.max(0f, y1);
        x2 = Math.max(0f, x2);
        y2 = Math.max(0f, y2);
        Path p = new Path();
        p.moveTo(x1, y1);
        float dx = x2 - x1;
        float dy = y2 - y1;
        float c1x = Math.max(0f, x1 + dx * 0.28f + dy * 0.025f);
        float c1y = Math.max(0f, y1 + dy * 0.28f - dx * 0.025f);
        float c2x = Math.max(0f, x1 + dx * 0.74f - dy * 0.015f);
        float c2y = Math.max(0f, y1 + dy * 0.74f + dx * 0.015f);
        p.cubicTo(c1x, c1y, c2x, c2y, x2, y2);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(p, 0L, Math.max(220L, durationMs));
        return dispatchSync(svc, new GestureDescription.Builder().addStroke(stroke).build());
    }

    public static boolean dragNormalized(float nx1, float ny1, float nx2, float ny2, long durationMs) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked() || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        float x1 = (nx1 >= 0f && nx1 <= 1000f) ? (nx1 * dm.widthPixels / 1000f) : nx1;
        float y1 = (ny1 >= 0f && ny1 <= 1000f) ? (ny1 * dm.heightPixels / 1000f) : ny1;
        float x2 = (nx2 >= 0f && nx2 <= 1000f) ? (nx2 * dm.widthPixels / 1000f) : nx2;
        float y2 = (ny2 >= 0f && ny2 <= 1000f) ? (ny2 * dm.heightPixels / 1000f) : ny2;
        return swipeRaw(svc, x1, y1, x2, y2, Math.max(350L, Math.min(2000L, durationMs)));
    }

    public static boolean pasteFromClipboard() {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isActionBlocked()) return false;
        AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
        if (root == null) return false;
        AccessibilityNodeInfo input = null;
        try {
            input = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (input == null || !input.isEditable()) {
                if (input != null && input != root) {
                    try { input.recycle(); } catch (Throwable ignored) {}
                }
                input = findEditableNode(root, 0);
            }
            if (input == null || input.isPassword()) return false;
            input.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            input.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (Looper.myLooper() != Looper.getMainLooper()) {
                try { Thread.sleep(160L); } catch (InterruptedException ignored) {}
            }
            return input.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } finally {
            if (input != null && input != root) {
                try { input.recycle(); } catch (Throwable ignored) {}
            }
            try { root.recycle(); } catch (Throwable ignored) {}
        }
    }

    public static boolean isCaptchaVisibleOnScreen() {
        Set<String> lbls = getLastScreenLabels();
        for (String l : lbls) {
            String low = l.toLowerCase(Locale.ROOT);
            if (low.contains("captcha") || low.contains("recaptcha") || low.contains("bukan robot")
                || low.contains("not a robot") || low.contains("verify you are human")
                || low.contains("verifikasi keamanan") || low.contains("turnstile")) {
                return true;
            }
        }
        return false;
    }

    public static boolean pauseForHumanTakeover(String reason) {
        final TermonAccessibilityService svc = instanceRef.get();
        if (svc == null) return false;
        if (Looper.myLooper() == Looper.getMainLooper()) return false;
        final CountDownLatch latch = new CountDownLatch(1);
        CountDownLatch prev = humanTakeoverLatch.getAndSet(latch);
        if (prev != null) prev.countDown();
        final String msg = "Bantu: " + (reason != null && !reason.isEmpty() ? reason : "Verifikasi");
        mainHandler.post(() -> {
            svc.showOrUpdatePillInternal(msg);
            if (svc.pillResumeBtn != null) svc.pillResumeBtn.setVisibility(View.VISIBLE);
            try {
                Toast.makeText(svc.getApplicationContext(), msg + " — ketuk 'Lanjut' di atas setelah selesai", Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {}
        });
        boolean resumed = false;
        try {
            resumed = latch.await(90L, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        } finally {
            humanTakeoverLatch.compareAndSet(latch, null);
            mainHandler.post(() -> {
                if (svc.pillResumeBtn != null) svc.pillResumeBtn.setVisibility(View.GONE);
            });
        }
        return resumed;
    }

    private static final class CachedFrame {
        final String hash;
        final String b64;
        final long atMs;

        CachedFrame(String hash, String b64, long atMs) {
            this.hash = hash;
            this.b64 = b64;
            this.atMs = atMs;
        }
    }

    private static final java.util.concurrent.ExecutorService screenshotExec = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.atomic.AtomicBoolean captureBusy = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile CachedFrame cachedFrame = null;

    public static void clearScreenshotCache() {
        cachedFrame = null;
    }

    private static boolean hasVisiblePasswordNode(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 20) return false;
        if (node.isVisibleToUser() && node.isPassword()) return true;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            boolean found = hasVisiblePasswordNode(child, depth + 1);
            try { child.recycle(); } catch (Throwable ignored) {}
            if (found) return true;
        }
        return false;
    }

    public static String captureAnnotatedScreenshotBase64() {
        final TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        if (isScreenSensitive(svc)) return null;
        final String curHash = lastScreenHash != null ? lastScreenHash : "";
        long nowMs = System.currentTimeMillis();
        CachedFrame cf = cachedFrame;
        if (cf != null && !curHash.isEmpty() && curHash.equals(cf.hash) && cf.b64 != null && (nowMs - cf.atMs) < 4000L) {
            return cf.b64;
        }
        if (!captureBusy.compareAndSet(false, true)) {
            return cf != null ? cf.b64 : null;
        }
        final long myCapGen = captureGen.incrementAndGet();
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] result = {null};
        boolean submitted = false;
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExec, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult screenshotResult) {
                    HardwareBuffer hb = null;
                    Bitmap hwBmp = null;
                    Bitmap softBmp = null;
                    Bitmap scaled = null;
                    try {
                        hb = screenshotResult.getHardwareBuffer();
                        if (hb == null) return;
                        hwBmp = Bitmap.wrapHardwareBuffer(hb, screenshotResult.getColorSpace());
                        if (hwBmp != null) {
                            softBmp = hwBmp.copy(Bitmap.Config.RGB_565, true);
                            hwBmp.recycle();
                            hwBmp = null;
                            int origW = softBmp.getWidth();
                            int origH = softBmp.getHeight();
                            int targetW = Math.min(540, origW);
                            float scale = targetW / (float) Math.max(1, origW);
                            int targetH = Math.max(1, Math.round(origH * scale));
                            scaled = (targetW == origW && targetH == origH)
                                ? softBmp
                                : Bitmap.createScaledBitmap(softBmp, targetW, targetH, true);
                            if (scaled != softBmp) {
                                softBmp.recycle();
                            }
                            softBmp = null;

                            Canvas canvas = new Canvas(scaled);
                            Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                            boxPaint.setStyle(Paint.Style.STROKE);
                            boxPaint.setStrokeWidth(2f);
                            boxPaint.setColor(0xE6EF4444);

                            Paint badgeBg = new Paint(Paint.ANTI_ALIAS_FLAG);
                            badgeBg.setStyle(Paint.Style.FILL);
                            badgeBg.setColor(0xE6DC2626);

                            Paint txtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                            txtPaint.setColor(Color.WHITE);
                            txtPaint.setTextSize(15f);
                            txtPaint.setFakeBoldText(true);

                            List<NodeSnapshot> snaps = lastSnapshots;
                            if (snaps != null) {
                                for (int i = 0; i < snaps.size() && i < 32; i++) {
                                    NodeSnapshot s = snaps.get(i);
                                    if (s.bounds == null) continue;
                                    float l = s.bounds.left * scale;
                                    float t = s.bounds.top * scale;
                                    float r = s.bounds.right * scale;
                                    float b = s.bounds.bottom * scale;
                                    canvas.drawRect(l, t, r, b, boxPaint);
                                    String num = String.valueOf(i + 1);
                                    float tw = txtPaint.measureText(num) + 8f;
                                    float bh = 19f;
                                    RectF badge = new RectF(l, Math.max(0f, t - bh), l + tw, Math.max(bh, t));
                                    canvas.drawRoundRect(badge, 4f, 4f, badgeBg);
                                    canvas.drawText(num, badge.left + 4f, badge.bottom - 4f, txtPaint);
                                }
                            }

                            ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
                            scaled.compress(Bitmap.CompressFormat.JPEG, 62, baos);
                            result[0] = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                            if (result[0] != null && !curHash.isEmpty()) {
                                cachedFrame = new CachedFrame(curHash, result[0], System.currentTimeMillis());
                            }
                        }
                    } catch (OutOfMemoryError oom) {
                        System.gc();
                    } catch (Throwable ignored) {
                    } finally {
                        if (scaled != null && !scaled.isRecycled()) { try { scaled.recycle(); } catch (Throwable ignored) {} }
                        if (softBmp != null && softBmp != scaled && !softBmp.isRecycled()) { try { softBmp.recycle(); } catch (Throwable ignored) {} }
                        if (hwBmp != null && !hwBmp.isRecycled()) { try { hwBmp.recycle(); } catch (Throwable ignored) {} }
                        if (hb != null) {
                            try { hb.close(); } catch (Throwable ignored) {}
                        }
                        if (captureGen.get() == myCapGen) captureBusy.set(false);
                        latch.countDown();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    if (captureGen.get() == myCapGen) captureBusy.set(false);
                    latch.countDown();
                }
            });
            submitted = true;
            if (Looper.myLooper() != Looper.getMainLooper()) {
                if (!latch.await(3000L, TimeUnit.MILLISECONDS)) {
                    if (captureGen.compareAndSet(myCapGen, myCapGen + 1L)) {
                        captureBusy.set(false);
                    }
                }
            } else {
                mainHandler.postDelayed(() -> {
                    if (captureGen.compareAndSet(myCapGen, myCapGen + 1L)) {
                        captureBusy.set(false);
                    }
                }, 3500L);
            }
        } catch (OutOfMemoryError oom) {
            if (!submitted && captureGen.get() == myCapGen) captureBusy.set(false);
            System.gc();
        } catch (Throwable ignored) {
            if (!submitted && captureGen.get() == myCapGen) captureBusy.set(false);
        }
        return result[0];
    }

    private static boolean dispatchSync(TermonAccessibilityService svc, GestureDescription gd) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!gestureBusy.compareAndSet(false, true)) return false;
            final long myGestGen = gestureGen.incrementAndGet();
            try {
                boolean sent = svc.dispatchGesture(gd, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gestureDescription) {
                        if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                    }
                    @Override public void onCancelled(GestureDescription gestureDescription) {
                        if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                    }
                }, null);
                if (!sent) {
                    if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                } else {
                    mainHandler.postDelayed(() -> {
                        if (gestureGen.compareAndSet(myGestGen, myGestGen + 1L)) {
                            gestureBusy.set(false);
                        }
                    }, 3000L);
                }
                return sent;
            } catch (Throwable t) {
                if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                return false;
            }
        }
        if (!gestureBusy.compareAndSet(false, true)) {
            try { Thread.sleep(120L); } catch (InterruptedException ignored) {}
            if (!gestureBusy.compareAndSet(false, true)) return false;
        }
        final long myGestGen = gestureGen.incrementAndGet();
        boolean sent = false;
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = {false};
        try {
            sent = svc.dispatchGesture(gd, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gestureDescription) {
                    ok[0] = true;
                    if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                    latch.countDown();
                }
                @Override public void onCancelled(GestureDescription gestureDescription) {
                    ok[0] = false;
                    if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                    latch.countDown();
                }
            }, null);
            if (!sent) {
                if (gestureGen.get() == myGestGen) gestureBusy.set(false);
                return false;
            }
        } catch (Throwable t) {
            if (!sent && gestureGen.get() == myGestGen) gestureBusy.set(false);
            return false;
        }
        boolean completed = false;
        try { completed = latch.await(2500L, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        if (!completed && gestureGen.compareAndSet(myGestGen, myGestGen + 1L)) {
            gestureBusy.set(false);
        }
        return ok[0];
    }

    public static String readPageWithScroll(int maxScrolls) {
        TermonAccessibilityService svc = instanceRef.get();
        if (svc == null || isOnSelfApp()) return "Layanan Aksesibilitas belum aktif atau masih berada di aplikasi Termon.";
        if (isSensitiveSystemPackage(getActivePackage())) {
            return "Layar sistem sensitif diproteksi.";
        }
        int steps = Math.max(1, Math.min(5, maxScrolls));
        java.util.LinkedHashSet<String> lines = new java.util.LinkedHashSet<>();
        String pkg = "";
        for (int s = 0; s < steps; s++) {
            AccessibilityNodeInfo root = getActiveRootWithRetry(svc);
            if (root != null) {
                String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                if (isSensitiveSystemPackage(rootPkg)) {
                    try { root.recycle(); } catch (Throwable ignored) {}
                    return "Layar sistem sensitif diproteksi.";
                }
                if (pkg.isEmpty() && !rootPkg.isEmpty()) pkg = rootPkg;
                collectVisibleTextNodes(root, lines, 0);
                try { root.recycle(); } catch (Throwable ignored) {}
            }
            if (s < steps - 1) {
                boolean scrolled = scrollNative("up");
                if (!scrolled) swipeDirection("up");
                try { Thread.sleep(620L); } catch (InterruptedException ignored) {}
            }
        }
        if (lines.isEmpty()) return "Tidak ada teks terbaca di layar.";
        StringBuilder sb = new StringBuilder();
        sb.append("[Halaman ").append(pkg.isEmpty() ? "layar" : pkg).append(" · ").append(steps).append(" scroll]\n");
        int count = 0;
        for (String line : lines) {
            if (sb.length() + line.length() > 5200) {
                sb.append("\n...[teks dipotong]");
                break;
            }
            sb.append("- ").append(line).append('\n');
            count++;
            if (count >= 90) break;
        }
        return sb.toString().trim();
    }

    private static void collectVisibleTextNodes(AccessibilityNodeInfo node, java.util.LinkedHashSet<String> out, int depth) {
        if (node == null || depth > 18 || out.size() >= 120) return;
        if (node.isPassword()) return;
        if (node.isVisibleToUser()) {
            CharSequence t = node.getText();
            CharSequence d = node.getContentDescription();
            String s = (t != null && t.length() > 0) ? t.toString().trim() : (d != null ? d.toString().trim() : "");
            if (s.length() >= 3 && s.length() <= 360) {
                String norm = redactSensitiveUiText(s.replaceAll("\\s+", " "));
                if (!norm.matches("^[0-9:.,%\\s]+$")) out.add(norm);
            }
        }
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                collectVisibleTextNodes(ch, out, depth + 1);
                try { ch.recycle(); } catch (Throwable ignored) {}
            }
        }
    }
}
