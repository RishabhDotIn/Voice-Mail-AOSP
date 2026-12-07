package com.poco.livevoicemail;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.Vibrator;
import android.provider.Settings;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CallSessionManager {
    public enum VoicemailPhase {
        NONE,
        ANSWERING,
        PLAYING_GREETING,
        RECORDING_REPLY,
        STOPPING
    }

    public interface UiListener {
        void onSessionUpdated();
    }

    public interface WaveListener {
        void onAudioLevel(float normalizedLevel);
    }

    private static final CallSessionManager INSTANCE = new CallSessionManager();

    public static CallSessionManager getInstance() {
        return INSTANCE;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService audioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "voicemail-pipeline");
        t.setDaemon(true);
        return t;
    });
    private final List<UiListener> listeners = new CopyOnWriteArrayList<>();
    private final List<WaveListener> waveListeners = new CopyOnWriteArrayList<>();
    private final PrivilegedAudioBridge audioBridge = new PrivilegedAudioBridge();
    private final PrivilegedAudioBridge callRecordBridge = new PrivilegedAudioBridge();
    private final ExecutorService recordExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "call-recorder");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService hapticExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "voicemail-haptic");
        t.setDaemon(true);
        return t;
    });
    private final CallOverlayBanner overlayBanner = new CallOverlayBanner();
    private static final long DISCONNECT_RESTORE_DELAY_MS = 1500L;

    private Context appContext;
    private InCallService inCallService;
    private Call activeCall;
    private Call secondaryCall;
    private CallAudioState callAudioState;
    private VoicemailPhase voicemailPhase = VoicemailPhase.NONE;
    private String callerNumber = "";
    private String callerName = "";
    private String callerCnapName = "";
    private String callerPhotoUri = "";
    private String cachedAvatarUri = "";
    private volatile Bitmap cachedAvatarBitmap;
    private String liveTranscript = "";
    private String transcriberStatus = "";
    private long callConnectedAtMs = 0L;
    private long recordStartedAtMs = 0L;
    private volatile long activeSessionRecordStartMs = 0L;
    private long lastVmNotifUpdateMs = 0L;
    private int maxRecordSec = 180;
    private String currentSessionId = "";
    private File currentWavFile;
    private LiveTranscriber liveTranscriber;
    private boolean userRequestedJoin = false;
    private volatile float currentAudioLevel = 0.08f;
    private final AtomicBoolean sessionSaved = new AtomicBoolean(false);
    private final AtomicBoolean callRecSaved = new AtomicBoolean(false);
    private volatile boolean callRecordingActive = false;
    private volatile long callRecordingStartedMs = 0L;
    private String callRecordingSessionId = "";
    private File callRecordingWavFile;
    private boolean callWentToVoicemail = false;
    private boolean vmMarkerRecordedForCall = false;
    private boolean autoRecordTriggeredForCall = false;
    private String callDirectionLabel = "Incoming Call";
    private Runnable pendingAutoRecordRunnable;
    private Runnable pendingAutoScreenRunnable;
    private PowerManager.WakeLock proximityWakeLock;
    private volatile boolean overlayMinimizedToNotif = false;
    private volatile long ringStartedElapsedMs = 0L;
    private volatile long lastPowerKeyDownMs = 0L;
    private volatile long lastScreenToggleMs = 0L;
    private volatile boolean powerWatcherActive = false;
    private Process powerKeyWatchProcess;
    private Thread powerKeyWatchThread;
    private BroadcastReceiver screenPowerReceiver;

    private final Runnable ringTimeoutRunnable = () -> {
        if (activeCall != null && activeCall.getState() == Call.STATE_RINGING
                && voicemailPhase == VoicemailPhase.NONE) {
            takeMessage();
        }
    };

    private final Runnable restoreDisconnectVibrateRunnable = () -> {
        if (appContext != null && (activeCall == null || activeCall.getState() == Call.STATE_DISCONNECTED)) {
            restoreDisconnectVibrationNow();
        }
    };

    private final Runnable uiTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (activeCall != null) {
                notifyUpdated();
                mainHandler.postDelayed(this, 500L);
            }
        }
    };

    private final Call.Callback callCallback = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            handleCallStateChanged(call, state);
        }

        @Override
        public void onDetailsChanged(Call call, Call.Details details) {
            if (call == activeCall) {
                updateCallerDetails(details);
                if (call.getState() == Call.STATE_RINGING && overlayBanner.isShowing() && !overlayMinimizedToNotif) {
                    overlayBanner.update(getDisplayName(), buildOverlaySub(), callerPhotoUri);
                }
                updateOngoingNotification();
                notifyUpdated();
            }
        }

        @Override
        public void onChildrenChanged(Call call, List<Call> children) {
            if (call == activeCall) {
                updateOngoingNotification();
                notifyUpdated();
            }
        }
    };

    private final Call.Callback secondaryCallback = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            notifyUpdated();
        }

        @Override
        public void onDetailsChanged(Call call, Call.Details details) {
            cacheSecondaryCnap(details);
            notifyUpdated();
        }
    };

    private CallSessionManager() {}

    public void init(Context context) {
        if (this.appContext == null && context != null) {
            this.appContext = context.getApplicationContext();
        }
    }

    public void attachService(InCallService service) {
        this.inCallService = service;
    }

    public void detachService(InCallService service) {
        if (this.inCallService == service) {
            mainHandler.post(overlayBanner::dismiss);
            this.inCallService = null;
        }
    }

    public void addListener(UiListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(UiListener listener) {
        listeners.remove(listener);
    }

    public void addWaveListener(WaveListener listener) {
        if (listener != null && !waveListeners.contains(listener)) {
            waveListeners.add(listener);
        }
    }

    public void removeWaveListener(WaveListener listener) {
        waveListeners.remove(listener);
    }

    public Call getActiveCall() {
        return activeCall;
    }

    public CallAudioState getCallAudioState() {
        return callAudioState;
    }

    public VoicemailPhase getVoicemailPhase() {
        return voicemailPhase;
    }

    public String getCallerNumber() {
        return callerNumber;
    }

    public String getCallerName() {
        return callerName;
    }

    public String getCallerCnapName() {
        return callerCnapName;
    }

    public String getCallerPhotoUri() {
        return callerPhotoUri;
    }

    public PhoneAccountHandle getActiveAccountHandle() {
        if (activeCall == null || activeCall.getDetails() == null) {
            return null;
        }
        return activeCall.getDetails().getAccountHandle();
    }

    public boolean canMergeCalls() {
        if (activeCall == null || secondaryCall == null) {
            return false;
        }
        int s1 = activeCall.getState();
        int s2 = secondaryCall.getState();
        if (!isSettledCallState(s1) || !isSettledCallState(s2)) {
            return false;
        }
        try {
            Call.Details d = activeCall.getDetails();
            if (d != null && d.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) {
                return true;
            }
            List<Call> conf = activeCall.getConferenceableCalls();
            if (conf != null && conf.contains(secondaryCall)) {
                return true;
            }
            List<Call> secConf = secondaryCall.getConferenceableCalls();
            if (secConf != null && secConf.contains(activeCall)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return (s1 == Call.STATE_ACTIVE || s1 == Call.STATE_HOLDING)
                && (s2 == Call.STATE_ACTIVE || s2 == Call.STATE_HOLDING);
    }

    private static boolean isSettledCallState(int state) {
        return state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING;
    }

    public void mergeConferenceCalls() {
        if (activeCall == null || secondaryCall == null) {
            return;
        }
        try {
            Call.Details d = activeCall.getDetails();
            if (d != null && d.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) {
                activeCall.mergeConference();
                return;
            }
            List<Call> conf = activeCall.getConferenceableCalls();
            if (conf != null && conf.contains(secondaryCall)) {
                activeCall.conference(secondaryCall);
                return;
            }
            activeCall.conference(secondaryCall);
        } catch (Throwable ignored) {
        }
    }

    public Call getSecondaryCall() {
        return secondaryCall;
    }

    public String getSecondaryLabel() {
        return resolveCallDisplayLabel(secondaryCall, "Second Caller");
    }

    private String resolveCallDisplayLabel(Call call, String fallback) {
        if (call == null || call.getDetails() == null) {
            return call == null ? "" : fallback;
        }
        Call.Details d = call.getDetails();
        String name = d.getContactDisplayName();
        if (name != null && !name.trim().isEmpty()) {
            return name.trim();
        }
        String rawNum = d.getHandle() != null ? d.getHandle().getSchemeSpecificPart() : "";
        if (appContext != null && rawNum != null && !rawNum.isEmpty()) {
            String lookedUp = VoicemailStore.lookupContactName(appContext, rawNum);
            if (!lookedUp.isEmpty()) {
                return lookedUp;
            }
        }
        String cnap = d.getCallerDisplayName();
        if (cnap != null && !cnap.trim().isEmpty()) {
            return cnap.trim();
        }
        return (rawNum != null && !rawNum.isEmpty()) ? rawNum : fallback;
    }

    public boolean shouldHideContactSensitiveInfo() {
        return LiveVoicemailApp.shouldHideDetailsForContact(appContext, callerName);
    }

    public String getDisplayName() {
        if (activeCall != null && activeCall.getDetails() != null
                && activeCall.getDetails().hasProperty(Call.Details.PROPERTY_CONFERENCE)) {
            List<Call> children = activeCall.getChildren();
            if (children != null && !children.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (Call child : children) {
                    String lbl = resolveCallDisplayLabel(child, "Caller");
                    if (!lbl.isEmpty()) {
                        names.add(DialerFormatters.formatPhoneDisplay(lbl));
                    }
                }
                if (!names.isEmpty()) {
                    return names.size() <= 2
                            ? String.join(" & ", names)
                            : ("Conference (" + names.size() + ")");
                }
            }
            return "Conference Call";
        }
        if (callerName != null && !callerName.isEmpty()) {
            return callerName;
        }
        if (callerCnapName != null && !callerCnapName.isEmpty()) {
            return callerCnapName;
        }
        return callerNumber != null && !callerNumber.isEmpty() ? callerNumber : "Unknown Caller";
    }

    public String getLiveTranscript() {
        return liveTranscript;
    }

    public String getTranscriberStatus() {
        return transcriberStatus;
    }

    public float getCurrentAudioLevel() {
        return currentAudioLevel;
    }

    public int getRemainingRecordSec() {
        if (voicemailPhase != VoicemailPhase.RECORDING_REPLY || recordStartedAtMs == 0L) {
            return maxRecordSec;
        }
        long elapsed = (System.currentTimeMillis() - recordStartedAtMs) / 1000L;
        return (int) Math.max(0L, maxRecordSec - elapsed);
    }

    public long getCallElapsedSec() {
        if (callConnectedAtMs == 0L) {
            return 0L;
        }
        return Math.max(0L, (System.currentTimeMillis() - callConnectedAtMs) / 1000L);
    }

    public boolean isCallRecording() {
        return callRecordingActive;
    }

    public long getCallRecordingElapsedSec() {
        if (!callRecordingActive || callRecordingStartedMs == 0L) {
            return 0L;
        }
        return Math.max(0L, (System.currentTimeMillis() - callRecordingStartedMs) / 1000L);
    }

    public void toggleCallRecording() {
        if (activeCall == null || voicemailPhase != VoicemailPhase.NONE) {
            return;
        }
        int st = activeCall.getState();
        if (st != Call.STATE_ACTIVE && st != Call.STATE_HOLDING) {
            return;
        }
        if (callRecordingActive) {
            stopCallRecording(true);
        } else {
            startCallRecording();
        }
    }

    private void startCallRecording() {
        if (appContext == null || activeCall == null || callRecordingActive
                || voicemailPhase != VoicemailPhase.NONE) {
            return;
        }
        int st = activeCall.getState();
        if (st != Call.STATE_ACTIVE && st != Call.STATE_HOLDING) {
            return;
        }
        callRecSaved.set(false);
        callRecordBridge.reset();
        callRecordingActive = true;
        callRecordingStartedMs = System.currentTimeMillis();
        callRecordingSessionId = String.valueOf(callRecordingStartedMs);
        callRecordingWavFile = VoicemailStore.createPendingRecordingWavFile(appContext, callRecordingSessionId);

        final Call targetCall = activeCall;
        final Context ctx = appContext;
        final String sessId = callRecordingSessionId;
        final File wavFile = callRecordingWavFile;
        final long startMs = callRecordingStartedMs;
        final String numSnap = callerNumber;
        final String nameSnap = !callerName.isEmpty() ? callerName : callerCnapName;
        final String dirSnap = callDirectionLabel;

        notifyUpdated();
        recordExecutor.execute(() -> {
            callRecordBridge.recordCallAudio(ctx, wavFile, 3600);
            finalizeCallRecording(ctx, sessId, wavFile, startMs, numSnap, nameSnap, dirSnap,
                    !callWentToVoicemail && (activeCall == targetCall || wavFile.exists()));
        });
    }

    private void stopCallRecording(boolean allowSave) {
        if (pendingAutoRecordRunnable != null) {
            mainHandler.removeCallbacks(pendingAutoRecordRunnable);
            pendingAutoRecordRunnable = null;
        }
        if (!callRecordingActive && callRecordingWavFile == null) {
            return;
        }
        final Context ctx = appContext;
        final String sessId = callRecordingSessionId;
        final File wavFile = callRecordingWavFile;
        final long startMs = callRecordingStartedMs;
        final String numSnap = callerNumber;
        final String nameSnap = !callerName.isEmpty() ? callerName : callerCnapName;
        final String dirSnap = callDirectionLabel;

        callRecordingActive = false;
        callRecordingStartedMs = 0L;
        callRecordingSessionId = "";
        callRecordingWavFile = null;
        callRecordBridge.abortAsync();
        notifyUpdated();

        if (ctx != null && wavFile != null) {
            recordExecutor.execute(() ->
                    finalizeCallRecording(ctx, sessId, wavFile, startMs, numSnap, nameSnap, dirSnap, allowSave));
        }
    }

    private void finalizeCallRecording(Context ctx, String sessId, File wavFile, long startMs,
                                       String numSnap, String nameSnap, String dirSnap,
                                       boolean allowSave) {
        if (wavFile == null) {
            return;
        }
        if (!callRecSaved.compareAndSet(false, true)) {
            return;
        }
        boolean wasActiveNow = sessId.equals(callRecordingSessionId);
        if (wasActiveNow) {
            mainHandler.post(() -> {
                callRecordingActive = false;
                callRecordingStartedMs = 0L;
                callRecordingSessionId = "";
                callRecordingWavFile = null;
                notifyUpdated();
            });
        }
        if (allowSave && wavFile.exists() && wavFile.length() > 4000L) {
            int wavDur = VoicemailStore.measureWavDurationSec(wavFile);
            int wallDur = startMs > 0L
                    ? (int) Math.max(1L, Math.round((System.currentTimeMillis() - startMs) / 1000.0))
                    : 0;
            int dur = wavDur > 0 ? wavDur : wallDur;
            if (dur > 0) {
                VoicemailStore.saveRecordingMetadata(
                        ctx, sessId, numSnap, nameSnap, System.currentTimeMillis(), dur, dirSnap, wavFile);
                return;
            }
        }
        if (wavFile.exists()) {
            wavFile.delete();
        }
    }

    public void onCallAdded(Call call) {
        if (call.getParent() != null) {
            return;
        }
        Call.Details addDetails = call.getDetails();
        boolean isConference = addDetails != null
                && addDetails.hasProperty(Call.Details.PROPERTY_CONFERENCE);
        if (activeCall != null && activeCall != call) {
            if (isConference) {
                activeCall.unregisterCallback(callCallback);
                if (secondaryCall != null) {
                    secondaryCall.unregisterCallback(secondaryCallback);
                    secondaryCall = null;
                }
                long preservedConnectMs = callConnectedAtMs;
                activeCall = call;
                callWentToVoicemail = false;
                vmMarkerRecordedForCall = false;
                callDirectionLabel = "Conference Call";
                callerNumber = "";
                callerName = "";
                callerCnapName = "";
                callerPhotoUri = "";
                cachedAvatarUri = "";
                cachedAvatarBitmap = null;
                if (preservedConnectMs == 0L && call.getState() == Call.STATE_ACTIVE) {
                    callConnectedAtMs = System.currentTimeMillis();
                } else {
                    callConnectedAtMs = preservedConnectMs;
                }
                updateCallerDetails(addDetails);
                call.registerCallback(callCallback, mainHandler);
                handleCallStateChanged(call, call.getState());
                return;
            }
            if (secondaryCall == null) {
                secondaryCall = call;
                cacheSecondaryCnap(addDetails);
                call.registerCallback(secondaryCallback, mainHandler);
                notifyUpdated();
            }
            return;
        }
        activeCall = call;
        mainHandler.removeCallbacks(restoreDisconnectVibrateRunnable);
        restoreDisconnectVibrationNow();
        voicemailPhase = VoicemailPhase.NONE;
        userRequestedJoin = false;
        callWentToVoicemail = false;
        vmMarkerRecordedForCall = false;
        autoRecordTriggeredForCall = false;
        overlayMinimizedToNotif = false;
        lastPowerKeyDownMs = 0L;
        lastScreenToggleMs = 0L;
        ringStartedElapsedMs = call.getState() == Call.STATE_RINGING ? SystemClock.elapsedRealtime() : 0L;
        boolean isIncomingDir = call.getState() == Call.STATE_RINGING
                || (addDetails != null && addDetails.getCallDirection() == Call.Details.DIRECTION_INCOMING);
        callDirectionLabel = isConference ? "Conference Call"
                : (isIncomingDir ? "Incoming Call" : "Outgoing Call");
        callerNumber = "";
        callerName = "";
        callerCnapName = "";
        callerPhotoUri = "";
        cachedAvatarUri = "";
        cachedAvatarBitmap = null;
        liveTranscript = "";
        transcriberStatus = "";
        callConnectedAtMs = 0L;
        recordStartedAtMs = 0L;
        activeSessionRecordStartMs = 0L;
        currentAudioLevel = 0.08f;
        sessionSaved.set(false);
        updateCallerDetails(call.getDetails());
        call.registerCallback(callCallback, mainHandler);

        int state = call.getState();
        if (state == Call.STATE_RINGING && appContext != null) {
            if (BlockedCallHelper.isLocalBlockedFast(appContext, callerNumber)) {
                call.reject(false, null);
                return;
            }
            final String numSnap = callerNumber;
            final boolean alreadyKnown = callerName != null && !callerName.isEmpty();
            LiveVoicemailApp.ioExecutor().execute(() -> {
                if (BlockedCallHelper.isBlocked(appContext, numSnap)) {
                    mainHandler.post(() -> {
                        if (activeCall == call && call.getState() == Call.STATE_RINGING) {
                            call.reject(false, null);
                        }
                    });
                    return;
                }
                if (!alreadyKnown
                        && LiveVoicemailApp.isUnknownToVoicemailEnabled(appContext)
                        && !numSnap.isEmpty()
                        && appContext.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                        && VoicemailStore.lookupContactName(appContext, numSnap).isEmpty()) {
                    mainHandler.post(() -> {
                        if (activeCall == call && call.getState() == Call.STATE_RINGING
                                && voicemailPhase == VoicemailPhase.NONE) {
                            silenceRingerOnly();
                            cancelPendingAutoScreen();
                            pendingAutoScreenRunnable = () -> {
                                if (activeCall == call && call.getState() == Call.STATE_RINGING
                                        && voicemailPhase == VoicemailPhase.NONE) {
                                    takeMessage();
                                }
                            };
                            mainHandler.postDelayed(pendingAutoScreenRunnable, 350L);
                        }
                    });
                }
            });
            int timeout = LiveVoicemailApp.getRingTimeoutSec(appContext);
            if (timeout > 0) {
                mainHandler.removeCallbacks(ringTimeoutRunnable);
                mainHandler.postDelayed(ringTimeoutRunnable, timeout * 1000L);
            }
        }

        handleCallStateChanged(call, state);
        mainHandler.removeCallbacks(uiTickRunnable);
        mainHandler.postDelayed(uiTickRunnable, 500L);

        if (shouldLaunchFullScreenOnCallAdd(state)) {
            overlayBanner.dismiss();
            launchInCallUi();
        } else if (state == Call.STATE_RINGING && inCallService != null
                && appContext != null && Settings.canDrawOverlays(appContext)) {
            overlayBanner.show(inCallService, getDisplayName(), buildOverlaySub(), callerPhotoUri);
        }
    }

    private String buildOverlaySub() {
        if (shouldHideContactSensitiveInfo()) {
            return "cellular call";
        }
        String disp = getDisplayName();
        if (callerNumber != null && !callerNumber.isEmpty() && !callerNumber.equals(disp)) {
            return "cellular · " + callerNumber;
        }
        return "cellular call";
    }

    private boolean isDeviceLockedOrSleeping() {
        if (appContext == null) {
            return false;
        }
        KeyguardManager km = appContext.getSystemService(KeyguardManager.class);
        PowerManager pm = appContext.getSystemService(PowerManager.class);
        boolean locked = km != null && km.isKeyguardLocked();
        boolean sleeping = pm != null && !pm.isInteractive();
        return locked || sleeping;
    }

    private boolean shouldSuppressSystemIncomingHun(int callState) {
        if (callState != Call.STATE_RINGING) {
            return true;
        }
        if (overlayMinimizedToNotif) {
            return true;
        }
        if (isDeviceLockedOrSleeping()) {
            return false;
        }
        return shouldLaunchFullScreenOnCallAdd(callState)
                || (appContext != null && Settings.canDrawOverlays(appContext));
    }

    private boolean shouldLaunchFullScreenOnCallAdd(int callState) {
        if (appContext == null) {
            return false;
        }
        if (callState != Call.STATE_RINGING) {
            return true;
        }
        if (!LiveVoicemailApp.isCallBannerWhenUnlocked(appContext)) {
            return true;
        }
        if (LiveVoicemailApp.isAnyUiVisible()) {
            return true;
        }
        return isDeviceLockedOrSleeping();
    }

    public void launchInCallUi() {
        launchInCallUi(false);
    }

    public void launchInCallUi(boolean fromBannerExpand) {
        if (appContext == null || voicemailPhase != VoicemailPhase.NONE) {
            return;
        }
        if (!fromBannerExpand) {
            mainHandler.post(overlayBanner::dismiss);
        }
        Intent ui = new Intent(appContext, InCallActivity.class)
                .putExtra(InCallActivity.EXTRA_FROM_BANNER, fromBannerExpand)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (inCallService != null) {
            try {
                inCallService.startActivity(ui);
                return;
            } catch (Throwable ignored) {
            }
        }
        appContext.startActivity(ui);
    }

    public void minimizeFullScreenToBanner() {
        if (appContext == null || activeCall == null
                || voicemailPhase != VoicemailPhase.NONE || overlayMinimizedToNotif) {
            return;
        }
        int st = activeCall.getState();
        if (st == Call.STATE_RINGING
                || st == Call.STATE_DISCONNECTED
                || st == Call.STATE_DISCONNECTING
                || isDeviceLockedOrSleeping()
                || InCallActivity.isActivityResumed()) {
            return;
        }
        Context hostCtx = inCallService != null ? inCallService : appContext;
        if (!Settings.canDrawOverlays(hostCtx)) {
            return;
        }
        overlayBanner.enterConnectedMode(
                hostCtx, getDisplayName(), buildConnectedOverlaySub(), callerPhotoUri, callAudioState);
        updateOngoingNotification();
    }

    public void onCallRemoved(Call call) {
        if (call == secondaryCall) {
            call.unregisterCallback(secondaryCallback);
            secondaryCall = null;
            notifyUpdated();
            return;
        }
        if (call != activeCall) {
            return;
        }
        mainHandler.removeCallbacks(ringTimeoutRunnable);
        cancelPendingAutoScreen();
        stopPowerRejectWatcher();
        overlayBanner.dismiss();
        call.unregisterCallback(callCallback);
        final boolean wasVoicemailWithoutJoin = callWentToVoicemail && !userRequestedJoin;
        recordVoicemailCallMarkerIfNeeded(call);
        stopCallRecording(!callWentToVoicemail);
        cleanupVoicemailResources(true);
        voicemailPhase = VoicemailPhase.NONE;
        currentAudioLevel = 0.08f;

        Call nextActive = secondaryCall;
        secondaryCall = null;
        if (nextActive != null) {
            nextActive.unregisterCallback(secondaryCallback);
        } else if (inCallService != null) {
            for (Call remaining : inCallService.getCalls()) {
                if (remaining != null && remaining != call && remaining.getParent() == null
                        && remaining.getState() != Call.STATE_DISCONNECTED) {
                    nextActive = remaining;
                    break;
                }
            }
        }

        if (nextActive != null) {
            restoreDisconnectVibrationNow();
            activeCall = nextActive;
            callWentToVoicemail = false;
            vmMarkerRecordedForCall = false;
            autoRecordTriggeredForCall = false;
            Call.Details pDetails = nextActive.getDetails();
            boolean isConf = pDetails != null && pDetails.hasProperty(Call.Details.PROPERTY_CONFERENCE);
            boolean isIncoming = pDetails != null && pDetails.getCallDirection() == Call.Details.DIRECTION_INCOMING;
            callDirectionLabel = isConf ? "Conference Call"
                    : (isIncoming ? "Incoming Call" : "Outgoing Call");
            callerNumber = "";
            callerName = "";
            callerCnapName = "";
            callerPhotoUri = "";
            cachedAvatarUri = "";
            cachedAvatarBitmap = null;
            callConnectedAtMs = nextActive.getState() == Call.STATE_ACTIVE ? System.currentTimeMillis() : 0L;
            updateCallerDetails(pDetails);
            nextActive.registerCallback(callCallback, mainHandler);
            handleCallStateChanged(nextActive, nextActive.getState());
            return;
        }

        mainHandler.removeCallbacks(uiTickRunnable);
        activeCall = null;
        callAudioState = null;
        cachedAvatarUri = "";
        cachedAvatarBitmap = null;
        callConnectedAtMs = 0L;
        recordStartedAtMs = 0L;
        if (wasVoicemailWithoutJoin) {
            scheduleRestoreDisconnectVibrate(DISCONNECT_RESTORE_DELAY_MS);
        } else {
            restoreDisconnectVibrationNow();
        }
        refreshProximityState();
        if (inCallService instanceof LiveInCallService) {
            ((LiveInCallService) inCallService).stopCallForeground();
        }
        notifyUpdated();
    }

    public void onCallAudioStateChanged(CallAudioState state) {
        this.callAudioState = state;
        refreshProximityState();
        notifyUpdated();
    }

    public void answerNormally() {
        mainHandler.removeCallbacks(ringTimeoutRunnable);
        cancelPendingAutoScreen();
        stopPowerRejectWatcher();
        if (activeCall != null && activeCall.getState() == Call.STATE_RINGING) {
            activeCall.answer(VideoProfile.STATE_AUDIO_ONLY);
        }
    }

    public void answerInBanner() {
        mainHandler.removeCallbacks(ringTimeoutRunnable);
        cancelPendingAutoScreen();
        stopPowerRejectWatcher();
        if (activeCall == null || activeCall.getState() != Call.STATE_RINGING) {
            dismissBannerOverlay();
            return;
        }
        overlayMinimizedToNotif = false;
        Context hostCtx = inCallService != null ? inCallService : appContext;
        overlayBanner.enterConnectedMode(
                hostCtx, getDisplayName(), buildConnectedOverlaySub(), callerPhotoUri, callAudioState);
        activeCall.answer(VideoProfile.STATE_AUDIO_ONLY);
    }

    public void minimizeConnectedBannerToNotification() {
        overlayMinimizedToNotif = true;
        updateOngoingNotification();
    }

    public void dismissBannerOverlay() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            overlayBanner.dismiss();
        } else {
            mainHandler.post(overlayBanner::dismiss);
        }
    }

    public void declineOrDisconnect() {
        mainHandler.removeCallbacks(ringTimeoutRunnable);
        cancelPendingAutoScreen();
        stopPowerRejectWatcher();
        if (voicemailPhase != VoicemailPhase.NONE) {
            voicemailPhase = VoicemailPhase.STOPPING;
            audioBridge.abortAsync();
        }
        if (activeCall != null) {
            if (activeCall.getState() == Call.STATE_RINGING) {
                activeCall.reject(false, null);
            } else {
                activeCall.disconnect();
            }
        }
    }

    public void rejectWithMessage(String message) {
        mainHandler.removeCallbacks(ringTimeoutRunnable);
        cancelPendingAutoScreen();
        stopPowerRejectWatcher();
        if (activeCall != null && activeCall.getState() == Call.STATE_RINGING) {
            String msg = message != null ? message.trim() : "";
            activeCall.reject(!msg.isEmpty(), msg.isEmpty() ? null : msg);
        }
    }

    private void cancelPendingAutoScreen() {
        if (pendingAutoScreenRunnable != null) {
            mainHandler.removeCallbacks(pendingAutoScreenRunnable);
            pendingAutoScreenRunnable = null;
        }
    }

    public void silenceRingerAndMinimizeToNotification() {
        overlayMinimizedToNotif = true;
        silenceRingerOnly();
        updateOngoingNotification();
    }

    private void silenceRingerOnly() {
        if (appContext == null) {
            return;
        }
        try {
            TelecomManager tm = appContext.getSystemService(TelecomManager.class);
            if (tm != null) {
                tm.silenceRinger();
            }
        } catch (SecurityException se) {
            audioExecutor.execute(() -> {
                try {
                    new ProcessBuilder("su", "-c", "input keyevent 25").start().waitFor();
                } catch (Exception ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
        try {
            Vibrator vib = appContext.getSystemService(Vibrator.class);
            if (vib != null) {
                vib.cancel();
            }
        } catch (Throwable ignored) {
        }
    }

    public void toggleMute() {
        boolean currentlyMuted = callAudioState != null && callAudioState.isMuted();
        setMicMuted(!currentlyMuted);
    }

    public void toggleHold() {
        if (activeCall == null) {
            return;
        }
        int st = activeCall.getState();
        if (st == Call.STATE_HOLDING) {
            activeCall.unhold();
        } else if (st == Call.STATE_ACTIVE) {
            activeCall.hold();
        }
    }

    public void setAudioRoute(int route) {
        if (inCallService != null) {
            inCallService.setAudioRoute(route);
        }
    }

    public void toggleSpeaker() {
        if (inCallService == null) {
            return;
        }
        int current = callAudioState != null ? callAudioState.getRoute() : CallAudioState.ROUTE_EARPIECE;
        int next = (current == CallAudioState.ROUTE_SPEAKER)
                ? CallAudioState.ROUTE_WIRED_OR_EARPIECE
                : CallAudioState.ROUTE_SPEAKER;
        inCallService.setAudioRoute(next);
    }

    public void answerSecondaryOrSwap() {
        if (secondaryCall != null) {
            int st = secondaryCall.getState();
            if (st == Call.STATE_RINGING) {
                if (activeCall != null && activeCall.getState() == Call.STATE_ACTIVE) {
                    activeCall.hold();
                }
                secondaryCall.answer(VideoProfile.STATE_AUDIO_ONLY);
                return;
            }
            if (st == Call.STATE_HOLDING) {
                secondaryCall.unhold();
                return;
            }
        }
        if (activeCall != null && secondaryCall != null && activeCall.getState() == Call.STATE_HOLDING) {
            activeCall.unhold();
        }
    }

    public void declineSecondary() {
        if (secondaryCall != null) {
            if (secondaryCall.getState() == Call.STATE_RINGING) {
                secondaryCall.reject(false, null);
            } else {
                secondaryCall.disconnect();
            }
        }
    }

    public void sendDtmf(char digit) {
        if (activeCall != null) {
            activeCall.playDtmfTone(digit);
            mainHandler.postDelayed(() -> {
                if (activeCall != null) {
                    activeCall.stopDtmfTone();
                }
            }, 140L);
        }
    }

    public void takeMessage() {
        if (activeCall == null || voicemailPhase != VoicemailPhase.NONE || appContext == null) {
            return;
        }
        mainHandler.removeCallbacks(ringTimeoutRunnable);
        cancelPendingAutoScreen();
        stopPowerRejectWatcher();
        mainHandler.post(overlayBanner::dismiss);
        callWentToVoicemail = true;
        stopCallRecording(false);
        userRequestedJoin = false;
        mainHandler.removeCallbacks(restoreDisconnectVibrateRunnable);
        final Context vmCtx = appContext;
        hapticExecutor.execute(() -> PrivilegedAudioBridge.suppressDisconnectVibrationForVoicemail(vmCtx));
        sessionSaved.set(false);
        voicemailPhase = VoicemailPhase.ANSWERING;
        liveTranscript = "";
        transcriberStatus = "Answering silently for Live Voicemail...";
        currentAudioLevel = 0.14f;
        audioBridge.reset();
        maxRecordSec = LiveVoicemailApp.getMaxRecordSec(appContext);
        currentSessionId = String.valueOf(System.currentTimeMillis());
        currentWavFile = VoicemailStore.createPendingWavFile(appContext, currentSessionId);
        activeSessionRecordStartMs = 0L;

        setMicMuted(true);
        if (activeCall.getState() == Call.STATE_RINGING) {
            activeCall.answer(VideoProfile.STATE_AUDIO_ONLY);
        }
        refreshProximityState();
        updateOngoingNotification();
        notifyUpdated();

        final Call targetCall = activeCall;
        audioExecutor.execute(() -> runVoicemailPipeline(targetCall));
    }

    public void joinCall() {
        if (voicemailPhase == VoicemailPhase.NONE) {
            return;
        }
        userRequestedJoin = true;
        restoreDisconnectVibrationNow();
        voicemailPhase = VoicemailPhase.STOPPING;
        audioBridge.abortAsync();
        if (liveTranscriber != null) {
            liveTranscriber.stop();
        }
        if (appContext != null) {
            audioExecutor.execute(() -> audioBridge.setRxPlaybackMuted(appContext, false));
        }
        setMicMuted(false);
        currentAudioLevel = 0.08f;
        voicemailPhase = VoicemailPhase.NONE;
        refreshProximityState();
        updateOngoingNotification();
        notifyUpdated();
    }

    private void runVoicemailPipeline(Call targetCall) {
        long waitDeadline = System.currentTimeMillis() + 4000L;
        while (System.currentTimeMillis() < waitDeadline) {
            if (userRequestedJoin || activeCall != targetCall
                    || targetCall.getState() == Call.STATE_DISCONNECTED
                    || targetCall.getState() == Call.STATE_DISCONNECTING) {
                finishPipeline(false);
                return;
            }
            if (targetCall.getState() == Call.STATE_ACTIVE && audioBridge.isInCallAudioActive(appContext)) {
                break;
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException ignored) {
                finishPipeline(false);
                return;
            }
        }

        if (userRequestedJoin || activeCall != targetCall || !audioBridge.isInCallAudioActive(appContext)) {
            finishPipeline(false);
            return;
        }

        setMicMuted(true);
        audioBridge.setRxPlaybackMuted(appContext, true);

        mainHandler.post(() -> {
            voicemailPhase = VoicemailPhase.PLAYING_GREETING;
            transcriberStatus = "Playing voicemail greeting · Phone audio muted";
            updateOngoingNotification();
            notifyUpdated();
        });

        GreetingManager.checkAndApplyExpiry(appContext);
        String greetingPcm = GreetingManager.getGreetingPcmPathForCaller(appContext, callerNumber);
        boolean greetingOk = audioBridge.playGreeting(appContext, greetingPcm);
        if (!greetingOk || userRequestedJoin || activeCall != targetCall
                || !audioBridge.isInCallAudioActive(appContext)) {
            finishPipeline(false);
            return;
        }

        final long startedMs = System.currentTimeMillis();
        activeSessionRecordStartMs = startedMs;
        mainHandler.post(() -> {
            voicemailPhase = VoicemailPhase.RECORDING_REPLY;
            recordStartedAtMs = startedMs;
            transcriberStatus = "Listening & transcribing · Phone audio muted";
            updateOngoingNotification();
            notifyUpdated();
        });

        liveTranscriber = new LiveTranscriber(appContext, new LiveTranscriber.Listener() {
            @Override
            public void onTranscriptUpdate(String fullText) {
                mainHandler.post(() -> {
                    liveTranscript = fullText;
                    notifyUpdated();
                });
            }

            @Override
            public void onTranscriberStatus(String status) {
                mainHandler.post(() -> {
                    transcriberStatus = status;
                    notifyUpdated();
                });
            }
        });
        liveTranscriber.start(16000, 1, LiveVoicemailApp.getTranscriptLang(appContext));

        int recResult = audioBridge.recordDownlink(
                appContext,
                currentWavFile,
                maxRecordSec,
                liveTranscriber,
                this::dispatchAudioLevel
        );

        boolean shouldDisconnectAfterLimit = !userRequestedJoin && activeCall == targetCall
                && targetCall.getState() == Call.STATE_ACTIVE && recResult == 0;
        finishPipeline(true);
        if (shouldDisconnectAfterLimit) {
            mainHandler.post(() -> {
                if (activeCall == targetCall && targetCall.getState() == Call.STATE_ACTIVE) {
                    targetCall.disconnect();
                }
            });
        }
    }

    private void dispatchAudioLevel(float level) {
        currentAudioLevel = level;
        if (waveListeners.isEmpty()) {
            return;
        }
        mainHandler.post(() -> {
            for (WaveListener wl : waveListeners) {
                wl.onAudioLevel(level);
            }
        });
    }

    private void finishPipeline(boolean allowSave) {
        if (appContext != null) {
            audioBridge.setRxPlaybackMuted(appContext, false);
        }
        if (liveTranscriber != null) {
            liveTranscriber.stopAndAwaitFinal(1600L);
            String t = liveTranscriber.getFinalTranscript();
            if (!t.isEmpty()) {
                liveTranscript = t;
            }
            liveTranscriber = null;
        }
        if (currentWavFile != null && currentWavFile.exists()) {
            if (allowSave && appContext != null && currentWavFile.length() > 44
                    && sessionSaved.compareAndSet(false, true)) {
                int wavDuration = VoicemailStore.measureWavDurationSec(currentWavFile);
                int wallDuration = activeSessionRecordStartMs > 0
                        ? (int) Math.max(1L, Math.round((System.currentTimeMillis() - activeSessionRecordStartMs) / 1000.0))
                        : 0;
                int duration = wavDuration > 0 ? wavDuration : wallDuration;
                String shownName = !callerName.isEmpty() ? callerName : callerCnapName;
                VoicemailStore.saveMetadata(appContext, currentSessionId, callerNumber, shownName,
                        System.currentTimeMillis(), duration, liveTranscript, currentWavFile);
                if (!userRequestedJoin) {
                    VoicemailNotificationHelper.showNewVoicemailNotification(
                            appContext, shownName, callerNumber, liveTranscript);
                }
            } else if (!sessionSaved.get() && currentWavFile.length() <= 44) {
                currentWavFile.delete();
            }
        }
        currentAudioLevel = 0.08f;
        mainHandler.post(() -> {
            if (userRequestedJoin || activeCall == null) {
                setMicMuted(false);
            }
            if (!userRequestedJoin && activeCall == null) {
                voicemailPhase = VoicemailPhase.NONE;
            }
            notifyUpdated();
        });
    }

    private void cleanupVoicemailResources(boolean saveIfRecorded) {
        audioBridge.abortAsync();
        if (appContext != null) {
            audioExecutor.execute(() -> {
                audioBridge.setRxPlaybackMuted(appContext, false);
                finishPipeline(saveIfRecorded);
            });
        }
        setMicMuted(false);
    }

    private void handleCallStateChanged(Call call, int state) {
        if (state == Call.STATE_RINGING && voicemailPhase == VoicemailPhase.NONE) {
            if (ringStartedElapsedMs == 0L) {
                ringStartedElapsedMs = SystemClock.elapsedRealtime();
            }
            startPowerRejectWatcher();
        } else {
            stopPowerRejectWatcher();
        }
        if (state != Call.STATE_RINGING) {
            boolean keepConnectedBanner = overlayBanner.isShowing()
                    && overlayBanner.isConnectedMode()
                    && voicemailPhase == VoicemailPhase.NONE
                    && (state == Call.STATE_ACTIVE
                    || state == Call.STATE_HOLDING
                    || state == Call.STATE_CONNECTING
                    || state == Call.STATE_DIALING);
            if (!keepConnectedBanner) {
                overlayBanner.dismiss();
            }
        }
        if (state == Call.STATE_ACTIVE && callConnectedAtMs == 0L) {
            callConnectedAtMs = System.currentTimeMillis();
            mainHandler.removeCallbacks(ringTimeoutRunnable);
            if (!autoRecordTriggeredForCall && !callWentToVoicemail
                    && voicemailPhase == VoicemailPhase.NONE
                    && appContext != null && LiveVoicemailApp.isAutoCallRecordEnabled(appContext)) {
                autoRecordTriggeredForCall = true;
                if (pendingAutoRecordRunnable != null) {
                    mainHandler.removeCallbacks(pendingAutoRecordRunnable);
                }
                pendingAutoRecordRunnable = () -> {
                    if (activeCall == call
                            && activeCall.getState() == Call.STATE_ACTIVE
                            && !callWentToVoicemail
                            && voicemailPhase == VoicemailPhase.NONE
                            && !callRecordingActive) {
                        startCallRecording();
                    }
                };
                mainHandler.postDelayed(pendingAutoRecordRunnable, 450L);
            }
        }
        if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
            mainHandler.removeCallbacks(ringTimeoutRunnable);
            stopCallRecording(!callWentToVoicemail);
            if (voicemailPhase != VoicemailPhase.NONE) {
                voicemailPhase = VoicemailPhase.STOPPING;
                audioBridge.abortAsync();
                if (appContext != null) {
                    audioExecutor.execute(() -> audioBridge.setRxPlaybackMuted(appContext, false));
                }
            }
            setMicMuted(false);
            if (state == Call.STATE_DISCONNECTED && callWentToVoicemail && !userRequestedJoin) {
                recordVoicemailCallMarkerIfNeeded(call);
                scheduleRestoreDisconnectVibrate(DISCONNECT_RESTORE_DELAY_MS);
            }
        }
        updateOngoingNotification();
        refreshProximityState();
        notifyUpdated();
    }

    private void recordVoicemailCallMarkerIfNeeded(Call call) {
        if (!callWentToVoicemail || userRequestedJoin || vmMarkerRecordedForCall || appContext == null) {
            return;
        }
        Call.Details d = call != null ? call.getDetails() : null;
        if (d != null && d.getCallDirection() == Call.Details.DIRECTION_OUTGOING) {
            return;
        }
        vmMarkerRecordedForCall = true;
        long creationMs = 0L;
        if (d != null) {
            try {
                creationMs = d.getCreationTimeMillis();
            } catch (Throwable ignored) {
            }
        }
        long nowMs = System.currentTimeMillis();
        long startMs = creationMs > 0L ? creationMs
                : (callConnectedAtMs > 0L ? callConnectedAtMs : nowMs);
        LiveVoicemailApp.recordVoicemailCallMarker(appContext, callerNumber, startMs, nowMs);
    }

    private void scheduleRestoreDisconnectVibrate(long delayMs) {
        mainHandler.removeCallbacks(restoreDisconnectVibrateRunnable);
        mainHandler.postDelayed(restoreDisconnectVibrateRunnable, delayMs);
    }

    private void restoreDisconnectVibrationNow() {
        mainHandler.removeCallbacks(restoreDisconnectVibrateRunnable);
        if (appContext != null) {
            final Context ctx = appContext;
            hapticExecutor.execute(() -> PrivilegedAudioBridge.restoreDisconnectVibrationIfPending(ctx));
        }
    }

    private synchronized void startPowerRejectWatcher() {
        if (powerWatcherActive || appContext == null) {
            return;
        }
        powerWatcherActive = true;

        if (screenPowerReceiver == null) {
            screenPowerReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    if (!powerWatcherActive || activeCall == null
                            || activeCall.getState() != Call.STATE_RINGING
                            || voicemailPhase != VoicemailPhase.NONE) {
                        return;
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (now - ringStartedElapsedMs < 650L) {
                        return;
                    }
                    long prev = lastScreenToggleMs;
                    if (prev > 0L && (now - prev) >= 90L && (now - prev) <= 1100L) {
                        stopPowerRejectWatcher();
                        mainHandler.post(CallSessionManager.this::declineOrDisconnect);
                    } else {
                        lastScreenToggleMs = now;
                    }
                }
            };
            try {
                IntentFilter filter = new IntentFilter();
                filter.addAction(Intent.ACTION_SCREEN_OFF);
                filter.addAction(Intent.ACTION_SCREEN_ON);
                appContext.registerReceiver(screenPowerReceiver, filter);
            } catch (Throwable ignored) {
                screenPowerReceiver = null;
            }
        }

        powerKeyWatchThread = new Thread(() -> {
            Process proc = null;
            try {
                proc = new ProcessBuilder("su", "-c", "getevent -lq")
                        .redirectErrorStream(true)
                        .start();
                powerKeyWatchProcess = proc;
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while (powerWatcherActive && (line = br.readLine()) != null) {
                        if (line.contains("KEY_POWER") && line.contains("DOWN")) {
                            long now = SystemClock.elapsedRealtime();
                            if (now - ringStartedElapsedMs < 350L) {
                                continue;
                            }
                            long prev = lastPowerKeyDownMs;
                            if (prev == 0L || (now - prev) > 950L) {
                                lastPowerKeyDownMs = now;
                            } else if ((now - prev) >= 100L) {
                                lastPowerKeyDownMs = 0L;
                                stopPowerRejectWatcher();
                                mainHandler.post(this::declineOrDisconnect);
                                break;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (proc != null) {
                    proc.destroyForcibly();
                }
                if (powerKeyWatchProcess == proc) {
                    powerKeyWatchProcess = null;
                }
            }
        }, "power-reject-watch");
        powerKeyWatchThread.setDaemon(true);
        powerKeyWatchThread.start();
    }

    private synchronized void stopPowerRejectWatcher() {
        powerWatcherActive = false;
        if (powerKeyWatchProcess != null) {
            try {
                powerKeyWatchProcess.destroyForcibly();
            } catch (Throwable ignored) {
            }
            powerKeyWatchProcess = null;
        }
        if (powerKeyWatchThread != null) {
            powerKeyWatchThread.interrupt();
            powerKeyWatchThread = null;
        }
        if (screenPowerReceiver != null && appContext != null) {
            try {
                appContext.unregisterReceiver(screenPowerReceiver);
            } catch (Throwable ignored) {
            }
            screenPowerReceiver = null;
        }
    }

    public void refreshProximityState() {
        if (appContext == null) {
            return;
        }
        int callState = activeCall != null ? activeCall.getState() : Call.STATE_DISCONNECTED;
        boolean offHook = activeCall != null && (
                callState == Call.STATE_DIALING
                || callState == Call.STATE_CONNECTING
                || callState == Call.STATE_ACTIVE
                || callState == Call.STATE_HOLDING);
        boolean earpieceRoute = (callAudioState == null)
                || (callAudioState.getRoute() == CallAudioState.ROUTE_EARPIECE);
        boolean wantProx = LiveVoicemailApp.isProximityScreenOffEnabled(appContext)
                && offHook
                && earpieceRoute
                && voicemailPhase == VoicemailPhase.NONE;

        try {
            if (wantProx) {
                if (proximityWakeLock == null) {
                    PowerManager pm = appContext.getSystemService(PowerManager.class);
                    if (pm != null && pm.isWakeLockLevelSupported(
                            PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                        proximityWakeLock = pm.newWakeLock(
                                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                                "com.poco.livevoicemail:ProximitySensor");
                        proximityWakeLock.setReferenceCounted(false);
                    }
                }
                if (proximityWakeLock != null && !proximityWakeLock.isHeld()) {
                    proximityWakeLock.acquire();
                }
            } else if (proximityWakeLock != null && proximityWakeLock.isHeld()) {
                boolean waitForFar = (activeCall == null
                        || callState == Call.STATE_DISCONNECTED
                        || callState == Call.STATE_DISCONNECTING);
                if (waitForFar) {
                    proximityWakeLock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY);
                } else {
                    proximityWakeLock.release();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private Bitmap getCachedAvatarBitmap() {
        if (!callerPhotoUri.isEmpty()
                && callerPhotoUri.equals(cachedAvatarUri)
                && cachedAvatarBitmap != null
                && !cachedAvatarBitmap.isRecycled()) {
            return cachedAvatarBitmap;
        }
        return null;
    }

    private void updateOngoingNotification() {
        if (!(inCallService instanceof LiveInCallService) || activeCall == null) {
            return;
        }
        LiveInCallService service = (LiveInCallService) inCallService;
        int state = activeCall.getState();
        Bitmap avatar = getCachedAvatarBitmap();
        if (state == Call.STATE_RINGING) {
            boolean useFullScreen = !overlayMinimizedToNotif && shouldLaunchFullScreenOnCallAdd(state);
            boolean suppressHun = shouldSuppressSystemIncomingHun(state);
            String notifNumber = shouldHideContactSensitiveInfo() ? "" : callerNumber;
            service.showIncomingNotification(
                    getDisplayName(), notifNumber, useFullScreen, overlayMinimizedToNotif, suppressHun, avatar);
        } else if (state != Call.STATE_DISCONNECTED) {
            boolean inVm = voicemailPhase != VoicemailPhase.NONE;
            String text = inVm
                    ? "Voicemail screening in background · Audio & mic muted"
                    : "Call in progress";
            long connectedMs = (state == Call.STATE_ACTIVE && !inVm) ? callConnectedAtMs : 0L;
            service.showOngoingNotification(getDisplayName(), text, inVm, connectedMs, avatar);
        }
    }

    private void updateCallerDetails(Call.Details details) {
        if (details == null) {
            return;
        }
        Uri handle = details.getHandle();
        String newNumber = handle != null ? handle.getSchemeSpecificPart() : "";
        if (!newNumber.isEmpty()) {
            callerNumber = newNumber;
        }

        String rawCnap = details.getCallerDisplayName();
        if (rawCnap != null) {
            String trimmedCnap = rawCnap.trim();
            if (!trimmedCnap.isEmpty() && !trimmedCnap.equals(callerNumber)) {
                callerCnapName = trimmedCnap;
                if (appContext != null) {
                    LiveVoicemailApp.saveCnapName(appContext, callerNumber, callerCnapName);
                }
            }
        }
        if ((callerCnapName == null || callerCnapName.isEmpty()) && appContext != null) {
            callerCnapName = LiveVoicemailApp.lookupCnapName(appContext, callerNumber);
        }

        String contact = details.getContactDisplayName();
        if ((contact == null || contact.isEmpty()) && appContext != null) {
            contact = VoicemailStore.lookupContactName(appContext, callerNumber);
        }
        callerName = contact != null ? contact.trim() : "";
        if (appContext != null && !callerNumber.isEmpty() && callerPhotoUri.isEmpty()) {
            final Context ctx = appContext;
            final String numSnap = callerNumber;
            LiveVoicemailApp.ioExecutor().execute(() -> {
                String uri = DialerFormatters.lookupPhotoUri(ctx, numSnap);
                if (!uri.isEmpty() && numSnap.equals(callerNumber)) {
                    Bitmap bmp = DialerFormatters.loadCircularBitmapSync(ctx, uri);
                    callerPhotoUri = uri;
                    cachedAvatarUri = uri;
                    cachedAvatarBitmap = bmp;
                    mainHandler.post(() -> {
                        if (activeCall != null && overlayBanner.isShowing() && !overlayMinimizedToNotif) {
                            overlayBanner.update(getDisplayName(), buildOverlaySub(), callerPhotoUri);
                        }
                        updateOngoingNotification();
                        notifyUpdated();
                    });
                }
            });
        }
    }

    private void cacheSecondaryCnap(Call.Details details) {
        if (details == null || appContext == null) {
            return;
        }
        Uri handle = details.getHandle();
        String num = handle != null ? handle.getSchemeSpecificPart() : "";
        String cnap = details.getCallerDisplayName();
        if (!num.isEmpty() && cnap != null && !cnap.trim().isEmpty()) {
            LiveVoicemailApp.saveCnapName(appContext, num, cnap.trim());
        }
    }

    private void setMicMuted(boolean muted) {
        if (inCallService != null) {
            try {
                inCallService.setMuted(muted);
            } catch (Exception ignored) {
            }
        }
        if (appContext != null) {
            AudioManager am = appContext.getSystemService(AudioManager.class);
            if (am != null) {
                try {
                    am.setMicrophoneMute(muted);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String buildConnectedOverlaySub() {
        String base = buildOverlaySub();
        if (activeCall == null) {
            return base;
        }
        int st = activeCall.getState();
        if (secondaryCall != null && secondaryCall.getState() == Call.STATE_RINGING) {
            return "Call waiting · " + getSecondaryLabel();
        }
        if (st == Call.STATE_HOLDING) {
            return "on hold · " + base;
        }
        if (st == Call.STATE_ACTIVE && callConnectedAtMs > 0L) {
            return UiMotion.formatDurationClock((int) getCallElapsedSec()) + " · " + base;
        }
        if (st == Call.STATE_DIALING || st == Call.STATE_CONNECTING) {
            return "connecting... · " + base;
        }
        return base;
    }

    private void updateConnectedOverlayIfNeeded() {
        if (overlayBanner.isShowing() && overlayBanner.isConnectedMode()) {
            Runnable task = () -> {
                if (overlayBanner.isShowing() && overlayBanner.isConnectedMode()
                        && activeCall != null && voicemailPhase == VoicemailPhase.NONE) {
                    overlayBanner.updateConnectedState(
                            getDisplayName(), buildConnectedOverlaySub(), callerPhotoUri, callAudioState);
                }
            };
            if (Looper.myLooper() == Looper.getMainLooper()) {
                task.run();
            } else {
                mainHandler.post(task);
            }
        }
    }

    private void notifyUpdated() {
        updateConnectedOverlayIfNeeded();
        for (UiListener listener : listeners) {
            listener.onSessionUpdated();
        }
    }
}
