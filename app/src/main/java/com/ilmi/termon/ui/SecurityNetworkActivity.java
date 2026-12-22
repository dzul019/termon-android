package com.ilmi.termon.ui;

import android.animation.AnimatorSet;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.ilmi.termon.R;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.StealthAdBlocker;
import com.ilmi.termon.core.TermonModuleManager;
import com.ilmi.termon.perception.NetworkMonitor;
import com.ilmi.termon.security.KernelSecurityAuditor;
import com.ilmi.termon.security.SecurityScanner;
import com.ilmi.termon.security.SecurityToolkit;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.util.ArrayList;
import java.util.List;

public class SecurityNetworkActivity extends AppCompatActivity {
    private final SecurityAuditRunner auditRunner = new SecurityAuditRunner(this);
    final java.util.concurrent.ExecutorService bgExec = java.util.concurrent.Executors.newFixedThreadPool(2);
    void runBg(Runnable r) {
        try { if (!bgExec.isShutdown()) bgExec.execute(r); } catch (Throwable ignored) {}
    }
    void runUi(Runnable r) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
    }
    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (secDotPulse != null) {
            secDotPulse.cancel();
            secDotPulse = null;
        }
        try { bgExec.shutdownNow(); } catch (Throwable ignored) {}
    }
    TextView tvSummary, tvDetail, tvRootModeChip, tvScanPhase, tvScanBadge, tvScanSummaryBox, tvAdblockSub, tvPingResult, tvSecurityScore;
    TextView tabSecAll, tabSecPrivacy, tabSecNetwork, tabSecRoot;
    View sectionAudit, sectionNetwork, sectionRoot, skeletonSecurity, secNetRootView;
    AnimatorSet secDotPulse;
    boolean firstRevealDone = false;
    LinearLayout scanChecklistContainer;
    ProgressBar scanProgressBar;
    MaterialButton btnScanMalware, btnCleanThreats;
    View btnScanPorts, btnAuditPermissions, btnAuditSideloadCa, btnAddWhitelist, btnPingTest, btnOpenPrivateDns;
    SwitchMaterial switchAdblock;
    boolean binding = false;
    boolean scanning = false;
    String lastAuditContext = "";

    ActivityResultLauncher<String> exifPhotoPicker;
    ActivityResultLauncher<String> shaFilePicker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_security_network);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { getWindow().setHideOverlayWindows(true); } catch (Throwable ignored) {}
        }
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        View decorContent = findViewById(android.R.id.content);
        if (decorContent != null) {
            decorContent.setFilterTouchesWhenObscured(true);
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(decorContent, (v, insets) -> {
                androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return androidx.core.view.WindowInsetsCompat.CONSUMED;
            });
        }

        exifPhotoPicker = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (uri == null) return;
            Toast.makeText(this, Lang.t(this, "Stripping EXIF metadata...", "Membersihkan metadata EXIF..."), Toast.LENGTH_SHORT).show();
            runBg(() -> {
                String res = SecurityToolkit.stripPhotoExif(this, uri);
                runUi(() -> BottomSheetHelper.showConfirm(this, Lang.t(this, "Strip Photo Metadata", "Hapus Info Foto"), res, Lang.t(this, "Close", "Tutup"), false, null));
            });
        });

        shaFilePicker = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (uri == null) return;
            Toast.makeText(this, Lang.t(this, "Computing SHA-256...", "Menghitung SHA-256..."), Toast.LENGTH_SHORT).show();
            runBg(() -> {
                String res = SecurityToolkit.computeSha256(this, uri);
                runUi(() -> BottomSheetHelper.showConfirm(this, Lang.t(this, "SHA-256 Checksum", "Checksum SHA-256"), res != null ? res : Lang.t(this, "Failed to read file.", "Gagal membaca berkas."), Lang.t(this, "Copy", "Salin"), false, () -> {
                    if (res != null) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("sha256", res));
                            Toast.makeText(this, Lang.t(this, "SHA-256 copied", "SHA-256 disalin"), Toast.LENGTH_SHORT).show();
                        }
                    }
                }));
            });
        });

        NetworkMonitor.getInstance().init(this);
        skeletonSecurity = findViewById(R.id.skeleton_security);
        secNetRootView = findViewById(R.id.secNetRoot);
        ViewGroup root = (ViewGroup) secNetRootView;
        AnimationHelper.attachInteractiveTree(root);

        View backBtn = findViewById(R.id.btnBackSecNet);
        if (backBtn != null) {
            AnimationHelper.attachPressScale(backBtn);
            backBtn.setOnClickListener(v -> finish());
        }

        tvSummary = findViewById(R.id.tvSecNetSummary);
        tvDetail = findViewById(R.id.tvSecNetDetail);
        tvRootModeChip = findViewById(R.id.tvRootModeChip);
        tvScanPhase = findViewById(R.id.tvScanPhase);
        tvScanBadge = findViewById(R.id.tvScanBadge);
        tvScanSummaryBox = findViewById(R.id.tvScanSummaryBox);
        tvAdblockSub = findViewById(R.id.tvAdblockSub);
        tvPingResult = findViewById(R.id.tvPingResult);
        tvSecurityScore = findViewById(R.id.tvSecurityScore);
        scanChecklistContainer = findViewById(R.id.scanChecklistContainer);
        scanProgressBar = findViewById(R.id.scanProgressBar);

        tabSecAll = findViewById(R.id.tabSecAll);
        tabSecPrivacy = findViewById(R.id.tabSecPrivacy);
        tabSecNetwork = findViewById(R.id.tabSecNetwork);
        tabSecRoot = findViewById(R.id.tabSecRoot);
        sectionAudit = findViewById(R.id.sectionAudit);
        sectionNetwork = findViewById(R.id.sectionNetwork);
        sectionRoot = findViewById(R.id.sectionRoot);

        btnScanMalware = findViewById(R.id.btnScanMalware);
        btnScanPorts = findViewById(R.id.btnScanPorts);
        btnCleanThreats = findViewById(R.id.btnCleanThreats);
        btnAddWhitelist = findViewById(R.id.btnAddWhitelist);
        btnAuditPermissions = findViewById(R.id.btnAuditPermissions);
        btnAuditSideloadCa = findViewById(R.id.btnAuditSideloadCa);
        btnPingTest = findViewById(R.id.btnPingTest);
        
        btnOpenPrivateDns = findViewById(R.id.btnOpenPrivateDns);
        AnimationHelper.attachPressScale(btnScanMalware);
        AnimationHelper.attachPressScale(btnCleanThreats);
        AnimationHelper.attachPressScale(btnScanPorts);
        AnimationHelper.attachPressScale(btnAddWhitelist);
        AnimationHelper.attachPressScale(btnAuditPermissions);
        AnimationHelper.attachPressScale(btnAuditSideloadCa);
        AnimationHelper.attachPressScale(btnPingTest);
        AnimationHelper.attachPressScale(btnOpenPrivateDns);
        
        switchAdblock = findViewById(R.id.switchSecAdblock);

        setupFilterTabs();
        setupPrivacyTools();
        setupRootTools();

        
        refreshSummary();

        boolean rootedAd = com.ilmi.termon.core.RootHandler.isRooted();
        binding = true;
        switchAdblock.setChecked(rootedAd && StealthAdBlocker.isEnabled(this));
        switchAdblock.setAlpha(rootedAd ? 1f : 0.55f);
        binding = false;
        tvAdblockSub.setText(rootedAd
            ? (Lang.t(this, "Blocklist: ", "Daftar blokir: ") + StealthAdBlocker.getBlockedDomainCount() + Lang.t(this, " ad hosts", " host iklan"))
            : Lang.t(this, "Requires Root · Use Private DNS in Network menu to block ads without Root", "Perlu Root · Gunakan Private DNS di menu Jaringan untuk blokir iklan tanpa Root"));

        switchAdblock.setOnCheckedChangeListener((v, checked) -> {
            if (binding) return;
            HapticFeedback.tap(v);
            if (!com.ilmi.termon.core.RootHandler.isRooted()) {
                binding = true;
                switchAdblock.setChecked(false);
                binding = false;
                Toast.makeText(this, Lang.t(this, "Host Ad Blocker requires Root access (use Private DNS for Non-Root)", "Blokir Iklan Host memerlukan akses Root (pakai Private DNS untuk Non-Root)"), Toast.LENGTH_SHORT).show();
                return;
            }
            runBg(() -> {
                boolean ok = StealthAdBlocker.setEnabled(this, checked);
                runUi(() -> {
                    if (!ok && checked) {
                        binding = true;
                        switchAdblock.setChecked(false);
                        binding = false;
                    }
                    String msg = checked
                        ? (ok ? Lang.t(this, "Host Ad Blocker Active", "Blokir Iklan Host Aktif") : Lang.t(this, "Failed to enable Host Ad Blocker", "Gagal mengaktifkan Blokir Iklan Host"))
                        : Lang.t(this, "Host Ad Blocker Off", "Blokir Iklan Host Nonaktif");
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    refreshSummary();
                });
            });
        });

        btnAddWhitelist.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            if (!RootHandler.isRooted()) {
                Toast.makeText(this, Lang.t(this, "Host Whitelist requires Root access", "Whitelist Host memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                return;
            }
            BottomSheetHelper.showInput(
                this,
                Lang.t(this, "Add Domain Whitelist", "Tambah Whitelist Domain"),
                Lang.t(this, "Whitelisted domains will not be blocked by the Host Ad Blocker.", "Domain yang masuk whitelist tidak akan diblokir oleh Blokir Iklan Host."),
                Lang.t(this, "e.g. ads.example.com", "contoh: ads.example.com"),
                Lang.t(this, "Save", "Simpan"),
                dom -> {
                    String clean = dom != null ? dom.trim().toLowerCase(java.util.Locale.US) : "";
                    if (!clean.matches("^[a-z0-9.-]+\\.[a-z]{2,}$") || clean.contains("..")) {
                        Toast.makeText(this, Lang.t(this, "Invalid domain format", "Format domain tidak valid"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    runBg(() -> {
                        StealthAdBlocker.addWhitelist(this, clean);
                        runUi(() -> Toast.makeText(this, Lang.t(this, "Added to whitelist: ", "Ditambahkan ke whitelist: ") + clean, Toast.LENGTH_SHORT).show());
                    });
                }
            );
        });

        btnScanMalware.setOnClickListener(v -> {
            if (scanning) return;
            HapticFeedback.tap(v);
            runDeepSecurityScan();
        });

        btnCleanThreats.setOnClickListener(v -> {
            if (scanning) return;
            HapticFeedback.tap(v);
            if (!RootHandler.isRooted()) {
                Toast.makeText(this, Lang.t(this, "System threat cleanup requires Root access", "Pembersihan ancaman sistem memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                return;
            }
            scanning = true;
            setScanControlsEnabled(false);
            updateScanBadge(Lang.t(this, "CLEANING", "MEMBERSIHKAN"), R.color.orange);
            tvScanPhase.setVisibility(View.VISIBLE); tvScanPhase.setText(Lang.t(this, "Running threat cleanup (Root)...", "Menjalankan pembersihan ancaman (Root)..."));
            scanProgressBar.setVisibility(View.VISIBLE);
            scanProgressBar.setIndeterminate(true);
            runBg(() -> {
                String res = SecurityScanner.remediateAll(this);
                runUi(() -> {
                    scanning = false;
                    setScanControlsEnabled(true);
                    scanProgressBar.setIndeterminate(false);
                    AnimationHelper.animateProgress(scanProgressBar, 100);
                    btnCleanThreats.setVisibility(View.GONE);
                    updateScanBadge(Lang.t(this, "DONE", "SELESAI"), R.color.accent);
                    tvScanPhase.setVisibility(View.VISIBLE); tvScanPhase.setText(Lang.t(this, "Cleanup complete", "Pembersihan selesai"));
                    tvScanSummaryBox.setVisibility(View.VISIBLE);
                    tvScanSummaryBox.setText(res != null ? res.trim() : Lang.t(this, "Threat cleanup complete.", "Pembersihan ancaman selesai."));
                });
            });
        });

        btnScanPorts.setOnClickListener(v -> {
            if (scanning) return;
            HapticFeedback.tap(v);
            runPortScan();
        });

        if (btnAuditPermissions != null) {
            btnAuditPermissions.setOnClickListener(v -> {
                if (scanning) return;
                HapticFeedback.tap(v);
                runPrivacyPermissionAudit();
            });
        }

        if (btnAuditSideloadCa != null) {
            btnAuditSideloadCa.setOnClickListener(v -> {
                if (scanning) return;
                HapticFeedback.tap(v);
                runSideloadAndCaAudit();
            });
        }

        

        if (btnOpenPrivateDns != null) {
            btnOpenPrivateDns.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                boolean canAutoDns = com.ilmi.termon.core.RootHandler.isRooted() || com.ilmi.termon.core.ShizukuBridge.isReady();
                String[] dnsOpts = canAutoDns
                    ? new String[]{
                        Lang.t(this, "AdGuard DNS (dns.adguard-dns.com · Ad Block)", "AdGuard DNS (dns.adguard-dns.com · Blokir Iklan)"),
                        Lang.t(this, "Cloudflare (one.one.one.one · Fast)", "Cloudflare (one.one.one.one · Cepat)"),
                        "Quad9 (dns.quad9.net · Anti Malware)",
                        Lang.t(this, "Turn Off Private DNS (Reset to Auto)", "Matikan Private DNS (Kembali Otomatis)")
                    }
                    : new String[]{
                        Lang.t(this, "Copy AdGuard DNS (dns.adguard-dns.com) & Open Settings", "Salin AdGuard DNS (dns.adguard-dns.com) & Buka Setelan"),
                        Lang.t(this, "Copy Cloudflare (one.one.one.one) & Open Settings", "Salin Cloudflare (one.one.one.one) & Buka Setelan"),
                        Lang.t(this, "Copy Quad9 (dns.quad9.net) & Open Settings", "Salin Quad9 (dns.quad9.net) & Buka Setelan")
                    };
                String curDnsMode = "";
                String curDnsHost = "";
                try {
                    String m = Settings.Global.getString(getContentResolver(), "private_dns_mode");
                    String h = Settings.Global.getString(getContentResolver(), "private_dns_specifier");
                    if (m != null) curDnsMode = m.trim().toLowerCase(java.util.Locale.US);
                    if (h != null) curDnsHost = h.trim().toLowerCase(java.util.Locale.US);
                } catch (Throwable ignored) {}
                int curDnsIdx = -1;
                String activeDnsLabel;
                if ("hostname".equals(curDnsMode) && !curDnsHost.isEmpty()) {
                    activeDnsLabel = curDnsHost;
                    if (canAutoDns) {
                        if (curDnsHost.contains("adguard")) curDnsIdx = 0;
                        else if (curDnsHost.contains("one.one.one.one") || curDnsHost.contains("cloudflare")) curDnsIdx = 1;
                        else if (curDnsHost.contains("quad9")) curDnsIdx = 2;
                    }
                } else if ("off".equals(curDnsMode)) {
                    activeDnsLabel = Lang.t(this, "Off", "Nonaktif");
                    if (canAutoDns) curDnsIdx = 3;
                } else {
                    activeDnsLabel = Lang.t(this, "Automatic", "Otomatis");
                    if (canAutoDns) curDnsIdx = 3;
                }
                String dnsSub = canAutoDns
                    ? (Lang.t(this, "Active on device: ", "Aktif di HP: ") + activeDnsLabel + Lang.t(this, " · Apply automatically via Root/Shizuku.", " · Terapkan otomatis via Root/Shizuku."))
                    : (Lang.t(this, "Active on device: ", "Aktif di HP: ") + activeDnsLabel + Lang.t(this, " · Pick a DNS host then paste it in Android Private DNS settings.", " · Pilih host DNS lalu tempel di menu DNS Pribadi Android."));
                BottomSheetHelper.showOptions(this, Lang.t(this, "Private DNS (Ad Blocker)", "Private DNS (Blokir Iklan)"), dnsSub, dnsOpts, curDnsIdx, idx -> {
                    if (canAutoDns && idx == 3) {
                        runBg(() -> {
                            String cmd = "settings put global private_dns_mode opportunistic 2>/dev/null";
                            if (RootHandler.isRooted()) {
                                RootHandler.executeCommand(cmd);
                            } else {
                                com.ilmi.termon.core.ShizukuBridge.exec(cmd);
                            }
                            String after = null;
                            try { after = Settings.Global.getString(getContentResolver(), "private_dns_mode"); } catch (Throwable ignored) {}
                            boolean ok = after == null || "opportunistic".equalsIgnoreCase(after.trim()) || "off".equalsIgnoreCase(after.trim());
                            runUi(() -> {
                                Toast.makeText(this, ok ? Lang.t(this, "Private DNS reset to Automatic", "Private DNS dikembalikan ke Otomatis") : Lang.t(this, "Failed to update Private DNS", "Gagal mengubah Private DNS"), Toast.LENGTH_SHORT).show();
                                refreshSummary();
                            });
                        });
                        return;
                    }
                    String host = idx == 1 ? "one.one.one.one" : (idx == 2 ? "dns.quad9.net" : "dns.adguard-dns.com");
                    if (canAutoDns) {
                        runBg(() -> {
                            String cmd = "settings put global private_dns_specifier " + host + " 2>/dev/null; settings put global private_dns_mode hostname 2>/dev/null";
                            if (com.ilmi.termon.core.RootHandler.isRooted()) {
                                com.ilmi.termon.core.RootHandler.executeCommand(cmd);
                            } else {
                                com.ilmi.termon.core.ShizukuBridge.exec(cmd);
                            }
                            String afterMode = null;
                            String afterHost = null;
                            try {
                                afterMode = Settings.Global.getString(getContentResolver(), "private_dns_mode");
                                afterHost = Settings.Global.getString(getContentResolver(), "private_dns_specifier");
                            } catch (Throwable ignored) {}
                            boolean ok = "hostname".equalsIgnoreCase(afterMode != null ? afterMode.trim() : "")
                                && host.equalsIgnoreCase(afterHost != null ? afterHost.trim() : "");
                            runUi(() -> {
                                Toast.makeText(this, ok ? (Lang.t(this, "Private DNS active: ", "Private DNS aktif: ") + host) : Lang.t(this, "Failed to apply Private DNS", "Gagal menerapkan Private DNS"), Toast.LENGTH_LONG).show();
                                refreshSummary();
                            });
                        });
                        return;
                    }
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("private_dns", host));
                    Toast.makeText(this, host + Lang.t(this, " copied, paste in Private DNS settings", " disalin, tempel di DNS Pribadi"), Toast.LENGTH_LONG).show();
                    try {
                        startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                    } catch (Throwable ignored) {
                        try {
                            startActivity(new Intent(Settings.ACTION_SETTINGS));
                        } catch (Exception ignored2) {}
                    }
                });
            });
        }

        

        btnPingTest.setOnClickListener(v -> {
            HapticFeedback.tap(v);
            runDnsSslAudit();
        });
    }

    void setupFilterTabs() {
        TextView[] tabs = {tabSecAll, tabSecPrivacy, tabSecNetwork, tabSecRoot};
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            if (tabs[i] == null) continue;
            AnimationHelper.attachPressScale(tabs[i]);
            tabs[i].setOnClickListener(v -> {
                HapticFeedback.tap(v);
                AnimationHelper.popView(v);
                selectFilterTab(idx);
            });
        }
        selectFilterTab(0);
    }

    void selectFilterTab(int idx) {
        TextView[] tabs = {tabSecAll, tabSecPrivacy, tabSecNetwork, tabSecRoot};
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] == null) continue;
            boolean active = (i == idx);
            tabs[i].setBackgroundResource(active ? R.drawable.active_pill_bg : 0);
            tabs[i].setTextColor(ContextCompat.getColor(this, active ? R.color.on_accent : R.color.text_secondary));
            tabs[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            tabs[i].setAlpha(1f);
        }
        if (sectionAudit != null) sectionAudit.setVisibility(idx == 0 || idx == 1 ? View.VISIBLE : View.GONE);
        if (sectionNetwork != null) sectionNetwork.setVisibility(idx == 0 || idx == 2 ? View.VISIBLE : View.GONE);
        if (sectionRoot != null) sectionRoot.setVisibility(idx == 0 || idx == 3 ? View.VISIBLE : View.GONE);

        if (firstRevealDone) {
            View target = idx == 1 ? sectionAudit : (idx == 2 ? sectionNetwork : (idx == 3 ? sectionRoot : secNetRootView));
            if (target != null && target.getVisibility() == View.VISIBLE) {
                target.animate().cancel();
                target.setAlpha(0f);
                target.animate().alpha(1f).setDuration(150L).start();
            }
        }
    }

    void setupPrivacyTools() {
        View rowExif = findViewById(R.id.rowStripExif);
        if (rowExif != null) {
            AnimationHelper.attachPressScale(rowExif);
            rowExif.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                try {
                    exifPhotoPicker.launch("image/*");
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(this, Lang.t(this, "File picker unavailable", "Pemilih berkas tidak tersedia"), Toast.LENGTH_SHORT).show();
                }
            });
        }

        View rowUrlHash = findViewById(R.id.rowCheckUrlHash);
        if (rowUrlHash != null) {
            AnimationHelper.attachPressScale(rowUrlHash);
            rowUrlHash.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                String[] opts = {Lang.t(this, "Inspect Link (Phishing / Redirect)", "Periksa Tautan (Phishing / Redirect)"), Lang.t(this, "Compute File SHA-256 (APK / ZIP)", "Hitung SHA-256 Berkas (APK / ZIP)")};
                BottomSheetHelper.showOptions(this, Lang.t(this, "Link & File Inspector", "Pemeriksa Tautan & Berkas"), Lang.t(this, "Choose a local inspection type:", "Pilih jenis pemeriksaan lokal:"), opts, -1, idx -> {
                    if (idx == 0) {
                        BottomSheetHelper.showInput(this, Lang.t(this, "Link Safety Check", "Cek Keamanan Tautan"), Lang.t(this, "Paste a URL to check HTTPS, URL shorteners, and phishing indicators.", "Tempel URL untuk memeriksa HTTPS, pemendek link, dan indikator phishing."), "https://example.com", Lang.t(this, "Check", "Periksa"), url -> {
                            String res = SecurityToolkit.analyzeUrl(url);
                            lastAuditContext = res;
                            BottomSheetHelper.showConfirm(this, Lang.t(this, "Link Check Result", "Hasil Cek Tautan"), res, Lang.t(this, "Close", "Tutup"), false, null);
                        });
                    } else {
                        try {
                            shaFilePicker.launch("*/*");
                        } catch (ActivityNotFoundException e) {
                            Toast.makeText(this, Lang.t(this, "File picker unavailable", "Pemilih berkas tidak tersedia"), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            });
        }

        View rowClip = findViewById(R.id.rowClearClipboard);
        if (rowClip != null) {
            AnimationHelper.attachPressScale(rowClip);
            rowClip.setOnClickListener(v -> {
                HapticFeedback.success(v);
                boolean ok = SecurityToolkit.clearClipboard(this);
                Toast.makeText(this, ok ? Lang.t(this, "Clipboard cleared", "Clipboard berhasil dibersihkan") : Lang.t(this, "Failed to clear clipboard", "Gagal membersihkan clipboard"), Toast.LENGTH_SHORT).show();
            });
        }
    }

    void setupRootTools() {
        if (sectionRoot != null && !com.ilmi.termon.core.RootHandler.isRooted()) {
            sectionRoot.setAlpha(0.60f);
        }
        View rowFw = findViewById(R.id.rowRootFirewall);
        if (rowFw != null) {
            AnimationHelper.attachPressScale(rowFw);
            rowFw.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (!RootHandler.isRooted()) {
                    Toast.makeText(this, Lang.t(this, "Per-App Firewall requires Root access", "Firewall Per-Aplikasi memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                    return;
                }
                openFirewallPicker();
            });
        }

        View rowConn = findViewById(R.id.rowRootLiveConn);
        if (rowConn != null) {
            AnimationHelper.attachPressScale(rowConn);
            rowConn.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (!RootHandler.isRooted()) {
                    Toast.makeText(this, Lang.t(this, "Live Connections requires Root access", "Koneksi Aktif memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                    return;
                }
                Toast.makeText(this, Lang.t(this, "Reading live connections...", "Membaca koneksi aktif..."), Toast.LENGTH_SHORT).show();
                runBg(() -> {
                    String res = SecurityToolkit.getLiveConnectionsRoot();
                    lastAuditContext = res;
                    runUi(() -> BottomSheetHelper.showConfirm(this, Lang.t(this, "Live Connections (Root)", "Koneksi Aktif (Root)"), res, Lang.t(this, "Close", "Tutup"), false, null));
                });
            });
        }

        View rowMagisk = findViewById(R.id.rowRootMagisk);
        if (rowMagisk != null) {
            AnimationHelper.attachPressScale(rowMagisk);
            rowMagisk.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                startActivity(new Intent(this, ModuleManagerActivity.class));
            });
        }

        View rowKernel = findViewById(R.id.rowRootKernelAudit);
        if (rowKernel != null) {
            AnimationHelper.attachPressScale(rowKernel);
            rowKernel.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (!com.ilmi.termon.core.RootHandler.isRooted()) {
                    Toast.makeText(this, Lang.t(this, "Root access required for deep kernel & partition audit", "Perlu akses Root untuk audit mendalam kernel & partisi"), Toast.LENGTH_SHORT).show();
                    return;
                }
                Toast.makeText(this, Lang.t(this, "Scanning kernel, modules & /system partition...", "Memindai kernel, Module & partisi /system..."), Toast.LENGTH_SHORT).show();
                runBg(() -> {
                    KernelSecurityAuditor.DeepAuditReport rep = KernelSecurityAuditor.runFullAudit(this);
                    StringBuilder sb = new StringBuilder();
                    for (KernelSecurityAuditor.AuditItem it : rep.items) {
                        sb.append("[").append(it.status).append("] ").append(it.title).append("\n").append(it.evidence).append("\n\n");
                    }
                    final String txt = sb.length() > 0 ? sb.toString().trim() : Lang.t(this, "No kernel or partition anomalies detected.", "Tidak ada anomali kernel/partisi terdeteksi.");
                    runUi(() -> BottomSheetHelper.showConfirm(this, Lang.t(this, "Kernel & Partition Audit (Root)", "Audit Kernel & Partisi (Root)"), txt, Lang.t(this, "Close", "Tutup"), false, null));
                });
            });
        }

        View rowQuarantine = findViewById(R.id.rowRootQuarantine);
        if (rowQuarantine != null) {
            AnimationHelper.attachPressScale(rowQuarantine);
            rowQuarantine.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                if (!RootHandler.isRooted()) {
                    Toast.makeText(this, Lang.t(this, "App Quarantine requires Root access", "Karantina Aplikasi memerlukan akses Root"), Toast.LENGTH_SHORT).show();
                    return;
                }
                openQuarantinePicker();
            });
        }
    }

    void openFirewallPicker() {
        runBg(() -> {
            List<SecurityToolkit.AppEntry> apps = SecurityToolkit.listUserAppsForFirewall(this);
            runUi(() -> {
                if (apps.isEmpty()) {
                    Toast.makeText(this, Lang.t(this, "No user apps found", "Tidak ada aplikasi pengguna ditemukan"), Toast.LENGTH_SHORT).show();
                    return;
                }
                int limit = apps.size();
                String[] labels = new String[limit];
                for (int i = 0; i < limit; i++) {
                    SecurityToolkit.AppEntry a = apps.get(i);
                    labels[i] = (a.blocked ? Lang.t(this, "[BLOCKED] ", "[DIBLOKIR] ") : "") + a.label;
                }
                BottomSheetHelper.showOptions(this, Lang.t(this, "Per-App Firewall (Root)", "Firewall Per-Aplikasi (Root)"), Lang.t(this, "Tap an app to block or restore its internet access.", "Ketuk aplikasi untuk memblokir atau membuka akses internet di perangkat."), labels, -1, idx -> {
                    if (idx < 0 || idx >= limit) return;
                    SecurityToolkit.AppEntry chosen = apps.get(idx);
                    boolean nextBlock = !chosen.blocked;
                    runBg(() -> {
                        boolean ok = SecurityToolkit.toggleAppFirewall(this, chosen.uid, nextBlock);
                        runUi(() -> Toast.makeText(
                            this,
                            ok ? (chosen.label + (nextBlock ? Lang.t(this, " blocked from internet", " diblokir dari internet") : Lang.t(this, " allowed internet access", " diizinkan ke internet")))
                               : Lang.t(this, "Root access required to apply Firewall", "Butuh akses Root untuk menerapkan Firewall"),
                            Toast.LENGTH_SHORT
                        ).show());
                    });
                });
            });
        });
    }

    void openQuarantinePicker() {
        runBg(() -> {
            List<SecurityToolkit.AppEntry> apps = SecurityToolkit.listUserAppsForFirewall(this, false);
            runUi(() -> {
                if (apps.isEmpty()) return;
                int limit = apps.size();
                String[] labels = new String[limit];
                for (int i = 0; i < limit; i++) labels[i] = apps.get(i).label;
                BottomSheetHelper.showOptions(this, Lang.t(this, "App Quarantine (Root)", "Karantina Aplikasi (Root)"), Lang.t(this, "Select an app to suspend or re-enable.", "Pilih aplikasi untuk dibekukan (suspend) atau diaktifkan lagi."), labels, -1, idx -> {
                    if (idx < 0 || idx >= limit) return;
                    SecurityToolkit.AppEntry chosen = apps.get(idx);
                    String[] acts = {Lang.t(this, "Freeze (Suspend)", "Bekukan (Suspend)"), Lang.t(this, "Re-enable (Unsuspend)", "Aktifkan Kembali (Unsuspend)"), Lang.t(this, "Safe Remove (--user 0)", "Hapus Aman (--user 0)")};
                    BottomSheetHelper.showOptions(this, chosen.label, chosen.packageName, acts, -1, actIdx -> {
                        if (actIdx == 2) {
                            BottomSheetHelper.showConfirm(
                                this,
                                Lang.t(this, "Remove " + chosen.label + "?", "Hapus " + chosen.label + "?"),
                                Lang.t(this, "Package " + chosen.packageName + " will be force-stopped and removed for the current user without touching the system partition.", "Paket " + chosen.packageName + " akan dihentikan paksa dan dihapus untuk pengguna saat ini tanpa menyentuh partisi sistem."),
                                Lang.t(this, "Remove", "Hapus"),
                                true,
                                () -> runBg(() -> {
                                    boolean ok = TermonModuleManager.quarantineOrRemoveApp(chosen.packageName, true);
                                    runUi(() -> Toast.makeText(
                                        this,
                                        ok ? (chosen.label + Lang.t(this, " safely removed", " dihapus aman")) : Lang.t(this, "System package is protected", "Paket sistem dilindungi"),
                                        Toast.LENGTH_SHORT
                                    ).show());
                                })
                            );
                            return;
                        }
                        boolean suspend = actIdx == 0;
                        runBg(() -> {
                            boolean ok = SecurityToolkit.setAppSuspendedRoot(chosen.packageName, suspend);
                            runUi(() -> Toast.makeText(
                                this,
                                ok ? (chosen.label + (suspend ? Lang.t(this, " suspended", " berhasil dibekukan") : Lang.t(this, " re-enabled", " diaktifkan kembali")))
                                   : Lang.t(this, "Root access required for App Quarantine", "Butuh akses Root untuk karantina aplikasi"),
                                Toast.LENGTH_SHORT
                            ).show());
                        });
                    });
                });
            });
        });
    }

    void runSideloadAndCaAudit() {
        scanning = true;
        setScanControlsEnabled(false);
        if (scanChecklistContainer != null) {
            scanChecklistContainer.removeAllViews();
            scanChecklistContainer.setVisibility(View.GONE);
        }
        scanProgressBar.setVisibility(View.VISIBLE);
        scanProgressBar.setIndeterminate(true);
        updateScanBadge(Lang.t(this, "SCANNING", "MEMINDAI"), R.color.blue);
        tvScanPhase.setVisibility(View.VISIBLE); tvScanPhase.setText(Lang.t(this, "Checking sideloaded apps, debug mode & CA certificates...", "Memeriksa aplikasi sideload, mode debug & sertifikat CA..."));

        runBg(() -> {
            String res = SecurityToolkit.auditSideloadAndCa(this);
            lastAuditContext = res;
            boolean warn = res.contains("WASPADA");
            runUi(() -> {
                scanning = false;
                setScanControlsEnabled(true);
                scanProgressBar.setIndeterminate(false);
                AnimationHelper.animateProgress(scanProgressBar, 100);
                tvScanSummaryBox.setVisibility(View.VISIBLE);
                tvScanSummaryBox.setText(res);
                updateScanBadge(warn ? Lang.t(this, "ALERT", "WASPADA") : Lang.t(this, "DONE", "SELESAI"), warn ? R.color.red : R.color.accent);
                tvScanPhase.setVisibility(View.VISIBLE); tvScanPhase.setText(Lang.t(this, "Sideload & CA Certificate audit complete", "Audit Sideload & Sertifikat CA selesai"));
                AnimationHelper.pulse(tvScanBadge);
            });
        });
    }

    void runDeepSecurityScan() {
        scanning = true;
        setScanControlsEnabled(false);
        if (scanChecklistContainer != null) {
            scanChecklistContainer.removeAllViews();
            scanChecklistContainer.setVisibility(View.GONE);
        }
        btnCleanThreats.setVisibility(View.GONE);
        tvScanSummaryBox.setVisibility(View.GONE);
        scanProgressBar.setVisibility(View.VISIBLE);
        scanProgressBar.setIndeterminate(true);
        updateScanBadge("AUDIT", R.color.blue);
        tvScanPhase.setVisibility(View.VISIBLE); tvScanPhase.setText(Lang.t(this, "Checking system, permissions, and network...", "Memeriksa sistem, izin, dan jaringan..."));

        runBg(() -> {
            KernelSecurityAuditor.DeepAuditReport report = KernelSecurityAuditor.runFullAudit(this);
            StringBuilder aiCtx = new StringBuilder();
            aiCtx.append("Skor Audit: ").append(report.score).append("/100 (")
                .append(report.rooted ? "Root" : "Non-Root").append(")\n");
            for (KernelSecurityAuditor.AuditItem it : report.items) {
                aiCtx.append("- [").append(it.status).append("] ").append(it.title).append(": ").append(it.evidence).append("\n");
            }
            lastAuditContext = aiCtx.toString().trim();

            runUi(() -> {
                scanning = false;
                setScanControlsEnabled(true);
                scanProgressBar.setIndeterminate(false);
                AnimationHelper.animateProgress(scanProgressBar, 100);

                if (tvSecurityScore != null) {
                    AnimationHelper.animateNumber(tvSecurityScore, 0, report.score, "/100");
                }

                renderForensicItems(report.items);

                if (report.hasRestrictedChecks && report.kernelIssues == 0 && report.processIssues == 0 && report.networkIssues == 0) {
                    updateScanBadge(Lang.t(this, "LIMITED", "TERBATAS"), R.color.orange);
                } else {
                    boolean clean = report.score >= 85;
                    updateScanBadge(clean ? Lang.t(this, "SAFE", "AMAN") : (report.score >= 65 ? Lang.t(this, "REVIEW", "TINJAU") : Lang.t(this, "ALERT", "WASPADA")),
                        clean ? R.color.accent : (report.score >= 65 ? R.color.orange : R.color.red));
                }
                tvScanPhase.setVisibility(View.VISIBLE);
                tvScanPhase.setText(Lang.t(this, "Audit complete (" + (report.rooted ? "Root Mode" : "Non-Root Mode · Some checks limited") + ") · Tap an item for technical evidence", "Audit selesai (" + (report.rooted ? "Mode Root" : "Mode Non-Root · Sebagian cek terbatas") + ") · Ketuk item untuk bukti teknis"));
                btnCleanThreats.setVisibility((report.rooted && report.hasAutoRemediable) ? View.VISIBLE : View.GONE);
                AnimationHelper.pulse(tvScanBadge);
            });
        });
    }

    void renderForensicItems(List<KernelSecurityAuditor.AuditItem> items) {
        scanChecklistContainer.setVisibility(View.VISIBLE);
        scanChecklistContainer.removeAllViews();
        int padV = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 6, getResources().getDisplayMetrics()));
        int iconW = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 22, getResources().getDisplayMetrics()));
        for (KernelSecurityAuditor.AuditItem item : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, padV, 0, padV);

            boolean isRestricted = item.status != null && item.status.startsWith("TERBATAS");
            boolean isOk = "AMAN".equals(item.status) || "INFO".equals(item.status);
            boolean isWarn = "WASPADA".equals(item.status);
            int colRes = isWarn ? R.color.red : (("TINJAU".equals(item.status) || isRestricted) ? R.color.orange : R.color.accent);

            TextView icon = new TextView(this);
            icon.setLayoutParams(new LinearLayout.LayoutParams(iconW, ViewGroup.LayoutParams.WRAP_CONTENT));
            icon.setText(isOk ? "✓" : "!");
            icon.setTextColor(ContextCompat.getColor(this, colRes));
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            icon.setTypeface(null, Typeface.BOLD);

            TextView label = new TextView(this);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            label.setText(item.title);
            label.setTextColor(ContextCompat.getColor(this, R.color.text));
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);

            TextView state = new TextView(this);
            state.setText(item.status);
            state.setTextColor(ContextCompat.getColor(this, colRes));
            state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            state.setTypeface(null, Typeface.BOLD);

            row.addView(icon);
            row.addView(label);
            row.addView(state);
            AnimationHelper.attachPressScale(row);
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                BottomSheetHelper.showConfirm(
                    this,
                    item.category + " · " + item.title,
                    "Status: " + item.status + Lang.t(this, "\n\nTechnical evidence:\n", "\n\nBukti teknis:\n") + item.evidence,
                    Lang.t(this, "Close", "Tutup"),
                    false,
                    null
                );
            });
            scanChecklistContainer.addView(row);
        }
    }

    void runPortScan() {
        scanning = true;
        setScanControlsEnabled(false);
        btnCleanThreats.setVisibility(View.GONE);
        if (scanChecklistContainer != null) {
            scanChecklistContainer.removeAllViews();
            scanChecklistContainer.setVisibility(View.GONE);
        }
        scanProgressBar.setVisibility(View.VISIBLE);
        scanProgressBar.setIndeterminate(true);
        updateScanBadge(Lang.t(this, "SCANNING", "MEMINDAI"), R.color.blue);
        tvScanPhase.setVisibility(View.VISIBLE);
        tvScanPhase.setText(Lang.t(this, "Checking 15 risky local ports...", "Memeriksa 15 port lokal berisiko..."));

        runBg(() -> {
            List<SecurityScanner.PortInfo> ports = SecurityScanner.scanPorts(this);
            final boolean restricted = SecurityScanner.lastPortScanRestricted;
            List<SecurityScanner.PortInfo> openList = new ArrayList<>();
            int checked = ports != null ? ports.size() : 0;
            if (!restricted && ports != null) {
                for (SecurityScanner.PortInfo p : ports) {
                    if ("LISTENING".equals(p.status)) {
                        openList.add(p);
                    }
                }
            }
            final boolean canAutoClean = !restricted && SecurityScanner.hasAutoRemediableFindings(null, ports);

            StringBuilder sb = new StringBuilder();
            if (restricted) {
                sb.append(Lang.t(this, "LIMITED (Root Required): Android restricts reading /proc/net/tcp in Non-Root mode, so the 15 local ports cannot be verified.", "TERBATAS (Butuh Root): Android membatasi akses baca /proc/net/tcp pada mode Non-Root, sehingga status 15 port lokal tidak dapat diverifikasi."));
            } else if (openList.isEmpty()) {
                sb.append(Lang.t(this, "All ", "Semua ")).append(checked).append(Lang.t(this, " risky ports (SSH, ADB-WiFi, Frida, Backdoor) are closed.", " port berisiko (SSH, ADB-WiFi, Frida, Backdoor) dalam kondisi tertutup."));
            } else {
                sb.append(Lang.t(this, "Found ", "Ditemukan ")).append(openList.size()).append(Lang.t(this, " open risky ports:", " port berisiko dalam status terbuka:"));
                for (SecurityScanner.PortInfo p : openList) {
                    sb.append("\n• Port ").append(p.port).append(" (").append(p.protocol).append(") · ").append(p.service);
                }
            }
            final String out = sb.toString().trim();
            lastAuditContext = out;
            final boolean isClean = !restricted && openList.isEmpty();
            runUi(() -> {
                scanning = false;
                setScanControlsEnabled(true);
                scanProgressBar.setIndeterminate(false);
                AnimationHelper.animateProgress(scanProgressBar, 100);
                tvScanSummaryBox.setVisibility(View.VISIBLE);
                tvScanSummaryBox.setText(out);
                if (restricted) {
                    updateScanBadge(Lang.t(this, "LIMITED", "TERBATAS"), R.color.orange);
                    tvScanPhase.setVisibility(View.VISIBLE);
                    tvScanPhase.setText(Lang.t(this, "/proc/net/tcp access restricted (Root Required)", "Akses /proc/net/tcp dibatasi (Butuh Root)"));
                } else if (isClean) {
                    updateScanBadge(Lang.t(this, "SAFE", "AMAN"), R.color.accent);
                    tvScanPhase.setVisibility(View.VISIBLE);
                    tvScanPhase.setText(Lang.t(this, "Port scan complete · 0 risky ports", "Pemindaian port selesai · 0 port berisiko"));
                } else {
                    updateScanBadge(Lang.t(this, "ALERT", "WASPADA"), R.color.red);
                    tvScanPhase.setVisibility(View.VISIBLE);
                    tvScanPhase.setText(Lang.t(this, "Found " + openList.size() + " open risky ports", "Ditemukan " + openList.size() + " port berisiko terbuka"));
                    if (RootHandler.isRooted() && canAutoClean) btnCleanThreats.setVisibility(View.VISIBLE);
                }
                AnimationHelper.pulse(tvScanBadge);
                String dlgTitle = restricted ? Lang.t(this, "Port Scan Limited", "Pemindaian Port Terbatas") : (isClean ? Lang.t(this, "Local Ports Safe", "Port Lokal Aman") : Lang.t(this, "Open Risky Ports", "Port Berisiko Terbuka"));
                BottomSheetHelper.showConfirm(SecurityNetworkActivity.this, dlgTitle, out, Lang.t(this, "Close", "Tutup"), false, null);
            });
        });
    }

    void setScanControlsEnabled(boolean enabled) {
        if (btnScanMalware != null) btnScanMalware.setEnabled(enabled);
        if (btnScanPorts != null) btnScanPorts.setEnabled(enabled);
        if (btnAuditPermissions != null) btnAuditPermissions.setEnabled(enabled);
        if (btnAuditSideloadCa != null) btnAuditSideloadCa.setEnabled(enabled);
        if (btnCleanThreats != null) btnCleanThreats.setEnabled(enabled);
    }

    void updateScanBadge(String label, int colorRes) { auditRunner.updateScanBadge(label, colorRes); }
    String formatPing(long ms) { return auditRunner.formatPing(ms); }
    void refreshSummary() { auditRunner.refreshSummary(); }
    void runPrivacyPermissionAudit() { auditRunner.runPrivacyPermissionAudit(); }
    long measureTcpConnectMs(String host, int port) { return auditRunner.measureTcpConnectMs(host, port); }
    void runDnsSslAudit() { auditRunner.runDnsSslAudit(); }
    protected void onResume() {
        super.onResume();
        refreshSummary();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
    }
}
