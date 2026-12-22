package com.ilmi.termon.ui;

import android.app.ActivityManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.button.MaterialButton;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.R;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.ChargingManager;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.core.TermonModuleManager;
import com.ilmi.termon.core.ThermalMap;
import com.ilmi.termon.ui.adapter.StatsAdapter;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class StatsActivity extends AppCompatActivity {
    private RecyclerView statsList;
    private StatsAdapter statsAdapter;
    private TextView tvDeviceModelTitle, tvDeviceKernelDetail;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService statsExec = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicLong pollGeneration = new java.util.concurrent.atomic.AtomicLong(0L);
    private volatile boolean statsStopped = false;
    private volatile boolean deviceRooted = false;
    private com.google.android.material.bottomsheet.BottomSheetDialog activeSensorDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_stats);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        android.view.View decorContent = findViewById(android.R.id.content);
        if (decorContent != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(decorContent, (v, insets) -> {
                androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return androidx.core.view.WindowInsetsCompat.CONSUMED;
            });
        }

        ViewGroup root = findViewById(R.id.statsRootContainer);
        if (root != null) AnimationHelper.welcomePage(root);
        AnimationHelper.attachInteractiveTree(root);

        android.view.View backBtn = findViewById(R.id.btnBack);
        if (backBtn != null) {
            AnimationHelper.attachPressScale(backBtn);
            backBtn.setOnClickListener(v -> finish());
        }

        tvDeviceModelTitle = findViewById(R.id.tvDeviceModelTitle);
        tvDeviceKernelDetail = findViewById(R.id.tvDeviceKernelDetail);
        MaterialButton btnSense = findViewById(R.id.btnOpenHardwareSense);
        MaterialButton btnDaemon = findViewById(R.id.btnInstallDaemon);

        if (btnSense != null) {
            btnSense.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
                StringBuilder sb = new StringBuilder();
                if (sm != null) {
                    int[] types = {
                        android.hardware.Sensor.TYPE_ACCELEROMETER,
                        android.hardware.Sensor.TYPE_GYROSCOPE,
                        android.hardware.Sensor.TYPE_LIGHT,
                        android.hardware.Sensor.TYPE_PROXIMITY,
                        android.hardware.Sensor.TYPE_MAGNETIC_FIELD
                    };
                    String[] names = {Lang.t(this, "Accelerometer", "Akselerometer"), Lang.t(this, "Gyroscope", "Giroskop"), Lang.t(this, "Light Sensor", "Sensor Cahaya"), Lang.t(this, "Proximity Sensor", "Sensor Jarak"), Lang.t(this, "Magnetic Compass", "Kompas Magnetik")};
                    for (int idx = 0; idx < types.length; idx++) {
                        android.hardware.Sensor s = sm.getDefaultSensor(types[idx]);
                        sb.append(names[idx]).append(": ").append(s != null ? Lang.t(this, "Available", "Tersedia") : Lang.t(this, "Not available", "Tidak ada")).append("\n");
                    }
                    sb.append(Lang.t(this, "\nTotal sensors detected: ", "\nTotal sensor terdeteksi: ")).append(sm.getSensorList(android.hardware.Sensor.TYPE_ALL).size());
                } else {
                    sb.append(Lang.t(this, "Sensor service unavailable.", "Layanan sensor tidak tersedia."));
                }
                if (activeSensorDialog != null) {
                    try { if (activeSensorDialog.isShowing()) activeSensorDialog.dismiss(); } catch (Throwable ignored) {}
                    activeSensorDialog = null;
                }
                com.google.android.material.bottomsheet.BottomSheetDialog bsd = new com.google.android.material.bottomsheet.BottomSheetDialog(this);
                activeSensorDialog = bsd;
                bsd.setOnDismissListener(dialog -> {
                    if (activeSensorDialog == bsd) activeSensorDialog = null;
                });
                android.widget.LinearLayout box = new android.widget.LinearLayout(this);
                box.setOrientation(android.widget.LinearLayout.VERTICAL);
                float d = getResources().getDisplayMetrics().density;
                int p = Math.round(20 * d);
                box.setPadding(p, Math.round(16 * d), p, p);
                box.setBackgroundResource(R.drawable.sheet_bg);

                android.widget.TextView titleTv = new android.widget.TextView(this);
                titleTv.setText(Lang.t(this, "Sensor Check Result", "Hasil Cek Sensor"));
                titleTv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text));
                titleTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f);
                titleTv.setTypeface(null, android.graphics.Typeface.BOLD);
                box.addView(titleTv);

                android.widget.TextView bodyTv = new android.widget.TextView(this);
                bodyTv.setText(sb.toString().trim());
                bodyTv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_secondary));
                bodyTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f);
                bodyTv.setLineSpacing(Math.round(4 * d), 1f);
                android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = Math.round(12 * d);
                blp.bottomMargin = Math.round(18 * d);
                bodyTv.setLayoutParams(blp);
                box.addView(bodyTv);

                com.google.android.material.button.MaterialButton closeBtn = new com.google.android.material.button.MaterialButton(this);
                closeBtn.setText(Lang.t(this, "Close", "Tutup"));
                closeBtn.setAllCaps(false);
                closeBtn.setCornerRadius(Math.round(12 * d));
                closeBtn.setOnClickListener(v2 -> bsd.dismiss());
                box.addView(closeBtn);

                bsd.setContentView(box);
                BottomSheetHelper.applyTransparentHost(bsd);
                bsd.show();
            });
        }

        if (btnDaemon != null) {
            btnDaemon.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                startActivity(new Intent(this, ModuleManagerActivity.class));
            });
        }

        loadDeviceAndRootInfo();

        statsList = findViewById(R.id.statsList);
        statsAdapter = new StatsAdapter();
        statsList.setLayoutManager(new LinearLayoutManager(this));
        statsList.setAdapter(statsAdapter);

        loadInitialStats();
    }

    @Override
    protected void onResume() {
        super.onResume();
        statsStopped = false;
        pollGeneration.incrementAndGet();
        loadDeviceAndRootInfo();
        handler.removeCallbacks(updateLoop);
        handler.post(updateLoop);
    }

    @Override
    protected void onPause() {
        statsStopped = true;
        pollGeneration.incrementAndGet();
        handler.removeCallbacks(updateLoop);
        super.onPause();
    }

    private void loadDeviceAndRootInfo() {
        if (tvDeviceModelTitle != null) {
            String mfr = Build.MANUFACTURER != null ? Build.MANUFACTURER.trim() : "";
            String mdl = Build.MODEL != null ? Build.MODEL.trim() : "";
            String title = mdl.toLowerCase(Locale.US).startsWith(mfr.toLowerCase(Locale.US))
                ? mdl
                : (mfr + " " + mdl).trim();
            tvDeviceModelTitle.setText(title);
        }
        new Thread(() -> {
            boolean rooted = false;
            boolean modReady = false;
            try {
                rooted = RootHandler.isRooted();
                modReady = rooted && TermonModuleManager.isModuleInstalled();
            } catch (Throwable ignored) {}
            deviceRooted = rooted;
            String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "-";
            final String detail = "Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ") · " + abi
                + "\nHardware: " + Build.HARDWARE + " / " + Build.BOARD
                + "\nKernel: " + System.getProperty("os.version", "-")
                + "\n" + Lang.t(this, "Root Access: ", "Akses Root: ") + (rooted ? Lang.t(this, "Active", "Aktif") : Lang.t(this, "Standard", "Standar"))
                + (rooted ? (" · " + Lang.t(this, "Module: ", "Module: ") + (modReady ? Lang.t(this, "Active", "Aktif") : Lang.t(this, "Not Installed", "Belum Terpasang"))) : "");
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (tvDeviceKernelDetail != null) tvDeviceKernelDetail.setText(detail);
            });
        }).start();
    }

    private void loadInitialStats() {
        List<StatsAdapter.StatItem> items = new ArrayList<>();
        items.add(new StatsAdapter.StatItem(Lang.t(this, "CPU Temperature", "Suhu CPU"), "--°C", R.drawable.ic_tel_cpu));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "GPU Temperature", "Suhu GPU"), "--°C", R.drawable.ic_tel_gpu));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "Battery Temperature", "Suhu Baterai"), "--°C", R.drawable.ic_tel_battery));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "CPU Frequency", "Frekuensi CPU"), "--", R.drawable.ic_hud_cpu));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "Battery", "Baterai"), "--%", R.drawable.ic_tel_battery));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "RAM Usage", "Penggunaan RAM"), "--", R.drawable.ic_gs_ram));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "Active Profile", "Profil Aktif"), ProfileState.getModeLabel(ProfileState.getMode(this)), R.drawable.ic_gs_hz));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "Network Optimization", "Optimasi Jaringan"), "--", R.drawable.ic_sec_port));
        items.add(new StatsAdapter.StatItem("Bypass Charging", "--", R.drawable.ic_gs_bypass));
        items.add(new StatsAdapter.StatItem("Smart Mode", ProfileState.isSmartModeEnabled(this) ? Lang.t(this, "Active", "Aktif") : "Manual", R.drawable.ic_tile_smart));
        items.add(new StatsAdapter.StatItem(Lang.t(this, "Thermal Alert Limit", "Batas Suhu Thermal"), ProfileState.getThermalAlertLimit(this) + "°C", R.drawable.ic_nav_thermal));
        statsAdapter.setStats(items);
    }

    private String parseFreqKhz(String raw) {
        if (raw == null) return null;
        String clean = raw.trim().replaceAll("[^0-9]", "");
        if (clean.isEmpty()) return null;
        try {
            long khz = Long.parseLong(clean);
            if (khz > 0) return (khz / 1000L) + " MHz";
        } catch (NumberFormatException ignored) {}
        return null;
    }

    private String readCpuFreq() {
        try (BufferedReader br = new BufferedReader(new FileReader("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"))) {
            String parsed = parseFreqKhz(br.readLine());
            if (parsed != null) return parsed;
        } catch (Exception ignored) {}
        if (RootHandler.isRooted()) {
            String out = RootHandler.executeCommand("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq 2>/dev/null");
            String parsed = parseFreqKhz(out);
            if (parsed != null) return parsed;
        } else if (ShizukuBridge.isReady()) {
            String out = ShizukuBridge.exec("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq 2>/dev/null");
            String parsed = parseFreqKhz(out);
            if (parsed != null) return parsed;
        }
        return Lang.t(this, "Unavailable", "Tidak terbaca");
    }

    private String readTcpCc() {
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/sys/net/ipv4/tcp_congestion_control"))) {
            String line = br.readLine();
            if (line != null && !line.trim().isEmpty()) return line.trim();
        } catch (Exception ignored) {}
        if (RootHandler.isRooted()) {
            String out = RootHandler.executeCommand("cat /proc/sys/net/ipv4/tcp_congestion_control 2>/dev/null");
            if (out != null && !out.trim().isEmpty()) return out.trim();
        }
        return null;
    }

    private String readRamUsage() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                double totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0);
                double usedGb = (mi.totalMem - mi.availMem) / (1024.0 * 1024.0 * 1024.0);
                return String.format(Locale.US, "%.1f / %.1f GB", usedGb, totalGb);
            }
        } catch (Exception ignored) {}
        return "--";
    }

    private final Runnable updateLoop = new Runnable() {
        @Override
        public void run() {
            if (statsStopped || isFinishing() || isDestroyed()) return;
            final long gen = pollGeneration.get();
            try {
                statsExec.execute(() -> {
                    if (statsStopped || pollGeneration.get() != gen) return;
                    final int cpuTemp = ThermalMap.cpuTemp();
                    int gTemp = ThermalMap.gpuTemp();
                    if (gTemp <= 0) {
                        try { gTemp = NativeBridge.readGPUTemp(); } catch (Throwable ignored) {}
                    }
                    final int gpuTemp = gTemp;
                    int bTemp = 0;
                    try { bTemp = NativeBridge.readBatteryTemp(); } catch (Throwable ignored) {}
                    int bPct = -1;
                    try {
                        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                        if (bi != null) {
                            int tenth = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                            if (bTemp <= 0 && tenth > 0) bTemp = tenth / 10;
                            int lvl = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                            int scl = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                            if (lvl >= 0 && scl > 0) bPct = (lvl * 100) / scl;
                        }
                    } catch (Throwable ignored) {}
                    final int batTemp = bTemp;
                    final int batPct = bPct;
                    final String freqStr = readCpuFreq();
                    final String ramStr = readRamUsage();
                    final boolean rootedNow = deviceRooted || RootHandler.isRooted();
                    final boolean bbrPref = ProfileState.isTcpBbrEnabled(StatsActivity.this);
                    final String tcpCc = readTcpCc();
                    final String netStatus;
                    if (!bbrPref) {
                        netStatus = tcpCc != null ? (Lang.t(StatsActivity.this, "Default (", "Standar (") + tcpCc + ")") : Lang.t(StatsActivity.this, "Off", "Nonaktif");
                    } else if ("bbr".equalsIgnoreCase(tcpCc)) {
                        netStatus = Lang.t(StatsActivity.this, "Active (BBR)", "Aktif (BBR)");
                    } else if (rootedNow) {
                        netStatus = tcpCc != null ? (Lang.t(StatsActivity.this, "Preference (", "Preferensi (") + tcpCc + ")") : Lang.t(StatsActivity.this, "Preference active", "Preferensi aktif");
                    } else {
                        netStatus = Lang.t(StatsActivity.this, "Preference (requires Root)", "Preferensi (butuh Root)");
                    }
                    final boolean bypassPref = ProfileState.isBypassEnabled(StatsActivity.this);
                    final boolean bypassSupported = rootedNow && ChargingManager.isBypassSupported();
                    final String bypassStatus;
                    if (rootedNow && !bypassSupported) {
                        bypassStatus = Lang.t(StatsActivity.this, "Not supported by kernel", "Tidak didukung kernel");
                    } else if (!bypassPref) {
                        bypassStatus = Lang.t(StatsActivity.this, "Off", "Nonaktif");
                    } else if (rootedNow) {
                        bypassStatus = Lang.t(StatsActivity.this, "Active", "Aktif");
                    } else {
                        bypassStatus = Lang.t(StatsActivity.this, "Preference (requires Root)", "Preferensi (butuh Root)");
                    }

                    runOnUiThread(() -> {
                        if (statsStopped || pollGeneration.get() != gen || isFinishing() || isDestroyed()) return;
                        statsAdapter.updateStat(0, cpuTemp > 0 ? (cpuTemp + "°C") : "N/A");
                        statsAdapter.updateStat(1, gpuTemp > 0 ? (gpuTemp + "°C") : "N/A");
                        statsAdapter.updateStat(2, batTemp > 0 ? (batTemp + "°C") : "N/A");
                        statsAdapter.updateStat(3, freqStr);
                        statsAdapter.updateStat(4, batPct >= 0 ? (batPct + "%") : "--");
                        statsAdapter.updateStat(5, ramStr);
                        statsAdapter.updateStat(6, ProfileState.getModeLabel(ProfileState.getMode(StatsActivity.this)));
                        statsAdapter.updateStat(7, netStatus);
                        statsAdapter.updateStat(8, bypassStatus);
                        statsAdapter.updateStat(9, ProfileState.isSmartModeEnabled(StatsActivity.this) ? Lang.t(StatsActivity.this, "Active", "Aktif") : "Manual");
                        statsAdapter.updateStat(10, ProfileState.getThermalAlertLimit(StatsActivity.this) + "°C");
                        handler.removeCallbacks(updateLoop);
                        handler.postDelayed(updateLoop, 2000);
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException ignored) {}
        }
    };

    @Override
    protected void onDestroy() {
        statsStopped = true;
        pollGeneration.incrementAndGet();
        handler.removeCallbacks(updateLoop);
        if (activeSensorDialog != null) {
            try { if (activeSensorDialog.isShowing()) activeSensorDialog.dismiss(); } catch (Throwable ignored) {}
            activeSensorDialog = null;
        }
        statsExec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
    }
}
