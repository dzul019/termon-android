package com.ilmi.termon.agent;

import android.content.Context;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.io.OutputStream;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

final class SandboxDeviceActions {
    private final AISandboxTerminal term;

    SandboxDeviceActions(AISandboxTerminal term) {
        this.term = term;
    }

    String listDeviceApps(String filter) {
        try {
            android.content.pm.PackageManager pm = term.appContext.getPackageManager();
            android.content.Intent mainIntent = new android.content.Intent(android.content.Intent.ACTION_MAIN, null);
            mainIntent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(mainIntent, 0);
            String q = filter != null ? filter.trim().toLowerCase(java.util.Locale.ROOT) : "";
            StringBuilder out = new StringBuilder();
            int count = 0;
            for (android.content.pm.ResolveInfo ri : infos) {
                String pkg = ri.activityInfo.packageName;
                String label = ri.loadLabel(pm).toString();
                if (q.isEmpty() || label.toLowerCase(java.util.Locale.ROOT).contains(q) || pkg.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                    out.append("- ").append(label).append(" (").append(pkg).append(")\n");
                    count++;
                    if (count >= 35) break;
                }
            }
            return count == 0 ? ("Tidak ada aplikasi cocok dengan: " + filter) : out.toString().trim();
        } catch (Throwable e) {
            return "Gagal membaca daftar aplikasi: " + e.getMessage();
        }
    }

    String openDeviceApp(String query) {
        if (query == null || query.trim().isEmpty()) return "Nama aplikasi kosong.";
        String q = query.trim().replace("\"", "").toLowerCase(java.util.Locale.ROOT);
        if ("wa".equals(q)) q = "whatsapp";
        else if ("whatsapp business".equals(q) || "wa business".equals(q) || "wa bisnis".equals(q) || "w4b".equals(q)) q = "com.whatsapp.w4b";
        else if ("ig".equals(q)) q = "instagram";
        else if ("yt".equals(q)) q = "youtube";
        else if ("tt".equals(q)) q = "tiktok";
        else if ("fb".equals(q)) q = "facebook";
        else if ("dc".equals(q)) q = "discord";
        try {
            android.content.pm.PackageManager pm = term.appContext.getPackageManager();
            android.content.Intent mainIntent = new android.content.Intent(android.content.Intent.ACTION_MAIN, null);
            mainIntent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(mainIntent, 0);
            String bestPkg = null;
            String bestLabel = null;
            for (android.content.pm.ResolveInfo ri : infos) {
                String pkg = ri.activityInfo.packageName;
                String label = ri.loadLabel(pm).toString();
                String lowL = label.toLowerCase(java.util.Locale.ROOT);
                String lowP = pkg.toLowerCase(java.util.Locale.ROOT);
                if (lowL.equals(q) || lowP.equals(q)) {
                    bestPkg = pkg;
                    bestLabel = label;
                    break;
                }
                if (bestPkg == null && (lowL.contains(q) || lowP.contains(q))) {
                    bestPkg = pkg;
                    bestLabel = label;
                }
            }
            if (bestPkg == null) return "Aplikasi '" + query + "' tidak ditemukan di PackageManager. Coba keluar ke layar utama dengan [[RUN]] ui_home lalu ui_tree dan ui_swipe untuk mencari ikonnya langsung.";
            android.content.Intent launch = pm.getLaunchIntentForPackage(bestPkg);
            if (launch != null) {
                launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                android.os.Handler mh = new android.os.Handler(android.os.Looper.getMainLooper());
                mh.post(() -> {
                    try { term.appContext.startActivity(launch); } catch (Throwable ignored) {}
                });
                if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                    boolean leftSelf = false;
                    for (int poll = 0; poll < 14; poll++) {
                        try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
                        if (!com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) {
                            leftSelf = true;
                            String curPkg = com.ilmi.termon.service.TermonAccessibilityService.getActivePackage();
                            if (bestPkg.equals(curPkg) || poll >= 4) {
                                try { Thread.sleep(380L); } catch (InterruptedException ignored) {}
                                break;
                            }
                        }
                    }
                    if (!leftSelf && com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) {
                        return "Gagal berpindah ke " + bestLabel + " (" + bestPkg + "): layar masih di Termon setelah 3,5 detik. Aktifkan izin 'Tampilkan jendela pop-up latar belakang' untuk Termon di Info Aplikasi HP.";
                    }
                    String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                    return "Berhasil membuka " + bestLabel + " (" + bestPkg + ").\n" + (tree != null ? tree : "");
                } else {
                    try { Thread.sleep(900L); } catch (InterruptedException ignored) {}
                }
                return "Berhasil membuka " + bestLabel + " (" + bestPkg + ").";
            }
            if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable() && bestPkg != null && bestPkg.matches("^[a-zA-Z0-9._]+$")) {
                com.ilmi.termon.security.SecurityToolkit.runRootCmd("monkey -p " + bestPkg + " -c android.intent.category.LAUNCHER 1");
                return "Berhasil membuka via root: " + bestLabel + " (" + bestPkg + ").";
            }
            return "Aplikasi ditemukan (" + bestPkg + ") tetapi tidak punya launcher activity.";
        } catch (Throwable e) {
            return "Gagal membuka aplikasi: " + e.getMessage();
        }
    }

    String runRootShell(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return "Perintah root kosong.";
        String low = cmd.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        String[] blockedRoot = {
            "dd of=/dev/block", "of=/dev/block", "> /dev/block", "fastboot flash", "fastboot erase",
            "fastboot format", "mkfs", "mke2fs", "wipe ", "rm -rf /", "rm -fr /", "rm -r -f /",
            "rm -f -r /", "rm -rf /system", "rm -rf /data", "rm -rf /vendor", "mtkclient",
            "flash_all", "edl ", "reboot bootloader", "reboot recovery", "pm uninstall com.android.",
            "chmod -r 777 /"
        };
        for (String b : blockedRoot) {
            if (low.contains(b)) {
                return "[SAFETY BLOCKED] Perintah root destruktif/flashing ('" + b.trim() + "') diblokir demi keamanan perangkat.";
            }
        }
        if (!com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            return "Perangkat belum memiliki akses root (Magisk/KernelSU/APatch tidak terdeteksi).";
        }
        String res = com.ilmi.termon.security.SecurityToolkit.runRootCmd(cmd.trim());
        if (res == null || res.trim().isEmpty()) return "Perintah root selesai dijalankan tanpa output.";
        return res.length() > 2800 ? (res.substring(0, 2800) + "\n...[dipotong]") : res;
    }

    String ensureAccessibilityOrOpen() {
        com.ilmi.termon.service.TermonAccessibilityService.openAccessibilitySettings(term.appContext);
        return "Izin Aksesibilitas Termon belum aktif. Halaman Pengaturan Aksesibilitas sudah dibuka otomatis — aktifkan 'Termon AI Agent' lalu coba lagi.";
    }

    String execUiTree() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            return ensureAccessibilityOrOpen();
        }
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return tree != null ? tree : "Gagal membaca elemen layar.";
    }

    String execUiClick(String target) {
        if (target == null || target.isEmpty()) return "Teks tombol kosong.";
        String clean = target.replace("\"", "").trim();
        if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.clickByText(clean);
            if (ok) {
                try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetuk '" + clean + "'.\n" + (tree != null ? tree : "");
            }
            return "Elemen '" + clean + "' tidak ditemukan di layar aktif. Jalankan ui_tree untuk melihat daftar tombol yang tersedia.";
        }
        return ensureAccessibilityOrOpen();
    }

    int[] scaleNormalizedCoords(float nx, float ny) {
        android.util.DisplayMetrics dm = term.appContext.getResources().getDisplayMetrics();
        int w = Math.max(1, dm.widthPixels);
        int h = Math.max(1, dm.heightPixels);
        float px = (nx >= 0f && nx <= 1000f) ? (nx * w / 1000f) : nx;
        float py = (ny >= 0f && ny <= 1000f) ? (ny * h / 1000f) : ny;
        int ix = Math.round(Math.max(2f, Math.min(w - 2f, px)));
        int iy = Math.round(Math.max(2f, Math.min(h - 2f, py)));
        return new int[]{ix, iy};
    }

    String execUiTap(String args, long durationMs) {
        String[] p = args.trim().split("\\s+");
        if (p.length < 2) return "Format: ui_tap <nx 0-1000> <ny 0-1000>";
        try {
            float x = Float.parseFloat(p[0]);
            float y = Float.parseFloat(p[1]);
            if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                boolean ok = com.ilmi.termon.service.TermonAccessibilityService.tapNormalized(x, y, durationMs);
                try { Thread.sleep(480L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return ok ? ("Berhasil sentuh @(" + Math.round(x) + "," + Math.round(y) + ").\n" + (tree != null ? tree : "")) : "Gagal mengirim gestur sentuh.";
            }
            if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
                if (com.ilmi.termon.service.TermonAccessibilityService.isSensitiveSystemPackage(
                        com.ilmi.termon.service.TermonAccessibilityService.getActivePackage())) {
                    return "Layar sistem sensitif diproteksi.";
                }
                int[] px = scaleNormalizedCoords(x, y);
                if (durationMs > 200L) {
                    long dur = Math.max(250L, Math.min(3000L, durationMs));
                    com.ilmi.termon.security.SecurityToolkit.runRootCmd("input swipe " + px[0] + " " + px[1] + " " + px[0] + " " + px[1] + " " + dur);
                    return "Berhasil tekan tahan via root (" + px[0] + "," + px[1] + ").";
                }
                com.ilmi.termon.security.SecurityToolkit.runRootCmd("input tap " + px[0] + " " + px[1]);
                return "Berhasil sentuh via root (" + px[0] + "," + px[1] + ").";
            }
            return ensureAccessibilityOrOpen();
        } catch (Throwable e) {
            return "Koordinat tidak valid: " + args;
        }
    }

    String execUiDoubleTap(String args) {
        String[] p = args.trim().split("\\s+");
        if (p.length < 2) return "Format: ui_double_tap <nx 0-1000> <ny 0-1000>";
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        try {
            float x = Float.parseFloat(p[0]);
            float y = Float.parseFloat(p[1]);
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.doubleTapNormalized(x, y);
            try { Thread.sleep(420L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return ok ? ("Berhasil ketuk ganda @(" + Math.round(x) + "," + Math.round(y) + ").\n" + (tree != null ? tree : "")) : "Gagal ketuk ganda.";
        } catch (Throwable e) {
            return "Koordinat ketuk ganda tidak valid: " + args;
        }
    }

    String execUiTypeIdx(String raw, boolean pressEnter) {
        String[] parts = raw.trim().split("\\s+", 2);
        if (parts.length < 2) return "Format: ui_type_idx <nomor> <teks>";
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        try {
            int idx = Integer.parseInt(parts[0].replace("#", "").trim());
            String clean = parts[1].trim();
            if (clean.startsWith("\"") && clean.endsWith("\"") && clean.length() >= 2) {
                clean = clean.substring(1, clean.length() - 1);
            }
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.typeText(clean, pressEnter, idx);
            if (ok) {
                try { Thread.sleep(pressEnter ? 680L : 280L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetik di #" + idx + (pressEnter ? " + Enter" : "") + ": " + clean + "\n" + (tree != null ? tree : "");
            }
            return "Gagal mengetik pada kolom #" + idx + ". Pastikan indeks mengarah ke [INPUT].";
        } catch (Throwable e) {
            return "Format: ui_type_idx <nomor> <teks>";
        }
    }

    String execUiScroll(String dir) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String d = (dir == null || dir.trim().isEmpty()) ? "up" : dir.trim().toLowerCase(java.util.Locale.ROOT);
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.scrollNative(d);
        try { Thread.sleep(460L); } catch (InterruptedException ignored) {}
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return ok ? ("Berhasil scroll " + d + ".\n" + (tree != null ? tree : "")) : "Gagal scroll layar.";
    }

    String execUiHideKeyboard() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        com.ilmi.termon.service.TermonAccessibilityService.hideKeyboard();
        try { Thread.sleep(360L); } catch (InterruptedException ignored) {}
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return "Keyboard disembunyikan.\n" + (tree != null ? tree : "");
    }

    String execUiType(String text, boolean pressEnter) {
        if (text == null || text.isEmpty()) return "Teks ketikan kosong.";
        String clean = text;
        if (clean.startsWith("\"") && clean.endsWith("\"") && clean.length() >= 2) {
            clean = clean.substring(1, clean.length() - 1);
        }
        if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.typeText(clean, pressEnter);
            if (ok) {
                try { Thread.sleep(pressEnter ? 650L : 250L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetik" + (pressEnter ? " + Enter" : "") + ": " + clean + "\n" + (tree != null ? tree : "");
            }
            return "Tidak ada kolom input aktif di layar. Ketuk dulu kolom inputnya dengan ui_click_id atau ui_click_idx.";
        }
        if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            if (com.ilmi.termon.service.TermonAccessibilityService.isSensitiveSystemPackage(
                    com.ilmi.termon.service.TermonAccessibilityService.getActivePackage())) {
                return "Layar sistem sensitif diproteksi.";
            }
            String esc = clean.replace("\r", " ").replace("\n", " ").replace(" ", "%s").replace("'", "");
            com.ilmi.termon.security.SecurityToolkit.runRootCmd("input text '" + esc + "'");
            return "Berhasil mengetik via root.";
        }
        return ensureAccessibilityOrOpen();
    }

    String execUiSwipe(String args) {
        String[] p = args.trim().split("\\s+");
        if (p.length == 1) {
            if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                boolean ok = com.ilmi.termon.service.TermonAccessibilityService.swipeDirection(p[0]);
                try { Thread.sleep(460L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return ok ? ("Berhasil geser layar ke " + p[0] + ".\n" + (tree != null ? tree : "")) : "Gagal menggeser layar.";
            }
            return ensureAccessibilityOrOpen();
        }
        if (p.length >= 4) {
            try {
                float x1 = Float.parseFloat(p[0]), y1 = Float.parseFloat(p[1]);
                float x2 = Float.parseFloat(p[2]), y2 = Float.parseFloat(p[3]);
                if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                    boolean ok = com.ilmi.termon.service.TermonAccessibilityService.swipe(x1, y1, x2, y2, 340L);
                    return ok ? "Berhasil geser layar." : "Gagal menggeser layar.";
                }
                if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
                    if (com.ilmi.termon.service.TermonAccessibilityService.isSensitiveSystemPackage(
                            com.ilmi.termon.service.TermonAccessibilityService.getActivePackage())) {
                        return "Layar sistem sensitif diproteksi.";
                    }
                    int[] p1 = scaleNormalizedCoords(x1, y1);
                    int[] p2 = scaleNormalizedCoords(x2, y2);
                    com.ilmi.termon.security.SecurityToolkit.runRootCmd("input swipe " + p1[0] + " " + p1[1] + " " + p2[0] + " " + p2[1] + " 320");
                    return "Berhasil geser layar via root.";
                }
                return ensureAccessibilityOrOpen();
            } catch (Throwable e) {
                return "Koordinat swipe tidak valid.";
            }
        }
        return "Format: ui_swipe <up|down|left|right> atau ui_swipe <x1> <y1> <x2> <y2>";
    }

    String execUiNav(int action, String rootFallback, String label) {
        if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.performNav(action);
            try { Thread.sleep(480L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return ok ? ("Tombol " + label + " ditekan.\n" + (tree != null ? tree : "")) : ("Gagal menekan " + label + ".");
        }
        if (com.ilmi.termon.security.SecurityToolkit.isRootAvailable()) {
            com.ilmi.termon.security.SecurityToolkit.runRootCmd(rootFallback.startsWith("cmd ") ? rootFallback : ("input " + rootFallback));
            return "Tombol " + label + " ditekan via root.";
        }
        return ensureAccessibilityOrOpen();
    }

    String execUiWait(String arg) {
        long ms = 1000L;
        try { ms = Math.max(200L, Math.min(4000L, Long.parseLong(arg.trim()))); } catch (Throwable ignored) {}
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
        return "Menunggu " + ms + "ms selesai.";
    }

    String execOpenUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "URL kosong.";
        String u = rawUrl.trim().replace("\"", "");
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.os.Handler mh = new android.os.Handler(android.os.Looper.getMainLooper());
            mh.post(() -> {
                try { term.appContext.startActivity(i); } catch (Throwable ignored) {}
            });
            if (com.ilmi.termon.service.TermonAccessibilityService.isReady()) {
                for (int poll = 0; poll < 14; poll++) {
                    try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
                    if (!com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) {
                        try { Thread.sleep(800L); } catch (InterruptedException ignored) {}
                        break;
                    }
                }
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil membuka tautan: " + u + "\n" + (tree != null ? tree : "");
            }
            return "Berhasil membuka tautan: " + u;
        } catch (Throwable e) {
            return "Gagal membuka tautan: " + e.getMessage();
        }
    }

    String execMediaCtrl(String action) {
        String a = action != null ? action.trim().toLowerCase(java.util.Locale.ROOT) : "";
        try {
            android.media.AudioManager am = (android.media.AudioManager) term.appContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return "AudioManager tidak tersedia.";
            if ("vol_up".equals(a)) {
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI);
                return "Volume media dinaikkan.";
            }
            if ("vol_down".equals(a)) {
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI);
                return "Volume media diturunkan.";
            }
            int key = android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            if ("play".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_PLAY;
            else if ("pause".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE;
            else if ("next".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_NEXT;
            else if ("prev".equals(a)) key = android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, key, 0));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, key, 0));
            return "Kontrol media '" + a + "' dijalankan.";
        } catch (Throwable e) {
            return "Gagal kontrol media: " + e.getMessage();
        }
    }

    String execClipboardSet(String text) {
        if (text == null || text.isEmpty()) return "Teks clipboard kosong.";
        try {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(() -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) term.appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("termon", text));
            });
            return "Teks berhasil disalin ke clipboard HP.";
        } catch (Throwable e) {
            return "Gagal menyalin ke clipboard: " + e.getMessage();
        }
    }

    String execUiClickId(String idArg) {
        if (idArg == null || idArg.isEmpty()) return "ID elemen kosong.";
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        if (com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) return "Aksi diblokir: layar masih di Termon.";
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.clickById(idArg.trim());
        if (ok) {
            try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return "Berhasil mengetuk ID '" + idArg + "'.\n" + (tree != null ? tree : "");
        }
        return "ID '" + idArg + "' tidak ditemukan di layar aktif.";
    }

    String execUiClickIdx(String idxArg) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        if (com.ilmi.termon.service.TermonAccessibilityService.isOnSelfApp()) return "Aksi diblokir: layar masih di Termon.";
        try {
            int idx = Integer.parseInt(idxArg.replace("#", "").trim());
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.clickByIndex(idx);
            if (ok) {
                try { Thread.sleep(520L); } catch (InterruptedException ignored) {}
                String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
                return "Berhasil mengetuk #" + idx + ".\n" + (tree != null ? tree : "");
            }
            return "Indeks #" + idx + " tidak valid. Jalankan ui_tree dulu.";
        } catch (Throwable e) {
            return "Format: ui_click_idx <nomor>";
        }
    }

    String execUiRepeat(String raw) {
        String[] parts = raw.trim().split("\\s+", 2);
        if (parts.length < 2) return "Format: ui_repeat <jumlah 1-6> <perintah_ui>";
        int times = 2;
        try { times = Math.max(1, Math.min(6, Integer.parseInt(parts[0]))); } catch (Throwable ignored) {}
        String sub = parts[1].trim();
        String verb = sub.split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (!"ui_tap".equals(verb) && !"ui_swipe".equals(verb) && !"ui_scroll".equals(verb)
            && !"ui_wait".equals(verb)) {
            return "[BLOCKED] ui_repeat hanya mengizinkan perintah UI dasar (ui_tap, ui_swipe, ui_scroll, ui_wait).";
        }
        String last = "";
        for (int i = 0; i < times; i++) {
            last = term.execute(sub);
            try { Thread.sleep(320L); } catch (InterruptedException ignored) {}
        }
        return "Selesai mengulang " + times + "x (" + sub + "). " + last;
    }

    String execSkillLearn(String raw) {
        String[] parts = raw.split("\\|", 3);
        if (parts.length < 3) return "Format: skill_learn <nama_skill> | <judul_singkat> | <resep_langkah_berhasil>";
        String tag = parts[0].trim();
        String title = parts[1].trim();
        String inst = parts[2].trim();
        if (inst.length() > 1500) {
            return "[BLOCKED] Instruksi skill terlalu panjang (maks 1500 karakter).";
        }
        CustomSkillStore.SaveResult saveRes = CustomSkillStore.saveWithAudit(term.appContext, tag, title, inst, false);
        if (saveRes.scan.isBlocked()) {
            return "[BLOCKED] Skill ditolak oleh pemindai keamanan: " + saveRes.scan.toCompactSummary() + "\n" + saveRes.scan.toDetailedReport();
        }
        if (saveRes.needsWarningConfirmation) {
            return "[WARNING] Skill mengandung risiko (" + saveRes.scan.toCompactSummary() + "). Minta konfirmasi pengguna melalui menu Skill Custom (@).";
        }
        return "Skill baru '" + CustomSkillStore.normalizeTag(tag) + "' berhasil dipelajari dan disimpan untuk sesi berikutnya.";
    }

    String execMemoryLearn(String raw) {
        String[] parts = raw.split("\\|", 2);
        if (parts.length < 2) return "Format: memory_learn <kunci> | <fakta_penting>";
        String key = parts[0].trim();
        String val = parts[1].trim();
        SkillSecurityScanner.ScanResult scan = SkillSecurityScanner.scan(key, val);
        if (scan.isBlocked() || scan.hasWarning()) {
            return "[BLOCKED] Fakta memori ditolak oleh pemindai keamanan: " + scan.toCompactSummary();
        }
        CortexMemory.rememberFact(key, val);
        return "Memori jangka panjang '" + key + "' berhasil diperbarui.";
    }

    String execClipboardGet() {
        try {
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final String[] holder = {""};
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(() -> {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) term.appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(term.appContext);
                        if (cs != null) holder[0] = cs.toString();
                    }
                } catch (Throwable ignored) {}
                latch.countDown();
            });
            latch.await(1000L, java.util.concurrent.TimeUnit.MILLISECONDS);
            return holder[0].isEmpty() ? "Clipboard dibatasi Android 10+ saat Termon di latar belakang. JANGAN salin ulang link! Langsung pindah ke aplikasi tujuan lalu jalankan ui_paste." : ("Isi clipboard: " + holder[0]);
        } catch (Throwable e) {
            return "Gagal membaca clipboard: " + e.getMessage();
        }
    }

    String execTorch(String state) {
        boolean on = "on".equalsIgnoreCase(state) || "1".equals(state) || "nyala".equalsIgnoreCase(state) || "hidup".equalsIgnoreCase(state);
        try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
                return "Kontrol senter membutuhkan Android 6.0+.";
            }
            android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) term.appContext.getSystemService(android.content.Context.CAMERA_SERVICE);
            if (cm == null) return "CameraManager tidak tersedia.";
            String camId = null;
            for (String id : cm.getCameraIdList()) {
                android.hardware.camera2.CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean flash = cc.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && (facing == null || facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK)) {
                    camId = id;
                    break;
                }
            }
            if (camId == null) return "Lampu flash/senter tidak ditemukan pada perangkat ini.";
            cm.setTorchMode(camId, on);
            return on ? "Senter berhasil dinyalakan." : "Senter berhasil dimatikan.";
        } catch (Throwable e) {
            return "Gagal mengatur senter: " + e.getMessage();
        }
    }

    String execVibrate(String arg) {
        long ms = 180L;
        try { ms = Math.max(40L, Math.min(2000L, Long.parseLong(arg.trim()))); } catch (Throwable ignored) {}
        try {
            android.os.Vibrator v = (android.os.Vibrator) term.appContext.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return "Perangkat tidak mendukung getar.";
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(ms);
            }
            return "Perangkat bergetar " + ms + "ms.";
        } catch (Throwable e) {
            return "Gagal menggetarkan perangkat: " + e.getMessage();
        }
    }

    String execBatteryStatus() {
        try {
            android.content.Intent i = term.appContext.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return "Status baterai tidak tersedia.";
            int level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
            int status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            int tempTenth = i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0);
            float tempC = tempTenth / 10f;
            return String.format(java.util.Locale.US, "Baterai: %d%% | Status: %s | Suhu: %.1f C", pct, charging ? "Mengisi" : "Tidak mengisi", tempC);
        } catch (Throwable e) {
            return "Gagal membaca status baterai: " + e.getMessage();
        }
    }

    String execLockScreen() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.lockScreen();
        return ok ? "Layar perangkat berhasil dikunci." : "Gagal mengunci layar (butuh Android 9+ dan Aksesibilitas aktif).";
    }

    String execUiTypeSend(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String[] pipe = raw.split("\\|", 2);
        String left = pipe[0].trim();
        String sendTarget = pipe.length > 1 ? pipe[1].trim() : "";
        String[] parts = left.split("\\s+", 2);
        if (parts.length < 2) return "Format: ui_type_send <idx> <teks> [| <tombol_kirim>]";
        try {
            int idx = Integer.parseInt(parts[0].replace("#", "").trim());
            String text = parts[1].trim();
            if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                text = text.substring(1, text.length() - 1);
            }
            boolean typed = com.ilmi.termon.service.TermonAccessibilityService.typeText(text, sendTarget.isEmpty(), idx);
            if (!typed) return "Gagal mengetik pada #" + idx + ".";
            try { Thread.sleep(320L); } catch (InterruptedException ignored) {}
            boolean sent = false;
            if (!sendTarget.isEmpty()) {
                String lowT = sendTarget.toLowerCase(java.util.Locale.ROOT);
                if (lowT.contains("pesan suara") || lowT.contains("voice") || lowT.contains("mic")) {
                    sent = com.ilmi.termon.service.TermonAccessibilityService.clickSendButtonSafely();
                } else if (sendTarget.startsWith("#") || sendTarget.matches("\\d+")) {
                    int sIdx = Integer.parseInt(sendTarget.replace("#", "").trim());
                    sent = com.ilmi.termon.service.TermonAccessibilityService.clickByIndex(sIdx);
                } else {
                    sent = com.ilmi.termon.service.TermonAccessibilityService.clickByText(sendTarget);
                }
            } else {
                sent = com.ilmi.termon.service.TermonAccessibilityService.clickSendButtonSafely();
            }
            try { Thread.sleep(480L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return "Combo ketik" + (sent ? " + kirim" : "") + " selesai.\n" + (tree != null ? tree : "");
        } catch (Throwable e) {
            return "Format: ui_type_send <idx> <teks> [| <tombol_kirim>]";
        }
    }

    String execUiWaitFor(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "Format: ui_wait_for <teks> [detik]";
        int timeoutSec = 20;
        String query = trimmed;
        String[] toks = trimmed.split("\\s+");
        if (toks.length >= 2 && toks[toks.length - 1].matches("\\d+")) {
            try {
                timeoutSec = Integer.parseInt(toks[toks.length - 1]);
                query = trimmed.substring(0, trimmed.lastIndexOf(toks[toks.length - 1])).trim();
            } catch (Throwable ignored) {}
        }
        query = query.replace("\"", "").trim();
        boolean found = com.ilmi.termon.service.TermonAccessibilityService.waitForText(query, timeoutSec);
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return (found ? ("Teks '" + query + "' muncul di layar.") : ("Waktu tunggu habis (" + timeoutSec + " dtk), '" + query + "' belum muncul."))
            + "\n" + (tree != null ? tree : "");
    }

    String execUiScrollTo(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String q = raw.replace("\"", "").trim();
        if (q.isEmpty()) return "Format: ui_scroll_to <teks>";
        boolean found = com.ilmi.termon.service.TermonAccessibilityService.scrollToText(q, 6);
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(true);
        return (found ? ("Elemen '" + q + "' ditemukan setelah scroll.") : ("Elemen '" + q + "' tidak ditemukan setelah scroll."))
            + "\n" + (tree != null ? tree : "");
    }

    String execAlarmSet(String raw) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})[:.](\\d{2})").matcher(raw);
            if (!m.find()) return "Format: alarm_set <HH:MM> [label]";
            int hour = Integer.parseInt(m.group(1));
            int min = Integer.parseInt(m.group(2));
            String label = raw.substring(m.end()).trim();
            android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
            i.putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour);
            i.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, min);
            i.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
            if (!label.isEmpty()) i.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            term.appContext.startActivity(i);
            return String.format(java.util.Locale.US, "Alarm dipasang pukul %02d:%02d%s (0 token).", hour, min, label.isEmpty() ? "" : (" (" + label + ")"));
        } catch (Throwable e) {
            return "Gagal memasang alarm: " + e.getMessage();
        }
    }

    String execTimerSet(String raw) {
        try {
            String[] p = raw.trim().split("\\s+", 2);
            int secs = Integer.parseInt(p[0].trim());
            String label = p.length > 1 ? p[1].trim() : "Termon Timer";
            android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_TIMER);
            i.putExtra(android.provider.AlarmClock.EXTRA_LENGTH, Math.max(5, secs));
            i.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            term.appContext.startActivity(i);
            return "Timer " + secs + " detik dimulai (0 token).";
        } catch (Throwable e) {
            return "Gagal memasang timer: " + e.getMessage();
        }
    }

    String execMapsNav(String dest) {
        if (dest == null || dest.trim().isEmpty()) return "Tujuan peta kosong.";
        try {
            String q = java.net.URLEncoder.encode(dest.trim(), "UTF-8");
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + q));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            term.appContext.startActivity(i);
            return "Membuka Google Maps untuk '" + dest.trim() + "' (0 token).";
        } catch (Throwable e) {
            return "Gagal membuka Maps: " + e.getMessage();
        }
    }

    String execSettingsOpen(String target) {
        String t = target != null ? target.trim().toLowerCase(java.util.Locale.ROOT) : "";
        String action = android.provider.Settings.ACTION_SETTINGS;
        if (t.contains("wifi")) action = android.provider.Settings.ACTION_WIFI_SETTINGS;
        else if (t.contains("blue")) action = android.provider.Settings.ACTION_BLUETOOTH_SETTINGS;
        else if (t.contains("display") || t.contains("layar")) action = android.provider.Settings.ACTION_DISPLAY_SETTINGS;
        else if (t.contains("baterai") || t.contains("battery")) {
            com.ilmi.termon.service.TermonAccessibilityService.openBatteryUnrestrictedSettings(term.appContext);
            return "Membuka pengaturan baterai (0 token).";
        }
        try {
            android.content.Intent i = new android.content.Intent(action);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            term.appContext.startActivity(i);
            return "Membuka pengaturan " + (t.isEmpty() ? "sistem" : t) + " (0 token).";
        } catch (Throwable e) {
            return "Gagal membuka pengaturan: " + e.getMessage();
        }
    }

    String execUiPaste() {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.pasteFromClipboard();
        try { Thread.sleep(360L); } catch (InterruptedException ignored) {}
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
        return (ok ? "Berhasil menempel (paste) dari clipboard ke kolom aktif." : "Gagal paste. Ketuk dulu kolom input [I] dengan ui_click_idx lalu jalankan ui_paste.")
            + "\n" + (tree != null ? tree : "");
    }

    String execUiDrag(String raw) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        String[] p = raw.trim().split("\\s+");
        if (p.length < 4) return "Format: ui_drag <nx1> <ny1> <nx2> <ny2> [ms]";
        try {
            float x1 = Float.parseFloat(p[0]), y1 = Float.parseFloat(p[1]);
            float x2 = Float.parseFloat(p[2]), y2 = Float.parseFloat(p[3]);
            long ms = p.length >= 5 ? Long.parseLong(p[4]) : 550L;
            boolean ok = com.ilmi.termon.service.TermonAccessibilityService.dragNormalized(x1, y1, x2, y2, ms);
            try { Thread.sleep(400L); } catch (InterruptedException ignored) {}
            String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(false);
            return (ok ? "Berhasil menggeser (drag) smooth." : "Gagal drag.") + "\n" + (tree != null ? tree : "");
        } catch (Throwable e) {
            return "Koordinat drag tidak valid.";
        }
    }

    String execAskHuman(String reason) {
        if (!com.ilmi.termon.service.TermonAccessibilityService.isReady()) return ensureAccessibilityOrOpen();
        boolean ok = com.ilmi.termon.service.TermonAccessibilityService.pauseForHumanTakeover(reason);
        String tree = com.ilmi.termon.service.TermonAccessibilityService.dumpUiTreeSmart(true);
        return (ok ? "Pengguna sudah menekan Lanjut." : "Waktu tunggu interaksi pengguna habis.") + "\n" + (tree != null ? tree : "");
    }

    String execVolSet(String raw) {
        String[] p = raw.trim().split("\\s+");
        if (p.length < 2) return "Format: vol_set <media|ring|alarm|notif> <0-100>";
        try {
            android.media.AudioManager am = (android.media.AudioManager) term.appContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return "AudioManager tidak tersedia.";
            String t = p[0].toLowerCase(java.util.Locale.ROOT);
            int stream = android.media.AudioManager.STREAM_MUSIC;
            if (t.startsWith("ring") || t.startsWith("der")) stream = android.media.AudioManager.STREAM_RING;
            else if (t.startsWith("alarm")) stream = android.media.AudioManager.STREAM_ALARM;
            else if (t.startsWith("notif")) stream = android.media.AudioManager.STREAM_NOTIFICATION;
            int pct = Math.max(0, Math.min(100, Integer.parseInt(p[1].replace("%", ""))));
            int max = am.getStreamMaxVolume(stream);
            int idx = Math.round(max * pct / 100f);
            am.setStreamVolume(stream, idx, android.media.AudioManager.FLAG_SHOW_UI);
            return "Volume " + t + " diatur ke " + pct + "%.";
        } catch (Throwable e) {
            return "Gagal mengatur volume: " + e.getMessage();
        }
    }

    String execRingerMode(String mode) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) term.appContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return "AudioManager tidak tersedia.";
            String m = mode.trim().toLowerCase(java.util.Locale.ROOT);
            if (m.contains("vib") || m.contains("getar")) {
                am.setRingerMode(android.media.AudioManager.RINGER_MODE_VIBRATE);
                return "Mode suara diubah ke Getar.";
            }
            if (m.contains("sil") || m.contains("hening") || m.contains("bisu")) {
                am.setRingerMode(android.media.AudioManager.RINGER_MODE_SILENT);
                return "Mode suara diubah ke Hening.";
            }
            am.setRingerMode(android.media.AudioManager.RINGER_MODE_NORMAL);
            return "Mode suara diubah ke Normal.";
        } catch (Throwable e) {
            return "Gagal ubah mode suara (mungkin butuh izin DND): " + e.getMessage();
        }
    }

    String execDnd(String state) {
        try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) return "DND butuh Android 6+.";
            android.app.NotificationManager nm = (android.app.NotificationManager) term.appContext.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            if (nm == null) return "NotificationManager tidak tersedia.";
            if ("status".equalsIgnoreCase(state)) {
                int f = nm.getCurrentInterruptionFilter();
                return "Status DND: " + (f == android.app.NotificationManager.INTERRUPTION_FILTER_ALL ? "Nonaktif" : "Aktif");
            }
            if (!nm.isNotificationPolicyAccessGranted()) {
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                term.appContext.startActivity(i);
                return "Izin Akses Jangan Ganggu belum aktif — halaman pengaturannya sudah dibuka.";
            }
            boolean on = "on".equalsIgnoreCase(state) || "aktif".equalsIgnoreCase(state);
            nm.setInterruptionFilter(on ? android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY : android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
            return on ? "Mode Jangan Ganggu (DND) diaktifkan." : "Mode Jangan Ganggu (DND) dimatikan.";
        } catch (Throwable e) {
            return "Gagal mengatur DND: " + e.getMessage();
        }
    }

    String execBrightnessSet(String raw) {
        try {
            int pct = Math.max(5, Math.min(100, Integer.parseInt(raw.replace("%", "").trim())));
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && !android.provider.Settings.System.canWrite(term.appContext)) {
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    android.net.Uri.parse("package:" + term.appContext.getPackageName()));
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                term.appContext.startActivity(i);
                return "Izin Ubah Setelan Sistem belum aktif — halaman izin sudah dibuka.";
            }
            android.provider.Settings.System.putInt(term.appContext.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            int val = Math.round(pct * 255f / 100f);
            android.provider.Settings.System.putInt(term.appContext.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS, val);
            return "Kecerahan layar diatur ke " + pct + "%.";
        } catch (Throwable e) {
            return "Gagal mengatur kecerahan: " + e.getMessage();
        }
    }

    String execDeviceStatus() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) term.appContext.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            String ramInfo = "";
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long availMb = mi.availMem / (1024L * 1024L);
                long totalMb = mi.totalMem / (1024L * 1024L);
                ramInfo = "RAM bebas: " + availMb + "/" + totalMb + " MB" + (mi.lowMemory ? " (KRITIS)" : "");
            }
            String batt = execBatteryStatus();
            return ramInfo + " | " + batt;
        } catch (Throwable e) {
            return "Gagal membaca status perangkat: " + e.getMessage();
        }
    }

    String execNotifList(String filter) {
        if (!com.ilmi.termon.service.TermonNotificationListener.isReady()) {
            com.ilmi.termon.service.TermonNotificationListener.openNotificationSettings(term.appContext);
            return "Izin Akses Notifikasi Termon belum aktif — halaman pengaturannya sudah dibuka.";
        }
        return com.ilmi.termon.service.TermonNotificationListener.listNotifications(filter);
    }

    String execNotifReply(String raw) {
        if (!com.ilmi.termon.service.TermonNotificationListener.isReady()) {
            com.ilmi.termon.service.TermonNotificationListener.openNotificationSettings(term.appContext);
            return "Izin Akses Notifikasi Termon belum aktif — halaman pengaturannya sudah dibuka.";
        }
        String[] p = raw.split("\\|", 2);
        if (p.length < 2) return "Format: notif_reply <nama_pengirim_atau_app> | <pesan>";
        return com.ilmi.termon.service.TermonNotificationListener.replyToNotification(term.appContext, p[0].trim(), p[1].trim());
    }

}
