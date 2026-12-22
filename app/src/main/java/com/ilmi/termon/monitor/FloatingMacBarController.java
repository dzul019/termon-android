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

final class FloatingMacBarController {
    private final FloatingMonitorService svc;

    FloatingMacBarController(FloatingMonitorService svc) {
        this.svc = svc;
    }

    void showMacWindowBar(String pkg, String appLabel, Rect bounds) {
        if(!svc.canDrawOverlayNow()) return;
        svc.winBarShownAtMs = System.currentTimeMillis();
        removeMacWindowBar();
        svc.activeFloatingPkg = pkg;
        svc.winBarMini = false;

        int barW = Math.max(svc.dp(220), bounds != null ? bounds.width() : svc.dp(260));
        int barH = svc.dp(36);

        svc.winBarView = new LinearLayout(svc);
        svc.winBarView.setOrientation(LinearLayout.HORIZONTAL);
        svc.winBarView.setGravity(Gravity.CENTER_VERTICAL);
        svc.winBarView.setPadding(svc.dp(11), 0, svc.dp(10), 0);
        svc.winBarView.setBackground(svc.roundedBox(0xF210151F, 0x33FFFFFF, 14f));

        View btnClose = buildTrafficDot(0xFFFF5F56);
        btnClose.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            final String target = svc.activeFloatingPkg;
            removeMacWindowBar();
            if(!target.isEmpty() && target.matches("^[a-zA-Z0-9._]+$") && (svc.isRooted || com.ilmi.termon.core.ShizukuBridge.isReady())) {
                svc.postBg(() -> {
                    if(svc.isRooted) SecurityToolkit.runRootCmd("am force-stop " + target + " 2>/dev/null; true");
                    else com.ilmi.termon.core.ShizukuBridge.exec("am force-stop " + target + " 2>/dev/null; true");
                });
            } else {
                try {
                    Intent home = new Intent(Intent.ACTION_MAIN);
                    home.addCategory(Intent.CATEGORY_HOME);
                    home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    svc.startActivity(home);
                } catch (Throwable ignored) {}
            }
        });

        View btnMin = buildTrafficDot(0xFFFFBD2E);
        btnMin.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            toggleMacBarCompact();
        });

        View btnMax = buildTrafficDot(0xFF27C93F);
        btnMax.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            final String target = svc.activeFloatingPkg;
            removeMacWindowBar();
            if(!target.isEmpty()) {
                AntiFpsDropEngine.launchFullscreenApp(svc, target);
            }
        });

        svc.winBarView.addView(btnClose);
        svc.winBarView.addView(btnMin);
        svc.winBarView.addView(btnMax);

        LinearLayout titleWrap = new LinearLayout(svc);
        titleWrap.setOrientation(LinearLayout.HORIZONTAL);
        titleWrap.setGravity(Gravity.CENTER);
        titleWrap.setTag("win_bar_title_wrap");
        LinearLayout.LayoutParams twlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        twlp.leftMargin = svc.dp(4);
        twlp.rightMargin = svc.dp(4);
        titleWrap.setLayoutParams(twlp);

        try {
            Drawable ic = svc.getPackageManager().getApplicationIcon(pkg);
            ImageView appIv = new ImageView(svc);
            appIv.setImageDrawable(ic);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(svc.dp(15), svc.dp(15));
            ilp.rightMargin = svc.dp(6);
            appIv.setLayoutParams(ilp);
            titleWrap.addView(appIv);
        } catch (Throwable ignored) {}

        TextView tvTitle = new TextView(svc);
        tvTitle.setText(appLabel);
        tvTitle.setTextColor(FloatingMonitorService.COL_TEXT_PRI);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setMaxLines(1);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleWrap.addView(tvTitle);
        svc.winBarView.addView(titleWrap);

        TextView grip = new TextView(svc);
        grip.setText("⠿");
        grip.setTextColor(0x8094A3B8);
        grip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        grip.setTag("win_bar_grip");
        svc.winBarView.addView(grip);

        svc.winBarParams = new WindowManager.LayoutParams(
            barW,
            barH,
            svc.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        svc.applyCutoutEdge(svc.winBarParams);
        int[] wbSafe = svc.getSafeOverlayInsets();
        android.util.DisplayMetrics wbDm = svc.getResources().getDisplayMetrics();
        int initMinX = Math.max(svc.dp(4), wbSafe[0] + svc.dp(4));
        int initMaxX = Math.max(initMinX, wbDm.widthPixels - wbSafe[2] - barW - svc.dp(4));
        int initMinY = Math.max(svc.dp(10), wbSafe[1] + svc.dp(4));
        int initMaxY = Math.max(initMinY, wbDm.heightPixels - wbSafe[3] - barH - svc.dp(4));
        svc.winBarParams.gravity = Gravity.TOP | Gravity.START;
        svc.winBarParams.x = Math.max(initMinX, Math.min(initMaxX, bounds != null ? bounds.left : svc.dp(28)));
        svc.winBarParams.y = Math.max(initMinY, Math.min(initMaxY, bounds != null ? (bounds.top - barH - svc.dp(6)) : svc.dp(42)));

        svc.winBarView.setOnTouchListener(new View.OnTouchListener() {
            private int ix, iy, minX, maxX, minY, maxY;
            private float tx, ty;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch(e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        int[] ins = svc.getSafeOverlayInsets();
                        android.util.DisplayMetrics dm = svc.getResources().getDisplayMetrics();
                        int curW = svc.winBarView != null && svc.winBarView.getWidth() > 0 ? svc.winBarView.getWidth() : barW;
                        int curH = svc.winBarView != null && svc.winBarView.getHeight() > 0 ? svc.winBarView.getHeight() : barH;
                        minX = Math.max(svc.dp(4), ins[0] + svc.dp(4));
                        maxX = Math.max(minX, dm.widthPixels - ins[2] - curW - svc.dp(4));
                        minY = Math.max(svc.dp(8), ins[1] + svc.dp(4));
                        maxY = Math.max(minY, dm.heightPixels - ins[3] - curH - svc.dp(4));
                        ix = svc.winBarParams.x;
                        iy = svc.winBarParams.y;
                        tx = e.getRawX();
                        ty = e.getRawY();
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE:
                        svc.winBarParams.x = Math.max(minX, Math.min(maxX, ix + Math.round(e.getRawX() - tx)));
                        svc.winBarParams.y = Math.max(minY, Math.min(maxY, iy + Math.round(e.getRawY() - ty)));
                        try { if(svc.winBarView != null && svc.winBarView.isAttachedToWindow()) svc.windowManager.updateViewLayout(svc.winBarView, svc.winBarParams); } catch (Throwable ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                }
                return false;
            }
        });

        try {
            svc.windowManager.addView(svc.winBarView, svc.winBarParams);
            svc.winBarView.setAlpha(0f);
            svc.winBarView.setScaleX(0.94f);
            svc.winBarView.setScaleY(0.94f);
            svc.winBarView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(FloatingMonitorService.MAC_SPRING).start();
        } catch (Throwable ignored) {
            svc.winBarView = null;
        }
    }

    View buildTrafficDot(int color) {
        FrameLayout hit = new FrameLayout(svc);
        hit.setLayoutParams(new LinearLayout.LayoutParams(svc.dp(32), svc.dp(32)));
        View dot = new View(svc);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(svc.dp(10.5f), svc.dp(10.5f));
        dlp.gravity = Gravity.CENTER;
        dot.setLayoutParams(dlp);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        dot.setBackground(bg);
        hit.addView(dot);
        svc.attachBounce(hit);
        return hit;
    }

    void toggleMacBarCompact() {
        if(svc.winBarView == null || svc.winBarParams == null) return;
        svc.winBarMini = !svc.winBarMini;
        View titleWrap = svc.winBarView.findViewWithTag("win_bar_title_wrap");
        View grip = svc.winBarView.findViewWithTag("win_bar_grip");
        if(titleWrap != null) titleWrap.setVisibility(svc.winBarMini ? View.GONE : View.VISIBLE);
        if(grip != null) grip.setVisibility(svc.winBarMini ? View.GONE : View.VISIBLE);
        svc.winBarParams.width = svc.winBarMini ? WindowManager.LayoutParams.WRAP_CONTENT : Math.max(svc.dp(210), AntiFpsDropEngine.computeFreeformBounds(svc).width());
        try { svc.windowManager.updateViewLayout(svc.winBarView, svc.winBarParams); } catch (Throwable ignored) {}
    }

    void removeGameLaunchBanner() {
        if(svc.gameLaunchBanner != null) svc.gameLaunchBanner.dismiss();
    }

    void showCyberGameLaunchBanner(final String pkg, final int cpuPctNow, final int ramPctNow) {
        if(svc.serviceDestroyed || svc.windowManager == null) return;
        if(svc.gameLaunchBanner == null) {
            svc.gameLaunchBanner = new GameLaunchBannerOverlay(svc, svc.windowManager, svc.handler);
        }
        svc.gameLaunchBanner.show(pkg, svc.activeModeSlot(), svc.isRooted, cpuPctNow, ramPctNow, svc.overlayType());
    }

    void removeMacWindowBar() {
        View wb = svc.winBarView;
        svc.winBarView = null;
        if(wb != null) {
            try { wb.animate().cancel(); } catch (Throwable ignored) {}
            try { if(svc.windowManager != null && wb.isAttachedToWindow()) svc.windowManager.removeView(wb); } catch (Throwable ignored) {}
        }
        svc.activeFloatingPkg = "";
        svc.winBarMini = false;
    }

}
