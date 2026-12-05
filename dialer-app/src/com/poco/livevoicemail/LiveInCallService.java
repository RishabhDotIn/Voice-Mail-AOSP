package com.poco.livevoicemail;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;

public class LiveInCallService extends InCallService {
    @Override
    public void onCreate() {
        super.onCreate();
        CallSessionManager.getInstance().init(this);
        CallSessionManager.getInstance().attachService(this);
    }

    @Override
    public void onDestroy() {
        stopCallForeground();
        CallSessionManager.getInstance().detachService(this);
        super.onDestroy();
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);
        CallSessionManager.getInstance().attachService(this);
        CallSessionManager.getInstance().onCallAdded(call);
    }

    @Override
    public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        CallSessionManager.getInstance().onCallRemoved(call);
    }

    @Override
    public void onCallAudioStateChanged(CallAudioState audioState) {
        super.onCallAudioStateChanged(audioState);
        CallSessionManager.getInstance().onCallAudioStateChanged(audioState);
    }

    @Override
    public void onBringToForeground(boolean showDialpad) {
        super.onBringToForeground(showDialpad);
        CallSessionManager.getInstance().launchInCallUi();
    }

    public void showIncomingNotification(String displayName, String number,
                                         boolean useFullScreen, boolean quietUpdate) {
        showIncomingNotification(displayName, number, useFullScreen, quietUpdate, !useFullScreen);
    }

    public void showIncomingNotification(String displayName, String number,
                                         boolean useFullScreen, boolean quietUpdate,
                                         boolean suppressHeadsUp) {
        showIncomingNotification(displayName, number, useFullScreen, quietUpdate, suppressHeadsUp, null);
    }

    public void showIncomingNotification(String displayName, String number,
                                         boolean useFullScreen, boolean quietUpdate,
                                         boolean suppressHeadsUp, Bitmap avatar) {
        Notification notification = VoicemailNotificationHelper
                .buildIncomingNotification(this, displayName, number,
                        useFullScreen, quietUpdate, suppressHeadsUp, avatar);
        startForeground(
                VoicemailNotificationHelper.NOTIFICATION_ID_CALL,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        );
    }

    public void showOngoingNotification(String displayName, String statusText, boolean inVoicemail) {
        showOngoingNotification(displayName, statusText, inVoicemail, 0L, null);
    }

    public void showOngoingNotification(String displayName, String statusText, boolean inVoicemail,
                                        long callConnectedAtMs, Bitmap avatar) {
        Notification notification = VoicemailNotificationHelper
                .buildOngoingNotification(this, displayName, statusText, inVoicemail, callConnectedAtMs, avatar);
        startForeground(
                VoicemailNotificationHelper.NOTIFICATION_ID_CALL,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        );
    }

    public void stopCallForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(VoicemailNotificationHelper.NOTIFICATION_ID_CALL);
        }
    }
}
