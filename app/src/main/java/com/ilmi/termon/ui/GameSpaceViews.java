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

final class GameSpaceViews {
    private GameSpaceViews() {}

    static FrameLayout buildStealthIntro(final GameSpaceActivity act, final FrameLayout rootWrap, final View content) {
        content.setAlpha(0f);
        content.setScaleX(0.97f);
        content.setScaleY(0.97f);
        content.setTranslationY(act.dp(12));
        final boolean[] dismissed = {false};

        GameSpaceAudio.playStartupChime(act);

        final FrameLayout overlay = new FrameLayout(act) {
            private final Paint railP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint progressP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private long startNanos = 0L;
            private float animT = 0f;
            private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
                @Override
                public void doFrame(long frameTimeNanos) {
                    if (act.destroyed || dismissed[0]) return;
                    if (startNanos == 0L) startNanos = frameTimeNanos;
                    float rawT = Math.min(1f, (frameTimeNanos - startNanos) / 920_000_000f);
                    animT = GameSpaceActivity.SMOOTH_OUT.getInterpolation(rawT);
                    invalidate();
                    if (rawT < 1f) {
                        Choreographer.getInstance().postFrameCallback(this);
                    }
                }
            };
            {
                setWillNotDraw(false);
                railP.setStyle(Paint.Style.STROKE);
                railP.setStrokeWidth(act.dp(1.0f));
                railP.setColor(0xFF2A2F3A);
                progressP.setStyle(Paint.Style.STROKE);
                progressP.setStrokeWidth(act.dp(2.0f));
                progressP.setStrokeCap(Paint.Cap.ROUND);
                progressP.setColor(0xFFF4F6F9);
                Choreographer.getInstance().postFrameCallback(frameCb);
            }
            @Override
            protected void onSizeChanged(int gw, int gh, int oldw, int oldh) {
                super.onSizeChanged(gw, gh, oldw, oldh);
                if (gw > 0 && gh > 0) {
                    float cx = gw * 0.5f;
                    float barW = Math.min(gw * 0.26f, act.dp(132));
                    float barY = gh * 0.84f;
                    progressP.setShader(new LinearGradient(
                        cx - barW * 0.5f, barY, cx + barW * 0.5f, barY,
                        new int[]{0xFFE2E8F0, 0xFF38BDF8}, null, Shader.TileMode.CLAMP));
                }
            }
            @Override
            protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                try { Choreographer.getInstance().removeFrameCallback(frameCb); } catch (Throwable ignored) {}
            }
            @Override
            protected void onDraw(Canvas canvas) {
                int gw = getWidth();
                int gh = getHeight();
                if (gw <= 0 || gh <= 0) return;
                float cx = gw * 0.5f;
                float fadeOut = animT > 0.84f ? ((animT - 0.84f) / 0.16f) : 0f;
                float vis = 1f - (fadeOut * fadeOut);

                canvas.drawColor(GameSpaceActivity.COL_BG);

                float barW = Math.min(gw * 0.26f, act.dp(132));
                float barY = gh * 0.84f;
                float prog = Math.min(1f, animT);
                railP.setAlpha(Math.round(80 * vis));
                canvas.drawLine(cx - barW * 0.5f, barY, cx + barW * 0.5f, barY, railP);
                progressP.setAlpha(Math.round(235 * vis));
                canvas.drawLine(cx - barW * 0.5f, barY, (cx - barW * 0.5f) + barW * prog, barY, progressP);
            }
        };

        LinearLayout centerStack = new LinearLayout(act);
        centerStack.setOrientation(LinearLayout.VERTICAL);
        centerStack.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams cslp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cslp.gravity = Gravity.CENTER;
        cslp.bottomMargin = act.dp(12);

        AnimatedTermonLogoView logoView = new AnimatedTermonLogoView(act);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(act.dp(116), act.dp(116));
        llp.bottomMargin = act.dp(14);
        logoView.setLayoutParams(llp);
        centerStack.addView(logoView);

        TextView titleTv = new TextView(act);
        titleTv.setText("GAME SPACE");
        titleTv.setTextColor(0xFFF8FAFC);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        titleTv.setTypeface(null, Typeface.BOLD);
        titleTv.setLetterSpacing(0.22f);
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setShadowLayer(act.dp(8), 0f, act.dp(2), 0xCC000000);
        centerStack.addView(titleTv);

        View accentBar = new View(act);
        GradientDrawable abBg = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xFFE2E8F0, 0xFF38BDF8}
        );
        abBg.setCornerRadius(act.dp(2f));
        accentBar.setBackground(abBg);
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(act.dp(48), act.dp(2.5f));
        ablp.topMargin = act.dp(7);
        ablp.bottomMargin = act.dp(6);
        accentBar.setLayoutParams(ablp);
        centerStack.addView(accentBar);

        TextView subTv = new TextView(act);
        subTv.setText("TERMON");
        subTv.setTextColor(0xFF9AA3B0);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        subTv.setTypeface(null, Typeface.BOLD);
        subTv.setLetterSpacing(0.26f);
        subTv.setGravity(Gravity.CENTER);
        centerStack.addView(subTv);

        overlay.addView(centerStack, cslp);

        logoView.post(() -> logoView.startLogoAnimation(720L));

        titleTv.setAlpha(0f);
        titleTv.setTranslationY(act.dp(8));
        titleTv.animate().alpha(1f).translationY(0f).setStartDelay(90L).setDuration(280L).setInterpolator(GameSpaceActivity.SMOOTH_OUT).start();

        accentBar.setAlpha(0f);
        accentBar.setScaleX(0.2f);
        accentBar.animate().alpha(1f).scaleX(1f).setStartDelay(140L).setDuration(260L).setInterpolator(GameSpaceActivity.SMOOTH_OUT).start();

        subTv.setAlpha(0f);
        subTv.setTranslationY(act.dp(4));
        subTv.animate().alpha(1f).translationY(0f).setStartDelay(180L).setDuration(240L).setInterpolator(GameSpaceActivity.SMOOTH_OUT).start();

        final Runnable finishIntro = () -> {
            if (act.destroyed || dismissed[0]) return;
            dismissed[0] = true;
            overlay.animate().alpha(0f).setDuration(220L).setInterpolator(GameSpaceActivity.SMOOTH_OUT).withLayer().withEndAction(() -> {
                try { rootWrap.removeView(overlay); } catch (Throwable ignored) {}
            }).start();
            content.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(240L).setInterpolator(GameSpaceActivity.SMOOTH_OUT).withLayer().start();
        };

        overlay.setOnClickListener(v -> {
            GameSpaceAudio.cancelStartupChime(act);
            finishIntro.run();
        });
        act.handler.postDelayed(finishIntro, 920L);
        return overlay;
    }


    static final class AmbientBackdropLayout extends FrameLayout {
        private final Paint bgBaseP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint topTintP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint emberSpotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint vignetteP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lineP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int ambientColor = 0xFF38BDF8;

        private final GameSpaceActivity act;
        AmbientBackdropLayout(GameSpaceActivity act) {
            super(act);
            this.act = act;
            setWillNotDraw(false);
            lineP.setStyle(Paint.Style.STROKE);
            lineP.setStrokeWidth(act.dp(1f));
            applyColorFilter(ambientColor);
        }

        private void applyColorFilter(int color) {
            int opaque = (color & 0x00FFFFFF) | 0xFF000000;
            PorterDuffColorFilter cf = new PorterDuffColorFilter(opaque, PorterDuff.Mode.SRC_IN);
            topTintP.setColorFilter(cf);
            emberSpotP.setColorFilter(cf);
            lineP.setColorFilter(cf);
        }

        void setAmbientColor(int color) {
            if (this.ambientColor == color) return;
            this.ambientColor = color;
            applyColorFilter(color);
            invalidate();
        }

        @Override
        protected void onSizeChanged(int gw, int gh, int oldw, int oldh) {
            super.onSizeChanged(gw, gh, oldw, oldh);
            if (gw <= 0 || gh <= 0) return;
            bgBaseP.setShader(new LinearGradient(
                0f, 0f, gw, gh,
                new int[]{GameSpaceActivity.COL_BG, GameSpaceActivity.COL_BG, 0xFF07080A},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            topTintP.setShader(new LinearGradient(
                0f, 0f, gw, gh,
                new int[]{0x16FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.55f}, Shader.TileMode.CLAMP));
            emberSpotP.setShader(new RadialGradient(
                gw * 0.5f, gh * 0.42f, Math.max(gw, gh) * 0.58f,
                new int[]{0x2EFFFFFF, 0x10FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            vignetteP.setShader(new LinearGradient(
                0f, gh * 0.72f, 0f, gh,
                new int[]{0x00000000, 0x26080A0D, 0x52050608},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            float hy = gh * 0.81f;
            lineP.setShader(new LinearGradient(
                gw * 0.06f, hy, gw * 0.94f, hy,
                new int[]{0x00FFFFFF, 0x2AFFFFFF, 0x2AFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.18f, 0.82f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int gw = getWidth();
            int gh = getHeight();
            if (gw <= 0 || gh <= 0) return;
            canvas.drawRect(0, 0, gw, gh, bgBaseP);
            canvas.drawRect(0, 0, gw, gh, topTintP);
            canvas.drawRect(0, 0, gw, gh, emberSpotP);
            canvas.drawRect(0, gh * 0.72f, gw, gh, vignetteP);
            float hy = gh * 0.81f;
            canvas.drawLine(gw * 0.06f, hy, gw * 0.94f, hy, lineP);
        }
    }


    static final class ChamferedGameCard extends LinearLayout {
        private final RectF borderRect = new RectF();
        private final Paint borderP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint topSpecP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint washBaseP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint washTintP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float cornerRadius;
        private final int touchSlop;
        private int cardAccent = 0xFF38BDF8;
        private float downX = 0f;
        private float downY = 0f;

        private final GameSpaceActivity act;
        ChamferedGameCard(GameSpaceActivity act) {
            super(act);
            this.act = act;
            setWillNotDraw(false);
            setOrientation(VERTICAL);
            cornerRadius = act.dp(18);
            touchSlop = ViewConfiguration.get(act).getScaledTouchSlop();
            borderP.setStyle(Paint.Style.STROKE);
            borderP.setStrokeWidth(act.dp(1.1f));
            borderP.setColor(0xFF282D38);
            topSpecP.setStyle(Paint.Style.STROKE);
            topSpecP.setStrokeWidth(act.dp(1.2f));
            topSpecP.setStrokeCap(Paint.Cap.ROUND);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
                    }
                });
                setClipToOutline(true);
            }
            applyAccentTint(cardAccent);
        }

        private boolean isOffCenterCard() {
            if (act.gameCarousel == null) return false;
            int pos = act.gameCarousel.getChildAdapterPosition(this);
            return pos != RecyclerView.NO_POSITION && pos != act.selectedGameIdx;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && isOffCenterCard()) {
                downX = ev.getX();
                downY = ev.getY();
                return true;
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (isOffCenterCard()) {
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downX = ev.getX();
                    downY = ev.getY();
                    return true;
                }
                if (action == MotionEvent.ACTION_UP) {
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (Math.hypot(dx, dy) <= touchSlop && act.gameCarousel != null) {
                        int pos = act.gameCarousel.getChildAdapterPosition(this);
                        if (pos != RecyclerView.NO_POSITION) {
                            HapticFeedback.tap(this);
                            act.gameCarousel.smoothScrollToPosition(pos);
                        }
                    }
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }

        private void applyAccentTint(int color) {
            borderP.setColor(act.mixColor(0xFF242833, color, 0.28f));
            int opaque = (color & 0x00FFFFFF) | 0xFF000000;
            PorterDuffColorFilter cf = new PorterDuffColorFilter(opaque, PorterDuff.Mode.SRC_IN);
            washTintP.setColorFilter(cf);
            topSpecP.setColorFilter(cf);
        }

        void setCardAccent(int color) {
            if (this.cardAccent == color) return;
            this.cardAccent = color;
            applyAccentTint(color);
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            float ins = borderP.getStrokeWidth() * 0.5f;
            borderRect.set(ins, ins, w - ins, h - ins);
            washBaseP.setShader(new LinearGradient(
                0f, 0f, w, h,
                new int[]{0xF5161A23, 0xF511141B, 0xFA0B0D11},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            washTintP.setShader(new LinearGradient(
                0f, 0f, w, h,
                new int[]{0x29FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.52f}, Shader.TileMode.CLAMP));
            float specL = cornerRadius + act.dp(6);
            float specR = Math.max(specL + 1f, w - cornerRadius - act.dp(6));
            float specY = ins + act.dp(0.6f);
            topSpecP.setShader(new LinearGradient(
                specL, specY, specR, specY,
                new int[]{0x00FFFFFF, 0x68FFFFFF, 0x68FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.22f, 0.78f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            canvas.drawRect(0, 0, w, h, washBaseP);
            canvas.drawRect(0, 0, w, h, washTintP);
            super.dispatchDraw(canvas);
            float ins = borderP.getStrokeWidth() * 0.5f;
            float innerR = Math.max(0f, cornerRadius - ins);
            canvas.drawRoundRect(borderRect, innerR, innerR, borderP);
            float specL = cornerRadius + act.dp(6);
            float specR = w - cornerRadius - act.dp(6);
            if (specR > specL) {
                canvas.drawLine(specL, ins + act.dp(0.6f), specR, ins + act.dp(0.6f), topSpecP);
            }
        }
    }


    static final class TeleGaugeView extends View {
        private final Paint cardP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint segIdleP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint segFillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint valP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint lblP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final RectF segRect = new RectF();
        private float displayProgress = 0f;
        private int displayColor = 0xFF38BDF8;
        private String valueText = "--";
        private String subText;
        private int alertLevel = 0;
        private float alertPulse = 0f;
        private ValueAnimator valueAnim;
        private ValueAnimator pulseAnim;

        private final GameSpaceActivity act;
        TeleGaugeView(GameSpaceActivity act, String label) {
            super(act);
            this.act = act;
            this.subText = label;
            cardP.setStyle(Paint.Style.FILL);
            cardP.setColor(0xFF14171D);

            strokeP.setStyle(Paint.Style.STROKE);
            strokeP.setStrokeWidth(act.dp(1.0f));
            strokeP.setColor(0xFF262B35);

            segIdleP.setStyle(Paint.Style.FILL);
            segIdleP.setColor(0xFF252A34);

            segFillP.setStyle(Paint.Style.FILL);
            segFillP.setColor(displayColor);

            valP.setColor(GameSpaceActivity.COL_TEXT);
            valP.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10.5f, getResources().getDisplayMetrics()));
            valP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            valP.setFontFeatureSettings("tnum");
            valP.setTextAlign(Paint.Align.LEFT);

            lblP.setColor(GameSpaceActivity.COL_MUTED);
            lblP.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 7.5f, getResources().getDisplayMetrics()));
            lblP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            lblP.setTextAlign(Paint.Align.RIGHT);
        }

        void update(float frac, String val, String sub, int alert) {
            final float targetProg = Math.max(0f, Math.min(1f, frac));
            final int targetColor = alert >= 2 ? 0xFFF43F5E : (alert == 1 ? 0xFFF59E0B : 0xFF38BDF8);
            this.valueText = val != null ? val : "--";
            this.subText = sub != null ? sub : "";
            this.alertLevel = alert;

            if (valueAnim != null) {
                valueAnim.cancel();
                valueAnim = null;
            }
            final float startProg = displayProgress;
            final int startColor = displayColor;
            valueAnim = ValueAnimator.ofFloat(0f, 1f);
            valueAnim.setDuration(260L);
            valueAnim.setInterpolator(GameSpaceActivity.SMOOTH_OUT);
            valueAnim.addUpdateListener(va -> {
                float f = (Float) va.getAnimatedValue();
                displayProgress = startProg + (targetProg - startProg) * f;
                displayColor = act.mixColorHsv(startColor, targetColor, f);
                segFillP.setColor(displayColor);
                invalidate();
            });
            valueAnim.start();

            if (alertLevel >= 1) {
                if (pulseAnim == null) {
                    pulseAnim = ValueAnimator.ofFloat(0f, 1f);
                    pulseAnim.setDuration(720L);
                    pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
                    pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
                    pulseAnim.setInterpolator(GameSpaceActivity.SMOOTH_OUT);
                    pulseAnim.addUpdateListener(va -> {
                        alertPulse = (Float) va.getAnimatedValue();
                        invalidate();
                    });
                    pulseAnim.start();
                }
            } else {
                if (pulseAnim != null) {
                    pulseAnim.cancel();
                    pulseAnim = null;
                }
                alertPulse = 0f;
            }
            invalidate();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (valueAnim != null) {
                valueAnim.cancel();
                valueAnim = null;
            }
            if (pulseAnim != null) {
                pulseAnim.cancel();
                pulseAnim = null;
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float ins = strokeP.getStrokeWidth() * 0.5f + act.dp(0.2f);
            cardRect.set(ins, ins, w - ins, h - ins);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (cardRect.width() <= 8f) return;
            float r = act.dp(8f);
            canvas.drawRoundRect(cardRect, r, r, cardP);
            if (alertLevel >= 1) {
                int alertBase = alertLevel >= 2 ? 0xFFF43F5E : 0xFFF59E0B;
                strokeP.setColor(act.mixColor(0xFF262B35, alertBase, 0.35f + 0.50f * alertPulse));
            } else {
                strokeP.setColor(0xFF262B35);
            }
            canvas.drawRoundRect(cardRect, r, r, strokeP);

            float padH = act.dp(6f);
            float barLeft = cardRect.left + padH;
            float barRight = cardRect.right - padH;
            float barW = Math.max(8f, barRight - barLeft);

            Paint.FontMetrics valFm = valP.getFontMetrics();
            float topBandBottom = cardRect.bottom - act.dp(12f);
            float topBandCenter = (cardRect.top + act.dp(3f) + topBandBottom) * 0.5f;
            float valBaseY = topBandCenter - (valFm.ascent + valFm.descent) * 0.5f;
            float valW = valP.measureText(valueText);
            canvas.drawText(valueText, barLeft, valBaseY, valP);

            float availSubW = barW - valW - act.dp(3f);
            if (availSubW > act.dp(8f) && !subText.isEmpty()) {
                CharSequence fitSub = TextUtils.ellipsize(subText, lblP, availSubW, TextUtils.TruncateAt.END);
                Paint.FontMetrics lblFm = lblP.getFontMetrics();
                float lblBaseY = topBandCenter - (lblFm.ascent + lblFm.descent) * 0.5f;
                canvas.drawText(fitSub, 0, fitSub.length(), barRight, lblBaseY, lblP);
            }

            int segs = 8;
            float gap = act.dp(2f);
            float segW = (barW - gap * (segs - 1)) / segs;
            float barTop = cardRect.bottom - act.dp(9.5f);
            float barBot = cardRect.bottom - act.dp(5f);
            int active = Math.round(displayProgress * segs);
            if (displayProgress > 0.01f && active == 0) active = 1;
            float sr = act.dp(1.5f);
            for (int i = 0; i < segs; i++) {
                float sx = barLeft + i * (segW + gap);
                segRect.set(sx, barTop, sx + segW, barBot);
                canvas.drawRoundRect(segRect, sr, sr, i < active ? segFillP : segIdleP);
            }
        }
    }


    static final class TeleSparklineView extends View {
        private final float[] samples = new float[24];
        private int count = 0;
        private final Paint gridP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lineP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint metricLblP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private String metricLabel = "CPU";
        private int activeColor = 0xFF38BDF8;
        private float pulseFrac = 0f;
        private ValueAnimator dotPulseAnim;

        private final GameSpaceActivity act;
        TeleSparklineView(GameSpaceActivity act) {
            super(act);
            this.act = act;
            gridP.setColor(0x22D0D7E2);
            gridP.setStrokeWidth(act.dp(0.7f));
            lineP.setStyle(Paint.Style.STROKE);
            lineP.setStrokeWidth(act.dp(1.6f));
            lineP.setStrokeCap(Paint.Cap.ROUND);
            lineP.setStrokeJoin(Paint.Join.ROUND);
            fillP.setStyle(Paint.Style.FILL);
            dotP.setStyle(Paint.Style.FILL);
            dotP.setColor(0xFFFFFFFF);
            haloP.setStyle(Paint.Style.FILL);
            metricLblP.setColor(GameSpaceActivity.COL_MUTED);
            metricLblP.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 6.8f, getResources().getDisplayMetrics()));
            metricLblP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            metricLblP.setLetterSpacing(0.06f);
            applyMetricColor(activeColor);
        }

        private void applyMetricColor(int color) {
            activeColor = color;
            lineP.setColor(color);
            fillP.setColorFilter(new PorterDuffColorFilter((color & 0x00FFFFFF) | 0xFF000000, PorterDuff.Mode.SRC_IN));
            haloP.setColor(color);
        }

        void pushSample(float v, int alert, String label) {
            float clamped = Math.max(0.05f, Math.min(1f, v));
            if (count < samples.length) {
                samples[count++] = clamped;
            } else {
                System.arraycopy(samples, 1, samples, 0, samples.length - 1);
                samples[samples.length - 1] = clamped;
            }
            if (label != null && !label.isEmpty()) {
                metricLabel = label;
            }
            int nextColor = alert >= 2 ? 0xFFF43F5E : (alert == 1 ? 0xFFF59E0B : 0xFF38BDF8);
            if (nextColor != activeColor) {
                applyMetricColor(nextColor);
            }
            if (dotPulseAnim != null) {
                dotPulseAnim.cancel();
            }
            dotPulseAnim = ValueAnimator.ofFloat(0f, 1f);
            dotPulseAnim.setDuration(550L);
            dotPulseAnim.setInterpolator(GameSpaceActivity.SMOOTH_OUT);
            dotPulseAnim.addUpdateListener(va -> {
                pulseFrac = (Float) va.getAnimatedValue();
                invalidate();
            });
            dotPulseAnim.start();
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            float padY = act.dp(4f);
            fillP.setShader(new LinearGradient(
                0f, padY, 0f, h - padY,
                new int[]{0x42FFFFFF, 0x00FFFFFF},
                null, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (dotPulseAnim != null) {
                dotPulseAnim.cancel();
                dotPulseAnim = null;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 4 || h <= 4) return;
            float padY = act.dp(4f);
            float padR = act.dp(3f);
            float usableH = h - padY * 2f;
            canvas.drawLine(0f, h * 0.5f, w, h * 0.5f, gridP);
            canvas.drawLine(0f, h - padY, w, h - padY, gridP);

            Paint.FontMetrics lfm = metricLblP.getFontMetrics();
            canvas.drawText(metricLabel, act.dp(1f), -lfm.ascent + act.dp(0.5f), metricLblP);

            if (count < 2) return;
            linePath.reset();
            fillPath.reset();
            float usableW = Math.max(4f, w - padR);
            float stepX = usableW / (float) (samples.length - 1);
            float startX = usableW - (count - 1) * stepX;
            float prevX = startX;
            float prevY = (h - padY) - samples[0] * usableH;
            linePath.moveTo(prevX, prevY);
            fillPath.moveTo(prevX, h - padY);
            fillPath.lineTo(prevX, prevY);

            for (int i = 1; i < count; i++) {
                float x = startX + i * stepX;
                float y = (h - padY) - samples[i] * usableH;
                float cx = (prevX + x) * 0.5f;
                linePath.cubicTo(cx, prevY, cx, y, x, y);
                fillPath.cubicTo(cx, prevY, cx, y, x, y);
                prevX = x;
                prevY = y;
            }
            fillPath.lineTo(prevX, h - padY);
            fillPath.close();
            canvas.drawPath(fillPath, fillP);
            canvas.drawPath(linePath, lineP);

            float haloR = act.dp(2.2f) + act.dp(3.4f) * pulseFrac;
            haloP.setAlpha(Math.round(130f * (1f - pulseFrac)));
            canvas.drawCircle(prevX, prevY, haloR, haloP);
            canvas.drawCircle(prevX, prevY, act.dp(2.0f), dotP);
        }
    }
}
