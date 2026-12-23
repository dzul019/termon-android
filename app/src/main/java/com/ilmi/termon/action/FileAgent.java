package com.ilmi.termon.action;

import com.ilmi.termon.Logger;
import com.ilmi.termon.agent.SafetyGuard;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class FileAgent {

    private static FileAgent instance;
    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024;
    private static final int MAX_READ_LINES = 1000;
    private static final int MAX_ZIP_ENTRIES = 2000;
    private static final long MAX_ZIP_BYTES = 50L * 1024L * 1024L;
    private static final String[] READ_WHITELIST = {"/sdcard", "/storage", "/data/local/tmp"};
    private static final String[] WRITE_WHITELIST = {"/sdcard", "/data/local/tmp"};

    public static FileAgent getInstance() {
        if (instance == null) {
            instance = new FileAgent();
        }
        return instance;
    }

    public String readFile(String path) {
        if (!isPathAllowed(path, READ_WHITELIST)) {
            return "Error: Path not allowed for reading";
        }

        File file = new File(path);
        if (!file.exists()) return "Error: File not found";
        if (!file.isFile()) return "Error: Not a file";
        if (file.length() > MAX_FILE_SIZE) return "Error: File too large (>10MB)";
        if (isBinary(file)) return "Error: Binary file, cannot read";

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            StringBuilder sb = new StringBuilder();
            String line;
            int lines = 0;
            while ((line = reader.readLine()) != null && lines < MAX_READ_LINES) {
                sb.append(line).append("\n");
                lines++;
            }
            if (lines >= MAX_READ_LINES) {
                sb.append("\n... (truncated, showing first ").append(MAX_READ_LINES).append(" lines)");
            }
            return sb.toString();
        } catch (IOException e) {
            return "Error reading file: " + e.getMessage();
        }
    }

    public String writeFile(String path, String content, boolean append) {
        if (!isPathAllowed(path, WRITE_WHITELIST)) {
            return "Error: Path not allowed for writing";
        }

        SafetyGuard safetyGuard = SafetyGuard.getInstance();
        if (!safetyGuard.validateAction(new com.ilmi.termon.model.Action("file_write", com.ilmi.termon.model.Action.Type.FILE_WRITE)
            .putParam("path", path))) {
            return "Error: Write blocked by safety guard";
        }

        try {
            File file = new File(path);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            String safeContent = content != null ? content : "";
            try (FileWriter writer = new FileWriter(file, append)) {
                writer.write(safeContent);
            }
            return "Written " + safeContent.length() + " bytes to " + path;
        } catch (IOException e) {
            return "Error writing file: " + e.getMessage();
        }
    }

    public String searchFiles(String basePath, String pattern) {
        if (!isPathAllowed(basePath, READ_WHITELIST)) {
            return "Error: Path not allowed for searching";
        }
        if (pattern == null || pattern.trim().isEmpty()) {
            return "Error: Empty search pattern";
        }
        List<String> hits = new ArrayList<>();
        walkSearch(new File(basePath), pattern.toLowerCase(java.util.Locale.ROOT), null, hits, 0);
        return hits.isEmpty() ? "No files found matching: " + pattern : String.join("\n", hits);
    }

    public String searchFilesRegex(String basePath, String regex) {
        if (!isPathAllowed(basePath, READ_WHITELIST)) {
            return "Error: Path not allowed for searching";
        }
        Pattern compiled;
        try {
            compiled = Pattern.compile(regex);
        } catch (Exception e) {
            return "Error: Invalid regex";
        }
        List<String> hits = new ArrayList<>();
        walkSearch(new File(basePath), null, compiled, hits, 0);
        return hits.isEmpty() ? "No files found matching: " + regex : String.join("\n", hits);
    }

    private void walkSearch(File dir, String subLower, Pattern regex, List<String> hits, int depth) {
        if (dir == null || !dir.exists() || depth > 6 || hits.size() >= 50) return;
        String dirCanon;
        try {
            dirCanon = dir.getCanonicalPath();
        } catch (IOException e) {
            return;
        }
        if (!isPathAllowed(dirCanon, READ_WHITELIST)) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (hits.size() >= 50) break;
            String canon;
            try {
                canon = f.getCanonicalPath();
            } catch (IOException e) {
                continue;
            }
            if (!isPathAllowed(canon, READ_WHITELIST)) continue;
            if (f.isDirectory()) {
                walkSearch(new File(canon), subLower, regex, hits, depth + 1);
            } else {
                boolean ok = (subLower != null && f.getName().toLowerCase(java.util.Locale.ROOT).contains(subLower))
                    || (regex != null && regex.matcher(canon).find());
                if (ok) hits.add(canon);
            }
        }
    }

    public String listDirectory(String path) {
        if (!isPathAllowed(path, READ_WHITELIST)) {
            return "Error: Path not allowed";
        }

        File dir = new File(path);
        if (!dir.exists()) return "Error: Directory not found";
        if (!dir.isDirectory()) return "Error: Not a directory";

        File[] files = dir.listFiles();
        if (files == null) return "Error: Cannot list directory";

        StringBuilder sb = new StringBuilder();
        sb.append("Directory: ").append(path).append("\n");
        sb.append("Total: ").append(files.length).append(" items\n\n");

        int dirCount = 0;
        int fileCount = 0;
        for (File f : files) {
            if (f.isDirectory()) {
                sb.append("[DIR]  ").append(f.getName()).append("\n");
                dirCount++;
            } else {
                sb.append("[FILE] ").append(f.getName()).append(" (").append(formatSize(f.length())).append(")\n");
                fileCount++;
            }
        }
        sb.append("\n").append(dirCount).append(" directories, ").append(fileCount).append(" files");
        return sb.toString();
    }

    public String getFileStats(String path) {
        if (!isPathAllowed(path, READ_WHITELIST)) {
            return "Error: Path not allowed";
        }
        File file = new File(path);
        if (!file.exists()) return "Error: File not found";

        StringBuilder sb = new StringBuilder();
        sb.append("Path: ").append(file.getAbsolutePath()).append("\n");
        sb.append("Name: ").append(file.getName()).append("\n");
        sb.append("Size: ").append(formatSize(file.length())).append("\n");
        sb.append("Type: ").append(file.isDirectory() ? "Directory" : "File").append("\n");
        sb.append("Readable: ").append(file.canRead()).append("\n");
        sb.append("Writable: ").append(file.canWrite()).append("\n");
        sb.append("Executable: ").append(file.canExecute()).append("\n");
        sb.append("Last Modified: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(file.lastModified())).append("\n");
        return sb.toString();
    }

    public String diffFiles(String path1, String path2) {
        String content1 = readFile(path1);
        String content2 = readFile(path2);

        if (content1.startsWith("Error:") || content2.startsWith("Error:")) {
            return "Cannot diff: " + (content1.startsWith("Error:") ? content1 : content2);
        }

        String[] lines1 = content1.split("\n");
        String[] lines2 = content2.split("\n");

        StringBuilder sb = new StringBuilder();
        sb.append("Diff: ").append(path1).append(" vs ").append(path2).append("\n\n");

        int maxLines = Math.max(lines1.length, lines2.length);
        for (int i = 0; i < maxLines && i < 50; i++) {
            String l1 = i < lines1.length ? lines1[i] : "";
            String l2 = i < lines2.length ? lines2[i] : "";
            if (!l1.equals(l2)) {
                sb.append("Line ").append(i + 1).append(":\n");
                sb.append("- ").append(l1).append("\n");
                sb.append("+ ").append(l2).append("\n\n");
            }
        }

        if (maxLines > 50) sb.append("... (truncated)\n");
        return sb.toString();
    }

    public String backupFile(String path) {
        if (!isPathAllowed(path, READ_WHITELIST)) {
            return "Error: Path not allowed for reading";
        }
        String backupPath = path + ".backup." + System.currentTimeMillis();
        if (!isPathAllowed(backupPath, WRITE_WHITELIST)) {
            return "Error: Path not allowed for writing";
        }
        try {
            File src = new File(path).getCanonicalFile();
            if (!src.exists()) return "Error: File not found";
            if (!src.isFile()) return "Error: Not a file";
            if (src.length() > MAX_FILE_SIZE) return "Error: File too large (>10MB)";
            if (!isPathAllowed(src.getCanonicalPath(), READ_WHITELIST)) {
                return "Error: Path not allowed for reading";
            }
            File dst = new File(backupPath).getCanonicalFile();
            String dstCanon = dst.getCanonicalPath();
            if (!isPathAllowed(dstCanon, WRITE_WHITELIST)) {
                return "Error: Path not allowed for writing";
            }
            if (!isWriteAllowedBySafetyGuard("file_write", dstCanon)) {
                return "Error: Write blocked by safety guard";
            }
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileInputStream fis = new FileInputStream(src);
                 FileOutputStream fos = new FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = fis.read(buf)) > 0) {
                    fos.write(buf, 0, len);
                }
            }
            Logger.add("[FileAgent] Backup: " + backupPath);
            return "Backup created: " + backupPath;
        } catch (IOException e) {
            return "Error creating backup: " + e.getMessage();
        }
    }

    private boolean isWriteAllowedBySafetyGuard(String actionName, String canonicalPath) {
        SafetyGuard safetyGuard = SafetyGuard.getInstance();
        return safetyGuard.validateAction(
            new com.ilmi.termon.model.Action(actionName, com.ilmi.termon.model.Action.Type.FILE_WRITE)
                .putParam("path", canonicalPath)
        );
    }

    public String compressFiles(String sourcePath, String outputPath) {
        if (!isPathAllowed(sourcePath, READ_WHITELIST) || !isPathAllowed(outputPath, WRITE_WHITELIST)) {
            return "Error: Path not allowed";
        }
        try {
            File src = new File(sourcePath).getCanonicalFile();
            if (!src.exists()) return "Error: Source not found";
            if (!isPathAllowed(src.getCanonicalPath(), READ_WHITELIST)) {
                return "Error: Source path not allowed";
            }
            File out = new File(outputPath).getCanonicalFile();
            String outCanon = out.getCanonicalPath();
            if (!isPathAllowed(outCanon, WRITE_WHITELIST)) {
                return "Error: Output path not allowed";
            }
            if (!isWriteAllowedBySafetyGuard("file_compress", outCanon)) {
                return "Error: Compress blocked by safety guard";
            }
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            int[] entryCount = new int[]{0};
            long[] totalBytes = new long[]{0L};
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
                zipRecursive(src, src.getName(), zos, 0, outCanon, entryCount, totalBytes);
                return "Compressed: " + sourcePath + " -> " + outputPath;
            }
        } catch (IOException e) {
            return "Error compressing: " + e.getMessage();
        }
    }

    private void zipRecursive(File file, String entryName, ZipOutputStream zos, int depth, String outCanon, int[] entryCount, long[] totalBytes) throws IOException {
        if (depth > 20 || file == null || !file.exists()) return;
        String canon = file.getCanonicalPath();
        if (canon.equals(outCanon)) return;
        if (!isPathAllowed(canon, READ_WHITELIST)) return;
        if (com.ilmi.termon.agent.CodebaseIntelligence.isSensitivePath(canon)
                || com.ilmi.termon.agent.CodebaseIntelligence.isSensitivePath(entryName)) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return;
            for (File child : children) {
                zipRecursive(child, entryName + "/" + child.getName(), zos, depth + 1, outCanon, entryCount, totalBytes);
            }
            return;
        }
        if (++entryCount[0] > MAX_ZIP_ENTRIES) {
            throw new IOException("Too many archive entries");
        }
        zos.putNextEntry(new ZipEntry(entryName));
        try (FileInputStream fis = new FileInputStream(new File(canon))) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = fis.read(buf)) > 0) {
                totalBytes[0] += len;
                if (totalBytes[0] > MAX_ZIP_BYTES) {
                    throw new IOException("Archive exceeds size limit");
                }
                zos.write(buf, 0, len);
            }
        }
        zos.closeEntry();
    }

    public String extractArchive(String archivePath, String destPath) {
        if (!isPathAllowed(archivePath, READ_WHITELIST) || !isPathAllowed(destPath, WRITE_WHITELIST)) {
            return "Error: Path not allowed";
        }
        try {
            File archive = new File(archivePath).getCanonicalFile();
            if (!archive.exists() || !archive.isFile()) return "Error: Archive not found";
            if (!isPathAllowed(archive.getCanonicalPath(), READ_WHITELIST)) {
                return "Error: Archive path not allowed";
            }
            File destDir = new File(destPath).getCanonicalFile();
            String destCanon = destDir.getCanonicalPath();
            if (!isPathAllowed(destCanon, WRITE_WHITELIST)) {
                return "Error: Destination path not allowed";
            }
            if (!isWriteAllowedBySafetyGuard("file_extract", destCanon)) {
                return "Error: Extract blocked by safety guard";
            }
            if (!destDir.exists()) destDir.mkdirs();
            int entries = 0;
            long totalBytes = 0;
            try (ZipInputStream zis = new ZipInputStream(new FileInputStream(archive))) {
                ZipEntry entry;
                byte[] buf = new byte[8192];
                while ((entry = zis.getNextEntry()) != null) {
                    entries++;
                    if (entries > 500) return "Error: Too many archive entries";
                    String entryName = entry.getName();
                    if (com.ilmi.termon.agent.CodebaseIntelligence.isSensitivePath(entryName)) {
                        return "Error: Sensitive archive entry blocked";
                    }
                    File target = new File(destDir, entryName);
                    String targetCanon = target.getCanonicalPath();
                    if (!targetCanon.equals(destCanon) && !targetCanon.startsWith(destCanon + File.separator)) {
                        return "Error: Invalid archive entry path";
                    }
                    if (!isPathAllowed(targetCanon, WRITE_WHITELIST)) {
                        return "Error: Archive entry outside allowed path";
                    }
                    if (!isWriteAllowedBySafetyGuard("file_extract", targetCanon)) {
                        return "Error: Archive entry blocked by safety guard";
                    }
                    if (entry.isDirectory()) {
                        target.mkdirs();
                    } else {
                        File tp = target.getParentFile();
                        if (tp != null && !tp.exists()) tp.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(new File(targetCanon))) {
                            int len;
                            while ((len = zis.read(buf)) > 0) {
                                totalBytes += len;
                                if (totalBytes > 50L * 1024L * 1024L) {
                                    return "Error: Archive exceeds size limit";
                                }
                                fos.write(buf, 0, len);
                            }
                        }
                    }
                    zis.closeEntry();
                }
            }
            return "Extracted: " + archivePath + " -> " + destPath;
        } catch (IOException e) {
            return "Error extracting: " + e.getMessage();
        }
    }

    private boolean isPathAllowed(String path, String[] whitelist) {
        if (path == null || path.trim().isEmpty()) return false;
        try {
            String canonical = new File(path).getCanonicalPath();
            if (com.ilmi.termon.agent.CodebaseIntelligence.isSensitivePath(canonical)) return false;
            android.content.Context ctx = com.ilmi.termon.agent.AgentBrain.getAppContext();
            if (ctx != null) {
                String sandboxCanon = new File(ctx.getFilesDir(), "ai_sandbox/sessions").getCanonicalPath();
                if (canonical.equals(sandboxCanon) || canonical.startsWith(sandboxCanon + File.separator)) {
                    return true;
                }
            }
            for (String allowed : whitelist) {
                String allowedCanon = new File(allowed).getCanonicalPath();
                if (canonical.equals(allowedCanon) || canonical.startsWith(allowedCanon + File.separator)) {
                    return true;
                }
            }
        } catch (IOException ignored) {}
        return false;
    }

    private boolean isBinary(File file) {
        try {
            byte[] buffer = new byte[512];
            int read;
            try (java.io.FileInputStream fis = new java.io.FileInputStream(file)) {
                read = fis.read(buffer);
            }
            for (int i = 0; i < read; i++) {
                if (buffer[i] == 0) return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return (bytes / 1024) + " KB";
        if (bytes < 1073741824) return (bytes / 1048576) + " MB";
        return (bytes / 1073741824) + " GB";
    }
}
