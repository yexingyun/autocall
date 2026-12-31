package com.autocall.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

public final class BootCompletedReceiver extends BroadcastReceiver {
    private static final String LOG_TAG = "AutoCall";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }

        SharedPreferences preferences = context.getSharedPreferences(
                AutoCallAccessibilityService.PREFERENCES_NAME, Context.MODE_PRIVATE);
        if (!preferences.getBoolean(
                AutoCallAccessibilityService.KEY_KEEP_ALIVE_ENABLED, false)) {
            return;
        }

        if (!KeepAliveService.startIfEnabled(context)) {
            Log.w(LOG_TAG, "Could not restore the opted-in foreground service after boot.");
        }
    }
}
