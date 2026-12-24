package com.ilmi.termon.ui;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.ilmi.termon.R;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.util.ArrayList;
import java.util.List;

public class BottomSheetHelper {
    public interface OnOptionSelected {
        void onSelect(int index);
    }

    public interface OnTextSubmitted {
        void onSubmit(String text);
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    private static int withAlpha(int col, int alpha) {
        return (col & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    public static boolean isContextAlive(Context ctx) {
        if (ctx == null) return false;
        Context cur = ctx;
        while (cur instanceof ContextWrapper) {
            if (cur instanceof Activity) {
                Activity act = (Activity) cur;
                return !act.isFinishing() && !act.isDestroyed();
            }
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return true;
    }

    private static BottomSheetDialog createStyledDialog(Context ctx, LinearLayout container) {
        return createStyledDialog(ctx, container, null);
    }

    private static BottomSheetDialog createStyledDialog(Context ctx, LinearLayout container, Runnable onShowExtra) {
        BottomSheetDialog dialog = new BottomSheetDialog(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundResource(R.drawable.sheet_bg);
        int padH = dp(ctx, 20);
        container.setPadding(padH, dp(ctx, 12), padH, dp(ctx, 24));

        View handle = new View(ctx);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(ctx, 16);
        handle.setLayoutParams(hlp);
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(ctx, 4));
        hbg.setColor(ContextCompat.getColor(ctx, R.color.stroke));
        handle.setBackground(hbg);
        container.addView(handle);

        final int basePadBottom = dp(ctx, 24);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(container, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.ime());
            v.setPadding(padH, dp(ctx, 12), padH, basePadBottom + bars.bottom);
            return insets;
        });
        dialog.setContentView(container);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnShowListener(d -> {
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                bottomSheet.setBackgroundColor(Color.TRANSPARENT);
            }
            AnimationHelper.attachInteractiveTree(container);
            if (onShowExtra != null) {
                onShowExtra.run();
            }
        });
        return dialog;
    }

    public static void applyTransparentHost(BottomSheetDialog dialog) {
        if (dialog == null) return;
        dialog.setOnShowListener(d -> {
            try {
                FrameLayout bs = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
                if (bs != null) {
                    bs.setBackgroundColor(Color.TRANSPARENT);
                    com.google.android.material.bottomsheet.BottomSheetBehavior<FrameLayout> beh =
                        com.google.android.material.bottomsheet.BottomSheetBehavior.from(bs);
                    beh.setSkipCollapsed(true);
                    beh.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
                }
            } catch (Throwable ignored) {}
        });
    }


    public static void applyExpandableSheet(BottomSheetDialog dialog, View root) {
        if (dialog == null || root == null) return;
        Context ctx = root.getContext();
        final int cardColor = ContextCompat.getColor(ctx, R.color.card);
        final float maxRadius = dp(ctx, 24);
        final float[] radii = new float[]{maxRadius, maxRadius, maxRadius, maxRadius, 0f, 0f, 0f, 0f};
        final GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(cardColor);
        sheetBg.setCornerRadii(radii);
        root.setBackground(sheetBg);

        final int origL = root.getPaddingLeft();
        final int origT = root.getPaddingTop();
        final int origR = root.getPaddingRight();
        final int origB = root.getPaddingBottom();
        final int[] statusBarTop = {0};
        final int[] navBarBottom = {0};
        final int[] imeBottom = {0};
        final int[] lastExtraTop = {-1};
        final int[] lastNavBottom = {-1};
        final int[] lastRadiusPx = {-1};
        final float[] lastSlideOffset = {0f};
        final com.google.android.material.bottomsheet.BottomSheetBehavior<FrameLayout>[] behRef = new com.google.android.material.bottomsheet.BottomSheetBehavior[1];

        final Runnable applyInsetsAndCorners = () -> {
            float t = Math.max(0f, Math.min(1f, lastSlideOffset[0]));
            float r = maxRadius * (1f - t);
            int rPx = Math.round(r);
            if (rPx != lastRadiusPx[0]) {
                lastRadiusPx[0] = rPx;
                radii[0] = r;
                radii[1] = r;
                radii[2] = r;
                radii[3] = r;
                sheetBg.setCornerRadii(radii);
            }
            int extraTop = Math.round(statusBarTop[0] * t);
            int bottomPad = Math.max(navBarBottom[0], imeBottom[0]);
            if (extraTop != lastExtraTop[0] || bottomPad != lastNavBottom[0]) {
                lastExtraTop[0] = extraTop;
                lastNavBottom[0] = bottomPad;
                root.setPadding(origL, origT + extraTop, origR, origB + bottomPad + dp(ctx, 8));
            }
        };

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets sysBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            androidx.core.graphics.Insets ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
            statusBarTop[0] = sysBars.top;
            navBarBottom[0] = sysBars.bottom;
            imeBottom[0] = ime.bottom;
            if (ime.bottom > 0 && behRef[0] != null
                && behRef[0].getState() != com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED) {
                root.post(() -> { if (behRef[0] != null) behRef[0].setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED); });
            }
            applyInsetsAndCorners.run();
            return androidx.core.view.WindowInsetsCompat.CONSUMED;
        });

        android.view.Window w = dialog.getWindow();
        if (w != null) {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(cardColor);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
            boolean isLightCard = androidx.core.graphics.ColorUtils.calculateLuminance(cardColor) > 0.5;
            androidx.core.view.WindowInsetsControllerCompat ic =
                androidx.core.view.WindowCompat.getInsetsController(w, w.getDecorView());
            if (ic != null) {
                ic.setAppearanceLightStatusBars(isLightCard);
                ic.setAppearanceLightNavigationBars(isLightCard);
            }
        }

        dialog.setOnShowListener(d -> {
            try {
                View containerV = dialog.findViewById(com.google.android.material.R.id.container);
                if (containerV != null) containerV.setFitsSystemWindows(false);
                View coordV = dialog.findViewById(com.google.android.material.R.id.coordinator);
                if (coordV != null) coordV.setFitsSystemWindows(false);
                FrameLayout bs = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
                if (bs != null) {
                    bs.setFitsSystemWindows(false);
                    bs.setBackgroundColor(Color.TRANSPARENT);
                    ViewGroup.LayoutParams bslp = bs.getLayoutParams();
                    if (bslp != null) {
                        bslp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                        bs.setLayoutParams(bslp);
                    }
                    ViewGroup.LayoutParams rlp = root.getLayoutParams();
                    if (rlp != null) {
                        rlp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                        root.setLayoutParams(rlp);
                    }
                    final com.google.android.material.bottomsheet.BottomSheetBehavior<FrameLayout> beh =
                        com.google.android.material.bottomsheet.BottomSheetBehavior.from(bs);
                    behRef[0] = beh;
                    beh.setFitToContents(false);
                    beh.setHalfExpandedRatio(0.58f);
                    beh.setSkipCollapsed(true);
                    beh.addBottomSheetCallback(new com.google.android.material.bottomsheet.BottomSheetBehavior.BottomSheetCallback() {
                        @Override
                        public void onStateChanged(View bottomSheet, int newState) {
                            if (newState == com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED) {
                                lastSlideOffset[0] = 1f;
                                applyInsetsAndCorners.run();
                            } else if (newState == com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HALF_EXPANDED) {
                                lastSlideOffset[0] = 0f;
                                applyInsetsAndCorners.run();
                            }
                        }

                        @Override
                        public void onSlide(View bottomSheet, float slideOffset) {
                            float normalized = (slideOffset - 0.15f) / 0.85f;
                            if (normalized < 0f) normalized = 0f;
                            if (normalized > 1f) normalized = 1f;
                            lastSlideOffset[0] = normalized;
                            applyInsetsAndCorners.run();
                        }
                    });
                    beh.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HALF_EXPANDED);
                }
                androidx.core.view.ViewCompat.requestApplyInsets(root);
            } catch (Throwable ignored) {}
        });
    }

    public static void applyFullScreenSheet(BottomSheetDialog dialog, View root) {
        if (dialog == null || root == null) return;
        Context ctx = root.getContext();
        int cardColor = ContextCompat.getColor(ctx, R.color.card);
        root.setBackgroundColor(cardColor);
        final int origL = root.getPaddingLeft();
        final int origT = root.getPaddingTop();
        final int origR = root.getPaddingRight();
        final int origB = root.getPaddingBottom();
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.ime()
            );
            v.setPadding(origL, origT + bars.top, origR, origB + bars.bottom);
            return insets;
        });
        android.view.Window w = dialog.getWindow();
        if (w != null) {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(cardColor);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
            boolean isLightCard = androidx.core.graphics.ColorUtils.calculateLuminance(cardColor) > 0.5;
            androidx.core.view.WindowInsetsControllerCompat ic =
                androidx.core.view.WindowCompat.getInsetsController(w, w.getDecorView());
            if (ic != null) {
                ic.setAppearanceLightStatusBars(isLightCard);
                ic.setAppearanceLightNavigationBars(isLightCard);
            }
        }
        dialog.setOnShowListener(d -> {
            try {
                View containerV = dialog.findViewById(com.google.android.material.R.id.container);
                if (containerV != null) containerV.setFitsSystemWindows(false);
                View coordV = dialog.findViewById(com.google.android.material.R.id.coordinator);
                if (coordV != null) coordV.setFitsSystemWindows(false);
                FrameLayout bs = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
                if (bs != null) {
                    bs.setFitsSystemWindows(false);
                    bs.setBackgroundColor(Color.TRANSPARENT);
                    ViewGroup.LayoutParams bslp = bs.getLayoutParams();
                    if (bslp != null) {
                        bslp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                        bs.setLayoutParams(bslp);
                    }
                    ViewGroup.LayoutParams rlp = root.getLayoutParams();
                    if (rlp != null) {
                        rlp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                        root.setLayoutParams(rlp);
                    }
                    com.google.android.material.bottomsheet.BottomSheetBehavior<FrameLayout> beh =
                        com.google.android.material.bottomsheet.BottomSheetBehavior.from(bs);
                    beh.setSkipCollapsed(true);
                    beh.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
                    bs.post(() -> {
                        try { beh.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED); } catch (Throwable ignored) {}
                    });
                }
                androidx.core.view.ViewCompat.requestApplyInsets(root);
            } catch (Throwable ignored) {}
        });
    }

    public static void showOptions(Context ctx, String title, String subtitle, String[] options, int selectedIndex, OnOptionSelected callback) {
        if (!isContextAlive(ctx)) return;
        LinearLayout root = new LinearLayout(ctx);
        final List<View> rows = new ArrayList<>();
        BottomSheetDialog dialog = createStyledDialog(ctx, root, () -> {
            if (!AnimationHelper.animationsEnabled()) return;
            for (int i = 0; i < rows.size(); i++) {
                View row = rows.get(i);
                row.animate().cancel();
                row.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(Math.min(i, 6) * 20L)
                    .setDuration(180L)
                    .setInterpolator(AnimationHelper.EASE_OUT)
                    .start();
            }
        });

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        root.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(ctx);
            tvSub.setText(subtitle);
            tvSub.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 4);
            slp.bottomMargin = dp(ctx, 14);
            tvSub.setLayoutParams(slp);
            root.addView(tvSub);
        } else {
            View sp = new View(ctx);
            sp.setLayoutParams(new LinearLayout.LayoutParams(1, dp(ctx, 14)));
            root.addView(sp);
        }

        int cardBg = ContextCompat.getColor(ctx, R.color.card2);
        int accent = ContextCompat.getColor(ctx, R.color.accent);
        int textCol = ContextCompat.getColor(ctx, R.color.text);
        int textSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int strokeCol = ContextCompat.getColor(ctx, R.color.stroke);

        LinearLayout groupCard = new LinearLayout(ctx);
        groupCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable groupBg = new GradientDrawable();
        groupBg.setCornerRadius(dp(ctx, 18));
        groupBg.setColor(cardBg);
        groupBg.setStroke(dp(ctx, 1), strokeCol);
        groupCard.setBackground(groupBg);
        groupCard.setClipToOutline(true);

        boolean hasSelection = selectedIndex >= 0;
        boolean animateRows = AnimationHelper.animationsEnabled();
        float rowDy = dp(ctx, 6);

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean active = (i == selectedIndex);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14));
            if (active) {
                row.setBackgroundColor(withAlpha(accent, 24));
            }

            TextView tvOpt = new TextView(ctx);
            tvOpt.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tvOpt.setText(options[i]);
            tvOpt.setTextColor(active ? accent : textCol);
            tvOpt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvOpt.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            row.addView(tvOpt);

            if (hasSelection) {
                FrameLayout radio = new FrameLayout(ctx);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20));
                rlp.leftMargin = dp(ctx, 12);
                radio.setLayoutParams(rlp);
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setColor(Color.TRANSPARENT);
                ring.setStroke(dp(ctx, 2), active ? accent : strokeCol);
                radio.setBackground(ring);
                if (active) {
                    View dot = new View(ctx);
                    FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(ctx, 10), dp(ctx, 10));
                    dlp.gravity = Gravity.CENTER;
                    dot.setLayoutParams(dlp);
                    GradientDrawable dbg = new GradientDrawable();
                    dbg.setShape(GradientDrawable.OVAL);
                    dbg.setColor(accent);
                    dot.setBackground(dbg);
                    radio.addView(dot);
                }
                row.addView(radio);
            } else {
                TextView chev = new TextView(ctx);
                chev.setText("›");
                chev.setTextColor(textSec);
                chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.leftMargin = dp(ctx, 10);
                chev.setLayoutParams(clp);
                row.addView(chev);
            }

            AnimationHelper.attachPressScale(row);
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                dialog.dismiss();
                if (callback != null) callback.onSelect(idx);
            });

            if (animateRows) {
                row.setAlpha(0f);
                row.setTranslationY(rowDy);
            }
            rows.add(row);
            groupCard.addView(row);

            if (i < options.length - 1) {
                View div = new View(ctx);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1));
                dlp.leftMargin = dp(ctx, 16);
                dlp.rightMargin = dp(ctx, 16);
                div.setLayoutParams(dlp);
                div.setBackgroundColor(withAlpha(strokeCol, 150));
                groupCard.addView(div);
            }
        }

        if (options.length > 6) {
            androidx.core.widget.NestedScrollView sv = new androidx.core.widget.NestedScrollView(ctx);
            sv.setVerticalScrollBarEnabled(false);
            int maxH = Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.55f);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));
            sv.addView(groupCard);
            root.addView(sv);
        } else {
            root.addView(groupCard);
        }

        try { dialog.show(); } catch (Throwable ignored) {}
    }

    public static void showConfirm(Context ctx, String title, String message, String positiveText, boolean destructive, Runnable onConfirm) {
        if (!isContextAlive(ctx)) return;
        LinearLayout root = new LinearLayout(ctx);
        BottomSheetDialog dialog = createStyledDialog(ctx, root);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        root.addView(tvTitle);

        if (message != null && !message.isEmpty()) {
            final int maxH = Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.48f);
            androidx.core.widget.NestedScrollView sv = new androidx.core.widget.NestedScrollView(ctx) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
                }
            };
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 6);
            slp.bottomMargin = dp(ctx, 18);
            sv.setLayoutParams(slp);
            TextView tvMsg = new TextView(ctx);
            tvMsg.setText(message);
            tvMsg.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            sv.addView(tvMsg, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(sv);
        }

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setBaselineAligned(false);

        MaterialButton btnCancel = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btnCancel.setText(Lang.t(ctx, "Cancel", "Batal"));
        btnCancel.setAllCaps(false);
        btnCancel.setMaxLines(1);
        btnCancel.setCornerRadius(dp(ctx, 14));
        btnCancel.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        btnCancel.setStrokeColor(ContextCompat.getColorStateList(ctx, R.color.stroke));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(ctx, 46), 1f);
        clp.rightMargin = dp(ctx, 6);
        btnCancel.setLayoutParams(clp);
        AnimationHelper.attachPressScale(btnCancel);
        btnCancel.setOnClickListener(v -> dialog.dismiss());

        MaterialButton btnOk = new MaterialButton(ctx);
        btnOk.setText(positiveText);
        btnOk.setAllCaps(false);
        btnOk.setMaxLines(1);
        btnOk.setCornerRadius(dp(ctx, 14));
        btnOk.setBackgroundTintList(ContextCompat.getColorStateList(ctx, destructive ? R.color.red : R.color.accent));
        btnOk.setTextColor(ContextCompat.getColor(ctx, destructive ? R.color.on_error : R.color.bg));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, dp(ctx, 46), 1f);
        olp.leftMargin = dp(ctx, 6);
        btnOk.setLayoutParams(olp);
        AnimationHelper.attachPressScale(btnOk);
        btnOk.setOnClickListener(v -> {
            if (destructive) HapticFeedback.reject(v);
            else HapticFeedback.tap(v);
            dialog.dismiss();
            if (onConfirm != null) onConfirm.run();
        });

        boolean infoOnly = (onConfirm == null);
        if (!infoOnly) {
            actions.addView(btnCancel);
        } else {
            olp.leftMargin = 0;
            btnOk.setLayoutParams(olp);
        }
        actions.addView(btnOk);
        root.addView(actions);
        try { dialog.show(); } catch (Throwable ignored) {}
    }

    public static void showInput(Context ctx, String title, String subtitle, String hint, String positiveText, OnTextSubmitted callback) {
        showInputWithValue(ctx, title, subtitle, hint, "", positiveText, callback);
    }

    public static void showInputWithValue(Context ctx, String title, String subtitle, String hint, String initialValue, String positiveText, OnTextSubmitted callback) {
        if (!isContextAlive(ctx)) return;
        LinearLayout root = new LinearLayout(ctx);
        BottomSheetDialog dialog = createStyledDialog(ctx, root);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        root.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(ctx);
            tvSub.setText(subtitle);
            tvSub.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 4);
            tvSub.setLayoutParams(slp);
            root.addView(tvSub);
        }

        EditText input = new EditText(ctx);
        input.setHint(hint);
        if (initialValue != null && !initialValue.isEmpty()) {
            input.setText(initialValue);
            input.setSelection(initialValue.length());
        }
        input.setHintTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
        input.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setSingleLine(true);
        input.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        GradientDrawable ibg = new GradientDrawable();
        ibg.setCornerRadius(dp(ctx, 14));
        ibg.setColor(ContextCompat.getColor(ctx, R.color.card2));
        ibg.setStroke(dp(ctx, 1), ContextCompat.getColor(ctx, R.color.stroke));
        input.setBackground(ibg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(ctx, 14);
        ilp.bottomMargin = dp(ctx, 16);
        input.setLayoutParams(ilp);
        root.addView(input);

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setBaselineAligned(false);

        MaterialButton btnCancel = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btnCancel.setText(Lang.t(ctx, "Cancel", "Batal"));
        btnCancel.setAllCaps(false);
        btnCancel.setMaxLines(1);
        btnCancel.setCornerRadius(dp(ctx, 14));
        btnCancel.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        btnCancel.setStrokeColor(ContextCompat.getColorStateList(ctx, R.color.stroke));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(ctx, 46), 1f);
        clp.rightMargin = dp(ctx, 6);
        btnCancel.setLayoutParams(clp);
        AnimationHelper.attachPressScale(btnCancel);
        btnCancel.setOnClickListener(v -> dialog.dismiss());

        MaterialButton btnOk = new MaterialButton(ctx);
        btnOk.setText(positiveText);
        btnOk.setAllCaps(false);
        btnOk.setMaxLines(1);
        btnOk.setCornerRadius(dp(ctx, 14));
        btnOk.setBackgroundTintList(ContextCompat.getColorStateList(ctx, R.color.accent));
        btnOk.setTextColor(ContextCompat.getColor(ctx, R.color.bg));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, dp(ctx, 46), 1f);
        olp.leftMargin = dp(ctx, 6);
        btnOk.setLayoutParams(olp);
        AnimationHelper.attachPressScale(btnOk);
        btnOk.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            String val = input.getText().toString().trim();
            dialog.dismiss();
            if (callback != null && !val.isEmpty()) callback.onSubmit(val);
        });

        actions.addView(btnCancel);
        actions.addView(btnOk);
        root.addView(actions);

        try { dialog.show(); } catch (Throwable ignored) {}
    }
}
