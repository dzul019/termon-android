package com.ilmi.termon.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;
import com.ilmi.termon.R;
import com.ilmi.termon.agent.AutonomousTaskRunner;

public class AutonomousTaskService extends Service {
    public static final String ACTION_START = "com.ilmi.termon.action.AUTO_TASK_START";
    public static final String ACTION_UPDATE = "com.ilmi.termon.action.AUTO_TASK_UPDATE";
    public static final String ACTION_STOP = "com.ilmi.termon.action.AUTO_TASK_STOP";
    public static final String EXTRA_STATUS = "extra_status";
    public static final String EXTRA_USER_CANCEL = "extra_user_cancel";
    private static final String CHANNEL_ID = "termon_autonomous_task";
    private static final int NOTIF_ID = 4203;
    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    public static void startTask(Context ctx, String statusText) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx.getApplicationContext(), AutonomousTaskService.class);
            i.setAction(ACTION_START);
            i.putExtra(EXTRA_STATUS, statusText != null ? statusText : "Mode Tugas aktif...");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.getApplicationContext().startForegroundService(i);
            } else {
                ctx.getApplicationContext().startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void updateStatus(Context ctx, String statusText) {
        if (ctx == null || !running) return;
        try {
            Intent i = new Intent(ctx.getApplicationContext(), AutonomousTaskService.class);
            i.setAction(ACTION_UPDATE);
            i.putExtra(EXTRA_STATUS, statusText != null ? statusText : "Mode Tugas berjalan...");
            ctx.getApplicationContext().startService(i);
        } catch (Throwable ignored) {
        }
    }

    public static void stopTask(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx.getApplicationContext(), AutonomousTaskService.class);
            i.setAction(ACTION_STOP);
            ctx.getApplicationContext().startService(i);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        String status = intent != null ? intent.getStringExtra(EXTRA_STATUS) : "Mode Tugas aktif...";
        if (status == null || status.trim().isEmpty()) status = "Mode Tugas aktif...";
        if (ACTION_STOP.equals(action)) {
            boolean userCancel = intent != null && intent.getBooleanExtra(EXTRA_USER_CANCEL, false);
            if (userCancel) {
                AutonomousTaskRunner.requestStop();
            }
            running = false;
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification notification = buildNotification(status);
        if (!running) {
            running = true;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, notification);
            }
        } else {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, notification);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, getString(R.string.autonomous_task_title), NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String statusText) {
        Intent stopIntent = new Intent(this, AutonomousTaskService.class);
        stopIntent.setAction(ACTION_STOP);
        stopIntent.putExtra(EXTRA_USER_CANCEL, true);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent stopPi = PendingIntent.getService(this, 1001, stopIntent, piFlags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.autonomous_task_title))
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.autonomous_task_stop), stopPi)
            .build();
    }
}
