package com.poco.livevoicemail;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

public class InCallActivity extends Activity
        implements CallSessionManager.UiListener, CallSessionManager.WaveListener {
    public static final String EXTRA_FROM_BANNER = "extra_from_banner";

    private View contentRoot;
    private VoiceWaveView vmWaveView;
    private View pillVmRecording;
    private LinearLayout pillCallRecord;
    private View viewRecDot;
    private TextView tvCallRecLabel;
    private TextView tvCallerName;
    private TextView tvCallerNumber;
    private TextView tvCallStatus;
    private ViewGroup controlsDock;
    private ViewGroup centerStage;
    private LinearLayout layoutVoicemailCard;
    private TextView tvVoicemailPhase;
    private TextView tvVmSubstatus;
    private ScrollView scrollTranscript;
    private TextView tvLiveTranscript;
    private View layoutDtmfContainer;
    private GridLayout layoutDtmfPad;
    private LinearLayout layoutRingingControls;
    private View layoutRingPairButtons;
    private View layoutRingSliderBox;
    private SlideToAnswerView slideToAnswer;
    private LinearLayout layoutActiveControls;
    private LinearLayout layoutVoicemailControls;

    private FrameLayout btnMute;
    private ImageView icMute;
    private FrameLayout btnSpeaker;
    private ImageView icSpeaker;
    private TextView lblSpeaker;
    private FrameLayout btnHold;
    private ImageView icHold;
    private TextView lblHold;
    private FrameLayout btnDtmf;
    private ImageView icDtmf;
    private LinearLayout layoutCallWaiting;
    private TextView tvWaitTitle;
    private TextView tvWaitSub;
    private TextView btnWaitMerge;
    private TextView btnWaitPrimary;
    private TextView btnWaitSecondary;

    private boolean showDtmfPad = false;
    private boolean blurEnabledState = true;
    private String lastTranscript = "";
    private String lastModeKey = "";
    private String lastPhotoTintUri = "";
    private int[] photoTintColors;
    private final Consumer<Boolean> blurEnabledListener = this::applyFrostedGlassState;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                | WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.dimAmount = 0.24f;
        try {
            lp.setBlurBehindRadius(Math.round(34f * getResources().getDisplayMetrics().density));
        } catch (Throwable ignored) {
        }
        getWindow().setAttributes(lp);

        boolean blurEnabled = true;
        try {
            blurEnabled = getWindowManager().isCrossWindowBlurEnabled();
            getWindowManager().addCrossWindowBlurEnabledListener(getMainExecutor(), blurEnabledListener);
        } catch (Throwable ignored) {
        }
        applyFrostedGlassState(blurEnabled);
        setContentView(R.layout.activity_in_call);

        contentRoot = findViewById(R.id.in_call_content_root);
        if (contentRoot != null) {
            final int bL = contentRoot.getPaddingLeft();
            final int bT = contentRoot.getPaddingTop();
            final int bR = contentRoot.getPaddingRight();
            final int bB = contentRoot.getPaddingBottom();
            contentRoot.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(bL + bars.left, bT + bars.top, bR + bars.right, bB + bars.bottom);
                return insets;
            });
        }

        vmWaveView = findViewById(R.id.vm_wave_view);
        pillVmRecording = findViewById(R.id.pill_vm_recording);
        pillCallRecord = findViewById(R.id.pill_call_record);
        viewRecDot = findViewById(R.id.view_rec_dot);
        tvCallRecLabel = findViewById(R.id.tv_call_rec_label);
        tvCallerName = findViewById(R.id.tv_caller_name);
        tvCallerNumber = findViewById(R.id.tv_caller_number);
        tvCallStatus = findViewById(R.id.tv_call_status);
        controlsDock = findViewById(R.id.layout_controls_dock);
        centerStage = findViewById(R.id.layout_center_stage);
        layoutVoicemailCard = findViewById(R.id.layout_voicemail_card);
        tvVoicemailPhase = findViewById(R.id.tv_voicemail_phase);
        tvVmSubstatus = findViewById(R.id.tv_vm_substatus);
        scrollTranscript = findViewById(R.id.scroll_transcript);
        tvLiveTranscript = findViewById(R.id.tv_live_transcript);
        layoutDtmfContainer = findViewById(R.id.layout_dtmf_container);
        layoutDtmfPad = findViewById(R.id.layout_dtmf_pad);
        layoutRingingControls = findViewById(R.id.layout_ringing_controls);
        layoutRingPairButtons = findViewById(R.id.layout_ring_pair_buttons);
        layoutRingSliderBox = findViewById(R.id.layout_ring_slider_box);
        slideToAnswer = findViewById(R.id.slide_to_answer);
        layoutActiveControls = findViewById(R.id.layout_active_controls);
        layoutVoicemailControls = findViewById(R.id.layout_voicemail_controls);

        btnMute = findViewById(R.id.btn_mute);
        icMute = findViewById(R.id.ic_mute);
        btnSpeaker = findViewById(R.id.btn_speaker);
        icSpeaker = findViewById(R.id.ic_speaker);
        lblSpeaker = findViewById(R.id.lbl_speaker);
        btnHold = findViewById(R.id.btn_hold);
        icHold = findViewById(R.id.ic_hold);
        lblHold = findViewById(R.id.lbl_hold);
        btnDtmf = findViewById(R.id.btn_dtmf);
        icDtmf = findViewById(R.id.ic_dtmf);
        layoutCallWaiting = findViewById(R.id.layout_call_waiting);
        tvWaitTitle = findViewById(R.id.tv_wait_title);
        tvWaitSub = findViewById(R.id.tv_wait_sub);
        btnWaitMerge = findViewById(R.id.btn_wait_merge);
        btnWaitPrimary = findViewById(R.id.btn_wait_primary_action);
        btnWaitSecondary = findViewById(R.id.btn_wait_secondary_action);

        setupDtmfPad();
        bindControls();
        overridePendingTransition(0, 0);
        scheduleEntranceAnimation(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        overridePendingTransition(0, 0);
        if (intent != null && intent.getBooleanExtra(EXTRA_FROM_BANNER, false)) {
            scheduleEntranceAnimation(intent);
        }
    }

    private void scheduleEntranceAnimation(Intent intent) {
        if (contentRoot == null) {
            return;
        }
        final boolean fromBanner = intent != null && intent.getBooleanExtra(EXTRA_FROM_BANNER, false);
        contentRoot.setAlpha(0f);
        if (controlsDock != null) {
            controlsDock.setAlpha(0f);
        }
        contentRoot.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (contentRoot.getViewTreeObserver().isAlive()) {
                    contentRoot.getViewTreeObserver().removeOnPreDrawListener(this);
                }
                playEntranceAnimation(fromBanner);
                return true;
            }
        });
    }

    private void playEntranceAnimation(boolean fromBanner) {
        if (contentRoot == null) {
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        PathInterpolator fluidEase = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
        contentRoot.animate().cancel();

        if (fromBanner) {
            contentRoot.setPivotX(contentRoot.getWidth() * 0.5f);
            contentRoot.setPivotY(32f * d);
            contentRoot.setScaleX(0.88f);
            contentRoot.setScaleY(0.68f);
            contentRoot.setTranslationY(-28f * d);
            contentRoot.setAlpha(0f);
            contentRoot.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(300L)
                    .setInterpolator(fluidEase)
                    .start();
            if (controlsDock != null) {
                controlsDock.animate().cancel();
                controlsDock.setTranslationY(-18f * d);
                controlsDock.setAlpha(0f);
                controlsDock.animate()
                        .translationY(0f)
                        .alpha(1f)
                        .setStartDelay(50L)
                        .setDuration(270L)
                        .setInterpolator(fluidEase)
                        .start();
            }
        } else {
            contentRoot.setPivotX(contentRoot.getWidth() * 0.5f);
            contentRoot.setPivotY(contentRoot.getHeight() * 0.45f);
            contentRoot.setScaleX(0.93f);
            contentRoot.setScaleY(0.93f);
            contentRoot.setTranslationY(0f);
            contentRoot.setAlpha(0f);
            contentRoot.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(290L)
                    .setInterpolator(fluidEase)
                    .start();
            if (controlsDock != null) {
                controlsDock.animate().cancel();
                controlsDock.setTranslationY(20f * d);
                controlsDock.setAlpha(0f);
                controlsDock.animate()
                        .translationY(0f)
                        .alpha(1f)
                        .setStartDelay(45L)
                        .setDuration(270L)
                        .setInterpolator(fluidEase)
                        .start();
            }
        }
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, R.anim.in_call_exit_fade);
    }

    private void bindControls() {
        CallSessionManager mgr = CallSessionManager.getInstance();

        View btnRingMsg = findViewById(R.id.btn_ring_message);
        View btnRingTake = findViewById(R.id.btn_ring_take_message);
        View btnRingDecline = findViewById(R.id.btn_ring_decline);
        View btnRingAnswer = findViewById(R.id.btn_ring_answer);
        View btnActiveContacts = findViewById(R.id.btn_active_contacts);
        View btnEndCall = findViewById(R.id.btn_end_call);
        View btnVmEnd = findViewById(R.id.btn_vm_end_call);
        View btnJoin = findViewById(R.id.btn_join_call);
        View btnHideDtmf = findViewById(R.id.btn_hide_dtmf);
        View btnInfo = findViewById(R.id.btn_in_call_info);

        View[] animatedViews = {
                btnRingMsg, btnRingTake, btnRingDecline, btnRingAnswer,
                btnActiveContacts, btnEndCall, btnVmEnd, btnJoin,
                btnMute, btnSpeaker, btnHold, btnDtmf, btnHideDtmf, btnInfo,
                pillCallRecord, btnWaitMerge, btnWaitPrimary, btnWaitSecondary
        };
        for (View v : animatedViews) {
            UiMotion.attachIosPressSpring(v);
        }

        btnRingMsg.setOnClickListener(v -> {
            String num = mgr.getCallerNumber();
            if (num == null || num.isEmpty()) {
                Toast.makeText(this, "No caller number", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + num)));
            } catch (Exception e) {
                Toast.makeText(this, "No SMS app found", Toast.LENGTH_SHORT).show();
            }
        });
        btnRingAnswer.setOnClickListener(v -> mgr.answerNormally());
        if (slideToAnswer != null) {
            slideToAnswer.setOnSlideAnsweredListener(mgr::answerNormally);
        }
        btnRingDecline.setOnClickListener(v -> mgr.declineOrDisconnect());
        btnRingTake.setOnClickListener(v -> mgr.takeMessage());
        btnActiveContacts.setOnClickListener(v -> showInCallContactsDialog());
        btnEndCall.setOnClickListener(v -> mgr.declineOrDisconnect());
        btnVmEnd.setOnClickListener(v -> mgr.declineOrDisconnect());
        btnJoin.setOnClickListener(v -> mgr.joinCall());
        btnMute.setOnClickListener(v -> mgr.toggleMute());
        btnSpeaker.setOnClickListener(v -> handleSpeakerOrAudioRoute());
        btnHold.setOnClickListener(v -> mgr.toggleHold());
        btnDtmf.setOnClickListener(v -> {
            showDtmfPad = !showDtmfPad;
            renderState();
        });
        btnHideDtmf.setOnClickListener(v -> {
            showDtmfPad = false;
            renderState();
        });
        btnInfo.setOnClickListener(v -> showCallInfoDialog());
        pillCallRecord.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            boolean wasRec = mgr.isCallRecording();
            mgr.toggleCallRecording();
            Toast.makeText(this,
                    wasRec ? "Call recording stopped & saved" : "Recording call...",
                    Toast.LENGTH_SHORT).show();
        });
        btnWaitMerge.setOnClickListener(v -> mgr.mergeConferenceCalls());
        btnWaitPrimary.setOnClickListener(v -> mgr.answerSecondaryOrSwap());
        btnWaitSecondary.setOnClickListener(v -> mgr.declineSecondary());
    }

    private void showCallInfoDialog() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        CallAudioState audio = mgr.getCallAudioState();
        String route = "Earpiece";
        if (audio != null) {
            int r = audio.getRoute();
            if (r == CallAudioState.ROUTE_SPEAKER) {
                route = "Speaker";
            } else if (r == CallAudioState.ROUTE_BLUETOOTH) {
                route = "Bluetooth";
            } else if (r == CallAudioState.ROUTE_WIRED_HEADSET) {
                route = "Wired Headset";
            }
        }
        String cnap = mgr.getCallerCnapName();
        boolean hideSensitive = mgr.shouldHideContactSensitiveInfo();
        String info = "Caller: " + mgr.getDisplayName()
                + "\nNumber: " + (hideSensitive ? "Hidden (Contact privacy)"
                : (mgr.getCallerNumber().isEmpty() ? "Hidden" : mgr.getCallerNumber()))
                + (hideSensitive || cnap.isEmpty() ? "" : "\nCarrier SIM Name (CNAP): " + cnap)
                + "\nAudio Route: " + route
                + "\nProximity Sensor Lock: "
                + (LiveVoicemailApp.isProximityScreenOffEnabled(this) ? "Active on Earpiece" : "Off")
                + "\nCall Recording: " + (mgr.isCallRecording()
                ? ("Recording (" + formatElapsed(mgr.getCallRecordingElapsedSec()) + ")")
                : (LiveVoicemailApp.isAutoCallRecordEnabled(this) ? "Auto when answered" : "Manual"))
                + "\nLive Voicemail Phase: " + mgr.getVoicemailPhase().name();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Call Details")
                .setMessage(info)
                .setPositiveButton("Close", null)
                .show();
    }

    private void handleSpeakerOrAudioRoute() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        CallAudioState audio = mgr.getCallAudioState();
        int mask = audio != null ? audio.getSupportedRouteMask() : 0;
        boolean hasBt = (mask & CallAudioState.ROUTE_BLUETOOTH) != 0;
        boolean hasWired = (mask & CallAudioState.ROUTE_WIRED_HEADSET) != 0;
        if (!hasBt && !hasWired) {
            mgr.toggleSpeaker();
            return;
        }

        List<String> labels = new ArrayList<>();
        List<Integer> routes = new ArrayList<>();
        if (hasBt) {
            labels.add("Bluetooth");
            routes.add(CallAudioState.ROUTE_BLUETOOTH);
        }
        if (hasWired) {
            labels.add("Wired Headset");
            routes.add(CallAudioState.ROUTE_WIRED_HEADSET);
        } else {
            labels.add("Phone Earpiece");
            routes.add(CallAudioState.ROUTE_EARPIECE);
        }
        labels.add("Speaker");
        routes.add(CallAudioState.ROUTE_SPEAKER);

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Audio Output")
                .setItems(labels.toArray(new String[0]), (d, which) ->
                        mgr.setAudioRoute(routes.get(which)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showInCallContactsDialog() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant Contacts permission in Settings tab", Toast.LENGTH_SHORT).show();
            return;
        }
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            List<String> names = new ArrayList<>();
            List<String> numbers = new ArrayList<>();
            try (Cursor c = appCtx.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER
                    },
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC LIMIT 120")) {
                while (c != null && c.moveToNext()) {
                    String n = c.getString(0);
                    String num = c.getString(1);
                    if (n != null && num != null && !num.trim().isEmpty()) {
                        names.add(n.trim() + "  ·  " + DialerFormatters.formatPhoneDisplay(num));
                        numbers.add(num.trim());
                    }
                }
            } catch (Exception ignored) {
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (names.isEmpty()) {
                    Toast.makeText(this, "No contacts found", Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Contacts")
                        .setItems(names.toArray(new String[0]), (d, which) -> {
                            String picked = numbers.get(which);
                            ClipboardManager cm = getSystemService(ClipboardManager.class);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("phone", picked));
                                Toast.makeText(this, "Copied " + picked, Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("Close", null)
                        .show();
            });
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        CallSessionManager mgr = CallSessionManager.getInstance();
        mgr.dismissBannerOverlay();
        mgr.addListener(this);
        mgr.addWaveListener(this);
        mgr.refreshProximityState();
        renderState();
    }

    @Override
    protected void onStop() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        mgr.removeListener(this);
        mgr.removeWaveListener(this);
        vmWaveView.setActive(false);
        super.onStop();
    }

    private void applyFrostedGlassState(boolean blurEnabled) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        blurEnabledState = blurEnabled;
        if (photoTintColors != null && photoTintColors.length == 3) {
            int alpha = blurEnabled ? 0x9C : 0xEB;
            int[] adjusted = new int[]{
                    (alpha << 24) | (photoTintColors[0] & 0x00FFFFFF),
                    (Math.min(255, alpha + 14) << 24) | (photoTintColors[1] & 0x00FFFFFF),
                    (Math.min(255, alpha + 28) << 24) | (photoTintColors[2] & 0x00FFFFFF)
            };
            getWindow().setBackgroundDrawable(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, adjusted));
            return;
        }
        getWindow().setBackgroundDrawableResource(
                blurEnabled ? R.drawable.bg_incall_glass_window : R.drawable.bg_incall_glass_fallback);
    }

    private void refreshBackdropTintForPhoto(String photoUri) {
        String target = photoUri != null ? photoUri : "";
        if (target.equals(lastPhotoTintUri)) {
            return;
        }
        lastPhotoTintUri = target;
        if (target.isEmpty()) {
            photoTintColors = null;
            applyFrostedGlassState(blurEnabledState);
            return;
        }
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            Bitmap bmp = DialerFormatters.loadCircularBitmapSync(appCtx, target);
            int[] palette = DialerFormatters.extractFrostedPalette(bmp, 0x9C);
            runOnUiThread(() -> {
                if (target.equals(lastPhotoTintUri)) {
                    photoTintColors = palette;
                    applyFrostedGlassState(blurEnabledState);
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        try {
            getWindowManager().removeCrossWindowBlurEnabledListener(blurEnabledListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public void onSessionUpdated() {
        runOnUiThread(this::renderState);
    }

    @Override
    public void onAudioLevel(float normalizedLevel) {
        vmWaveView.setAmplitude(normalizedLevel);
    }

    private void setupDtmfPad() {
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};
        String[] subs = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", ""};
        float density = getResources().getDisplayMetrics().density;
        int circleSize = (int) (density * 68);

        for (int i = 0; i < keys.length; i++) {
            final char digit = keys[i].charAt(0);
            FrameLayout wrapper = new FrameLayout(this);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = 0;
            lp.height = 0;
            lp.columnSpec = GridLayout.spec(i % 3, 1f);
            lp.rowSpec = GridLayout.spec(i / 3, 1f);
            wrapper.setLayoutParams(lp);

            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setBackgroundResource(R.drawable.bg_ios_glass_circle);
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setLayoutParams(new FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER));

            TextView mainTv = new TextView(this);
            mainTv.setText(keys[i]);
            mainTv.setTextSize(26f);
            mainTv.setTextColor(Color.WHITE);
            mainTv.setGravity(Gravity.CENTER);
            mainTv.setIncludeFontPadding(false);
            cell.addView(mainTv);

            if (!subs[i].isEmpty()) {
                TextView subTv = new TextView(this);
                subTv.setText(subs[i]);
                subTv.setTextSize(9f);
                subTv.setLetterSpacing(0.14f);
                subTv.setTextColor(Color.parseColor("#B3FFFFFF"));
                subTv.setGravity(Gravity.CENTER);
                subTv.setIncludeFontPadding(false);
                cell.addView(subTv);
            }

            UiMotion.attachIosPressSpring(cell, 0.90f, true);
            cell.setOnClickListener(v -> CallSessionManager.getInstance().sendDtmf(digit));
            wrapper.addView(cell);
            layoutDtmfPad.addView(wrapper);
        }
    }

    private void renderState() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        Call call = mgr.getActiveCall();
        if (call == null) {
            finish();
            return;
        }
        if (mgr.getVoicemailPhase() != CallSessionManager.VoicemailPhase.NONE) {
            setShowWhenLocked(false);
            setTurnScreenOn(false);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            finishAndRemoveTask();
            overridePendingTransition(0, android.R.anim.fade_out);
            return;
        }

        String display = mgr.getDisplayName();
        String number = mgr.getCallerNumber();
        String formattedNum = DialerFormatters.formatPhoneDisplay(number);
        String cnap = mgr.getCallerCnapName();
        boolean hideSensitive = mgr.shouldHideContactSensitiveInfo();
        refreshBackdropTintForPhoto(mgr.getCallerPhotoUri());

        StringBuilder subBuilder = new StringBuilder();
        if (!hideSensitive) {
            if (!formattedNum.isEmpty() && !formattedNum.equals(display) && !number.equals(display)) {
                subBuilder.append(formattedNum);
            }
            if (!cnap.isEmpty() && !cnap.equalsIgnoreCase(display)) {
                if (subBuilder.length() > 0) {
                    subBuilder.append(" · ");
                }
                subBuilder.append(cnap);
            }
        }
        tvCallerName.setText(display.equals(number) ? formattedNum : display);
        tvCallerNumber.setText(subBuilder.toString());
        tvCallerNumber.setVisibility(subBuilder.length() == 0 ? View.GONE : View.VISIBLE);

        Call secondary = mgr.getSecondaryCall();
        if (secondary != null) {
            int secState = secondary.getState();
            layoutCallWaiting.setVisibility(View.VISIBLE);
            tvWaitTitle.setText(mgr.getSecondaryLabel());
            if (secState == Call.STATE_RINGING) {
                tvWaitSub.setText("Incoming second call");
                btnWaitMerge.setVisibility(View.GONE);
                btnWaitPrimary.setText("Hold & Accept");
                btnWaitSecondary.setText("Decline");
            } else {
                tvWaitSub.setText(secState == Call.STATE_HOLDING ? "On hold" : "Active second call");
                btnWaitMerge.setVisibility(mgr.canMergeCalls() ? View.VISIBLE : View.GONE);
                btnWaitPrimary.setText("Swap");
                btnWaitSecondary.setText("End");
            }
        } else {
            btnWaitMerge.setVisibility(View.GONE);
            layoutCallWaiting.setVisibility(View.GONE);
        }

        int state = call.getState();
        CallSessionManager.VoicemailPhase vmPhase = mgr.getVoicemailPhase();
        boolean inVoicemail = vmPhase != CallSessionManager.VoicemailPhase.NONE;
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean lockedScreen = km != null && km.isKeyguardLocked();

        String modeKey = inVoicemail ? "VM"
                : (state == Call.STATE_RINGING ? (lockedScreen ? "RING_LOCKED" : "RING")
                : (showDtmfPad ? "DTMF" : "ACTIVE"));
        if (!modeKey.equals(lastModeKey)) {
            TransitionManager.beginDelayedTransition(controlsDock);
            TransitionManager.beginDelayedTransition(centerStage);
            if ("RING_LOCKED".equals(modeKey) && slideToAnswer != null) {
                slideToAnswer.resetSlider();
            }
            lastModeKey = modeKey;
        }

        if (inVoicemail) {
            pillCallRecord.setVisibility(View.GONE);
            viewRecDot.clearAnimation();
            pillVmRecording.setVisibility(View.VISIBLE);
            tvCallStatus.setText("Live Voicemail · " + formatElapsed(mgr.getCallElapsedSec()));
            layoutVoicemailCard.setVisibility(View.VISIBLE);
            layoutDtmfContainer.setVisibility(View.GONE);
            layoutRingingControls.setVisibility(View.GONE);
            layoutActiveControls.setVisibility(View.GONE);
            layoutVoicemailControls.setVisibility(View.VISIBLE);
            tvVmSubstatus.setText(mgr.getTranscriberStatus());

            if (vmPhase == CallSessionManager.VoicemailPhase.RECORDING_REPLY) {
                tvVoicemailPhase.setText("LISTENING · " + mgr.getRemainingRecordSec() + "s");
                vmWaveView.setWaveColor(Color.parseColor("#BF5AF2"));
                vmWaveView.setActive(true);
            } else if (vmPhase == CallSessionManager.VoicemailPhase.PLAYING_GREETING) {
                tvVoicemailPhase.setText("PLAYING GREETING");
                vmWaveView.setWaveColor(Color.parseColor("#0A84FF"));
                vmWaveView.setAmplitude(0.32f);
                vmWaveView.setActive(true);
            } else {
                tvVoicemailPhase.setText("CONNECTING...");
                vmWaveView.setWaveColor(Color.parseColor("#8E8E93"));
                vmWaveView.setActive(false);
            }

            String transcript = mgr.getLiveTranscript();
            String shown = transcript.isEmpty()
                    ? "Caller reply will appear here live..."
                    : transcript;
            if (!shown.equals(lastTranscript)) {
                lastTranscript = shown;
                tvLiveTranscript.setText(shown);
                scrollTranscript.post(() -> scrollTranscript.fullScroll(View.FOCUS_DOWN));
            }
            return;
        }

        pillVmRecording.setVisibility(View.GONE);
        vmWaveView.setActive(false);
        layoutVoicemailCard.setVisibility(View.GONE);
        layoutVoicemailControls.setVisibility(View.GONE);

        if (state == Call.STATE_RINGING) {
            pillCallRecord.setVisibility(View.GONE);
            viewRecDot.clearAnimation();
            tvCallStatus.setText("cellular call");
            layoutDtmfContainer.setVisibility(View.GONE);
            layoutRingingControls.setVisibility(View.VISIBLE);
            if (layoutRingPairButtons != null) {
                layoutRingPairButtons.setVisibility(lockedScreen ? View.GONE : View.VISIBLE);
            }
            if (layoutRingSliderBox != null) {
                layoutRingSliderBox.setVisibility(lockedScreen ? View.VISIBLE : View.GONE);
            }
            layoutActiveControls.setVisibility(View.GONE);
        } else {
            boolean showRecPill = (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING);
            if (showRecPill) {
                pillCallRecord.setVisibility(View.VISIBLE);
                if (mgr.isCallRecording()) {
                    pillCallRecord.setBackgroundResource(R.drawable.bg_ios_pill_rec_active);
                    tvCallRecLabel.setText("REC " + formatElapsed(mgr.getCallRecordingElapsedSec()));
                    if (viewRecDot.getAnimation() == null) {
                        android.view.animation.AlphaAnimation pulse = new android.view.animation.AlphaAnimation(1.0f, 0.28f);
                        pulse.setDuration(650L);
                        pulse.setRepeatMode(android.view.animation.Animation.REVERSE);
                        pulse.setRepeatCount(android.view.animation.Animation.INFINITE);
                        viewRecDot.startAnimation(pulse);
                    }
                } else {
                    pillCallRecord.setBackgroundResource(R.drawable.bg_ios_pill_glass);
                    tvCallRecLabel.setText("Record");
                    viewRecDot.clearAnimation();
                    viewRecDot.setAlpha(1f);
                }
            } else {
                pillCallRecord.setVisibility(View.GONE);
                viewRecDot.clearAnimation();
            }
            tvCallStatus.setText(formatCallState(state, mgr.getCallElapsedSec()));
            layoutRingingControls.setVisibility(View.GONE);
            layoutActiveControls.setVisibility(View.VISIBLE);
            layoutDtmfContainer.setVisibility(showDtmfPad ? View.VISIBLE : View.GONE);

            CallAudioState audioState = mgr.getCallAudioState();
            boolean muted = audioState != null && audioState.isMuted();
            int route = audioState != null ? audioState.getRoute() : CallAudioState.ROUTE_EARPIECE;
            boolean speaker = route == CallAudioState.ROUTE_SPEAKER;
            boolean bt = route == CallAudioState.ROUTE_BLUETOOTH;
            boolean wired = route == CallAudioState.ROUTE_WIRED_HEADSET;
            boolean holding = state == Call.STATE_HOLDING;

            applyGlassToggle(btnMute, icMute, muted);
            applyGlassToggle(btnSpeaker, icSpeaker, speaker || bt);
            lblSpeaker.setText(bt ? "Bluetooth" : (wired ? "Headset" : "Speaker"));
            applyGlassToggle(btnHold, icHold, holding);
            lblHold.setText(holding ? "Resume" : "Hold");
            applyGlassToggle(btnDtmf, icDtmf, showDtmfPad);
        }
    }

    private static void applyGlassToggle(FrameLayout pill, ImageView icon, boolean active) {
        pill.setActivated(active);
        if (active) {
            icon.setColorFilter(Color.parseColor("#111113"));
        } else {
            icon.clearColorFilter();
        }
    }

    private static String formatElapsed(long sec) {
        long m = sec / 60L;
        long s = sec % 60L;
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private static String formatCallState(int state, long elapsedSec) {
        switch (state) {
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING:
                return "calling...";
            case Call.STATE_HOLDING:
                return "on hold";
            case Call.STATE_DISCONNECTING:
            case Call.STATE_DISCONNECTED:
                return "call ended";
            case Call.STATE_ACTIVE:
                return formatElapsed(elapsedSec);
            default:
                return "connecting...";
        }
    }
}
