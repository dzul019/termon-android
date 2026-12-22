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

final class GameSpacePresetSheet {
    private final GameSpaceActivity gsAct;

    GameSpacePresetSheet(GameSpaceActivity gsAct) {
        this.gsAct = gsAct;
    }

    void openGamePresetSheet(final String pkg, final String label, final Drawable icon, final int accent, final int adapterPos) {
        if (gsAct.destroyed || gsAct.isFinishing()) return;
        if (gsAct.activePresetDialog != null && gsAct.activePresetDialog.isShowing()) {
            try { gsAct.activePresetDialog.dismiss(); } catch (Throwable ignored) {}
        }
        final BottomSheetDialog dialog = new BottomSheetDialog(gsAct);
        gsAct.activePresetDialog = dialog;
        dialog.setOnDismissListener(di -> {
            if (gsAct.activePresetDialog == dialog) gsAct.activePresetDialog = null;
        });
        final LinearLayout sheetRoot = new LinearLayout(gsAct);
        sheetRoot.setOrientation(LinearLayout.VERTICAL);
        sheetRoot.setPadding(gsAct.dp(18), gsAct.dp(10), gsAct.dp(18), gsAct.dp(18));
        sheetRoot.setBackground(gsAct.box(0xFF111318, 0xFF282D38, 18f));

        View handle = new View(gsAct);
        handle.setBackground(gsAct.box(0xFF3A4150, 0, 3f));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(gsAct.dp(38), gsAct.dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = gsAct.dp(12);
        handle.setLayoutParams(hlp);
        sheetRoot.addView(handle);

        LinearLayout header = new LinearLayout(gsAct);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hdrlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdrlp.bottomMargin = gsAct.dp(12);
        header.setLayoutParams(hdrlp);

        ImageView iv = new ImageView(gsAct);
        if (icon != null) iv.setImageDrawable(icon);
        LinearLayout.LayoutParams ivlp = new LinearLayout.LayoutParams(gsAct.dp(36), gsAct.dp(36));
        ivlp.rightMargin = gsAct.dp(10);
        iv.setLayoutParams(ivlp);
        header.addView(iv);

        LinearLayout hdrInfo = new LinearLayout(gsAct);
        hdrInfo.setOrientation(LinearLayout.VERTICAL);
        hdrInfo.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tvTitle = new TextView(gsAct);
        tvTitle.setText(label);
        tvTitle.setTextColor(GameSpaceActivity.COL_TEXT);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        hdrInfo.addView(tvTitle);
        TextView tvSub = new TextView(gsAct);
        tvSub.setText(Lang.t(gsAct, "PER-GAME CONSOLE PRESET", "PRESET KONSOL PER-GAME"));
        tvSub.setTextColor(accent);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        tvSub.setTypeface(null, Typeface.BOLD);
        tvSub.setLetterSpacing(0.10f);
        hdrInfo.addView(tvSub);
        header.addView(hdrInfo);

        TextView btnClose = new TextView(gsAct);
        btnClose.setText(Lang.t(gsAct, "Done", "Selesai"));
        btnClose.setTextColor(GameSpaceActivity.COL_TEXT);
        btnClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnClose.setTypeface(null, Typeface.BOLD);
        btnClose.setPadding(gsAct.dp(12), gsAct.dp(6), gsAct.dp(12), gsAct.dp(6));
        btnClose.setBackground(gsAct.box(GameSpaceActivity.COL_ELEVATED, GameSpaceActivity.COL_BORDER, 8f));
        btnClose.setOnClickListener(v -> dialog.dismiss());
        header.addView(btnClose);
        sheetRoot.addView(header);

        androidx.core.widget.NestedScrollView scroll = new androidx.core.widget.NestedScrollView(gsAct);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        final LinearLayout contentCol = new LinearLayout(gsAct);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentCol);
        sheetRoot.addView(scroll);

        final Runnable[] rebuildRef = new Runnable[1];
        rebuildRef[0] = () -> {
            contentCol.removeAllViews();

            TextView lblMode = makeSheetLabel(Lang.t(gsAct, "PERFORMANCE MODE", "MODE PERFORMA"));
            contentCol.addView(lblMode);
            LinearLayout presetModeRow = new LinearLayout(gsAct);
            presetModeRow.setOrientation(LinearLayout.HORIZONTAL);
            int savedMode = ShizukuBridge.getSavedGameMode(gsAct, pkg);
            int[] mVals = {-1, 1, 2, 3};
            String[] mLabels = {"Global", Lang.t(gsAct, "Cooling", "Cooling"), Lang.t(gsAct, "Balanced", "Balanced"), "Turbo"};
            int[] mIcons = {R.drawable.ic_gs_smart, R.drawable.ic_gs_cool, R.drawable.ic_gs_bal, R.drawable.ic_gs_turbo};
            int[] mSlots = {ProfileState.SLOT_SMART, ProfileState.SLOT_COOL, ProfileState.SLOT_BALANCED, ProfileState.SLOT_TURBO};
            for (int i = 0; i < 4; i++) {
                final int mv = mVals[i];
                boolean act = (savedMode == mv);
                int mAccent = ProfileState.getModeOverlayAccentColor(mSlots[i]);
                int mFill = (mAccent & 0x00FFFFFF) | 0x30000000;
                LinearLayout mp = gsAct.makeIconButton(
                    mIcons[i], mLabels[i],
                    act ? mAccent : GameSpaceActivity.COL_MUTED,
                    act ? mFill : GameSpaceActivity.COL_ELEVATED,
                    act ? mAccent : GameSpaceActivity.COL_BORDER,
                    12, 6, 8
                );
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < 3) mlp.rightMargin = gsAct.dp(6);
                mp.setLayoutParams(mlp);
                mp.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    GameSpaceAudio.playUiClick(gsAct, true);
                    ShizukuBridge.setSavedGameMode(gsAct, pkg, mv);
                    gsAct.refreshVisibleCardInPlace(adapterPos);
                    rebuildRef[0].run();
                });
                presetModeRow.addView(mp);
            }
            contentCol.addView(presetModeRow);

            boolean hasPriv = RootHandler.isRooted() || ShizukuBridge.isReady();
            boolean supRes = ShizukuBridge.supportsPerGameResolution();
            int curDispMode = ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg);
            boolean dispActive = hasPriv && curDispMode != ShizukuBridge.DISPLAY_MODE_NORMAL;
            float curRes = supRes ? ShizukuBridge.getSavedGameResolution(gsAct, pkg) : 1.0f;
            boolean resDown = supRes && curRes < 0.99f;

            contentCol.addView(makeSheetLabel(supRes ? Lang.t(gsAct, "ASPECT RATIO & RENDER RESOLUTION", "RASIO LAYAR & RESOLUSI RENDER") : Lang.t(gsAct, "ASPECT RATIO & GAME OPTIMIZATION", "RASIO LAYAR & OPTIMASI GAME")));
            LinearLayout dispRow = new LinearLayout(gsAct);
            dispRow.setOrientation(LinearLayout.HORIZONTAL);
            dispRow.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout normBtn = gsAct.makeIconButton(
                0, "Normal",
                !dispActive ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
                !dispActive ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
                !dispActive ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
                10, 10, 8
            );
            LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nblp.rightMargin = gsAct.dp(6);
            normBtn.setLayoutParams(nblp);
            normBtn.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                GameSpaceAudio.playUiClick(gsAct, false);
                ShizukuBridge.setSavedGameDisplayMode(gsAct, pkg, ShizukuBridge.DISPLAY_MODE_NORMAL);
                gsAct.committedDispMap.put(pkg, ShizukuBridge.DISPLAY_MODE_NORMAL);
                gsAct.refreshVisibleCardInPlace(adapterPos);
                rebuildRef[0].run();
            });
            dispRow.addView(normBtn);

            LinearLayout tabBtn = gsAct.makeIconButton(
                R.drawable.ic_game_res,
                hasPriv ? "iPad View" : "iPad (Shizuku/Root)",
                (dispActive && hasPriv) ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
                (dispActive && hasPriv) ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
                (dispActive && hasPriv) ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
                11, 9, 8
            );
            tabBtn.setAlpha(hasPriv ? 1f : 0.45f);
            tabBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tabBtn.setOnClickListener(v -> {
                if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                    Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root for iPad View", "Aktifkan Shizuku atau Root untuk iPad View"), Toast.LENGTH_SHORT).show();
                    return;
                }
                HapticFeedback.tap(v);
                GameSpaceAudio.playUiClick(gsAct, true);
                final float prevRes = ShizukuBridge.getSavedGameResolution(gsAct, pkg);
                final int prevDisp = ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg);
                gsAct.committedResMap.putIfAbsent(pkg, prevRes);
                gsAct.committedDispMap.putIfAbsent(pkg, prevDisp);
                ShizukuBridge.setSavedGameDisplayMode(gsAct, pkg, ShizukuBridge.DISPLAY_MODE_TABLET);
                boolean hadDownscale = supRes && prevRes < 0.99f;
                if (hadDownscale) {
                    gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().remove("res_" + pkg).apply();
                    final long gen = gsAct.nextResGen(pkg);
                    if (!gsAct.actionExecutor.isShutdown()) {
                        gsAct.actionExecutor.execute(() -> {
                            if (gsAct.destroyed || gsAct.currentResGen(pkg) != gen) return;
                            String err = ShizukuBridge.setPerGameResolutionWithVerify(gsAct, pkg, 1.0f);
                            gsAct.handler.post(() -> {
                                if (gsAct.destroyed || gsAct.isFinishing() || gsAct.isDestroyed() || gsAct.currentResGen(pkg) != gen) return;
                                if (err != null && !err.isEmpty()) {
                                    Float cResObj = gsAct.committedResMap.get(pkg);
                                    float rbRes = cResObj != null ? cResObj : prevRes;
                                    Integer cDispObj = gsAct.committedDispMap.get(pkg);
                                    int rbDisp = cDispObj != null ? cDispObj : prevDisp;
                                    if (rbRes >= 0.99f) {
                                        gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().remove("res_" + pkg).apply();
                                    } else {
                                        gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().putFloat("res_" + pkg, rbRes).apply();
                                    }
                                    ShizukuBridge.setSavedGameDisplayMode(gsAct, pkg, rbDisp);
                                    Toast.makeText(gsAct, err, Toast.LENGTH_SHORT).show();
                                } else {
                                    gsAct.committedResMap.put(pkg, 1.0f);
                                    gsAct.committedDispMap.put(pkg, ShizukuBridge.DISPLAY_MODE_TABLET);
                                }
                                gsAct.refreshVisibleCardInPlace(adapterPos);
                                rebuildRef[0].run();
                            });
                        });
                    }
                } else {
                    gsAct.committedDispMap.put(pkg, ShizukuBridge.DISPLAY_MODE_TABLET);
                }

                gsAct.refreshVisibleCardInPlace(adapterPos);
                rebuildRef[0].run();
            });
            dispRow.addView(tabBtn);
            contentCol.addView(dispRow);

            LinearLayout resOrBoostRow = new LinearLayout(gsAct);
            resOrBoostRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rblp.topMargin = gsAct.dp(6);
            resOrBoostRow.setLayoutParams(rblp);

            if (supRes) {
                float[] rVals = {1.0f, 0.75f, 0.65f, 0.50f};
                String[] rNames = {"100%", "0.75x", "0.65x", "0.50x"};
                for (int i = 0; i < rVals.length; i++) {
                    final float val = rVals[i];
                    final String rName = rNames[i];
                    boolean act = (i == 0 && curRes >= 0.99f) || (i > 0 && Math.abs(curRes - val) < 0.04f);
                    TextView rp = new TextView(gsAct);
                    rp.setText(rName);
                    rp.setTextColor(act ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED);
                    rp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                    rp.setTypeface(null, Typeface.BOLD);
                    rp.setGravity(Gravity.CENTER);
                    rp.setPadding(gsAct.dp(6), gsAct.dp(8), gsAct.dp(6), gsAct.dp(8));
                    rp.setBackground(gsAct.box(act ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED, act ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER, 7f));
                    rp.setAlpha(hasPriv ? 1f : 0.45f);
                    AnimationHelper.attachPressScale(rp);
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    if (i < 3) plp.rightMargin = gsAct.dp(5);
                    rp.setLayoutParams(plp);
                    rp.setOnClickListener(v -> {
                        if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                            Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root to change game resolution", "Aktifkan Shizuku atau Root untuk ubah resolusi game"), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        HapticFeedback.tap(v);
                        GameSpaceAudio.playUiClick(gsAct, true);
                        final float prevRes = ShizukuBridge.getSavedGameResolution(gsAct, pkg);
                        final int prevDisp = ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg);
                        gsAct.committedResMap.putIfAbsent(pkg, prevRes);
                        gsAct.committedDispMap.putIfAbsent(pkg, prevDisp);
                        if (val < 0.99f && prevDisp != ShizukuBridge.DISPLAY_MODE_NORMAL) {
                            ShizukuBridge.setSavedGameDisplayMode(gsAct, pkg, ShizukuBridge.DISPLAY_MODE_NORMAL);
                        }
                        if (val >= 0.99f) {
                            gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().remove("res_" + pkg).apply();
                        } else {
                            gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().putFloat("res_" + pkg, val).apply();
                        }
                        gsAct.refreshVisibleCardInPlace(adapterPos);
                        rebuildRef[0].run();
                        final long gen = gsAct.nextResGen(pkg);
                        if (!gsAct.actionExecutor.isShutdown()) {
                            gsAct.actionExecutor.execute(() -> {
                                if (gsAct.destroyed || gsAct.currentResGen(pkg) != gen) return;
                                String err = ShizukuBridge.setPerGameResolutionWithVerify(gsAct, pkg, val);
                                gsAct.handler.post(() -> {
                                    if (!gsAct.destroyed && !gsAct.isFinishing() && !gsAct.isDestroyed() && gsAct.currentResGen(pkg) == gen) {
                                        if (err != null && !err.isEmpty()) {
                                            Float cResObj = gsAct.committedResMap.get(pkg);
                                            float rbRes = cResObj != null ? cResObj : prevRes;
                                            Integer cDispObj = gsAct.committedDispMap.get(pkg);
                                            int rbDisp = cDispObj != null ? cDispObj : prevDisp;
                                            if (rbRes >= 0.99f) {
                                                gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().remove("res_" + pkg).apply();
                                            } else {
                                                gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().putFloat("res_" + pkg, rbRes).apply();
                                            }
                                            ShizukuBridge.setSavedGameDisplayMode(gsAct, pkg, rbDisp);
                                            Toast.makeText(gsAct, err, Toast.LENGTH_SHORT).show();
                                        } else {
                                            gsAct.committedResMap.put(pkg, val);
                                            gsAct.committedDispMap.put(pkg, ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg));

                                        }
                                        gsAct.refreshVisibleCardInPlace(adapterPos);
                                        rebuildRef[0].run();
                                    }
                                });
                            });
                        }
                    });
                    resOrBoostRow.addView(rp);
                }
            } else {
                boolean boostOn = ShizukuBridge.getSavedGameAutoBoost(gsAct, pkg);
                LinearLayout b1 = gsAct.makeIconButton(
                    R.drawable.ic_gs_turbo,
                    boostOn ? Lang.t(gsAct, "Clear RAM on launch: ON", "Bersihkan RAM saat buka: Aktif") : Lang.t(gsAct, "Clear RAM on launch: OFF", "Bersihkan RAM saat buka: Mati"),
                    boostOn ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
                    boostOn ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
                    boostOn ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
                    11, 8, 8
                );
                b1.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                b1.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    boolean next = !boostOn;
                    GameSpaceAudio.playUiClick(gsAct, next);
                    ShizukuBridge.setSavedGameAutoBoost(gsAct, pkg, next);
                    gsAct.refreshVisibleCardInPlace(adapterPos);
                    rebuildRef[0].run();
                });
                resOrBoostRow.addView(b1);
            }
            contentCol.addView(resOrBoostRow);

            contentCol.addView(makeSheetLabel("TARGET REFRESH RATE"));
            LinearLayout hzRow = new LinearLayout(gsAct);
            hzRow.setOrientation(LinearLayout.HORIZONTAL);
            List<Integer> hzChoices = gsAct.buildGameHzChoices();
            int savedHz = ShizukuBridge.getSavedGameTargetHz(gsAct, pkg);
            for (int i = 0; i < hzChoices.size(); i++) {
                final int hzOpt = hzChoices.get(i);
                boolean act = (savedHz == hzOpt);
                LinearLayout pill = gsAct.makeIconButton(
                    R.drawable.ic_gs_hz,
                    hzOpt == 0 ? "Auto" : (hzOpt + " Hz"),
                    act ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
                    act ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
                    act ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
                    11, 8, 8
                );
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < hzChoices.size() - 1) plp.rightMargin = gsAct.dp(6);
                pill.setLayoutParams(plp);
                pill.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    if (hzOpt > 0 && !RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                        Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root to lock Refresh Rate", "Aktifkan Shizuku atau Root untuk kunci Refresh Rate"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    GameSpaceAudio.playUiClick(gsAct, true);
                    ShizukuBridge.setSavedGameTargetHz(gsAct, pkg, hzOpt);
                    ProfileState.syncAllSurfaces(gsAct);
                    gsAct.refreshVisibleCardInPlace(adapterPos);
                    rebuildRef[0].run();
                });
                hzRow.addView(pill);
            }
            contentCol.addView(hzRow);
        };

        rebuildRef[0].run();
        dialog.setContentView(sheetRoot);
        dialog.setOnShowListener(di -> {
            try {
                View bs = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
                if (bs != null) {
                    bs.setBackgroundColor(Color.TRANSPARENT);
                    BottomSheetBehavior<View> beh = BottomSheetBehavior.from(bs);
                    beh.setSkipCollapsed(true);
                    beh.setState(BottomSheetBehavior.STATE_EXPANDED);
                }
            } catch (Throwable ignored) {}
        });
        dialog.show();
    }


    TextView makeSheetLabel(String txt) {
        TextView tv = new TextView(gsAct);
        tv.setText(txt);
        tv.setTextColor(GameSpaceActivity.COL_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setLetterSpacing(0.10f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = gsAct.dp(10);
        lp.bottomMargin = gsAct.dp(5);
        tv.setLayoutParams(lp);
        return tv;
    }

}
