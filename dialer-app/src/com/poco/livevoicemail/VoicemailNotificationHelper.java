package com.poco.livevoicemail;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Icon;

public final class VoicemailNotificationHelper {
    private static final String LEGACY_CHANNEL_INCOMING = "incoming_calls";
    public static final String CHANNEL_INCOMING_CALLS = "incoming_calls_v3";
    public static final String CHANNEL_INCOMING_SILENT = "incoming_calls_quiet_v1";
    public static final String CHANNEL_ONGOING_CALLS = "ongoing_calls_v2";
    public static final String CHANNEL_VM_SCREENING = "voicemail_screening_v3";
    public static final String CHANNEL_MISSED_CALLS = "missed_calls_v1";
    public static final String CHANNEL_VOICEMAILS = "new_voicemails_v2";
    public static final int NOTIFICATION_ID_CALL = 1001;
    public static final int NOTIFICATION_ID_MISSED = 1002;
    public static final int NOTIFICATION_ID_VOICEMAIL = 1003;

    private VoicemailNotificationHelper() {}

    public static void ensureChannels(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        try {
            nm.deleteNotificationChannel(LEGACY_CHANNEL_INCOMING);
            nm.deleteNotificationChannel("incoming_calls_v2");
            nm.deleteNotificationChannel("ongoing_calls");
            nm.deleteNotificationChannel("voicemail_screening_v2");
            nm.deleteNotificationChannel("new_voicemails_v1");
        } catch (Exception ignored) {
        }

        // Telecom Ringer handles continuous ringtone and vibration natively;
        // setShowBadge(false) + fullScreenIntent on CallStyle makes unlocked devices
        // convert FSI into a floating Heads-Up Call Banner while silent on channel.
        NotificationChannel incoming = new NotificationChannel(
                CHANNEL_INCOMING_CALLS,
                "Incoming Calls",
                NotificationManager.IMPORTANCE_HIGH
        );
        incoming.setDescription("Incoming call banner and lockscreen controls");
        incoming.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        incoming.setSound(null, null);
        incoming.enableVibration(false);
        incoming.setShowBadge(false);
        nm.createNotificationChannel(incoming);

        NotificationChannel incomingQuiet = new NotificationChannel(
                CHANNEL_INCOMING_SILENT,
                "Incoming Calls (Banner Shade)",
                NotificationManager.IMPORTANCE_LOW
        );
        incomingQuiet.setDescription("Quiet incoming call controls in notification shade while floating banner is active");
        incomingQuiet.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        incomingQuiet.setSound(null, null);
        incomingQuiet.enableVibration(false);
        incomingQuiet.setShowBadge(false);
        nm.createNotificationChannel(incomingQuiet);

        NotificationChannel ongoing = new NotificationChannel(
                CHANNEL_ONGOING_CALLS,
                "Ongoing Calls",
                NotificationManager.IMPORTANCE_LOW
        );
        ongoing.setDescription("Active calls and Live Voicemail status");
        ongoing.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        ongoing.setSound(null, null);
        ongoing.enableVibration(false);
        nm.createNotificationChannel(ongoing);

        NotificationChannel vmScreening = new NotificationChannel(
                CHANNEL_VM_SCREENING,
                "Background Live Voicemail",
                NotificationManager.IMPORTANCE_LOW
        );
        vmScreening.setDescription("Quiet background Live Voicemail status");
        vmScreening.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        vmScreening.setSound(null, null);
        vmScreening.enableVibration(false);
        vmScreening.setShowBadge(false);
        nm.createNotificationChannel(vmScreening);

        NotificationChannel missed = new NotificationChannel(
                CHANNEL_MISSED_CALLS,
                "Missed Calls",
                NotificationManager.IMPORTANCE_DEFAULT
        );
        missed.setDescription("Missed call alerts from Phone");
        missed.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        missed.setShowBadge(true);
        nm.createNotificationChannel(missed);

        NotificationChannel voicemails = new NotificationChannel(
                CHANNEL_VOICEMAILS,
                "New Voicemails",
                NotificationManager.IMPORTANCE_DEFAULT
        );
        voicemails.setDescription("Live Voicemail recordings and transcripts");
        voicemails.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        voicemails.enableVibration(false);
        voicemails.setVibrationPattern(new long[0]);
        voicemails.setSound(null, null);
        voicemails.setShowBadge(true);
        nm.createNotificationChannel(voicemails);
    }

    public static Notification buildIncomingNotification(Context context, String displayName,
                                                         String number, boolean useFullScreen) {
        return buildIncomingNotification(context, displayName, number, useFullScreen, false, !useFullScreen);
    }

    public static Notification buildIncomingNotification(Context context, String displayName,
                                                         String number, boolean useFullScreen,
                                                         boolean quietUpdate) {
        return buildIncomingNotification(context, displayName, number, useFullScreen, quietUpdate, !useFullScreen);
    }

    public static Notification buildIncomingNotification(Context context, String displayName,
                                                         String number, boolean useFullScreen,
                                                         boolean quietUpdate, boolean suppressHeadsUp) {
        return buildIncomingNotification(context, displayName, number, useFullScreen, quietUpdate, suppressHeadsUp, null);
    }

    public static Notification buildIncomingNotification(Context context, String displayName,
                                                         String number, boolean useFullScreen,
                                                         boolean quietUpdate, boolean suppressHeadsUp,
                                                         Bitmap avatar) {
        ensureChannels(context);
        Intent openIntent = new Intent(context, InCallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent fullScreenPi = PendingIntent.getActivity(
                context, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent answerPi = inCallActivityActionIntent(context, CallActionReceiver.ACTION_ANSWER, 11);
        PendingIntent declinePi = actionIntent(context, CallActionReceiver.ACTION_DECLINE, 12);
        PendingIntent takeMsgPi = actionIntent(context, CallActionReceiver.ACTION_TAKE_MESSAGE, 13);

        String title = (displayName != null && !displayName.isEmpty())
                ? displayName
                : (number != null && !number.isEmpty() ? number : "Unknown Caller");
        String subtitle = (number != null && !number.isEmpty() && !number.equals(title))
                ? number
                : "Incoming cellular call";
        Icon personIcon = (avatar != null && !avatar.isRecycled()) ? Icon.createWithBitmap(avatar) : null;

        if (suppressHeadsUp) {
            Notification.Builder silentBuilder = new Notification.Builder(context, CHANNEL_INCOMING_SILENT)
                    .setSmallIcon(R.drawable.ic_call)
                    .setColor(Color.parseColor("#30D158"))
                    .setContentTitle(title)
                    .setContentText(subtitle)
                    .setCategory(Notification.CATEGORY_CALL)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setContentIntent(fullScreenPi)
                    .addAction(new Notification.Action.Builder(null, "Decline", declinePi).build())
                    .addAction(new Notification.Action.Builder(null, "Voicemail", takeMsgPi).build())
                    .addAction(new Notification.Action.Builder(null, "Answer", answerPi).build());
            if (avatar != null && !avatar.isRecycled()) {
                silentBuilder.setLargeIcon(avatar);
            }
            return silentBuilder.build();
        }

        Person.Builder callerBuilder = new Person.Builder()
                .setName(title)
                .setImportant(true);
        if (personIcon != null) {
            callerBuilder.setIcon(personIcon);
        }
        Person caller = callerBuilder.build();

        Notification.CallStyle callStyle = Notification.CallStyle
                .forIncomingCall(caller, declinePi, answerPi)
                .setAnswerButtonColorHint(Color.parseColor("#30D158"))
                .setDeclineButtonColorHint(Color.parseColor("#FF3B30"));

        Notification.Builder builder = new Notification.Builder(context, CHANNEL_INCOMING_CALLS)
                .setSmallIcon(R.drawable.ic_call)
                .setColor(Color.parseColor("#30D158"))
                .setContentTitle(title)
                .setContentText(subtitle)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(quietUpdate)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(fullScreenPi)
                .setStyle(callStyle)
                .addAction(new Notification.Action.Builder(
                        null, "Voicemail", takeMsgPi).build());
        if (useFullScreen) {
            builder.setFullScreenIntent(fullScreenPi, true);
        }

        return builder.build();
    }

    public static Notification buildOngoingNotification(Context context, String displayName,
                                                        String statusText, boolean inVoicemail) {
        return buildOngoingNotification(context, displayName, statusText, inVoicemail, 0L, null);
    }

    public static Notification buildOngoingNotification(Context context, String displayName,
                                                        String statusText, boolean inVoicemail,
                                                        long callConnectedAtMs, Bitmap avatar) {
        ensureChannels(context);
        Intent openIntent = new Intent(context, InCallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                context, 20, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent endPi = actionIntent(context, CallActionReceiver.ACTION_DECLINE, 21);
        String title = displayName != null && !displayName.isEmpty() ? displayName : "Caller";
        Icon personIcon = (avatar != null && !avatar.isRecycled()) ? Icon.createWithBitmap(avatar) : null;

        if (inVoicemail) {
            PendingIntent joinPi = inCallActivityActionIntent(context, CallActionReceiver.ACTION_JOIN_CALL, 22);
            Intent vmTabIntent = new Intent(context, MainDialerActivity.class)
                    .putExtra(MainDialerActivity.EXTRA_OPEN_TAB, 3)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent vmTabPi = PendingIntent.getActivity(
                    context, 23, vmTabIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder vmBuilder = new Notification.Builder(context, CHANNEL_VM_SCREENING)
                    .setSmallIcon(R.drawable.ic_tab_voicemail)
                    .setColor(Color.parseColor("#BF5AF2"))
                    .setContentTitle("Background Voicemail · " + title)
                    .setContentText("Recording silently in background")
                    .setCategory(Notification.CATEGORY_SERVICE)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setContentIntent(vmTabPi)
                    .addAction(new Notification.Action.Builder(null, "Join Call", joinPi).build())
                    .addAction(new Notification.Action.Builder(null, "End", endPi).build());
            if (avatar != null && !avatar.isRecycled()) {
                vmBuilder.setLargeIcon(avatar);
            }
            return vmBuilder.build();
        }

        Person.Builder callerBuilder = new Person.Builder()
                .setName(title)
                .setImportant(true);
        if (personIcon != null) {
            callerBuilder.setIcon(personIcon);
        }
        Person caller = callerBuilder.build();

        Notification.CallStyle callStyle = Notification.CallStyle
                .forOngoingCall(caller, endPi)
                .setDeclineButtonColorHint(Color.parseColor("#FF3B30"));

        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ONGOING_CALLS)
                .setSmallIcon(R.drawable.ic_call)
                .setColor(Color.parseColor("#30D158"))
                .setContentTitle(displayName != null && !displayName.isEmpty() ? displayName : "Active Call")
                .setContentText(statusText)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
                .setStyle(callStyle);
        if (callConnectedAtMs > 0L) {
            builder.setWhen(callConnectedAtMs)
                    .setShowWhen(true)
                    .setUsesChronometer(true);
        }
        return builder.build();
    }

    public static void showMissedCallNotification(Context context, int count, String rawNumber) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        if (count <= 0) {
            nm.cancel(NOTIFICATION_ID_MISSED);
            return;
        }
        ensureChannels(context);
        String number = rawNumber != null ? rawNumber.trim() : "";
        String contact = VoicemailStore.lookupContactName(context, number);
        String cnap = LiveVoicemailApp.lookupCnapName(context, number);

        String who;
        if (contact != null && !contact.isEmpty()) {
            who = contact;
        } else if (!number.isEmpty() && cnap != null && !cnap.isEmpty()) {
            who = number + " · " + cnap;
        } else {
            who = !number.isEmpty() ? number : "Unknown Caller";
        }

        Intent openIntent = new Intent(context, MainDialerActivity.class)
                .putExtra(MainDialerActivity.EXTRA_OPEN_TAB, 0)
                .putExtra(MainDialerActivity.EXTRA_RECENTS_MISSED_ONLY, count > 1)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                context, 30, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(context, CHANNEL_MISSED_CALLS)
                .setSmallIcon(R.drawable.ic_call)
                .setColor(Color.parseColor("#FF3B30"))
                .setContentTitle(count == 1 ? "Missed call" : count + " missed calls")
                .setContentText(count == 1 ? who : "Latest: " + who)
                .setCategory(Notification.CATEGORY_MISSED_CALL)
                .setAutoCancel(true)
                .setNumber(count)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openPi);

        if (!number.isEmpty()) {
            PendingIntent callbackPi = actionIntentWithNumber(
                    context, CallActionReceiver.ACTION_CALLBACK_NUMBER, number, 31);
            Intent smsOpen = new Intent(context, MainDialerActivity.class)
                    .putExtra(MainDialerActivity.EXTRA_SMS_NUMBER, number)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent smsPi = PendingIntent.getActivity(
                    context, 32, smsOpen,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, "Call Back", callbackPi).build());
            builder.addAction(new Notification.Action.Builder(null, "Message", smsPi).build());
        }
        nm.notify(NOTIFICATION_ID_MISSED, builder.build());
    }

    public static void cancelMissedCallNotification(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(NOTIFICATION_ID_MISSED);
        }
    }

    public static void showNewVoicemailNotification(Context context, String displayName,
                                                    String number, String transcript) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        ensureChannels(context);
        String who = (displayName != null && !displayName.isEmpty())
                ? displayName
                : (number != null && !number.isEmpty() ? number : "Unknown Caller");
        String body = (transcript != null && !transcript.trim().isEmpty())
                ? transcript.trim()
                : "New Live Voicemail recorded";

        Intent openIntent = new Intent(context, MainDialerActivity.class)
                .putExtra(MainDialerActivity.EXTRA_OPEN_TAB, 3)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                context, 40, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(context, CHANNEL_VOICEMAILS)
                .setSmallIcon(R.drawable.ic_tab_voicemail)
                .setColor(Color.parseColor("#0A84FF"))
                .setContentTitle("Voicemail from " + who)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
                .build();
        nm.notify(NOTIFICATION_ID_VOICEMAIL, n);
    }

    public static void cancelNewVoicemailNotification(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(NOTIFICATION_ID_VOICEMAIL);
        }
    }

    private static PendingIntent actionIntentWithNumber(Context context, String action,
                                                        String number, int requestCode) {
        Intent intent = new Intent(context, CallActionReceiver.class)
                .setAction(action)
                .putExtra(CallActionReceiver.EXTRA_PHONE_NUMBER, number);
        return PendingIntent.getBroadcast(
                context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent actionIntent(Context context, String action, int requestCode) {
        Intent intent = new Intent(context, CallActionReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(
                context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent inCallActivityActionIntent(Context context, String action, int requestCode) {
        Intent intent = new Intent(context, InCallActivity.class)
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(
                context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
