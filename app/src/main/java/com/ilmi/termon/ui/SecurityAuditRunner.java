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

final class SecurityAuditRunner {
    private final SecurityNetworkActivity secAct;

    SecurityAuditRunner(SecurityNetworkActivity secAct) {
        this.secAct = secAct;
    }

    void updateScanBadge(String label, int colorRes) {
        if (secAct.tvScanBadge == null) return;
        secAct.tvScanBadge.setVisibility(View.VISIBLE);
        secAct.tvScanBadge.setText(label);
        secAct.tvScanBadge.setTextColor(ContextCompat.getColor(secAct, colorRes));
    }

    String formatPing(long ms) {
        if (ms < 0) return "Timeout";
        String qual = ms <= 50 ? Lang.t(secAct, "Excellent", "Sangat Baik") : (ms <= 120 ? Lang.t(secAct, "Good", "Baik") : Lang.t(secAct, "High", "Tinggi"));
        return ms + " ms (" + qual + ")";
    }

    void refreshSummary() {
        secAct.runBg(() -> {
            NetworkMonitor nm = NetworkMonitor.getInstance();
            String connType = nm.isWifiEnabled() ? "Wi-Fi" : (nm.isMobileDataEnabled() ? Lang.t(secAct, "Mobile Data", "Data Seluler") : "Offline");
            String vpn = nm.isVpnActive() ? Lang.t(secAct, "Active", "Aktif") : Lang.t(secAct, "Off", "Tidak Aktif");
            String ip = nm.getLocalIp();
            if (ip == null || ip.isEmpty()) ip = "-";
            boolean rooted = SecurityToolkit.isRootAvailable();
            boolean ad = rooted && StealthAdBlocker.isEnabled(secAct);
            final String sum = Lang.t(secAct, "Connection: ", "Koneksi: ") + connType + " · AdBlocker " + (ad ? Lang.t(secAct, "Active", "Aktif") : Lang.t(secAct, "Off", "Nonaktif"));
            final String det = Lang.t(secAct, "Local IP: ", "IP Lokal: ") + ip + " · VPN: " + vpn;
            secAct.runUi(() -> {
                if (secAct.tvSummary != null) secAct.tvSummary.setText(sum);
                if (secAct.tvDetail != null) secAct.tvDetail.setText(det);
                if (secAct.tvRootModeChip != null) {
                    secAct.tvRootModeChip.setText(rooted ? "ROOT" : Lang.t(secAct, "STANDARD", "STANDAR"));
                    secAct.tvRootModeChip.setTextColor(ContextCompat.getColor(secAct, rooted ? R.color.accent : R.color.text_secondary));
                }
                if (!secAct.firstRevealDone && secAct.skeletonSecurity != null && secAct.secNetRootView instanceof ViewGroup) {
                    secAct.firstRevealDone = true;
                    AnimationHelper.revealFromSkeleton(secAct.skeletonSecurity, (ViewGroup) secAct.secNetRootView);
                }
            });
        });
    }

    void runPrivacyPermissionAudit() {
        secAct.scanning = true;
        secAct.setScanControlsEnabled(false);
        secAct.btnCleanThreats.setVisibility(View.GONE);
        secAct.scanProgressBar.setVisibility(View.VISIBLE);
        secAct.scanProgressBar.setIndeterminate(false);
        AnimationHelper.animateProgress(secAct.scanProgressBar, 30);
        updateScanBadge(Lang.t(secAct, "SCANNING", "MEMINDAI"), R.color.blue);
        secAct.tvScanPhase.setVisibility(View.VISIBLE); secAct.tvScanPhase.setText(Lang.t(secAct, "Auditing camera, microphone, location & SMS permissions...", "Mengaudit izin kamera, mikrofon, lokasi & SMS..."));

        secAct.runBg(() -> {
            List<String> riskyApps = new ArrayList<>();
            int scannedApps = 0;
            try {
                android.content.pm.PackageManager pm = secAct.getPackageManager();
                List<android.content.pm.PackageInfo> pkgs = pm.getInstalledPackages(android.content.pm.PackageManager.GET_PERMISSIONS);
                String selfPkg = secAct.getPackageName();
                for (android.content.pm.PackageInfo pi : pkgs) {
                    if (pi.packageName == null || pi.packageName.equals(selfPkg)) continue;
                    if (pi.applicationInfo != null && (pi.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    scannedApps++;
                    if (pi.requestedPermissions == null) continue;
                    boolean cam = false, mic = false, loc = false, sms = false, call = false;
                    for (String perm : pi.requestedPermissions) {
                        if ("android.permission.CAMERA".equals(perm)) cam = true;
                        else if ("android.permission.RECORD_AUDIO".equals(perm)) mic = true;
                        else if ("android.permission.ACCESS_FINE_LOCATION".equals(perm)) loc = true;
                        else if ("android.permission.READ_SMS".equals(perm)) sms = true;
                        else if ("android.permission.READ_CALL_LOG".equals(perm)) call = true;
                    }
                    int score = (cam ? 1 : 0) + (mic ? 1 : 0) + (loc ? 1 : 0) + (sms ? 2 : 0) + (call ? 2 : 0);
                    if (score >= 4) {
                        CharSequence lbl = pi.applicationInfo != null ? pi.applicationInfo.loadLabel(pm) : pi.packageName;
                        String name = lbl != null ? lbl.toString() : pi.packageName;
                        List<String> tags = new ArrayList<>();
                        if (cam) tags.add(Lang.t(secAct, "Camera", "Kamera"));
                        if (mic) tags.add(Lang.t(secAct, "Microphone", "Mikrofon"));
                        if (loc) tags.add(Lang.t(secAct, "Location", "Lokasi"));
                        if (sms) tags.add("SMS");
                        if (call) tags.add(Lang.t(secAct, "Call Log", "Log Panggilan"));
                        riskyApps.add(name + " (" + String.join(", ", tags) + ")");
                    }
                }
            } catch (Exception ignored) {}

            final int total = scannedApps;
            StringBuilder sb = new StringBuilder();
            if (riskyApps.isEmpty()) {
                sb.append(Lang.t(secAct, "Finished checking ", "Selesai memeriksa ")).append(total).append(Lang.t(secAct, " user apps.\nNo apps found with high-risk surveillance permission combinations.", " aplikasi pengguna.\nTidak ditemukan aplikasi dengan kombinasi izin pengawasan berisiko tinggi."));
            } else {
                sb.append(Lang.t(secAct, "Checked ", "Diperiksa ")).append(total).append(Lang.t(secAct, " apps · ", " aplikasi · ")).append(riskyApps.size()).append(Lang.t(secAct, " request combined sensitive permissions:\n", " meminta izin sensitif gabungan:\n"));
                int max = Math.min(10, riskyApps.size());
                for (int i = 0; i < max; i++) {
                    sb.append("\n• ").append(riskyApps.get(i));
                }
                if (riskyApps.size() > max) sb.append(Lang.t(secAct, "\n...and ", "\n...dan ")).append(riskyApps.size() - max).append(Lang.t(secAct, " more apps.", " aplikasi lainnya."));
            }
            final String out = sb.toString().trim();
            secAct.lastAuditContext = out;
            final boolean isClean = riskyApps.isEmpty();
            secAct.runUi(() -> {
                secAct.scanning = false;
                secAct.setScanControlsEnabled(true);
                AnimationHelper.animateProgress(secAct.scanProgressBar, 100);
                secAct.tvScanSummaryBox.setVisibility(View.VISIBLE);
                secAct.tvScanSummaryBox.setText(out);
                updateScanBadge(isClean ? Lang.t(secAct, "SAFE", "AMAN") : Lang.t(secAct, "REVIEW", "TINJAU"), isClean ? R.color.accent : R.color.orange);
                secAct.tvScanPhase.setVisibility(View.VISIBLE); secAct.tvScanPhase.setText(Lang.t(secAct, "Privacy audit complete · " + total + " apps checked", "Audit privasi selesai · " + total + " aplikasi diperiksa"));
                AnimationHelper.pulse(secAct.tvScanBadge);
            });
        });
    }

    long measureTcpConnectMs(String host, int port) {
        long start = android.os.SystemClock.elapsedRealtime();
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(host, port), 3500);
            return Math.max(1L, android.os.SystemClock.elapsedRealtime() - start);
        } catch (Exception ignored) {
            return -1L;
        }
    }

    void runDnsSslAudit() {
        if (secAct.btnPingTest != null) secAct.btnPingTest.setEnabled(false);
        secAct.tvPingResult.setText(Lang.t(secAct, "Measuring TCP 1.1.1.1:443, DNS & TLS encryption...", "Mengukur TCP 1.1.1.1:443, DNS & enkripsi TLS..."));
        secAct.runBg(() -> {
            long cfMs = measureTcpConnectMs("1.1.1.1", 443);
            long ggMs = measureTcpConnectMs("8.8.8.8", 443);
            boolean online = cfMs >= 0 || ggMs >= 0;

            String pDnsMode = Lang.t(secAct, "auto/off", "otomatis/nonaktif");
            String pDnsHost = "-";
            try {
                String m = android.provider.Settings.Global.getString(secAct.getContentResolver(), "private_dns_mode");
                String h = android.provider.Settings.Global.getString(secAct.getContentResolver(), "private_dns_specifier");
                if (m != null && !m.isEmpty()) pDnsMode = m;
                if (h != null && !h.isEmpty()) pDnsHost = h;
            } catch (Exception ignored) {}

            String dnsIp = Lang.t(secAct, "Failed", "Gagal");
            try {
                dnsIp = java.net.InetAddress.getByName("one.one.one.one").getHostAddress();
            } catch (Exception ignored) {}

            String tlsInfo = Lang.t(secAct, "Connection failed", "Gagal terhubung");
            try {
                javax.net.ssl.SSLSocketFactory sf = (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
                try (javax.net.ssl.SSLSocket sock = (javax.net.ssl.SSLSocket) sf.createSocket()) {
                    sock.connect(new java.net.InetSocketAddress("1.1.1.1", 443), 4500);
                    sock.setSoTimeout(4500);
                    javax.net.ssl.SSLParameters sslParams = sock.getSSLParameters();
                    sslParams.setEndpointIdentificationAlgorithm("HTTPS");
                    sock.setSSLParameters(sslParams);
                    sock.startHandshake();
                    javax.net.ssl.SSLSession sess = sock.getSession();
                    if (!javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify("1.1.1.1", sess)) {
                        throw new javax.net.ssl.SSLPeerUnverifiedException("Hostname verification failed for 1.1.1.1");
                    }
                    tlsInfo = sess.getProtocol() + Lang.t(secAct, " (Secure)", " (Aman)");
                }
            } catch (Exception e) {
                tlsInfo = Lang.t(secAct, "Failed: ", "Gagal: ") + e.getClass().getSimpleName();
            }

            final String res = "Status: " + (online ? Lang.t(secAct, "Connected", "Terhubung") : "Offline")
                + " · 1.1.1.1: " + formatPing(cfMs) + " · 8.8.8.8: " + formatPing(ggMs)
                + "\nPrivate DNS: " + pDnsMode + ("hostname".equals(pDnsMode) ? (" (" + pDnsHost + ")") : "")
                + "\nDNS one.one.one.one -> " + dnsIp + " · TLS: " + tlsInfo;
            secAct.lastAuditContext = res;
            secAct.runUi(() -> {
                if (secAct.btnPingTest != null) secAct.btnPingTest.setEnabled(true);
                secAct.tvPingResult.setText(res);
                refreshSummary();
            });
        });
    }

}
