package com.poco.livevoicemail;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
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
    private static volatile boolean activityResumed = false;

    public static boolean isActivityResumed() {
        return activityResumed;
    }

    private View contentRoot;
    private View spacerHeroTop;
    private VoiceWaveView vmWaveView;
    private View pillVmRecording;
    private LinearLayout pillCallRecord;
    private View viewRecDot;
    private TextView tvCallRecLabel;
    private TextView tvCallerName;
    private TextView tvCallerNumber;
    private TextView tvCallStatus;
    private View layoutInCallAvatar;
    private TextView tvInCallAvatar;
    private ImageView ivInCallAvatar;
    private TextView tvDtmfEntered;
    private View layoutActiveRowTop;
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
    private TextView lblDtmf;
    private LinearLayout layoutCallWaiting;
    private TextView tvWaitTitle;
    private TextView tvWaitSub;
    private TextView btnWaitMerge;
    private TextView btnWaitPrimary;
    private TextView btnWaitSecondary;

    private boolean showDtmfPad = false;
    private boolean dtmfAnimatingOut = false;
    private boolean blurEnabledState = true;
    private String lastTranscript = "";
    private String lastModeKey = "";
    private String lastPhotoTintUri = "";
    private int[] photoTintColors;
    private final StringBuilder dtmfBuffer = new StringBuilder();
    private BroadcastReceiver userPresentReceiver;
    private final Consumer<Boolean> blurEnabledListener = this::applyFrostedGlassState;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyFrostedGlassState(false);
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
        spacerHeroTop = findViewById(R.id.spacer_hero_top);
        tvCallerName = findViewById(R.id.tv_caller_name);
        tvCallerNumber = findViewById(R.id.tv_caller_number);
        tvCallStatus = findViewById(R.id.tv_call_status);
        layoutInCallAvatar = findViewById(R.id.layout_in_call_avatar);
        tvInCallAvatar = findViewById(R.id.tv_in_call_avatar);
        ivInCallAvatar = findViewById(R.id.iv_in_call_avatar);
        tvDtmfEntered = findViewById(R.id.tv_dtmf_entered);
        layoutActiveRowTop = findViewById(R.id.layout_active_row_top);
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
        lblDtmf = findViewById(R.id.lbl_dtmf);
        layoutCallWaiting = findViewById(R.id.layout_call_waiting);
        tvWaitTitle = findViewById(R.id.tv_wait_title);
        tvWaitSub = findViewById(R.id.tv_wait_sub);
        btnWaitMerge = findViewById(R.id.btn_wait_merge);
        btnWaitPrimary = findViewById(R.id.btn_wait_primary_action);
        btnWaitSecondary = findViewById(R.id.btn_wait_secondary_action);

        setupDtmfPad();
        bindControls();
        handleNotifIntent(getIntent());
        overridePendingTransition(0, 0);
        scheduleEntranceAnimation(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotifIntent(intent);
        overridePendingTransition(0, 0);
        if (intent != null && intent.getBooleanExtra(EXTRA_FROM_BANNER, false)) {
            scheduleEntranceAnimation(intent);
        }
        renderState();
    }

    private void handleNotifIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        intent.setAction(null);
        CallSessionManager mgr = CallSessionManager.getInstance();
        mgr.init(getApplicationContext());
        if (CallActionReceiver.ACTION_ANSWER.equals(action)) {
            mgr.answerNormally();
        } else if (CallActionReceiver.ACTION_JOIN_CALL.equals(action)) {
            mgr.joinCall();
        }
    }

    private void scheduleEntranceAnimation(Intent intent) {
        if (contentRoot == null) {
            return;
        }
        final boolean fromBanner = intent != null && intent.getBooleanExtra(EXTRA_FROM_BANNER, false);
        contentRoot.setAlpha(fromBanner ? 0f : 0.01f);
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
        contentRoot.animate().cancel();
        if (fromBanner) {
            contentRoot.setPivotX(contentRoot.getWidth() * 0.5f);
            contentRoot.setPivotY(28f * d);
            contentRoot.setScaleX(0.90f);
            contentRoot.setScaleY(0.76f);
            contentRoot.setTranslationY(-20f * d);
            contentRoot.setAlpha(0f);
            contentRoot.animate()
                    .withLayer()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(260L)
                    .setInterpolator(UiMotion.fluidEase())
                    .start();
        } else {
            contentRoot.setPivotX(contentRoot.getWidth() * 0.5f);
            contentRoot.setPivotY(contentRoot.getHeight() * 0.5f);
            contentRoot.setScaleX(0.965f);
            contentRoot.setScaleY(0.965f);
            contentRoot.setTranslationY(14f * d);
            contentRoot.setAlpha(0f);
            contentRoot.animate()
                    .withLayer()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(240L)
                    .setInterpolator(UiMotion.fluidEase())
                    .start();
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
        View btnInfo = findViewById(R.id.btn_in_call_info);

        View[] animatedViews = {
                btnRingMsg, btnRingTake, btnRingDecline, btnRingAnswer,
                btnActiveContacts, btnEndCall, btnVmEnd, btnJoin,
                btnMute, btnSpeaker, btnHold, btnDtmf, btnInfo,
                pillCallRecord, btnWaitMerge, btnWaitPrimary, btnWaitSecondary
        };
        for (View v : animatedViews) {
            UiMotion.attachIosPressSpring(v);
        }

        btnRingMsg.setOnClickListener(v -> showQuickReplySmsSheet());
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
        if (tvDtmfEntered != null) {
            tvDtmfEntered.setOnLongClickListener(v -> {
                dtmfBuffer.setLength(0);
                updateDtmfEnteredText();
                return true;
            });
        }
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

    private void showQuickReplySmsSheet() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        String num = mgr.getCallerNumber();
        if (num == null || num.trim().isEmpty()) {
            Toast.makeText(this, "No caller number", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] presets = {
                "Can't talk right now. What's up?",
                "I'll call you back soon.",
                "In a meeting — text me if urgent.",
                "Please leave a Live Voicemail."
        };
        final String[] options = {
                presets[0],
                presets[1],
                presets[2],
                presets[3],
                "Write Custom Message...",
                "Send to Live Voicemail Instead"
        };
        LiquidGlassDialog.showChoices(
                this,
                "Reply with Message",
                "Decline " + mgr.getDisplayName() + " & send text",
                options,
                which -> {
                    if (which < presets.length) {
                        mgr.rejectWithMessage(presets[which]);
                        Toast.makeText(this, "Declined & sent reply", Toast.LENGTH_SHORT).show();
                    } else if (which == 4) {
                        mgr.declineOrDisconnect();
                        try {
                            startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + num.trim())));
                        } catch (Exception e) {
                            Toast.makeText(this, "No SMS app found", Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        mgr.takeMessage();
                    }
                },
                "Cancel");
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
                : (mgr.getCallerNumber().isEmpty() ? "Hidden" : DialerFormatters.formatPhoneDisplay(mgr.getCallerNumber())))
                + (hideSensitive || cnap.isEmpty() ? "" : "\nCarrier SIM ID: " + cnap)
                + "\nAudio Route: " + route
                + "\nProximity Lock: "
                + (LiveVoicemailApp.isProximityScreenOffEnabled(this) ? "Active on Earpiece" : "Off")
                + "\nRecording: " + (mgr.isCallRecording()
                ? ("Recording (" + formatElapsed(mgr.getCallRecordingElapsedSec()) + ")")
                : (LiveVoicemailApp.isAutoCallRecordEnabled(this) ? "Auto when answered" : "Manual"))
                + "\nLive Voicemail: " + mgr.getVoicemailPhase().name();

        List<IosContextMenu.Action> infoActions = new ArrayList<>();
        String callerNum = mgr.getCallerNumber();
        if (!hideSensitive && callerNum != null && !callerNum.trim().isEmpty()) {
            infoActions.add(new IosContextMenu.Action("Copy Caller Number", R.drawable.ic_copy, false, () -> {
                ClipboardManager cm = getSystemService(ClipboardManager.class);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("phone", callerNum.trim()));
                    Toast.makeText(this, "Copied " + DialerFormatters.formatPhoneDisplay(callerNum),
                            Toast.LENGTH_SHORT).show();
                }
            }));
        }
        infoActions.add(new IosContextMenu.Action("Dismiss", R.drawable.ic_info, false, null));
        IosContextMenu.show(this, "Call Details · " + route, info,
                mgr.getDisplayName().isEmpty() ? "#" : mgr.getDisplayName().substring(0, 1).toUpperCase(Locale.ROOT),
                mgr.getCallerPhotoUri(), Color.parseColor("#2A0A84FF"), Color.parseColor("#88C4FF"), infoActions);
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

        List<IosContextMenu.Action> actions = new ArrayList<>();
        if (hasBt) {
            actions.add(new IosContextMenu.Action("Bluetooth", R.drawable.ic_speaker, false,
                    () -> mgr.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)));
        }
        if (hasWired) {
            actions.add(new IosContextMenu.Action("Wired Headset", R.drawable.ic_speaker, false,
                    () -> mgr.setAudioRoute(CallAudioState.ROUTE_WIRED_HEADSET)));
        } else {
            actions.add(new IosContextMenu.Action("Phone Earpiece", R.drawable.ic_call, false,
                    () -> mgr.setAudioRoute(CallAudioState.ROUTE_EARPIECE)));
        }
        actions.add(new IosContextMenu.Action("Speaker", R.drawable.ic_speaker, false,
                () -> mgr.setAudioRoute(CallAudioState.ROUTE_SPEAKER)));
        IosContextMenu.show(this, "Audio Output", mgr.getDisplayName(), "A", "",
                Color.parseColor("#2A0A84FF"), Color.parseColor("#88C4FF"), actions);
    }

    private static final class InCallContactRow {
        final String name;
        final String number;
        final String formatted;
        final String digits;
        final String t9;
        final String typeLabel;
        final String photoUri;

        InCallContactRow(String name, String number, String typeLabel, String photoUri) {
            this.name = name;
            this.number = number;
            this.formatted = DialerFormatters.formatPhoneDisplay(number);
            this.digits = DialerFormatters.digitsOnly(number);
            this.t9 = DialerFormatters.toT9Digits(name);
            this.typeLabel = typeLabel != null ? typeLabel : "Phone";
            this.photoUri = photoUri != null ? photoUri : "";
        }
    }

    private void showInCallContactsDialog() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        if (mgr.getSecondaryCall() != null) {
            Toast.makeText(this, "Two calls already active · Merge or End one first", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant Phone permission in Settings tab", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            showLiquidGlassContactsSheet(new ArrayList<>());
            return;
        }
        final Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            List<InCallContactRow> all = new ArrayList<>();
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            try (Cursor c = appCtx.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER,
                            ContactsContract.CommonDataKinds.Phone.TYPE,
                            ContactsContract.CommonDataKinds.Phone.LABEL,
                            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
                    },
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")) {
                while (c != null && c.moveToNext()) {
                    String n = c.getString(0);
                    String num = c.getString(1);
                    if (n == null || num == null || num.trim().isEmpty()) {
                        continue;
                    }
                    String trimmedNum = num.trim();
                    String trimmedName = n.trim();
                    String key = trimmedName + "|" + DialerFormatters.digitsOnly(trimmedNum);
                    if (seen.add(key)) {
                        CharSequence tl = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                                appCtx.getResources(), c.getInt(2), c.getString(3));
                        all.add(new InCallContactRow(trimmedName, trimmedNum,
                                tl != null ? tl.toString() : "Phone", c.getString(4)));
                    }
                }
            } catch (Exception ignored) {
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                showLiquidGlassContactsSheet(all);
            });
        });
    }

    private void showLiquidGlassContactsSheet(final List<InCallContactRow> allContacts) {
        final Dialog dialog = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        float d = getResources().getDisplayMetrics().density;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int cardW = Math.min(Math.round(396 * d), Math.max(Math.round(280 * d), screenW - Math.round(36 * d)));
        int listMaxH = Math.round(screenH * 0.50f);

        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(Color.parseColor("#8C04070E"));
        backdrop.setClickable(true);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundResource(R.drawable.bg_ios_glass_card);
        sheet.setElevation(18 * d);
        sheet.setClickable(true);
        int pad = Math.round(16 * d);
        sheet.setPadding(pad, pad, pad, Math.round(12 * d));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        sheet.setLayoutParams(slp);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Math.round(2 * d), 0, 0, Math.round(8 * d));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView titleTv = new TextView(this);
        titleTv.setText("Add Call");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        titleTv.setTypeface(titleTv.getTypeface(), android.graphics.Typeface.BOLD);
        titleCol.addView(titleTv);

        TextView subTitleTv = new TextView(this);
        subTitleTv.setText("Tap a contact or number to call · Merge once connected");
        subTitleTv.setTextColor(getColor(R.color.text_secondary));
        subTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        titleCol.addView(subTitleTv);
        header.addView(titleCol);

        TextView closeBtn = new TextView(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Math.round(30 * d), Math.round(30 * d));
        closeBtn.setLayoutParams(clp);
        closeBtn.setBackgroundResource(R.drawable.bg_ios_pill_glass);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setText("✕");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        closeBtn.setClickable(true);
        UiMotion.attachIosPressSpring(closeBtn, 0.88f, true);
        header.addView(closeBtn);
        sheet.addView(header);

        EditText searchEt = new EditText(this);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(40 * d));
        elp.bottomMargin = Math.round(10 * d);
        searchEt.setLayoutParams(elp);
        searchEt.setBackgroundResource(R.drawable.bg_ios_search);
        searchEt.setPadding(Math.round(14 * d), 0, Math.round(14 * d), 0);
        searchEt.setHint("Search contact or type number to add");
        searchEt.setHintTextColor(getColor(R.color.text_secondary));
        searchEt.setTextColor(Color.WHITE);
        searchEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        searchEt.setSingleLine(true);
        searchEt.setInputType(InputType.TYPE_CLASS_TEXT);
        sheet.addView(searchEt);

        LinearLayout callDirectRow = new LinearLayout(this);
        callDirectRow.setOrientation(LinearLayout.HORIZONTAL);
        callDirectRow.setGravity(Gravity.CENTER_VERTICAL);
        callDirectRow.setBackgroundResource(R.drawable.bg_ios_pill_glass);
        callDirectRow.setPadding(Math.round(12 * d), Math.round(9 * d), Math.round(12 * d), Math.round(9 * d));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.bottomMargin = Math.round(8 * d);
        callDirectRow.setLayoutParams(dlp);
        callDirectRow.setClickable(true);
        callDirectRow.setVisibility(View.GONE);
        UiMotion.attachIosPressSpring(callDirectRow, 0.96f, true);

        ImageView directIc = new ImageView(this);
        directIc.setLayoutParams(new LinearLayout.LayoutParams(Math.round(20 * d), Math.round(20 * d)));
        directIc.setImageResource(R.drawable.ic_call);
        directIc.setColorFilter(getColor(R.color.ios_green));
        callDirectRow.addView(directIc);

        TextView directTv = new TextView(this);
        LinearLayout.LayoutParams dtlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dtlp.setMarginStart(Math.round(10 * d));
        directTv.setLayoutParams(dtlp);
        directTv.setTextColor(Color.WHITE);
        directTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        directTv.setTypeface(directTv.getTypeface(), android.graphics.Typeface.BOLD);
        callDirectRow.addView(directTv);

        TextView directActionPill = new TextView(this);
        directActionPill.setText("Call");
        directActionPill.setBackgroundResource(R.drawable.bg_ios_pill_green);
        directActionPill.setPadding(Math.round(10 * d), Math.round(4 * d), Math.round(10 * d), Math.round(4 * d));
        directActionPill.setTextColor(Color.WHITE);
        directActionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        directActionPill.setTypeface(directActionPill.getTypeface(), android.graphics.Typeface.BOLD);
        callDirectRow.addView(directActionPill);
        sheet.addView(callDirectRow);

        final Runnable dismissSheet = () -> UiMotion.animateSheetExit(backdrop, sheet, () -> {
            try {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
            } catch (Exception ignored) {
            }
        });

        final Consumer<String> placeAddCall = rawNumber -> {
            if (rawNumber == null || rawNumber.trim().isEmpty()) {
                return;
            }
            dismissSheet.run();
            DialerFormatters.placeCall(
                    InCallActivity.this,
                    rawNumber.trim(),
                    CallSessionManager.getInstance().getActiveAccountHandle());
            Toast.makeText(
                    InCallActivity.this,
                    "Calling " + DialerFormatters.formatPhoneDisplay(rawNumber.trim()) + " · Tap Merge once answered",
                    Toast.LENGTH_SHORT).show();
        };

        final List<InCallContactRow> shown = new ArrayList<>(allContacts);
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int position) { return shown.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row;
                TextView tvInit;
                ImageView ivPic;
                TextView tvName;
                TextView tvNum;
                TextView copyBtn;
                FrameLayout callBadge;
                if (convertView == null) {
                    row = new LinearLayout(InCallActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(Math.round(4 * d), Math.round(9 * d), Math.round(4 * d), Math.round(9 * d));

                    FrameLayout avatarBox = new FrameLayout(InCallActivity.this);
                    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                            Math.round(38 * d), Math.round(38 * d));
                    alp.setMarginEnd(Math.round(12 * d));
                    avatarBox.setLayoutParams(alp);

                    tvInit = new TextView(InCallActivity.this);
                    tvInit.setLayoutParams(new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    tvInit.setGravity(Gravity.CENTER);
                    tvInit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    tvInit.setTypeface(tvInit.getTypeface(), android.graphics.Typeface.BOLD);
                    avatarBox.addView(tvInit);

                    ivPic = new ImageView(InCallActivity.this);
                    ivPic.setLayoutParams(new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    ivPic.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    avatarBox.addView(ivPic);
                    row.addView(avatarBox);

                    LinearLayout col = new LinearLayout(InCallActivity.this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    tvName = new TextView(InCallActivity.this);
                    tvName.setTextColor(Color.WHITE);
                    tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
                    tvName.setSingleLine(true);
                    tvName.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(tvName);

                    tvNum = new TextView(InCallActivity.this);
                    tvNum.setTextColor(getColor(R.color.text_secondary));
                    tvNum.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    tvNum.setSingleLine(true);
                    tvNum.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(tvNum);
                    row.addView(col);

                    copyBtn = new TextView(InCallActivity.this);
                    copyBtn.setText("Copy");
                    copyBtn.setBackgroundResource(R.drawable.bg_ios_pill_glass);
                    copyBtn.setPadding(Math.round(10 * d), Math.round(5 * d), Math.round(10 * d), Math.round(5 * d));
                    copyBtn.setTextColor(getColor(R.color.ios_blue));
                    copyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    copyBtn.setTypeface(copyBtn.getTypeface(), android.graphics.Typeface.BOLD);
                    copyBtn.setFocusable(false);
                    copyBtn.setFocusableInTouchMode(false);
                    LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cblp.setMarginEnd(Math.round(8 * d));
                    copyBtn.setLayoutParams(cblp);
                    row.addView(copyBtn);

                    callBadge = new FrameLayout(InCallActivity.this);
                    callBadge.setLayoutParams(new LinearLayout.LayoutParams(
                            Math.round(30 * d), Math.round(30 * d)));
                    callBadge.setBackgroundResource(R.drawable.bg_ios_pill_green);
                    ImageView callIc = new ImageView(InCallActivity.this);
                    FrameLayout.LayoutParams cilp = new FrameLayout.LayoutParams(
                            Math.round(15 * d), Math.round(15 * d), Gravity.CENTER);
                    callIc.setLayoutParams(cilp);
                    callIc.setImageResource(R.drawable.ic_call);
                    callIc.setColorFilter(Color.WHITE);
                    callBadge.addView(callIc);
                    row.addView(callBadge);

                    row.setTag(new View[]{tvInit, ivPic, tvName, tvNum, copyBtn});
                } else {
                    row = (LinearLayout) convertView;
                    View[] refs = (View[]) row.getTag();
                    tvInit = (TextView) refs[0];
                    ivPic = (ImageView) refs[1];
                    tvName = (TextView) refs[2];
                    tvNum = (TextView) refs[3];
                    copyBtn = (TextView) refs[4];
                }
                final InCallContactRow item = shown.get(position);
                String initial = item.name.isEmpty() ? "#" : item.name.substring(0, 1).toUpperCase(Locale.ROOT);
                DialerFormatters.bindAvatarView(
                        InCallActivity.this, item.photoUri, initial,
                        Color.parseColor("#2430D158"), getColor(R.color.ios_green), tvInit, ivPic);
                tvName.setText(item.name);
                tvNum.setText(item.typeLabel + " · " + item.formatted);
                copyBtn.setOnClickListener(v -> {
                    ClipboardManager cm = getSystemService(ClipboardManager.class);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("phone", item.number));
                        Toast.makeText(InCallActivity.this, "Copied " + item.formatted, Toast.LENGTH_SHORT).show();
                    }
                });
                row.setOnClickListener(v -> placeAddCall.accept(item.number));
                return row;
            }
        };

        ListView lv = new ListView(this);
        lv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listMaxH));
        lv.setDivider(new ColorDrawable(getColor(R.color.divider)));
        lv.setDividerHeight(Math.max(1, Math.round(d)));
        lv.setAdapter(adapter);
        sheet.addView(lv);

        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String rawInput = s != null ? s.toString().trim() : "";
                String q = rawInput.toLowerCase(Locale.ROOT);
                String qd = DialerFormatters.digitsOnly(rawInput);
                if (qd.length() >= 3) {
                    callDirectRow.setVisibility(View.VISIBLE);
                    directTv.setText("Call " + DialerFormatters.formatPhoneDisplay(rawInput));
                    callDirectRow.setOnClickListener(v -> placeAddCall.accept(rawInput));
                } else {
                    callDirectRow.setVisibility(View.GONE);
                    callDirectRow.setOnClickListener(null);
                }
                shown.clear();
                for (InCallContactRow r : allContacts) {
                    if (q.isEmpty() || r.name.toLowerCase(Locale.ROOT).contains(q)
                            || (!qd.isEmpty() && (r.digits.contains(qd) || r.t9.contains(qd)))) {
                        shown.add(r);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        closeBtn.setOnClickListener(v -> dismissSheet.run());
        backdrop.setOnClickListener(v -> dismissSheet.run());

        backdrop.addView(sheet);
        dialog.setContentView(backdrop);
        Window w = dialog.getWindow();
        if (w != null) {
            w.getDecorView().setPadding(0, 0, 0, 0);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    | WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams wlp = w.getAttributes();
            wlp.dimAmount = 0.50f;
            try {
                wlp.setBlurBehindRadius(Math.round(22 * d));
            } catch (Throwable ignored) {
            }
            w.setAttributes(wlp);
        }

        dialog.show();
        UiMotion.animateSheetEnter(backdrop, sheet);
    }

    @Override
    protected void onStart() {
        super.onStart();
        CallSessionManager mgr = CallSessionManager.getInstance();
        mgr.dismissBannerOverlay();
        mgr.addListener(this);
        mgr.addWaveListener(this);
        mgr.refreshProximityState();
        if (userPresentReceiver == null) {
            userPresentReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    renderState();
                }
            };
            try {
                registerReceiver(userPresentReceiver, new IntentFilter(Intent.ACTION_USER_PRESENT));
            } catch (Throwable ignored) {
                userPresentReceiver = null;
            }
        }
        renderState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        CallSessionManager.getInstance().dismissBannerOverlay();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
    }

    @Override
    protected void onStop() {
        activityResumed = false;
        CallSessionManager mgr = CallSessionManager.getInstance();
        mgr.removeListener(this);
        mgr.removeWaveListener(this);
        vmWaveView.setActive(false);
        if (userPresentReceiver != null) {
            try {
                unregisterReceiver(userPresentReceiver);
            } catch (Throwable ignored) {
            }
            userPresentReceiver = null;
        }
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            CallSessionManager.getInstance().dismissBannerOverlay();
            renderState();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!isFinishing() && contentRoot != null) {
            contentRoot.postDelayed(() -> {
                if (!activityResumed && !isFinishing() && !isDestroyed()) {
                    CallSessionManager.getInstance().minimizeFullScreenToBanner();
                }
            }, 90L);
        }
    }

    @Override
    public void onBackPressed() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        Call call = mgr.getActiveCall();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean locked = km != null && km.isKeyguardLocked();
        if (call != null && mgr.getVoicemailPhase() == CallSessionManager.VoicemailPhase.NONE
                && call.getState() != Call.STATE_RINGING
                && call.getState() != Call.STATE_DISCONNECTED
                && call.getState() != Call.STATE_DISCONNECTING
                && !locked
                && Settings.canDrawOverlays(this)) {
            activityResumed = false;
            mgr.minimizeFullScreenToBanner();
            finish();
            return;
        }
        super.onBackPressed();
    }

    private void applyFrostedGlassState(boolean blurEnabled) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        blurEnabledState = blurEnabled;
        if (photoTintColors != null && photoTintColors.length == 3) {
            int[] deepPalette = new int[]{
                    (0xEA << 24) | (photoTintColors[0] & 0x00FFFFFF),
                    (0xF3 << 24) | (photoTintColors[1] & 0x00FFFFFF),
                    (0xFC << 24) | (photoTintColors[2] & 0x00FFFFFF)
            };
            getWindow().setBackgroundDrawable(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, deepPalette));
            return;
        }
        getWindow().setBackgroundDrawableResource(R.drawable.bg_incall_glass_window);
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
        int circleSize = (int) (density * 62);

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
            cell.setBackgroundResource(R.drawable.bg_ios_key_circle);
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setLayoutParams(new FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER));

            TextView mainTv = new TextView(this);
            mainTv.setText(keys[i]);
            mainTv.setTextSize(25f);
            mainTv.setTextColor(Color.WHITE);
            mainTv.setGravity(Gravity.CENTER);
            mainTv.setIncludeFontPadding(false);
            cell.addView(mainTv);

            if (!subs[i].isEmpty()) {
                TextView subTv = new TextView(this);
                subTv.setText(subs[i]);
                subTv.setTextSize(8.5f);
                subTv.setLetterSpacing(0.14f);
                subTv.setTextColor(Color.parseColor("#B3FFFFFF"));
                subTv.setGravity(Gravity.CENTER);
                subTv.setIncludeFontPadding(false);
                cell.addView(subTv);
            }

            UiMotion.attachIosPressSpring(cell, 0.90f, true);
            cell.setOnClickListener(v -> {
                CallSessionManager.getInstance().sendDtmf(digit);
                if (dtmfBuffer.length() > 30) {
                    dtmfBuffer.delete(0, 1);
                }
                dtmfBuffer.append(digit);
                updateDtmfEnteredText();
            });
            wrapper.addView(cell);
            layoutDtmfPad.addView(wrapper);
        }
    }

    private void updateDtmfEnteredText() {
        if (tvDtmfEntered == null) {
            return;
        }
        if (dtmfBuffer.length() == 0) {
            tvDtmfEntered.setText("Tap keys to send tones");
            tvDtmfEntered.setTextColor(Color.parseColor("#8FA0BD"));
        } else {
            tvDtmfEntered.setText(dtmfBuffer.toString());
            tvDtmfEntered.setTextColor(Color.WHITE);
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
        String displayTitle = display.equals(number) ? formattedNum : display;
        tvCallerName.setText(displayTitle);
        tvCallerNumber.setText(subBuilder.toString());
        tvCallerNumber.setVisibility(subBuilder.length() == 0 ? View.GONE : View.VISIBLE);
        if (layoutInCallAvatar != null) {
            boolean showHeroAvatar = !showDtmfPad && mgr.getVoicemailPhase() == CallSessionManager.VoicemailPhase.NONE;
            if (spacerHeroTop != null) {
                spacerHeroTop.setVisibility(showHeroAvatar ? View.VISIBLE : View.GONE);
            }
            layoutInCallAvatar.setVisibility(showHeroAvatar ? View.VISIBLE : View.GONE);
            if (showHeroAvatar && tvInCallAvatar != null) {
                String initials = "#";
                for (int i = 0; i < displayTitle.length(); i++) {
                    char c = displayTitle.charAt(i);
                    if (Character.isLetter(c)) {
                        initials = String.valueOf(Character.toUpperCase(c));
                        break;
                    }
                }
                DialerFormatters.bindAvatarView(
                        this, mgr.getCallerPhotoUri(), initials,
                        Color.parseColor("#2A0A84FF"), Color.parseColor("#88C4FF"),
                        tvInCallAvatar, ivInCallAvatar);
            }
        }

        Call secondary = mgr.getSecondaryCall();
        if (secondary != null) {
            int secState = secondary.getState();
            layoutCallWaiting.setVisibility(View.VISIBLE);
            tvWaitTitle.setText(mgr.getSecondaryLabel());
            if (secState == Call.STATE_RINGING) {
                tvWaitSub.setText("Incoming second call");
                btnWaitMerge.setVisibility(View.GONE);
                btnWaitPrimary.setVisibility(View.VISIBLE);
                btnWaitPrimary.setText("Hold & Accept");
                btnWaitSecondary.setText("Decline");
            } else if (secState == Call.STATE_DIALING
                    || secState == Call.STATE_CONNECTING
                    || secState == Call.STATE_SELECT_PHONE_ACCOUNT
                    || secState == Call.STATE_NEW) {
                tvWaitSub.setText("Calling · First call on hold");
                btnWaitMerge.setVisibility(View.GONE);
                btnWaitPrimary.setVisibility(View.GONE);
                btnWaitSecondary.setText("Cancel");
            } else {
                tvWaitSub.setText(secState == Call.STATE_HOLDING
                        ? "On hold · Tap Swap or Merge"
                        : "Connected · Tap Merge");
                btnWaitMerge.setVisibility(mgr.canMergeCalls() ? View.VISIBLE : View.GONE);
                btnWaitPrimary.setVisibility(View.VISIBLE);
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
        boolean modeChanged = !modeKey.equals(lastModeKey);
        if (modeChanged) {
            if (!lastModeKey.isEmpty() && contentRoot instanceof ViewGroup) {
                TransitionSet ts = new TransitionSet();
                ts.setOrdering(TransitionSet.ORDERING_TOGETHER);
                ts.setDuration(260L);
                ts.setInterpolator(UiMotion.fluidEase());
                ChangeBounds bounds = new ChangeBounds();
                if (layoutDtmfContainer != null) {
                    bounds.excludeTarget(layoutDtmfContainer, true);
                    bounds.excludeChildren(layoutDtmfContainer, true);
                }
                if (layoutVoicemailCard != null) {
                    bounds.excludeChildren(layoutVoicemailCard, true);
                }
                Fade fade = new Fade(Fade.IN | Fade.OUT);
                if (layoutDtmfContainer != null) {
                    fade.excludeTarget(layoutDtmfContainer, true);
                    fade.excludeChildren(layoutDtmfContainer, true);
                }
                ts.addTransition(bounds);
                ts.addTransition(fade);
                TransitionManager.beginDelayedTransition((ViewGroup) contentRoot, ts);
            }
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
            String statusText = formatCallState(state, mgr.getCallElapsedSec());
            if (!statusText.contentEquals(tvCallStatus.getText())) {
                tvCallStatus.setText(statusText);
            }
            layoutRingingControls.setVisibility(View.GONE);
            layoutActiveControls.setVisibility(View.VISIBLE);
            animateDtmfVisibility(showDtmfPad, modeChanged);
            if (layoutActiveRowTop != null) {
                layoutActiveRowTop.setVisibility(showDtmfPad ? View.GONE : View.VISIBLE);
            }
            if (lblDtmf != null) {
                lblDtmf.setText(showDtmfPad ? "Hide" : "Keypad");
            }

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

    private void animateDtmfVisibility(boolean show, boolean modeChanged) {
        if (layoutDtmfContainer == null) {
            return;
        }
        if (!modeChanged) {
            if (!show && dtmfAnimatingOut) {
                return;
            }
            if (show && layoutDtmfContainer.getVisibility() == View.VISIBLE) {
                return;
            }
            layoutDtmfContainer.setVisibility(show ? View.VISIBLE : View.GONE);
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        layoutDtmfContainer.animate().cancel();
        if (show) {
            dtmfAnimatingOut = false;
            layoutDtmfContainer.setVisibility(View.VISIBLE);
            layoutDtmfContainer.setAlpha(0f);
            layoutDtmfContainer.setScaleX(0.92f);
            layoutDtmfContainer.setScaleY(0.92f);
            layoutDtmfContainer.setTranslationY(24f * d);
            layoutDtmfContainer.animate()
                    .withLayer()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(260L)
                    .setInterpolator(UiMotion.fluidEase())
                    .start();
        } else if (layoutDtmfContainer.getVisibility() == View.VISIBLE) {
            dtmfAnimatingOut = true;
            layoutDtmfContainer.animate()
                    .withLayer()
                    .alpha(0f)
                    .scaleX(0.92f)
                    .scaleY(0.92f)
                    .translationY(24f * d)
                    .setDuration(260L)
                    .setInterpolator(UiMotion.fluidEase())
                    .withEndAction(() -> {
                        dtmfAnimatingOut = false;
                        if (!showDtmfPad && layoutDtmfContainer != null) {
                            layoutDtmfContainer.setVisibility(View.GONE);
                            layoutDtmfContainer.setAlpha(1f);
                            layoutDtmfContainer.setScaleX(1f);
                            layoutDtmfContainer.setScaleY(1f);
                            layoutDtmfContainer.setTranslationY(0f);
                        }
                    })
                    .start();
        } else {
            dtmfAnimatingOut = false;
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
