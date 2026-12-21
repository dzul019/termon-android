package com.ilmi.termon.service;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class TermonNotificationListener extends NotificationListenerService {
    private static volatile WeakReference<TermonNotificationListener> instanceRef = new WeakReference<>(null);
    private static final int MAX_ITEMS = 20;
    private static final Object LOCK = new Object();
    private static final List<NotifItem> RECENT = new ArrayList<>();

    private static final Pattern SENSITIVE_BANK_SEGMENT_PAT = Pattern.compile(
        "(?:^|\\.)(bca|bri|bni|bsi|ovo|dana|jago)(?:\\.|$)"
    );

    private static final String[] SENSITIVE_BANK_PREFIXES = {
        "com.bca",
        "id.co.bri.",
        "ovo.id",
        "id.dana",
        "com.jago.",
        "id.co.bankbsi.",
        "src.com.bni",
        "com.bankmandiri.",
        "id.co.bankmandiri.",
        "id.bmri.livin",
        "com.gojek.app",
        "com.shopee.id"
    };

    private static final String[] SENSITIVE_PKG_TOKENS = {
        "mandiri", "seabank",
        "gopay", "shopeepay", "linkaja", "paypal",
        "bcadigital", "btpn", "cimb", "danamon", "permata", "ocbc",
        "authenticator", "authy", "keepass", "bitwarden", "1password", "lastpass",
        "dashlane", "nordpass", "enpass",
        "com.google.android.gm", "proton", "outlook",
        "messaging", "mms", "sms", "dialer", "telecom", "incallui"
    };

    private static final String[] ALLOWED_MESSAGING_PKGS = {
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.discord",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.instagram.android",
        "jp.naver.line.android",
        "com.slack",
        "com.microsoft.teams",
        "com.google.android.apps.dynamite",
        "com.viber.voip",
        "com.tencent.mm",
        "com.snapchat.android",
        "com.skype.raider"
    };

    private static final Pattern CARD_PATTERN = Pattern.compile(
        "(?<!\\d)(?:(?:\\d{4}[\\s-]){3}\\d{1,7}|\\d{4}[\\s-]\\d{6}[\\s-]\\d{5}|\\d{13,19})(?!\\d)"
    );
    private static final Pattern OTP_AFTER_KW = Pattern.compile(
        "(?i)\\b(otp|kode|code|pin|verif\\w*|cvv|cvc|token|passcode|sandi|auth|2fa)\\b([\\s\\S]{0,48}?)(?<!\\d)(?:\\d{4,8}|\\d{3}[-\\s]\\d{3})(?!\\d)"
    );
    private static final Pattern OTP_BEFORE_KW = Pattern.compile(
        "(?i)\\b(?:\\d{4,8}|\\d{3}[\\s-]\\d{3})\\b([^0-9]{0,64})\\b(otp|kode|code|pin|verif\\w*|cvv|cvc|token|sandi)\\b"
    );
    private static final Pattern CVV_PATTERN = Pattern.compile(
        "(?i)\\b(cvv|cvc)\\b([^0-9\\n]{0,12})\\b\\d{3,4}\\b"
    );

    private static boolean isSensitiveNotificationPackage(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return true;
        String low = pkg.trim().toLowerCase(Locale.ROOT);
        if (SENSITIVE_BANK_SEGMENT_PAT.matcher(low).find()) return true;
        for (String prefix : SENSITIVE_BANK_PREFIXES) {
            if (low.startsWith(prefix)) return true;
        }
        for (String tok : SENSITIVE_PKG_TOKENS) {
            if (low.contains(tok)) return true;
        }
        return false;
    }

    private static boolean isAllowedMessagingPackage(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (isSensitiveNotificationPackage(pkg)) return false;
        String low = pkg.trim().toLowerCase(Locale.ROOT);
        for (String allowed : ALLOWED_MESSAGING_PKGS) {
            if (low.equals(allowed)) return true;
        }
        return false;
    }

    private static String redactSensitiveText(String input) {
        if (input == null || input.isEmpty()) return "";
        String out = com.ilmi.termon.agent.SentinelPolicy.redactSensitiveUrls(input);
        out = CARD_PATTERN.matcher(out).replaceAll("[REDACTED]");
        out = OTP_AFTER_KW.matcher(out).replaceAll("$1$2[REDACTED]");
        out = OTP_BEFORE_KW.matcher(out).replaceAll("[REDACTED]$1$2");
        out = CVV_PATTERN.matcher(out).replaceAll("$1$2[REDACTED]");
        return out;
    }

    public static class NotifItem {
        public final String key;
        public final String pkg;
        public final String title;
        public final String text;
        public final long timeMs;
        public final Notification.Action replyAction;
        public final RemoteInput remoteInput;

        public NotifItem(String key, String pkg, String title, String text, long timeMs, Notification.Action replyAction, RemoteInput remoteInput) {
            this.key = key;
            this.pkg = pkg;
            this.title = title;
            this.text = text;
            this.timeMs = timeMs;
            this.replyAction = replyAction;
            this.remoteInput = remoteInput;
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instanceRef = new WeakReference<>(this);
    }

    @Override
    public void onListenerDisconnected() {
        TermonNotificationListener cur = instanceRef.get();
        if (cur == this) instanceRef.clear();
        super.onListenerDisconnected();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName() != null ? sbn.getPackageName() : "";
        if ("com.ilmi.termon".equals(pkg) || "android".equals(pkg) || isSensitiveNotificationPackage(pkg)) return;
        Notification n = sbn.getNotification();
        if (n.visibility == Notification.VISIBILITY_SECRET || n.visibility == Notification.VISIBILITY_PRIVATE) return;
        Bundle ex = n.extras;
        String title = "";
        String text = "";
        if (ex != null) {
            CharSequence tc = ex.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence tx = ex.getCharSequence(Notification.EXTRA_TEXT);
            if (tc != null) title = redactSensitiveText(tc.toString().trim());
            if (tx != null) text = redactSensitiveText(tx.toString().trim());
        }
        if (title.isEmpty() && text.isEmpty()) return;

        Notification.Action replyAct = null;
        RemoteInput ri = null;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                if (a != null && a.actionIntent != null && a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) {
                    replyAct = a;
                    ri = a.getRemoteInputs()[0];
                    break;
                }
            }
        }
        String notifKey = sbn.getKey() != null ? sbn.getKey() : "";
        synchronized (LOCK) {
            RECENT.add(0, new NotifItem(notifKey, pkg, title, text, System.currentTimeMillis(), replyAct, ri));
            while (RECENT.size() > MAX_ITEMS) {
                RECENT.remove(RECENT.size() - 1);
            }
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        String key = sbn.getKey();
        if (key == null || key.isEmpty()) return;
        synchronized (LOCK) {
            for (int i = RECENT.size() - 1; i >= 0; i--) {
                if (key.equals(RECENT.get(i).key)) {
                    RECENT.remove(i);
                }
            }
        }
    }

    public static boolean isReady() {
        return instanceRef.get() != null;
    }

    public static void openNotificationSettings(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static String listNotifications(String filter) {
        String q = filter != null ? filter.trim().toLowerCase(Locale.ROOT) : "";
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        synchronized (LOCK) {
            for (NotifItem item : RECENT) {
                String hay = (item.pkg + " " + item.title + " " + item.text).toLowerCase(Locale.ROOT);
                if (!q.isEmpty() && !hay.contains(q)) continue;
                sb.append("[").append(sdf.format(new Date(item.timeMs))).append("] ")
                    .append(item.title).append(" (").append(item.pkg).append("): ")
                    .append(item.text);
                if (item.replyAction != null) sb.append(" [bisa dibalas]");
                sb.append("\n");
                count++;
                if (count >= 12) break;
            }
        }
        return count == 0 ? "Belum ada notifikasi masuk yang cocok." : sb.toString().trim();
    }

    public static String replyToNotification(Context ctx, String query, String message) {
        if (ctx == null || query == null || message == null || message.trim().isEmpty()) {
            return "Format: notif_reply <nama_pengirim_atau_app> | <pesan>";
        }
        String q = query.trim();
        if (q.isEmpty()) {
            return "Format: notif_reply <nama_pengirim_atau_app> | <pesan>";
        }
        String qLow = q.toLowerCase(Locale.ROOT);
        NotifItem match = null;
        List<NotifItem> partialMatches = new ArrayList<>();
        synchronized (LOCK) {
            for (NotifItem item : RECENT) {
                if (item.replyAction == null || item.remoteInput == null) continue;
                if (!isAllowedMessagingPackage(item.pkg)) continue;
                if (q.equalsIgnoreCase(item.key)
                    || q.equalsIgnoreCase(item.pkg)
                    || q.equalsIgnoreCase(item.title)) {
                    match = item;
                    break;
                }
            }
            if (match == null) {
                for (NotifItem item : RECENT) {
                    if (item.replyAction == null || item.remoteInput == null) continue;
                    if (!isAllowedMessagingPackage(item.pkg)) continue;
                    String titleLow = item.title != null ? item.title.toLowerCase(Locale.ROOT) : "";
                    String pkgLow = item.pkg != null ? item.pkg.toLowerCase(Locale.ROOT) : "";
                    if (titleLow.contains(qLow) || pkgLow.contains(qLow)) {
                        partialMatches.add(item);
                    }
                }
                if (partialMatches.size() == 1) {
                    match = partialMatches.get(0);
                }
            }
        }
        if (match == null && partialMatches.size() > 1) {
            StringBuilder candidates = new StringBuilder();
            int shown = 0;
            for (NotifItem cand : partialMatches) {
                if (shown > 0) candidates.append(", ");
                candidates.append("'").append(cand.title).append("'");
                shown++;
                if (shown >= 5) break;
            }
            return "Ambigu: ditemukan " + partialMatches.size() + " notifikasi cocok untuk '" + query + "' (" + candidates.toString() + "). Sebutkan judul/nama pengirim persisnya.";
        }
        if (match == null) {
            return "Tidak ditemukan notifikasi dari '" + query + "' yang mendukung balas langsung.";
        }
        try {
            Intent fill = new Intent();
            Bundle bundle = new Bundle();
            bundle.putCharSequence(match.remoteInput.getResultKey(), message.trim());
            RemoteInput.addResultsToIntent(new RemoteInput[]{match.remoteInput}, fill, bundle);
            PendingIntent pi = match.replyAction.actionIntent;
            if (pi == null) {
                return "Notifikasi '" + match.title + "' tidak memiliki aksi balas yang valid.";
            }
            pi.send(ctx, 0, fill);
            return "Berhasil membalas notifikasi '" + match.title + "' dengan: " + message.trim();
        } catch (Throwable e) {
            return "Gagal membalas notifikasi: " + e.getMessage();
        }
    }
}
