package com.ilmi.termon.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Builds the argv used to run a command as root.
 * Magisk / most su binaries accept "su -c <cmd>". Some builds (e.g. the Android
 * emulator's su) reject -c and only accept "su root <cmd>". We probe once with
 * "su -c id" and fall back to "su root" if -c is rejected. Result is cached.
 */
public final class SuArgs {
    private static volatile int mode = -1; // 0 = "su -c", 1 = "su root"

    private SuArgs() {}

    /** Returns argv that runs {@code cmd} as root. */
    public static String[] command(String cmd) {
        return useDashC() ? new String[]{"su", "-c", cmd} : new String[]{"su", "root", cmd};
    }

    private static boolean useDashC() {
        if (mode != -1) return mode == 0;
        synchronized (SuArgs.class) {
            if (mode != -1) return mode == 0;
            int r = probe();
            if (r == 0) mode = 0;
            else if (r == 1) mode = 1;
            return mode != 1;
        }
    }

    /** 0 = uid=0 (su -c works), 1 = -c rejected (use su root), -1 = inconclusive (retry later). */
    private static int probe() {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (Throwable ignored) {}
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null && out.length() < 512) {
                    out.append(line).append('\n');
                }
            }
            boolean finished = p.waitFor(8, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) return -1;
            String text = out.toString();
            if (text.contains("uid=0")) return 0;
            String low = text.toLowerCase(java.util.Locale.ROOT);
            if (low.contains("invalid uid/gid") || low.contains("unknown option")) return 1;
            return -1;
        } catch (Throwable t) {
            return -1;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
