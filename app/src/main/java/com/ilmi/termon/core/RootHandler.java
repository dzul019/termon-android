package com.ilmi.termon.core;

import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import com.ilmi.termon.Logger;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class RootHandler {
    private static final int MAX_STDOUT_CHARS = 262144;
    private static final int MAX_STDERR_CHARS = 512;
    private static final int MAX_CONSECUTIVE_FAILS = 3;
    private static final long REPROBE_COOLDOWN_MS = 15000L;
    private static volatile boolean isRootAvailable = false;
    private static volatile long lastProbeTimeMs = 0L;
    private static final AtomicInteger consecutiveFails = new AtomicInteger(0);
    private static final AtomicBoolean probing = new AtomicBoolean(false);
    private static final AtomicBoolean reprobeScheduled = new AtomicBoolean(false);
    private static final ExecutorService ERR_EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "root-err-drain");
        t.setDaemon(true);
        return t;
    });
    private static final ScheduledExecutorService WATCHDOG =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "root-watchdog");
            t.setDaemon(true);
            return t;
        });

    public static void init(Context context) {
        if (!probing.compareAndSet(false, true)) return;
        Process proc = null;
        ScheduledFuture<?> killer = null;
        try {
            proc = Runtime.getRuntime().exec(SuArgs.command("id"));
            final Process pRef = proc;
            killer = WATCHDOG.schedule(() -> {
                try { pRef.destroyForcibly(); } catch (Throwable ignored) {}
            }, 12L, TimeUnit.SECONDS);
            try { proc.getOutputStream().close(); } catch (Throwable ignored) {}
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                while ((line = br.readLine()) != null && lines < 8) {
                    out.append(line).append('\n');
                    lines++;
                }
            }
            boolean ok = proc.waitFor(12L, TimeUnit.SECONDS)
                && proc.exitValue() == 0
                && out.toString().contains("uid=0");
            isRootAvailable = ok;
            if (ok) {
                consecutiveFails.set(0);
            }
            Logger.add("Root available: " + isRootAvailable);
        } catch (Exception e) {
            isRootAvailable = false;
            Logger.add("Root not available: " + e.getMessage());
        } finally {
            if (killer != null) {
                killer.cancel(false);
            }
            if (proc != null) {
                try { proc.destroy(); } catch (Throwable ignored) {}
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && proc.isAlive()) {
                        proc.destroyForcibly();
                    }
                } catch (Throwable ignored) {}
            }
            lastProbeTimeMs = SystemClock.elapsedRealtime();
            probing.set(false);
        }
    }

    public static boolean isRooted() {
        if (isRootAvailable) {
            return true;
        }
        long now = SystemClock.elapsedRealtime();
        if (lastProbeTimeMs == 0L || (now - lastProbeTimeMs) >= REPROBE_COOLDOWN_MS) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (reprobeScheduled.compareAndSet(false, true)) {
                    ERR_EXEC.execute(() -> {
                        try {
                            init(null);
                        } finally {
                            reprobeScheduled.set(false);
                        }
                    });
                }
            } else {
                init(null);
            }
        }
        return isRootAvailable;
    }

    public static String executeCommand(String command) {
        if (!isRootAvailable || command == null || command.trim().isEmpty()) {
            return "Root not available";
        }
        Process process = null;
        ScheduledFuture<?> killer = null;
        try {
            process = Runtime.getRuntime().exec(SuArgs.command(command));
            try { process.getOutputStream().close(); } catch (Throwable ignored) {}
            final Process pRef = process;
            killer = WATCHDOG.schedule(() -> {
                try { pRef.destroy(); } catch (Throwable ignored) {}
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && pRef.isAlive()) {
                        pRef.destroyForcibly();
                    }
                } catch (Throwable ignored) {}
            }, 6000L, TimeUnit.MILLISECONDS);
            final StringBuffer errBuf = new StringBuffer();
            Future<?> errFuture = ERR_EXEC.submit(() -> {
                try (BufferedReader err = new BufferedReader(new InputStreamReader(pRef.getErrorStream(), StandardCharsets.UTF_8))) {
                    String el;
                    while ((el = err.readLine()) != null) {
                        if (errBuf.length() < MAX_STDERR_CHARS) {
                            int rem = MAX_STDERR_CHARS - errBuf.length();
                            if (el.length() + 1 <= rem) {
                                errBuf.append(el).append('\n');
                            } else {
                                errBuf.append(el, 0, Math.max(0, rem));
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            });
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder output = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (output.length() < MAX_STDOUT_CHARS) {
                        int remaining = MAX_STDOUT_CHARS - output.length();
                        if (line.length() + 1 <= remaining) {
                            output.append(line).append('\n');
                        } else {
                            output.append(line, 0, Math.max(0, remaining));
                        }
                    }
                }
                boolean finished = process.waitFor(5L, TimeUnit.SECONDS);
                try { errFuture.get(250L, TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
                String outStr = output.toString();
                if (finished) {
                    int rc = process.exitValue();
                    String outTrim = outStr.trim();
                    String errLow = errBuf.toString().toLowerCase(Locale.US);
                    boolean explicitSuDenial = rc != 0 && outTrim.isEmpty() && (
                        rc == 13 || rc == 126
                        || errLow.contains("su: permission denied")
                        || errLow.contains("su: not allowed")
                        || errLow.contains("root access denied")
                        || errLow.contains("request rejected")
                        || errLow.contains("not allowed to su")
                    );
                    if (explicitSuDenial) {
                        isRootAvailable = false;
                        consecutiveFails.set(0);
                        lastProbeTimeMs = SystemClock.elapsedRealtime();
                        Logger.add("Root access lost (rc=" + rc + ")");
                        return "Root not available";
                    } else if (rc != 0 && rc != 127 && outTrim.isEmpty()) {
                        if (consecutiveFails.incrementAndGet() >= MAX_CONSECUTIVE_FAILS) {
                            consecutiveFails.set(0);
                            init(null);
                            if (!isRootAvailable) {
                                Logger.add("Root marked unavailable after consecutive failures (rc=" + rc + ")");
                                return "Root not available";
                            }
                        }
                    } else if (rc == 0) {
                        consecutiveFails.set(0);
                    }
                }
                return outStr;
            }
        } catch (Exception e) {
            if (e instanceof IOException) {
                isRootAvailable = false;
                consecutiveFails.set(0);
                lastProbeTimeMs = SystemClock.elapsedRealtime();
            }
            return "Error: " + e.getMessage();
        } finally {
            if (killer != null) {
                try { killer.cancel(false); } catch (Throwable ignored) {}
            }
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && process.isAlive()) {
                        process.destroyForcibly();
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    public static void executeAsync(String command) {
        new Thread(() -> executeCommand(command)).start();
    }

    public static boolean checkFileExists(String path) {
        if (path == null || path.isEmpty()) return false;
        if (new File(path).exists()) return true;
        if (isRootAvailable && path.matches("^[a-zA-Z0-9._/\\-]+$")) {
            String out = executeCommand("[ -e '" + path + "' ] && echo 1");
            return out != null && out.trim().equals("1");
        }
        return false;
    }

    public static String readThermalNode(String path) {
        try (BufferedReader reader = new BufferedReader(
                new java.io.FileReader(path))) {
            String value = reader.readLine();
            return value != null ? value : "N/A";
        } catch (Exception e) {
            return "N/A";
        }
    }

    public static boolean writeThermalNode(String path, String value) {
        if (!isRootAvailable || path == null || path.isEmpty() || value == null) return false;
        if (path.contains("..")) return false;
        if (!path.startsWith("/sys/") && !path.startsWith("/proc/")) return false;
        if (!path.matches("^[a-zA-Z0-9._/\\-]+$")) return false;
        String safeVal = value.replace("'", "'\\''");
        String res = executeCommand("printf '%s' '" + safeVal + "' > '" + path + "' && echo __OK__ || echo \"Error: write failed ($?)\"");
        if (res == null || !res.contains("__OK__")) {
            Logger.add("Write failed: " + path + " - " + (res != null ? res : "null"));
            return false;
        }
        return true;
    }
}
