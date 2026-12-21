package com.ilmi.termon.agent;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;

public final class NativeDeepTools {
    private static final Pattern PKG_PATTERN = Pattern.compile("^[a-zA-Z0-9._]{3,128}$");
    private static final Pattern SCRIPT_SRC = Pattern.compile("<script[^>]+src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern API_PATH = Pattern.compile("[\"'](/(?:api|v[1-9]|graphql|auth|ws)[^\"'\\s<>]{1,96})[\"']");

    private NativeDeepTools() {}

    public static boolean isDeepCommand(String low) {
        if (low == null) return false;
        return low.equals("deep_tools")
            || low.startsWith("deep_apk_info ")
            || low.startsWith("deep_apk_strings ")
            || low.startsWith("deep_file_magic ")
            || low.startsWith("deep_hex_dump ")
            || low.startsWith("deep_sqlite_schema ")
            || low.startsWith("deep_web_headers ")
            || low.equals("deep_sys_ports")
            || low.equals("deep_sys_procs") || low.startsWith("deep_sys_procs ")
            || low.startsWith("deep_sys_dumpsys ")
            || low.equals("deep_sys_logcat") || low.startsWith("deep_sys_logcat ")
            || low.startsWith("deep_code_audit ");
    }

    public static String getPromptSchema() {
        return "[MODE DEEP AKTIF - 6 TOOLSETS (gunakan [[RUN]] <tool> <arg>)]:\n"
            + "1) apk_inspect: deep_apk_info <pkg_atau_file.apk> | deep_apk_strings <file> [filter]\n"
            + "2) binary_hex: deep_file_magic <file> | deep_hex_dump <file> [offset] [len] | deep_sqlite_schema <file.db>\n"
            + "3) web_deep: deep_web_headers <url> (header HTTP, CSP, cookie, script & endpoint API)\n"
            + "4) sys_deep (Shizuku): deep_sys_ports | deep_sys_procs [filter] | deep_sys_dumpsys <pkg> | deep_sys_logcat [filter]\n"
            + "5) build_check: deep_code_audit <file_atau_folder> (validasi sintaks Java/XML/JSON/JS & scan rahasia)\n"
            + "6) termux_env (2-arah stdout/stderr/exitCode, isolasi $HOME/.termon_work tanpa root): termux_run <perintah> (bisa install paket pkg install -y / pip / npm dan jalankan test nyata)\n"
            + "Info daftar tool: deep_tools";
    }

    public static String execute(Context ctx, File sandboxDir, String cmd, boolean deepAllowed) {
        String trimmed = cmd != null ? cmd.trim() : "";
        String low = trimmed.toLowerCase(Locale.US);
        String firstTok = trimmed.contains(" ") ? trimmed.substring(0, trimmed.indexOf(' ')) : trimmed;

        if (low.equals("deep_tools")) {
            return getPromptSchema();
        }
        if (!deepAllowed) {
            return "[CLEAN_ROOM_REFUSED] Tool '" + firstTok + "' memerlukan Mode Deep. Aktifkan toggle 'Deep' di Menu Tugas terlebih dahulu.";
        }

        try {
            if (low.startsWith("deep_apk_info ")) {
                return execApkInfo(ctx, sandboxDir, trimmed.substring(14).trim());
            }
            if (low.startsWith("deep_apk_strings ")) {
                return execBinaryStrings(sandboxDir, trimmed.substring(17).trim());
            }
            if (low.startsWith("deep_file_magic ")) {
                return execFileMagic(sandboxDir, trimmed.substring(16).trim());
            }
            if (low.startsWith("deep_hex_dump ")) {
                return execHexDump(sandboxDir, trimmed.substring(14).trim());
            }
            if (low.startsWith("deep_sqlite_schema ")) {
                return execSqliteSchema(sandboxDir, trimmed.substring(19).trim());
            }
            if (low.startsWith("deep_web_headers ")) {
                return execWebHeaders(trimmed.substring(17).trim());
            }
            if (low.equals("deep_sys_ports")) {
                return execSysPorts();
            }
            if (low.equals("deep_sys_procs") || low.startsWith("deep_sys_procs ")) {
                String flt = low.length() > 14 ? trimmed.substring(14).trim() : "";
                return execSysProcs(flt);
            }
            if (low.startsWith("deep_sys_dumpsys ")) {
                return execSysDumpsys(trimmed.substring(17).trim());
            }
            if (low.equals("deep_sys_logcat") || low.startsWith("deep_sys_logcat ")) {
                String flt = low.length() > 15 ? trimmed.substring(15).trim() : "";
                return execSysLogcat(flt);
            }
            if (low.startsWith("deep_code_audit ")) {
                return execCodeAudit(sandboxDir, trimmed.substring(16).trim());
            }
        } catch (Throwable t) {
            return "[ERROR] " + firstTok + ": " + t.getMessage();
        }
        return "[ERROR] Tool tidak dikenal: " + firstTok;
    }

    private static File resolveSafeFile(File sandboxDir, String rawPath) {
        if (sandboxDir == null || rawPath == null || rawPath.isEmpty()) return null;
        String clean = rawPath.replace("\"", "").replace("'", "").trim();
        if (CodebaseIntelligence.isSensitivePath(clean)) return null;
        File candidate = clean.startsWith("/") ? new File(clean) : new File(sandboxDir, clean);
        try {
            String base = sandboxDir.getCanonicalPath();
            String target = candidate.getCanonicalPath();
            if (CodebaseIntelligence.isSensitivePath(target)) return null;
            if (target.equals(base) || target.startsWith(base + File.separator)) {
                return new File(target);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String execApkInfo(Context ctx, File sandboxDir, String arg) {
        if (arg.isEmpty()) return "[ERROR] Gunakan: deep_apk_info <package_name_atau_file.apk>";
        File local = resolveSafeFile(sandboxDir, arg);
        if (CodebaseIntelligence.isSensitivePath(arg)) {
            return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
        }
        if (local != null && local.isFile()) {
            return CodebaseIntelligence.redactSecrets(inspectApkFile(local));
        }
        if (ctx != null && PKG_PATTERN.matcher(arg).matches()) {
            if (SentinelPolicy.isSensitivePackageBlocked(arg)) {
                return "[BLOCKED] Paket sensitif tidak diizinkan untuk diinspeksi.";
            }
            return inspectInstalledPackage(ctx, arg);
        }
        return "[ERROR] Target tidak ditemukan di sandbox dan bukan nama paket valid: " + arg;
    }

    private static String inspectInstalledPackage(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            int flags = PackageManager.GET_PERMISSIONS | PackageManager.GET_ACTIVITIES
                | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS;
            PackageInfo pi = pm.getPackageInfo(pkg, flags);
            StringBuilder sb = new StringBuilder();
            sb.append("[EVIDENCE:apk_inspect] Package: ").append(pkg).append("\n");
            sb.append("Version: ").append(pi.versionName).append(" (code ").append(pi.versionCode).append(")\n");
            if (pi.applicationInfo != null) {
                sb.append("TargetSDK: ").append(pi.applicationInfo.targetSdkVersion)
                    .append(" | SourceAPK: ").append(pi.applicationInfo.sourceDir).append("\n");
            }
            int permCount = pi.requestedPermissions != null ? pi.requestedPermissions.length : 0;
            sb.append("Permissions (").append(permCount).append("): ");
            if (pi.requestedPermissions != null) {
                int lim = Math.min(permCount, 20);
                for (int i = 0; i < lim; i++) {
                    if (i > 0) sb.append(", ");
                    String p = pi.requestedPermissions[i];
                    sb.append(p.startsWith("android.permission.") ? p.substring(19) : p);
                }
                if (permCount > lim) sb.append(" (+").append(permCount - lim).append(" lainnya)");
            }
            sb.append("\n");

            List<String> exported = new ArrayList<>();
            if (pi.activities != null) {
                for (ActivityInfo ai : pi.activities) if (ai.exported) exported.add("ACT:" + ai.name);
            }
            if (pi.services != null) {
                for (ServiceInfo si : pi.services) if (si.exported) exported.add("SVC:" + si.name);
            }
            if (pi.receivers != null) {
                for (ActivityInfo ri : pi.receivers) if (ri.exported) exported.add("RCV:" + ri.name);
            }
            if (pi.providers != null) {
                for (ProviderInfo pr : pi.providers) if (pr.exported) exported.add("PRV:" + pr.name);
            }
            sb.append("Exported Components (").append(exported.size()).append("):\n");
            for (int i = 0; i < Math.min(exported.size(), 20); i++) {
                sb.append("  - ").append(exported.get(i)).append("\n");
            }
            return sb.toString().trim();
        } catch (Throwable t) {
            return "[ERROR] Paket tidak ditemukan: " + pkg + " (" + t.getMessage() + ")";
        }
    }

    private static String inspectApkFile(File f) {
        int dexCount = 0;
        int totalEntries = 0;
        boolean hasManifest = false;
        Set<String> abis = new LinkedHashSet<>();
        List<String> nativeLibs = new ArrayList<>();
        boolean zipTruncated = false;
        try (ZipFile zf = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                if (totalEntries >= 4000) {
                    zipTruncated = true;
                    break;
                }
                ZipEntry e = en.nextElement();
                totalEntries++;
                String n = e.getName();
                if ("AndroidManifest.xml".equals(n)) hasManifest = true;
                else if (n.endsWith(".dex")) dexCount++;
                else if (n.startsWith("lib/") && n.endsWith(".so")) {
                    String[] parts = n.split("/");
                    if (parts.length >= 3) {
                        abis.add(parts[1]);
                        if (nativeLibs.size() < 24) nativeLibs.add(parts[1] + "/" + parts[parts.length - 1]);
                    }
                }
            }
        } catch (Throwable t) {
            return "[ERROR] Gagal membuka arsip APK/ZIP: " + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[EVIDENCE:apk_inspect] File: ").append(f.getName())
            .append(" (").append(String.format(Locale.US, "%.1f KB", f.length() / 1024.0)).append(")\n");
        sb.append("Entries: ").append(totalEntries).append(zipTruncated ? "+" : "")
            .append(" | Manifest: ").append(hasManifest ? "YA" : "TIDAK")
            .append(" | DEX: ").append(dexCount).append("\n");
        sb.append("ABIs: ").append(abis.isEmpty() ? "none (pure Java/Kotlin)" : String.join(", ", abis)).append("\n");
        if (!nativeLibs.isEmpty()) {
            sb.append("Native .so (").append(nativeLibs.size()).append("): ").append(String.join(", ", nativeLibs));
        }
        return sb.toString().trim();
    }

    private static String execBinaryStrings(File sandboxDir, String arg) {
        String[] parts = arg.split("\\s+", 2);
        if (CodebaseIntelligence.isSensitivePath(parts[0])) return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
        File f = resolveSafeFile(sandboxDir, parts[0]);
        if (f == null || !f.isFile()) return "[ERROR] File tidak ditemukan di sandbox: " + parts[0];
        String filter = parts.length > 1 ? parts[1].trim().toLowerCase(Locale.US) : "";
        List<String> hits = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int maxBytes = (int) Math.min(f.length(), 2 * 1024 * 1024L);
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            byte[] buf = new byte[8192];
            int readTot = 0;
            int n;
            while (readTot < maxBytes && (n = in.read(buf)) > 0) {
                readTot += n;
                for (int i = 0; i < n; i++) {
                    int b = buf[i] & 0xFF;
                    if (b >= 32 && b <= 126) {
                        if (cur.length() < 120) cur.append((char) b);
                    } else {
                        if (cur.length() >= 6) {
                            String s = cur.toString();
                            if (filter.isEmpty() || s.toLowerCase(Locale.US).contains(filter)) {
                                hits.add(s);
                                if (hits.size() >= 80) break;
                            }
                        }
                        cur.setLength(0);
                    }
                }
                if (hits.size() >= 80) break;
            }
        } catch (Throwable t) {
            return "[ERROR] Gagal ekstrak string: " + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[EVIDENCE:binary_strings] ").append(f.getName())
            .append(" (").append(hits.size()).append(" temuan, filter='").append(filter).append("'):\n");
        for (String h : hits) sb.append("  ").append(h).append("\n");
        return CodebaseIntelligence.redactSecrets(sb.toString().trim());
    }

    private static String execFileMagic(File sandboxDir, String path) {
        if (CodebaseIntelligence.isSensitivePath(path)) return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
        File f = resolveSafeFile(sandboxDir, path);
        if (f == null || !f.isFile()) return "[ERROR] File tidak ditemukan di sandbox: " + path;
        byte[] head = new byte[16];
        int headLen = 0;
        String sha256 = "-";
        long[] freq = new long[256];
        long total = 0L;
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            boolean first = true;
            long hashed = 0L;
            final long maxHashBytes = 32L * 1024L * 1024L;
            boolean hashTruncated = false;
            while ((n = in.read(buf)) > 0) {
                if (first) {
                    headLen = Math.min(16, n);
                    System.arraycopy(buf, 0, head, 0, headLen);
                    first = false;
                }
                if (hashed < maxHashBytes) {
                    int take = (int) Math.min(n, maxHashBytes - hashed);
                    md.update(buf, 0, take);
                    hashed += take;
                } else {
                    hashTruncated = true;
                    break;
                }
                if (total < 512 * 1024L) {
                    for (int i = 0; i < n; i++) freq[buf[i] & 0xFF]++;
                    total += n;
                }
            }
            byte[] dig = md.digest();
            StringBuilder hx = new StringBuilder();
            for (byte b : dig) hx.append(String.format(Locale.US, "%02x", b & 0xFF));
            sha256 = hashTruncated ? (hx.toString() + " (partial 32MB)") : hx.toString();
        } catch (Throwable t) {
            return "[ERROR] Gagal membaca file: " + t.getMessage();
        }
        double entropy = 0.0;
        if (total > 0L) {
            for (int i = 0; i < 256; i++) {
                if (freq[i] > 0L) {
                    double p = (double) freq[i] / total;
                    entropy -= p * (Math.log(p) / Math.log(2.0));
                }
            }
        }
        String magic = detectMagic(head, headLen);
        return CodebaseIntelligence.redactSecrets(String.format(Locale.US,
            "[EVIDENCE:file_magic] %s\nSize: %d bytes | Format: %s | Entropy: %.2f/8.00\nSHA-256: %s",
            f.getName(), f.length(), magic, entropy, sha256));
    }

    private static String detectMagic(byte[] b, int len) {
        if (len >= 4 && b[0] == 0x7F && b[1] == 'E' && b[2] == 'L' && b[3] == 'F') return "ELF Native Binary";
        if (len >= 4 && b[0] == 'd' && b[1] == 'e' && b[2] == 'x' && b[3] == '\n') return "Android DEX Bytecode";
        if (len >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 0x03 && b[3] == 0x04) return "ZIP / APK / JAR Archive";
        if (len >= 15 && new String(b, 0, 15, StandardCharsets.US_ASCII).startsWith("SQLite format 3")) return "SQLite 3 Database";
        if (len >= 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return "PDF Document";
        if (len >= 4 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "PNG Image";
        if (len >= 2 && b[0] == 'M' && b[1] == 'Z') return "Windows PE / DLL";
        return "Text / Unknown Binary";
    }

    private static String execHexDump(File sandboxDir, String arg) {
        String[] parts = arg.split("\\s+");
        if (CodebaseIntelligence.isSensitivePath(parts[0])) return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
        File f = resolveSafeFile(sandboxDir, parts[0]);
        if (f == null || !f.isFile()) return "[ERROR] File tidak ditemukan di sandbox: " + parts[0];
        long offset = 0L;
        int len = 256;
        try {
            if (parts.length >= 2) offset = Math.max(0L, Long.parseLong(parts[1]));
            if (parts.length >= 3) len = Math.max(16, Math.min(1024, Integer.parseInt(parts[2])));
        } catch (Throwable ignored) {}
        byte[] data = new byte[len];
        int read;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            if (offset > 0L) raf.seek(offset);
            read = raf.read(data);
        } catch (Throwable t) {
            return "[ERROR] Gagal hex dump: " + t.getMessage();
        }
        if (read <= 0) return "[EVIDENCE:hex_dump] EOF pada offset " + offset;
        StringBuilder sb = new StringBuilder();
        sb.append("[EVIDENCE:hex_dump] ").append(f.getName()).append(" @").append(offset).append(" (").append(read).append(" bytes):\n");
        for (int i = 0; i < read; i += 16) {
            sb.append(String.format(Locale.US, "%08x  ", offset + i));
            StringBuilder asc = new StringBuilder();
            for (int j = 0; j < 16; j++) {
                if (i + j < read) {
                    int v = data[i + j] & 0xFF;
                    sb.append(String.format(Locale.US, "%02x ", v));
                    asc.append(v >= 32 && v <= 126 ? (char) v : '.');
                } else {
                    sb.append("   ");
                }
            }
            sb.append(" |").append(asc).append("|\n");
        }
        return CodebaseIntelligence.redactSecrets(sb.toString().trim());
    }

    private static String execSqliteSchema(File sandboxDir, String path) {
        if (CodebaseIntelligence.isSensitivePath(path)) return "[BLOCKED] File sensitif tidak diizinkan untuk dibaca.";
        File f = resolveSafeFile(sandboxDir, path);
        if (f == null || !f.isFile()) return "[ERROR] Database tidak ditemukan di sandbox: " + path;
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            StringBuilder sb = new StringBuilder();
            sb.append("[EVIDENCE:sqlite_schema] ").append(f.getName()).append(":\n");
            try (Cursor c = db.rawQuery("SELECT type, name, sql FROM sqlite_master WHERE sql IS NOT NULL LIMIT 40", null)) {
                while (c.moveToNext()) {
                    String type = c.getString(0);
                    String name = c.getString(1);
                    String sql = c.getString(2);
                    sb.append("- [").append(type).append("] ").append(name).append(": ")
                        .append(sql != null ? sql.replace("\n", " ") : "").append("\n");
                }
            }
            return CodebaseIntelligence.redactSecrets(sb.toString().trim());
        } catch (Throwable t) {
            return "[ERROR] Gagal membaca SQLite: " + t.getMessage();
        } finally {
            if (db != null) try { db.close(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isPublicIp(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
            return false;
        }
        byte[] raw = addr.getAddress();
        if (raw == null) return false;
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            int b2 = raw[2] & 0xFF;
            if (b0 == 0 || b0 == 10 || b0 == 127 || b0 >= 224) return false;
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return false;
            if (b0 == 169 && b1 == 254) return false;
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return false;
            if (b0 == 192 && b1 == 168) return false;
            if (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) return false;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false;
            if (b0 == 198 && b1 == 51 && b2 == 100) return false;
            if (b0 == 203 && b1 == 0 && b2 == 113) return false;
            return true;
        }
        if (raw.length == 16) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            int b2 = raw[2] & 0xFF;
            int b3 = raw[3] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return false;
            if (b0 == 0xFE && ((b1 & 0xC0) == 0x80)) return false;
            if (b0 == 0xFE && ((b1 & 0xC0) == 0xC0)) return false;
            if (b0 == 0x20 && b1 == 0x02) return false;
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return false;
            if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) return false;
            boolean mappedV4 = true;
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) { mappedV4 = false; break; }
            }
            if (mappedV4 && raw[10] == 0 && raw[11] == 0 && (raw[12] != 0 || raw[13] != 0 || raw[14] != 0 || raw[15] != 0)) {
                return false;
            }
            if (mappedV4 && (raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
                int v0 = raw[12] & 0xFF;
                int v1 = raw[13] & 0xFF;
                int v2 = raw[14] & 0xFF;
                if (v0 == 0 || v0 == 10 || v0 == 127 || v0 >= 224) return false;
                if (v0 == 100 && v1 >= 64 && v1 <= 127) return false;
                if (v0 == 169 && v1 == 254) return false;
                if (v0 == 172 && v1 >= 16 && v1 <= 31) return false;
                if (v0 == 192 && v1 == 168) return false;
                if (v0 == 192 && v1 == 0 && (v2 == 0 || v2 == 2)) return false;
                if (v0 == 198 && (v1 == 18 || v1 == 19)) return false;
                if (v0 == 198 && v1 == 51 && v2 == 100) return false;
                if (v0 == 203 && v1 == 0 && v2 == 113) return false;
            }
            return true;
        }
        return false;
    }

    private static String execWebHeaders(String urlStr) {
        String lowUrl = urlStr.toLowerCase(Locale.ROOT);
        if (!lowUrl.startsWith("http://") && !lowUrl.startsWith("https://")) {
            return "[ERROR] URL harus diawali http:// atau https://";
        }
        HttpURLConnection conn = null;
        try {
            URL parsedUrl = new URL(urlStr);
            if (parsedUrl.getUserInfo() != null && !parsedUrl.getUserInfo().isEmpty()) {
                return "[BLOCKED] URL dengan kredensial user:pass@ tidak diizinkan.";
            }
            String host = parsedUrl.getHost();
            if (host == null || host.trim().isEmpty()) {
                return "[ERROR] Host URL tidak valid.";
            }
            InetAddress[] resolved = InetAddress.getAllByName(host);
            if (resolved == null || resolved.length == 0) {
                return "[ERROR] Gagal resolve host: " + host;
            }
            for (InetAddress addr : resolved) {
                if (!isPublicIp(addr)) {
                    return "[SAFETY BLOCKED] SSRF: akses ke alamat lokal/privat diblokir (" + host + ").";
                }
            }
            final InetAddress pinned = resolved[0];
            int port = parsedUrl.getPort();
            String hostHeader = port != -1 ? (host + ":" + port) : host;
            String ipLiteral = pinned.getHostAddress();
            int scopeIdx = ipLiteral.indexOf('%');
            if (scopeIdx > 0) ipLiteral = ipLiteral.substring(0, scopeIdx);
            if (ipLiteral.contains(":")) ipLiteral = "[" + ipLiteral + "]";
            URL pinnedUrl = new URL(parsedUrl.getProtocol(), ipLiteral, port, parsedUrl.getFile());
            conn = (HttpURLConnection) pinnedUrl.openConnection(java.net.Proxy.NO_PROXY);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Host", hostHeader);
            if (conn instanceof javax.net.ssl.HttpsURLConnection) {
                javax.net.ssl.HttpsURLConnection https = (javax.net.ssl.HttpsURLConnection) conn;
                final javax.net.ssl.SSLSocketFactory delegate = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory();
                final String sniHost = host;
                https.setSSLSocketFactory(new javax.net.ssl.SSLSocketFactory() {
                    @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
                    @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
                    @Override public java.net.Socket createSocket(java.net.Socket s, String h, int p, boolean autoClose) throws java.io.IOException {
                        return delegate.createSocket(s, sniHost, p, autoClose);
                    }
                    @Override public java.net.Socket createSocket(String h, int p) throws java.io.IOException {
                        java.net.Socket raw = new java.net.Socket();
                        try {
                            raw.connect(new java.net.InetSocketAddress(pinned, p), 10000);
                            return delegate.createSocket(raw, sniHost, p, true);
                        } catch (java.io.IOException | RuntimeException e) {
                            try { raw.close(); } catch (Throwable ignored) {}
                            throw e;
                        }
                    }
                    @Override public java.net.Socket createSocket(String h, int p, InetAddress lh, int lp) throws java.io.IOException {
                        java.net.Socket raw = new java.net.Socket();
                        try {
                            raw.bind(new java.net.InetSocketAddress(lh, lp));
                            raw.connect(new java.net.InetSocketAddress(pinned, p), 10000);
                            return delegate.createSocket(raw, sniHost, p, true);
                        } catch (java.io.IOException | RuntimeException e) {
                            try { raw.close(); } catch (Throwable ignored) {}
                            throw e;
                        }
                    }
                    @Override public java.net.Socket createSocket(InetAddress h, int p) throws java.io.IOException {
                        java.net.Socket raw = new java.net.Socket();
                        try {
                            raw.connect(new java.net.InetSocketAddress(pinned, p), 10000);
                            return delegate.createSocket(raw, sniHost, p, true);
                        } catch (java.io.IOException | RuntimeException e) {
                            try { raw.close(); } catch (Throwable ignored) {}
                            throw e;
                        }
                    }
                    @Override public java.net.Socket createSocket(InetAddress a, int p, InetAddress la, int lp) throws java.io.IOException {
                        java.net.Socket raw = new java.net.Socket();
                        try {
                            raw.bind(new java.net.InetSocketAddress(la, lp));
                            raw.connect(new java.net.InetSocketAddress(pinned, p), 10000);
                            return delegate.createSocket(raw, sniHost, p, true);
                        } catch (java.io.IOException | RuntimeException e) {
                            try { raw.close(); } catch (Throwable ignored) {}
                            throw e;
                        }
                    }
                });
                https.setHostnameVerifier((hostname, session) ->
                    javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(sniHost, session)
                );
            }
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) TermonDeepInspector/1.0");
            int code = conn.getResponseCode();
            StringBuilder sb = new StringBuilder();
            sb.append("[EVIDENCE:web_deep] ").append(urlStr).append(" -> HTTP ").append(code).append("\n");
            Map<String, List<String>> hdrs = conn.getHeaderFields();
            if (hdrs != null) {
                for (Map.Entry<String, List<String>> e : hdrs.entrySet()) {
                    if (e.getKey() == null) continue;
                    String k = e.getKey().toLowerCase(Locale.US);
                    if (k.contains("content-type") || k.contains("server") || k.contains("security")
                            || k.contains("strict-transport") || k.contains("x-frame") || k.contains("set-cookie")
                            || k.contains("cache-control") || k.contains("x-powered")) {
                        if (k.contains("set-cookie")) {
                            List<String> safeCookies = new ArrayList<>();
                            for (String cv : e.getValue()) {
                                if (cv == null) continue;
                                String[] parts = cv.split(";");
                                if (parts.length == 0) continue;
                                int eq = parts[0].indexOf('=');
                                StringBuilder csb = new StringBuilder();
                                if (eq > 0) csb.append(parts[0].substring(0, eq).trim()).append("=[REDACTED]");
                                else csb.append("[REDACTED]");
                                for (int ci = 1; ci < parts.length; ci++) {
                                    csb.append("; ").append(parts[ci].trim());
                                }
                                safeCookies.add(csb.toString());
                            }
                            sb.append("  ").append(e.getKey()).append(": ").append(String.join(" | ", safeCookies)).append("\n");
                        } else {
                            sb.append("  ").append(e.getKey()).append(": ").append(String.join("; ", e.getValue())).append("\n");
                        }
                    }
                }
            }
            try (InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                if (in != null) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    int tot = 0;
                    while (tot < 196608 && (n = in.read(buf)) > 0) {
                        baos.write(buf, 0, n);
                        tot += n;
                    }
                    String body = baos.toString("UTF-8");
                Set<String> scripts = new LinkedHashSet<>();
                Matcher ms = SCRIPT_SRC.matcher(body);
                while (ms.find() && scripts.size() < 15) scripts.add(ms.group(1));
                Set<String> apis = new LinkedHashSet<>();
                Matcher ma = API_PATH.matcher(body);
                while (ma.find() && apis.size() < 15) apis.add(ma.group(1));
                    if (!scripts.isEmpty()) sb.append("Scripts (").append(scripts.size()).append("): ").append(String.join(", ", scripts)).append("\n");
                    if (!apis.isEmpty()) sb.append("API Endpoints (").append(apis.size()).append("): ").append(String.join(", ", apis)).append("\n");
                }
            }
            return SentinelPolicy.redactSensitiveUrls(CodebaseIntelligence.redactSecrets(sb.toString().trim()));
        } catch (Throwable t) {
            return "[ERROR] Gagal inspeksi web: " + t.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String runPrivCmd(String cmd) {
        if (RootHandler.isRooted()) return RootHandler.executeCommand(cmd);
        if (ShizukuBridge.isReady()) return ShizukuBridge.exec(cmd);
        return null;
    }

    private static String execSysPorts() {
        StringBuilder sb = new StringBuilder("[EVIDENCE:sys_ports] Listening TCP sockets:\n");
        int count = 0;
        String[] paths = {"/proc/net/tcp", "/proc/net/tcp6"};
        for (String p : paths) {
            try (BufferedReader br = new BufferedReader(new FileReader(p))) {
                br.readLine();
                String line;
                while ((line = br.readLine()) != null && count < 40) {
                    String[] cols = line.trim().split("\\s+");
                    if (cols.length >= 4 && "0A".equalsIgnoreCase(cols[3])) {
                        String[] lp = cols[1].split(":");
                        if (lp.length == 2) {
                            int port = Integer.parseInt(lp[1], 16);
                            sb.append("  LISTEN :").append(port).append(" (").append(p.endsWith("6") ? "tcp6" : "tcp").append(")\n");
                            count++;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (count == 0) {
            String priv = runPrivCmd("ss -tln 2>/dev/null || netstat -tln 2>/dev/null | head -n 30");
            if (priv != null && !priv.trim().isEmpty()) return "[EVIDENCE:sys_ports]\n" + priv.trim();
            return "[EVIDENCE:sys_ports] Tidak ada port listening terbaca (aktifkan Shizuku/Root untuk inspeksi penuh).";
        }
        return sb.toString().trim();
    }

    private static String execSysProcs(String filter) {
        String cmd = filter.isEmpty()
            ? "ps -A -o PID,RSS,NAME 2>/dev/null | head -n 45"
            : "ps -A -o PID,RSS,NAME 2>/dev/null";
        String out = runPrivCmd(cmd);
        if (out == null || out.trim().isEmpty()) {
            return "[ERROR] deep_sys_procs memerlukan Shizuku atau Root.";
        }
        if (filter.isEmpty()) return "[EVIDENCE:sys_procs]\n" + out.trim();
        String low = filter.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder("[EVIDENCE:sys_procs] Filter '").append(filter).append("':\n");
        int hits = 0;
        for (String line : out.split("\\r?\\n")) {
            if (line.toLowerCase(Locale.US).contains(low)) {
                sb.append(line).append("\n");
                if (++hits >= 45) break;
            }
        }
        return sb.toString().trim();
    }

    private static String execSysDumpsys(String pkg) {
        if (!PKG_PATTERN.matcher(pkg).matches()) {
            return "[ERROR] Nama paket tidak valid: " + pkg;
        }
        if (SentinelPolicy.isSensitivePackageBlocked(pkg)) {
            return "[BLOCKED] Paket sensitif tidak diizinkan untuk diinspeksi.";
        }
        String out = runPrivCmd("dumpsys package " + pkg + " 2>/dev/null | grep -E 'versionName|versionCode|targetSdk|userId|granted=true' | head -n 35");
        if (out == null || out.trim().isEmpty()) {
            return "[ERROR] deep_sys_dumpsys memerlukan Shizuku atau Root (atau paket tidak ditemukan).";
        }
        return SentinelPolicy.redactSensitiveUrls(CodebaseIntelligence.redactSecrets("[EVIDENCE:sys_dumpsys] " + pkg + ":\n" + out.trim()));
    }

    private static String execSysLogcat(String filter) {
        String out = runPrivCmd("logcat -d -t 60 *:E 2>/dev/null");
        if (out == null || out.trim().isEmpty()) {
            return "[ERROR] deep_sys_logcat memerlukan Shizuku atau Root.";
        }
        if (filter.isEmpty()) return SentinelPolicy.redactSensitiveUrls(CodebaseIntelligence.redactSecrets("[EVIDENCE:sys_logcat]\n" + out.trim()));
        String low = filter.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder("[EVIDENCE:sys_logcat] Filter '").append(filter).append("':\n");
        int hits = 0;
        for (String line : out.split("\\r?\\n")) {
            if (line.toLowerCase(Locale.US).contains(low)) {
                sb.append(line).append("\n");
                if (++hits >= 35) break;
            }
        }
        return hits > 0 ? SentinelPolicy.redactSensitiveUrls(CodebaseIntelligence.redactSecrets(sb.toString().trim())) : "[EVIDENCE:sys_logcat] Tidak ada log error cocok untuk '" + filter + "'.";
    }

    private static String execCodeAudit(File sandboxDir, String path) {
        File target = resolveSafeFile(sandboxDir, path);
        if (target == null || !target.exists()) return "[ERROR] Target audit tidak ditemukan di sandbox: " + path;
        String sandboxCanon;
        try {
            sandboxCanon = sandboxDir.getCanonicalPath();
        } catch (IOException e) {
            return "[ERROR] Gagal membaca direktori sandbox: " + e.getMessage();
        }
        List<File> files = new ArrayList<>();
        Set<String> visitedCanon = new HashSet<>();
        collectAuditFiles(target, files, 60, 0, visitedCanon, sandboxCanon);
        int checked = 0;
        int errs = 0;
        StringBuilder report = new StringBuilder();
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.US);
            if (n.endsWith(".xml")) {
                checked++;
                try {
                    DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                    try { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Throwable ignored) {}
                    dbf.setExpandEntityReferences(false);
                    try { dbf.setXIncludeAware(false); } catch (Throwable ignored) {}
                    dbf.newDocumentBuilder().parse(f);
                } catch (Throwable t) {
                    errs++;
                    report.append("  [XML ERROR] ").append(f.getName()).append(": ").append(t.getMessage()).append("\n");
                }
            } else if (n.endsWith(".java") || n.endsWith(".js") || n.endsWith(".json") || n.endsWith(".css")) {
                checked++;
                String err = checkBalancedDelimiters(f);
                if (err != null) {
                    errs++;
                    report.append("  [SYNTAX ERROR] ").append(f.getName()).append(": ").append(err).append("\n");
                }
            }
        }
        String status = errs == 0 ? "OK" : ("[ERROR] " + errs + " masalah ditemukan");
        return "[EVIDENCE:code_audit] " + status + " (" + checked + " file diaudit)\n" + report.toString().trim();
    }

    private static void collectAuditFiles(File dirOrFile, List<File> out, int limit, int depth, Set<String> visitedCanon, String sandboxCanon) {
        if (depth > 8 || out.size() >= limit || dirOrFile == null) return;
        if (Files.isSymbolicLink(dirOrFile.toPath())) return;
        String canon;
        try {
            canon = dirOrFile.getCanonicalPath();
        } catch (IOException e) {
            return;
        }
        if (!canon.equals(sandboxCanon) && !canon.startsWith(sandboxCanon + File.separator)) return;
        if (!visitedCanon.add(canon)) return;
        if (CodebaseIntelligence.isSensitivePath(canon)) return;
        if (dirOrFile.isFile()) {
            out.add(dirOrFile);
            return;
        }
        File[] children = dirOrFile.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (out.size() >= limit) break;
            if (c == null || Files.isSymbolicLink(c.toPath())) continue;
            collectAuditFiles(c, out, limit, depth + 1, visitedCanon, sandboxCanon);
        }
    }

    private static String checkBalancedDelimiters(File f) {
        int braces = 0, parens = 0, brackets = 0;
        boolean inStr = false, inChr = false, inLineComment = false, inBlockComment = false;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            int ch;
            int prev = -1;
            while ((ch = br.read()) != -1) {
                if (inLineComment) {
                    if (ch == '\n') {
                        inLineComment = false;
                    }
                    prev = ch;
                    continue;
                }
                if (inBlockComment) {
                    if (prev == '*' && ch == '/') {
                        inBlockComment = false;
                        prev = -1;
                    } else {
                        prev = ch;
                    }
                    continue;
                }
                if (ch == '\n') {
                    inStr = false;
                    inChr = false;
                    prev = ch;
                    continue;
                }
                if (inStr) {
                    if (ch == '"' && prev != '\\') inStr = false;
                    prev = (ch == '\\' && prev == '\\') ? -1 : ch;
                    continue;
                }
                if (inChr) {
                    if (ch == '\'' && prev != '\\') inChr = false;
                    prev = (ch == '\\' && prev == '\\') ? -1 : ch;
                    continue;
                }
                if (prev == '/' && ch == '/') {
                    inLineComment = true;
                    prev = -1;
                    continue;
                }
                if (prev == '/' && ch == '*') {
                    inBlockComment = true;
                    prev = -1;
                    continue;
                }
                if (ch == '"') inStr = true;
                else if (ch == '\'') inChr = true;
                else if (ch == '{') braces++;
                else if (ch == '}') braces--;
                else if (ch == '(') parens++;
                else if (ch == ')') parens--;
                else if (ch == '[') brackets++;
                else if (ch == ']') brackets--;
                if (braces < 0 || parens < 0 || brackets < 0) {
                    return "Delimiter tutup berlebih (b=" + braces + " p=" + parens + " k=" + brackets + ")";
                }
                prev = ch;
            }
        } catch (Throwable t) {
            return t.getMessage();
        }
        if (braces != 0 || parens != 0 || brackets != 0) {
            return "Delimiter tidak seimbang (b=" + braces + " p=" + parens + " k=" + brackets + ")";
        }
        return null;
    }
}
