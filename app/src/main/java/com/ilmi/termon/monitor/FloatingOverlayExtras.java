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

final class FloatingOverlayExtras {
    private final FloatingMonitorService svc;

    FloatingOverlayExtras(FloatingMonitorService svc) {
        this.svc = svc;
    }

    void saveCrosshairPrefs() {
        svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit()
            .putInt("crosshair_mode", svc.crosshairMode)
            .putInt("crosshair_color", svc.crosshairColorIdx)
            .putInt("crosshair_size", svc.crosshairSizeIdx)
            .putInt("crosshair_off_x", svc.crosshairOffX)
            .putInt("crosshair_off_y", svc.crosshairOffY)
            .apply();
    }

    void applyCrosshairState() {
        saveCrosshairPrefs();
        if(svc.crosshairMode == 0) {
            removeCrosshairOverlay();
        } else {
            ensureCrosshairOverlay();
        }
        svc.syncWheelStates();
    }

    void ensureCrosshairOverlay() {
        if(svc.windowManager == null) return;
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(svc)) return;
        int col = FloatingMonitorService.CROSSHAIR_COLORS[Math.max(0, Math.min(FloatingMonitorService.CROSSHAIR_COLORS.length - 1, svc.crosshairColorIdx))];
        float sc = FloatingMonitorService.CROSSHAIR_SCALES[Math.max(0, Math.min(FloatingMonitorService.CROSSHAIR_SCALES.length - 1, svc.crosshairSizeIdx))];
        if(svc.crosshairOverlayView == null) {
            FloatingOverlayViews.CrosshairView cv = new FloatingOverlayViews.CrosshairView(svc);
            cv.configure(svc.crosshairMode, col, sc);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                svc.dp(48), svc.dp(48),
                svc.overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.CENTER;
            lp.x = svc.dp(svc.crosshairOffX);
            lp.y = svc.dp(svc.crosshairOffY);
            svc.applyCutoutEdge(lp);
            if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lp.setFitInsetsTypes(0);
            }
            if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lp.alpha = 0.78f;
            }
            try {
                svc.windowManager.addView(cv, lp);
                svc.crosshairOverlayView = cv;
                svc.crosshairLp = lp;
            } catch (Throwable ignored) {}
        } else if(svc.crosshairOverlayView instanceof FloatingOverlayViews.CrosshairView) {
            ((FloatingOverlayViews.CrosshairView) svc.crosshairOverlayView).configure(svc.crosshairMode, col, sc);
            if(svc.crosshairLp != null) {
                svc.crosshairLp.x = svc.dp(svc.crosshairOffX);
                svc.crosshairLp.y = svc.dp(svc.crosshairOffY);
                try { svc.windowManager.updateViewLayout(svc.crosshairOverlayView, svc.crosshairLp); } catch (Throwable ignored) {}
            }
        }
    }

    void removeCrosshairOverlay() {
        if(svc.crosshairOverlayView != null && svc.windowManager != null) {
            try { svc.windowManager.removeView(svc.crosshairOverlayView); } catch (Throwable ignored) {}
            svc.crosshairOverlayView = null;
            svc.crosshairLp = null;
        }
    }

    void openCrosshairPicker() {
        if(svc.sidebarScrimView == null) {
            svc.crosshairMode = (svc.crosshairMode + 1) % FloatingMonitorService.CROSSHAIR_STYLE_NAMES.length;
            applyCrosshairState();
            return;
        }
        if(svc.activeAudioPicker != null) {
            svc.dismissAudioPicker(true);
            return;
        }
        svc.setSidebarShellVisible(false);

        final FrameLayout scrim = (FrameLayout) svc.sidebarScrimView;
        final FloatingOverlayViews.ChamferedPopupContainer pop = new FloatingOverlayViews.ChamferedPopupContainer(svc);
        pop.setAccentColor(FloatingMonitorService.CROSSHAIR_COLORS[svc.crosshairColorIdx]);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setPadding(svc.dp(15), svc.dp(13), svc.dp(15), svc.dp(14));
        pop.setClickable(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(svc.dp(286), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        pop.setLayoutParams(lp);

        LinearLayout hdr = new LinearLayout(svc);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = svc.dp(10);
        hdr.setLayoutParams(hlp);

        TextView title = new TextView(svc);
        title.setText("Crosshair Pro");
        title.setTextColor(0xFFF4F7FB);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hdr.addView(title);

        FrameLayout btnClose = new FrameLayout(svc);
        btnClose.setBackground(svc.roundedBox(0x18FFFFFF, 0x30FFFFFF, 8f));
        btnClose.setLayoutParams(new LinearLayout.LayoutParams(svc.dp(28), svc.dp(28)));
        ImageView xIc = new ImageView(svc);
        xIc.setImageResource(R.drawable.ic_close_small);
        xIc.setColorFilter(0xFFD8E4F0);
        FrameLayout.LayoutParams xilp = new FrameLayout.LayoutParams(svc.dp(14), svc.dp(14));
        xilp.gravity = Gravity.CENTER;
        xIc.setLayoutParams(xilp);
        btnClose.addView(xIc);
        svc.attachBounce(btnClose);
        btnClose.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            svc.dismissAudioPicker(true);
        });
        hdr.addView(btnClose);
        pop.addView(hdr);

        final TextView[] styleBtns = new TextView[FloatingMonitorService.CROSSHAIR_STYLE_NAMES.length];
        LinearLayout styleRow1 = new LinearLayout(svc);
        styleRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srlp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp1.bottomMargin = svc.dp(6);
        styleRow1.setLayoutParams(srlp1);
        LinearLayout styleRow2 = new LinearLayout(svc);
        styleRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srlp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp2.bottomMargin = svc.dp(10);
        styleRow2.setLayoutParams(srlp2);

        final Runnable[] refreshUiRef = new Runnable[1];
        for(int i = 0; i < FloatingMonitorService.CROSSHAIR_STYLE_NAMES.length; i++) {
            final int idx = i;
            TextView b = new TextView(svc);
            b.setText(i == 0 ? Lang.t(svc, "Off", "Mati") : FloatingMonitorService.CROSSHAIR_STYLE_NAMES[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(svc.dp(4), svc.dp(8), svc.dp(4), svc.dp(8));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if(i % 3 != 2) blp.rightMargin = svc.dp(6);
            b.setLayoutParams(blp);
            svc.attachBounce(b);
            b.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                svc.crosshairMode = idx;
                applyCrosshairState();
                if(refreshUiRef[0] != null) refreshUiRef[0].run();
            });
            styleBtns[i] = b;
            if(i < 3) styleRow1.addView(b); else styleRow2.addView(b);
        }
        pop.addView(styleRow1);
        pop.addView(styleRow2);

        LinearLayout colorRow = new LinearLayout(svc);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crlp.bottomMargin = svc.dp(10);
        colorRow.setLayoutParams(crlp);
        final View[] colorDots = new View[FloatingMonitorService.CROSSHAIR_COLORS.length];
        for(int i = 0; i < FloatingMonitorService.CROSSHAIR_COLORS.length; i++) {
            final int ci = i;
            FrameLayout wrap = new FrameLayout(svc);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, svc.dp(32), 1f);
            wrap.setLayoutParams(wlp);
            View dot = new View(svc);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(svc.dp(24), svc.dp(24));
            dlp.gravity = Gravity.CENTER;
            dot.setLayoutParams(dlp);
            wrap.addView(dot);
            svc.attachBounce(wrap);
            wrap.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                svc.crosshairColorIdx = ci;
                if(svc.crosshairMode == 0) svc.crosshairMode = 1;
                pop.setAccentColor(FloatingMonitorService.CROSSHAIR_COLORS[ci]);
                applyCrosshairState();
                if(refreshUiRef[0] != null) refreshUiRef[0].run();
            });
            colorDots[i] = dot;
            colorRow.addView(wrap);
        }
        pop.addView(colorRow);

        String[] sizeLabels = {Lang.t(svc, "Small", "Kecil"), Lang.t(svc, "Medium", "Sedang"), Lang.t(svc, "Large", "Besar")};
        final TextView[] sizeBtns = new TextView[3];
        LinearLayout sizeRow = new LinearLayout(svc);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams szlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        szlp.bottomMargin = svc.dp(10);
        sizeRow.setLayoutParams(szlp);
        for(int i = 0; i < 3; i++) {
            final int si = i;
            TextView b = new TextView(svc);
            b.setText(sizeLabels[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(svc.dp(4), svc.dp(7), svc.dp(4), svc.dp(7));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if(i < 2) blp.rightMargin = svc.dp(6);
            b.setLayoutParams(blp);
            svc.attachBounce(b);
            b.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                svc.crosshairSizeIdx = si;
                if(svc.crosshairMode == 0) svc.crosshairMode = 1;
                applyCrosshairState();
                if(refreshUiRef[0] != null) refreshUiRef[0].run();
            });
            sizeBtns[i] = b;
            sizeRow.addView(b);
        }
        pop.addView(sizeRow);

        LinearLayout calRow = new LinearLayout(svc);
        calRow.setOrientation(LinearLayout.HORIZONTAL);
        calRow.setGravity(Gravity.CENTER_VERTICAL);
        String[] calLabels = {"←", "↑", "↓", "→", "0,0"};
        int[][] calDelta = {{-1, 0}, {0, -1}, {0, 1}, {1, 0}, {0, 0}};
        for(int i = 0; i < calLabels.length; i++) {
            final int idx = i;
            TextView b = new TextView(svc);
            b.setText(calLabels[i]);
            b.setTextColor(0xFFD8E4F0);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(svc.dp(2), svc.dp(7), svc.dp(2), svc.dp(7));
            b.setBackground(svc.roundedBox(0x16FFFFFF, 0x30FFFFFF, 7f));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if(i < calLabels.length - 1) blp.rightMargin = svc.dp(5);
            b.setLayoutParams(blp);
            svc.attachBounce(b);
            b.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if(idx == 4) {
                    svc.crosshairOffX = 0;
                    svc.crosshairOffY = 0;
                } else {
                    svc.crosshairOffX = Math.max(-20, Math.min(20, svc.crosshairOffX + calDelta[idx][0]));
                    svc.crosshairOffY = Math.max(-20, Math.min(20, svc.crosshairOffY + calDelta[idx][1]));
                }
                if(svc.crosshairMode == 0) svc.crosshairMode = 1;
                applyCrosshairState();
            });
            calRow.addView(b);
        }
        pop.addView(calRow);

        refreshUiRef[0] = () -> {
            int ac = FloatingMonitorService.CROSSHAIR_COLORS[svc.crosshairColorIdx];
            for(int i = 0; i < styleBtns.length; i++) {
                boolean sel = (i == svc.crosshairMode);
                styleBtns[i].setBackground(svc.roundedBox(sel ? (0x28000000 | (ac & 0x00FFFFFF)) : 0x14FFFFFF, sel ? ac : 0x26FFFFFF, 8f));
                styleBtns[i].setTextColor(sel ? ac : 0xFFC8D4E3);
            }
            for(int i = 0; i < colorDots.length; i++) {
                boolean sel = (i == svc.crosshairColorIdx);
                colorDots[i].setBackground(svc.roundedBox(FloatingMonitorService.CROSSHAIR_COLORS[i], sel ? 0xFFFFFFFF : 0x44000000, 12f));
                colorDots[i].setScaleX(sel ? 1.16f : 0.92f);
                colorDots[i].setScaleY(sel ? 1.16f : 0.92f);
            }
            for(int i = 0; i < sizeBtns.length; i++) {
                boolean sel = (i == svc.crosshairSizeIdx);
                sizeBtns[i].setBackground(svc.roundedBox(sel ? 0x2800E5FF : 0x14FFFFFF, sel ? 0xFF00E5FF : 0x26FFFFFF, 8f));
                sizeBtns[i].setTextColor(sel ? 0xFF00E5FF : 0xFFC8D4E3);
            }
        };
        refreshUiRef[0].run();

        scrim.addView(pop);
        svc.activeAudioPicker = pop;
        pop.setAlpha(0f);
        pop.setScaleX(0.92f);
        pop.setScaleY(0.92f);
        pop.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150L).start();
    }

    void releaseAudioEq() {
        android.media.audiofx.Equalizer eq = svc.gameEqualizer;
        svc.gameEqualizer = null;
        if(eq != null) {
            try { eq.setEnabled(false); } catch (Throwable ignored) {}
            try { eq.release(); } catch (Throwable ignored) {}
        }
        android.media.audiofx.LoudnessEnhancer le = svc.gameLoudness;
        svc.gameLoudness = null;
        if(le != null) {
            try { le.setEnabled(false); } catch (Throwable ignored) {}
            try { le.release(); } catch (Throwable ignored) {}
        }
    }

    void applyAudioEqMode(int mode) {
        svc.audioEqMode = Math.max(0, Math.min(FloatingMonitorService.AUDIO_EQ_NAMES.length - 1, mode));
        svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit().putInt("audio_eq_mode", svc.audioEqMode).apply();
        releaseAudioEq();
        if(svc.audioEqMode == 0) {
            svc.syncWheelStates();
            return;
        }
        boolean applied = false;
        try {
            svc.gameEqualizer = new android.media.audiofx.Equalizer(0, 0);
            short bands = svc.gameEqualizer.getNumberOfBands();
            short[] range = svc.gameEqualizer.getBandLevelRange();
            if(bands <= 0 || range == null || range.length < 2) {
                throw new IllegalStateException("eq_unsupported");
            }
            short minLv = range[0];
            short maxLv = range[1];
            for(short b = 0; b < bands; b++) {
                int freqHz = svc.gameEqualizer.getCenterFreq(b) / 1000;
                int target = 0;
                if(svc.audioEqMode == 1) {
                    if(freqHz < 250) target = (int) (minLv * 0.28f);
                    else if(freqHz >= 1500 && freqHz <= 9000) target = (int) (maxLv * 0.72f);
                    else if(freqHz > 9000) target = (int) (maxLv * 0.45f);
                } else if(svc.audioEqMode == 2) {
                    if(freqHz <= 250) target = (int) (maxLv * 0.75f);
                    else if(freqHz <= 600) target = (int) (maxLv * 0.35f);
                } else if(svc.audioEqMode == 3) {
                    if(freqHz < 200) target = (int) (minLv * 0.20f);
                    else if(freqHz >= 800 && freqHz <= 4200) target = (int) (maxLv * 0.68f);
                }
                short clamped = (short) Math.max(minLv, Math.min(maxLv, target));
                svc.gameEqualizer.setBandLevel(b, clamped);
            }
            svc.gameEqualizer.setEnabled(true);
            applied = true;
        } catch (Throwable ignored) {
            releaseAudioEq();
        }
        if(svc.audioEqMode == 1) {
            try {
                svc.gameLoudness = new android.media.audiofx.LoudnessEnhancer(0);
                svc.gameLoudness.setTargetGain(320);
                svc.gameLoudness.setEnabled(true);
                applied = true;
            } catch (Throwable ignored) {
                try {
                    if(svc.gameLoudness != null) {
                        svc.gameLoudness.release();
                        svc.gameLoudness = null;
                    }
                } catch (Throwable ignored2) {}
            }
        }
        if(!applied) {
            svc.audioEqMode = 0;
            svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit().putInt("audio_eq_mode", 0).apply();
            android.widget.Toast.makeText(svc, Lang.t(svc, "Global Audio Equalizer is not supported on this ROM", "Audio Equalizer global tidak didukung ROM ini"), android.widget.Toast.LENGTH_SHORT).show();
        }
        svc.syncWheelStates();
    }

    void openAudioEqPicker() {
        if(svc.sidebarScrimView == null) return;
        svc.dismissAudioPicker(false);
        final FrameLayout scrim = (FrameLayout) svc.sidebarScrimView;
        svc.setSidebarShellVisible(false);

        final FloatingOverlayViews.ChamferedPopupContainer pop = new FloatingOverlayViews.ChamferedPopupContainer(svc);
        pop.setAccentColor(svc.currentAccentColor);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setPadding(svc.dp(16), svc.dp(14), svc.dp(16), svc.dp(14));
        pop.setClickable(true);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(svc.dp(264), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        pop.setLayoutParams(plp);

        TextView title = new TextView(svc);
        title.setText("Audio EQ · Footstep");
        title.setTextColor(0xFFF8FAFC);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        pop.addView(title);

        TextView sub = new TextView(svc);
        sub.setText(Lang.t(svc, "Enhance footsteps, gunshots, or team voice clarity", "Perjelas suara langkah kaki, tembakan, atau komunikasi tim"));
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = svc.dp(2);
        slp.bottomMargin = svc.dp(10);
        sub.setLayoutParams(slp);
        pop.addView(sub);

        final String[][] items = {
            {Lang.t(svc, "Normal (Off)", "Normal (Mati)"), Lang.t(svc, "Original audio without boost", "Audio asli tanpa boost")},
            {"Footstep FPS", Lang.t(svc, "Boost 2-8 kHz for footsteps & gunshots", "Naikkan 2-8 kHz untuk langkah & tembakan")},
            {"Bass Boost", Lang.t(svc, "Fuller explosions & punchy effects", "Suara ledakan & efek lebih tebal")},
            {Lang.t(svc, "Vocal & Team", "Vokal & Tim"), Lang.t(svc, "Clearer mic & team voice chat", "Suara mic & obrolan tim lebih jernih")}
        };
        for(int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean sel = svc.audioEqMode == idx;
            LinearLayout row = new LinearLayout(svc);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(svc.dp(12), svc.dp(9), svc.dp(12), svc.dp(9));
            row.setBackground(svc.roundedBox(sel ? svc.withAlpha(svc.currentAccentColor, 46) : 0x16FFFFFF, sel ? svc.currentAccentColor : 0x30FFFFFF, 9f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = svc.dp(7);
            row.setLayoutParams(rlp);

            TextView t1 = new TextView(svc);
            t1.setText(items[i][0]);
            t1.setTextColor(sel ? svc.currentAccentColor : 0xFFF1F5F9);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(t1);

            TextView t2 = new TextView(svc);
            t2.setText(items[i][1]);
            t2.setTextColor(0xFF94A3B8);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            row.addView(t2);

            svc.attachBounce(row);
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                applyAudioEqMode(idx);
                svc.dismissAudioPicker(true);
            });
            pop.addView(row);
        }

        scrim.addView(pop);
        svc.activeAudioPicker = pop;
        pop.setAlpha(0f);
        pop.setScaleX(0.92f);
        pop.setScaleY(0.92f);
        pop.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L).setInterpolator(FloatingMonitorService.MAC_SPRING).start();
    }

    void applyVisualFilterMode(int mode) {
        svc.visualFilterMode = Math.max(0, Math.min(FloatingMonitorService.VISUAL_FILTER_COLORS.length - 1, mode));
        svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit().putInt("visual_filter_mode", svc.visualFilterMode).apply();
        if(svc.visualFilterMode == 0) {
            removeVisualFilterOverlay();
        } else if(!ensureVisualFilterOverlay()) {
            svc.visualFilterMode = 0;
            svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit().putInt("visual_filter_mode", 0).apply();
        }
        svc.syncWheelStates();
    }

    boolean ensureVisualFilterOverlay() {
        if(svc.windowManager == null) return false;
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(svc)) return false;
        int col = FloatingMonitorService.VISUAL_FILTER_COLORS[Math.max(0, Math.min(FloatingMonitorService.VISUAL_FILTER_COLORS.length - 1, svc.visualFilterMode))];
        if(svc.visualFilterView == null) {
            View v = new View(svc);
            v.setBackgroundColor(col);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                svc.overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            );
            svc.applyCutoutEdge(lp);
            if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lp.setFitInsetsTypes(0);
            }
            if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lp.alpha = 0.78f;
            }
            try {
                svc.windowManager.addView(v, lp);
                svc.visualFilterView = v;
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        } else {
            svc.visualFilterView.setBackgroundColor(col);
            return true;
        }
    }

    void removeVisualFilterOverlay() {
        if(svc.visualFilterView != null) {
            try { svc.windowManager.removeView(svc.visualFilterView); } catch (Throwable ignored) {}
            svc.visualFilterView = null;
        }
    }

    void openVisualFilterPicker() {
        if(svc.sidebarScrimView == null) return;
        svc.dismissAudioPicker(false);
        final FrameLayout scrim = (FrameLayout) svc.sidebarScrimView;
        svc.setSidebarShellVisible(false);

        final FloatingOverlayViews.ChamferedPopupContainer pop = new FloatingOverlayViews.ChamferedPopupContainer(svc);
        pop.setAccentColor(svc.currentAccentColor);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setPadding(svc.dp(16), svc.dp(14), svc.dp(16), svc.dp(14));
        pop.setClickable(true);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(svc.dp(264), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        pop.setLayoutParams(plp);

        TextView title = new TextView(svc);
        title.setText(Lang.t(svc, "Screen Filter", "Filter Layar"));
        title.setTextColor(0xFFF8FAFC);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        pop.addView(title);

        TextView sub = new TextView(svc);
        sub.setText(Lang.t(svc, "Reduce screen glare without color washout", "Kurangi silau layar tanpa kabut warna"));
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = svc.dp(2);
        slp.bottomMargin = svc.dp(10);
        sub.setLayoutParams(slp);
        pop.addView(sub);

        final String[][] items = {
            {Lang.t(svc, "Off", "Mati"), Lang.t(svc, "Default screen without overlay", "Tampilan layar bawaan tanpa lapisan")},
            {Lang.t(svc, "Subtle Warm", "Hangat Tipis"), Lang.t(svc, "Softly reduce blue light for long sessions", "Redam cahaya biru secara halus saat main lama")},
            {Lang.t(svc, "Light Dim", "Redup Ringan"), Lang.t(svc, "Lower screen glare by 15% in dim rooms", "Turunkan silau layar 15% di ruang redup")},
            {Lang.t(svc, "Night Dim", "Redup Malam"), Lang.t(svc, "Extra dimming for dark rooms", "Peredup ekstra untuk main di ruangan gelap")}
        };
        for(int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean sel = svc.visualFilterMode == idx;
            LinearLayout row = new LinearLayout(svc);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(svc.dp(12), svc.dp(8), svc.dp(12), svc.dp(8));
            row.setBackground(svc.roundedBox(sel ? svc.withAlpha(svc.currentAccentColor, 46) : 0x16FFFFFF, sel ? svc.currentAccentColor : 0x30FFFFFF, 9f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = svc.dp(6);
            row.setLayoutParams(rlp);

            TextView t1 = new TextView(svc);
            t1.setText(items[i][0]);
            t1.setTextColor(sel ? svc.currentAccentColor : 0xFFF1F5F9);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(t1);

            TextView t2 = new TextView(svc);
            t2.setText(items[i][1]);
            t2.setTextColor(0xFF94A3B8);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            row.addView(t2);

            svc.attachBounce(row);
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                applyVisualFilterMode(idx);
                svc.dismissAudioPicker(true);
            });
            pop.addView(row);
        }

        scrim.addView(pop);
        svc.activeAudioPicker = pop;
        pop.setAlpha(0f);
        pop.setScaleX(0.92f);
        pop.setScaleY(0.92f);
        pop.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L).setInterpolator(FloatingMonitorService.MAC_SPRING).start();
    }

    void togglePingOverlay() {
        if(svc.pingActive) {
            stopPingOverlay();
        } else {
            startPingOverlay();
        }
    }

    void startSidebarPing() {
        final int myGen = ++svc.pingGen;
        svc.pingActive = true;
        if(svc.pingWorkerThread != null) {
            svc.pingWorkerThread.interrupt();
        }
        svc.pingWorkerThread = new Thread(() -> {
            while(svc.pingActive && svc.sidebarOpen && !svc.serviceDestroyed && myGen == svc.pingGen) {
                int ms = probeTcpLatencyMs("1.1.1.1", 443, 1200);
                if(ms < 0 && svc.pingActive && svc.sidebarOpen && myGen == svc.pingGen) ms = probeTcpLatencyMs("8.8.8.8", 53, 1200);
                if(!svc.pingActive || !svc.sidebarOpen || svc.serviceDestroyed || myGen != svc.pingGen) break;
                svc.lastPingMs = ms;
                final int showMs = ms;
                svc.handler.post(() -> {
                    if(svc.sidebarOpen && myGen == svc.pingGen) updateSidebarPingUi(showMs);
                });
                try { Thread.sleep(2500L); } catch (InterruptedException e) { break; }
            }
        }, "termon-sb-ping");
        svc.pingWorkerThread.setDaemon(true);
        svc.pingWorkerThread.start();
    }

    void updateSidebarPingUi(int ms) {
        if(svc.sbPingPill == null) return;
        if(ms < 0) {
            svc.sbPingPill.setText("--ms");
            svc.sbPingPill.setTextColor(FloatingMonitorService.COL_TEXT_DIM);
        } else {
            svc.sbPingPill.setText(ms + "ms");
            if(ms < 60) svc.sbPingPill.setTextColor(0xFF22C55E);
            else if(ms < 120) svc.sbPingPill.setTextColor(FloatingMonitorService.COL_WARN_AMBER);
            else svc.sbPingPill.setTextColor(0xFFEF4444);
        }
    }

    void startPingOverlay() {
        startSidebarPing();
    }

    int probeTcpLatencyMs(String host, int port, int timeoutMs) {
        long t0 = SystemClock.elapsedRealtime();
        java.net.Socket s = null;
        try {
            s = new java.net.Socket();
            svc.activePingSocket = s;
            s.connect(new java.net.InetSocketAddress(host, port), timeoutMs);
            return(int) Math.max(1L, SystemClock.elapsedRealtime() - t0);
        } catch (Throwable ignored) {
            return -1;
        } finally {
            if(svc.activePingSocket == s) svc.activePingSocket = null;
            if(s != null) {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }
    }

    void updatePingOverlayUi(int ms) {
        if(svc.tvPingOverlayText == null) return;
        if(ms < 0) {
            svc.tvPingOverlayText.setText("PING --");
            svc.tvPingOverlayText.setTextColor(0xFFEF4444);
        } else {
            svc.tvPingOverlayText.setText(ms + " ms");
            if(ms < 60) svc.tvPingOverlayText.setTextColor(0xFF22C55E);
            else if(ms < 120) svc.tvPingOverlayText.setTextColor(0xFFF59E0B);
            else svc.tvPingOverlayText.setTextColor(0xFFEF4444);
        }
        if(svc.sidebarOpen) svc.syncWheelStates();
    }

    void stopPingOverlay() {
        svc.pingGen++;
        svc.pingActive = false;
        svc.lastPingMs = -1;
        java.net.Socket s = svc.activePingSocket;
        svc.activePingSocket = null;
        if(s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
        if(svc.pingWorkerThread != null) {
            svc.pingWorkerThread.interrupt();
            svc.pingWorkerThread = null;
        }
        if(svc.pingOverlayView != null) {
            try { svc.windowManager.removeView(svc.pingOverlayView); } catch (Throwable ignored) {}
            svc.pingOverlayView = null;
            svc.tvPingOverlayText = null;
        }
        svc.syncWheelStates();
    }

    @SuppressLint("ClickableViewAccessibility")
    boolean ensurePingOverlay() {
        if(svc.pingOverlayView != null) return true;
        if(!svc.canDrawOverlayNow()) return false;
        LinearLayout pill = new LinearLayout(svc);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(svc.dp(10), svc.dp(5), svc.dp(10), svc.dp(5));
        pill.setBackground(svc.roundedBox(0xD80D1219, 0x5594A3B8, 14f));

        TextView tv = new TextView(svc);
        tv.setText("... ms");
        tv.setTextColor(0xFF94A3B8);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setFontFeatureSettings("tnum");
        pill.addView(tv);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            svc.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = svc.dp(18);
        lp.y = svc.dp(38);
        svc.applyCutoutEdge(lp);
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.setFitInsetsTypes(0);
        }

        final int[] startPos = new int[2];
        final float[] startTouch = new float[2];
        pill.setOnTouchListener((v, ev) -> {
            if(ev.getAction() == MotionEvent.ACTION_DOWN) {
                startPos[0] = lp.x;
                startPos[1] = lp.y;
                startTouch[0] = ev.getRawX();
                startTouch[1] = ev.getRawY();
                return true;
            } else if(ev.getAction() == MotionEvent.ACTION_MOVE) {
                int maxW = Math.max(svc.dp(120), svc.getResources().getDisplayMetrics().widthPixels - svc.dp(80));
                int maxH = Math.max(svc.dp(120), svc.getResources().getDisplayMetrics().heightPixels - svc.dp(40));
                lp.x = Math.max(0, Math.min(maxW, startPos[0] - Math.round(ev.getRawX() - startTouch[0])));
                lp.y = Math.max(0, Math.min(maxH, startPos[1] + Math.round(ev.getRawY() - startTouch[1])));
                if(pill.isAttachedToWindow()) {
                    try { svc.windowManager.updateViewLayout(pill, lp); } catch (Throwable ignored) {}
                }
                return true;
            }
            return false;
        });

        try {
            svc.windowManager.addView(pill, lp);
            svc.pingOverlayView = pill;
            svc.tvPingOverlayText = tv;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    void toggleEdgeGuard() {
        applyEdgeGuardMode(svc.edgeGuardMode > 0 ? 0 : 1);
    }

    void applyEdgeGuardMode(int mode) {
        svc.edgeGuardMode = Math.max(0, Math.min(FloatingMonitorService.EDGE_GUARD_DP.length - 1, mode));
        svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit().putInt("edge_guard_mode", svc.edgeGuardMode).apply();
        removeEdgeGuardOverlays();
        if(svc.edgeGuardMode > 0) {
            ensureEdgeGuardOverlays();
        }
        svc.syncWheelStates();
    }

    @SuppressLint("ClickableViewAccessibility")
    void ensureEdgeGuardOverlays() {
        if(svc.windowManager == null) return;
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(svc)) return;
        int wPx = svc.dp(FloatingMonitorService.EDGE_GUARD_DP[svc.edgeGuardMode]);
        int hPx = Math.round(svc.getResources().getDisplayMetrics().heightPixels * 0.62f);

        svc.edgeGuardLeft = createEdgeStripView(wPx, hPx, Gravity.START | Gravity.BOTTOM);
        svc.edgeGuardRight = createEdgeStripView(wPx, hPx, Gravity.END | Gravity.BOTTOM);
        if(svc.edgeHandleView != null && svc.handleParams != null && svc.edgeHandleView.isAttachedToWindow()) {
            try {
                svc.windowManager.removeView(svc.edgeHandleView);
                svc.windowManager.addView(svc.edgeHandleView, svc.handleParams);
            } catch (Throwable ignored) {}
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    View createEdgeStripView(int wPx, int hPx, int gravity) {
        View strip = new View(svc);
        strip.setBackgroundColor(Color.TRANSPARENT);
        strip.setOnTouchListener((v, ev) -> true);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            wPx,
            hPx,
            svc.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        lp.gravity = gravity;
        svc.applyCutoutEdge(lp);
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.setFitInsetsTypes(0);
        }
        try {
            svc.windowManager.addView(strip, lp);
            return strip;
        } catch (Throwable ignored) {
            return null;
        }
    }

    void removeEdgeGuardOverlays() {
        if(svc.edgeGuardLeft != null) {
            try { svc.windowManager.removeView(svc.edgeGuardLeft); } catch (Throwable ignored) {}
            svc.edgeGuardLeft = null;
        }
        if(svc.edgeGuardRight != null) {
            try { svc.windowManager.removeView(svc.edgeGuardRight); } catch (Throwable ignored) {}
            svc.edgeGuardRight = null;
        }
    }

    void openEdgeGuardPicker() {
        if(svc.sidebarScrimView == null) return;
        svc.dismissAudioPicker(false);
        final FrameLayout scrim = (FrameLayout) svc.sidebarScrimView;
        svc.setSidebarShellVisible(false);

        final FloatingOverlayViews.ChamferedPopupContainer pop = new FloatingOverlayViews.ChamferedPopupContainer(svc);
        pop.setAccentColor(svc.currentAccentColor);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setPadding(svc.dp(16), svc.dp(14), svc.dp(16), svc.dp(14));
        pop.setClickable(true);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(svc.dp(264), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        pop.setLayoutParams(plp);

        TextView title = new TextView(svc);
        title.setText(Lang.t(svc, "Edge Guard · Anti-Mistouch", "Edge Guard · Anti-Mistouch"));
        title.setTextColor(0xFFF8FAFC);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        pop.addView(title);

        TextView sub = new TextView(svc);
        sub.setText(Lang.t(svc, "Block accidental palm touches & back swipes at screen edges", "Blokir sentuhan telapak tangan & geser back tak sengaja di tepi layar"));
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = svc.dp(2);
        slp.bottomMargin = svc.dp(10);
        sub.setLayoutParams(slp);
        pop.addView(sub);

        final String[][] items = {
            {Lang.t(svc, "Off", "Mati"), Lang.t(svc, "Normal screen edges without protection", "Tepi layar normal tanpa proteksi")},
            {Lang.t(svc, "Thin (12dp)", "Tipis (12dp)"), Lang.t(svc, "Light protection for thin bezels", "Perlindungan ringan untuk bezel tipis")},
            {Lang.t(svc, "Medium (20dp)", "Sedang (20dp)"), Lang.t(svc, "Balanced for landscape grip", "Seimbang untuk pegangan landscape")},
            {Lang.t(svc, "Thick (28dp)", "Tebal (28dp)"), Lang.t(svc, "Maximum palm-touch protection", "Proteksi maksimal dari telapak tangan")}
        };
        for(int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean sel = svc.edgeGuardMode == idx;
            LinearLayout row = new LinearLayout(svc);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(svc.dp(12), svc.dp(9), svc.dp(12), svc.dp(9));
            row.setBackground(svc.roundedBox(sel ? svc.withAlpha(svc.currentAccentColor, 46) : 0x16FFFFFF, sel ? svc.currentAccentColor : 0x30FFFFFF, 9f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = svc.dp(7);
            row.setLayoutParams(rlp);

            TextView t1 = new TextView(svc);
            t1.setText(items[i][0]);
            t1.setTextColor(sel ? svc.currentAccentColor : 0xFFF1F5F9);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(t1);

            TextView t2 = new TextView(svc);
            t2.setText(items[i][1]);
            t2.setTextColor(0xFF94A3B8);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            row.addView(t2);

            svc.attachBounce(row);
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                applyEdgeGuardMode(idx);
                svc.dismissAudioPicker(true);
            });
            pop.addView(row);
        }

        scrim.addView(pop);
        svc.activeAudioPicker = pop;
        pop.setAlpha(0f);
        pop.setScaleX(0.92f);
        pop.setScaleY(0.92f);
        pop.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L).setInterpolator(FloatingMonitorService.MAC_SPRING).start();
    }

}
