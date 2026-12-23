package com.ilmi.termon.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.ilmi.termon.agent.AgentBrain;
import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

final class AccessibilityVisionAndScroll {
    private AccessibilityVisionAndScroll() {}

    public static void clearScreenshotCache() {
        TermonAccessibilityService.cachedFrame = null;
    }

    static boolean hasVisiblePasswordNode(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 20) return false;
        if (node.isVisibleToUser() && node.isPassword()) return true;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            boolean found = hasVisiblePasswordNode(child, depth + 1);
            try { child.recycle(); } catch (Throwable ignored) {}
            if (found) return true;
        }
        return false;
    }

    public static String captureAnnotatedScreenshotBase64() {
        final TermonAccessibilityService svc = TermonAccessibilityService.instanceRef.get();
        if (svc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        if (TermonAccessibilityService.isScreenSensitive(svc)) return null;
        final String curHash = TermonAccessibilityService.lastScreenHash != null ? TermonAccessibilityService.lastScreenHash : "";
        long nowMs = System.currentTimeMillis();
        TermonAccessibilityService.CachedFrame cf = TermonAccessibilityService.cachedFrame;
        if (cf != null && !curHash.isEmpty() && curHash.equals(cf.hash) && cf.b64 != null && (nowMs - cf.atMs) < 4000L) {
            return cf.b64;
        }
        if (!TermonAccessibilityService.captureBusy.compareAndSet(false, true)) {
            return cf != null ? cf.b64 : null;
        }
        final long myCapGen = TermonAccessibilityService.captureGen.incrementAndGet();
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] result = {null};
        boolean submitted = false;
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, TermonAccessibilityService.screenshotExec, new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult screenshotResult) {
                    HardwareBuffer hb = null;
                    Bitmap hwBmp = null;
                    Bitmap softBmp = null;
                    Bitmap scaled = null;
                    try {
                        hb = screenshotResult.getHardwareBuffer();
                        if (hb == null) return;
                        hwBmp = Bitmap.wrapHardwareBuffer(hb, screenshotResult.getColorSpace());
                        if (hwBmp != null) {
                            softBmp = hwBmp.copy(Bitmap.Config.RGB_565, true);
                            hwBmp.recycle();
                            hwBmp = null;
                            int origW = softBmp.getWidth();
                            int origH = softBmp.getHeight();
                            int targetW = Math.min(540, origW);
                            float scale = targetW / (float) Math.max(1, origW);
                            int targetH = Math.max(1, Math.round(origH * scale));
                            scaled = (targetW == origW && targetH == origH)
                                ? softBmp
                                : Bitmap.createScaledBitmap(softBmp, targetW, targetH, true);
                            if (scaled != softBmp) {
                                softBmp.recycle();
                            }
                            softBmp = null;

                            Canvas canvas = new Canvas(scaled);
                            Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                            boxPaint.setStyle(Paint.Style.STROKE);
                            boxPaint.setStrokeWidth(2f);
                            boxPaint.setColor(0xE6EF4444);

                            Paint badgeBg = new Paint(Paint.ANTI_ALIAS_FLAG);
                            badgeBg.setStyle(Paint.Style.FILL);
                            badgeBg.setColor(0xE6DC2626);

                            Paint txtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                            txtPaint.setColor(Color.WHITE);
                            txtPaint.setTextSize(15f);
                            txtPaint.setFakeBoldText(true);

                            List<TermonAccessibilityService.NodeSnapshot> snaps = TermonAccessibilityService.lastSnapshots;
                            if (snaps != null) {
                                for (int i = 0; i < snaps.size() && i < 32; i++) {
                                    TermonAccessibilityService.NodeSnapshot s = snaps.get(i);
                                    if (s.bounds == null) continue;
                                    float l = s.bounds.left * scale;
                                    float t = s.bounds.top * scale;
                                    float r = s.bounds.right * scale;
                                    float b = s.bounds.bottom * scale;
                                    canvas.drawRect(l, t, r, b, boxPaint);
                                    String num = String.valueOf(i + 1);
                                    float tw = txtPaint.measureText(num) + 8f;
                                    float bh = 19f;
                                    RectF badge = new RectF(l, Math.max(0f, t - bh), l + tw, Math.max(bh, t));
                                    canvas.drawRoundRect(badge, 4f, 4f, badgeBg);
                                    canvas.drawText(num, badge.left + 4f, badge.bottom - 4f, txtPaint);
                                }
                            }

                            ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
                            scaled.compress(Bitmap.CompressFormat.JPEG, 62, baos);
                            result[0] = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                            if (result[0] != null && !curHash.isEmpty()) {
                                TermonAccessibilityService.cachedFrame = new TermonAccessibilityService.CachedFrame(curHash, result[0], System.currentTimeMillis());
                            }
                        }
                    } catch (OutOfMemoryError oom) {
                        System.gc();
                    } catch (Throwable ignored) {
                    } finally {
                        if (scaled != null && !scaled.isRecycled()) { try { scaled.recycle(); } catch (Throwable ignored) {} }
                        if (softBmp != null && softBmp != scaled && !softBmp.isRecycled()) { try { softBmp.recycle(); } catch (Throwable ignored) {} }
                        if (hwBmp != null && !hwBmp.isRecycled()) { try { hwBmp.recycle(); } catch (Throwable ignored) {} }
                        if (hb != null) {
                            try { hb.close(); } catch (Throwable ignored) {}
                        }
                        if (TermonAccessibilityService.captureGen.get() == myCapGen) TermonAccessibilityService.captureBusy.set(false);
                        latch.countDown();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    if (TermonAccessibilityService.captureGen.get() == myCapGen) TermonAccessibilityService.captureBusy.set(false);
                    latch.countDown();
                }
            });
            submitted = true;
            if (Looper.myLooper() != Looper.getMainLooper()) {
                if (!latch.await(3000L, TimeUnit.MILLISECONDS)) {
                    if (TermonAccessibilityService.captureGen.compareAndSet(myCapGen, myCapGen + 1L)) {
                        TermonAccessibilityService.captureBusy.set(false);
                    }
                }
            } else {
                TermonAccessibilityService.mainHandler.postDelayed(() -> {
                    if (TermonAccessibilityService.captureGen.compareAndSet(myCapGen, myCapGen + 1L)) {
                        TermonAccessibilityService.captureBusy.set(false);
                    }
                }, 3500L);
            }
        } catch (OutOfMemoryError oom) {
            if (!submitted && TermonAccessibilityService.captureGen.get() == myCapGen) TermonAccessibilityService.captureBusy.set(false);
            System.gc();
        } catch (Throwable ignored) {
            if (!submitted && TermonAccessibilityService.captureGen.get() == myCapGen) TermonAccessibilityService.captureBusy.set(false);
        }
        return result[0];
    }

    static boolean dispatchSync(TermonAccessibilityService svc, GestureDescription gd) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!TermonAccessibilityService.gestureBusy.compareAndSet(false, true)) return false;
            final long myGestGen = TermonAccessibilityService.gestureGen.incrementAndGet();
            try {
                boolean sent = svc.dispatchGesture(gd, new AccessibilityService.GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gestureDescription) {
                        if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                    }
                    @Override public void onCancelled(GestureDescription gestureDescription) {
                        if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                    }
                }, null);
                if (!sent) {
                    if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                } else {
                    TermonAccessibilityService.mainHandler.postDelayed(() -> {
                        if (TermonAccessibilityService.gestureGen.compareAndSet(myGestGen, myGestGen + 1L)) {
                            TermonAccessibilityService.gestureBusy.set(false);
                        }
                    }, 3000L);
                }
                return sent;
            } catch (Throwable t) {
                if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                return false;
            }
        }
        if (!TermonAccessibilityService.gestureBusy.compareAndSet(false, true)) {
            try { Thread.sleep(120L); } catch (InterruptedException ignored) {}
            if (!TermonAccessibilityService.gestureBusy.compareAndSet(false, true)) return false;
        }
        final long myGestGen = TermonAccessibilityService.gestureGen.incrementAndGet();
        boolean sent = false;
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = {false};
        try {
            sent = svc.dispatchGesture(gd, new AccessibilityService.GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gestureDescription) {
                    ok[0] = true;
                    if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                    latch.countDown();
                }
                @Override public void onCancelled(GestureDescription gestureDescription) {
                    ok[0] = false;
                    if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                    latch.countDown();
                }
            }, null);
            if (!sent) {
                if (TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
                return false;
            }
        } catch (Throwable t) {
            if (!sent && TermonAccessibilityService.gestureGen.get() == myGestGen) TermonAccessibilityService.gestureBusy.set(false);
            return false;
        }
        boolean completed = false;
        try { completed = latch.await(2500L, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        if (!completed && TermonAccessibilityService.gestureGen.compareAndSet(myGestGen, myGestGen + 1L)) {
            TermonAccessibilityService.gestureBusy.set(false);
        }
        return ok[0];
    }

    public static String readPageWithScroll(int maxScrolls) {
        TermonAccessibilityService svc = TermonAccessibilityService.instanceRef.get();
        if (svc == null || TermonAccessibilityService.isOnSelfApp()) return "Layanan Aksesibilitas belum aktif atau masih berada di aplikasi Termon.";
        if (TermonAccessibilityService.isSensitiveSystemPackage(TermonAccessibilityService.getActivePackage())) {
            return "Layar sistem sensitif diproteksi.";
        }
        int steps = Math.max(1, Math.min(5, maxScrolls));
        java.util.LinkedHashSet<String> lines = new java.util.LinkedHashSet<>();
        String pkg = "";
        for (int s = 0; s < steps; s++) {
            AccessibilityNodeInfo root = TermonAccessibilityService.getActiveRootWithRetry(svc);
            if (root != null) {
                String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                if (TermonAccessibilityService.isSensitiveSystemPackage(rootPkg)) {
                    try { root.recycle(); } catch (Throwable ignored) {}
                    return "Layar sistem sensitif diproteksi.";
                }
                if (pkg.isEmpty() && !rootPkg.isEmpty()) pkg = rootPkg;
                collectVisibleTextNodes(root, lines, 0);
                try { root.recycle(); } catch (Throwable ignored) {}
            }
            if (s < steps - 1) {
                boolean scrolled = TermonAccessibilityService.scrollNative("up");
                if (!scrolled) TermonAccessibilityService.swipeDirection("up");
                try { Thread.sleep(620L); } catch (InterruptedException ignored) {}
            }
        }
        if (lines.isEmpty()) return "Tidak ada teks terbaca di layar.";
        StringBuilder sb = new StringBuilder();
        sb.append("[Halaman ").append(pkg.isEmpty() ? "layar" : pkg).append(" · ").append(steps).append(" scroll]\n");
        int count = 0;
        for (String line : lines) {
            if (sb.length() + line.length() > 5200) {
                sb.append("\n...[teks dipotong]");
                break;
            }
            sb.append("- ").append(line).append('\n');
            count++;
            if (count >= 90) break;
        }
        return sb.toString().trim();
    }

    static void collectVisibleTextNodes(AccessibilityNodeInfo node, java.util.LinkedHashSet<String> out, int depth) {
        if (node == null || depth > 18 || out.size() >= 120) return;
        if (node.isPassword()) return;
        if (node.isVisibleToUser()) {
            CharSequence t = node.getText();
            CharSequence d = node.getContentDescription();
            String s = (t != null && t.length() > 0) ? t.toString().trim() : (d != null ? d.toString().trim() : "");
            if (s.length() >= 3 && s.length() <= 360) {
                String norm = TermonAccessibilityService.redactSensitiveUiText(s.replaceAll("\\s+", " "));
                if (!norm.matches("^[0-9:.,%\\s]+$")) out.add(norm);
            }
        }
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                collectVisibleTextNodes(ch, out, depth + 1);
                try { ch.recycle(); } catch (Throwable ignored) {}
            }
        }
    }
}
