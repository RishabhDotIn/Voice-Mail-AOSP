package com.poco.livevoicemail;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.telecom.Call;
import android.telecom.CallScreeningService;

/**
 * Screens incoming calls via Telecom's {@link CallScreeningService} contract: rejects blocked
 * callers and silently mutes unknown unsaved callers when auto-voicemail screening is enabled.
 */
public class LiveCallScreeningService extends CallScreeningService {
    @Override
    public void onScreenCall(Call.Details details) {
        if (details == null || details.getCallDirection() != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, new CallResponse.Builder().build());
            return;
        }
        Uri handle = details.getHandle();
        final String number = handle != null ? handle.getSchemeSpecificPart() : "";
        final Context appCtx = getApplicationContext();

        LiveVoicemailApp.ioExecutor().execute(() -> {
            CallResponse.Builder resp = new CallResponse.Builder();
            if (BlockedCallHelper.isBlocked(appCtx, number)) {
                resp.setDisallowCall(true)
                        .setRejectCall(true)
                        .setSkipCallLog(false)
                        .setSkipNotification(true);
            } else if (LiveVoicemailApp.isUnknownToVoicemailEnabled(appCtx)
                    && number != null && !number.trim().isEmpty()
                    && appCtx.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED
                    && VoicemailStore.lookupContactName(appCtx, number).isEmpty()) {
                resp.setSilenceCall(true);
            }
            try {
                respondToCall(details, resp.build());
            } catch (Throwable ignored) {
            }
        });
    }
}
