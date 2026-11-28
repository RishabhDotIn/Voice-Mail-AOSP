package com.poco.livevoicemail;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.TelecomManager;

public class CallActionReceiver extends BroadcastReceiver {
    public static final String ACTION_ANSWER = "com.poco.livevoicemail.ACTION_ANSWER";
    public static final String ACTION_DECLINE = "com.poco.livevoicemail.ACTION_DECLINE";
    public static final String ACTION_TAKE_MESSAGE = "com.poco.livevoicemail.ACTION_TAKE_MESSAGE";
    public static final String ACTION_JOIN_CALL = "com.poco.livevoicemail.ACTION_JOIN_CALL";
    public static final String ACTION_CALLBACK_NUMBER = "com.poco.livevoicemail.ACTION_CALLBACK_NUMBER";
    public static final String ACTION_SMS_NUMBER = "com.poco.livevoicemail.ACTION_SMS_NUMBER";
    public static final String EXTRA_PHONE_NUMBER = "extra_phone_number";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        CallSessionManager mgr = CallSessionManager.getInstance();
        switch (intent.getAction()) {
            case ACTION_ANSWER:
                mgr.answerNormally();
                openInCallUi(context);
                break;
            case ACTION_DECLINE:
                mgr.declineOrDisconnect();
                break;
            case ACTION_TAKE_MESSAGE:
                mgr.takeMessage();
                break;
            case ACTION_JOIN_CALL:
                mgr.joinCall();
                openInCallUi(context);
                break;
            case ACTION_CALLBACK_NUMBER:
                clearMissedCalls(context);
                placeCallback(context, intent.getStringExtra(EXTRA_PHONE_NUMBER));
                break;
            case ACTION_SMS_NUMBER:
                clearMissedCalls(context);
                openSms(context, intent.getStringExtra(EXTRA_PHONE_NUMBER));
                break;
            default:
                break;
        }
    }

    private static void clearMissedCalls(Context context) {
        VoicemailNotificationHelper.cancelMissedCallNotification(context);
        TelecomManager tm = context.getSystemService(TelecomManager.class);
        if (tm != null) {
            try {
                tm.cancelMissedCallsNotification();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void placeCallback(Context context, String number) {
        if (number == null || number.trim().isEmpty()) {
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Uri uri = Uri.fromParts("tel", number.trim(), null);
        TelecomManager tm = context.getSystemService(TelecomManager.class);
        if (tm != null) {
            try {
                tm.placeCall(uri, new Bundle());
                return;
            } catch (Throwable ignored) {
            }
        }
        context.startActivity(new Intent(Intent.ACTION_CALL, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static void openSms(Context context, String number) {
        if (number == null || number.trim().isEmpty()) {
            return;
        }
        try {
            context.startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + number.trim()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
        }
    }

    private static void openInCallUi(Context context) {
        Intent ui = new Intent(context, InCallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(ui);
    }
}
