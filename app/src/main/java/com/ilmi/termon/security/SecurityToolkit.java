package com.ilmi.termon.security;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import com.ilmi.termon.core.RootHandler;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SecurityToolkit {

    private static final String PREFS = "termon_sec_toolkit";
    private static final String KEY_FW_UIDS = "fw_blocked_uids";
    private static final String KEY_FW_BOOT_COUNT = "fw_boot_count";

    public static class AppEntry {
        public final String label;
        public final String packageName;
        public final int uid;
        public boolean blocked;

        public AppEntry(String label, String packageName, int uid, boolean blocked) {
            this.label = label;
            this.packageName = packageName;
            this.uid = uid;
            this.blocked = blocked;
        }
    }

    private static volatile long lastRootCheckMs = 0L;
    private static volatile boolean cachedRootAvailable = false;
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "termon-sec-watchdog");
        t.setDaemon(true);
        return t;
    });

    public static boolean isRootAvailable() {
        long now = android.os.SystemClock.uptimeMillis();
        if (lastRootCheckMs > 0L && (now - lastRootCheckMs) < 60_000L) {
            return cachedRootAvailable;
        }
        String out = runRootCmd("id");
        boolean ok = out != null && out.contains("uid=0");
        cachedRootAvailable = ok;
        lastRootCheckMs = now;
        return ok;
    }

    public static String runRootCmd(String cmd) {
        Process p = null;
        ScheduledFuture<?> killTask = null;
        try {
            p = new ProcessBuilder(com.ilmi.termon.core.SuArgs.command(cmd)).redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (Throwable ignored) {}
            final Process procRef = p;
            killTask = WATCHDOG.schedule(() -> {
                try { procRef.destroyForcibly(); } catch (Throwable ignored) {}
            }, 8, TimeUnit.SECONDS);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                int lines = 0;
                while ((line = br.readLine()) != null && lines < 220) {
                    sb.append(line).append("\n");
                    lines++;
                }
            }
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
            return sb.toString().trim();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (killTask != null) {
                try { killTask.cancel(false); } catch (Throwable ignored) {}
            }
            if (p != null) {
                try { p.destroyForcibly(); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean runRootCmdSuccess(String cmd) {
        Process p = null;
        ScheduledFuture<?> killTask = null;
        try {
            p = new ProcessBuilder(com.ilmi.termon.core.SuArgs.command(cmd)).redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (Throwable ignored) {}
            final Process procRef = p;
            killTask = WATCHDOG.schedule(() -> {
                try { procRef.destroyForcibly(); } catch (Throwable ignored) {}
            }, 8, TimeUnit.SECONDS);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                int lines = 0;
                while (br.readLine() != null && lines < 220) {
                    lines++;
                }
            }
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (killTask != null) {
                try { killTask.cancel(false); } catch (Throwable ignored) {}
            }
            if (p != null) {
                try { p.destroyForcibly(); } catch (Throwable ignored) {}
            }
        }
    }

    private static int readBootCount(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static Set<String> reconcileFirewallBlockedUids(Context ctx, SharedPreferences sp) {
        Set<String> saved = new HashSet<>(sp.getStringSet(KEY_FW_UIDS, Collections.emptySet()));
        int curBoot = readBootCount(ctx);
        int savedBoot = sp.getInt(KEY_FW_BOOT_COUNT, -2);
        if (isRootAvailable()) {
            String rules = runRootCmd("iptables -S OUTPUT 2>/dev/null; ip6tables -S OUTPUT 2>/dev/null");
            if (rules != null) {
                Set<String> live = new HashSet<>();
                Pattern pat = Pattern.compile("--uid-owner\\s+(\\d+)\\s+-j\\s+DROP");
                for (String ln : rules.split("\\r?\\n")) {
                    Matcher m = pat.matcher(ln);
                    if (m.find()) {
                        live.add(m.group(1));
                    }
                }
                if (!live.equals(saved) || curBoot != savedBoot) {
                    sp.edit()
                        .putStringSet(KEY_FW_UIDS, live)
                        .putInt(KEY_FW_BOOT_COUNT, curBoot)
                        .apply();
                }
                return live;
            }
        }
        if (curBoot >= 0 && savedBoot != curBoot && !saved.isEmpty()) {
            sp.edit()
                .putStringSet(KEY_FW_UIDS, Collections.emptySet())
                .putInt(KEY_FW_BOOT_COUNT, curBoot)
                .apply();
            return Collections.emptySet();
        }
        return saved;
    }

    public static String auditSideloadAndCa(Context ctx) {
        if (ctx == null) return "Konteks tidak tersedia.";
        List<String> sideloaded = new ArrayList<>();
        List<String> debuggable = new ArrayList<>();
        List<String> cleartext = new ArrayList<>();
        int totalUserApps = 0;

        try {
            PackageManager pm = ctx.getPackageManager();
            String selfPkg = ctx.getPackageName();
            List<PackageInfo> pkgs = pm.getInstalledPackages(0);
            for (PackageInfo pi : pkgs) {
                if (pi.packageName == null || pi.packageName.equals(selfPkg)) continue;
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null || (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                totalUserApps++;

                CharSequence cs = ai.loadLabel(pm);
                String name = cs != null ? cs.toString() : pi.packageName;

                String installer = null;
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        installer = pm.getInstallSourceInfo(pi.packageName).getInstallingPackageName();
                    } else {
                        installer = pm.getInstallerPackageName(pi.packageName);
                    }
                } catch (Throwable ignored) {}

                if (installer == null || (!"com.android.vending".equals(installer) && !installer.contains("store") && !installer.contains("market"))) {
                    sideloaded.add(name);
                }
                if ((ai.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    debuggable.add(name);
                }
                if (Build.VERSION.SDK_INT >= 23 && (ai.flags & ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0) {
                    cleartext.add(name);
                }
            }
        } catch (Throwable ignored) {}

        int userCaCount = 0;
        List<String> userCaAliases = new ArrayList<>();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidCAStore");
            ks.load(null, null);
            Enumeration<String> aliases = ks.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                if (alias != null && alias.startsWith("user:")) {
                    userCaCount++;
                    userCaAliases.add(alias);
                }
            }
        } catch (Throwable ignored) {}

        StringBuilder sb = new StringBuilder();
        sb.append("Diperiksa ").append(totalUserApps).append(" aplikasi pengguna.\n\n");
        sb.append("Sertifikat tambahan pihak ketiga: ");
        if (userCaCount == 0) {
            sb.append("Aman (0 sertifikat pihak ketiga)\n");
        } else {
            sb.append("WASPADA (").append(userCaCount).append(" sertifikat terpasang)\n");
            for (int i = 0; i < Math.min(4, userCaAliases.size()); i++) {
                sb.append("  • ").append(userCaAliases.get(i)).append("\n");
            }
        }

        sb.append("Aplikasi Mode Debug: ").append(debuggable.size()).append("\n");
        if (!debuggable.isEmpty()) {
            for (int i = 0; i < Math.min(5, debuggable.size()); i++) {
                sb.append("  • ").append(debuggable.get(i)).append("\n");
            }
        }

        sb.append("Aplikasi Sideload (Luar Play Store): ").append(sideloaded.size()).append("\n");
        for (int i = 0; i < Math.min(8, sideloaded.size()); i++) {
            sb.append("  • ").append(sideloaded.get(i)).append("\n");
        }
        if (sideloaded.size() > 8) {
            sb.append("  ...dan ").append(sideloaded.size() - 8).append(" lainnya\n");
        }

        sb.append("Koneksi tanpa enkripsi (HTTP): ").append(cleartext.size()).append(" aplikasi");
        return sb.toString().trim();
    }

    public static String analyzeUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "Masukkan tautan terlebih dahulu.";
        String input = raw.trim();
        String lower = input.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            input = "https://" + input;
        }
        List<String> flags = new ArrayList<>();
        String host = "";
        try {
            URI uri = new URI(input);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";
            host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.US) : "";
            if ("http".equals(scheme)) {
                flags.add("Memakai HTTP tanpa enkripsi HTTPS");
            }
            if (uri.getUserInfo() != null) {
                flags.add("Mengandung simbol '@' yang sering dipakai untuk menyamarkan domain asli");
            }
            if (host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
                flags.add("Menggunakan alamat IP langsung, bukan nama domain resmi");
            }
            if (host.contains("xn--")) {
                flags.add("Domain tiruan dengan karakter khusus");
            }
            String[] shorteners = {"bit.ly", "tinyurl.com", "t.co", "s.id", "shorturl.at", "cutt.ly", "rb.gy", "is.gd"};
            for (String sh : shorteners) {
                if (host.equals(sh) || host.endsWith("." + sh)) {
                    flags.add("Pemendek tautan (" + sh + "), tujuan akhir tersembunyi");
                    break;
                }
            }
            String[] riskyTld = {".zip", ".mov", ".xyz", ".top", ".click", ".gq", ".tk", ".ml", ".cf", ".work"};
            for (String tld : riskyTld) {
                if (host.endsWith(tld)) {
                    flags.add("Ekstensi domain berisiko (" + tld + ")");
                    break;
                }
            }
            if (host.split("\\.").length >= 4) {
                flags.add("Subdomain berlapis (" + host + "), periksa domain utamanya dengan teliti");
            }
        } catch (Throwable e) {
            return "Format tautan tidak valid: " + raw;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Domain: ").append(host.isEmpty() ? "(tidak terbaca)" : host).append("\n");
        if (flags.isEmpty()) {
            sb.append("Status: Tidak ditemukan indikator phishing dasar (Skema HTTPS diasumsikan, cek lokal tanpa uji sertifikat).\nTetap pastikan ejaan domain benar sebelum masuk akun.");
        } else {
            sb.append("Status: PERLU WASPADA (").append(flags.size()).append(" temuan)\n");
            for (String f : flags) {
                sb.append("\n• ").append(f);
            }
        }
        return sb.toString().trim();
    }

    public static String computeSha256(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return null;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int r;
            long total = 0;
            while ((r = in.read(buf)) != -1) {
                md.update(buf, 0, r);
                total += r;
            }
            byte[] dig = md.digest();
            StringBuilder hex = new StringBuilder();
            for (byte b : dig) {
                hex.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return "Ukuran: " + (total / 1024) + " KB\nSHA-256:\n" + hex.toString();
        } catch (Throwable e) {
            return "Gagal menghitung SHA-256: " + e.getMessage();
        }
    }

    public static String stripPhotoExif(Context ctx, Uri srcUri) {
        if (ctx == null || srcUri == null) return "Foto tidak dipilih.";
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            try (InputStream inB = ctx.getContentResolver().openInputStream(srcUri)) {
                if (inB == null) return "Gagal membaca foto.";
                BitmapFactory.decodeStream(inB, null, opts);
            }
            int sample = 1;
            int maxDim = Math.max(opts.outWidth, opts.outHeight);
            while (maxDim / sample > 2048) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = ctx.getContentResolver().openInputStream(srcUri)) {
                if (in == null) return "Gagal membaca foto.";
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return "Format gambar tidak didukung.";

            String fileName = "Termon_Clean_" + System.currentTimeMillis() + ".jpg";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TermonClean");
                ContentResolver cr = ctx.getContentResolver();
                Uri outUri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (outUri == null) {
                    bmp.recycle();
                    return "Gagal membuat berkas foto bersih.";
                }
                try (OutputStream os = cr.openOutputStream(outUri)) {
                    if (os == null) {
                        bmp.recycle();
                        return "Gagal menulis foto bersih.";
                    }
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, os);
                }
                bmp.recycle();
                return "Metadata EXIF (GPS, model HP, waktu) berhasil dihapus.\nDisimpan di Pictures/TermonClean/" + fileName;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "TermonClean");
                if (!dir.exists()) dir.mkdirs();
                File outFile = new File(dir, fileName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, fos);
                }
                bmp.recycle();
                return "Metadata EXIF berhasil dihapus.\nDisimpan di " + outFile.getAbsolutePath();
            }
        } catch (Throwable e) {
            return "Gagal membersihkan EXIF: " + e.getMessage();
        }
    }

    public static boolean clearClipboard(Context ctx) {
        if (ctx == null) return false;
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 28) {
                cm.clearPrimaryClip();
            } else {
                cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static List<AppEntry> listUserAppsForFirewall(Context ctx) {
        return listUserAppsForFirewall(ctx, true);
    }

    public static List<AppEntry> listUserAppsForFirewall(Context ctx, boolean includeSecondaryUsers) {
        List<AppEntry> out = new ArrayList<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Set<String> blockedSet = reconcileFirewallBlockedUids(ctx, sp);
        try {
            PackageManager pm = ctx.getPackageManager();
            String selfPkg = ctx.getPackageName();
            Set<Integer> seenUids = new HashSet<>();
            Map<String, String> labelByPkg = new HashMap<>();
            List<PackageInfo> pkgs = pm.getInstalledPackages(0);
            for (PackageInfo pi : pkgs) {
                if (pi.packageName == null || pi.packageName.equals(selfPkg)) continue;
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null || (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                CharSequence cs = ai.loadLabel(pm);
                String label = cs != null ? cs.toString() : pi.packageName;
                labelByPkg.put(pi.packageName, label);
                seenUids.add(ai.uid);
                boolean isBlocked = blockedSet.contains(String.valueOf(ai.uid));
                out.add(new AppEntry(label, pi.packageName, ai.uid, isBlocked));
            }
            if (includeSecondaryUsers && RootHandler.isRooted()) {
                try {
                    String usersOut = runRootCmd("pm list users 2>/dev/null");
                    if (usersOut != null && !usersOut.isEmpty()) {
                        Pattern userPat = Pattern.compile("UserInfo\\{(\\d+):");
                        Pattern pkgUidPat = Pattern.compile("^package:([a-zA-Z0-9._]+)\\s+uid:(\\d+)$");
                        Matcher um = userPat.matcher(usersOut);
                        Set<Integer> secondaryUsers = new HashSet<>();
                        while (um.find()) {
                            try {
                                int userId = Integer.parseInt(um.group(1));
                                if (userId > 0) secondaryUsers.add(userId);
                            } catch (Throwable ignored2) {}
                        }
                        for (Integer userId : secondaryUsers) {
                            String pkgOut = runRootCmd("pm list packages -3 -U --user " + userId + " 2>/dev/null");
                            if (pkgOut == null || pkgOut.isEmpty()) continue;
                            for (String rawLine : pkgOut.split("\\r?\\n")) {
                                String line = rawLine.trim();
                                Matcher pmMatch = pkgUidPat.matcher(line);
                                if (!pmMatch.matches()) continue;
                                String pkg = pmMatch.group(1);
                                if (pkg == null || pkg.equals(selfPkg)) continue;
                                int uid;
                                try {
                                    uid = Integer.parseInt(pmMatch.group(2));
                                } catch (Throwable ignored2) {
                                    continue;
                                }
                                int appId = uid % 100000;
                                if (uid < 10000 || appId < 10000 || appId > 19999) continue;
                                if (!seenUids.add(uid)) continue;
                                String baseLabel = labelByPkg.get(pkg);
                                if (baseLabel == null) {
                                    try {
                                        ApplicationInfo ai2 = pm.getApplicationInfo(pkg, 0);
                                        CharSequence cs2 = ai2 != null ? ai2.loadLabel(pm) : null;
                                        baseLabel = cs2 != null ? cs2.toString() : pkg;
                                    } catch (Throwable ignored2) {
                                        baseLabel = pkg;
                                    }
                                }
                                boolean isBlocked = blockedSet.contains(String.valueOf(uid));
                                out.add(new AppEntry(baseLabel + " (Dual/Work)", pkg, uid, isBlocked));
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }
            Collections.sort(out, (a, b) -> {
                if (a.blocked != b.blocked) return a.blocked ? -1 : 1;
                return a.label.compareToIgnoreCase(b.label);
            });
        } catch (Throwable ignored) {}
        return out;
    }

    public static boolean toggleAppFirewall(Context ctx, int uid, boolean block) {
        int appId = uid % 100000;
        if (ctx == null || uid < 10000 || appId < 10000 || appId > 19999) return false;
        if (!isRootAvailable()) return false;
        String v4Cmd = block
            ? ("(iptables -C OUTPUT -m owner --uid-owner " + uid + " -j DROP 2>/dev/null || iptables -I OUTPUT -m owner --uid-owner " + uid + " -j DROP)")
            : ("while iptables -C OUTPUT -m owner --uid-owner " + uid + " -j DROP 2>/dev/null; do iptables -D OUTPUT -m owner --uid-owner " + uid + " -j DROP || exit 1; done");
        String v6Cmd = block
            ? ("if command -v ip6tables >/dev/null 2>&1; then ip6tables -C OUTPUT -m owner --uid-owner " + uid + " -j DROP 2>/dev/null || ip6tables -I OUTPUT -m owner --uid-owner " + uid + " -j DROP; fi")
            : ("if command -v ip6tables >/dev/null 2>&1; then while ip6tables -C OUTPUT -m owner --uid-owner " + uid + " -j DROP 2>/dev/null; do ip6tables -D OUTPUT -m owner --uid-owner " + uid + " -j DROP || exit 1; done; fi");
        boolean ok = runRootCmdSuccess(v4Cmd + " && " + v6Cmd);
        if (!ok) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Set<String> cur = new HashSet<>(sp.getStringSet(KEY_FW_UIDS, Collections.emptySet()));
        if (block) cur.add(String.valueOf(uid));
        else cur.remove(String.valueOf(uid));
        sp.edit()
            .putStringSet(KEY_FW_UIDS, cur)
            .putInt(KEY_FW_BOOT_COUNT, readBootCount(ctx))
            .apply();
        return true;
    }

    public static String getLiveConnectionsRoot() {
        if (!isRootAvailable()) {
            return "Fitur Monitor Koneksi Live membutuhkan akses Root (Magisk / su).";
        }
        String out = runRootCmd("ss -tunp 2>/dev/null | head -n 30");
        if (out == null || out.isEmpty()) {
            out = runRootCmd("netstat -tunp 2>/dev/null | head -n 30");
        }
        if (out == null || out.isEmpty()) {
            return "Tidak ada koneksi TCP/UDP aktif yang terbaca saat ini.";
        }
        return out;
    }

    public static String getMagiskAndIntegrityRoot() {
        if (!isRootAvailable()) {
            return "Status SELinux, Verified Boot & daftar modul Magisk lengkap membutuhkan akses Root.";
        }
        String selinux = runRootCmd("getenforce");
        String vboot = runRootCmd("getprop ro.boot.verifiedbootstate");
        String magiskVer = runRootCmd("magisk -v 2>/dev/null");
        String rootProvider;
        if (magiskVer != null && !magiskVer.isEmpty()) {
            rootProvider = "Magisk (" + magiskVer + ")";
        } else {
            String ksuVer = runRootCmd("/data/adb/ksu/bin/ksud -V 2>/dev/null || ksud -V 2>/dev/null");
            if (ksuVer != null && !ksuVer.isEmpty()) {
                rootProvider = "KernelSU (" + ksuVer + ")";
            } else {
                String apVer = runRootCmd("/data/adb/ap/bin/apd -V 2>/dev/null || apd -V 2>/dev/null");
                if (apVer != null && !apVer.isEmpty()) {
                    rootProvider = "APatch (" + apVer + ")";
                } else {
                    rootProvider = "Terdeteksi (su)";
                }
            }
        }
        String mods = runRootCmd("ls -1 /data/adb/modules 2>/dev/null");
        StringBuilder sb = new StringBuilder();
        sb.append("SELinux: ").append(selinux != null && !selinux.isEmpty() ? selinux : "Tidak diketahui").append("\n");
        sb.append("Verified Boot: ").append(vboot != null && !vboot.isEmpty() ? vboot : "-").append("\n");
        sb.append("Root Provider: ").append(rootProvider).append("\n\n");
        sb.append("Modul Systemless Aktif:\n");
        if (mods == null || mods.isEmpty()) {
            sb.append("• Tidak ada modul di /data/adb/modules");
        } else {
            for (String m : mods.split("\\r?\\n")) {
                if (!m.trim().isEmpty()) sb.append("• ").append(m.trim()).append("\n");
            }
        }
        return sb.toString().trim();
    }

    public static boolean setAppSuspendedRoot(String pkg, boolean suspend) {
        if (!isRootAvailable() || pkg == null || !pkg.matches("^[a-zA-Z0-9._]+$")) return false;
        String cmd = suspend ? ("pm suspend " + pkg) : ("pm unsuspend " + pkg);
        String out = runRootCmd(cmd + " 2>&1; echo __EXIT:$?");
        if (out == null || out.trim().isEmpty()) return false;
        String low = out.toLowerCase(Locale.US);
        if (!out.contains("__EXIT:0")) return false;
        if (low.contains("unknown command") || low.contains("error") || low.contains("exception") || low.contains("failed")) {
            return false;
        }
        return true;
    }
}
