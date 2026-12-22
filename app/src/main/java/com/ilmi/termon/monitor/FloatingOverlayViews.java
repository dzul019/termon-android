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

final class FloatingOverlayViews {
    private FloatingOverlayViews() {}

    static class CrosshairView extends View {
        private final Paint outLineP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mainLineP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outDotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mainDotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int mode = 1;
        private int color = 0xFF00FF66;
        private float scale = 1.0f;

        private final FloatingMonitorService svc;
        CrosshairView(FloatingMonitorService svc) {
            super(svc);
            this.svc = svc;
            outLineP.setColor(0xE0000000);
            outLineP.setStyle(Paint.Style.STROKE);
            outLineP.setStrokeCap(Paint.Cap.BUTT);
            mainLineP.setStyle(Paint.Style.STROKE);
            mainLineP.setStrokeCap(Paint.Cap.BUTT);
            outDotP.setColor(0xE0000000);
            outDotP.setStyle(Paint.Style.FILL);
            mainDotP.setStyle(Paint.Style.FILL);
            applyPaints();
        }

        void configure(int m, int c, float s) {
            mode = m;
            color = c;
            scale = s;
            applyPaints();
            invalidate();
        }

        private void applyPaints() {
            float stroke = Math.max(1.5f, svc.dp(1.35f) * scale);
            mainLineP.setColor(color);
            mainLineP.setStrokeWidth(stroke);
            outLineP.setStrokeWidth(stroke + svc.dp(1.4f));
            mainDotP.setColor(color);
        }

        private void drawArmedLine(Canvas c, float x1, float y1, float x2, float y2) {
            c.drawLine(x1, y1, x2, y2, outLineP);
            c.drawLine(x1, y1, x2, y2, mainLineP);
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float dotR = svc.dp(1.85f) * scale;
            float gap = svc.dp(3.0f) * scale;
            float arm = svc.dp(8.8f) * scale;
            if (mode == 1) {
                c.drawCircle(cx, cy, dotR + svc.dp(0.95f), outDotP);
                c.drawCircle(cx, cy, dotR, mainDotP);
            } else if (mode == 2) {
                drawArmedLine(c, cx - arm, cy, cx - gap, cy);
                drawArmedLine(c, cx + gap, cy, cx + arm, cy);
                drawArmedLine(c, cx, cy - arm, cx, cy - gap);
                drawArmedLine(c, cx, cy + gap, cx, cy + arm);
            } else if (mode == 3) {
                drawArmedLine(c, cx - arm, cy, cx - gap, cy);
                drawArmedLine(c, cx + gap, cy, cx + arm, cy);
                drawArmedLine(c, cx, cy + gap, cx, cy + arm);
                c.drawCircle(cx, cy, dotR * 0.78f + svc.dp(0.8f), outDotP);
                c.drawCircle(cx, cy, dotR * 0.78f, mainDotP);
            } else if (mode == 4) {
                drawArmedLine(c, cx - arm, cy, cx - gap, cy);
                drawArmedLine(c, cx + gap, cy, cx + arm, cy);
                drawArmedLine(c, cx, cy - arm, cx, cy - gap);
                drawArmedLine(c, cx, cy + gap, cx, cy + arm);
                c.drawCircle(cx, cy, dotR * 0.80f + svc.dp(0.8f), outDotP);
                c.drawCircle(cx, cy, dotR * 0.80f, mainDotP);
            } else if (mode == 5) {
                float r = svc.dp(8.0f) * scale;
                float tick = svc.dp(3.2f) * scale;
                c.drawCircle(cx, cy, r, outLineP);
                c.drawCircle(cx, cy, r, mainLineP);
                drawArmedLine(c, cx - r - tick, cy, cx - r + svc.dp(0.8f), cy);
                drawArmedLine(c, cx + r - svc.dp(0.8f), cy, cx + r + tick, cy);
                drawArmedLine(c, cx, cy - r - tick, cx, cy - r + svc.dp(0.8f));
                drawArmedLine(c, cx, cy + r - svc.dp(0.8f), cx, cy + r + tick);
                c.drawCircle(cx, cy, dotR * 0.72f + svc.dp(0.7f), outDotP);
                c.drawCircle(cx, cy, dotR * 0.72f, mainDotP);
            }
        }
    }

    static class ChevronIconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean pointRight = false;

        private final FloatingMonitorService svc;
        ChevronIconView(FloatingMonitorService svc) {
            super(svc);
            this.svc = svc;
            paint.setColor(0xB3FFFFFF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(svc.dp(1.5f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setPointRight(boolean right) {
            pointRight = right;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float halfW = svc.dp(2.2f);
            float halfH = svc.dp(3.6f);
            path.reset();
            if (pointRight) {
                path.moveTo(cx - halfW, cy - halfH);
                path.lineTo(cx + halfW, cy);
                path.lineTo(cx - halfW, cy + halfH);
            } else {
                path.moveTo(cx + halfW, cy - halfH);
                path.lineTo(cx - halfW, cy);
                path.lineTo(cx + halfW, cy + halfH);
            }
            canvas.drawPath(path, paint);
        }
    }

    static class ChamferedPopupContainer extends LinearLayout {
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cornerP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path boxPath = new Path();
        private int accent = FloatingMonitorService.COL_ACCENT_BAL;

        private final FloatingMonitorService svc;
        ChamferedPopupContainer(FloatingMonitorService svc) {
            super(svc);
            this.svc = svc;
            setWillNotDraw(false);
            fillP.setColor(0xF80B0D14);
            fillP.setStyle(Paint.Style.FILL);
            rimP.setStyle(Paint.Style.STROKE);
            rimP.setStrokeWidth(svc.dp(1.1f));
            cornerP.setStyle(Paint.Style.STROKE);
            cornerP.setStrokeWidth(svc.dp(1.8f));
            cornerP.setStrokeCap(Paint.Cap.SQUARE);
        }

        void setAccentColor(int col) {
            accent = col;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float m = svc.dp(1);
            float c = svc.dp(12);
            boxPath.reset();
            boxPath.moveTo(m + c, m);
            boxPath.lineTo(w - m - c, m);
            boxPath.lineTo(w - m, m + c);
            boxPath.lineTo(w - m, h - m - c);
            boxPath.lineTo(w - m - c, h - m);
            boxPath.lineTo(m + c, h - m);
            boxPath.lineTo(m, h - m - c);
            boxPath.lineTo(m, m + c);
            boxPath.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float m = svc.dp(1);
            float c = svc.dp(12);
            canvas.drawPath(boxPath, fillP);
            rimP.setColor(svc.withAlpha(accent, 90));
            canvas.drawPath(boxPath, rimP);
            cornerP.setColor(svc.withAlpha(accent, 215));
            canvas.drawLine(m, m + c, m + c, m, cornerP);
            canvas.drawLine(w - m - c, m, w - m, m + c, cornerP);
            canvas.drawLine(m, h - m - c, m + c, h - m, cornerP);
            canvas.drawLine(w - m - c, h - m, w - m, h - m - c, cornerP);
        }
    }

    static class ChamferedRailContainer extends LinearLayout {
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path railPath = new Path();
        private int accent = FloatingMonitorService.COL_ACCENT_BAL;

        private final FloatingMonitorService svc;
        ChamferedRailContainer(FloatingMonitorService svc) {
            super(svc);
            this.svc = svc;
            setWillNotDraw(false);
            fillP.setColor(0xF40B0D14);
            fillP.setStyle(Paint.Style.FILL);
            rimP.setStyle(Paint.Style.STROKE);
            rimP.setStrokeWidth(svc.dp(1.1f));
        }

        void setAccentColor(int col) {
            accent = col;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float m = svc.dp(1);
            float c = svc.dp(9);
            railPath.reset();
            railPath.moveTo(m + c, m);
            railPath.lineTo(w - m - c, m);
            railPath.lineTo(w - m, m + c);
            railPath.lineTo(w - m, h - m - c);
            railPath.lineTo(w - m - c, h - m);
            railPath.lineTo(m + c, h - m);
            railPath.lineTo(m, h - m - c);
            railPath.lineTo(m, m + c);
            railPath.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (getWidth() <= 0 || getHeight() <= 0) return;
            canvas.drawPath(railPath, fillP);
            rimP.setColor(svc.withAlpha(accent, 98));
            canvas.drawPath(railPath, rimP);
        }
    }

    static class BeveledBladeContainer extends FrameLayout {
        private final boolean rightEdge;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint topWashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path chamferPath = new Path();
        private int accent = FloatingMonitorService.COL_ACCENT_BAL;

        private final FloatingMonitorService svc;
        BeveledBladeContainer(FloatingMonitorService svc, boolean rightEdge) {
            super(svc);
            this.svc = svc;
            this.rightEdge = rightEdge;
            setWillNotDraw(false);

            bgPaint.setColor(0xF80B0D14);
            bgPaint.setStyle(Paint.Style.FILL);

            topWashPaint.setStyle(Paint.Style.FILL);
            topWashPaint.setColorFilter(new PorterDuffColorFilter(svc.withAlpha(accent, 255), PorterDuff.Mode.SRC_IN));

            int tileStep = Math.max(4, svc.dp(14));
            Bitmap dotTile = Bitmap.createBitmap(tileStep, tileStep, Bitmap.Config.ARGB_8888);
            Canvas tileCanvas = new Canvas(dotTile);
            Paint tileDotP = new Paint(Paint.ANTI_ALIAS_FLAG);
            tileDotP.setColor(0x0EFFFFFF);
            tileDotP.setStyle(Paint.Style.FILL);
            tileCanvas.drawCircle(tileStep * 0.5f, tileStep * 0.5f, Math.max(1f, svc.dp(0.75f)), tileDotP);
            dotPaint.setShader(new BitmapShader(dotTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));

            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(svc.dp(1.1f));

            bracketPaint.setStyle(Paint.Style.STROKE);
            bracketPaint.setStrokeWidth(svc.dp(1.8f));
            bracketPaint.setStrokeCap(Paint.Cap.SQUARE);
            bracketPaint.setStrokeJoin(Paint.Join.MITER);
        }

        void setAccentColor(int col) {
            if (accent == col) return;
            accent = col;
            topWashPaint.setColorFilter(new PorterDuffColorFilter(svc.withAlpha(accent, 255), PorterDuff.Mode.SRC_IN));
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float m = svc.dp(1);
            float c = svc.dp(13);
            chamferPath.reset();
            chamferPath.moveTo(m + c, m);
            chamferPath.lineTo(w - m - c, m);
            chamferPath.lineTo(w - m, m + c);
            chamferPath.lineTo(w - m, h - m - c);
            chamferPath.lineTo(w - m - c, h - m);
            chamferPath.lineTo(m + c, h - m);
            chamferPath.lineTo(m, h - m - c);
            chamferPath.lineTo(m, m + c);
            chamferPath.close();
            if (w > 0 && h > 0) {
                topWashPaint.setShader(new LinearGradient(
                    0f, 0f, 0f, Math.min(h * 0.22f, svc.dp(90)),
                    new int[]{0x0EFFFFFF, Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP
                ));
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float m = svc.dp(1);
            float c = svc.dp(13);
            float leg = svc.dp(6);

            canvas.drawPath(chamferPath, bgPaint);

            canvas.save();
            canvas.clipPath(chamferPath);
            canvas.drawRect(0f, 0f, w, Math.min(h * 0.36f, svc.dp(150)), topWashPaint);
            canvas.drawRect(0f, 0f, w, h, dotPaint);
            canvas.restore();

            rimPaint.setColor(0x1CFFFFFF);
            canvas.drawPath(chamferPath, rimPaint);
            bracketPaint.setColor(svc.withAlpha(accent, 210));
            canvas.drawLine(m, m + c + leg, m, m + c, bracketPaint);
            canvas.drawLine(m, m + c, m + c, m, bracketPaint);
            canvas.drawLine(m + c, m, m + c + leg, m, bracketPaint);
            canvas.drawLine(w - m - c - leg, m, w - m - c, m, bracketPaint);
            canvas.drawLine(w - m - c, m, w - m, m + c, bracketPaint);
            canvas.drawLine(w - m, m + c, w - m, m + c + leg, bracketPaint);
            canvas.drawLine(m, h - m - c - leg, m, h - m - c, bracketPaint);
            canvas.drawLine(m, h - m - c, m + c, h - m, bracketPaint);
            canvas.drawLine(m + c, h - m, m + c + leg, h - m, bracketPaint);
            canvas.drawLine(w - m - c - leg, h - m, w - m - c, h - m, bracketPaint);
            canvas.drawLine(w - m - c, h - m, w - m, h - m - c, bracketPaint);
            canvas.drawLine(w - m, h - m - c, w - m, h - m - c - leg, bracketPaint);
        }
    }

    static class TelemetryStripView extends View {
        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint divPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint eqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textFps = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textLabel = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textVal = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF boxRect = new RectF();

        private final int[] fpsHist = new int[14];
        private int accentColor = FloatingMonitorService.COL_ACCENT_BAL;
        private int displayFps = 0;
        private float cpuRatio = 0.35f, targetCpu = 0.35f;
        private float gpuRatio = 0.30f, targetGpu = 0.30f;
        private float ramRatio = 0.55f, targetRam = 0.55f;
        private float animCpuPct = -1f, targetCpuPct = -1f;
        private float animGpuPct = -1f, targetGpuPct = -1f;
        private float animRamPct = 0f, targetRamPct = 0f;
        private String cpuExtra = "";
        private String gpuExtra = "";
        private long ramUsedMb = 0L, ramTotalMb = 0L;
        private ValueAnimator lerpAnim;

        private final FloatingMonitorService svc;
        TelemetryStripView(FloatingMonitorService svc) {
            super(svc);
            this.svc = svc;
            cardPaint.setColor(FloatingMonitorService.COL_SURFACE);
            cardPaint.setStyle(Paint.Style.FILL);

            strokePaint.setColor(0x22FFFFFF);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(svc.dp(1));

            divPaint.setColor(0x1CFFFFFF);
            divPaint.setStrokeWidth(svc.dp(1));

            eqPaint.setStyle(Paint.Style.FILL);
            dotPaint.setStyle(Paint.Style.FILL);

            textFps.setTypeface(Typeface.MONOSPACE);
            textFps.setFakeBoldText(true);
            textFps.setTextSize(svc.dp(25));

            textLabel.setColor(FloatingMonitorService.COL_TEXT_SEC);
            textLabel.setTypeface(Typeface.DEFAULT_BOLD);
            textLabel.setTextSize(svc.dp(8.4f));

            textVal.setColor(FloatingMonitorService.COL_TEXT_PRI);
            textVal.setTypeface(Typeface.MONOSPACE);
            textVal.setFakeBoldText(true);
            textVal.setTextSize(svc.dp(9f));

            segPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < fpsHist.length; i++) fpsHist[i] = 0;
        }

        void setAccentColor(int col) {
            accentColor = col;
            invalidate();
        }

        void setRamImmediate(int ramPct) {
            targetRamPct = ramPct;
            targetRam = Math.max(0.08f, Math.min(1f, ramPct / 100f));
            animateToTargets();
        }

        void pushSample(int fps, int cpuPct, int cpuCurKhz, int cpuMaxKhz, int cpuTemp, int gpuPct, int gpuCurMhz, int gpuMaxMhz, int gpuTemp, int ramPct, long usedMb, long totalMb) {
            int honestFps = (svc.fpsIsKernelReal && fps > 0) ? fps : 0;
            displayFps = honestFps;
            System.arraycopy(fpsHist, 1, fpsHist, 0, fpsHist.length - 1);
            fpsHist[fpsHist.length - 1] = honestFps;

            targetCpuPct = cpuPct;
            targetGpuPct = gpuPct;
            targetRamPct = ramPct;
            ramUsedMb = usedMb;
            ramTotalMb = totalMb;

            if (cpuPct >= 0) {
                targetCpu = Math.max(0.05f, Math.min(1f, cpuPct / 100f));
            } else if (cpuMaxKhz > 0) {
                targetCpu = Math.max(0.08f, Math.min(1f, (float) cpuCurKhz / cpuMaxKhz));
            } else if (cpuTemp > 0) {
                targetCpu = Math.max(0.15f, Math.min(1f, cpuTemp / 80f));
            } else {
                targetCpu = 0f;
            }

            if (gpuPct >= 0) {
                targetGpu = Math.max(0.05f, Math.min(1f, gpuPct / 100f));
            } else if (gpuMaxMhz > 0) {
                targetGpu = Math.max(0.08f, Math.min(1f, (float) gpuCurMhz / gpuMaxMhz));
            } else if (gpuTemp > 0) {
                targetGpu = Math.max(0.15f, Math.min(1f, gpuTemp / 80f));
            } else {
                targetGpu = 0f;
            }

            targetRam = ramPct > 0 ? Math.max(0.08f, Math.min(1f, ramPct / 100f)) : 0f;

            if (cpuTemp > 0) {
                cpuExtra = cpuTemp + "°C";
            } else if (cpuCurKhz >= 1000000) {
                cpuExtra = String.format(Locale.US, "%.1fG", cpuCurKhz / 1000000f);
            } else if (cpuCurKhz > 0) {
                cpuExtra = (cpuCurKhz / 1000) + "M";
            } else {
                cpuExtra = "";
            }

            if (gpuTemp > 0) {
                gpuExtra = gpuTemp + "°C";
            } else if (gpuCurMhz > 0) {
                gpuExtra = gpuCurMhz + "M";
            } else {
                gpuExtra = "";
            }

            if (animCpuPct < 0f && targetCpuPct >= 0f) animCpuPct = targetCpuPct;
            if (animGpuPct < 0f && targetGpuPct >= 0f) animGpuPct = targetGpuPct;
            if (animRamPct <= 0f && targetRamPct > 0f) animRamPct = targetRamPct;

            animateToTargets();
        }

        private void animateToTargets() {
            final float sCpu = cpuRatio;
            final float sGpu = gpuRatio;
            final float sRam = ramRatio;
            final float sCpuP = animCpuPct;
            final float sGpuP = animGpuPct;
            final float sRamP = animRamPct;
            if (lerpAnim != null) lerpAnim.cancel();
            lerpAnim = ValueAnimator.ofFloat(0f, 1f);
            lerpAnim.setDuration(380L);
            lerpAnim.setInterpolator(new DecelerateInterpolator(1.6f));
            lerpAnim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                cpuRatio = sCpu + (targetCpu - sCpu) * f;
                gpuRatio = sGpu + (targetGpu - sGpu) * f;
                ramRatio = sRam + (targetRam - sRam) * f;
                if (targetCpuPct >= 0f) animCpuPct = sCpuP + (targetCpuPct - sCpuP) * f;
                else animCpuPct = -1f;
                if (targetGpuPct >= 0f) animGpuPct = sGpuP + (targetGpuPct - sGpuP) * f;
                else animGpuPct = -1f;
                animRamPct = sRamP + (targetRamPct - sRamP) * f;
                invalidate();
            });
            lerpAnim.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (lerpAnim != null) {
                lerpAnim.cancel();
                lerpAnim = null;
            }
            super.onDetachedFromWindow();
        }

        private void drawMeterRow(Canvas canvas, float x, float y, float rw, String label, String val, float ratio, int color) {
            dotPaint.setColor(color);
            canvas.drawCircle(x + svc.dp(2.2f), y - svc.dp(2.8f), svc.dp(2.1f), dotPaint);
            textLabel.setTextAlign(Paint.Align.LEFT);
            textVal.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(label, x + svc.dp(7), y, textLabel);
            canvas.drawText(val, x + rw, y, textVal);

            int segs = 10;
            float gap = svc.dp(2f);
            float barTop = y + svc.dp(3.8f);
            float barH = svc.dp(4.6f);
            float segW = (rw - gap * (segs - 1)) / segs;
            float lit = ratio * segs;

            for (int i = 0; i < segs; i++) {
                float sx = x + i * (segW + gap);
                boxRect.set(sx, barTop, sx + segW, barTop + barH);
                if (i + 1 <= lit) {
                    segPaint.setColor(color);
                } else if (i < lit) {
                    segPaint.setColor(svc.withAlpha(color, Math.max(48, Math.round((lit - i) * 225))));
                } else {
                    segPaint.setColor(0x1EFFFFFF);
                }
                canvas.drawRoundRect(boxRect, svc.dp(1.6f), svc.dp(1.6f), segPaint);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            boxRect.set(svc.dp(0.5f), svc.dp(0.5f), w - svc.dp(0.5f), h - svc.dp(0.5f));
            canvas.drawRoundRect(boxRect, svc.dp(15), svc.dp(15), cardPaint);
            canvas.drawRoundRect(boxRect, svc.dp(15), svc.dp(15), strokePaint);

            float splitX = w * 0.39f;
            canvas.drawLine(splitX, svc.dp(11), splitX, h - svc.dp(11), divPaint);

            boolean hasRealFps = svc.fpsIsKernelReal && displayFps > 0;
            int fpsCol = !hasRealFps ? FloatingMonitorService.COL_TEXT_DIM : (displayFps >= 50 ? FloatingMonitorService.COL_ACCENT_ECO : (displayFps >= 30 ? FloatingMonitorService.COL_WARN_AMBER : 0xFFF87171));

            float eqL = svc.dp(9);
            float eqR = splitX - svc.dp(9);
            float eqB = h - svc.dp(9);
            float eqMaxH = svc.dp(26);
            float barGap = svc.dp(2f);
            float barW = (eqR - eqL - barGap * (fpsHist.length - 1)) / fpsHist.length;
            for (int i = 0; i < fpsHist.length; i++) {
                int sampleFps = fpsHist[i];
                float bx = eqL + i * (barW + barGap);
                if (sampleFps > 0) {
                    float norm = Math.max(0.15f, Math.min(1f, sampleFps / 120f));
                    float bh = norm * eqMaxH;
                    eqPaint.setColor(svc.withAlpha(fpsCol, 34 + Math.round((i / (float) fpsHist.length) * 58)));
                    boxRect.set(bx, eqB - bh, bx + barW, eqB);
                } else {
                    eqPaint.setColor(0x1EFFFFFF);
                    boxRect.set(bx, eqB - svc.dp(2f), bx + barW, eqB);
                }
                canvas.drawRoundRect(boxRect, svc.dp(1.4f), svc.dp(1.4f), eqPaint);
            }

            textFps.setColor(fpsCol);
            textFps.setTextAlign(Paint.Align.LEFT);
            String fpsStr = (svc.fpsIsKernelReal && displayFps > 0) ? String.valueOf(displayFps) : "--";
            canvas.drawText(fpsStr, svc.dp(10), svc.dp(32), textFps);
            float fpsW = textFps.measureText(fpsStr);
            textLabel.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("FPS", svc.dp(12) + fpsW, svc.dp(31), textLabel);
            if (svc.fpsIsKernelReal && svc.currentFpsLow1 > 0) {
                canvas.drawText("1%L " + svc.currentFpsLow1, svc.dp(10), svc.dp(46), textLabel);
            }

            String cpuDisplay = animCpuPct >= 0f
                ? (cpuExtra.isEmpty() ? (Math.round(animCpuPct) + "%") : (Math.round(animCpuPct) + "% · " + cpuExtra))
                : (cpuExtra.isEmpty() ? "--" : cpuExtra);
            String gpuDisplay = animGpuPct >= 0f
                ? (gpuExtra.isEmpty() ? (Math.round(animGpuPct) + "%") : (Math.round(animGpuPct) + "% · " + gpuExtra))
                : (gpuExtra.isEmpty() ? "--" : gpuExtra);
            int curRamPct = animRamPct > 0f ? Math.round(animRamPct) : 0;
            String ramDisplay = AntiFpsDropEngine.formatRamCompact(ramUsedMb, ramTotalMb, curRamPct);

            float rx = splitX + svc.dp(10);
            float rw = w - rx - svc.dp(10);
            drawMeterRow(canvas, rx, svc.dp(18), rw, "CPU", cpuDisplay, cpuRatio, accentColor);
            drawMeterRow(canvas, rx, svc.dp(44), rw, "GPU", gpuDisplay, gpuRatio, FloatingMonitorService.COL_ACCENT_ECO);
            drawMeterRow(canvas, rx, svc.dp(70), rw, "RAM", ramDisplay, ramRatio, FloatingMonitorService.COL_ACCENT_SMART);
        }
    }

    static class MedallionWheelView extends View {
        private final boolean rightEdge;
        private final Paint cardFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint scrollTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint scrollThumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tilePath = new Path();
        private final Path badgePath = new Path();
        private final TextPaint titleTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint subTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();

        private final OverScroller scroller;
        private VelocityTracker velocityTracker;
        private float scrollOffset = 0f;
        private int accentColor = FloatingMonitorService.COL_ACCENT_BAL;
        private float downX, downY, lastY;
        private boolean dragging = false;
        private int pressedIdx = -1;
        private int pressAnimIdx = -1;
        private float pressScale = 1f;
        private boolean longPressFired = false;
        private Runnable longPressTask;
        private float rowStep;
        private ValueAnimator introSpinAnim;
        private ValueAnimator bounceBackAnim;
        private ValueAnimator itemPopAnim;
        private ValueAnimator pressScaleAnim;

        private final FloatingMonitorService svc;
        MedallionWheelView(FloatingMonitorService svc, boolean rightEdge) {
            super(svc);
            this.svc = svc;
            this.rightEdge = rightEdge;
            this.scroller = new OverScroller(svc);
            this.rowStep = svc.dp(66);

            cardFill.setStyle(Paint.Style.FILL);
            cardStroke.setStyle(Paint.Style.STROKE);
            cardStroke.setStrokeWidth(svc.dp(1.1f));
            badgeFill.setStyle(Paint.Style.FILL);
            dotPaint.setStyle(Paint.Style.FILL);

            scrollTrackPaint.setColor(0x18FFFFFF);
            scrollTrackPaint.setStyle(Paint.Style.FILL);
            scrollThumbPaint.setStyle(Paint.Style.FILL);

            titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
            titlePaint.setTextSize(svc.sp(10.6f));
            titlePaint.setTextAlign(Paint.Align.LEFT);

            subPaint.setTypeface(Typeface.DEFAULT);
            subPaint.setTextSize(svc.sp(9.0f));
            subPaint.setTextAlign(Paint.Align.LEFT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                subPaint.setFontFeatureSettings("tnum");
            }
        }

        void setAccentColor(int col) {
            accentColor = col;
            invalidate();
        }

        private float maxScroll() {
            int rows = (svc.wheelActions.size() + 1) / 2;
            float contentH = rows * rowStep + svc.dp(6);
            return Math.max(0f, contentH - Math.max(svc.dp(120), getHeight()));
        }

        private void cancelScrollAnims() {
            if (introSpinAnim != null) {
                introSpinAnim.cancel();
                introSpinAnim = null;
            }
            if (bounceBackAnim != null) {
                bounceBackAnim.cancel();
                bounceBackAnim = null;
            }
        }

        private void animatePressScale(int idx, float targetScale, long durationMs) {
            if (pressScaleAnim != null) {
                pressScaleAnim.cancel();
                pressScaleAnim = null;
            }
            if (idx >= 0) pressAnimIdx = idx;
            pressScaleAnim = ValueAnimator.ofFloat(pressScale, targetScale);
            pressScaleAnim.setDuration(durationMs);
            pressScaleAnim.setInterpolator(FloatingMonitorService.MAC_SPRING);
            pressScaleAnim.addUpdateListener(a -> {
                pressScale = (float) a.getAnimatedValue();
                if (Math.abs(pressScale - 1f) < 0.002f && pressedIdx < 0) {
                    pressAnimIdx = -1;
                }
                postInvalidateOnAnimation();
            });
            pressScaleAnim.start();
        }

        void playIntroSpin() {
            cancelScrollAnims();
            scrollOffset = svc.dp(18);
            introSpinAnim = ValueAnimator.ofFloat(scrollOffset, 0f);
            introSpinAnim.setDuration(240L);
            introSpinAnim.setInterpolator(FloatingMonitorService.MAC_SPRING);
            introSpinAnim.addUpdateListener(a -> {
                scrollOffset = (float) a.getAnimatedValue();
                postInvalidateOnAnimation();
            });
            introSpinAnim.start();
        }

        private void bounceBackIfNeeded() {
            cancelScrollAnims();
            float maxS = maxScroll();
            float target = Math.max(0f, Math.min(maxS, scrollOffset));
            if (Math.abs(target - scrollOffset) > 0.5f) {
                bounceBackAnim = ValueAnimator.ofFloat(scrollOffset, target);
                bounceBackAnim.setDuration(220L);
                bounceBackAnim.setInterpolator(FloatingMonitorService.MAC_SPRING);
                bounceBackAnim.addUpdateListener(a -> {
                    scrollOffset = (float) a.getAnimatedValue();
                    postInvalidateOnAnimation();
                });
                bounceBackAnim.start();
            }
        }

        private void triggerItemPop(FloatingMonitorService.WheelAction act) {
            if (itemPopAnim != null) {
                itemPopAnim.cancel();
                itemPopAnim = null;
            }
            itemPopAnim = ValueAnimator.ofFloat(0f, 1f);
            itemPopAnim.setDuration(240L);
            itemPopAnim.setInterpolator(new DecelerateInterpolator(1.6f));
            itemPopAnim.addUpdateListener(a -> {
                act.tapPop = (float) a.getAnimatedValue();
                postInvalidateOnAnimation();
            });
            itemPopAnim.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (longPressTask != null) {
                svc.handler.removeCallbacks(longPressTask);
                longPressTask = null;
            }
            cancelScrollAnims();
            if (pressScaleAnim != null) {
                pressScaleAnim.cancel();
                pressScaleAnim = null;
            }
            if (itemPopAnim != null) {
                itemPopAnim.cancel();
                itemPopAnim = null;
            }
            scroller.forceFinished(true);
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
            pressedIdx = -1;
            super.onDetachedFromWindow();
        }

        @Override
        public void computeScroll() {
            if (scroller.computeScrollOffset()) {
                float maxS = maxScroll();
                scrollOffset = Math.max(0f, Math.min(maxS, scroller.getCurrY()));
                postInvalidateOnAnimation();
            }
        }

        private int hitTestIndex(float x, float y) {
            float w = getWidth();
            float gap = svc.dp(7);
            float padX = svc.dp(4);
            float colW = (w - padX * 2f - gap - svc.dp(5)) * 0.5f;
            float adjY = y + scrollOffset - svc.dp(3);
            if (adjY < 0f) return -1;
            int row = (int) (adjY / rowStep);
            int col = x < (padX + colW + gap * 0.5f) ? 0 : 1;
            int idx = row * 2 + col;
            if (idx >= 0 && idx < svc.wheelActions.size()) return idx;
            return -1;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int n = svc.wheelActions.size();
            if (n == 0) return false;
            if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
            velocityTracker.addMovement(ev);

            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelScrollAnims();
                    scroller.forceFinished(true);
                    downX = ev.getX();
                    downY = ev.getY();
                    lastY = downY;
                    dragging = false;
                    pressedIdx = hitTestIndex(downX, downY);
                    if (pressedIdx >= 0) {
                        animatePressScale(pressedIdx, 0.95f, 90L);
                    }
                    longPressFired = false;
                    if (longPressTask != null) svc.handler.removeCallbacks(longPressTask);
                    if (pressedIdx >= 0 && pressedIdx < svc.wheelActions.size() && svc.wheelActions.get(pressedIdx).onLongClick != null) {
                        final int lpIdx = pressedIdx;
                        longPressTask = () -> {
                            if (!isAttachedToWindow() || !svc.sidebarOpen) return;
                            if (pressedIdx == lpIdx && !dragging && lpIdx < svc.wheelActions.size()) {
                                longPressFired = true;
                                pressedIdx = -1;
                                animatePressScale(lpIdx, 1f, 150L);
                                HapticFeedback.tap(this);
                                GameSpaceAudio.playUiClick(svc, true);
                                Runnable lc = svc.wheelActions.get(lpIdx).onLongClick;
                                if (lc != null) lc.run();
                            }
                        };
                        svc.handler.postDelayed(longPressTask, 450L);
                    }
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getY() - lastY;
                    if (!dragging && Math.abs(ev.getY() - downY) > svc.dp(14)) {
                        cancelScrollAnims();
                        dragging = true;
                        int prevP = pressedIdx;
                        pressedIdx = -1;
                        if (prevP >= 0) animatePressScale(prevP, 1f, 140L);
                        if (longPressTask != null) svc.handler.removeCallbacks(longPressTask);
                    }
                    if (dragging) {
                        float maxS = maxScroll();
                        float next = scrollOffset - dy;
                        if (next < 0f) next = scrollOffset - dy * 0.30f;
                        else if (next > maxS) next = scrollOffset - dy * 0.30f;
                        scrollOffset = next;
                        invalidate();
                    }
                    lastY = ev.getY();
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (longPressTask != null) svc.handler.removeCallbacks(longPressTask);
                    if (dragging) {
                        velocityTracker.computeCurrentVelocity(1000, svc.dp(2000));
                        int vy = (int) -velocityTracker.getYVelocity();
                        float maxS = maxScroll();
                        if (scrollOffset < 0f || scrollOffset > maxS) {
                            bounceBackIfNeeded();
                        } else if (Math.abs(vy) > svc.dp(120)) {
                            scroller.fling(0, Math.round(scrollOffset), 0, vy, 0, 0, 0, Math.round(maxS));
                            postInvalidateOnAnimation();
                        }
                    } else if (!longPressFired && ev.getActionMasked() == MotionEvent.ACTION_UP && pressedIdx >= 0 && pressedIdx < n) {
                        FloatingMonitorService.WheelAction act = svc.wheelActions.get(pressedIdx);
                        HapticFeedback.tap(this);
                        GameSpaceAudio.playUiClick(svc, !act.active);
                        triggerItemPop(act);
                        if (act.onClick != null) act.onClick.run();
                    }
                    int relIdx = pressedIdx;
                    pressedIdx = -1;
                    if (relIdx >= 0 || pressAnimIdx >= 0) {
                        animatePressScale(relIdx >= 0 ? relIdx : pressAnimIdx, 1f, 160L);
                    }
                    dragging = false;
                    if (velocityTracker != null) {
                        velocityTracker.recycle();
                        velocityTracker = null;
                    }
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int n = svc.wheelActions.size();
            if (n == 0) return;

            float w = getWidth();
            float h = getHeight();
            float padX = svc.dp(4);
            float gap = svc.dp(7);
            float trackReserve = svc.dp(5);
            float colW = (w - padX * 2f - gap - trackReserve) * 0.5f;
            float tileH = rowStep - svc.dp(7);

            float maxS = maxScroll();
            if (maxS > svc.dp(4)) {
                float trX = w - svc.dp(3.5f);
                barRect.set(trX, svc.dp(6), trX + svc.dp(2.2f), h - svc.dp(6));
                canvas.drawRoundRect(barRect, svc.dp(1.5f), svc.dp(1.5f), scrollTrackPaint);
                float trackH = h - svc.dp(12);
                float thumbH = Math.max(svc.dp(24), trackH * (h / (h + maxS)));
                float frac = Math.max(0f, Math.min(1f, scrollOffset / maxS));
                float thumbY = svc.dp(6) + (trackH - thumbH) * frac;
                scrollThumbPaint.setColor(svc.withAlpha(accentColor, 185));
                barRect.set(trX, thumbY, trX + svc.dp(2.2f), thumbY + thumbH);
                canvas.drawRoundRect(barRect, svc.dp(1.5f), svc.dp(1.5f), scrollThumbPaint);
            }

            for (int i = 0; i < n; i++) {
                FloatingMonitorService.WheelAction act = svc.wheelActions.get(i);
                int row = i / 2;
                int col = i % 2;
                float x = padX + col * (colW + gap);
                float y = svc.dp(3) + row * rowStep - scrollOffset;
                if (y + tileH < -svc.dp(8) || y > h + svc.dp(8)) continue;

                float sc = (i == pressAnimIdx && Math.abs(pressScale - 1f) > 0.002f)
                    ? pressScale
                    : (act.tapPop > 0f && act.tapPop < 1f ? 1f + 0.03f * (float) Math.sin(act.tapPop * Math.PI) : 1f);
                int tileAccent = act.ringColor != 0 ? act.ringColor : accentColor;

                canvas.save();
                canvas.scale(sc, sc, x + colW * 0.5f, y + tileH * 0.5f);

                float ch = svc.dp(7);
                tilePath.reset();
                tilePath.moveTo(x + ch, y);
                tilePath.lineTo(x + colW - ch, y);
                tilePath.lineTo(x + colW, y + ch);
                tilePath.lineTo(x + colW, y + tileH - ch);
                tilePath.lineTo(x + colW - ch, y + tileH);
                tilePath.lineTo(x + ch, y + tileH);
                tilePath.lineTo(x, y + tileH - ch);
                tilePath.lineTo(x, y + ch);
                tilePath.close();
                cardFill.setColor(act.active ? 0xFF18181D : 0xFF111114);
                cardStroke.setColor(act.active ? svc.withAlpha(tileAccent, 210) : 0x18FFFFFF);
                canvas.drawPath(tilePath, cardFill);
                canvas.drawPath(tilePath, cardStroke);

                float bx = x + svc.dp(8);
                float by = y + svc.dp(8);
                float bs = svc.dp(24);
                float bch = svc.dp(4);
                badgePath.reset();
                badgePath.moveTo(bx + bch, by);
                badgePath.lineTo(bx + bs - bch, by);
                badgePath.lineTo(bx + bs, by + bch);
                badgePath.lineTo(bx + bs, by + bs - bch);
                badgePath.lineTo(bx + bs - bch, by + bs);
                badgePath.lineTo(bx + bch, by + bs);
                badgePath.lineTo(bx, by + bs - bch);
                badgePath.lineTo(bx, by + bch);
                badgePath.close();
                badgeFill.setColor(act.active ? tileAccent : 0xFF1C1C22);
                canvas.drawPath(badgePath, badgeFill);

                Drawable ic = act.cachedDrawable;
                if (ic != null) {
                    int icSize = svc.dp(14);
                    int ix = Math.round(bx + (bs - icSize) * 0.5f);
                    int iy = Math.round(by + (bs - icSize) * 0.5f);
                    ic.setBounds(ix, iy, ix + icSize, iy + icSize);
                    ic.setTint(act.active ? 0xFF0A0D12 : (act.needRoot ? 0xFF6B7280 : 0xFFE5EAF2));
                    ic.draw(canvas);
                }

                float dotX = x + colW - svc.dp(10);
                float dotY = y + svc.dp(12);
                if (act.partialMode) {
                    dotPaint.setStyle(Paint.Style.STROKE);
                    dotPaint.setStrokeWidth(svc.dp(1.6f));
                    dotPaint.setColor(0xFFF59E0B);
                    canvas.drawCircle(dotX, dotY, svc.dp(3.8f), dotPaint);
                    dotPaint.setStyle(Paint.Style.FILL);
                    canvas.drawArc(dotX - svc.dp(3.8f), dotY - svc.dp(3.8f), dotX + svc.dp(3.8f), dotY + svc.dp(3.8f), -90f, 180f, true, dotPaint);
                } else {
                    dotPaint.setStyle(Paint.Style.FILL);
                    dotPaint.setColor(act.active ? tileAccent : (act.needRoot ? 0xFF4B5563 : 0xFF333B4D));
                    canvas.drawCircle(dotX, dotY, act.active ? svc.dp(3f) : svc.dp(2.2f), dotPaint);
                }

                titlePaint.setColor(act.needRoot && !act.active ? 0xFF9CA3AF : FloatingMonitorService.COL_TEXT_PRI);
                titleTp.set(titlePaint);
                String tDraw = TextUtils.ellipsize(act.title, titleTp, colW - svc.dp(16), TextUtils.TruncateAt.END).toString();
                canvas.drawText(tDraw, x + svc.dp(8), y + tileH - svc.dp(16), titlePaint);

                subPaint.setColor(act.active ? tileAccent : (act.needRoot ? FloatingMonitorService.COL_TEXT_DIM : FloatingMonitorService.COL_TEXT_SEC));
                subTp.set(subPaint);
                String sDraw = TextUtils.ellipsize(act.subtitle, subTp, colW - svc.dp(16), TextUtils.TruncateAt.END).toString();
                canvas.drawText(sDraw, x + svc.dp(8), y + tileH - svc.dp(6), subPaint);

                canvas.restore();
            }
        }
    }
}
