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

final class GameSpaceControlsController {
    private final GameSpaceActivity gsAct;

    GameSpaceControlsController(GameSpaceActivity gsAct) {
        this.gsAct = gsAct;
    }

    void bindGameCardControls(final GameSpaceActivity.GameCardHolder h, final ApplicationInfo ai, final String pkg, final String label) {
        int savedMode = ShizukuBridge.getSavedGameMode(gsAct, pkg);
        int modeSlot = savedMode == 1 ? ProfileState.SLOT_COOL
            : (savedMode == 2 ? ProfileState.SLOT_BALANCED
            : (savedMode == 3 ? ProfileState.SLOT_TURBO : ProfileState.SLOT_SMART));
        String modeLabel = savedMode == 1 ? Lang.t(gsAct, "Cooling", "Cooling")
            : (savedMode == 2 ? Lang.t(gsAct, "Balanced", "Balanced")
            : (savedMode == 3 ? "Turbo" : "Global"));
        int modeAccent = ProfileState.getModeOverlayAccentColor(modeSlot);

        int savedHz = ShizukuBridge.getSavedGameTargetHz(gsAct, pkg);
        String hzLabel = savedHz > 0 ? (savedHz + " Hz") : "Auto Hz";

        boolean hasPriv = RootHandler.isRooted() || ShizukuBridge.isReady();
        boolean supRes = ShizukuBridge.supportsPerGameResolution();
        int curDispMode = ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg);
        boolean dispActive = hasPriv && curDispMode != ShizukuBridge.DISPLAY_MODE_NORMAL;
        float curRes = supRes ? ShizukuBridge.getSavedGameResolution(gsAct, pkg) : 1.0f;
        boolean boostOn = ShizukuBridge.getSavedGameAutoBoost(gsAct, pkg);

        String extraLabel;
        if (dispActive) extraLabel = "iPad View";
        else if (supRes && curRes < 0.99f) extraLabel = String.format(Locale.US, "%.2fx", curRes);
        else extraLabel = boostOn ? "Auto Boost" : "Normal";

        h.summaryRow.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            GameSpaceAudio.playUiClick(gsAct, true);
            int pos = h.getBindingAdapterPosition();
            gsAct.openGamePresetSheet(pkg, label, gsAct.gameIconCache.get(pkg), gsAct.getGameAccentColor(ai), pos);
        });

        h.summaryChips[0].setText(modeLabel);
        h.summaryChips[0].setTextColor(modeAccent);
        gsAct.styleBox(h.summaryBgs[0], (modeAccent & 0x00FFFFFF) | 0x22000000, (modeAccent & 0x00FFFFFF) | 0x55000000);

        h.summaryChips[1].setText(hzLabel);
        h.summaryChips[1].setTextColor(savedHz > 0 ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED);
        gsAct.styleBox(h.summaryBgs[1], GameSpaceActivity.COL_ELEVATED, savedHz > 0 ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER);

        boolean extraHi = dispActive || boostOn || (supRes && curRes < 0.99f);
        h.summaryChips[2].setText(extraLabel);
        h.summaryChips[2].setTextColor(extraHi ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED);
        gsAct.styleBox(h.summaryBgs[2], GameSpaceActivity.COL_ELEVATED, extraHi ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER);

        int[] mVals = {-1, 1, 2, 3};
        int[] mSlots = {ProfileState.SLOT_SMART, ProfileState.SLOT_COOL, ProfileState.SLOT_BALANCED, ProfileState.SLOT_TURBO};
        for (int i = 0; i < 4; i++) {
            final int mv = mVals[i];
            boolean act = (savedMode == mv);
            int mAcc = ProfileState.getModeOverlayAccentColor(mSlots[i]);
            int mFill = (mAcc & 0x00FFFFFF) | 0x2E000000;
            h.modePills[i].setTextColor(act ? mAcc : GameSpaceActivity.COL_MUTED);
            gsAct.styleBox(h.modeBgs[i], act ? mFill : GameSpaceActivity.COL_ELEVATED, act ? mAcc : GameSpaceActivity.COL_BORDER);
            h.modePills[i].setOnClickListener(v -> {
                HapticFeedback.tap(v);
                GameSpaceAudio.playUiClick(gsAct, true);
                ShizukuBridge.setSavedGameMode(gsAct, pkg, mv);
                bindGameCardControls(h, ai, pkg, label);
            });
        }

        gsAct.updateIconButtonHolder(
            h.boostBtn,
            boostOn ? Lang.t(gsAct, "Boost: ON", "Boost: Aktif") : Lang.t(gsAct, "Boost: OFF", "Boost: Mati"),
            boostOn ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
            boostOn ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
            boostOn ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
            1f
        );
        h.boostBtn.root.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            boolean next = !ShizukuBridge.getSavedGameAutoBoost(gsAct, pkg);
            GameSpaceAudio.playUiClick(gsAct, next);
            ShizukuBridge.setSavedGameAutoBoost(gsAct, pkg, next);
            bindGameCardControls(h, ai, pkg, label);
        });

        final List<Integer> hzChoices = gsAct.buildGameHzChoices();
        gsAct.updateIconButtonHolder(
            h.hzBtn,
            hzLabel,
            savedHz > 0 ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
            savedHz > 0 ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
            savedHz > 0 ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
            hasPriv ? 1f : 0.45f
        );
        h.hzBtn.root.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            int curHzSaved = ShizukuBridge.getSavedGameTargetHz(gsAct, pkg);
            int curIdx = hzChoices.indexOf(curHzSaved);
            int nextHz = hzChoices.get((curIdx + 1) % hzChoices.size());
            if (nextHz > 0 && !RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root to lock Refresh Rate", "Aktifkan Shizuku atau Root untuk kunci Refresh Rate"), Toast.LENGTH_SHORT).show();
                return;
            }
            GameSpaceAudio.playUiClick(gsAct, nextHz > 0);
            ShizukuBridge.setSavedGameTargetHz(gsAct, pkg, nextHz);
            bindGameCardControls(h, ai, pkg, label);
        });

        gsAct.updateIconButtonHolder(
            h.dispBtn,
            dispActive ? "iPad: ON" : (hasPriv ? "iPad View" : "iPad (Root/Shz)"),
            dispActive ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
            dispActive ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED,
            dispActive ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER,
            hasPriv ? 1f : 0.45f
        );
        h.dispBtn.root.setOnClickListener(v -> {
            if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                HapticFeedback.tap(v);
                Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root for iPad View", "Aktifkan Shizuku atau Root untuk iPad View"), Toast.LENGTH_SHORT).show();
                return;
            }
            HapticFeedback.tap(v);
            final float prevRes = ShizukuBridge.getSavedGameResolution(gsAct, pkg);
            final int prevDisp = ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg);
            gsAct.committedResMap.putIfAbsent(pkg, prevRes);
            gsAct.committedDispMap.putIfAbsent(pkg, prevDisp);
            boolean curDispOn = prevDisp != ShizukuBridge.DISPLAY_MODE_NORMAL;
            final int nextDisp = curDispOn ? ShizukuBridge.DISPLAY_MODE_NORMAL : ShizukuBridge.DISPLAY_MODE_TABLET;
            boolean turningOn = nextDisp != ShizukuBridge.DISPLAY_MODE_NORMAL;
            GameSpaceAudio.playUiClick(gsAct, turningOn);
            ShizukuBridge.setSavedGameDisplayMode(gsAct, pkg, nextDisp);
            boolean hadDownscale = supRes && prevRes < 0.99f;
            if (turningOn && hadDownscale) {
                gsAct.getSharedPreferences("termon_game_res_prefs", Context.MODE_PRIVATE).edit().remove("res_" + pkg).apply();
            }
            bindGameCardControls(h, ai, pkg, label);
            if (turningOn && hadDownscale) {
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
                                if (pkg.equals(h.ivIcon.getTag())) {
                                    bindGameCardControls(h, ai, pkg, label);
                                }
                                Toast.makeText(gsAct, err, Toast.LENGTH_SHORT).show();
                            } else {
                                gsAct.committedResMap.put(pkg, 1.0f);
                                gsAct.committedDispMap.put(pkg, nextDisp);
                            }
                        });
                    });
                }
            } else {
                gsAct.committedDispMap.put(pkg, nextDisp);
            }

        });

        if (supRes) {
            h.resRow.setVisibility(View.VISIBLE);
            float[] rVals = {1.0f, 0.75f, 0.65f, 0.50f};
            String[] rNames = {"100%", "0.75x", "0.65x", "0.50x"};
            for (int i = 0; i < rVals.length; i++) {
                final float val = rVals[i];
                final String rName = rNames[i];
                boolean act = (i == 0 && curRes >= 0.99f) || (i > 0 && Math.abs(curRes - val) < 0.04f);
                h.resPills[i].setTextColor(act ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED);
                gsAct.styleBox(h.resBgs[i], act ? GameSpaceActivity.COL_ACCENT_SURFACE : GameSpaceActivity.COL_ELEVATED, act ? GameSpaceActivity.COL_TITANIUM : GameSpaceActivity.COL_BORDER);
                h.resPills[i].setAlpha(hasPriv ? 1f : 0.45f);
                h.resPills[i].setOnClickListener(v -> {
                    if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                        HapticFeedback.tap(v);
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
                    bindGameCardControls(h, ai, pkg, label);
                    final long gen = gsAct.nextResGen(pkg);
                    if (!gsAct.actionExecutor.isShutdown()) {
                        gsAct.actionExecutor.execute(() -> {
                            if (gsAct.destroyed || gsAct.currentResGen(pkg) != gen) return;
                            String err = ShizukuBridge.setPerGameResolutionWithVerify(gsAct, pkg, val);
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
                                    gsAct.committedResMap.put(pkg, val);
                                    gsAct.committedDispMap.put(pkg, ShizukuBridge.getSavedGameDisplayMode(gsAct, pkg));

                                }
                                if (pkg.equals(h.ivIcon.getTag())) {
                                    bindGameCardControls(h, ai, pkg, label);
                                }
                            });
                        });
                    }
                });
            }
        } else {
            h.resRow.setVisibility(View.GONE);
        }
    }


    GameSpaceActivity.DockChipHolder createDockChip(int iconRes, String initialLabel) {
        GameSpaceActivity.IconButtonHolder btn = gsAct.createIconButtonHolder(iconRes, initialLabel, GameSpaceActivity.COL_MUTED, GameSpaceActivity.COL_ELEVATED, GameSpaceActivity.COL_BORDER, 13, 11, 7);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = gsAct.dp(6);
        btn.root.setLayoutParams(lp);
        final GameSpaceActivity.DockChipHolder holder = new GameSpaceActivity.DockChipHolder(btn);
        btn.root.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            if (holder.action != null) holder.action.run();
        });
        gsAct.controlsStrip.addView(btn.root);
        return holder;
    }

    void updateDockChip(GameSpaceActivity.DockChipHolder holder, String label, boolean active, boolean available, Runnable onClick) {
        if (holder == null) return;
        gsAct.updateIconButtonHolder(
            holder.btn,
            label,
            active ? GameSpaceActivity.COL_TEXT : GameSpaceActivity.COL_MUTED,
            active ? 0xFF242A34 : GameSpaceActivity.COL_ELEVATED,
            active ? 0xFFD0D7E2 : GameSpaceActivity.COL_BORDER,
            available ? 1f : 0.45f
        );
        holder.action = onClick;
    }

    void ensureDockChipsBuilt() {
        if (gsAct.controlsStrip == null || gsAct.chipFps != null) return;
        gsAct.chipFps = createDockChip(R.drawable.ic_gs_fps, "FPS Lock");
        gsAct.chipHz = createDockChip(R.drawable.ic_gs_hz, "60 Hz");
        gsAct.chipSidebar = createDockChip(R.drawable.ic_game_deck, "Sidebar");
        gsAct.chipDnd = createDockChip(R.drawable.ic_gs_dnd, "DND");
        gsAct.chipRam = createDockChip(R.drawable.ic_gs_ram, Lang.t(gsAct, "Free RAM", "Lega RAM"));
        gsAct.chipDesk = createDockChip(R.drawable.ic_game_res, "AOSP Desk");
    }

    List<Integer> buildDockHzSteps() {
        List<Integer> steps = new ArrayList<>();
        steps.add(60);
        if (gsAct.panelSupports90Hz || (gsAct.panelMaxHz >= 85 && gsAct.panelMaxHz < 115)) {
            steps.add(90);
        }
        if (gsAct.panelMaxHz >= 115) {
            steps.add(120);
        } else if (gsAct.panelMaxHz > 65 && !steps.contains(gsAct.panelMaxHz)) {
            steps.add(gsAct.panelMaxHz);
        }
        return steps;
    }

    void renderGamingControls() {
        if (gsAct.controlsStrip == null) return;
        ensureDockChipsBuilt();
        boolean rooted = RootHandler.isRooted();
        boolean shz = ShizukuBridge.isReady();
        boolean privOk = rooted || shz;
        boolean canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(gsAct);
        boolean fpsOn = privOk && (ProfileState.isAllCoresEnabled(gsAct)
            || gsAct.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE).getBoolean("fps_stability_lock", false));
        boolean sidebarOn = canOverlay && (FloatingMonitorService.sidebarRunning || FloatingMonitorService.sSidebarActive);
        android.app.NotificationManager dndNm = (android.app.NotificationManager) gsAct.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean hasDndPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || (dndNm != null && dndNm.isNotificationPolicyAccessGranted());
        boolean canDnd = privOk || hasDndPerm;
        boolean dndOn = canDnd && (ProfileState.isGamingBoostEnabled(gsAct)
            || gsAct.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).getBoolean("dnd_blocked", false));
        int curHz = gsAct.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).getInt("refresh_hz", 60);

        updateDockChip(gsAct.chipFps, "FPS Lock", fpsOn, privOk, () -> {
            if (!rooted && !shz) { Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root", "Aktifkan Shizuku atau Root"), Toast.LENGTH_SHORT).show(); return; }
            boolean next = !fpsOn;
            GameSpaceAudio.playUiClick(gsAct, next);
            ProfileState.setAllCoresEnabled(gsAct, next);
            gsAct.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE).edit().putBoolean("fps_stability_lock", next).apply();
            ProfileState.syncAllSurfaces(gsAct);
            new Thread(() -> AntiFpsDropEngine.applyGameStability(gsAct, next)).start();
            renderGamingControls();
        });

        final List<Integer> dockHzSteps = buildDockHzSteps();
        boolean hzCapable = privOk && gsAct.panelMaxHz > 65;
        updateDockChip(gsAct.chipHz, hzCapable ? (curHz + " Hz") : "60 Hz", hzCapable && curHz > 60, hzCapable, () -> {
            if (!rooted && !shz) { Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root", "Aktifkan Shizuku atau Root"), Toast.LENGTH_SHORT).show(); return; }
            if (gsAct.panelMaxHz <= 65) { Toast.makeText(gsAct, Lang.t(gsAct, "Screen max is 60 Hz", "Layar maksimal 60 Hz"), Toast.LENGTH_SHORT).show(); return; }
            final int prevHz = gsAct.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).getInt("refresh_hz", 60);
            if (gsAct.committedHz < 0) gsAct.committedHz = prevHz;
            int idx = dockHzSteps.indexOf(prevHz);
            final int nextHz = dockHzSteps.get((idx + 1) % dockHzSteps.size());
            GameSpaceAudio.playUiClick(gsAct, nextHz > 60);
            gsAct.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).edit().putInt("refresh_hz", nextHz).apply();
            ProfileState.syncAllSurfaces(gsAct);
            renderGamingControls();
            final long gen = gsAct.hzChangeGen.incrementAndGet();
            if (!gsAct.actionExecutor.isShutdown()) {
                gsAct.actionExecutor.execute(() -> {
                    if (gsAct.destroyed || gsAct.hzChangeGen.get() != gen) return;
                    boolean verified = ShizukuBridge.setAndVerifyRefreshRate(nextHz);
                    if (verified) {
                        gsAct.committedHz = nextHz;
                    } else {
                        gsAct.handler.post(() -> {
                            if (gsAct.destroyed || gsAct.isFinishing() || gsAct.isDestroyed() || gsAct.hzChangeGen.get() != gen) return;
                            int rbHz = gsAct.committedHz > 0 ? gsAct.committedHz : prevHz;
                            gsAct.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).edit().putInt("refresh_hz", rbHz).apply();
                            ProfileState.syncAllSurfaces(gsAct);
                            renderGamingControls();
                            Toast.makeText(gsAct, Lang.t(gsAct, "ROM rejected Refresh Rate change to " + nextHz + " Hz", "ROM menolak perubahan Refresh Rate ke " + nextHz + " Hz"), Toast.LENGTH_SHORT).show();
                        });
                    }
                });
            }
        });

        updateDockChip(gsAct.chipSidebar, "Sidebar", sidebarOn, canOverlay, () -> {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(gsAct)) {
                Toast.makeText(gsAct, Lang.t(gsAct, "Allow Display Over Other Apps", "Izinkan Tampil di Atas Aplikasi Lain"), Toast.LENGTH_SHORT).show();
                return;
            }
            boolean next = !sidebarOn;
            GameSpaceAudio.playUiClick(gsAct, next);
            gsAct.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).edit().putBoolean("sidebar_enabled", next).apply();
            FloatingMonitorService.sSidebarActive = next;
            FloatingMonitorService.sidebarRunning = next;
            Intent svc = new Intent(gsAct, FloatingMonitorService.class);
            svc.putExtra(FloatingMonitorService.EXTRA_SHOW_SIDEBAR, next);
            svc.putExtra(FloatingMonitorService.EXTRA_SHOW_HUD, FloatingMonitorService.hudRunning);
            try {
                if (next || FloatingMonitorService.hudRunning) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) gsAct.startForegroundService(svc); else gsAct.startService(svc);
                } else {
                    gsAct.stopService(svc);
                }
            } catch (Exception ignored) {}
            ProfileState.syncAllSurfaces(gsAct);
            renderGamingControls();
        });

        updateDockChip(gsAct.chipDnd, "DND", dndOn, canDnd, () -> {
            if (!canDnd) {
                Toast.makeText(gsAct, Lang.t(gsAct, "Enable Do Not Disturb permission, Shizuku, or Root", "Aktifkan izin Jangan Ganggu, Shizuku, atau Root"), Toast.LENGTH_SHORT).show();
                try { gsAct.startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); } catch (Throwable ignored) {}
                return;
            }
            boolean next = !dndOn;
            GameSpaceAudio.playUiClick(gsAct, next);
            ProfileState.setGamingBoostEnabled(gsAct, next);
            gsAct.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).edit().putBoolean("dnd_blocked", next).apply();
            if (hasDndPerm && dndNm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    dndNm.setInterruptionFilter(next ? android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY : android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
                } catch (Throwable ignored) {}
            }
            ProfileState.syncAllSurfaces(gsAct);
            if (privOk) new Thread(() -> AntiFpsDropEngine.setHeadsUpBlocked(next)).start();
            renderGamingControls();
        });

        updateDockChip(gsAct.chipRam, Lang.t(gsAct, "Free RAM", "Lega RAM"), false, true, () -> {
            if (!gsAct.ramFreeInFlight.compareAndSet(false, true)) return;
            GameSpaceAudio.playUiClick(gsAct, true);
            new Thread(() -> {
                try {
                    String res = DailyPerfEngine.runPanicFreezeForFrozenList(gsAct, gsAct.getPackageName());
                    gsAct.handler.post(() -> {
                        if (!gsAct.destroyed && !gsAct.isFinishing() && !gsAct.isDestroyed() && res != null && !res.isEmpty()) Toast.makeText(gsAct, res, Toast.LENGTH_SHORT).show();
                    });
                } finally {
                    gsAct.ramFreeInFlight.set(false);
                }
            }).start();
        });

        boolean storedDesk = gsAct.liveAospDeskState != null
            ? gsAct.liveAospDeskState
            : AntiFpsDropEngine.isAospDesktopFlagsEnabled(gsAct);
        boolean deskActive = privOk && storedDesk;
        updateDockChip(gsAct.chipDesk, deskActive ? "AOSP Desk ON" : "AOSP Desk", deskActive, privOk, () -> {
            if (!rooted && !shz) {
                Toast.makeText(gsAct, Lang.t(gsAct, "Enable Shizuku or Root to toggle AOSP Desktop", "Aktifkan Shizuku atau Root untuk toggle AOSP Desktop"), Toast.LENGTH_SHORT).show();
                return;
            }
            boolean curState = gsAct.liveAospDeskState != null
                ? gsAct.liveAospDeskState
                : AntiFpsDropEngine.isAospDesktopFlagsEnabled(gsAct);
            if (gsAct.committedDesk == null) gsAct.committedDesk = curState;
            boolean nextState = !curState;
            gsAct.liveAospDeskState = nextState;
            GameSpaceAudio.playUiClick(gsAct, nextState);
            renderGamingControls();
            final long gen = gsAct.deskChangeGen.incrementAndGet();
            if (!gsAct.actionExecutor.isShutdown()) {
                gsAct.actionExecutor.execute(() -> {
                    if (gsAct.destroyed || gsAct.deskChangeGen.get() != gen) return;
                    boolean ok = AntiFpsDropEngine.toggleAospDesktopFlags(gsAct, nextState);
                    Boolean verified = ok ? ShizukuBridge.readDesktopSystemFlagsState() : null;
                    gsAct.handler.post(() -> {
                        if (gsAct.destroyed || gsAct.isFinishing() || gsAct.isDestroyed() || gsAct.deskChangeGen.get() != gen) return;
                        if (ok) {
                            boolean finalDesk = verified != null ? verified : nextState;
                            gsAct.liveAospDeskState = finalDesk;
                            gsAct.committedDesk = finalDesk;

                            renderGamingControls();
                        } else {
                            gsAct.liveAospDeskState = gsAct.committedDesk != null ? gsAct.committedDesk : curState;
                            renderGamingControls();
                            Toast.makeText(gsAct, Lang.t(gsAct, "Failed to change AOSP Desktop flags on this ROM", "Gagal mengubah flag AOSP Desktop pada ROM ini"), Toast.LENGTH_SHORT).show();
                        }
                    });
                });
            }
        });
    }

}
