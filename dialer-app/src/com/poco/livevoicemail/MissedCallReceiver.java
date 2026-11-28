package com.poco.livevoicemail;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telecom.TelecomManager;

public class MissedCallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION.equals(intent.getAction())) {
            return;
        }
        int count = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 0);
        String number = intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER);
        VoicemailNotificationHelper.showMissedCallNotification(
                context.getApplicationContext(), count, number);
    }
}
