package com.poco.livevoicemail;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainDialerActivity extends Activity implements CallSessionManager.UiListener {
    public static final String EXTRA_OPEN_TAB = "extra_open_tab";
    public static final String EXTRA_RECENTS_MISSED_ONLY = "extra_recents_missed_only";
    public static final String EXTRA_SMS_NUMBER = "extra_sms_number";
    private static final int REQ_ROLE_DIALER = 101;
    private static final int REQ_PERMISSIONS = 102;
    private static final int REQ_INSTALL_UNKNOWN = 103;
    private static final int REQ_ROLE_SCREENING = 104;

    private static final String[] REQUIRED_PERMISSIONS = new String[]{
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_PHONE_NUMBERS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.WRITE_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
    };

    private static final class RecentEntry {
        final List<Long> logIds = new ArrayList<>();
        final String contactName;
        final String cnapName;
        final String number;
        final String simLabel;
        final String geo;
        final long dateMs;
        final int type;
        final int durationSec;
        final boolean isVoicemailCall;
        final boolean isContactResult;
        final ContactEntry contactRef;
        String photoUri;
        int groupCount = 1;

        RecentEntry(long id, String contactName, String cnapName, String number,
                    String simLabel, String geo, String photoUri, long dateMs, int type,
                    int durationSec, boolean isVoicemailCall) {
            this(id, contactName, cnapName, number, simLabel, geo, photoUri,
                    dateMs, type, durationSec, isVoicemailCall, false, null);
        }

        private RecentEntry(long id, String contactName, String cnapName, String number,
                            String simLabel, String geo, String photoUri, long dateMs,
                            int type, int durationSec, boolean isVoicemailCall,
                            boolean isContactResult, ContactEntry contactRef) {
            if (id > 0) {
                this.logIds.add(id);
            }
            this.contactName = contactName;
            this.cnapName = cnapName;
            this.number = number;
            this.simLabel = simLabel;
            this.geo = geo;
            this.photoUri = photoUri;
            this.dateMs = dateMs;
            this.type = type;
            this.durationSec = durationSec;
            this.isVoicemailCall = isVoicemailCall;
            this.isContactResult = isContactResult;
            this.contactRef = contactRef;
        }

        static RecentEntry fromContact(ContactEntry c) {
            String lbl = (c.typeLabel != null && !c.typeLabel.isEmpty()) ? c.typeLabel : "Saved Contact";
            return new RecentEntry(-1L, c.name, "", c.number, "", lbl, c.photoUri,
                    0L, CallLog.Calls.OUTGOING_TYPE, 0, false, true, c);
        }

        long primaryId() {
            return logIds.isEmpty() ? -1L : logIds.get(0);
        }

        String primaryTitle() {
            String base = !contactName.isEmpty()
                    ? contactName
                    : (!number.isEmpty() ? DialerFormatters.formatPhoneDisplay(number) : "Unknown");
            return groupCount > 1 ? (base + " (" + groupCount + ")") : base;
        }

        String formattedSubtitle() {
            return formattedSubtitle(true);
        }

        String formattedSubtitle(boolean revealSavedContactDetails) {
            if (isContactResult) {
                String lbl = !geo.isEmpty() ? geo : "Saved Contact";
                if (revealSavedContactDetails && !number.isEmpty()) {
                    return "Contact · " + lbl + " · " + DialerFormatters.formatPhoneDisplay(number);
                }
                return "Saved Contact · " + lbl;
            }
            String typeLabel = isVoicemailCall ? "Voicemail"
                    : type == CallLog.Calls.INCOMING_TYPE ? "Incoming"
                    : type == CallLog.Calls.OUTGOING_TYPE ? "Outgoing"
                    : type == CallLog.Calls.MISSED_TYPE ? "Missed"
                    : type == CallLog.Calls.REJECTED_TYPE ? "Declined" : "Call";
            StringBuilder sub = new StringBuilder(typeLabel);
            if (durationSec > 0 && type != CallLog.Calls.MISSED_TYPE && groupCount == 1) {
                sub.append(" · ").append(formatCompactDuration(durationSec));
            }
            if (!contactName.isEmpty()) {
                if (revealSavedContactDetails) {
                    if (!number.isEmpty()) {
                        sub.append(" · ").append(DialerFormatters.formatPhoneDisplay(number));
                    }
                    if (!cnapName.isEmpty() && !cnapName.equalsIgnoreCase(contactName)) {
                        sub.append(" · ").append(cnapName);
                    }
                }
            } else if (!geo.isEmpty()) {
                sub.append(" · ").append(geo);
            }
            return sub.toString();
        }
    }

    private static final class ContactEntry {
        final long contactId;
        final String lookupKey;
        final String name;
        final String number;
        final String digitsOnly;
        final String t9Name;
        final String typeLabel;
        final String photoUri;
        final boolean starred;

        ContactEntry(long contactId, String lookupKey, String name,
                     String number, String digitsOnly, String typeLabel,
                     String photoUri, boolean starred) {
            this.contactId = contactId;
            this.lookupKey = lookupKey;
            this.name = name;
            this.number = number;
            this.digitsOnly = digitsOnly;
            this.t9Name = DialerFormatters.toT9Digits(name);
            this.typeLabel = typeLabel;
            this.photoUri = photoUri != null ? photoUri : "";
            this.starred = starred;
        }
    }

    private static final class ContactRow {
        final String sectionHeader;
        final ContactEntry contact;

        ContactRow(String sectionHeader, ContactEntry contact) {
            this.sectionHeader = sectionHeader;
            this.contact = contact;
        }

        boolean isHeader() {
            return sectionHeader != null;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final StringBuilder dialBuffer = new StringBuilder();
    private final List<RecentEntry> allRecents = new ArrayList<>();
    private final List<RecentEntry> filteredRecents = new ArrayList<>();
    private final Set<String> cnapMatchedRecentKeys = new LinkedHashSet<>();
    private final List<ContactEntry> allContacts = new ArrayList<>();
    private final List<ContactRow> contactRows = new ArrayList<>();
    private final Map<String, Integer> contactSectionPositions = new HashMap<>();
    private final List<VoicemailStore.VoicemailEntry> voicemails = new ArrayList<>();
    private final List<VoicemailStore.VoicemailEntry> recordings = new ArrayList<>();
    private final List<VoicemailStore.VoicemailEntry> filteredMedia = new ArrayList<>();

    private static final int RECENTS_FILTER_ALL = 0;
    private static final int RECENTS_FILTER_MISSED = 1;
    private static final int RECENTS_FILTER_VOICEMAIL = 2;

    private TextView tvRoleBadge;
    private TextView tvDialNumber;
    private TextView tvDialMatch;
    private LinearLayout layoutDialMatches;
    private TextView tvVoicemailEmpty;
    private TextView tvVmPageTitle;
    private View viewVmSegPill;
    private TextView segVmVoicemails;
    private TextView segVmRecordings;
    private EditText etVmSearch;
    private View btnVmSearchClear;
    private View cardSetupNeeded;
    private TextView tvSetupStatus;
    private TextView tvRingtoneStatus;
    private TextView tvPalStatus;
    private TextView tvStorageSummary;
    private TextView tvReturnCallLabel;
    private TextView tvRecentsBadge;
    private TextView tvVmBadge;
    private View btnReturnToCall;
    private View btnBackspace;
    private LinearLayout layoutFavoritesSection;
    private LinearLayout layoutFavoritesStrip;

    private TextView btnRecentsEdit;
    private View btnRecentsOptions;
    private View layoutRecentsEditBar;
    private TextView btnRecentsSelectAll;
    private TextView btnRecentsDeleteSelected;
    private View viewRecentsSegPill;
    private TextView segRecentsAll;
    private TextView segRecentsMissed;
    private TextView segRecentsVoicemail;
    private TextView btnVmEdit;
    private TextView btnDialAddContact;
    private TextView tvContactsAlphaBubble;
    private AlphabetIndexView contactsAlphaIndex;
    private EditText etRecentsSearch;
    private EditText etContactsSearch;
    private View btnRecentsSearchClear;
    private View btnContactsSearchClear;
    private TextView tvRecentsEmpty;
    private TextView tvContactsEmpty;
    private View bottomDockShell;
    private View viewDockActivePill;

    private View rowAutoCallRecord;
    private TextView tvValCallRecord;
    private View btnToggleBannerMode;
    private TextView tvValBannerMode;
    private View btnOverlayAccess;
    private View btnFullScreenAccess;
    private View btnToggleProximity;
    private TextView tvValProximity;
    private View rowDoubleTapCall;
    private TextView tvValDoubleTapCall;
    private View rowShowContactDetails;
    private TextView tvValShowContactDetails;
    private View rowUnknownVoicemail;
    private TextView tvValUnknownVoicemail;
    private View rowBlockedNumbers;
    private TextView tvValBlockedCount;
    private View btnCycleRingTimeout;
    private TextView tvValRingTimeout;
    private View btnCycleMaxRecord;
    private TextView tvValMaxRecord;
    private View btnCycleTranscriptLang;
    private TextView tvValTranscriptLang;
    private TextView tvValGreeting;
    private View btnCleanStorage;
    private View cardVmRootRequired;
    private View btnVmGrantRoot;
    private View rowCheckUpdates;
    private TextView tvValAppVersion;
    private TextView tvUpdateAction;
    private View btnTelegramLink;

    private volatile boolean hasRootAccessCached = true;
    private boolean onboardingCheckedOnOpen = false;
    private boolean onboardingFlowActive = false;
    private boolean askedRoleThisFlow = false;
    private boolean askedPermsThisFlow = false;
    private boolean askedSpecialThisFlow = false;
    private boolean updateCheckRunning = false;
    private File pendingUpdateApkFile;
    private LiquidGlassDialog.DialogHandle activeSetupDialog;
    private ContactEntry pendingDeleteContact;
    private ContactEntry pendingFavoriteContact;
    private boolean pendingFavoriteTarget = true;

    private View[] tabPanels;
    private View[] tabDockViews;
    private ImageView[] tabIcons;
    private TextView[] tabLabels;
    private int currentTab = 2;
    private int lastRenderedTab = -1;

    private ListView listRecents;
    private ListView listContacts;
    private ListView listVoicemails;
    private RecentAdapter recentAdapter;
    private ContactAdapter contactAdapter;
    private VoicemailAdapter voicemailAdapter;

    private int recentsFilterMode = RECENTS_FILTER_ALL;
    private int prevRecentsFilterMode = -1;
    private boolean recentsEditMode = false;
    private final Set<String> selectedRecentKeys = new LinkedHashSet<>();
    private boolean showRecordingsFeed = false;
    private boolean prevVmRecordingsFeed = false;
    private boolean voicemailEditMode = false;
    private boolean voicemailsLoadedOnce = false;
    private boolean recordingsLoadedOnce = false;
    private String recentsQuery = "";
    private String contactsQuery = "";
    private String vmQuery = "";
    private String expandedVmId;
    private String lastAnimatedVmId;
    private String armedCallKey;
    private View armedNormalView;
    private View armedConfirmPill;
    private final Runnable disarmCallRunnable = () -> disarmArmedCall(true);
    private VoicemailAudioPlayer audioPlayer;
    private ToneGenerator toneGenerator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        audioPlayer = new VoicemailAudioPlayer(this, new VoicemailAudioPlayer.Listener() {
            @Override public void onPlaybackProgress(String id, int posSec) {
                if (voicemailAdapter != null) {
                    voicemailAdapter.notifyDataSetChanged();
                }
            }
            @Override public void onPlaybackStopped() {
                if (voicemailAdapter != null) {
                    voicemailAdapter.notifyDataSetChanged();
                }
            }
            @Override public void onOutputRouteChanged(boolean speakerOn) {
                if (voicemailAdapter != null) {
                    voicemailAdapter.notifyDataSetChanged();
                }
            }
        });
        bindViews();
        applyInsets();
        setupDialPad();
        setupLists();
        setupActions();
        handleDialIntent(getIntent());
        selectTab(currentTab);
    }

    private void applyInsets() {
        View root = findViewById(R.id.main_root_container);
        View contentCol = findViewById(R.id.main_content_column);
        View dockShell = bottomDockShell != null ? bottomDockShell : findViewById(R.id.bottom_dock_shell);
        if (root != null) {
            final float d = getResources().getDisplayMetrics().density;
            final int dockSide = Math.round(14f * d);
            final int dockBot = Math.round(10f * d);
            final int dockClearance = Math.round(84f * d);
            final int setupBotClearance = Math.round(92f * d);
            final int keypadPadH = Math.round(24f * d);
            final int keypadBotClearance = Math.round(88f * d);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                boolean imeVisible = ime.bottom > bars.bottom + Math.round(48f * d);
                if (contentCol != null) {
                    contentCol.setPadding(bars.left, bars.top, bars.right, imeVisible ? ime.bottom : 0);
                } else {
                    v.setPadding(bars.left, bars.top, bars.right, imeVisible ? ime.bottom : 0);
                }
                if (dockShell != null && dockShell.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp =
                            (ViewGroup.MarginLayoutParams) dockShell.getLayoutParams();
                    mlp.leftMargin = dockSide + bars.left;
                    mlp.rightMargin = dockSide + bars.right;
                    mlp.bottomMargin = dockBot + bars.bottom;
                    dockShell.setLayoutParams(mlp);
                    dockShell.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
                    if (!imeVisible && tabDockViews != null && currentTab >= 0 && currentTab < tabDockViews.length) {
                        UiMotion.animateDockPillToTab(viewDockActivePill, tabDockViews[currentTab], false);
                    }
                }
                int listBot = imeVisible ? Math.round(12f * d) : (dockClearance + bars.bottom);
                if (listRecents != null) {
                    listRecents.setClipToPadding(false);
                    listRecents.setPadding(listRecents.getPaddingLeft(), listRecents.getPaddingTop(),
                            listRecents.getPaddingRight(), listBot);
                }
                if (listContacts != null) {
                    listContacts.setClipToPadding(false);
                    listContacts.setPadding(listContacts.getPaddingLeft(), listContacts.getPaddingTop(),
                            listContacts.getPaddingRight(), listBot);
                }
                if (contactsAlphaIndex != null) {
                    contactsAlphaIndex.setPadding(contactsAlphaIndex.getPaddingLeft(),
                            contactsAlphaIndex.getPaddingTop(),
                            contactsAlphaIndex.getPaddingRight(), listBot);
                }
                if (listVoicemails != null) {
                    listVoicemails.setClipToPadding(false);
                    listVoicemails.setPadding(listVoicemails.getPaddingLeft(), listVoicemails.getPaddingTop(),
                            listVoicemails.getPaddingRight(), listBot);
                }
                View panelKeypad = findViewById(R.id.panel_keypad);
                if (panelKeypad != null) {
                    panelKeypad.setPadding(keypadPadH, 0, keypadPadH, keypadBotClearance + bars.bottom);
                }
                View panelSetup = findViewById(R.id.panel_setup);
                if (panelSetup instanceof ViewGroup && ((ViewGroup) panelSetup).getChildCount() > 0) {
                    View innerSetup = ((ViewGroup) panelSetup).getChildAt(0);
                    innerSetup.setPadding(innerSetup.getPaddingLeft(), innerSetup.getPaddingTop(),
                            innerSetup.getPaddingRight(), setupBotClearance + bars.bottom);
                }
                return insets;
            });
            root.requestApplyInsets();
        }
    }

    private void bindViews() {
        tvRoleBadge = findViewById(R.id.tv_role_badge);
        tvDialNumber = findViewById(R.id.tv_dial_number);
        tvDialMatch = findViewById(R.id.tv_dial_match);
        layoutDialMatches = findViewById(R.id.layout_dial_matches);
        tvVoicemailEmpty = findViewById(R.id.tv_voicemail_empty);
        tvVmPageTitle = findViewById(R.id.tv_vm_page_title);
        viewVmSegPill = findViewById(R.id.view_vm_seg_pill);
        segVmVoicemails = findViewById(R.id.seg_vm_voicemails);
        segVmRecordings = findViewById(R.id.seg_vm_recordings);
        etVmSearch = findViewById(R.id.et_vm_search);
        btnVmSearchClear = findViewById(R.id.btn_vm_search_clear);
        cardSetupNeeded = findViewById(R.id.card_setup_needed);
        tvSetupStatus = findViewById(R.id.tv_setup_status);
        tvRingtoneStatus = findViewById(R.id.tv_ringtone_status);
        tvPalStatus = findViewById(R.id.tv_pal_status);
        tvStorageSummary = findViewById(R.id.tv_storage_summary);
        tvReturnCallLabel = findViewById(R.id.tv_return_call_label);
        tvRecentsBadge = findViewById(R.id.tv_recents_badge);
        tvVmBadge = findViewById(R.id.tv_vm_badge);
        btnReturnToCall = findViewById(R.id.btn_return_to_call);
        btnBackspace = findViewById(R.id.btn_backspace);
        layoutFavoritesSection = findViewById(R.id.layout_favorites_section);
        layoutFavoritesStrip = findViewById(R.id.layout_favorites_strip);

        btnRecentsEdit = findViewById(R.id.btn_recents_edit);
        btnRecentsOptions = findViewById(R.id.btn_recents_options);
        layoutRecentsEditBar = findViewById(R.id.layout_recents_edit_bar);
        btnRecentsSelectAll = findViewById(R.id.btn_recents_select_all);
        btnRecentsDeleteSelected = findViewById(R.id.btn_recents_delete_selected);
        viewRecentsSegPill = findViewById(R.id.view_recents_seg_pill);
        segRecentsAll = findViewById(R.id.seg_recents_all);
        segRecentsMissed = findViewById(R.id.seg_recents_missed);
        segRecentsVoicemail = findViewById(R.id.seg_recents_voicemail);
        btnVmEdit = findViewById(R.id.btn_vm_edit);
        btnDialAddContact = findViewById(R.id.btn_dial_add_contact);
        tvContactsAlphaBubble = findViewById(R.id.tv_contacts_alpha_bubble);
        contactsAlphaIndex = findViewById(R.id.contacts_alpha_index);
        etRecentsSearch = findViewById(R.id.et_recents_search);
        etContactsSearch = findViewById(R.id.et_contacts_search);
        btnRecentsSearchClear = findViewById(R.id.btn_recents_search_clear);
        btnContactsSearchClear = findViewById(R.id.btn_contacts_search_clear);
        tvRecentsEmpty = findViewById(R.id.tv_recents_empty);
        tvContactsEmpty = findViewById(R.id.tv_contacts_empty);
        bottomDockShell = findViewById(R.id.bottom_dock_shell);
        viewDockActivePill = findViewById(R.id.view_dock_active_pill);

        rowAutoCallRecord = findViewById(R.id.row_auto_call_record);
        tvValCallRecord = findViewById(R.id.tv_val_call_record);
        btnToggleBannerMode = findViewById(R.id.btn_toggle_banner_mode);
        tvValBannerMode = findViewById(R.id.tv_val_banner_mode);
        btnOverlayAccess = findViewById(R.id.btn_overlay_access);
        btnFullScreenAccess = findViewById(R.id.btn_full_screen_access);
        btnToggleProximity = findViewById(R.id.btn_toggle_proximity);
        tvValProximity = findViewById(R.id.tv_val_proximity);
        rowDoubleTapCall = findViewById(R.id.row_double_tap_call);
        tvValDoubleTapCall = findViewById(R.id.tv_val_double_tap_call);
        rowShowContactDetails = findViewById(R.id.row_show_contact_details);
        tvValShowContactDetails = findViewById(R.id.tv_val_show_contact_details);
        rowUnknownVoicemail = findViewById(R.id.row_unknown_voicemail);
        tvValUnknownVoicemail = findViewById(R.id.tv_val_unknown_voicemail);
        rowBlockedNumbers = findViewById(R.id.row_blocked_numbers);
        tvValBlockedCount = findViewById(R.id.tv_val_blocked_count);
        btnCycleRingTimeout = findViewById(R.id.btn_cycle_ring_timeout);
        tvValRingTimeout = findViewById(R.id.tv_val_ring_timeout);
        btnCycleMaxRecord = findViewById(R.id.btn_cycle_max_record);
        tvValMaxRecord = findViewById(R.id.tv_val_max_record);
        btnCycleTranscriptLang = findViewById(R.id.btn_cycle_transcript_lang);
        tvValTranscriptLang = findViewById(R.id.tv_val_transcript_lang);
        tvValGreeting = findViewById(R.id.tv_val_greeting);
        btnCleanStorage = findViewById(R.id.btn_clean_storage);
        cardVmRootRequired = findViewById(R.id.card_vm_root_required);
        btnVmGrantRoot = findViewById(R.id.btn_vm_grant_root);
        rowCheckUpdates = findViewById(R.id.row_check_updates);
        tvValAppVersion = findViewById(R.id.tv_val_app_version);
        tvUpdateAction = findViewById(R.id.tv_update_action);
        btnTelegramLink = findViewById(R.id.btn_telegram_link);

        listRecents = findViewById(R.id.list_recents);
        listContacts = findViewById(R.id.list_contacts);
        listVoicemails = findViewById(R.id.list_voicemails);

        tabPanels = new View[]{
                findViewById(R.id.panel_recents),
                findViewById(R.id.panel_contacts),
                findViewById(R.id.panel_keypad),
                findViewById(R.id.panel_voicemails),
                findViewById(R.id.panel_setup)
        };
        tabDockViews = new View[]{
                findViewById(R.id.tab_recents),
                findViewById(R.id.tab_contacts),
                findViewById(R.id.tab_keypad),
                findViewById(R.id.tab_voicemails),
                findViewById(R.id.tab_setup)
        };
        tabIcons = new ImageView[]{
                findViewById(R.id.ic_tab_recents),
                findViewById(R.id.ic_tab_contacts),
                findViewById(R.id.ic_tab_keypad),
                findViewById(R.id.ic_tab_voicemails),
                findViewById(R.id.ic_tab_setup)
        };
        tabLabels = new TextView[]{
                findViewById(R.id.lbl_tab_recents),
                findViewById(R.id.lbl_tab_contacts),
                findViewById(R.id.lbl_tab_keypad),
                findViewById(R.id.lbl_tab_voicemails),
                findViewById(R.id.lbl_tab_setup)
        };
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleDialIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        CallSessionManager.getInstance().addListener(this);
        LiveVoicemailApp.ioExecutor().execute(() -> {
            if (GreetingManager.checkAndApplyExpiry(getApplicationContext())) {
                runOnUiThread(this::refreshVoicemailSettings);
            }
        });
        refreshStatus();
        refreshRootAccessAsync(false, false);
        if (!onboardingCheckedOnOpen) {
            onboardingCheckedOnOpen = true;
            maybeStartInstallOnboarding();
        } else if (onboardingFlowActive) {
            advanceOnboardingStep();
        }
        loadRecentsAsync();
        loadContactsAsync();
        loadVoicemailsAsync();
    }

    @Override
    protected void onStop() {
        CallSessionManager.getInstance().removeListener(this);
        stopAudioPlayback();
        disarmArmedCall(false);
        if (isFinishing() && activeSetupDialog != null && activeSetupDialog.isShowing()) {
            activeSetupDialog.dismiss();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (toneGenerator != null) {
            try {
                toneGenerator.release();
            } catch (Exception ignored) {
            }
            toneGenerator = null;
        }
        super.onDestroy();
    }

    private boolean sawActiveCallSession = false;

    @Override
    public void onSessionUpdated() {
        runOnUiThread(() -> {
            refreshActiveCallBanner();
            boolean hasCall = CallSessionManager.getInstance().getActiveCall() != null;
            if (sawActiveCallSession && !hasCall) {
                mainHandler.postDelayed(() -> {
                    loadRecentsAsync();
                    loadVoicemailsAsync();
                }, 800L);
            }
            sawActiveCallSession = hasCall;
        });
    }

    private void handleDialIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        int requestedTab = intent.getIntExtra(EXTRA_OPEN_TAB, -1);
        if (requestedTab >= 0 && requestedTab <= 4) {
            if (requestedTab == 0 && intent.getBooleanExtra(EXTRA_RECENTS_MISSED_ONLY, false)) {
                recentsFilterMode = RECENTS_FILTER_MISSED;
                updateRecentsSegment();
            }
            selectTab(requestedTab);
        }
        String smsTarget = intent.getStringExtra(EXTRA_SMS_NUMBER);
        if (smsTarget != null && !smsTarget.trim().isEmpty()) {
            intent.removeExtra(EXTRA_SMS_NUMBER);
            cancelMissedCallsSafe();
            sendSmsTo(smsTarget.trim());
            return;
        }
        if (Intent.ACTION_CALL_BUTTON.equals(intent.getAction())) {
            selectTab(2);
            return;
        }
        if (intent.getData() != null && "tel".equals(intent.getData().getScheme())) {
            dialBuffer.setLength(0);
            dialBuffer.append(intent.getData().getSchemeSpecificPart());
            updateDialDisplay();
            selectTab(2);
        }
    }

    private void setupDialPad() {
        GridLayout grid = findViewById(R.id.dial_pad_grid);
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};
        String[] subs = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", ""};
        float density = getResources().getDisplayMetrics().density;
        int circleSize = (int) (density * 78);

        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            FrameLayout wrapper = new FrameLayout(this);
            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.height = 0;
            glp.columnSpec = GridLayout.spec(i % 3, 1f);
            glp.rowSpec = GridLayout.spec(i / 3, 1f);
            wrapper.setLayoutParams(glp);

            LinearLayout circle = new LinearLayout(this);
            circle.setOrientation(LinearLayout.VERTICAL);
            circle.setGravity(Gravity.CENTER);
            circle.setBackgroundResource(R.drawable.bg_ios_key_circle);
            circle.setClickable(true);
            circle.setFocusable(true);
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER);
            circle.setLayoutParams(clp);

            TextView digitTv = new TextView(this);
            digitTv.setText(key);
            digitTv.setTextColor(Color.WHITE);
            digitTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, "*".equals(key) ? 32f : 29f);
            digitTv.setGravity(Gravity.CENTER);
            digitTv.setIncludeFontPadding(false);
            circle.addView(digitTv);

            if (!subs[i].isEmpty()) {
                TextView subTv = new TextView(this);
                subTv.setText(subs[i]);
                subTv.setTextColor(Color.parseColor("#B8B8BE"));
                subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                subTv.setLetterSpacing(0.15f);
                subTv.setGravity(Gravity.CENTER);
                subTv.setIncludeFontPadding(false);
                circle.addView(subTv);
            }

            UiMotion.attachIosPressSpring(circle, 0.91f, true);
            circle.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                playDialTone(key);
                dialBuffer.append(key);
                updateDialDisplay();
            });
            if ("0".equals(key)) {
                circle.setOnLongClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    dialBuffer.append('+');
                    updateDialDisplay();
                    return true;
                });
            } else if (key.charAt(0) >= '2' && key.charAt(0) <= '9') {
                circle.setOnLongClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    handleSpeedDialLongPress(key);
                    return true;
                });
            }
            wrapper.addView(circle);
            grid.addView(wrapper);
        }

        tvDialNumber.setOnLongClickListener(v -> {
            showDialNumberMenu();
            return true;
        });
        btnDialAddContact.setOnClickListener(v -> openAddContact(dialBuffer.toString()));

        View btnCall = findViewById(R.id.btn_place_call);
        UiMotion.attachIosPressSpring(btnCall);
        UiMotion.attachIosPressSpring(btnBackspace);

        btnBackspace.setOnClickListener(v -> {
            if (dialBuffer.length() > 0) {
                dialBuffer.deleteCharAt(dialBuffer.length() - 1);
                updateDialDisplay();
            }
        });
        btnBackspace.setOnLongClickListener(v -> {
            dialBuffer.setLength(0);
            updateDialDisplay();
            return true;
        });
        btnCall.setOnClickListener(v -> {
            if (dialBuffer.length() == 0 && !allRecents.isEmpty()) {
                dialBuffer.append(allRecents.get(0).number);
                updateDialDisplay();
            } else {
                placeCall(dialBuffer.toString());
            }
        });
        updateDialDisplay();
    }

    private void updateDialDisplay() {
        String num = dialBuffer.toString();
        String shown = DialerFormatters.formatPhoneDisplay(num);
        tvDialNumber.setText(shown);
        if (shown.length() > 16) {
            tvDialNumber.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        } else if (shown.length() > 12) {
            tvDialNumber.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        } else {
            tvDialNumber.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f);
        }
        btnBackspace.setVisibility(num.isEmpty() ? View.INVISIBLE : View.VISIBLE);

        updateDialSuggestions(num);
    }

    private static final class DialSuggestion {
        final String name;
        final String subtitle;
        final String number;
        final String digitsOnly;

        DialSuggestion(String name, String subtitle, String number, String digitsOnly) {
            this.name = name;
            this.subtitle = subtitle;
            this.number = number;
            this.digitsOnly = digitsOnly;
        }
    }

    private void updateDialSuggestions(String input) {
        String digits = DialerFormatters.digitsOnly(input);
        layoutDialMatches.removeAllViews();
        if (digits.isEmpty()) {
            layoutDialMatches.setVisibility(View.GONE);
            tvDialMatch.setVisibility(View.GONE);
            btnDialAddContact.setVisibility(View.GONE);
            return;
        }

        List<DialSuggestion> matches = new ArrayList<>(4);
        Set<String> seenKeys = new LinkedHashSet<>();
        String exactName = "";
        boolean exactIsSavedContact = false;

        for (ContactEntry c : allContacts) {
            if (c.digitsOnly.equals(digits)
                    || (digits.length() >= 7 && c.digitsOnly.endsWith(digits))) {
                exactName = c.name;
                exactIsSavedContact = true;
            }
            if (c.digitsOnly.contains(digits) || c.t9Name.contains(digits)) {
                String k = LiveVoicemailApp.normalizeNumberKey(c.number);
                String dk = k.isEmpty() ? c.digitsOnly : k;
                if (seenKeys.add(dk) && matches.size() < 4) {
                    String sub = LiveVoicemailApp.shouldHideDetailsForContact(this, c.name)
                            ? "Saved Contact"
                            : DialerFormatters.formatPhoneDisplay(c.number);
                    matches.add(new DialSuggestion(c.name, sub, c.number, c.digitsOnly));
                }
            }
        }

        for (RecentEntry r : allRecents) {
            if (r.number.isEmpty()) {
                continue;
            }
            String rd = DialerFormatters.digitsOnly(r.number);
            String label = !r.contactName.isEmpty()
                    ? r.contactName
                    : (!r.cnapName.isEmpty() ? r.cnapName : DialerFormatters.formatPhoneDisplay(r.number));
            if (exactName.isEmpty() && (rd.equals(digits) || (digits.length() >= 7 && rd.endsWith(digits)))) {
                exactName = !r.contactName.isEmpty() ? r.contactName
                        : (!r.cnapName.isEmpty() ? ("SIM: " + r.cnapName) : "");
                exactIsSavedContact = !r.contactName.isEmpty();
            }
            String t9Label = DialerFormatters.toT9Digits(label);
            if (rd.contains(digits) || t9Label.contains(digits)) {
                String k = LiveVoicemailApp.normalizeNumberKey(r.number);
                String dk = k.isEmpty() ? rd : k;
                if (seenKeys.add(dk) && matches.size() < 4) {
                    String tag;
                    if (!r.contactName.isEmpty()) {
                        tag = LiveVoicemailApp.shouldHideDetailsForContact(this, r.contactName)
                                ? "Recent · Contact"
                                : ("Recent · " + DialerFormatters.formatPhoneDisplay(r.number));
                    } else {
                        tag = !r.cnapName.isEmpty()
                                ? ("Recent · SIM: " + r.cnapName)
                                : ("Recent · " + DialerFormatters.formatPhoneDisplay(r.number));
                    }
                    matches.add(new DialSuggestion(label, tag, r.number, rd));
                }
            }
        }

        if (matches.size() < 4) {
            Map<String, ?> cnapMap = getSharedPreferences(LiveVoicemailApp.CNAP_PREFS_NAME, MODE_PRIVATE).getAll();
            for (Map.Entry<String, ?> entry : cnapMap.entrySet()) {
                if (!(entry.getValue() instanceof String)) {
                    continue;
                }
                String kNum = entry.getKey();
                String cname = ((String) entry.getValue()).trim();
                if (kNum.isEmpty() || cname.isEmpty()) {
                    continue;
                }
                String t9 = DialerFormatters.toT9Digits(cname);
                if (kNum.contains(digits) || t9.contains(digits)) {
                    if (seenKeys.add(kNum) && matches.size() < 4) {
                        matches.add(new DialSuggestion(
                                cname, "Verified SIM · " + DialerFormatters.formatPhoneDisplay(kNum),
                                kNum, kNum));
                    }
                }
            }
        }

        if (!exactName.isEmpty()) {
            tvDialMatch.setText(exactName);
            tvDialMatch.setVisibility(View.VISIBLE);
            btnDialAddContact.setVisibility(exactIsSavedContact ? View.GONE : View.VISIBLE);
        } else {
            tvDialMatch.setVisibility(View.GONE);
            btnDialAddContact.setVisibility(View.VISIBLE);
        }

        if (matches.isEmpty()) {
            layoutDialMatches.setVisibility(View.GONE);
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        int padH = (int) (density * 14);
        int padV = (int) (density * 10);
        int iconSz = (int) (density * 22);

        for (int i = 0; i < matches.size(); i++) {
            final DialSuggestion match = matches.get(i);
            if (i > 0) {
                View divider = new View(this);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, (int) Math.max(1f, density));
                dlp.setMargins(padH, 0, padH, 0);
                divider.setLayoutParams(dlp);
                divider.setBackgroundColor(getColor(R.color.divider));
                layoutDialMatches.addView(divider);
            }

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(padH, padV, padH, padV);
            row.setClickable(true);
            row.setFocusable(true);
            UiMotion.attachIosPressSpring(row, 0.98f, false);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView nameTv = new TextView(this);
            nameTv.setText(match.name);
            nameTv.setTextColor(Color.WHITE);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            nameTv.setSingleLine(true);
            textCol.addView(nameTv);

            TextView numTv = new TextView(this);
            numTv.setText(match.subtitle);
            numTv.setTextColor(getColor(R.color.text_secondary));
            numTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            numTv.setSingleLine(true);
            textCol.addView(numTv);

            ImageView callIv = new ImageView(this);
            callIv.setLayoutParams(new LinearLayout.LayoutParams(iconSz, iconSz));
            callIv.setImageResource(R.drawable.ic_call);
            callIv.setColorFilter(getColor(R.color.ios_green));
            callIv.setOnClickListener(v -> placeCall(match.number));

            row.addView(textCol);
            row.addView(callIv);
            row.setOnClickListener(v -> {
                if (match.digitsOnly.equals(DialerFormatters.digitsOnly(dialBuffer.toString()))) {
                    placeCall(match.number);
                } else {
                    dialBuffer.setLength(0);
                    dialBuffer.append(match.number);
                    updateDialDisplay();
                }
            });
            layoutDialMatches.addView(row);
        }
        layoutDialMatches.setVisibility(View.VISIBLE);
    }

    private void handleSpeedDialLongPress(String digit) {
        LiveVoicemailApp.SpeedDialEntry assigned = LiveVoicemailApp.getSpeedDial(this, digit);
        if (assigned != null) {
            String title = !assigned.name.isEmpty()
                    ? assigned.name : DialerFormatters.formatPhoneDisplay(assigned.number);
            Toast.makeText(this, "Speed Dial " + digit + ": " + title, Toast.LENGTH_SHORT).show();
            placeCall(assigned.number);
            return;
        }
        showAssignSpeedDialDialog(digit);
    }

    private void showAssignSpeedDialDialog(String digit) {
        if (allContacts.isEmpty()) {
            Toast.makeText(this, "No contacts loaded for Speed Dial " + digit, Toast.LENGTH_SHORT).show();
            return;
        }
        List<ContactEntry> candidates = new ArrayList<>();
        for (ContactEntry c : allContacts) {
            if (c.starred) {
                candidates.add(c);
            }
        }
        for (ContactEntry c : allContacts) {
            if (!c.starred) {
                candidates.add(c);
            }
            if (candidates.size() >= 60) {
                break;
            }
        }
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            ContactEntry c = candidates.get(i);
            labels[i] = (c.starred ? "★ " : "") + c.name + "  ·  "
                    + DialerFormatters.formatPhoneDisplay(c.number);
        }
        LiquidGlassDialog.showChoices(
                this,
                "Assign Speed Dial Key " + digit,
                "Hold digit " + digit + " on Keypad to dial",
                labels,
                which -> {
                    ContactEntry picked = candidates.get(which);
                    LiveVoicemailApp.setSpeedDial(this, digit, picked.number, picked.name);
                    Toast.makeText(this, "Key " + digit + " assigned to " + picked.name, Toast.LENGTH_SHORT).show();
                },
                "Cancel");
    }

    private void showSpeedDialManagerDialog() {
        String[] items = new String[8];
        for (int d = 2; d <= 9; d++) {
            String key = String.valueOf(d);
            LiveVoicemailApp.SpeedDialEntry sd = LiveVoicemailApp.getSpeedDial(this, key);
            items[d - 2] = sd == null
                    ? ("Key " + key + ": (Unassigned)")
                    : ("Key " + key + ": " + (sd.name.isEmpty()
                    ? DialerFormatters.formatPhoneDisplay(sd.number) : sd.name));
        }
        LiquidGlassDialog.showChoices(
                this,
                "Speed Dial (Long-Press 2–9)",
                "Tap any key to assign or manage",
                items,
                which -> {
                    String digit = String.valueOf(which + 2);
                    LiveVoicemailApp.SpeedDialEntry existing = LiveVoicemailApp.getSpeedDial(this, digit);
                    if (existing == null) {
                        showAssignSpeedDialDialog(digit);
                    } else {
                        String[] acts = {"Call " + existing.name, "Change Contact", "Clear Key " + digit};
                        LiquidGlassDialog.showChoices(
                                this,
                                "Speed Dial Key " + digit,
                                existing.name,
                                acts,
                                w2 -> {
                                    if (w2 == 0) {
                                        placeCall(existing.number);
                                    } else if (w2 == 1) {
                                        showAssignSpeedDialDialog(digit);
                                    } else {
                                        LiveVoicemailApp.clearSpeedDial(this, digit);
                                        Toast.makeText(this, "Cleared Key " + digit, Toast.LENGTH_SHORT).show();
                                    }
                                },
                                "Cancel");
                    }
                },
                "Close");
    }

    private void setupLists() {
        recentAdapter = new RecentAdapter();
        listRecents = findViewById(R.id.list_recents);
        listRecents.setAdapter(recentAdapter);
        listRecents.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < filteredRecents.size() && view != null) {
                RecentEntry item = filteredRecents.get(position);
                if (recentsEditMode) {
                    toggleRecentSelection(item, view);
                    return;
                }
                Object tag = view.getTag();
                if (tag instanceof RecentHolder) {
                    RecentHolder h = (RecentHolder) tag;
                    handleCardTapToCall(recentConfirmKey(item), item.number, h.rightNormal, h.confirmPill);
                }
            }
        });
        listRecents.setOnItemLongClickListener((parent, view, position, id) -> {
            if (!recentsEditMode && position >= 0 && position < filteredRecents.size()) {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                showRecentLongPressMenu(filteredRecents.get(position));
                return true;
            }
            return false;
        });

        contactAdapter = new ContactAdapter();
        listContacts.setAdapter(contactAdapter);
        listContacts.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < contactRows.size()) {
                ContactRow row = contactRows.get(position);
                if (!row.isHeader() && row.contact != null) {
                    Object tag = view != null ? view.getTag() : null;
                    if (tag instanceof ContactHolder) {
                        ContactHolder h = (ContactHolder) tag;
                        handleCardTapToCall(contactConfirmKey(row.contact),
                                row.contact.number, h.rightNormal, h.confirmPill);
                    } else {
                        placeCall(row.contact.number);
                    }
                }
            }
        });
        listContacts.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < contactRows.size()) {
                ContactRow row = contactRows.get(position);
                if (!row.isHeader() && row.contact != null) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    showContactLongPressMenu(row.contact);
                    return true;
                }
            }
            return false;
        });
        contactsAlphaIndex.setOnLetterSelectedListener((letter, touching) -> {
            if (touching) {
                tvContactsAlphaBubble.setText(letter);
                tvContactsAlphaBubble.setVisibility(View.VISIBLE);
                int targetPos = findSectionScrollPosition(letter);
                if (targetPos >= 0) {
                    listContacts.setSelectionFromTop(targetPos, 0);
                }
            } else {
                tvContactsAlphaBubble.setVisibility(View.GONE);
            }
        });

        voicemails.clear();
        voicemails.addAll(VoicemailStore.getCachedVoicemails());
        recordings.clear();
        recordings.addAll(VoicemailStore.getCachedRecordings());
        if (!voicemails.isEmpty()) {
            voicemailsLoadedOnce = true;
        }
        if (!recordings.isEmpty()) {
            recordingsLoadedOnce = true;
        }

        voicemailAdapter = new VoicemailAdapter();
        listVoicemails.setAdapter(voicemailAdapter);
        listVoicemails.setOnItemClickListener((parent, view, position, id) -> {
            List<VoicemailStore.VoicemailEntry> active = activeMediaList();
            if (position >= 0 && position < active.size()) {
                VoicemailStore.VoicemailEntry entry = active.get(position);
                if (entry.id.equals(expandedVmId)) {
                    expandedVmId = null;
                } else {
                    expandedVmId = entry.id;
                    if (entry.unread) {
                        LiveVoicemailApp.ioExecutor().execute(() -> {
                            VoicemailStore.markRead(entry);
                            loadVoicemailsAsync();
                        });
                    }
                }
                voicemailAdapter.notifyDataSetChanged();
            }
        });
        listVoicemails.setOnItemLongClickListener((parent, view, position, id) -> {
            List<VoicemailStore.VoicemailEntry> active = activeMediaList();
            if (position >= 0 && position < active.size()) {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                showVoicemailLongPressMenu(active.get(position));
                return true;
            }
            return false;
        });
    }

    private void setupActions() {
        View[] tabViews = tabDockViews != null ? tabDockViews : new View[]{
                findViewById(R.id.tab_recents),
                findViewById(R.id.tab_contacts),
                findViewById(R.id.tab_keypad),
                findViewById(R.id.tab_voicemails),
                findViewById(R.id.tab_setup)
        };
        for (int i = 0; i < tabViews.length; i++) {
            final int idx = i;
            UiMotion.attachIosPressSpring(tabViews[i], 0.94f, false);
            tabViews[i].setOnClickListener(v -> selectTab(idx));
        }
        if (bottomDockShell instanceof LiquidGlassDockView) {
            View bar = findViewById(R.id.bottom_tab_bar);
            ((LiquidGlassDockView) bottomDockShell).configure(
                    viewDockActivePill, bar, tabViews,
                    new LiquidGlassDockView.OnDockScrubListener() {
                        @Override
                        public void onScrubStart() {
                            disarmArmedCall(false);
                            hideKeyboard();
                        }

                        @Override
                        public void onScrubHoverTab(int tabIndex) {
                            selectTab(tabIndex, false, false, false);
                        }

                        @Override
                        public void onScrubEnd(int landedTabIndex) {
                            selectTab(landedTabIndex, false, true, true);
                        }
                    });
        }

        btnReturnToCall.setOnClickListener(v -> CallSessionManager.getInstance().launchInCallUi());

        View btnAddContact = findViewById(R.id.btn_add_contact);
        UiMotion.attachIosPressSpring(btnRecentsEdit, 0.92f, true);
        UiMotion.attachIosPressSpring(btnRecentsOptions, 0.92f, true);
        UiMotion.attachIosPressSpring(btnRecentsSelectAll, 0.94f, true);
        UiMotion.attachIosPressSpring(btnRecentsDeleteSelected, 0.94f, true);
        UiMotion.attachIosPressSpring(btnAddContact, 0.90f, true);
        btnRecentsEdit.setOnClickListener(v -> toggleRecentsEditMode());
        if (btnRecentsOptions != null) {
            btnRecentsOptions.setOnClickListener(v -> showRecentsMenu());
        }
        if (btnRecentsSelectAll != null) {
            btnRecentsSelectAll.setOnClickListener(v -> toggleSelectAllRecents());
        }
        if (btnRecentsDeleteSelected != null) {
            btnRecentsDeleteSelected.setOnClickListener(v -> deleteSelectedRecents());
        }
        btnAddContact.setOnClickListener(v -> openAddContact(""));

        segRecentsAll.setOnClickListener(v -> {
            recentsFilterMode = RECENTS_FILTER_ALL;
            updateRecentsSegment();
            applyRecentsFilter();
        });
        segRecentsMissed.setOnClickListener(v -> {
            recentsFilterMode = RECENTS_FILTER_MISSED;
            updateRecentsSegment();
            applyRecentsFilter();
        });
        if (segRecentsVoicemail != null) {
            UiMotion.attachIosPressSpring(segRecentsVoicemail, 0.95f, true);
            segRecentsVoicemail.setOnClickListener(v -> {
                recentsFilterMode = RECENTS_FILTER_VOICEMAIL;
                updateRecentsSegment();
                applyRecentsFilter();
            });
        }
        updateRecentsSegment();

        if (btnRecentsSearchClear != null) {
            UiMotion.attachIosPressSpring(btnRecentsSearchClear, 0.88f, true);
            btnRecentsSearchClear.setOnClickListener(v -> {
                if (etRecentsSearch != null) {
                    etRecentsSearch.setText("");
                }
            });
        }
        if (btnContactsSearchClear != null) {
            UiMotion.attachIosPressSpring(btnContactsSearchClear, 0.88f, true);
            btnContactsSearchClear.setOnClickListener(v -> {
                if (etContactsSearch != null) {
                    etContactsSearch.setText("");
                }
            });
        }
        if (btnVmSearchClear != null) {
            UiMotion.attachIosPressSpring(btnVmSearchClear, 0.88f, true);
            btnVmSearchClear.setOnClickListener(v -> {
                if (etVmSearch != null) {
                    etVmSearch.setText("");
                }
            });
        }

        etRecentsSearch.addTextChangedListener(simpleWatcher(text -> {
            recentsQuery = text.trim().toLowerCase(Locale.ROOT);
            UiMotion.animateVisibility(btnRecentsSearchClear, !recentsQuery.isEmpty());
            applyRecentsFilter();
        }));
        etContactsSearch.addTextChangedListener(simpleWatcher(text -> {
            contactsQuery = text.trim().toLowerCase(Locale.ROOT);
            UiMotion.animateVisibility(btnContactsSearchClear, !contactsQuery.isEmpty());
            applyContactsFilter();
        }));
        if (etVmSearch != null) {
            etVmSearch.addTextChangedListener(simpleWatcher(text -> {
                vmQuery = text.trim().toLowerCase(Locale.ROOT);
                UiMotion.animateVisibility(btnVmSearchClear, !vmQuery.isEmpty());
                updateVoicemailSegmentUi();
            }));
        }

        btnVmEdit.setOnClickListener(v -> {
            voicemailEditMode = !voicemailEditMode;
            btnVmEdit.setText(voicemailEditMode ? "Done" : "Edit");
            voicemailAdapter.notifyDataSetChanged();
        });

        segVmVoicemails.setOnClickListener(v -> {
            showRecordingsFeed = false;
            updateVoicemailSegmentUi();
        });
        segVmRecordings.setOnClickListener(v -> {
            showRecordingsFeed = true;
            updateVoicemailSegmentUi();
        });
        updateVoicemailSegmentUi();

        View greetingBtn = findViewById(R.id.btn_vm_greeting);
        View settingsGreetingRow = findViewById(R.id.row_settings_greeting);
        UiMotion.attachIosPressSpring(greetingBtn, 0.94f, true);
        UiMotion.attachIosPressSpring(settingsGreetingRow, 0.98f, false);
        UiMotion.attachIosPressSpring(segRecentsAll, 0.95f, true);
        UiMotion.attachIosPressSpring(segRecentsMissed, 0.95f, true);
        UiMotion.attachIosPressSpring(segVmVoicemails, 0.95f, true);
        UiMotion.attachIosPressSpring(segVmRecordings, 0.95f, true);
        greetingBtn.setOnClickListener(v -> openGreetingStudio());
        settingsGreetingRow.setOnClickListener(v -> openGreetingStudio());

        rowAutoCallRecord.setOnClickListener(v -> {
            boolean next = !LiveVoicemailApp.isAutoCallRecordEnabled(this);
            LiveVoicemailApp.setAutoCallRecordEnabled(this, next);
            refreshStatus();
        });
        btnToggleBannerMode.setOnClickListener(v -> {
            boolean next = !LiveVoicemailApp.isCallBannerWhenUnlocked(this);
            LiveVoicemailApp.setCallBannerWhenUnlocked(this, next);
            refreshStatus();
        });
        btnToggleProximity.setOnClickListener(v -> {
            boolean next = !LiveVoicemailApp.isProximityScreenOffEnabled(this);
            LiveVoicemailApp.setProximityScreenOffEnabled(this, next);
            CallSessionManager.getInstance().refreshProximityState();
            refreshStatus();
        });
        UiMotion.attachIosPressSpring(rowDoubleTapCall, 0.98f, false);
        rowDoubleTapCall.setOnClickListener(v -> {
            boolean next = !LiveVoicemailApp.isDoubleTapToCallEnabled(this);
            LiveVoicemailApp.setDoubleTapToCallEnabled(this, next);
            disarmArmedCall(false);
            refreshStatus();
        });
        UiMotion.attachIosPressSpring(rowShowContactDetails, 0.98f, false);
        rowShowContactDetails.setOnClickListener(v -> {
            boolean next = !LiveVoicemailApp.isShowContactCallDetailsEnabled(this);
            LiveVoicemailApp.setShowContactCallDetailsEnabled(this, next);
            refreshStatus();
            if (recentAdapter != null) {
                recentAdapter.notifyDataSetChanged();
            }
            if (voicemailAdapter != null) {
                voicemailAdapter.notifyDataSetChanged();
            }
            updateDialSuggestions(dialBuffer.toString());
        });
        if (rowUnknownVoicemail != null) {
            UiMotion.attachIosPressSpring(rowUnknownVoicemail, 0.98f, false);
            rowUnknownVoicemail.setOnClickListener(v -> {
                boolean next = !LiveVoicemailApp.isUnknownToVoicemailEnabled(this);
                LiveVoicemailApp.setUnknownToVoicemailEnabled(this, next);
                if (next) {
                    requestCallScreeningRoleIfNeeded();
                }
                refreshStatus();
                Toast.makeText(this,
                        next ? "Unsaved callers will route silently to Live Voicemail"
                                : "Unknown callers will ring normally",
                        Toast.LENGTH_SHORT).show();
            });
        }
        if (rowBlockedNumbers != null) {
            UiMotion.attachIosPressSpring(rowBlockedNumbers, 0.98f, false);
            rowBlockedNumbers.setOnClickListener(v -> showBlockedNumbersSheet());
        }

        findViewById(R.id.btn_set_default_dialer).setOnClickListener(v -> requestDialerRole());
        findViewById(R.id.btn_request_perms).setOnClickListener(v -> requestMissingPermissions());
        btnOverlayAccess.setOnClickListener(v -> openOverlaySettings());
        btnFullScreenAccess.setOnClickListener(v -> openFullScreenIntentSettings());
        findViewById(R.id.btn_sound_settings).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "Open Android Sound settings", Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btn_check_helpers).setOnClickListener(v -> {
            tvPalStatus.setVisibility(View.VISIBLE);
            tvPalStatus.setText("Checking root, PAL helpers, and speech...");
            final android.content.Context appCtx = getApplicationContext();
            LiveVoicemailApp.ioExecutor().execute(() -> {
                String result = PrivilegedAudioBridge.runSelfCheck(appCtx);
                runOnUiThread(() -> tvPalStatus.setText(result));
            });
        });

        btnCycleRingTimeout.setOnClickListener(v -> {
            int cur = LiveVoicemailApp.getRingTimeoutSec(this);
            int next = (cur == 0) ? 5 : (cur == 5) ? 10 : (cur == 10) ? 15 : (cur == 15) ? 20 : 0;
            LiveVoicemailApp.setRingTimeoutSec(this, next);
            refreshVoicemailSettings();
        });

        btnCycleMaxRecord.setOnClickListener(v -> {
            int cur = LiveVoicemailApp.getMaxRecordSec(this);
            int next = (cur == 30) ? 60 : (cur == 60) ? 120 : (cur == 120) ? 180 : (cur == 180) ? 300 : 30;
            LiveVoicemailApp.setMaxRecordSec(this, next);
            refreshVoicemailSettings();
        });

        btnCycleTranscriptLang.setOnClickListener(v -> {
            String cur = LiveVoicemailApp.getTranscriptLang(this);
            String next = LiveVoicemailApp.LANG_HINGLISH.equals(cur)
                    ? LiveVoicemailApp.LANG_HINDI
                    : (LiveVoicemailApp.LANG_HINDI.equals(cur)
                    ? LiveVoicemailApp.LANG_ENGLISH : LiveVoicemailApp.LANG_HINGLISH);
            LiveVoicemailApp.setTranscriptLang(this, next);
            LiveVoicemailApp.ioExecutor().execute(() -> LiveTranscriber.preloadLanguageModel(
                    getApplicationContext(), next));
            refreshVoicemailSettings();
        });

        btnCleanStorage.setOnClickListener(v -> {
            final android.content.Context appCtx = getApplicationContext();
            LiveVoicemailApp.ioExecutor().execute(() -> {
                int removed = LiveVoicemailApp.cleanStaleStorage(appCtx);
                String summary = LiveVoicemailApp.getStorageSummary(appCtx);
                runOnUiThread(() -> {
                    tvStorageSummary.setText(summary);
                    Toast.makeText(this,
                            removed == 0 ? "Storage already clean" : "Removed " + removed + " temp/orphan files",
                            Toast.LENGTH_SHORT).show();
                });
            });
        });

        UiMotion.attachIosPressSpring(btnVmGrantRoot, 0.94f, true);
        btnVmGrantRoot.setOnClickListener(v -> refreshRootAccessAsync(true, true));

        UiMotion.attachIosPressSpring(rowCheckUpdates, 0.98f, false);
        rowCheckUpdates.setOnClickListener(v -> checkForGitHubUpdate());
        if (tvValAppVersion != null) {
            tvValAppVersion.setText("Version " + AppUpdater.getCurrentVersionName(this) + " · GitHub Releases");
        }

        UiMotion.attachIosPressSpring(btnTelegramLink, 0.94f, true);
        btnTelegramLink.setOnClickListener(v -> openTelegramSupport());
    }

    private void selectTab(int idx) {
        selectTab(idx, true, true, true);
    }

    private void selectTab(int idx, boolean animatePanelSwitch, boolean moveDockPill, boolean refreshTabData) {
        int prevTab = lastRenderedTab;
        boolean animateTransition = animatePanelSwitch && prevTab >= 0 && prevTab != idx;
        boolean animatePillMove = moveDockPill && prevTab >= 0;
        int direction = idx > prevTab ? 1 : -1;
        currentTab = idx;
        lastRenderedTab = idx;
        disarmArmedCall(false);
        hideKeyboard();
        int blue = getColor(R.color.ios_blue);
        int gray = getColor(R.color.text_secondary);

        if (animateTransition) {
            for (int i = 0; i < tabPanels.length; i++) {
                if (i != idx && i != prevTab) {
                    tabPanels[i].animate().cancel();
                    tabPanels[i].setVisibility(View.GONE);
                }
            }
            UiMotion.animateTabSwitch(tabPanels[prevTab], tabPanels[idx], direction);
        } else {
            for (int i = 0; i < tabPanels.length; i++) {
                tabPanels[i].animate().cancel();
                tabPanels[i].setAlpha(1f);
                tabPanels[i].setTranslationX(0f);
                tabPanels[i].setTranslationY(0f);
                tabPanels[i].setScaleX(1f);
                tabPanels[i].setScaleY(1f);
                tabPanels[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            }
            if (prevTab < 0) {
                UiMotion.animateTabEnter(tabPanels[idx]);
            }
        }

        for (int i = 0; i < tabPanels.length; i++) {
            boolean active = (i == idx);
            tabIcons[i].setColorFilter(active ? blue : gray);
            tabIcons[i].animate()
                    .scaleX(active ? 1.08f : 1f)
                    .scaleY(active ? 1.08f : 1f)
                    .setDuration(180L)
                    .setInterpolator(UiMotion.springRelease())
                    .start();
            tabLabels[i].setTextColor(active ? blue : gray);
        }

        if (moveDockPill && tabDockViews != null && idx >= 0 && idx < tabDockViews.length) {
            UiMotion.animateDockPillToTab(viewDockActivePill, tabDockViews[idx], animatePillMove);
        }

        if (!refreshTabData) {
            return;
        }
        if (idx == 0) {
            cancelMissedCallsSafe();
            markMissedCallsSeenAsync();
            loadRecentsAsync();
            updateRecentsSegment();
        } else if (idx == 1) {
            loadContactsAsync();
        } else if (idx == 3) {
            VoicemailNotificationHelper.cancelNewVoicemailNotification(this);
            refreshRootAccessAsync(false, false);
            loadVoicemailsAsync();
            updateVoicemailSegmentUi();
        } else if (idx == 4) {
            refreshRootAccessAsync(false, false);
            refreshStatus();
        }
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        }
    }

    private void updateRecentsSegment() {
        TextView target = recentsFilterMode == RECENTS_FILTER_MISSED ? segRecentsMissed
                : (recentsFilterMode == RECENTS_FILTER_VOICEMAIL && segRecentsVoicemail != null
                ? segRecentsVoicemail : segRecentsAll);
        boolean animate = prevRecentsFilterMode >= 0 && prevRecentsFilterMode != recentsFilterMode;
        prevRecentsFilterMode = recentsFilterMode;
        UiMotion.animateDockPillToTab(viewRecentsSegPill, target, animate);
    }

    private void requestCallScreeningRoleIfNeeded() {
        RoleManager rm = getSystemService(RoleManager.class);
        if (rm == null) {
            return;
        }
        try {
            if (!rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
                    && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                startActivityForResult(
                        rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE_SCREENING);
            }
        } catch (Throwable ignored) {
        }
    }

    private void placeCall(String number) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestMissingPermissions();
            return;
        }
        DialerFormatters.placeCall(this, number);
    }

    private void requestDialerRole() {
        RoleManager rm = getSystemService(RoleManager.class);
        if (rm == null) {
            return;
        }
        if (rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
            Toast.makeText(this, "Already set as Default Phone App", Toast.LENGTH_SHORT).show();
            refreshStatus();
            return;
        }
        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_ROLE_DIALER);
    }

    private void requestMissingPermissions() {
        List<String> missing = new ArrayList<>();
        for (String perm : REQUIRED_PERMISSIONS) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        if (missing.isEmpty()) {
            Toast.makeText(this, "All runtime permissions granted", Toast.LENGTH_SHORT).show();
            refreshStatus();
            return;
        }
        requestPermissions(missing.toArray(new String[0]), REQ_PERMISSIONS);
    }

    private void openOverlaySettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Enable Display over other apps in App Info", Toast.LENGTH_LONG).show();
        }
    }

    private void openFullScreenIntentSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Allow Full-screen notifications in App Info", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ROLE_DIALER) {
            refreshStatus();
            if (onboardingFlowActive) {
                advanceOnboardingStep();
            }
        } else if (requestCode == REQ_INSTALL_UNKNOWN) {
            if (pendingUpdateApkFile != null && pendingUpdateApkFile.exists()
                    && getPackageManager().canRequestPackageInstalls()) {
                File apk = pendingUpdateApkFile;
                pendingUpdateApkFile = null;
                AppUpdater.launchSystemApkInstaller(this, apk);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshStatus();
        loadRecentsAsync();
        loadContactsAsync();
        if (pendingDeleteContact != null) {
            ContactEntry pending = pendingDeleteContact;
            pendingDeleteContact = null;
            if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                deleteContactEntry(pending);
            } else {
                Toast.makeText(this, "Grant Contacts permission to delete contacts", Toast.LENGTH_SHORT).show();
            }
        }
        if (pendingFavoriteContact != null) {
            ContactEntry favTarget = pendingFavoriteContact;
            boolean starVal = pendingFavoriteTarget;
            pendingFavoriteContact = null;
            if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                toggleContactFavorite(favTarget, starVal);
            } else {
                Toast.makeText(this, "Grant Contacts permission to update Favorites", Toast.LENGTH_SHORT).show();
            }
        }
        if (requestCode == REQ_PERMISSIONS && onboardingFlowActive) {
            advanceOnboardingStep();
        }
    }

    private void refreshStatus() {
        RoleManager rm = getSystemService(RoleManager.class);
        boolean isDefault = rm != null && rm.isRoleHeld(RoleManager.ROLE_DIALER);
        int missingCount = 0;
        for (String perm : REQUIRED_PERMISSIONS) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                missingCount++;
            }
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        boolean canFsi = nm != null && nm.canUseFullScreenIntent();
        boolean canOverlay = Settings.canDrawOverlays(this);
        boolean allReady = isDefault && missingCount == 0 && canFsi && canOverlay;

        tvRoleBadge.setText(allReady ? "Ready" : (!isDefault ? "Set Default" : "Needs Setup"));
        tvRoleBadge.setTextColor(getColor(allReady ? R.color.ios_green : R.color.ios_amber));
        cardSetupNeeded.setVisibility(allReady ? View.GONE : View.VISIBLE);
        if (!allReady) {
            List<String> needs = new ArrayList<>();
            if (!isDefault) needs.add("Default Phone Role");
            if (missingCount > 0) needs.add(missingCount + " Runtime Permission(s)");
            if (!canOverlay) needs.add("Overlay Call Banner");
            if (!canFsi) needs.add("Lockscreen Full-Screen Calls");
            tvSetupStatus.setText("Setup needed: " + String.join(" · ", needs));
        }

        boolean autoRec = LiveVoicemailApp.isAutoCallRecordEnabled(this);
        applySettingsPill(tvValCallRecord, autoRec);

        boolean bannerMode = LiveVoicemailApp.isCallBannerWhenUnlocked(this);
        tvValBannerMode.setText(bannerMode ? "Banner ›" : "Full Screen ›");

        boolean proxOn = LiveVoicemailApp.isProximityScreenOffEnabled(this);
        applySettingsPill(tvValProximity, proxOn);

        boolean doubleTapCall = LiveVoicemailApp.isDoubleTapToCallEnabled(this);
        applySettingsPill(tvValDoubleTapCall, doubleTapCall);

        boolean showContactDetails = LiveVoicemailApp.isShowContactCallDetailsEnabled(this);
        applySettingsPill(tvValShowContactDetails, showContactDetails);

        if (tvValUnknownVoicemail != null) {
            applySettingsPill(tvValUnknownVoicemail,
                    LiveVoicemailApp.isUnknownToVoicemailEnabled(this));
        }
        if (tvValBlockedCount != null) {
            final android.content.Context appCtx = getApplicationContext();
            LiveVoicemailApp.ioExecutor().execute(() -> {
                int count = BlockedCallHelper.listBlocked(appCtx).size();
                runOnUiThread(() -> {
                    if (tvValBlockedCount != null) {
                        tvValBlockedCount.setText(count + " blocked ›");
                    }
                });
            });
        }

        refreshRingtoneStatus();
        refreshVoicemailSettings();
        refreshActiveCallBanner();
        refreshVoicemailRootBanner();
    }

    private void applySettingsPill(TextView pill, boolean enabled) {
        pill.setText(enabled ? "ON" : "OFF");
        pill.setBackgroundResource(enabled ? R.drawable.bg_ios_pill_green : R.drawable.bg_ios_pill_glass);
        pill.setTextColor(enabled ? Color.WHITE : getColor(R.color.text_secondary));
    }

    private void refreshRingtoneStatus() {
        String title = "System Default";
        try {
            Uri uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE);
            if (uri != null) {
                Ringtone rt = RingtoneManager.getRingtone(this, uri);
                if (rt != null) {
                    String t = rt.getTitle(this);
                    if (t != null && !t.isEmpty()) {
                        title = t;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        AudioManager am = getSystemService(AudioManager.class);
        int mode = am != null ? am.getRingerMode() : AudioManager.RINGER_MODE_NORMAL;
        String modeName = mode == AudioManager.RINGER_MODE_SILENT ? "Silent"
                : mode == AudioManager.RINGER_MODE_VIBRATE ? "Vibrate Only" : "Ring + Vibrate";
        tvRingtoneStatus.setText(title + " · " + modeName);
    }

    private void refreshVoicemailSettings() {
        int ring = LiveVoicemailApp.getRingTimeoutSec(this);
        int maxRec = LiveVoicemailApp.getMaxRecordSec(this);
        String lang = LiveVoicemailApp.getTranscriptLang(this);
        String langLabel = LiveVoicemailApp.LANG_HINDI.equals(lang)
                ? "Hindi ›"
                : (LiveVoicemailApp.LANG_ENGLISH.equals(lang)
                ? "English ›" : "Hinglish ›");
        tvValRingTimeout.setText(ring == 0 ? "Manual ›" : (ring + "s ›"));
        tvValMaxRecord.setText(maxRec < 60 ? (maxRec + "s ›") : ((maxRec / 60) + " min ›"));
        tvValTranscriptLang.setText(langLabel);
        if (tvValGreeting != null) {
            String profileId = LiveVoicemailApp.getGreetingProfileId(this);
            if (GreetingManager.PROFILE_DEFAULT.equals(profileId)) {
                tvValGreeting.setText("Normal ›");
            } else if (LiveVoicemailApp.getGreetingExpiresAtMs(this) > 0L) {
                tvValGreeting.setText(LiveVoicemailApp.getGreetingLabel(this) + " (Timed) ›");
            } else {
                tvValGreeting.setText(LiveVoicemailApp.getGreetingLabel(this) + " ›");
            }
        }
        tvStorageSummary.setText(LiveVoicemailApp.getStorageSummary(this));
    }

    private void refreshActiveCallBanner() {
        CallSessionManager mgr = CallSessionManager.getInstance();
        boolean active = mgr.getActiveCall() != null
                && mgr.getVoicemailPhase() == CallSessionManager.VoicemailPhase.NONE;
        btnReturnToCall.setVisibility(active ? View.VISIBLE : View.GONE);
        if (active) {
            tvReturnCallLabel.setText("Return to call · " + mgr.getDisplayName()
                    + " (" + UiMotion.formatDurationClock((int) mgr.getCallElapsedSec()) + ")");
        }
    }

    private void loadRecentsAsync() {
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            List<RecentEntry> loaded = new ArrayList<>();
            if (appCtx.checkSelfPermission(Manifest.permission.READ_CALL_LOG)
                    == PackageManager.PERMISSION_GRANTED) {
                DialerFormatters.warmSimCache(appCtx);
                String[] cols = {
                        CallLog.Calls._ID,
                        CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.NUMBER,
                        CallLog.Calls.DATE,
                        CallLog.Calls.TYPE,
                        CallLog.Calls.DURATION,
                        CallLog.Calls.GEOCODED_LOCATION,
                        CallLog.Calls.PREFERRED_DISPLAY_NAME,
                        CallLog.Calls.ASSERTED_DISPLAY_NAME,
                        CallLog.Calls.PHONE_ACCOUNT_ID,
                        CallLog.Calls.NEW,
                        CallLog.Calls.IS_READ
                };
                int unreadMissed = 0;
                Map<String, String> photoLookupCache = new HashMap<>();
                LiveVoicemailApp.VmCallMatcher vmMatcher = LiveVoicemailApp.createVmCallMatcher(appCtx);
                try (Cursor c = queryRecentsSafe(appCtx, cols)) {
                    while (c != null && c.moveToNext()) {
                        long id = c.getLong(0);
                        String rawName = c.getString(1);
                        String num = c.getString(2);
                        long date = c.getLong(3);
                        int type = c.getInt(4);
                        int dur = c.getInt(5);
                        String geo = c.getString(6) != null ? c.getString(6).trim() : "";
                        String prefName = c.getColumnCount() > 7 ? c.getString(7) : null;
                        String assertedName = c.getColumnCount() > 8 ? c.getString(8) : null;
                        String accId = c.getColumnCount() > 9 ? c.getString(9) : null;
                        int isNew = c.getColumnCount() > 10 ? c.getInt(10) : 0;
                        int isRead = c.getColumnCount() > 11 ? c.getInt(11) : 1;

                        if (type == CallLog.Calls.MISSED_TYPE && (isNew == 1 || isRead == 0)) {
                            unreadMissed++;
                        }

                        String cleanNum = num != null ? num.trim() : "";
                        String contactName = rawName != null ? rawName.trim() : "";
                        if (contactName.equals(cleanNum)) {
                            contactName = "";
                        }

                        String cnap = pickCnap(prefName, assertedName,
                                LiveVoicemailApp.lookupCnapName(appCtx, cleanNum), cleanNum);
                        if (!cnap.isEmpty()) {
                            LiveVoicemailApp.saveCnapName(appCtx, cleanNum, cnap);
                        }
                        String simLabel = DialerFormatters.resolveSimLabel(appCtx, accId);
                        boolean isVmCall = vmMatcher.isVoicemailCall(cleanNum, type, date, dur);

                        RecentEntry last = loaded.isEmpty() ? null : loaded.get(loaded.size() - 1);
                        if (last != null && sameRecentGroup(last, cleanNum, contactName, type, simLabel, isVmCall)) {
                            last.logIds.add(id);
                            last.groupCount++;
                            continue;
                        }

                        String pKey = LiveVoicemailApp.normalizeNumberKey(cleanNum);
                        String cacheKey = !pKey.isEmpty() ? pKey : cleanNum;
                        String photo = "";
                        if (!cacheKey.isEmpty()) {
                            photo = photoLookupCache.get(cacheKey);
                            if (photo == null) {
                                photo = DialerFormatters.lookupPhotoUri(appCtx, cleanNum);
                                photoLookupCache.put(cacheKey, photo);
                            }
                        }
                        loaded.add(new RecentEntry(
                                id, contactName, cnap, cleanNum, simLabel, geo, photo,
                                date, type, dur, isVmCall));
                    }
                } catch (Exception ignored) {
                }
                final int unreadCount = unreadMissed;
                runOnUiThread(() -> {
                    allRecents.clear();
                    allRecents.addAll(loaded);
                    applyRecentsFilter();
                    if (tvRecentsBadge != null) {
                        if (unreadCount > 0) {
                            tvRecentsBadge.setText(unreadCount > 9 ? "9+" : String.valueOf(unreadCount));
                            tvRecentsBadge.setVisibility(View.VISIBLE);
                        } else {
                            tvRecentsBadge.setVisibility(View.GONE);
                        }
                    }
                    updateDialDisplay();
                });
                return;
            }
            runOnUiThread(() -> {
                allRecents.clear();
                allRecents.addAll(loaded);
                applyRecentsFilter();
            });
        });
    }

    private static boolean sameRecentGroup(RecentEntry last, String cleanNum, String contactName,
                                           int type, String simLabel, boolean isVoicemailCall) {
        if (last.isVoicemailCall != isVoicemailCall) {
            return false;
        }
        boolean lastMissed = last.type == CallLog.Calls.MISSED_TYPE;
        boolean curMissed = type == CallLog.Calls.MISSED_TYPE;
        if (lastMissed != curMissed) {
            return false;
        }
        String k1 = LiveVoicemailApp.normalizeNumberKey(last.number);
        String k2 = LiveVoicemailApp.normalizeNumberKey(cleanNum);
        boolean sameCaller = (!k1.isEmpty() && k1.equals(k2))
                || (k1.isEmpty() && k2.isEmpty() && last.number.equals(cleanNum)
                && last.contactName.equals(contactName));
        if (!sameCaller) {
            return false;
        }
        return last.simLabel.equals(simLabel);
    }

    private Cursor queryRecentsSafe(android.content.Context appCtx, String[] fullCols) {
        try {
            return appCtx.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI, fullCols, null, null,
                    CallLog.Calls.DATE + " DESC LIMIT 120");
        } catch (Exception e) {
            String[] basicCols = {
                    CallLog.Calls._ID,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.DATE,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DURATION,
                    CallLog.Calls.GEOCODED_LOCATION,
                    CallLog.Calls.PHONE_ACCOUNT_ID
            };
            return appCtx.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI, basicCols, null, null,
                    CallLog.Calls.DATE + " DESC LIMIT 120");
        }
    }

    private void markMissedCallsSeenAsync() {
        if (checkSelfPermission(Manifest.permission.WRITE_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            try {
                ContentValues cv = new ContentValues();
                cv.put(CallLog.Calls.NEW, 0);
                cv.put(CallLog.Calls.IS_READ, 1);
                appCtx.getContentResolver().update(
                        CallLog.Calls.CONTENT_URI,
                        cv,
                        CallLog.Calls.TYPE + "=? AND (" + CallLog.Calls.NEW + "=1 OR "
                                + CallLog.Calls.IS_READ + "=0)",
                        new String[]{String.valueOf(CallLog.Calls.MISSED_TYPE)});
                runOnUiThread(() -> {
                    if (tvRecentsBadge != null) {
                        tvRecentsBadge.setVisibility(View.GONE);
                    }
                });
            } catch (Exception ignored) {
            }
        });
    }

    private static String pickCnap(String pref, String asserted, String cached, String number) {
        String[] candidates = {pref, asserted, cached};
        for (String c : candidates) {
            if (c != null) {
                String t = c.trim();
                if (!t.isEmpty() && !t.equals(number)) {
                    return t;
                }
            }
        }
        return "";
    }

    private static String formatCompactDuration(int sec) {
        if (sec < 60) {
            return sec + "s";
        }
        int m = sec / 60;
        int s = sec % 60;
        return s == 0 ? (m + "m") : (m + "m " + s + "s");
    }

    private void applyRecentsFilter() {
        filteredRecents.clear();
        cnapMatchedRecentKeys.clear();
        Set<String> seenKeys = new LinkedHashSet<>();
        List<RecentEntry> directMatches = new ArrayList<>();
        List<RecentEntry> cnapOnlyMatches = new ArrayList<>();
        String queryDigits = DialerFormatters.digitsOnly(recentsQuery);

        for (RecentEntry r : allRecents) {
            if (recentsFilterMode == RECENTS_FILTER_MISSED && r.type != CallLog.Calls.MISSED_TYPE) {
                continue;
            }
            if (recentsFilterMode == RECENTS_FILTER_VOICEMAIL && !r.isVoicemailCall) {
                continue;
            }
            if (recentsQuery.isEmpty()) {
                directMatches.add(r);
                continue;
            }
            String rDigits = DialerFormatters.digitsOnly(r.number);
            boolean direct = r.contactName.toLowerCase(Locale.ROOT).contains(recentsQuery)
                    || r.number.toLowerCase(Locale.ROOT).contains(recentsQuery)
                    || (!queryDigits.isEmpty() && rDigits.contains(queryDigits));
            boolean cnapMatch = !r.cnapName.isEmpty()
                    && r.cnapName.toLowerCase(Locale.ROOT).contains(recentsQuery);
            if (direct) {
                directMatches.add(r);
                String nk = LiveVoicemailApp.normalizeNumberKey(r.number);
                if (!nk.isEmpty()) {
                    seenKeys.add(nk);
                }
            } else if (cnapMatch) {
                cnapOnlyMatches.add(r);
                cnapMatchedRecentKeys.add(recentConfirmKey(r));
                String nk = LiveVoicemailApp.normalizeNumberKey(r.number);
                if (!nk.isEmpty()) {
                    seenKeys.add(nk);
                }
            }
        }

        filteredRecents.addAll(directMatches);

        if (!recentsQuery.isEmpty() && !allContacts.isEmpty()) {
            int addedContacts = 0;
            Set<String> seenContactRows = new LinkedHashSet<>();
            for (ContactEntry c : allContacts) {
                boolean match = c.name.toLowerCase(Locale.ROOT).contains(recentsQuery)
                        || c.number.toLowerCase(Locale.ROOT).contains(recentsQuery)
                        || (!queryDigits.isEmpty()
                                && (c.digitsOnly.contains(queryDigits) || c.t9Name.contains(queryDigits)));
                if (!match) {
                    continue;
                }
                String nk = LiveVoicemailApp.normalizeNumberKey(c.number);
                String dedupeKey = !nk.isEmpty() ? nk : (c.contactId + "|" + c.digitsOnly);
                if ((!nk.isEmpty() && seenKeys.contains(nk)) || !seenContactRows.add(dedupeKey)) {
                    continue;
                }
                filteredRecents.add(RecentEntry.fromContact(c));
                addedContacts++;
                if (addedContacts >= 50) {
                    break;
                }
            }
        }

        filteredRecents.addAll(cnapOnlyMatches);

        if (tvRecentsEmpty != null) {
            if (filteredRecents.isEmpty()) {
                String emptyMsg = !recentsQuery.isEmpty()
                        ? "No matching calls or contacts"
                        : (recentsFilterMode == RECENTS_FILTER_MISSED ? "No missed calls"
                        : (recentsFilterMode == RECENTS_FILTER_VOICEMAIL
                        ? "No unanswered voicemail calls" : "No recent calls"));
                tvRecentsEmpty.setText(emptyMsg);
                tvRecentsEmpty.setVisibility(View.VISIBLE);
            } else {
                tvRecentsEmpty.setVisibility(View.GONE);
            }
        }
        if (recentsEditMode) {
            updateRecentsEditBar();
        }
        recentAdapter.notifyDataSetChanged();
    }

    private void loadContactsAsync() {
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            List<ContactEntry> loaded = new ArrayList<>();
            if (appCtx.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                String[] cols = {
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                        ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.LABEL,
                        ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                        ContactsContract.CommonDataKinds.Phone.STARRED
                };
                Set<String> seen = new LinkedHashSet<>();
                try (Cursor c = appCtx.getContentResolver().query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        cols,
                        null,
                        null,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")) {
                    while (c != null && c.moveToNext()) {
                        long cid = c.getLong(0);
                        String lookupKey = c.getString(1);
                        String name = c.getString(2);
                        String number = c.getString(3);
                        int phoneType = c.getInt(4);
                        String customLabel = c.getString(5);
                        String photoUri = c.getString(6);
                        boolean starred = c.getInt(7) == 1;
                        if (name == null || number == null || number.trim().isEmpty()) {
                            continue;
                        }
                        String digits = DialerFormatters.digitsOnly(number);
                        String key = name.trim() + "|" + digits;
                        if (seen.add(key)) {
                            CharSequence tl = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                                    appCtx.getResources(), phoneType, customLabel);
                            String typeStr = tl != null ? tl.toString() : "Phone";
                            loaded.add(new ContactEntry(
                                    cid, lookupKey != null ? lookupKey : "",
                                    name.trim(), number.trim(), digits, typeStr, photoUri, starred));
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            runOnUiThread(() -> {
                allContacts.clear();
                allContacts.addAll(loaded);
                renderFavoritesStrip();
                applyContactsFilter();
                if (!recentsQuery.isEmpty()) {
                    applyRecentsFilter();
                }
                updateDialDisplay();
            });
        });
    }

    private void renderFavoritesStrip() {
        if (layoutFavoritesSection == null || layoutFavoritesStrip == null) {
            return;
        }
        layoutFavoritesStrip.removeAllViews();
        Set<Long> addedContactIds = new LinkedHashSet<>();
        List<ContactEntry> favorites = new ArrayList<>();
        for (ContactEntry c : allContacts) {
            if (c.starred && addedContactIds.add(c.contactId)) {
                favorites.add(c);
            }
        }
        if (favorites.isEmpty()) {
            layoutFavoritesSection.setVisibility(View.GONE);
            return;
        }
        layoutFavoritesSection.setVisibility(View.VISIBLE);
        float d = getResources().getDisplayMetrics().density;
        int avatarSz = (int) (50 * d);
        int itemW = (int) (68 * d);

        for (ContactEntry fav : favorites) {
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setLayoutParams(new LinearLayout.LayoutParams(itemW, ViewGroup.LayoutParams.WRAP_CONTENT));
            tile.setPadding((int) (4 * d), (int) (2 * d), (int) (4 * d), (int) (2 * d));
            tile.setClickable(true);
            tile.setFocusable(true);
            UiMotion.attachIosPressSpring(tile, 0.92f, true);

            FrameLayout avatarBox = new FrameLayout(this);
            avatarBox.setLayoutParams(new LinearLayout.LayoutParams(avatarSz, avatarSz));

            TextView tvInit = new TextView(this);
            tvInit.setLayoutParams(new FrameLayout.LayoutParams(avatarSz, avatarSz));
            tvInit.setGravity(Gravity.CENTER);
            tvInit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
            tvInit.setTypeface(tvInit.getTypeface(), android.graphics.Typeface.BOLD);
            avatarBox.addView(tvInit);

            ImageView ivPic = new ImageView(this);
            ivPic.setLayoutParams(new FrameLayout.LayoutParams(avatarSz, avatarSz));
            ivPic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatarBox.addView(ivPic);

            DialerFormatters.bindAvatarView(
                    this, fav.photoUri, initialsFor(fav.name),
                    Color.parseColor("#2430D158"), getColor(R.color.ios_green), tvInit, ivPic);

            TextView nameTv = new TextView(this);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = (int) (5 * d);
            nameTv.setLayoutParams(nlp);
            nameTv.setGravity(Gravity.CENTER);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nameTv.setTextColor(Color.WHITE);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            nameTv.setText(fav.name);

            tile.addView(avatarBox);
            tile.addView(nameTv);
            tile.setOnClickListener(v -> placeCall(fav.number));
            tile.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                showContactLongPressMenu(fav);
                return true;
            });
            layoutFavoritesStrip.addView(tile);
        }
    }

    private void applyContactsFilter() {
        contactRows.clear();
        contactSectionPositions.clear();

        List<ContactEntry> alpha = new ArrayList<>();
        List<ContactEntry> hash = new ArrayList<>();
        String queryDigits = DialerFormatters.digitsOnly(contactsQuery);
        for (ContactEntry c : allContacts) {
            boolean matches = contactsQuery.isEmpty()
                    || c.name.toLowerCase(Locale.ROOT).contains(contactsQuery)
                    || c.digitsOnly.contains(contactsQuery)
                    || (!queryDigits.isEmpty()
                            && (c.digitsOnly.contains(queryDigits) || c.t9Name.contains(queryDigits)));
            if (!matches) {
                continue;
            }
            String sec = sectionLetterFor(c.name);
            if ("#".equals(sec)) {
                hash.add(c);
            } else {
                alpha.add(c);
            }
        }

        String lastSec = "";
        for (ContactEntry c : alpha) {
            String sec = sectionLetterFor(c.name);
            if (!sec.equals(lastSec)) {
                contactSectionPositions.put(sec, contactRows.size());
                contactRows.add(new ContactRow(sec, null));
                lastSec = sec;
            }
            contactRows.add(new ContactRow(null, c));
        }
        if (!hash.isEmpty()) {
            contactSectionPositions.put("#", contactRows.size());
            contactRows.add(new ContactRow("#", null));
            for (ContactEntry c : hash) {
                contactRows.add(new ContactRow(null, c));
            }
        }
        if (tvContactsEmpty != null) {
            if (contactRows.isEmpty()) {
                tvContactsEmpty.setText(!contactsQuery.isEmpty()
                        ? "No contacts match \"" + contactsQuery + "\""
                        : "No saved contacts");
                tvContactsEmpty.setVisibility(View.VISIBLE);
            } else {
                tvContactsEmpty.setVisibility(View.GONE);
            }
        }
        contactAdapter.notifyDataSetChanged();
    }

    private static String sectionLetterFor(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "#";
        }
        char first = Character.toUpperCase(name.trim().charAt(0));
        return (first >= 'A' && first <= 'Z') ? String.valueOf(first) : "#";
    }

    private int findSectionScrollPosition(String letter) {
        Integer exact = contactSectionPositions.get(letter);
        if (exact != null) {
            return exact;
        }
        String order = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#";
        int idx = order.indexOf(letter);
        for (int i = idx + 1; i < order.length(); i++) {
            Integer next = contactSectionPositions.get(String.valueOf(order.charAt(i)));
            if (next != null) {
                return next;
            }
        }
        for (int i = idx - 1; i >= 0; i--) {
            Integer prev = contactSectionPositions.get(String.valueOf(order.charAt(i)));
            if (prev != null) {
                return prev;
            }
        }
        return -1;
    }

    private List<VoicemailStore.VoicemailEntry> activeMediaList() {
        return filteredMedia;
    }

    private void rebuildFilteredMedia() {
        filteredMedia.clear();
        List<VoicemailStore.VoicemailEntry> src = showRecordingsFeed ? recordings : voicemails;
        String qDigits = DialerFormatters.digitsOnly(vmQuery);
        for (VoicemailStore.VoicemailEntry e : src) {
            if (vmQuery.isEmpty()) {
                filteredMedia.add(e);
                continue;
            }
            String caller = e.callerName != null ? e.callerName.toLowerCase(Locale.ROOT) : "";
            String num = e.number != null ? e.number.toLowerCase(Locale.ROOT) : "";
            String numDigits = DialerFormatters.digitsOnly(e.number);
            String transcript = e.transcript != null ? e.transcript.toLowerCase(Locale.ROOT) : "";
            String dir = e.callDirection != null ? e.callDirection.toLowerCase(Locale.ROOT) : "";
            boolean match = caller.contains(vmQuery)
                    || num.contains(vmQuery)
                    || transcript.contains(vmQuery)
                    || dir.contains(vmQuery)
                    || (!qDigits.isEmpty() && numDigits.contains(qDigits));
            if (match) {
                filteredMedia.add(e);
            }
        }
    }

    private void updateVoicemailSegmentUi() {
        View targetSeg = showRecordingsFeed ? segVmRecordings : segVmVoicemails;
        UiMotion.animateDockPillToTab(viewVmSegPill, targetSeg, prevVmRecordingsFeed != showRecordingsFeed);
        prevVmRecordingsFeed = showRecordingsFeed;
        tvVmPageTitle.setText(showRecordingsFeed ? "Recordings" : "Voicemail");
        rebuildFilteredMedia();
        List<VoicemailStore.VoicemailEntry> list = activeMediaList();
        boolean loaded = showRecordingsFeed ? recordingsLoadedOnce : voicemailsLoadedOnce;
        if (!vmQuery.isEmpty()) {
            tvVoicemailEmpty.setText(showRecordingsFeed
                    ? "No matching call recordings" : "No matching voicemails");
        } else {
            tvVoicemailEmpty.setText(showRecordingsFeed
                    ? "No call recordings yet.\nAnswered calls and BCR recordings appear here."
                    : "No voicemails recorded yet.\nTap Live Voicemail on an incoming or active call.");
        }
        tvVoicemailEmpty.setVisibility((loaded && list.isEmpty()) ? View.VISIBLE : View.GONE);
        if (voicemailAdapter != null) {
            voicemailAdapter.notifyDataSetChanged();
        }
    }

    private void loadVoicemailsAsync() {
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            List<VoicemailStore.VoicemailEntry> loadedVms = VoicemailStore.listAll(appCtx);
            int unread = VoicemailStore.countUnread(loadedVms);
            runOnUiThread(() -> {
                voicemails.clear();
                voicemails.addAll(loadedVms);
                voicemailsLoadedOnce = true;
                if (unread > 0) {
                    tvVmBadge.setText(unread > 9 ? "9+" : String.valueOf(unread));
                    tvVmBadge.setVisibility(View.VISIBLE);
                } else {
                    tvVmBadge.setVisibility(View.GONE);
                }
                updateVoicemailSegmentUi();
            });
        });
        LiveVoicemailApp.ioExecutor().execute(() -> {
            List<VoicemailStore.VoicemailEntry> loadedRecs = VoicemailStore.listRecordings(appCtx);
            runOnUiThread(() -> {
                recordings.clear();
                recordings.addAll(loadedRecs);
                recordingsLoadedOnce = true;
                updateVoicemailSegmentUi();
            });
        });
    }

    private void openGreetingStudio() {
        startActivity(new Intent(this, GreetingStudioActivity.class));
    }

    private void togglePlayback(VoicemailStore.VoicemailEntry entry) {
        if (audioPlayer == null) {
            return;
        }
        try {
            boolean started = audioPlayer.togglePlay(entry);
            if (started && entry.unread) {
                LiveVoicemailApp.ioExecutor().execute(() -> {
                    VoicemailStore.markRead(entry);
                    loadVoicemailsAsync();
                });
            }
            voicemailAdapter.notifyDataSetChanged();
        } catch (Exception e) {
            stopAudioPlayback();
            Toast.makeText(this, "Playback error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void stopAudioPlayback() {
        if (audioPlayer != null) {
            audioPlayer.stop();
        }
    }

    private static String initialsFor(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "#";
        }
        String trimmed = name.trim();
        char first = trimmed.charAt(0);
        if (Character.isLetter(first)) {
            return String.valueOf(Character.toUpperCase(first));
        }
        return "#";
    }

    private static String digitsOnly(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private interface TextChangeCallback {
        void onText(String text);
    }

    private static TextWatcher simpleWatcher(TextChangeCallback cb) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                cb.onText(s != null ? s.toString() : "");
            }
            @Override public void afterTextChanged(Editable s) {}
        };
    }

    private void playDialTone(String key) {
        try {
            int toneSetting = Settings.System.getInt(
                    getContentResolver(), Settings.System.DTMF_TONE_WHEN_DIALING, 1);
            if (toneSetting != 1) {
                return;
            }
            AudioManager am = getSystemService(AudioManager.class);
            if (am != null && am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) {
                return;
            }
            if (toneGenerator == null) {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_DTMF, 65);
            }
            int tone = -1;
            switch (key) {
                case "0": tone = ToneGenerator.TONE_DTMF_0; break;
                case "1": tone = ToneGenerator.TONE_DTMF_1; break;
                case "2": tone = ToneGenerator.TONE_DTMF_2; break;
                case "3": tone = ToneGenerator.TONE_DTMF_3; break;
                case "4": tone = ToneGenerator.TONE_DTMF_4; break;
                case "5": tone = ToneGenerator.TONE_DTMF_5; break;
                case "6": tone = ToneGenerator.TONE_DTMF_6; break;
                case "7": tone = ToneGenerator.TONE_DTMF_7; break;
                case "8": tone = ToneGenerator.TONE_DTMF_8; break;
                case "9": tone = ToneGenerator.TONE_DTMF_9; break;
                case "*": tone = ToneGenerator.TONE_DTMF_S; break;
                case "#": tone = ToneGenerator.TONE_DTMF_P; break;
                default: break;
            }
            if (tone >= 0) {
                toneGenerator.startTone(tone, 110);
            }
        } catch (Throwable ignored) {
        }
    }

    private void showDialNumberMenu() {
        String raw = dialBuffer.toString();
        String title = raw.isEmpty() ? "Keypad" : DialerFormatters.formatPhoneDisplay(raw);
        List<IosContextMenu.Action> actions = new ArrayList<>();
        if (!raw.isEmpty()) {
            actions.add(new IosContextMenu.Action("Copy Number", R.drawable.ic_copy, false, () -> {
                ClipboardManager cm = getSystemService(ClipboardManager.class);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("phone", raw));
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                }
            }));
        }
        actions.add(new IosContextMenu.Action("Paste Number", R.drawable.ic_edit, false, () -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence cs = clip.getItemAt(0).coerceToText(this);
                    StringBuilder cleaned = new StringBuilder();
                    for (int i = 0; i < cs.length(); i++) {
                        char c = cs.charAt(i);
                        if (Character.isDigit(c) || c == '+' || c == '*' || c == '#') {
                            cleaned.append(c);
                        }
                    }
                    if (cleaned.length() > 0) {
                        dialBuffer.setLength(0);
                        dialBuffer.append(cleaned);
                        updateDialDisplay();
                    }
                }
            }
        }));
        actions.add(new IosContextMenu.Action("Manage Speed Dial (2–9)", R.drawable.ic_tab_contacts,
                false, this::showSpeedDialManagerDialog));
        if (!raw.isEmpty()) {
            actions.add(new IosContextMenu.Action("Clear Number", R.drawable.ic_trash, true, () -> {
                dialBuffer.setLength(0);
                updateDialDisplay();
            }));
        }
        IosContextMenu.show(this, title, "Keypad Number", "#", "",
                Color.parseColor("#240A84FF"), getColor(R.color.ios_blue), actions);
    }

    private void toggleRecentsEditMode() {
        recentsEditMode = !recentsEditMode;
        if (!recentsEditMode) {
            selectedRecentKeys.clear();
        }
        disarmArmedCall(false);
        if (btnRecentsEdit != null) {
            btnRecentsEdit.setText(recentsEditMode ? "Done" : "Edit");
        }
        UiMotion.animateVisibility(layoutRecentsEditBar, recentsEditMode);
        updateRecentsEditBar();
        if (recentAdapter != null) {
            recentAdapter.notifyDataSetChanged();
        }
    }

    private void toggleRecentSelection(RecentEntry item, View rowView) {
        if (item == null || item.isContactResult || item.logIds.isEmpty()) {
            Toast.makeText(this, "Search contact rows cannot be deleted here", Toast.LENGTH_SHORT).show();
            return;
        }
        String key = recentConfirmKey(item);
        if (selectedRecentKeys.contains(key)) {
            selectedRecentKeys.remove(key);
        } else {
            selectedRecentKeys.add(key);
        }
        if (rowView != null) {
            rowView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            Object tag = rowView.getTag();
            if (tag instanceof RecentHolder) {
                bindRecentSelectBox((RecentHolder) tag, item);
            }
        }
        updateRecentsEditBar();
    }

    private void bindRecentSelectBox(RecentHolder h, RecentEntry item) {
        if (h == null || h.selectBox == null) {
            return;
        }
        boolean canSelect = !item.isContactResult && !item.logIds.isEmpty();
        if (!recentsEditMode || !canSelect) {
            h.selectBox.setVisibility(View.GONE);
            return;
        }
        h.selectBox.setVisibility(View.VISIBLE);
        boolean checked = selectedRecentKeys.contains(recentConfirmKey(item));
        h.selectBox.setBackgroundResource(checked ? R.drawable.bg_ios_pill_blue : R.drawable.bg_ios_pill_glass);
        h.selectBox.setText(checked ? "✓" : "");
    }

    private void toggleSelectAllRecents() {
        int selectableCount = 0;
        for (RecentEntry r : filteredRecents) {
            if (!r.isContactResult && !r.logIds.isEmpty()) {
                selectableCount++;
            }
        }
        if (selectableCount == 0) {
            return;
        }
        if (selectedRecentKeys.size() >= selectableCount) {
            selectedRecentKeys.clear();
        } else {
            selectedRecentKeys.clear();
            for (RecentEntry r : filteredRecents) {
                if (!r.isContactResult && !r.logIds.isEmpty()) {
                    selectedRecentKeys.add(recentConfirmKey(r));
                }
            }
        }
        updateRecentsEditBar();
        if (recentAdapter != null) {
            recentAdapter.notifyDataSetChanged();
        }
    }

    private void updateRecentsEditBar() {
        if (btnRecentsDeleteSelected == null || btnRecentsSelectAll == null) {
            return;
        }
        int selectable = 0;
        for (RecentEntry r : filteredRecents) {
            if (!r.isContactResult && !r.logIds.isEmpty()) {
                selectable++;
            }
        }
        int selCount = selectedRecentKeys.size();
        btnRecentsDeleteSelected.setText("Delete (" + selCount + ")");
        btnRecentsDeleteSelected.setAlpha(selCount > 0 ? 1f : 0.45f);
        btnRecentsDeleteSelected.setEnabled(selCount > 0);
        btnRecentsSelectAll.setText(selCount >= selectable && selectable > 0 ? "Deselect All" : "Select All");
    }

    private void deleteSelectedRecents() {
        if (selectedRecentKeys.isEmpty()) {
            return;
        }
        final List<Long> ids = new ArrayList<>();
        for (RecentEntry r : filteredRecents) {
            if (selectedRecentKeys.contains(recentConfirmKey(r))) {
                ids.addAll(r.logIds);
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        LiquidGlassDialog.showConfirm(
                this,
                "Delete Selected Calls",
                "Delete " + ids.size() + " call log entr" + (ids.size() == 1 ? "y" : "ies") + "?",
                "Delete",
                true,
                () -> {
                    selectedRecentKeys.clear();
                    toggleRecentsEditMode();
                    deleteRecentGroupAsync(ids);
                },
                "Cancel");
    }

    private void showRecentsMenu() {
        List<IosContextMenu.Action> actions = new ArrayList<>();
        actions.add(new IosContextMenu.Action("Refresh Recents", R.drawable.ic_tab_recents, false, () -> {
            loadRecentsAsync();
            Toast.makeText(this, "Recents refreshed", Toast.LENGTH_SHORT).show();
        }));
        actions.add(new IosContextMenu.Action("Clear Missed Notifications", R.drawable.ic_info, false, () -> {
            cancelMissedCallsSafe();
            Toast.makeText(this, "Missed call notifications cleared", Toast.LENGTH_SHORT).show();
        }));
        if (!allRecents.isEmpty()) {
            actions.add(new IosContextMenu.Action("Clear All Recents", R.drawable.ic_trash, true,
                    this::confirmClearAllRecents));
        }
        String sub = allRecents.size() + " call log group" + (allRecents.size() == 1 ? "" : "s");
        IosContextMenu.show(this, "Recents", sub, "R", "",
                Color.parseColor("#240A84FF"), getColor(R.color.ios_blue), actions);
    }

    private void confirmClearAllRecents() {
        if (checkSelfPermission(Manifest.permission.WRITE_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            requestMissingPermissions();
            return;
        }
        LiquidGlassDialog.showConfirm(
                this,
                "Clear All Recents",
                "Delete all recent call history entries?",
                "Clear",
                true,
                () -> {
                    final android.content.Context appCtx = getApplicationContext();
                    LiveVoicemailApp.ioExecutor().execute(() -> {
                        try {
                            appCtx.getContentResolver().delete(CallLog.Calls.CONTENT_URI, null, null);
                        } catch (Exception ignored) {
                        }
                        runOnUiThread(this::loadRecentsAsync);
                    });
                },
                "Cancel");
    }

    private void cancelMissedCallsSafe() {
        VoicemailNotificationHelper.cancelMissedCallNotification(this);
        TelecomManager tm = getSystemService(TelecomManager.class);
        if (tm != null) {
            try {
                tm.cancelMissedCallsNotification();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class RecentHolder {
        View card;
        View swipeBg;
        View rightHint;
        View leftHint;
        TextView selectBox;
        TextView avatar;
        ImageView avatarImg;
        TextView title;
        TextView cnap;
        ImageView dir;
        TextView sim;
        TextView sub;
        View rightNormal;
        TextView time;
        ImageView info;
        View confirmPill;
    }

    private String recentConfirmKey(RecentEntry item) {
        if (item == null) {
            return "";
        }
        if (item.isContactResult && item.contactRef != null) {
            return contactConfirmKey(item.contactRef);
        }
        String n = item.number != null ? item.number : "";
        long idPart = item.logIds.isEmpty() ? item.dateMs : item.logIds.get(0);
        return "rec:" + n + ":" + idPart;
    }

    private String contactConfirmKey(ContactEntry item) {
        if (item == null) {
            return "";
        }
        return "con:" + item.contactId + ":" + (item.number != null ? item.number : "");
    }

    private void disarmArmedCall(boolean animate) {
        mainHandler.removeCallbacks(disarmCallRunnable);
        if (armedNormalView != null && armedConfirmPill != null) {
            UiMotion.animateSlideSwapRight(armedNormalView, armedConfirmPill, false, animate);
        }
        armedCallKey = null;
        armedNormalView = null;
        armedConfirmPill = null;
    }

    private void handleCardTapToCall(String key, String number, View rightNormal, View confirmPill) {
        if (number == null || number.trim().isEmpty()) {
            return;
        }
        if (!LiveVoicemailApp.isDoubleTapToCallEnabled(this)) {
            placeCall(number);
            return;
        }
        if (key.equals(armedCallKey)) {
            if (rightNormal != null) {
                rightNormal.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            }
            disarmArmedCall(true);
            placeCall(number);
            return;
        }
        disarmArmedCall(true);
        armedCallKey = key;
        armedNormalView = rightNormal;
        armedConfirmPill = confirmPill;
        if (rightNormal != null && confirmPill != null) {
            confirmPill.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            UiMotion.animateSlideSwapRight(rightNormal, confirmPill, true, true);
        }
        mainHandler.postDelayed(disarmCallRunnable, 3400L);
    }

    private final class RecentAdapter extends BaseAdapter {
        @Override public int getCount() { return filteredRecents.size(); }
        @Override public Object getItem(int pos) { return filteredRecents.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            RecentHolder h;
            if (convertView == null) {
                convertView = LayoutInflater.from(MainDialerActivity.this)
                        .inflate(R.layout.item_recent, parent, false);
                h = new RecentHolder();
                h.card = convertView.findViewById(R.id.recent_card_container);
                h.swipeBg = convertView.findViewById(R.id.recent_swipe_bg);
                h.rightHint = convertView.findViewById(R.id.tv_swipe_right_hint);
                h.leftHint = convertView.findViewById(R.id.tv_swipe_left_hint);
                h.selectBox = convertView.findViewById(R.id.tv_recent_select);
                h.avatar = convertView.findViewById(R.id.tv_recent_avatar);
                h.avatarImg = convertView.findViewById(R.id.iv_recent_avatar);
                h.title = convertView.findViewById(R.id.tv_recent_title);
                h.cnap = convertView.findViewById(R.id.tv_recent_cnap);
                h.dir = convertView.findViewById(R.id.iv_recent_dir);
                h.sim = convertView.findViewById(R.id.tv_recent_sim);
                h.sub = convertView.findViewById(R.id.tv_recent_sub);
                h.rightNormal = convertView.findViewById(R.id.layout_recent_right_normal);
                h.time = convertView.findViewById(R.id.tv_recent_time);
                h.info = convertView.findViewById(R.id.btn_recent_info);
                h.confirmPill = convertView.findViewById(R.id.pill_recent_call_confirm);
                convertView.setTag(h);
            } else {
                h = (RecentHolder) convertView.getTag();
            }

            RecentEntry item = filteredRecents.get(pos);
            h.card.animate().cancel();
            h.card.setTranslationX(0f);
            h.card.setBackgroundColor(Color.TRANSPARENT);
            h.swipeBg.setVisibility(View.INVISIBLE);

            boolean missed = !item.isContactResult && item.type == CallLog.Calls.MISSED_TYPE;
            boolean out = !item.isContactResult && item.type == CallLog.Calls.OUTGOING_TYPE;
            boolean vmCall = !item.isContactResult && item.isVoicemailCall;

            String title = item.primaryTitle();
            String initials = recentAvatarInitials(item);
            DialerFormatters.bindAvatarView(
                    MainDialerActivity.this, item.photoUri, initials,
                    recentAvatarFill(item), recentAvatarTextColor(item),
                    h.avatar, h.avatarImg);

            h.title.setText(title);
            h.title.setTextColor(getColor(missed ? R.color.ios_red : R.color.text_primary));

            boolean showSavedDetails = !LiveVoicemailApp.shouldHideDetailsForContact(
                    MainDialerActivity.this, item.contactName);

            if (item.contactName.isEmpty() && !item.cnapName.isEmpty()) {
                h.cnap.setText("· " + item.cnapName);
                h.cnap.setTextColor(Color.parseColor("#88A2FF"));
                h.cnap.setVisibility(View.VISIBLE);
            } else if (!item.isContactResult
                    && !item.contactName.isEmpty()
                    && !item.cnapName.isEmpty()
                    && !recentsQuery.isEmpty()
                    && cnapMatchedRecentKeys.contains(recentConfirmKey(item))) {
                h.cnap.setText("· SIM ID: " + item.cnapName);
                h.cnap.setTextColor(getColor(R.color.ios_amber));
                h.cnap.setVisibility(View.VISIBLE);
            } else {
                h.cnap.setVisibility(View.GONE);
            }

            if (!item.simLabel.isEmpty() && showSavedDetails) {
                h.sim.setText(item.simLabel + " ·");
                h.sim.setVisibility(View.VISIBLE);
            } else {
                h.sim.setVisibility(View.GONE);
            }

            if (item.isContactResult) {
                h.dir.setImageResource(R.drawable.ic_tab_contacts);
                h.dir.setColorFilter(getColor(R.color.ios_green));
                h.time.setText("Contact");
            } else if (vmCall) {
                h.dir.setImageResource(R.drawable.ic_tab_voicemail);
                h.dir.setColorFilter(getColor(R.color.ios_purple));
                h.time.setText(UiMotion.formatIosRelativeTime(item.dateMs));
            } else {
                h.dir.clearColorFilter();
                h.dir.setImageResource(missed ? R.drawable.ic_arrow_missed
                        : (out ? R.drawable.ic_arrow_out : R.drawable.ic_arrow_in));
                h.time.setText(UiMotion.formatIosRelativeTime(item.dateMs));
            }
            String subText = item.formattedSubtitle(showSavedDetails);
            if (vmCall && subText.startsWith("Voicemail")) {
                SpannableString sp = new SpannableString(subText);
                sp.setSpan(new ForegroundColorSpan(getColor(R.color.ios_purple)),
                        0, "Voicemail".length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                h.sub.setText(sp);
            } else {
                h.sub.setText(subText);
            }
            h.info.setOnClickListener(v -> startActivity(CallerDetailsActivity.createIntent(
                    MainDialerActivity.this, item.number, item.contactName, item.cnapName, false)));

            boolean isArmed = !recentsEditMode && armedCallKey != null && armedCallKey.equals(recentConfirmKey(item));
            UiMotion.animateSlideSwapRight(h.rightNormal, h.confirmPill, isArmed, false);
            if (isArmed) {
                armedNormalView = h.rightNormal;
                armedConfirmPill = h.confirmPill;
            }
            bindRecentSelectBox(h, item);

            attachRecentSwipe(h, item);
            return convertView;
        }
    }

    private void attachRecentSwipe(RecentHolder h, RecentEntry item) {
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final boolean allowDeleteSwipe = !item.isContactResult && !item.logIds.isEmpty();
        h.card.setOnTouchListener(new View.OnTouchListener() {
            float downX;
            float downY;
            boolean dragging;
            boolean longPressed;
            final Runnable longPressCb = () -> {
                if (!dragging) {
                    longPressed = true;
                    h.card.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    showRecentLongPressMenu(item);
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        dragging = false;
                        longPressed = false;
                        v.animate().cancel();
                        v.animate().scaleX(0.985f).scaleY(0.985f).setDuration(85L)
                                .setInterpolator(UiMotion.fluidEase()).start();
                        mainHandler.postDelayed(longPressCb, ViewConfiguration.getLongPressTimeout());
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = ev.getRawX() - downX;
                        float dy = ev.getRawY() - downY;
                        if (!recentsEditMode && !dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            mainHandler.removeCallbacks(longPressCb);
                            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                                dragging = true;
                                v.setBackgroundColor(0xEE0D121D);
                                v.animate().scaleX(1f).scaleY(1f).setDuration(110L)
                                        .setInterpolator(UiMotion.springRelease()).start();
                                ViewGroup p = (ViewGroup) v.getParent();
                                if (p != null) {
                                    p.requestDisallowInterceptTouchEvent(true);
                                }
                            } else {
                                v.animate().scaleX(1f).scaleY(1f).setDuration(120L)
                                        .setInterpolator(UiMotion.springRelease()).start();
                                return false;
                            }
                        } else if (recentsEditMode && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            mainHandler.removeCallbacks(longPressCb);
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120L)
                                    .setInterpolator(UiMotion.springRelease()).start();
                            return false;
                        }
                        if (dragging) {
                            float minShift = allowDeleteSwipe ? -Math.max(240f, v.getWidth() * 0.45f) : 0f;
                            float maxShift = Math.max(240f, v.getWidth() * 0.45f);
                            float clamped = Math.max(minShift, Math.min(maxShift, dx));
                            v.setTranslationX(clamped);
                            h.swipeBg.setVisibility(Math.abs(clamped) > 2f ? View.VISIBLE : View.INVISIBLE);
                            h.rightHint.setVisibility(clamped > 14f ? View.VISIBLE : View.GONE);
                            h.leftHint.setVisibility(allowDeleteSwipe && clamped < -14f ? View.VISIBLE : View.GONE);
                            return true;
                        }
                        return false;
                    }
                    case MotionEvent.ACTION_UP: {
                        mainHandler.removeCallbacks(longPressCb);
                        v.animate().scaleX(1f).scaleY(1f).setDuration(220L)
                                .setInterpolator(UiMotion.springRelease()).start();
                        if (dragging) {
                            float tx = v.getTranslationX();
                            float threshold = Math.max(140f, v.getWidth() * 0.28f);
                            v.animate().translationX(0f).setDuration(260L)
                                    .setInterpolator(UiMotion.springRelease())
                                    .withEndAction(() -> {
                                        v.setBackgroundColor(Color.TRANSPARENT);
                                        h.swipeBg.setVisibility(View.INVISIBLE);
                                    })
                                    .start();
                            if (allowDeleteSwipe && tx <= -threshold) {
                                v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                                deleteRecentGroupAsync(item.logIds);
                            } else if (tx >= threshold && !item.number.isEmpty()) {
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                                showSwipeQuickAction(item);
                            }
                            dragging = false;
                            return true;
                        }
                        if (recentsEditMode && !longPressed) {
                            toggleRecentSelection(item, v);
                            return true;
                        }
                        if (!longPressed && !item.number.isEmpty()) {
                            handleCardTapToCall(
                                    recentConfirmKey(item), item.number, h.rightNormal, h.confirmPill);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL:
                        mainHandler.removeCallbacks(longPressCb);
                        dragging = false;
                        v.animate().translationX(0f).scaleX(1f).scaleY(1f).setDuration(220L)
                                .setInterpolator(UiMotion.springRelease())
                                .withEndAction(() -> {
                                    v.setBackgroundColor(Color.TRANSPARENT);
                                    h.swipeBg.setVisibility(View.INVISIBLE);
                                })
                                .start();
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    private void showSwipeQuickAction(RecentEntry item) {
        if (item.isContactResult && item.contactRef != null) {
            showContactLongPressMenu(item.contactRef);
            return;
        }
        boolean showDetails = !LiveVoicemailApp.shouldHideDetailsForContact(this, item.contactName);
        String callLabel = showDetails
                ? ("Call " + DialerFormatters.formatPhoneDisplay(item.number))
                : ("Call " + item.contactName);
        List<IosContextMenu.Action> actions = new ArrayList<>();
        actions.add(new IosContextMenu.Action(callLabel, R.drawable.ic_call, false,
                () -> placeCall(item.number)));
        actions.add(new IosContextMenu.Action("Send Message", R.drawable.ic_message, false,
                () -> sendSmsTo(item.number)));
        actions.add(new IosContextMenu.Action("Call History & Details", R.drawable.ic_info, false,
                () -> startActivity(CallerDetailsActivity.createIntent(
                        this, item.number, item.contactName, item.cnapName, false))));
        IosContextMenu.show(this, item.primaryTitle(), item.formattedSubtitle(showDetails),
                recentAvatarInitials(item), item.photoUri, recentAvatarFill(item),
                recentAvatarTextColor(item), actions);
    }

    private String recentAvatarInitials(RecentEntry item) {
        if (!item.contactName.isEmpty()) {
            return initialsFor(item.contactName);
        }
        return !item.cnapName.isEmpty() ? initialsFor(item.cnapName) : "#";
    }

    private int recentAvatarFill(RecentEntry item) {
        if (item.isContactResult) {
            return Color.parseColor("#2430D158");
        }
        if (item.isVoicemailCall) {
            return Color.parseColor("#26BF5AF2");
        }
        if (item.type == CallLog.Calls.MISSED_TYPE) {
            return Color.parseColor("#2EFF453A");
        }
        if (item.type == CallLog.Calls.OUTGOING_TYPE) {
            return Color.parseColor("#2430D158");
        }
        if (item.type == CallLog.Calls.REJECTED_TYPE) {
            return Color.parseColor("#24FF9F0A");
        }
        return Color.parseColor("#240A84FF");
    }

    private int recentAvatarTextColor(RecentEntry item) {
        if (item.isContactResult) {
            return getColor(R.color.ios_green);
        }
        if (item.isVoicemailCall) {
            return getColor(R.color.ios_purple);
        }
        if (item.type == CallLog.Calls.MISSED_TYPE) {
            return getColor(R.color.ios_red);
        }
        if (item.type == CallLog.Calls.OUTGOING_TYPE) {
            return getColor(R.color.ios_green);
        }
        if (item.type == CallLog.Calls.REJECTED_TYPE) {
            return getColor(R.color.ios_amber);
        }
        return getColor(R.color.ios_blue);
    }

    private void showRecentLongPressMenu(RecentEntry item) {
        if (item.isContactResult && item.contactRef != null) {
            showContactLongPressMenu(item.contactRef);
            return;
        }
        boolean showDetails = !LiveVoicemailApp.shouldHideDetailsForContact(this, item.contactName);
        String title = item.primaryTitle();
        String subtitle = item.formattedSubtitle(showDetails);
        if (item.contactName.isEmpty() && !item.cnapName.isEmpty()) {
            subtitle = item.cnapName + " · " + subtitle;
        }
        List<IosContextMenu.Action> actions = new ArrayList<>();
        if (item.isVoicemailCall) {
            actions.add(new IosContextMenu.Action(
                    "Listen to Voicemail",
                    R.drawable.ic_tab_voicemail, false, () -> startActivity(CallerDetailsActivity.createIntent(
                            this, item.number, item.contactName, item.cnapName, true))));
        }
        if (!item.number.isEmpty()) {
            String callLbl = showDetails
                    ? ("Call " + DialerFormatters.formatPhoneDisplay(item.number))
                    : ("Call " + item.contactName);
            actions.add(new IosContextMenu.Action(
                    callLbl,
                    R.drawable.ic_call, false, () -> placeCall(item.number)));
            actions.add(new IosContextMenu.Action(
                    "Call History & Details",
                    R.drawable.ic_info, false, () -> startActivity(CallerDetailsActivity.createIntent(
                            this, item.number, item.contactName, item.cnapName, false))));
            actions.add(new IosContextMenu.Action(
                    "Send Message",
                    R.drawable.ic_message, false, () -> sendSmsTo(item.number)));
            if (showDetails) {
                actions.add(new IosContextMenu.Action(
                        "Copy Number",
                        R.drawable.ic_copy, false, () -> copyToClipboard(item.number)));
            }
            if (item.contactName.isEmpty()) {
                actions.add(new IosContextMenu.Action(
                        "Add to Contacts",
                        R.drawable.ic_person_add, false, () -> openAddContact(item.number, item.cnapName)));
            } else {
                actions.add(new IosContextMenu.Action(
                        "Edit Contact",
                        R.drawable.ic_edit, false, () -> startActivity(CallerDetailsActivity.createIntent(
                                this, item.number, item.contactName, item.cnapName, false))));
            }
        } else {
            actions.add(new IosContextMenu.Action(
                    "Call History & Details",
                    R.drawable.ic_info, false, () -> startActivity(CallerDetailsActivity.createIntent(
                            this, item.number, item.contactName, item.cnapName, false))));
        }
        if (!item.number.isEmpty()) {
            boolean blocked = BlockedCallHelper.isBlocked(this, item.number);
            String who = !item.contactName.isEmpty() ? item.contactName
                    : DialerFormatters.formatPhoneDisplay(item.number);
            actions.add(new IosContextMenu.Action(
                    blocked ? "Unblock Caller" : "Block Caller",
                    R.drawable.ic_info, !blocked, () -> toggleBlockNumberFromMenu(item.number, who)));
        }
        if (!item.logIds.isEmpty()) {
            String delLbl = item.logIds.size() > 1
                    ? ("Delete " + item.logIds.size() + " Grouped Logs")
                    : "Delete This Call Log";
            actions.add(new IosContextMenu.Action(
                    delLbl, R.drawable.ic_trash, true, () -> deleteRecentGroupAsync(item.logIds)));
        }
        IosContextMenu.show(this, title, subtitle, recentAvatarInitials(item),
                item.photoUri, recentAvatarFill(item), recentAvatarTextColor(item), actions);
    }

    private void showContactLongPressMenu(ContactEntry item) {
        String sub = (item.typeLabel != null && !item.typeLabel.isEmpty())
                ? item.typeLabel : "Contact";
        List<IosContextMenu.Action> actions = new ArrayList<>();
        actions.add(new IosContextMenu.Action(
                "Call " + item.name,
                R.drawable.ic_call, false, () -> placeCall(item.number)));
        actions.add(new IosContextMenu.Action(
                "Contact Details & History",
                R.drawable.ic_info, false, () -> startActivity(CallerDetailsActivity.createIntent(
                        this, item.number, item.name, "", false))));
        actions.add(new IosContextMenu.Action(
                "Send Message",
                R.drawable.ic_message, false, () -> sendSmsTo(item.number)));
        if (!LiveVoicemailApp.shouldHideDetailsForContact(this, item.name)) {
            actions.add(new IosContextMenu.Action(
                    "Copy Number",
                    R.drawable.ic_copy, false, () -> copyToClipboard(item.number)));
        }
        actions.add(new IosContextMenu.Action(
                item.starred ? "Remove from Favorites" : "Add to Favorites",
                R.drawable.ic_tab_contacts, false, () -> toggleContactFavorite(item, !item.starred)));
        actions.add(new IosContextMenu.Action(
                "Edit Contact",
                R.drawable.ic_edit, false, () -> {
                    try {
                        Uri uri = ContactsContract.Contacts.getLookupUri(item.contactId, item.lookupKey);
                        try {
                            startActivity(new Intent(Intent.ACTION_EDIT, uri));
                        } catch (Exception fallback) {
                            startActivity(new Intent(Intent.ACTION_VIEW, uri));
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, "Unable to open contact", Toast.LENGTH_SHORT).show();
                    }
                }));
        boolean blocked = BlockedCallHelper.isBlocked(this, item.number);
        actions.add(new IosContextMenu.Action(
                blocked ? "Unblock Number" : "Block Number",
                R.drawable.ic_info, !blocked, () -> toggleBlockNumberFromMenu(item.number, item.name)));
        if (item.contactId > 0 || (item.lookupKey != null && !item.lookupKey.isEmpty())) {
            actions.add(new IosContextMenu.Action(
                    "Delete Contact",
                    R.drawable.ic_trash, true, () -> deleteContactEntry(item)));
        }
        IosContextMenu.show(this, item.name, sub, initialsFor(item.name), item.photoUri,
                Color.parseColor("#2430D158"), getColor(R.color.ios_green), actions);
    }

    private void toggleContactFavorite(ContactEntry item, boolean starred) {
        if (item == null) {
            return;
        }
        DialerFormatters.setContactStarred(
                this,
                item.contactId,
                item.lookupKey,
                item.name,
                starred,
                () -> {
                    pendingFavoriteContact = item;
                    pendingFavoriteTarget = starred;
                    requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, REQ_PERMISSIONS);
                },
                this::loadContactsAsync);
    }

    private void toggleBlockNumberFromMenu(String number, String displayLabel) {
        if (number == null || number.trim().isEmpty()) {
            return;
        }
        if (BlockedCallHelper.isBlocked(this, number)) {
            BlockedCallHelper.unblockNumber(this, number);
            refreshStatus();
            Toast.makeText(this, "Unblocked " + displayLabel, Toast.LENGTH_SHORT).show();
            return;
        }
        LiquidGlassDialog.showConfirm(
                this,
                "Block Caller",
                "Block incoming calls from " + displayLabel + "?",
                "Block",
                true,
                () -> {
                    BlockedCallHelper.blockNumber(this, number);
                    refreshStatus();
                    Toast.makeText(this, "Blocked " + displayLabel, Toast.LENGTH_SHORT).show();
                },
                "Cancel");
    }

    private void showBlockedNumbersSheet() {
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            final List<BlockedCallHelper.BlockedEntry> entries = BlockedCallHelper.listBlocked(appCtx);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                String[] labels = new String[entries.size() + 1];
                labels[0] = "+ Block a Phone Number";
                for (int i = 0; i < entries.size(); i++) {
                    BlockedCallHelper.BlockedEntry e = entries.get(i);
                    String shown = DialerFormatters.formatPhoneDisplay(e.displayNumber);
                    labels[i + 1] = "Unblock · " + shown + (e.systemBlocked ? " (System)" : "");
                }
                String sub = entries.isEmpty()
                        ? "No blocked numbers yet"
                        : (entries.size() + " blocked · Tap a number to unblock");
                LiquidGlassDialog.showChoices(
                        this,
                        "Blocked Numbers",
                        sub,
                        labels,
                        idx -> {
                            if (idx == 0) {
                                LiquidGlassDialog.showInput(
                                        this,
                                        "Block Number",
                                        "Incoming calls matching this number will be auto-rejected",
                                        "+91 98XXXXXXXX",
                                        "",
                                        InputType.TYPE_CLASS_PHONE,
                                        "Block",
                                        num -> {
                                            if (DialerFormatters.digitsOnly(num).length() < 3) {
                                                Toast.makeText(this, "Enter a valid phone number", Toast.LENGTH_SHORT).show();
                                                return;
                                            }
                                            BlockedCallHelper.blockNumber(this, num);
                                            refreshStatus();
                                            Toast.makeText(this, "Blocked " + DialerFormatters.formatPhoneDisplay(num), Toast.LENGTH_SHORT).show();
                                        });
                            } else {
                                BlockedCallHelper.BlockedEntry target = entries.get(idx - 1);
                                LiquidGlassDialog.showConfirm(
                                        this,
                                        "Unblock Caller",
                                        "Allow incoming calls from "
                                                + DialerFormatters.formatPhoneDisplay(target.displayNumber) + " again?",
                                        "Unblock",
                                        false,
                                        () -> {
                                            BlockedCallHelper.unblockNumber(this, target.displayNumber);
                                            refreshStatus();
                                            Toast.makeText(this, "Unblocked caller", Toast.LENGTH_SHORT).show();
                                        },
                                        "Cancel");
                            }
                        },
                        "Close");
            });
        });
    }

    private void deleteContactEntry(ContactEntry item) {
        if (item == null) {
            return;
        }
        DialerFormatters.confirmAndDeleteContact(
                this,
                item.contactId,
                item.lookupKey,
                item.name,
                item.number,
                () -> {
                    pendingDeleteContact = item;
                    requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, REQ_PERMISSIONS);
                },
                () -> {
                    pendingDeleteContact = null;
                    loadContactsAsync();
                    loadRecentsAsync();
                });
    }

    private void showVoicemailLongPressMenu(VoicemailStore.VoicemailEntry entry) {
        String title = (entry.callerName != null && !entry.callerName.isEmpty())
                ? entry.callerName
                : DialerFormatters.formatPhoneDisplay(entry.number);
        String sub = (entry.isCallRecording ? "Call Recording" : "Voicemail")
                + " · " + entry.formattedDuration() + " · " + entry.formattedTime();
        boolean playing = audioPlayer != null && audioPlayer.isPlaying(entry.id);
        List<IosContextMenu.Action> actions = new ArrayList<>();
        actions.add(new IosContextMenu.Action(
                playing ? "Pause Audio" : "Play Audio",
                playing ? R.drawable.ic_pause : R.drawable.ic_play,
                false,
                () -> {
                    expandedVmId = entry.id;
                    togglePlayback(entry);
                    if (voicemailAdapter != null) {
                        voicemailAdapter.notifyDataSetChanged();
                    }
                }));
        actions.add(new IosContextMenu.Action(
                entry.isCallRecording ? "Share Recording" : "Share Voicemail",
                R.drawable.ic_share,
                false,
                () -> DialerFormatters.shareAudioEntry(this, entry)));
        actions.add(new IosContextMenu.Action(
                "Caller Details & Recordings",
                R.drawable.ic_info,
                false,
                () -> startActivity(CallerDetailsActivity.createIntent(
                        this, entry.number, entry.callerName, "", !entry.isCallRecording, entry.isCallRecording))));
        if (!entry.number.isEmpty() && !"Unknown".equalsIgnoreCase(entry.number)) {
            actions.add(new IosContextMenu.Action(
                    "Call Back",
                    R.drawable.ic_call,
                    false,
                    () -> placeCall(entry.number)));
            actions.add(new IosContextMenu.Action(
                    "Copy Number",
                    R.drawable.ic_copy,
                    false,
                    () -> copyToClipboard(entry.number)));
        }
        actions.add(new IosContextMenu.Action(
                entry.isCallRecording ? "Delete Recording" : "Delete Voicemail",
                R.drawable.ic_trash,
                true,
                () -> {
                    if (audioPlayer != null && audioPlayer.isPlaying(entry.id)) {
                        stopAudioPlayback();
                    }
                    VoicemailStore.deleteEntry(entry);
                    loadVoicemailsAsync();
                }));
        IosContextMenu.show(this, title, sub, initialsFor(title), "",
                entry.isCallRecording ? Color.parseColor("#2430D158") : Color.parseColor("#24BF5AF2"),
                entry.isCallRecording ? getColor(R.color.ios_green) : getColor(R.color.ios_purple),
                actions);
    }

    private void openAddContact(String number) {
        openAddContact(number, "");
    }

    private void openAddContact(String number, String suggestedName) {
        try {
            Intent intent = new Intent(ContactsContract.Intents.Insert.ACTION);
            intent.setType(ContactsContract.RawContacts.CONTENT_TYPE);
            if (number != null && !number.trim().isEmpty()) {
                intent.putExtra(ContactsContract.Intents.Insert.PHONE, number.trim());
            }
            if (suggestedName != null && !suggestedName.trim().isEmpty()) {
                intent.putExtra(ContactsContract.Intents.Insert.NAME, suggestedName.trim());
            }
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "No Contacts app available", Toast.LENGTH_SHORT).show();
        }
    }

    private void sendSmsTo(String number) {
        if (number == null || number.trim().isEmpty()) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + number.trim())));
        } catch (Exception e) {
            Toast.makeText(this, "No messaging app found", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null && text != null && !text.isEmpty()) {
            cm.setPrimaryClip(ClipData.newPlainText("phone", text));
            Toast.makeText(this, "Copied " + text, Toast.LENGTH_SHORT).show();
        }
    }

    private void deleteRecentGroupAsync(List<Long> callLogIds) {
        if (callLogIds == null || callLogIds.isEmpty()) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.WRITE_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            requestMissingPermissions();
            return;
        }
        final List<Long> snapshot = new ArrayList<>(callLogIds);
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            for (Long callLogId : snapshot) {
                try {
                    appCtx.getContentResolver().delete(
                            CallLog.Calls.CONTENT_URI,
                            CallLog.Calls._ID + "=?",
                            new String[]{String.valueOf(callLogId)});
                } catch (Exception ignored) {
                }
            }
            runOnUiThread(this::loadRecentsAsync);
        });
    }

    private static final class ContactHolder {
        TextView avatar;
        ImageView avatarImg;
        TextView name;
        TextView number;
        View rightNormal;
        ImageView info;
        View confirmPill;
    }

    private final class ContactAdapter extends BaseAdapter {
        private static final int TYPE_HEADER = 0;
        private static final int TYPE_CONTACT = 1;

        @Override public int getCount() { return contactRows.size(); }
        @Override public Object getItem(int pos) { return contactRows.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int pos) {
            return contactRows.get(pos).isHeader() ? TYPE_HEADER : TYPE_CONTACT;
        }
        @Override public boolean isEnabled(int pos) {
            return pos >= 0 && pos < contactRows.size() && !contactRows.get(pos).isHeader();
        }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            ContactRow row = contactRows.get(pos);
            if (row.isHeader()) {
                TextView headerTv;
                if (convertView == null) {
                    convertView = LayoutInflater.from(MainDialerActivity.this)
                            .inflate(R.layout.item_contact_header, parent, false);
                }
                headerTv = convertView.findViewById(R.id.tv_contact_section);
                headerTv.setText(row.sectionHeader);
                return convertView;
            }

            ContactHolder h;
            if (convertView == null) {
                convertView = LayoutInflater.from(MainDialerActivity.this)
                        .inflate(R.layout.item_contact, parent, false);
                h = new ContactHolder();
                h.avatar = convertView.findViewById(R.id.tv_contact_avatar);
                h.avatarImg = convertView.findViewById(R.id.iv_contact_avatar);
                h.name = convertView.findViewById(R.id.tv_contact_name);
                h.number = convertView.findViewById(R.id.tv_contact_number);
                h.rightNormal = convertView.findViewById(R.id.layout_contact_right_normal);
                h.info = convertView.findViewById(R.id.btn_contact_info);
                h.confirmPill = convertView.findViewById(R.id.pill_contact_call_confirm);
                convertView.setTag(h);
            } else {
                h = (ContactHolder) convertView.getTag();
            }

            ContactEntry item = row.contact;
            DialerFormatters.bindAvatarView(
                    MainDialerActivity.this, item.photoUri, initialsFor(item.name),
                    Color.parseColor("#240A84FF"), getColor(R.color.ios_blue),
                    h.avatar, h.avatarImg);
            h.name.setText((item.starred ? "★ " : "") + item.name);
            h.number.setVisibility(View.GONE);
            h.info.setOnClickListener(v -> startActivity(CallerDetailsActivity.createIntent(
                    MainDialerActivity.this, item.number, item.name, "", false)));

            boolean isArmed = armedCallKey != null && armedCallKey.equals(contactConfirmKey(item));
            UiMotion.animateSlideSwapRight(h.rightNormal, h.confirmPill, isArmed, false);
            if (isArmed) {
                armedNormalView = h.rightNormal;
                armedConfirmPill = h.confirmPill;
            }
            return convertView;
        }
    }

    private static final class VoicemailHolder {
        View unreadDot;
        TextView caller;
        TextView snippet;
        TextView date;
        TextView dur;
        ImageView btnInfo;
        ImageView btnQuickDelete;
        View expanded;
        View btnPlay;
        ImageView icPlay;
        SeekBar seek;
        TextView playPos;
        View btnSpeaker;
        ImageView icSpeaker;
        TextView transcript;
        View btnShare;
        View btnCallBack;
        View btnDelete;
    }

    private final class VoicemailAdapter extends BaseAdapter {
        @Override public int getCount() { return activeMediaList().size(); }
        @Override public Object getItem(int pos) { return activeMediaList().get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            VoicemailHolder h;
            if (convertView == null) {
                convertView = LayoutInflater.from(MainDialerActivity.this)
                        .inflate(R.layout.item_voicemail, parent, false);
                h = new VoicemailHolder();
                h.unreadDot = convertView.findViewById(R.id.view_vm_unread_dot);
                h.caller = convertView.findViewById(R.id.tv_vm_caller);
                h.snippet = convertView.findViewById(R.id.tv_vm_snippet);
                h.date = convertView.findViewById(R.id.tv_vm_date);
                h.dur = convertView.findViewById(R.id.tv_vm_dur);
                h.btnInfo = convertView.findViewById(R.id.btn_vm_info);
                h.btnQuickDelete = convertView.findViewById(R.id.btn_vm_quick_delete);
                h.expanded = convertView.findViewById(R.id.layout_vm_expanded);
                h.btnPlay = convertView.findViewById(R.id.btn_vm_play);
                h.icPlay = convertView.findViewById(R.id.ic_vm_play);
                h.seek = convertView.findViewById(R.id.seek_vm);
                h.playPos = convertView.findViewById(R.id.tv_vm_play_pos);
                h.btnSpeaker = convertView.findViewById(R.id.btn_vm_speaker);
                h.icSpeaker = convertView.findViewById(R.id.ic_vm_speaker);
                h.transcript = convertView.findViewById(R.id.tv_vm_transcript);
                h.btnShare = convertView.findViewById(R.id.btn_vm_share);
                h.btnCallBack = convertView.findViewById(R.id.btn_vm_call_back);
                h.btnDelete = convertView.findViewById(R.id.btn_vm_delete);
                convertView.setTag(h);
            } else {
                h = (VoicemailHolder) convertView.getTag();
            }

            VoicemailStore.VoicemailEntry item = activeMediaList().get(pos);
            String title = (item.callerName != null && !item.callerName.isEmpty())
                    ? item.callerName
                    : DialerFormatters.formatPhoneDisplay(item.number);
            h.unreadDot.setVisibility(item.unread ? View.VISIBLE : View.INVISIBLE);
            h.caller.setText(title);
            boolean hideVmNum = LiveVoicemailApp.shouldHideDetailsForContact(
                    MainDialerActivity.this, item.callerName);
            String fallbackNote = item.isCallRecording ? "Recorded Call"
                    : (hideVmNum ? "Voicemail" : DialerFormatters.formatPhoneDisplay(item.number));
            h.snippet.setText(item.transcript.isEmpty() ? fallbackNote : item.transcript);
            h.date.setText(item.formattedTime());
            h.dur.setText(item.formattedDuration());

            h.btnQuickDelete.setVisibility(voicemailEditMode ? View.VISIBLE : View.GONE);
            h.btnInfo.setVisibility(voicemailEditMode ? View.GONE : View.VISIBLE);

            h.btnInfo.setOnClickListener(v -> startActivity(CallerDetailsActivity.createIntent(
                    MainDialerActivity.this, item.number, item.callerName, "", !item.isCallRecording, item.isCallRecording)));

            View.OnClickListener delListener = v -> {
                if (audioPlayer != null && audioPlayer.isPlaying(item.id)) {
                    stopAudioPlayback();
                }
                VoicemailStore.deleteEntry(item);
                loadVoicemailsAsync();
            };
            h.btnQuickDelete.setOnClickListener(delListener);

            boolean isExpanded = item.id.equals(expandedVmId);
            h.expanded.setVisibility(isExpanded ? View.VISIBLE : View.GONE);
            if (isExpanded && !item.id.equals(lastAnimatedVmId)) {
                lastAnimatedVmId = item.id;
                UiMotion.animatePopReveal(h.expanded);
            }
            if (isExpanded) {
                boolean isPlaying = audioPlayer != null && audioPlayer.isPlaying(item.id);
                boolean speakerOn = audioPlayer == null || audioPlayer.isSpeakerOn();
                h.icPlay.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
                h.btnSpeaker.setBackgroundResource(
                        speakerOn ? R.drawable.bg_ios_pill_blue : R.drawable.bg_ios_glass_circle);
                h.icSpeaker.setAlpha(speakerOn ? 1f : 0.72f);

                int totalMs = isPlaying ? audioPlayer.getDurationMs(item.durationSec)
                        : Math.max(1, item.durationSec) * 1000;
                h.seek.setMax(totalMs);
                int curMs = isPlaying ? audioPlayer.getCurrentPositionMs() : 0;
                h.seek.setProgress(Math.min(curMs, totalMs));
                h.playPos.setText(UiMotion.formatDurationClock(
                        isPlaying ? audioPlayer.getPlayingPosSec() : item.durationSec));
                h.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                        if (fromUser && audioPlayer != null && audioPlayer.isPlaying(item.id)) {
                            audioPlayer.seekTo(progress);
                        }
                    }
                    @Override public void onStartTrackingTouch(SeekBar sb) {}
                    @Override public void onStopTrackingTouch(SeekBar sb) {}
                });
                String emptyPlay = item.isCallRecording
                        ? "Tap Play to listen to this call recording."
                        : "(No speech transcript captured)";
                h.transcript.setText(item.transcript.isEmpty()
                        ? emptyPlay
                        : item.transcript);
                h.btnPlay.setOnClickListener(v -> togglePlayback(item));
                h.btnSpeaker.setOnClickListener(v -> {
                    if (audioPlayer != null) {
                        boolean nowSpk = audioPlayer.toggleSpeaker();
                        Toast.makeText(MainDialerActivity.this,
                                nowSpk ? "Speaker audio" : "Earpiece audio", Toast.LENGTH_SHORT).show();
                    }
                });
                if (h.btnShare != null) {
                    UiMotion.attachIosPressSpring(h.btnShare, 0.94f, true);
                    h.btnShare.setOnClickListener(v -> DialerFormatters.shareAudioEntry(MainDialerActivity.this, item));
                }
                h.btnCallBack.setOnClickListener(v -> placeCall(item.number));
                h.btnDelete.setOnClickListener(delListener);
            }
            return convertView;
        }
    }

    private boolean isDefaultDialerRoleHeld() {
        RoleManager rm = getSystemService(RoleManager.class);
        return rm != null && rm.isRoleHeld(RoleManager.ROLE_DIALER);
    }

    private int countMissingRuntimePermissions() {
        int missing = 0;
        for (String perm : REQUIRED_PERMISSIONS) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                missing++;
            }
        }
        return missing;
    }

    private boolean canUseFullScreenCalls() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        return nm != null && nm.canUseFullScreenIntent();
    }

    private void refreshVoicemailRootBanner() {
        if (cardVmRootRequired != null) {
            cardVmRootRequired.setVisibility(hasRootAccessCached ? View.GONE : View.VISIBLE);
        }
    }

    private void maybeStartInstallOnboarding() {
        if (isFinishing() || (activeSetupDialog != null && activeSetupDialog.isShowing())) {
            return;
        }
        boolean isDefault = isDefaultDialerRoleHeld();
        int missingPerms = countMissingRuntimePermissions();
        boolean canOverlay = Settings.canDrawOverlays(this);
        boolean canFsi = canUseFullScreenCalls();

        if (!isDefault || missingPerms > 0 || !canOverlay || !canFsi) {
            List<String> needed = new ArrayList<>();
            if (!isDefault) needed.add("• Default Phone app role");
            if (missingPerms > 0) needed.add("• Phone, Contacts, Call Log & Microphone permissions");
            if (!canOverlay) needed.add("• Display over other apps (Call Banner)");
            if (!canFsi) needed.add("• Full-screen Lockscreen call alerts");
            if (!LiveVoicemailApp.prefs(this).getBoolean("install_root_prompted", false)) {
                needed.add("• Root access check for Live Voicemail");
            }
            activeSetupDialog = LiquidGlassDialog.showConfirm(
                    this,
                    "Permissions Needed",
                    "To work smoothly as your Phone & Live Voicemail dialer, please allow:\n\n"
                            + String.join("\n", needed),
                    "Allow Setup",
                    false,
                    () -> {
                        onboardingFlowActive = true;
                        askedRoleThisFlow = false;
                        askedPermsThisFlow = false;
                        askedSpecialThisFlow = false;
                        advanceOnboardingStep();
                    },
                    null,
                    null,
                    "Later",
                    () -> onboardingFlowActive = false);
        } else if (!LiveVoicemailApp.prefs(this).getBoolean("install_root_prompted", false)) {
            refreshRootAccessAsync(true, false);
        }
    }

    private void advanceOnboardingStep() {
        if (isFinishing()) {
            return;
        }
        if (!askedRoleThisFlow && !isDefaultDialerRoleHeld()) {
            askedRoleThisFlow = true;
            requestDialerRole();
            return;
        }
        if (!askedPermsThisFlow && countMissingRuntimePermissions() > 0) {
            askedPermsThisFlow = true;
            requestMissingPermissions();
            return;
        }
        if (!askedSpecialThisFlow && (!Settings.canDrawOverlays(this) || !canUseFullScreenCalls())) {
            askedSpecialThisFlow = true;
            showSpecialPermissionsStepDialog();
            return;
        }
        onboardingFlowActive = false;
        if (!LiveVoicemailApp.prefs(this).getBoolean("install_root_prompted", false)) {
            refreshRootAccessAsync(true, false);
        }
    }

    private void showSpecialPermissionsStepDialog() {
        boolean needOverlay = !Settings.canDrawOverlays(this);
        boolean needFsi = !canUseFullScreenCalls();
        if (!needOverlay && !needFsi) {
            advanceOnboardingStep();
            return;
        }
        StringBuilder msg = new StringBuilder("Enable special call display access:\n\n");
        if (needOverlay) msg.append("• Display over other apps → Floating Call Banner\n");
        if (needFsi) msg.append("• Full-screen notifications → Lockscreen Calls\n");
        String neutralLbl = needOverlay ? "Open Overlay" : "Open Lockscreen";
        Runnable neutralAct = needOverlay ? this::openOverlaySettings : this::openFullScreenIntentSettings;
        activeSetupDialog = LiquidGlassDialog.showConfirm(
                this,
                "Call Display Access",
                msg.toString().trim(),
                "Continue",
                false,
                this::advanceOnboardingStep,
                neutralLbl,
                neutralAct,
                "Skip",
                () -> {
                    onboardingFlowActive = false;
                    if (!LiveVoicemailApp.prefs(this).getBoolean("install_root_prompted", false)) {
                        refreshRootAccessAsync(true, false);
                    }
                });
    }

    private void refreshRootAccessAsync(final boolean promptIfMissing, final boolean userTriggered) {
        final android.content.Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            boolean rootOk = PrivilegedAudioBridge.hasRootAccess();
            if (rootOk) {
                PrivilegedAudioBridge.ensureAllHelpersSynced(appCtx);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                hasRootAccessCached = rootOk;
                refreshStatus();
                if (rootOk) {
                    LiveVoicemailApp.prefs(appCtx).edit().putBoolean("install_root_prompted", true).apply();
                    if (userTriggered) {
                        Toast.makeText(this, "Root access active · Voicemail ready", Toast.LENGTH_SHORT).show();
                    }
                } else if (promptIfMissing) {
                    boolean firstInstallPrompt = !LiveVoicemailApp.prefs(appCtx)
                            .getBoolean("install_root_prompted", false);
                    if (userTriggered || firstInstallPrompt) {
                        LiveVoicemailApp.prefs(appCtx).edit().putBoolean("install_root_prompted", true).apply();
                        showRootRequiredDialog();
                    }
                }
            });
        });
    }

    private void showRootRequiredDialog() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (activeSetupDialog != null && activeSetupDialog.isShowing()) {
            activeSetupDialog.dismiss();
        }
        activeSetupDialog = LiquidGlassDialog.showConfirm(
                this,
                "Add Phone as Root User",
                "Regular calls work without root, but Live Voicemail needs Root access to inject your greeting into Qualcomm PAL audio and capture caller audio.\n\nOpen Magisk, KernelSU, or APatch → Superuser → grant Root access to \"Phone\" (com.poco.livevoicemail), then tap Check Root.",
                "Check Root",
                false,
                () -> refreshRootAccessAsync(true, true),
                "Open Root App",
                this::openRootManagerApp,
                "Later",
                null);
    }

    private void openRootManagerApp() {
        String[] pkgs = new String[]{
                "com.rifsxd.ksunext",
                "me.weishu.kernelsu",
                "com.sukisu.ultra",
                "com.topjohnwu.magisk",
                "io.github.vvb2060.magisk",
                "me.bmax.apatch"
        };
        PackageManager pm = getPackageManager();
        for (String pkg : pkgs) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) {
                try {
                    startActivity(launch);
                    return;
                } catch (Exception ignored) {
                }
            }
        }
        Toast.makeText(this,
                "Open your Magisk / KernelSU / APatch app and enable Root for Phone",
                Toast.LENGTH_LONG).show();
    }

    private void openTelegramSupport() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.TELEGRAM_URL)));
        } catch (Exception e) {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Telegram", AppUpdater.TELEGRAM_URL));
            }
            Toast.makeText(this, "Copied " + AppUpdater.TELEGRAM_URL, Toast.LENGTH_SHORT).show();
        }
    }

    private void checkForGitHubUpdate() {
        if (updateCheckRunning) {
            return;
        }
        updateCheckRunning = true;
        if (tvUpdateAction != null) {
            tvUpdateAction.setText("Checking...");
        }
        AppUpdater.checkLatestReleaseAsync(this, (release, error, networkBlocked) -> {
            updateCheckRunning = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (tvUpdateAction != null) {
                tvUpdateAction.setText("Check ›");
            }
            if (error != null && networkBlocked) {
                LiquidGlassDialog.showConfirm(
                        this,
                        "Network Access Needed",
                        "Phone cannot reach GitHub updates.\n\n• Turn on Wi-Fi or Mobile Data.\n• If internet is already ON, open App Info → Mobile data & Wi-Fi → turn Allow network access ON.",
                        "App Info",
                        false,
                        () -> {
                            try {
                                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName()));
                                startActivity(i);
                            } catch (Exception ignored) {
                            }
                        },
                        "Internet Settings",
                        () -> {
                            try {
                                startActivity(new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY));
                            } catch (Exception e) {
                                try {
                                    startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                                } catch (Exception ignored) {
                                }
                            }
                        },
                        "Cancel",
                        null);
                return;
            }
            if (error != null) {
                LiquidGlassDialog.showConfirm(
                        this,
                        "Update Check",
                        error,
                        "OK",
                        false,
                        null,
                        null,
                        null,
                        "GitHub",
                        () -> {
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.REPO_URL + "/releases")));
                            } catch (Exception ignored) {
                            }
                        });
                return;
            }
            if (!release.updateAvailable) {
                LiquidGlassDialog.showConfirm(
                        this,
                        "Up to Date",
                        "Phone v" + AppUpdater.getCurrentVersionName(this)
                                + " is already on the latest GitHub release (" + release.tagName + ").",
                        "OK",
                        false,
                        null,
                        null,
                        null,
                        "View Releases",
                        () -> {
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)));
                            } catch (Exception ignored) {
                            }
                        });
                return;
            }
            String sizeMb = release.apkSizeBytes > 0
                    ? String.format(Locale.US, "%.1f MB", release.apkSizeBytes / (1024f * 1024f))
                    : "";
            StringBuilder details = new StringBuilder();
            if (!release.title.isEmpty()) {
                details.append(release.title).append('\n');
            }
            if (!sizeMb.isEmpty()) {
                details.append("APK: ").append(release.apkAssetName).append(" (").append(sizeMb).append(")\n");
            }
            if (!release.releaseNotes.isEmpty()) {
                details.append('\n').append(release.releaseNotes);
            }
            boolean hasApk = !release.apkDownloadUrl.isEmpty();
            LiquidGlassDialog.showConfirm(
                    this,
                    "Update Available · " + release.tagName,
                    details.toString().trim(),
                    hasApk ? "Download & Install" : "Open GitHub",
                    false,
                    () -> {
                        if (hasApk) {
                            downloadAndInstallUpdate(release);
                        } else {
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)));
                            } catch (Exception ignored) {
                            }
                        }
                    },
                    "Later");
        });
    }

    private void downloadAndInstallUpdate(AppUpdater.ReleaseInfo release) {
        final LiquidGlassDialog.ProgressHandle progressDlg = LiquidGlassDialog.showProgress(
                this, "Downloading Update", "Downloading " + release.tagName + "...");

        AppUpdater.downloadApkAsync(this, release, new AppUpdater.DownloadCallback() {
            @Override
            public void onProgress(long downloadedBytes, long totalBytes) {
                if (isFinishing() || !progressDlg.isShowing()) {
                    return;
                }
                if (totalBytes > 0) {
                    int pct = (int) Math.min(100, (downloadedBytes * 100L) / totalBytes);
                    progressDlg.setProgress(pct);
                    progressDlg.updateMessage(String.format(Locale.US, "Downloading %s: %d%% (%.1f / %.1f MB)",
                            release.tagName, pct, downloadedBytes / (1024f * 1024f), totalBytes / (1024f * 1024f)));
                } else {
                    progressDlg.updateMessage(String.format(Locale.US, "Downloading %s: %.1f MB",
                            release.tagName, downloadedBytes / (1024f * 1024f)));
                }
            }

            @Override
            public void onComplete(File apkFile, String errorMessage) {
                if (progressDlg.isShowing()) {
                    progressDlg.dismiss();
                }
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (errorMessage != null || apkFile == null) {
                    LiquidGlassDialog.showConfirm(
                            MainDialerActivity.this,
                            "Download Failed",
                            errorMessage != null ? errorMessage : "Could not download APK.",
                            "OK",
                            false,
                            null,
                            null);
                    return;
                }
                promptInstallUpdateApk(apkFile, release.tagName);
            }
        });
    }

    private void promptInstallUpdateApk(final File apkFile, String tagName) {
        LiquidGlassDialog.showConfirm(
                this,
                "Install " + tagName,
                "Update APK downloaded cleanly. Choose how to install:",
                "Install",
                false,
                () -> {
                    if (!getPackageManager().canRequestPackageInstalls()) {
                        pendingUpdateApkFile = apkFile;
                        try {
                            Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName()));
                            startActivityForResult(permIntent, REQ_INSTALL_UNKNOWN);
                            Toast.makeText(this, "Allow \"Install unknown apps\" then go back", Toast.LENGTH_LONG).show();
                        } catch (Exception e) {
                            Toast.makeText(this, "Enable Install Unknown Apps in Settings", Toast.LENGTH_LONG).show();
                        }
                        return;
                    }
                    AppUpdater.launchSystemApkInstaller(this, apkFile);
                },
                hasRootAccessCached ? "Root Install" : null,
                hasRootAccessCached ? () -> {
                    Toast.makeText(this, "Installing " + tagName + " via Root...", Toast.LENGTH_LONG).show();
                    AppUpdater.launchRootSelfInstall(apkFile);
                } : null,
                "Later",
                null);
    }
}
