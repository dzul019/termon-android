package com.ilmi.termon.ui.fragment;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.R;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.AdaptiveRefresh;
import com.ilmi.termon.core.AntiFpsDropEngine;
import com.ilmi.termon.core.ChargingManager;
import com.ilmi.termon.core.DailyPerfEngine;
import com.ilmi.termon.core.GPUManager;
import com.ilmi.termon.core.GameDetector;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.NetworkManager;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.core.TermonModuleManager;
import com.ilmi.termon.core.ThermalMap;
import com.ilmi.termon.monitor.FloatingMonitorService;
import com.ilmi.termon.tile.GamingTile;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.ui.widget.TelemetryArcView;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;

public class GamingFragment extends Fragment {
    private static final PathInterpolator MODE_PILL_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private SwitchMaterial switchGaming, switchChargeLimit, switchChargeAlarm, switchGpuBoost, switchAllCores, switchAutoExitSmart;
    private TextView btnAlarm75, btnAlarm80, btnAlarm85, btnAlarm90;
    private View rowChargeLimitPills, rowChargeAlarmPills, rowRefreshRate, dividerRefreshRate;
    private View modeSelectorContainer, modeIndicatorPill;
    private boolean syncingSidebar = false;
    private MaterialButton btnRunOptimizer;
    private TextView tvOptimizerStatus, tvGamingHeadline, tvGamingTelemetry, tvGamingRamTelemetry, tvPrivilegePill, tvFpsSubtitle;
    private TextView btnModeSmart, btnModeEco, btnModeBalanced, btnModeTurbo, btnHz60, btnHz120, btnLimit80, btnLimit85, btnLimit90, tvGameDeckStatus, badgeGameDeckCount, tvPermCheckStatus, badgePermCheck;
    private View cardGameDeck, cardPermCheck, cardOpenGameSpace;
    private int panelMaxHz = 60;
    private int currentModeSlot = 2;
    private int lastCpuTempC = -1;
    private int lastRamPct = -1;
    private TelemetryArcView gamingGauge;
    private ProgressBar optProgressBar;
    private View gamingContent;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int activeMode = ProfileState.MODE_BALANCED;
    private boolean bindingSwitches = false;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener = (sp, key) -> handler.post(() -> {
        if (!isAdded()) return;
        syncSwitchesFromState();
        applyProfile(ProfileState.getMode(getContext()), false);
    });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_gaming, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        gamingContent = view.findViewById(R.id.gamingRootContainer);
        ViewGroup root = (ViewGroup) gamingContent;
        switchGaming = view.findViewById(R.id.switchGaming);
        switchChargeLimit = view.findViewById(R.id.switchChargeLimit);
        switchGpuBoost = view.findViewById(R.id.switchGpuBoost);
        switchAllCores = view.findViewById(R.id.switchAllCores);
        btnRunOptimizer = view.findViewById(R.id.btn_run_optimizer);
        tvOptimizerStatus = view.findViewById(R.id.tv_optimizer_status);
        tvGamingHeadline = view.findViewById(R.id.tvGamingHeadline);
        tvGamingTelemetry = view.findViewById(R.id.tvGamingTelemetry);
        tvGamingRamTelemetry = view.findViewById(R.id.tvGamingRamTelemetry);
        tvPrivilegePill = view.findViewById(R.id.tvPrivilegePill);
        tvFpsSubtitle = view.findViewById(R.id.tvFpsSubtitle);
        modeSelectorContainer = view.findViewById(R.id.modeSelectorContainer);
        modeIndicatorPill = view.findViewById(R.id.modeIndicatorPill);
        btnModeSmart = view.findViewById(R.id.btnModeSmart);
        btnModeEco = view.findViewById(R.id.btnModeEco);
        btnModeBalanced = view.findViewById(R.id.btnModeBalanced);
        btnModeTurbo = view.findViewById(R.id.btnModeTurbo);
        rowRefreshRate = view.findViewById(R.id.rowRefreshRate);
        dividerRefreshRate = view.findViewById(R.id.dividerRefreshRate);
        btnHz60 = view.findViewById(R.id.btnHz60);
        btnHz120 = view.findViewById(R.id.btnHz120);
        btnLimit80 = view.findViewById(R.id.btnLimit80);
        btnLimit85 = view.findViewById(R.id.btnLimit85);
        btnLimit90 = view.findViewById(R.id.btnLimit90);
        cardOpenGameSpace = view.findViewById(R.id.cardOpenGameSpace);
        if (cardOpenGameSpace != null) {
            cardOpenGameSpace.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                startActivity(new Intent(requireContext(), com.ilmi.termon.ui.GameSpaceActivity.class));
            });
        }
        cardGameDeck = view.findViewById(R.id.cardGameDeck);
        tvGameDeckStatus = view.findViewById(R.id.tvGameDeckStatus);
        badgeGameDeckCount = view.findViewById(R.id.badgeGameDeckCount);
        switchAutoExitSmart = view.findViewById(R.id.switchAutoExitSmart);
        cardPermCheck = view.findViewById(R.id.cardPermCheck);
        tvPermCheckStatus = view.findViewById(R.id.tvPermCheckStatus);
        badgePermCheck = view.findViewById(R.id.badgePermCheck);
        panelMaxHz = ShizukuBridge.getPanelMaxRefreshHz(getContext());
        if (panelMaxHz <= 65) {
            if (rowRefreshRate != null) rowRefreshRate.setVisibility(View.GONE);
            if (dividerRefreshRate != null) dividerRefreshRate.setVisibility(View.GONE);
        } else {
            if (rowRefreshRate != null) rowRefreshRate.setVisibility(View.VISIBLE);
            if (dividerRefreshRate != null) dividerRefreshRate.setVisibility(View.VISIBLE);
            if (btnHz120 != null) {
                btnHz120.setVisibility(View.VISIBLE);
                btnHz120.setText(panelMaxHz + " Hz");
            }
        }
        setupGameDeckAndPermCards();
        gamingGauge = view.findViewById(R.id.gamingGauge);
        optProgressBar = view.findViewById(R.id.optProgressBar);

        bindRowToggle(view.findViewById(R.id.rowGamingDnd), switchGaming);
        bindRowToggle(view.findViewById(R.id.rowSidebarOverlay), switchGpuBoost);
        bindRowToggle(view.findViewById(R.id.rowFpsStability), switchAllCores);
        bindRowToggle(view.findViewById(R.id.rowChargeLimit), switchChargeLimit);
        bindRowToggle(view.findViewById(R.id.rowChargeAlarm), view.findViewById(R.id.switchChargeAlarm));
        bindRowToggle(view.findViewById(R.id.rowAutoExitSmart), switchAutoExitSmart);

        AnimationHelper.attachInteractiveTree(root);
        AnimationHelper.attachCardPress(cardOpenGameSpace);
        AnimationHelper.attachCardPress(cardGameDeck);
        AnimationHelper.attachCardPress(cardPermCheck);
        if (gamingContent instanceof ViewGroup && gamingContent.getParent() instanceof View) {
            AnimationHelper.attachScrollReveal((View) gamingContent.getParent(), (ViewGroup) gamingContent);
        }
        AnimationHelper.attachPressScale(btnModeSmart);
        AnimationHelper.attachPressScale(btnModeEco);
        AnimationHelper.attachPressScale(btnModeBalanced);
        AnimationHelper.attachPressScale(btnModeTurbo);
        AnimationHelper.attachPressScale(btnHz60);
        AnimationHelper.attachPressScale(btnHz120);
        AnimationHelper.attachPressScale(btnLimit80);
        AnimationHelper.attachPressScale(btnLimit85);
        AnimationHelper.attachPressScale(btnLimit90);

        if (modeSelectorContainer != null) {
            modeSelectorContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((r - l) != (or - ol)) {
                    positionModeIndicator(currentModeSlot, false);
                }
            });
        }

        SharedPreferences hzPrefs = requireContext().getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE);
        updateHzPillsUi(RootHandler.isRooted() || ShizukuBridge.isReady());
        if (btnHz60 != null) {
            btnHz60.setOnClickListener(v -> handleRefreshRateClick(v, 60, hzPrefs));
        }
        if (btnHz120 != null) {
            btnHz120.setOnClickListener(v -> {
                int targetHighHz = panelMaxHz > 65 ? panelMaxHz : 60;
                handleRefreshRateClick(v, targetHighHz, hzPrefs);
            });
        }

        syncSwitchesFromState();

        btnModeSmart.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            ProfileState.setSmartModeEnabled(v.getContext(), true);
            applyProfile(ProfileState.MODE_BALANCED, true);
        });
        btnModeEco.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            ProfileState.setSmartModeEnabled(v.getContext(), false);
            applyProfile(ProfileState.MODE_COOL, true);
        });
        btnModeBalanced.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            ProfileState.setSmartModeEnabled(v.getContext(), false);
            applyProfile(ProfileState.MODE_BALANCED, true);
        });
        btnModeTurbo.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            ProfileState.setSmartModeEnabled(v.getContext(), false);
            applyProfile(ProfileState.MODE_TURBO, true);
        });

        rowChargeLimitPills = view.findViewById(R.id.rowChargeLimitPills);
        rowChargeAlarmPills = view.findViewById(R.id.rowChargeAlarmPills);
        switchChargeAlarm = view.findViewById(R.id.switchChargeAlarm);
        btnAlarm75 = view.findViewById(R.id.btnAlarm75);
        btnAlarm80 = view.findViewById(R.id.btnAlarm80);
        btnAlarm85 = view.findViewById(R.id.btnAlarm85);
        btnAlarm90 = view.findViewById(R.id.btnAlarm90);
        syncPrivilegeUi();
        updateLimitPillsUi(ChargingManager.getChargeLimitPercent(requireContext()));
        if (switchChargeAlarm != null) {
            switchChargeAlarm.setChecked(DailyPerfEngine.isChargeAlarmEnabled(requireContext()));
            switchChargeAlarm.setOnCheckedChangeListener((v2, checked) -> {
                if (bindingSwitches) return;
                HapticFeedback.tap(v2);
                Context c2 = getContext();
                if (c2 == null) return;
                DailyPerfEngine.setChargeAlarmEnabled(c2, checked);
                updateAlarmPillsUi(DailyPerfEngine.getChargeAlarmPct(c2));
                if (checked) {
                    try {
                        Intent svc = new Intent(c2, FloatingMonitorService.class);
                        svc.putExtra(FloatingMonitorService.EXTRA_SHOW_HUD, FloatingMonitorService.hudRunning);
                        svc.putExtra(FloatingMonitorService.EXTRA_SHOW_SIDEBAR, FloatingMonitorService.sidebarRunning);
                        ContextCompat.startForegroundService(c2, svc);
                    } catch (Throwable ignored) {}
                }
            });
        }
        updateAlarmPillsUi(DailyPerfEngine.getChargeAlarmPct(requireContext()));
        View.OnClickListener alarmPillClick = v2 -> {
            HapticFeedback.tap(v2);
            Context c2 = getContext();
            if (c2 == null) return;
            int id = v2.getId();
            int pct = id == R.id.btnAlarm75 ? 75 : (id == R.id.btnAlarm85 ? 85 : (id == R.id.btnAlarm90 ? 90 : 80));
            DailyPerfEngine.setChargeAlarmPct(c2, pct);
            updateAlarmPillsUi(pct);
        };
        if (btnAlarm75 != null) { AnimationHelper.attachPressScale(btnAlarm75); btnAlarm75.setOnClickListener(alarmPillClick); }
        if (btnAlarm80 != null) { AnimationHelper.attachPressScale(btnAlarm80); btnAlarm80.setOnClickListener(alarmPillClick); }
        if (btnAlarm85 != null) { AnimationHelper.attachPressScale(btnAlarm85); btnAlarm85.setOnClickListener(alarmPillClick); }
        if (btnAlarm90 != null) { AnimationHelper.attachPressScale(btnAlarm90); btnAlarm90.setOnClickListener(alarmPillClick); }

        View.OnClickListener limitClick = v -> {
            HapticFeedback.tap(v);
            Context c = getContext();
            if (c == null) return;
            if (!RootHandler.isRooted()) {
                Toast.makeText(c, Lang.t(c, "Charge Limit requires Root access", "Batas Cas memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                return;
            }
            int pct = v.getId() == R.id.btnLimit85 ? 85 : (v.getId() == R.id.btnLimit90 ? 90 : 80);
            ChargingManager.setChargeLimitPercent(c, pct);
            updateLimitPillsUi(pct);
        };
        if (btnLimit80 != null) btnLimit80.setOnClickListener(limitClick);
        if (btnLimit85 != null) btnLimit85.setOnClickListener(limitClick);
        if (btnLimit90 != null) btnLimit90.setOnClickListener(limitClick);

        if (switchChargeLimit != null) {
            switchChargeLimit.setOnCheckedChangeListener((v, checked) -> {
                if (bindingSwitches) return;
                Context c = getContext();
                if (c == null) return;
                HapticFeedback.tap(v);
                if (checked && !RootHandler.isRooted()) {
                    bindingSwitches = true;
                    switchChargeLimit.setChecked(false);
                    bindingSwitches = false;
                    Toast.makeText(c, Lang.t(c, "Charge Limit requires Root access", "Batas Cas memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (checked) {
                    new Thread(() -> {
                        boolean supported = ChargingManager.isBypassSupported(true);
                        if (supported) {
                            ChargingManager.setChargeLimitEnabled(c, true);
                        }
                        handler.post(() -> {
                            if (!isAdded()) return;
                            if (!supported) {
                                bindingSwitches = true;
                                switchChargeLimit.setChecked(false);
                                bindingSwitches = false;
                                switchChargeLimit.setAlpha(0.50f);
                                Toast.makeText(c, Lang.t(c, "Kernel does not support Bypass Charging", "Kernel tidak mendukung Bypass Charging"), Toast.LENGTH_SHORT).show();
                            } else {
                                switchChargeLimit.setAlpha(1f);
                            }
                            updateLimitPillsUi(ChargingManager.getChargeLimitPercent(c));
                        });
                    }).start();
                } else {
                    ChargingManager.setChargeLimitEnabled(c, false);
                    updateLimitPillsUi(ChargingManager.getChargeLimitPercent(c));
                }
            });
        }

        switchGaming.setOnCheckedChangeListener((v, checked) -> {
            if (bindingSwitches) return;
            HapticFeedback.tap(v);
            Context ctx = getContext();
            if (ctx == null) return;
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean hasDndPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || (nm != null && nm.isNotificationPolicyAccessGranted());
            if (!hasDndPerm) {
                bindingSwitches = true;
                switchGaming.setChecked(false);
                bindingSwitches = false;
                Toast.makeText(ctx, Lang.t(ctx, "Grant Do Not Disturb (DND) access first", "Izinkan akses Jangan Ganggu (DND) terlebih dahulu"), Toast.LENGTH_SHORT).show();
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
                } catch (Throwable ignored) {}
                return;
            }
            ProfileState.setGamingBoostEnabled(ctx, checked);
            ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).edit().putBoolean("dnd_blocked", checked).apply();
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    nm.setInterruptionFilter(checked ? NotificationManager.INTERRUPTION_FILTER_PRIORITY : NotificationManager.INTERRUPTION_FILTER_ALL);
                } catch (Throwable ignored) {}
            }
            ProfileState.syncAllSurfaces(ctx);
        });

        switchGpuBoost.setOnCheckedChangeListener((v, checked) -> {
            if (syncingSidebar) return;
            if (bindingSwitches) return;
            HapticFeedback.tap(v);
            Context ctx = getContext();
            if (ctx == null) return;
            if (checked && !Settings.canDrawOverlays(ctx)) {
                bindingSwitches = true;
                switchGpuBoost.setChecked(false);
                bindingSwitches = false;
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.getPackageName())));
                } catch (Throwable ignored) {
                    Toast.makeText(ctx, Lang.t(ctx, "Open Overlay permission settings manually", "Buka Setelan izin Overlay secara manual"), Toast.LENGTH_SHORT).show();
                }
                return;
            }
            ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).edit().putBoolean("sidebar_enabled", checked).apply();
            FloatingMonitorService.sidebarRunning = checked;
            FloatingMonitorService.sSidebarActive = checked;
            Intent svc = new Intent(ctx, FloatingMonitorService.class);
            svc.putExtra(FloatingMonitorService.EXTRA_SHOW_SIDEBAR, checked);
            if (checked || FloatingMonitorService.hudRunning) {
                ContextCompat.startForegroundService(ctx, svc);
            } else {
                ctx.stopService(svc);
            }
            GamingTile.requestSync(ctx);
            ProfileState.syncAllSurfaces(ctx);
        });

        switchAllCores.setOnCheckedChangeListener((v, checked) -> {
            if (bindingSwitches) return;
            HapticFeedback.tap(v);
            Context ctx = getContext();
            if (ctx == null) return;
            if (checked && !RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                bindingSwitches = true;
                switchAllCores.setChecked(false);
                bindingSwitches = false;
                Toast.makeText(ctx, Lang.t(ctx, "Enable Shizuku or Root for FPS Stability", "Aktifkan Shizuku atau Root untuk Stabilitas FPS"), Toast.LENGTH_SHORT).show();
                return;
            }
            ProfileState.setAllCoresEnabled(ctx, checked);
            ctx.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE).edit().putBoolean("fps_stability_lock", checked).apply();
            ProfileState.syncAllSurfaces(ctx);
            new Thread(() -> {
                boolean ok = AntiFpsDropEngine.applyGameStability(ctx, checked);
                if (!ok && checked) {
                    ProfileState.setAllCoresEnabled(ctx, false);
                    ctx.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE).edit().putBoolean("fps_stability_lock", false).apply();
                    ProfileState.syncAllSurfaces(ctx);
                    handler.post(() -> {
                        if (!isAdded()) return;
                        bindingSwitches = true;
                        switchAllCores.setChecked(false);
                        bindingSwitches = false;
                        Toast.makeText(ctx, Lang.t(ctx, "Failed to apply FPS Stability (check Shizuku/Root)", "Gagal menerapkan Stabilitas FPS (cek Shizuku/Root)"), Toast.LENGTH_SHORT).show();
                    });
                }
            }).start();
        });

        btnRunOptimizer.setOnClickListener(v -> {
            Context c = getContext();
            if (c == null) return;
            HapticFeedback.tap(v);
            boolean rooted = RootHandler.isRooted();
            boolean shz = !rooted && ShizukuBridge.isReady();
            btnRunOptimizer.setEnabled(false);
            if (optProgressBar != null) optProgressBar.setProgress(0);
            String workingText = rooted
                ? Lang.t(c, "Optimizing kernel, I/O & RAM...", "Mengoptimasi kernel, I/O & RAM...")
                : (shz ? Lang.t(c, "Clearing cache & background processes...", "Membersihkan Cache & proses latar...") : Lang.t(c, "Refreshing app RAM...", "Menyegarkan RAM aplikasi..."));
            tvOptimizerStatus.setText(workingText);
            AnimationHelper.animateProgress(optProgressBar, 40);
            new Thread(() -> {
                final String resultMsg;
                if (rooted) {
                    com.ilmi.termon.RootShell.cmd("for b in /sys/block/mmcblk* /sys/block/sd* /sys/block/dm-*; do [ -d \"$b/queue\" ] || continue; echo 128 > \"$b/queue/read_ahead_kb\" 2>/dev/null; echo 0 > \"$b/queue/iostats\" 2>/dev/null; echo 0 > \"$b/queue/add_random\" 2>/dev/null; done; true");
                    NetworkManager.gaming();
                    String ramDelta = AntiFpsDropEngine.runQuickMemoryAndTrim(c, true);
                    resultMsg = "Kernel, I/O & " + ramDelta;
                } else if (shz) {
                    resultMsg = AntiFpsDropEngine.runQuickMemoryAndTrim(c, true);
                } else {
                    resultMsg = AntiFpsDropEngine.runQuickMemoryAndTrim(c, false);
                }
                handler.postDelayed(() -> {
                    if (!isAdded()) return;
                    AnimationHelper.animateProgress(optProgressBar, 100);
                    btnRunOptimizer.setEnabled(true);
                    tvOptimizerStatus.setText(resultMsg);
                    AnimationHelper.pulse(tvOptimizerStatus);
                    updateTelemetryBanner();
                }, 280L);
            }).start();
        });

        applyProfile(ProfileState.getMode(getContext()), false);
    }

    private void bindRowToggle(View row, SwitchMaterial sw) {
        if (row == null || sw == null) return;
        row.setOnClickListener(v -> sw.toggle());
    }

    private void handleRefreshRateClick(View v, int targetHz, SharedPreferences hzPrefs) {
        HapticFeedback.tap(v);
        Context c = getContext();
        if (c == null) return;
        if (!RootHandler.isRooted() && !ShizukuBridge.isReady()) {
            Toast.makeText(c, Lang.t(c, "Requires Shizuku or Root to change Refresh Rate", "Butuh Shizuku atau Root untuk ubah Refresh Rate"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (btnHz60 != null) btnHz60.setEnabled(false);
        if (btnHz120 != null) btnHz120.setEnabled(false);
        new Thread(() -> {
            boolean applied = false;
            try {
                applied = AdaptiveRefresh.setRateVerified(c, targetHz);
            } catch (Throwable ignored) {}
            final boolean ok = applied;
            handler.post(() -> {
                if (!isAdded()) return;
                if (btnHz60 != null) btnHz60.setEnabled(true);
                if (btnHz120 != null) btnHz120.setEnabled(true);
                boolean privOk = RootHandler.isRooted() || ShizukuBridge.isReady();
                if (ok) {
                    hzPrefs.edit().putInt("refresh_hz", targetHz).apply();
                    ProfileState.syncAllSurfaces(c);
                    updateHzPillsUi(privOk);
                    AnimationHelper.pulse(targetHz == 60 ? btnHz60 : btnHz120);
                } else {
                    updateHzPillsUi(privOk);
                    Toast.makeText(c, Lang.t(c, "ROM blocks Refresh Rate changes via shell", "ROM memblokir perubahan Refresh Rate via shell"), Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    private void positionModeIndicator(int slot, boolean animate) {
        Context ctx = getContext();
        if (ctx == null || modeSelectorContainer == null || modeIndicatorPill == null) return;
        int innerW = modeSelectorContainer.getWidth()
            - modeSelectorContainer.getPaddingLeft()
            - modeSelectorContainer.getPaddingRight();
        if (innerW <= 0) {
            modeSelectorContainer.post(() -> positionModeIndicator(currentModeSlot, false));
            return;
        }
        float tabW = innerW / 4f;
        ViewGroup.LayoutParams lp = modeIndicatorPill.getLayoutParams();
        int targetW = Math.round(tabW);
        if (lp.width != targetW) {
            lp.width = targetW;
            modeIndicatorPill.setLayoutParams(lp);
        }
        int accentCol = ProfileState.getModeAccentColor(ctx, slot);
        float d = ctx.getResources().getDisplayMetrics().density;
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(accentCol);
        pill.setCornerRadius(10f * d);
        modeIndicatorPill.setBackground(pill);

        float targetX = slot * tabW;
        modeIndicatorPill.animate().cancel();
        if (animate && AnimationHelper.animationsEnabled()) {
            modeIndicatorPill.animate()
                .translationX(targetX)
                .setDuration(220L)
                .setInterpolator(MODE_PILL_EASE)
                .start();
        } else {
            modeIndicatorPill.setTranslationX(targetX);
        }
    }

    private void syncSwitchesFromState() {
        Context ctx = getContext();
        if (ctx == null) return;
        bindingSwitches = true;
        boolean rootedNow = RootHandler.isRooted();
        boolean privOk = rootedNow || ShizukuBridge.isReady();
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean hasDndPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || (nm != null && nm.isNotificationPolicyAccessGranted());
        boolean dndOn = false;
        if (hasDndPerm && nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            dndOn = nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
        }
        switchGaming.setChecked(dndOn);
        boolean bypassUnsupported = ChargingManager.isKnownUnsupported();
        if (bypassUnsupported && ChargingManager.isChargeLimitEnabled(ctx)) {
            ChargingManager.setChargeLimitEnabled(ctx, false);
        }
        if (switchChargeLimit != null) {
            switchChargeLimit.setChecked(rootedNow && !bypassUnsupported && ChargingManager.isChargeLimitEnabled(ctx));
            switchChargeLimit.setAlpha((rootedNow && !bypassUnsupported) ? 1f : 0.50f);
        }
        if (switchChargeAlarm != null) switchChargeAlarm.setChecked(DailyPerfEngine.isChargeAlarmEnabled(ctx));
        updateLimitPillsUi(ChargingManager.getChargeLimitPercent(ctx));
        updateAlarmPillsUi(DailyPerfEngine.getChargeAlarmPct(ctx));
        updateHzPillsUi(privOk);
        syncSidebarSwitch();
        boolean fpsOn = privOk && ProfileState.isAllCoresEnabled(ctx);
        switchAllCores.setChecked(fpsOn);
        if (switchAutoExitSmart != null) {
            switchAutoExitSmart.setChecked(privOk && ctx.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE).getBoolean("auto_exit_smart", false));
        }
        bindingSwitches = false;
    }

    private void updateGaugeFromTelemetry() {
        if (gamingGauge == null) return;
        int bucket = currentModeSlot == 0 ? 3 : (currentModeSlot == 1 ? 0 : (currentModeSlot == 3 ? 2 : 1));
        if (lastCpuTempC > 0) {
            float prog = Math.max(0.08f, Math.min(1f, (lastCpuTempC - 20f) / 45f));
            gamingGauge.setTelemetryMode(bucket, prog, lastCpuTempC + "°C", Lang.t(getContext(), "CPU TEMP", "SUHU CPU"));
        } else if (lastRamPct > 0) {
            float prog = Math.max(0.08f, Math.min(1f, lastRamPct / 100f));
            gamingGauge.setTelemetryMode(bucket, prog, lastRamPct + "%", "RAM");
        } else {
            gamingGauge.setTelemetryMode(bucket, 0.12f, "--", Lang.t(getContext(), "TELEMETRY", "TELEMETRI"));
        }
    }

    private void applyProfile(int mode, boolean executeKernel) {
        activeMode = mode;
        Context ctx = getContext();
        if (ctx == null) return;
        ProfileState.setMode(ctx, mode);
        if (executeKernel) ProfileState.syncAllSurfaces(ctx);
        boolean smartOn = ProfileState.isSmartModeEnabled(ctx);
        int slot = smartOn ? 0 : (mode == ProfileState.MODE_COOL ? 1 : (mode == ProfileState.MODE_TURBO ? 3 : 2));
        currentModeSlot = slot;
        int inkCol = ProfileState.getModeInkColor(ctx, slot);
        TextView[] tabs = {btnModeSmart, btnModeEco, btnModeBalanced, btnModeTurbo};
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] == null) continue;
            tabs[i].setTextColor(i == slot ? inkCol : ContextCompat.getColor(ctx, R.color.text_secondary));
        }
        positionModeIndicator(slot, executeKernel);

        String headline;
        if (slot == 0) {
            headline = "Smart Mode";
        } else if (slot == 1) {
            headline = Lang.t(ctx, "Cooling Mode", "Cooling Mode");
        } else if (slot == 2) {
            headline = Lang.t(ctx, "Balanced Mode", "Mode Balanced");
        } else {
            headline = Lang.t(ctx, "Turbo Mode", "Mode Turbo");
        }
        if (executeKernel) {
            AnimationHelper.animateTextSwap(tvGamingHeadline, headline);
        } else if (tvGamingHeadline != null) {
            tvGamingHeadline.setText(headline);
        }
        updateGaugeFromTelemetry();

        if (executeKernel) {
            final boolean isSmartNow = ProfileState.isSmartModeEnabled(ctx);
            final boolean isEcoNow = !isSmartNow && mode == ProfileState.MODE_COOL;
            new Thread(() -> {
                String feedbackMsg = null;
                try {
                    boolean rooted = RootHandler.isRooted();
                    SharedPreferences spEco = ctx.getSharedPreferences("termon_eco_prefs", Context.MODE_PRIVATE);
                    if (rooted) {
                        int slotForMod = isSmartNow ? 0 : (isEcoNow ? 1 : (mode == ProfileState.MODE_TURBO ? 3 : 2));
                        TermonModuleManager.applyPerformanceMode(ctx, slotForMod);
                    }
                    if (isEcoNow) {
                        if (rooted) {
                            GovernorEngine.cool();
                            GPUManager.cool();
                            NetworkManager.idle();
                            com.ilmi.termon.RootShell.cmd("settings put global low_power 1 2>/dev/null; for p in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$p\" ] || continue; m=$(cat \"$p/cpuinfo_max_freq\" 2>/dev/null); [ -n \"$m\" ] || continue; tgt=$((m * 65 / 100)); best=\"\"; for f in $(cat \"$p/scaling_available_frequencies\" 2>/dev/null); do [ \"$f\" -le \"$tgt\" ] && best=\"$f\"; done; [ -n \"$best\" ] || best=\"$tgt\"; echo \"$best\" > \"$p/scaling_max_freq\" 2>/dev/null; done; settings put system min_refresh_rate 60.0 2>/dev/null; settings put system peak_refresh_rate 60.0 2>/dev/null; true");
                            feedbackMsg = Lang.t(ctx, "Cooling active: CPU capped at 65%, low GPU & 60Hz", "Cooling aktif: CPU dibatasi 65%, GPU rendah & 60Hz");
                        } else {
                            try {
                                if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                    Settings.Global.putInt(ctx.getContentResolver(), "low_power", 1);
                                }
                            } catch (Throwable ignored) {}
                            String trimRes = AntiFpsDropEngine.runQuickMemoryAndTrim(ctx, ShizukuBridge.isReady());
                            boolean dimmed = false;
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(ctx)) {
                                try {
                                    int curB = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
                                    if (!spEco.contains("saved_bri")) {
                                        spEco.edit().putInt("saved_bri", curB).apply();
                                    }
                                    int nextB = Math.max(18, Math.round(curB * 0.78f));
                                    Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, nextB);
                                    dimmed = true;
                                } catch (Throwable ignored) {}
                            }
                            feedbackMsg = dimmed ? (Lang.t(ctx, "Cooling active: Screen -22% · ", "Cooling aktif: Layar -22% · ") + trimRes) : (Lang.t(ctx, "Cooling active: ", "Cooling aktif: ") + trimRes);
                        }
                    } else {
                        if (spEco.contains("saved_bri")) {
                            int prevB = spEco.getInt("saved_bri", -1);
                            spEco.edit().remove("saved_bri").apply();
                            if (prevB > 0 && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(ctx))) {
                                try {
                                    Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, prevB);
                                } catch (Throwable ignored) {}
                            }
                        }
                        if (rooted) {
                            com.ilmi.termon.RootShell.cmd("settings put global low_power 0 2>/dev/null; for p in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$p\" ] || continue; m=$(cat \"$p/cpuinfo_max_freq\" 2>/dev/null); [ -n \"$m\" ] && echo \"$m\" > \"$p/scaling_max_freq\" 2>/dev/null; done; true");
                        } else {
                            try {
                                if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                    Settings.Global.putInt(ctx.getContentResolver(), "low_power", 0);
                                }
                            } catch (Throwable ignored) {}
                            long[] r = AntiFpsDropEngine.readRamInfo(ctx);
                            if (mode == ProfileState.MODE_TURBO || r[2] >= 75L) {
                                AntiFpsDropEngine.runQuickMemoryAndTrim(ctx, ShizukuBridge.isReady());
                            }
                        }
                        if (mode == ProfileState.MODE_TURBO) {
                            if (rooted) {
                                GovernorEngine.gaming();
                                GPUManager.gaming();
                                NetworkManager.gaming();
                            } else if (ShizukuBridge.isReady()) {
                                String fgG = GameDetector.getForegroundPackage(ctx);
                                String gPkg = (fgG != null && GameDetector.isGamePackage(ctx, fgG)) ? fgG : "";
                                ShizukuBridge.applyTurboShizuku(true, gPkg);
                                feedbackMsg = gPkg.isEmpty()
                                    ? Lang.t(ctx, "Shizuku Turbo ready: performance Game Mode activates on launch", "Turbo Shizuku siap: cmd Game Mode performance aktif saat game dibuka")
                                    : Lang.t(ctx, "Shizuku Turbo active for current game", "Turbo Shizuku aktif untuk game di layar");
                            } else {
                                feedbackMsg = Lang.t(ctx, "Turbo Mode (Non-Root): RAM refreshed; needs Shizuku/Root for CPU/GPU boost", "Mode Turbo (Non-Root): RAM disegarkan; butuh Shizuku/Root untuk boost CPU/GPU");
                            }
                        } else {
                            if (rooted) {
                                GovernorEngine.balanced();
                                GPUManager.balanced();
                                NetworkManager.idle();
                            } else if (ShizukuBridge.isReady()) {
                                ShizukuBridge.applyTurboShizuku(false, "");
                            }
                        }
                    }
                } catch (Throwable ignored) {}
                ProfileState.syncAllSurfaces(ctx);
                final String finalMsg = feedbackMsg;
                if (finalMsg != null) {
                    handler.post(() -> {
                        Context uiCtx = getContext();
                        if (isAdded() && uiCtx != null) {
                            Toast.makeText(uiCtx, finalMsg, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }).start();
        }
        updateTelemetryBanner();
    }

    private void updateTelemetryBanner() {
        new Thread(() -> {
            int cpuC = ThermalMap.cpuTemp();
            if (cpuC <= 0) {
                try {
                    int raw = NativeBridge.readCPUTemp();
                    cpuC = raw > 1000 ? raw / 1000 : raw;
                } catch (Throwable ignored) {}
            }
            int cpuPct = AntiFpsDropEngine.readCpuUsagePercent();
            Context ctx = getContext();
            long[] ramInfo = ctx != null ? AntiFpsDropEngine.readRamInfo(ctx) : new long[]{0L, 0L, 0L};
            String cpuPart = "CPU " + (cpuPct >= 0 ? cpuPct + "%" : "")
                + (cpuPct >= 0 && cpuC > 0 ? " · " : "")
                + (cpuC > 0 ? cpuC + "°C" : (cpuPct < 0 ? "--" : ""));
            final int fCpuC = cpuC;
            final int fRamPct = (int) ramInfo[2];
            final String fCpuTxt = cpuPart;
            final String fRamTxt = ramInfo[1] > 0L
                ? ("RAM " + AntiFpsDropEngine.formatRamCompact(ramInfo[0], ramInfo[1], fRamPct))
                : "RAM --";
            handler.post(() -> {
                if (!isAdded()) return;
                lastCpuTempC = fCpuC;
                lastRamPct = fRamPct;
                if (tvGamingTelemetry != null) tvGamingTelemetry.setText(fCpuTxt);
                if (tvGamingRamTelemetry != null) tvGamingRamTelemetry.setText(fRamTxt);
                updateGaugeFromTelemetry();
            });
        }).start();
    }

    private final android.content.BroadcastReceiver surfaceSyncReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isAdded()) return;
            syncSwitchesFromState();
            updateTelemetryBanner();
        }
    };

    @Override
    public void onStart() {
        super.onStart();
        ProfileState.registerListener(getContext(), prefListener);
        Context ctx = getContext();
        if (ctx != null) {
            android.content.IntentFilter filter = new android.content.IntentFilter("com.ilmi.termon.ACTION_SYNC_SURFACES");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(surfaceSyncReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                ctx.registerReceiver(surfaceSyncReceiver, filter);
            }
        }
    }

    @Override
    public void onStop() {
        ProfileState.unregisterListener(getContext(), prefListener);
        Context ctx = getContext();
        if (ctx != null) {
            try { ctx.unregisterReceiver(surfaceSyncReceiver); } catch (Throwable ignored) {}
        }
        super.onStop();
    }

    private void setupGameDeckAndPermCards() {
        Context ctx = getContext();
        if (ctx == null) return;
        if (switchAutoExitSmart != null) {
            SharedPreferences gsp = ctx.getSharedPreferences("termon_gaming_prefs", Context.MODE_PRIVATE);
            boolean privOk = RootHandler.isRooted() || ShizukuBridge.isReady();
            bindingSwitches = true;
            switchAutoExitSmart.setChecked(privOk && gsp.getBoolean("auto_exit_smart", false));
            bindingSwitches = false;
            switchAutoExitSmart.setOnCheckedChangeListener((v, checked) -> {
                if (bindingSwitches) return;
                HapticFeedback.tap(v);
                if (checked && !RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                    bindingSwitches = true;
                    switchAutoExitSmart.setChecked(false);
                    bindingSwitches = false;
                    Toast.makeText(ctx, Lang.t(ctx, "Enable Shizuku or Root for Auto-Exit Smart", "Aktifkan Shizuku atau Root untuk Auto-Exit Smart"), Toast.LENGTH_SHORT).show();
                    return;
                }
                gsp.edit().putBoolean("auto_exit_smart", checked).apply();
            });
        }
        if (cardGameDeck != null) {
            refreshGameDeckStatus();
            cardGameDeck.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                Context c = getContext();
                if (c != null) GameProfileDialogs.openGameDeckDialog(c, panelMaxHz, this::refreshGameDeckStatus);
            });
        }
        if (cardPermCheck != null) {
            refreshPermCheckCard();
            cardPermCheck.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                Context c = getContext();
                if (c != null) GameProfileDialogs.openPermCheckDialog(c, panelMaxHz, handler, () -> {
                    if (isAdded()) refreshPermCheckCard();
                });
            });
        }
    }

    private void refreshGameDeckStatus() {
        Context ctx = getContext();
        if (ctx == null) return;
        int cfgCount = ShizukuBridge.countConfiguredGameProfiles(ctx);
        boolean hasUsage = GameProfileDialogs.hasUsageStatsPerm(ctx);
        if (tvGameDeckStatus != null) {
            if (cfgCount > 0) {
                tvGameDeckStatus.setText(hasUsage
                    ? (cfgCount + Lang.t(ctx, " games configured · Auto-applies on launch", " game terkonfigurasi · Aktif otomatis saat game dibuka"))
                    : (cfgCount + Lang.t(ctx, " games configured · Enable Usage Access for auto", " game terkonfigurasi · Aktifkan Usage Access untuk otomatis")));
            } else {
                tvGameDeckStatus.setText(hasUsage
                    ? Lang.t(ctx, "Set automatic target Hz per game", "Atur target Hz otomatis per game")
                    : Lang.t(ctx, "Set automatic target Hz per game (requires Usage Access)", "Atur target Hz otomatis per game (butuh Usage Access)"));
            }
        }
        if (badgeGameDeckCount != null) {
            badgeGameDeckCount.setText(cfgCount > 0 ? (cfgCount + " Game") : Lang.t(ctx, "Setup", "Atur"));
        }
    }

    private void refreshPermCheckCard() {
        Context ctx = getContext();
        if (ctx == null) return;
        boolean rooted = RootHandler.isRooted();
        boolean shz = ShizukuBridge.isReady();
        boolean ovl = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
        boolean usage = GameProfileDialogs.hasUsageStatsPerm(ctx);
        int ok = (rooted || shz ? 1 : 0) + (ovl ? 1 : 0) + (usage ? 1 : 0);
        if (tvPermCheckStatus != null) {
            String privStr = rooted ? "Root" : (shz ? "Shizuku" : "Non-Root");
            tvPermCheckStatus.setText(privStr + " · Overlay " + (ovl ? "OK" : Lang.t(ctx, "Off", "Mati")) + " · Usage " + (usage ? "OK" : Lang.t(ctx, "Off", "Mati")));
        }
        if (badgePermCheck != null) {
            badgePermCheck.setText(ok == 3 ? Lang.t(ctx, "Ready", "Lengkap") : (ok + "/3"));
        }
    }

    private final SharedPreferences.OnSharedPreferenceChangeListener sidebarPrefListener = (sp, key) -> {
        if ("sidebar_enabled".equals(key)) {
            if (getActivity() != null) getActivity().runOnUiThread(this::syncSidebarSwitch);
        }
    };

    private void syncSidebarSwitch() {
        Context ctx = getContext();
        if (ctx == null || switchGpuBoost == null) return;
        boolean canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
        boolean on = canOverlay && FloatingMonitorService.sidebarRunning;
        if (!on && ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).getBoolean("sidebar_enabled", false)) {
            ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE).edit().putBoolean("sidebar_enabled", false).apply();
        }
        if (switchGpuBoost.isChecked() != on) {
            syncingSidebar = true;
            switchGpuBoost.setChecked(on);
            syncingSidebar = false;
        }
    }

    private void updateAlarmPillsUi(int pct) {
        Context c = getContext();
        if (c == null) return;
        boolean alarmOn = DailyPerfEngine.isChargeAlarmEnabled(c);
        if (rowChargeAlarmPills != null) rowChargeAlarmPills.setAlpha(alarmOn ? 1f : 0.50f);
        TextView[] pills = {btnAlarm75, btnAlarm80, btnAlarm85, btnAlarm90};
        int[] vals = {75, 80, 85, 90};
        for (int i = 0; i < pills.length; i++) {
            if (pills[i] == null) continue;
            boolean sel = (vals[i] == pct);
            if (sel) pills[i].setBackgroundResource(R.drawable.active_pill_bg);
            else pills[i].setBackground(null);
            pills[i].setTextColor(ContextCompat.getColor(c, sel ? R.color.on_accent : R.color.text_secondary));
        }
    }

    private void syncPrivilegeUi() {
        if (!isAdded() || getView() == null) return;
        boolean rootedNow = RootHandler.isRooted();
        boolean shzNow = !rootedNow && ShizukuBridge.isReady();
        Context pCtx = getContext();
        if (tvPrivilegePill != null) {
            tvPrivilegePill.setText(rootedNow ? Lang.t(pCtx, "Root · Full", "Root · Penuh") : (shzNow ? Lang.t(pCtx, "Shizuku · Partial", "Shizuku · Parsial") : Lang.t(pCtx, "Non-Root · Basic", "Non-Root · Dasar")));
        }
        TextView tvFpsTitle = getView().findViewById(R.id.tvFpsTitle);
        TextView tvRefreshTitle = getView().findViewById(R.id.tvRefreshTitle);
        if (tvFpsTitle != null) {
            tvFpsTitle.setText(Lang.t(pCtx, "FPS Stability", "Stabilitas FPS"));
            tvFpsTitle.setCompoundDrawables(null, null, null, null);
        }
        if (tvFpsSubtitle != null) {
            tvFpsSubtitle.setText(rootedNow
                ? Lang.t(pCtx, "OS fixed performance, uclamp & CPU min-freq", "Fixed performance OS, uclamp & min-freq CPU")
                : (shzNow ? Lang.t(pCtx, "OS fixed performance mode (no uclamp/kernel)", "Fixed performance mode OS (tanpa uclamp/kernel)") : Lang.t(pCtx, "Requires Shizuku or Root", "Memerlukan Shizuku atau Root")));
        }
        if (tvRefreshTitle != null) {
            tvRefreshTitle.setText(Lang.t(pCtx, "Screen Refresh Rate", "Refresh Rate Layar"));
            tvRefreshTitle.setCompoundDrawables(null, null, null, null);
        }
        if (btnRunOptimizer != null) {
            btnRunOptimizer.setText(rootedNow
                ? Lang.t(pCtx, "Optimize Kernel, I/O & RAM", "Optimasi Kernel, I/O & RAM")
                : (shzNow ? Lang.t(pCtx, "Clear Cache & Background", "Bersihkan Cache & Proses Latar") : Lang.t(pCtx, "Refresh App RAM", "Segarkan RAM Aplikasi")));
        }
        if (tvOptimizerStatus != null && btnRunOptimizer != null && btnRunOptimizer.isEnabled()) {
            tvOptimizerStatus.setText(rootedNow
                ? Lang.t(pCtx, "Tune storage I/O, game network, and free RAM.", "Setel I/O storage, jaringan game, dan bersihkan RAM.")
                : (shzNow ? Lang.t(pCtx, "Trim app cache and clear background processes.", "Trim Cache aplikasi dan bersihkan proses latar belakang.") : Lang.t(pCtx, "Safely refresh background app processes.", "Segarkan proses latar belakang aplikasi yang aman.")));
        }
        boolean bypassUnsupported = ChargingManager.isKnownUnsupported();
        if (bypassUnsupported && ChargingManager.isChargeLimitEnabled(pCtx)) {
            ChargingManager.setChargeLimitEnabled(pCtx, false);
        }
        if (switchChargeLimit != null) {
            boolean limitAvail = rootedNow && !bypassUnsupported;
            switchChargeLimit.setAlpha(limitAvail ? 1f : 0.50f);
            if (!limitAvail && switchChargeLimit.isChecked()) {
                bindingSwitches = true;
                switchChargeLimit.setChecked(false);
                bindingSwitches = false;
            }
        }
        if (rowChargeLimitPills != null) {
            boolean limitOn = rootedNow && !bypassUnsupported && ChargingManager.isChargeLimitEnabled(pCtx);
            rowChargeLimitPills.setAlpha(limitOn ? 1f : 0.50f);
        }
        boolean privOk = rootedNow || shzNow;
        if (switchAllCores != null) {
            switchAllCores.setAlpha(privOk ? 1f : 0.55f);
            if (!privOk && switchAllCores.isChecked()) {
                bindingSwitches = true;
                switchAllCores.setChecked(false);
                bindingSwitches = false;
            }
        }
        if (switchAutoExitSmart != null) {
            switchAutoExitSmart.setAlpha(privOk ? 1f : 0.55f);
            if (!privOk && switchAutoExitSmart.isChecked()) {
                bindingSwitches = true;
                switchAutoExitSmart.setChecked(false);
                bindingSwitches = false;
            }
        }
        updateHzPillsUi(privOk);
    }

    private void updateHzPillsUi(boolean privOk) {
        Context ctx = getContext();
        if (ctx == null) return;
        int savedHz = privOk ? ctx.getSharedPreferences("termon_hz_prefs", Context.MODE_PRIVATE).getInt("refresh_hz", 0) : 0;
        if (btnHz60 != null) {
            boolean on60 = privOk && savedHz == 60;
            btnHz60.setBackgroundResource(on60 ? R.drawable.active_pill_bg : R.drawable.badge_bg);
            btnHz60.setTextColor(ContextCompat.getColor(ctx, on60 ? R.color.on_accent : R.color.text_secondary));
            btnHz60.setAlpha(privOk ? 1f : 0.55f);
        }
        if (btnHz120 != null) {
            boolean on120 = privOk && savedHz >= 90;
            btnHz120.setBackgroundResource(on120 ? R.drawable.active_pill_bg : R.drawable.badge_bg);
            btnHz120.setTextColor(ContextCompat.getColor(ctx, on120 ? R.color.on_accent : R.color.text_secondary));
            btnHz120.setAlpha(privOk ? 1f : 0.55f);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        syncPrivilegeUi();
        syncSidebarSwitch();
        Context ctx = getContext();
        if (ctx != null) {
            ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(sidebarPrefListener);
        }
        syncSwitchesFromState();
        refreshGameDeckStatus();
        refreshPermCheckCard();
        int saved = ProfileState.getMode(getContext());
        applyProfile(saved, false);
    }

    @Override
    public void onPause() {
        super.onPause();
        Context ctx = getContext();
        if (ctx != null) {
            try {
                ctx.getSharedPreferences("termon_sidebar_prefs", Context.MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(sidebarPrefListener);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        handler.removeCallbacksAndMessages(null);
    }

    public void playWelcomeAnimation() {
        if (!isAdded()) return;
        if (gamingContent instanceof ViewGroup && gamingContent.getVisibility() == View.VISIBLE) {
            AnimationHelper.welcomePage((ViewGroup) gamingContent);
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden) playWelcomeAnimation();
    }

    private void updateLimitPillsUi(int selectedPct) {
        Context ctx = getContext();
        if (ctx == null) return;
        boolean bypassUnsupported = ChargingManager.isKnownUnsupported();
        if (bypassUnsupported && ChargingManager.isChargeLimitEnabled(ctx)) {
            ChargingManager.setChargeLimitEnabled(ctx, false);
        }
        boolean limitOn = RootHandler.isRooted() && !bypassUnsupported && ChargingManager.isChargeLimitEnabled(ctx);
        if (rowChargeLimitPills != null) rowChargeLimitPills.setAlpha(limitOn ? 1f : 0.50f);
        TextView[] pills = {btnLimit80, btnLimit85, btnLimit90};
        int[] vals = {80, 85, 90};
        for (int i = 0; i < pills.length; i++) {
            if (pills[i] == null) continue;
            boolean sel = vals[i] == selectedPct;
            if (sel) pills[i].setBackgroundResource(R.drawable.active_pill_bg);
            else pills[i].setBackground(null);
            pills[i].setTextColor(ContextCompat.getColor(ctx, sel ? R.color.on_accent : R.color.text_secondary));
        }
    }
}
