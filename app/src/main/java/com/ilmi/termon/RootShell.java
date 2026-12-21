package com.ilmi.termon;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class RootShell {
    private static final Object LOCK = new Object();
    private static final Object INIT_LOCK = new Object();
    private static Process process;
    private static DataOutputStream os;
    private static volatile boolean rootAvailable = false;
    private static final ScheduledExecutorService PROBE_WATCHDOG =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "rootshell-watchdog");
            t.setDaemon(true);
            return t;
        });

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (Throwable ignored) {}
    }

    private static void closeProcessLocked() {
        closeQuietly(os);
        os = null;
        if (process != null) {
            try { closeQuietly(process.getInputStream()); } catch (Throwable ignored) {}
            try { closeQuietly(process.getErrorStream()); } catch (Throwable ignored) {}
            try { process.destroy(); } catch (Throwable ignored) {}
            try { if (process.isAlive()) process.destroyForcibly(); } catch (Throwable ignored) {}
            process = null;
        }
    }

    private static void drainStream(final InputStream stream) {
        Thread t = new Thread(() -> {
            byte[] buffer = new byte[1024];
            try {
                while (stream.read(buffer) != -1) {
                }
            } catch (Exception ignored) {
            } finally {
                closeQuietly(stream);
            }
        }, "termon-root-drain");
        t.setDaemon(true);
        t.start();
    }

    private static boolean verifyUidZero() {
        Process check = null;
        ScheduledFuture<?> killer = null;
        try {
            check = new ProcessBuilder(com.ilmi.termon.core.SuArgs.command("id")).redirectErrorStream(true).start();
            final Process pRef = check;
            killer = PROBE_WATCHDOG.schedule(() -> {
                try { pRef.destroyForcibly(); } catch (Throwable ignored) {}
            }, 12L, TimeUnit.SECONDS);
            try { check.getOutputStream().close(); } catch (Throwable ignored) {}
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(check.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                while ((line = br.readLine()) != null && lines < 8) {
                    sb.append(line).append('\n');
                    lines++;
                }
            }
            boolean exited = check.waitFor(12L, TimeUnit.SECONDS);
            return exited && check.exitValue() == 0 && sb.toString().contains("uid=0");
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (killer != null) {
                killer.cancel(false);
            }
            if (check != null) {
                try { check.destroyForcibly(); } catch (Throwable ignored) {}
            }
        }
    }

    public static void init() {
        if (!BuildConfig.ENABLE_ROOT) return;
        synchronized (INIT_LOCK) {
            synchronized (LOCK) {
                if (rootAvailable && process != null && process.isAlive()) return;
            }
            if (!verifyUidZero()) {
                synchronized (LOCK) {
                    rootAvailable = false;
                    closeProcessLocked();
                }
                return;
            }
            Process newProc = null;
            DataOutputStream newOs = null;
            try {
                newProc = Runtime.getRuntime().exec("su");
                newOs = new DataOutputStream(newProc.getOutputStream());
                drainStream(newProc.getInputStream());
                drainStream(newProc.getErrorStream());
                if (!newProc.isAlive()) {
                    closeQuietly(newOs);
                    try { newProc.destroy(); } catch (Throwable ignored) {}
                    synchronized (LOCK) {
                        rootAvailable = false;
                    }
                    return;
                }
                synchronized (LOCK) {
                    closeProcessLocked();
                    process = newProc;
                    os = newOs;
                    rootAvailable = true;
                }
            } catch (Exception e) {
                closeQuietly(newOs);
                if (newProc != null) {
                    try { newProc.destroy(); } catch (Throwable ignored) {}
                }
                synchronized (LOCK) {
                    rootAvailable = false;
                    closeProcessLocked();
                }
            }
        }
    }

    public static void cmd(String command) {
        if (command == null || command.trim().isEmpty()) return;
        boolean needInit;
        synchronized (LOCK) {
            needInit = !rootAvailable || process == null || !process.isAlive() || os == null;
        }
        if (needInit) {
            init();
        }
        synchronized (LOCK) {
            if (!rootAvailable || os == null || process == null || !process.isAlive()) return;
            try {
                os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Exception e) {
                rootAvailable = false;
                closeProcessLocked();
            }
        }
    }

    public static boolean isRootAvailable() {
        return rootAvailable;
    }
}
