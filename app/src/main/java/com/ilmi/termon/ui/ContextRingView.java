package com.ilmi.termon.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import androidx.core.content.ContextCompat;
import com.ilmi.termon.R;

public class ContextRingView extends View {
    private static final int COL_WARN = 0xFFD97706;
    private static final int COL_HIGH = 0xFFDC2626;
    private static final String[] PCT_LABELS = new String[100];
    static {
        for (int i = 0; i < 100; i++) PCT_LABELS[i] = String.valueOf(i);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private final float density;
    private final int colorActiveNormal;
    private final int colorTextIdle;
    private final int colorTextActive;

    private float animatedPct = 0f;
    private int targetPct = 0;
    private ValueAnimator animator;

    public ContextRingView(Context context) {
        this(context, null);
    }

    public ContextRingView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ContextRingView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.density = context.getResources().getDisplayMetrics().density;
        int strokeCol = ContextCompat.getColor(context, R.color.stroke);
        this.colorActiveNormal = ContextCompat.getColor(context, R.color.text);
        this.colorTextIdle = ContextCompat.getColor(context, R.color.text_secondary);
        this.colorTextActive = ContextCompat.getColor(context, R.color.text);

        float strokeW = 1.8f * density;
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(strokeW);
        trackPaint.setColor(strokeCol);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(strokeW);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(colorActiveNormal);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 7.8f, context.getResources().getDisplayMetrics()));
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setFontFeatureSettings("tnum");
        textPaint.setColor(colorTextIdle);

        setClickable(true);
        setFocusable(true);
        setContentDescription("Context window 0%");
    }

    public void setPercent(int pct, boolean animate) {
        int clamped = Math.max(0, Math.min(100, pct));
        if (clamped == targetPct && (animator == null || !animator.isRunning())) {
            if (Math.abs(animatedPct - clamped) < 0.1f) {
                updateColors(clamped);
                invalidate();
                return;
            }
        }
        targetPct = clamped;
        updateColors(clamped);
        setContentDescription("Context window " + clamped + "%");

        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (animate && AnimationHelper.animationsEnabled() && isAttachedToWindow()) {
            animator = ValueAnimator.ofFloat(animatedPct, clamped);
            animator.setDuration(180L);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                animatedPct = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            animatedPct = clamped;
            invalidate();
        }
    }

    private void updateColors(int pct) {
        int activeColor;
        if (pct >= 85) {
            activeColor = COL_HIGH;
        } else if (pct >= 65) {
            activeColor = COL_WARN;
        } else {
            activeColor = colorActiveNormal;
        }
        arcPaint.setColor(activeColor);
        if (pct >= 65) {
            textPaint.setColor(activeColor);
        } else {
            textPaint.setColor(pct > 0 ? colorTextActive : colorTextIdle);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float ringSize = 22f * density;
        float availW = Math.max(0f, w - getPaddingLeft() - getPaddingRight());
        float availH = Math.max(0f, h - getPaddingTop() - getPaddingBottom());
        float diam = Math.min(ringSize, Math.min(availW, availH));
        if (diam <= 0f) diam = ringSize;
        float halfStroke = arcPaint.getStrokeWidth() * 0.5f;
        float cx = getPaddingLeft() + availW * 0.5f;
        float cy = getPaddingTop() + availH * 0.5f;
        float r = Math.max(2f, (diam * 0.5f) - halfStroke);
        arcRect.set(cx - r, cy - r, cx + r, cy + r);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (arcRect.isEmpty()) return;
        canvas.drawOval(arcRect, trackPaint);
        float sweep = (Math.max(0f, Math.min(100f, animatedPct)) / 100f) * 360f;
        if (sweep >= 2f) {
            canvas.drawArc(arcRect, -90f, sweep, false, arcPaint);
        }
        int shown = Math.max(0, Math.min(99, Math.round(animatedPct)));
        float textY = arcRect.centerY() - ((textPaint.descent() + textPaint.ascent()) * 0.5f);
        canvas.drawText(PCT_LABELS[shown], arcRect.centerX(), textY, textPaint);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }
}
