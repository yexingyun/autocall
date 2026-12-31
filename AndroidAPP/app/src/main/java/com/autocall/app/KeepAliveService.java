package com.autocall.app;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

public final class KeepAliveService extends Service {
    private static final String LOG_TAG = "AutoCall";
    private static final String CHANNEL_ID = "autocall_keep_alive";
    private static final String ACTION_STOP = "com.autocall.app.action.STOP_KEEP_ALIVE";
    private static final int NOTIFICATION_ID = 1001;
    private static final int CONTENT_REQUEST_CODE = 1002;
    private static final int STOP_REQUEST_CODE = 1003;

    public static boolean startIfEnabled(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(
                AutoCallAccessibilityService.PREFERENCES_NAME, Context.MODE_PRIVATE);
        NotificationManager notificationManager =
                context.getSystemService(NotificationManager.class);
        if (!preferences.getBoolean(
                AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false)
                || notificationManager == null
                || !notificationManager.areNotificationsEnabled()) {
            return false;
        }

        try {
            Intent serviceIntent = new Intent(context, KeepAliveService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent);
            } else {
                context.startService(serviceIntent);
            }
            return true;
        } catch (IllegalStateException | SecurityException exception) {
            Log.e(LOG_TAG, "Unable to start the user-enabled foreground service", exception);
            return false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannel();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            getSharedPreferences(
                    AutoCallAccessibilityService.PREFERENCES_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false)
                    .apply();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        SharedPreferences preferences = getSharedPreferences(
                AutoCallAccessibilityService.PREFERENCES_NAME, MODE_PRIVATE);
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (!preferences.getBoolean(
                AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false)
                || notificationManager == null
                || !notificationManager.areNotificationsEnabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (IllegalStateException | SecurityException exception) {
            Log.e(LOG_TAG, "Unable to promote AutoCall to a foreground service", exception);
            preferences.edit()
                    .putBoolean(AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false)
                    .apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        Intent openAppIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openAppPendingIntent = PendingIntent.getActivity(
                this,
                CONTENT_REQUEST_CODE,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, KeepAliveService.class).setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                STOP_REQUEST_CODE,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Action stopAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_launcher_monochrome),
                getString(R.string.keep_alive_stop),
                stopPendingIntent).build();

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(getString(R.string.keep_alive_notification_title))
                .setContentText(getString(R.string.keep_alive_notification_text))
                .setContentIntent(openAppPendingIntent)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .addAction(stopAction)
                .build();
    }

    @SuppressLint("UseRequiresApi")
    @TargetApi(Build.VERSION_CODES.O)
    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.keep_alive_notification_channel),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(
                R.string.keep_alive_notification_channel_description));
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null) {
            notificationManager.createNotificationChannel(channel);
        }
    }
}
