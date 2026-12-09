package com.poco.livevoicemail;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class CallerDetailsActivity extends Activity {
    public static final String EXTRA_NUMBER = "extra_number";
    public static final String EXTRA_CONTACT_NAME = "extra_contact_name";
    public static final String EXTRA_CNAP_NAME = "extra_cnap_name";
    public static final String EXTRA_SHOW_VOICEMAILS = "extra_show_voicemails";
    public static final String EXTRA_SHOW_RECORDINGS = "extra_show_recordings";
    private static final int REQ_WRITE_CONTACTS = 201;

    private static final class ContactPhoneItem {
        final String number;
        final String label;
        final boolean lastUsed;

        ContactPhoneItem(String number, String label, boolean lastUsed) {
            this.number = number;
            this.label = label;
            this.lastUsed = lastUsed;
        }
    }

    private static final class LogItem {
        final long id;
        final int type;
        final long dateMs;
        final int durationSec;
        final String geo;
        final String simLabel;
        final boolean isVoicemail;

        LogItem(long id, int type, long dateMs, int durationSec, String geo,
                String simLabel, boolean isVoicemail) {
            this.id = id;
            this.type = type;
            this.dateMs = dateMs;
            this.durationSec = durationSec;
            this.geo = geo;
            this.simLabel = simLabel;
            this.isVoicemail = isVoicemail;
        }
    }

    private final List<LogItem> logs = new ArrayList<>();
    private final List<ContactPhoneItem> phoneItems = new ArrayList<>();
    private final List<VoicemailStore.VoicemailEntry> recordings = new ArrayList<>();
    private final List<VoicemailStore.VoicemailEntry> voicemails = new ArrayList<>();

    private String phoneNumber = "";
    private String contactName = "";
    private String cnapName = "";
    private String numberTypeLabel = "Phone";
    private long contactId = -1L;
    private String lookupKey = "";
    private String photoUri = "";
    private String firstGeo = "";

    private int activeDetailsTab = 0; // 0 = Details, 1 = Recordings, 2 = Voicemails
    private int previousDetailsTab = -1;
    private boolean showAllHistory = false;
    private boolean editMode = false;
    private boolean contactStarred = false;
    private boolean pendingDeleteAfterPerm = false;
    private boolean pendingFavoriteAfterPerm = false;
    private String expandedVmId;
    private String lastAnimatedExpandedVmId;
    private VoicemailAudioPlayer audioPlayer;

    private TextView tvAvatar;
    private ImageView ivAvatar;
    private TextView tvName;
    private TextView tvSub;
    private TextView tvCnapPill;
    private ImageView ivActionContact;
    private TextView lblActionContact;
    private TextView btnEdit;
    private View viewCallerSegPill;
    private TextView segDetails;
    private TextView segRecordings;
    private TextView segVoicemails;
    private LinearLayout panelDetails;
    private LinearLayout panelRecordings;
    private LinearLayout panelVoicemails;
    private LinearLayout layoutInfoNumbers;
    private View layoutCnapRow;
    private TextView tvCnapValue;
    private TextView tvHistoryCount;
    private LinearLayout layoutHistoryRows;
    private TextView btnHistoryShowAll;
    private TextView tvHistoryEmpty;
    private TextView btnRowFavorite;
    private View divRowFavorite;
    private TextView btnRowGreeting;
    private TextView btnRowContactAction;
    private View divRowBlock;
    private TextView btnRowBlock;
    private View divRowDeleteContact;
    private TextView btnRowDeleteContact;
    private TextView btnRowDeleteAll;
    private LinearLayout layoutRecRows;
    private TextView tvRecEmpty;
    private LinearLayout layoutVmRows;
    private TextView tvVmEmpty;

    public static Intent createIntent(Context context, String number, String contactName,
                                      String cnapName, boolean showVoicemails) {
        return createIntent(context, number, contactName, cnapName, showVoicemails, false);
    }

    public static Intent createIntent(Context context, String number, String contactName,
                                      String cnapName, boolean showVoicemails, boolean showRecordings) {
        return new Intent(context, CallerDetailsActivity.class)
                .putExtra(EXTRA_NUMBER, number != null ? number : "")
                .putExtra(EXTRA_CONTACT_NAME, contactName != null ? contactName : "")
                .putExtra(EXTRA_CNAP_NAME, cnapName != null ? cnapName : "")
                .putExtra(EXTRA_SHOW_VOICEMAILS, showVoicemails)
                .putExtra(EXTRA_SHOW_RECORDINGS, showRecordings);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_caller_details);
        audioPlayer = new VoicemailAudioPlayer(this, new VoicemailAudioPlayer.Listener() {
            @Override public void onPlaybackProgress(String id, int posSec) { renderAudioLists(); }
            @Override public void onPlaybackStopped() { renderAudioLists(); }
            @Override public void onOutputRouteChanged(boolean speakerOn) { renderAudioLists(); }
        });
        applyInsets();
        readIntentExtras(getIntent());
        bindViews();
        wireActions();
        updateSegmentUi();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readIntentExtras(intent);
        updateSegmentUi();
        loadCallerDataAsync();
    }

    @Override
    protected void onStart() {
        super.onStart();
        loadCallerDataAsync();
    }

    @Override
    protected void onStop() {
        stopAudioPlayback();
        super.onStop();
    }

    private void applyInsets() {
        View root = findViewById(R.id.details_root);
        if (root != null) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
    }

    private void readIntentExtras(Intent intent) {
        if (intent == null) {
            return;
        }
        phoneNumber = nonNullTrim(intent.getStringExtra(EXTRA_NUMBER));
        contactName = nonNullTrim(intent.getStringExtra(EXTRA_CONTACT_NAME));
        cnapName = nonNullTrim(intent.getStringExtra(EXTRA_CNAP_NAME));
        if (intent.getBooleanExtra(EXTRA_SHOW_RECORDINGS, false)) {
            activeDetailsTab = 1;
        } else {
            activeDetailsTab = intent.getBooleanExtra(EXTRA_SHOW_VOICEMAILS, false) ? 2 : 0;
        }
        showAllHistory = false;
    }

    private void bindViews() {
        tvAvatar = findViewById(R.id.tv_details_avatar);
        ivAvatar = findViewById(R.id.iv_details_avatar);
        tvName = findViewById(R.id.tv_details_name);
        tvSub = findViewById(R.id.tv_details_sub);
        tvCnapPill = findViewById(R.id.tv_details_cnap_pill);
        ivActionContact = findViewById(R.id.iv_action_contact);
        lblActionContact = findViewById(R.id.lbl_action_contact);
        btnEdit = findViewById(R.id.btn_details_edit);
        viewCallerSegPill = findViewById(R.id.view_caller_seg_pill);
        segDetails = findViewById(R.id.seg_caller_details);
        segRecordings = findViewById(R.id.seg_caller_recordings);
        segVoicemails = findViewById(R.id.seg_caller_voicemails);
        panelDetails = findViewById(R.id.panel_caller_details);
        panelRecordings = findViewById(R.id.panel_caller_recordings);
        panelVoicemails = findViewById(R.id.panel_caller_voicemails);
        layoutInfoNumbers = findViewById(R.id.layout_info_numbers);
        layoutCnapRow = findViewById(R.id.layout_info_cnap_row);
        tvCnapValue = findViewById(R.id.tv_info_cnap_value);
        tvHistoryCount = findViewById(R.id.tv_history_count);
        layoutHistoryRows = findViewById(R.id.layout_call_history_rows);
        btnHistoryShowAll = findViewById(R.id.btn_history_show_all);
        tvHistoryEmpty = findViewById(R.id.tv_history_empty);
        btnRowFavorite = findViewById(R.id.btn_row_favorite);
        divRowFavorite = findViewById(R.id.div_row_favorite);
        btnRowGreeting = findViewById(R.id.btn_row_greeting);
        btnRowContactAction = findViewById(R.id.btn_row_contact_action);
        divRowBlock = findViewById(R.id.div_row_block);
        btnRowBlock = findViewById(R.id.btn_row_block);
        divRowDeleteContact = findViewById(R.id.div_row_delete_contact);
        btnRowDeleteContact = findViewById(R.id.btn_row_delete_contact);
        btnRowDeleteAll = findViewById(R.id.btn_row_delete_all);
        layoutRecRows = findViewById(R.id.layout_caller_rec_rows);
        tvRecEmpty = findViewById(R.id.tv_caller_rec_empty);
        layoutVmRows = findViewById(R.id.layout_caller_vm_rows);
        tvVmEmpty = findViewById(R.id.tv_caller_vm_empty);
    }

    private void wireActions() {
        View btnBack = findViewById(R.id.btn_details_back);
        View btnMsg = findViewById(R.id.btn_action_message);
        View btnCall = findViewById(R.id.btn_action_call);
        View btnCopy = findViewById(R.id.btn_action_copy);
        View btnContact = findViewById(R.id.btn_action_contact);
        View btnShare = findViewById(R.id.btn_row_share);

        View[] bounce = {
                btnBack, btnEdit, btnMsg, btnCall, btnCopy, btnContact,
                btnRowFavorite, btnRowGreeting, btnRowContactAction, btnRowBlock,
                btnRowDeleteContact, btnShare, btnRowDeleteAll,
                segDetails, segRecordings, segVoicemails, btnHistoryShowAll
        };
        for (View v : bounce) {
            UiMotion.attachIosPressSpring(v);
        }

        btnBack.setOnClickListener(v -> finish());
        btnEdit.setOnClickListener(v -> {
            editMode = !editMode;
            btnEdit.setText(editMode ? "Done" : "Edit");
            renderHistoryList();
            renderAudioLists();
        });

        btnMsg.setOnClickListener(v -> openSms(phoneNumber));
        btnCall.setOnClickListener(v -> placeCall(phoneNumber));
        btnCopy.setOnClickListener(v -> copyNumber(phoneNumber));
        btnContact.setOnClickListener(v -> openOrAddContact());
        if (btnRowFavorite != null) {
            btnRowFavorite.setOnClickListener(v -> triggerToggleFavorite());
        }
        if (btnRowGreeting != null) {
            btnRowGreeting.setOnClickListener(v -> showCallerGreetingPicker());
        }
        btnRowContactAction.setOnClickListener(v -> openOrAddContact());
        if (btnRowBlock != null) {
            btnRowBlock.setOnClickListener(v -> triggerToggleBlock());
        }
        if (btnRowDeleteContact != null) {
            btnRowDeleteContact.setOnClickListener(v -> triggerDeleteContact());
        }
        btnShare.setOnClickListener(v -> shareCaller());
        btnRowDeleteAll.setOnClickListener(v -> confirmDeleteAllHistory());
        btnHistoryShowAll.setOnClickListener(v -> {
            showAllHistory = !showAllHistory;
            renderHistoryList();
        });

        segDetails.setOnClickListener(v -> {
            activeDetailsTab = 0;
            updateSegmentUi();
        });
        segRecordings.setOnClickListener(v -> {
            activeDetailsTab = 1;
            updateSegmentUi();
        });
        segVoicemails.setOnClickListener(v -> {
            activeDetailsTab = 2;
            updateSegmentUi();
        });
    }

    private void updateSegmentUi() {
        TextView activeSeg = activeDetailsTab == 0 ? segDetails
                : (activeDetailsTab == 1 ? segRecordings : segVoicemails);
        UiMotion.animateDockPillToTab(viewCallerSegPill, activeSeg, previousDetailsTab >= 0);
        View target = activeDetailsTab == 0 ? panelDetails
                : (activeDetailsTab == 1 ? panelRecordings : panelVoicemails);
        View prevPanel = previousDetailsTab == 0 ? panelDetails
                : (previousDetailsTab == 1 ? panelRecordings
                : (previousDetailsTab == 2 ? panelVoicemails : null));
        if (previousDetailsTab < 0 || previousDetailsTab == activeDetailsTab || prevPanel == null) {
            panelDetails.setVisibility(activeDetailsTab == 0 ? View.VISIBLE : View.GONE);
            panelRecordings.setVisibility(activeDetailsTab == 1 ? View.VISIBLE : View.GONE);
            panelVoicemails.setVisibility(activeDetailsTab == 2 ? View.VISIBLE : View.GONE);
            if (previousDetailsTab < 0) {
                UiMotion.animateTabEnter(target);
            }
        } else {
            int dir = activeDetailsTab > previousDetailsTab ? 1 : -1;
            UiMotion.animateTabSwitch(prevPanel, target, dir);
        }
        previousDetailsTab = activeDetailsTab;
    }

    private void loadCallerDataAsync() {
        final Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            String targetKey = LiveVoicemailApp.normalizeNumberKey(phoneNumber);
            String resolvedContactName = "";
            String resolvedCnap = cnapName;
            String resolvedType = "Phone";
            long resolvedContactId = -1L;
            String resolvedLookup = "";
            String resolvedPhoto = "";
            boolean resolvedStarred = false;

            if (!phoneNumber.isEmpty() && appCtx.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                Uri lookupUri = Uri.withAppendedPath(
                        ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber));
                String[] cols = {
                        ContactsContract.PhoneLookup.CONTACT_ID,
                        ContactsContract.PhoneLookup.LOOKUP_KEY,
                        ContactsContract.PhoneLookup.DISPLAY_NAME,
                        ContactsContract.PhoneLookup.TYPE,
                        ContactsContract.PhoneLookup.LABEL,
                        ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
                        ContactsContract.PhoneLookup.STARRED
                };
                try (Cursor c = appCtx.getContentResolver().query(lookupUri, cols, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        resolvedContactId = c.getLong(0);
                        resolvedLookup = nonNullTrim(c.getString(1));
                        resolvedContactName = nonNullTrim(c.getString(2));
                        CharSequence tl = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                                appCtx.getResources(), c.getInt(3), c.getString(4));
                        if (tl != null && tl.length() > 0) {
                            resolvedType = tl.toString();
                        }
                        resolvedPhoto = nonNullTrim(c.getString(5));
                        resolvedStarred = c.getInt(6) == 1;
                    }
                } catch (Exception ignored) {
                }
            }

            Map<String, ContactPhoneItem> numberMap = new LinkedHashMap<>();
            if (resolvedContactId > 0 && appCtx.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                String[] phoneCols = {
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.LABEL
                };
                try (Cursor pc = appCtx.getContentResolver().query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        phoneCols,
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID + "=?",
                        new String[]{String.valueOf(resolvedContactId)},
                        null)) {
                    while (pc != null && pc.moveToNext()) {
                        String pNum = nonNullTrim(pc.getString(0));
                        if (pNum.isEmpty()) {
                            continue;
                        }
                        CharSequence tl = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                                appCtx.getResources(), pc.getInt(1), pc.getString(2));
                        String lbl = (tl != null && tl.length() > 0) ? tl.toString() : "Phone";
                        String k = LiveVoicemailApp.normalizeNumberKey(pNum);
                        String mapKey = k.isEmpty() ? pNum : k;
                        boolean isLast = matchesNumber(targetKey, phoneNumber, pNum);
                        if (!numberMap.containsKey(mapKey) || isLast) {
                            numberMap.put(mapKey, new ContactPhoneItem(pNum, lbl, isLast));
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (numberMap.isEmpty() && !phoneNumber.isEmpty()) {
                numberMap.put(phoneNumber, new ContactPhoneItem(phoneNumber, resolvedType, false));
            }
            List<ContactPhoneItem> loadedPhones = new ArrayList<>(numberMap.values());

            if (resolvedContactName.isEmpty() && !contactName.isEmpty()
                    && appCtx.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED) {
                resolvedContactName = contactName;
            } else if (resolvedContactName.isEmpty() && resolvedCnap.isEmpty()
                    && !contactName.isEmpty() && !contactName.equals(phoneNumber)) {
                resolvedCnap = contactName;
            }

            if (resolvedCnap.isEmpty()) {
                resolvedCnap = LiveVoicemailApp.lookupCnapName(appCtx, phoneNumber);
            }

            DialerFormatters.warmSimCache(appCtx);
            List<VoicemailStore.VoicemailEntry> allVms = VoicemailStore.listAll(appCtx);
            LiveVoicemailApp.VmCallMatcher vmMatcher =
                    LiveVoicemailApp.createVmCallMatcher(appCtx, allVms);
            List<LogItem> matchedLogs = new ArrayList<>();
            String geoFound = "";
            if (appCtx.checkSelfPermission(Manifest.permission.READ_CALL_LOG)
                    == PackageManager.PERMISSION_GRANTED) {
                try (Cursor c = queryCallLogsSafe(appCtx)) {
                    while (c != null && c.moveToNext()) {
                        long id = c.getLong(0);
                        String rowNum = nonNullTrim(c.getString(1));
                        long date = c.getLong(2);
                        int type = c.getInt(3);
                        int dur = c.getInt(4);
                        String geo = nonNullTrim(c.getString(5));
                        String pref = c.getColumnCount() > 6 ? nonNullTrim(c.getString(6)) : "";
                        String asserted = c.getColumnCount() > 7 ? nonNullTrim(c.getString(7)) : "";
                        String accId = c.getColumnCount() > 8 ? nonNullTrim(c.getString(8)) : "";

                        if (!matchesNumber(targetKey, phoneNumber, rowNum)) {
                            continue;
                        }
                        if (geoFound.isEmpty() && !geo.isEmpty()) {
                            geoFound = geo;
                        }
                        if (resolvedCnap.isEmpty()) {
                            String candidate = !pref.isEmpty() ? pref : asserted;
                            if (!candidate.isEmpty() && !candidate.equals(rowNum)) {
                                resolvedCnap = candidate;
                            }
                        }
                        String simLabel = DialerFormatters.resolveSimLabel(appCtx, accId);
                        boolean isVmCall = vmMatcher.isVoicemailCall(rowNum, type, date, dur);
                        matchedLogs.add(new LogItem(id, type, date, dur, geo, simLabel, isVmCall));
                    }
                } catch (Exception ignored) {
                }
            }

            List<VoicemailStore.VoicemailEntry> allRecs = VoicemailStore.listRecordings(appCtx);
            List<VoicemailStore.VoicemailEntry> matchedRecs = new ArrayList<>();
            for (VoicemailStore.VoicemailEntry rec : allRecs) {
                if (matchesNumber(targetKey, phoneNumber, rec.number)) {
                    matchedRecs.add(rec);
                }
            }

            List<VoicemailStore.VoicemailEntry> matchedVms = new ArrayList<>();
            for (VoicemailStore.VoicemailEntry vm : allVms) {
                if (matchesNumber(targetKey, phoneNumber, vm.number)) {
                    matchedVms.add(vm);
                }
            }

            final String fContactName = resolvedContactName;
            final String fCnap = resolvedCnap;
            final String fType = resolvedType;
            final long fCid = resolvedContactId;
            final String fLookup = resolvedLookup;
            final String fPhoto = resolvedPhoto;
            final String fGeo = geoFound;
            final boolean fStarred = resolvedStarred;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                contactName = fContactName;
                cnapName = fCnap;
                numberTypeLabel = fType;
                contactId = fCid;
                lookupKey = fLookup;
                photoUri = fPhoto;
                firstGeo = fGeo;
                contactStarred = fStarred;

                phoneItems.clear();
                phoneItems.addAll(loadedPhones);
                logs.clear();
                logs.addAll(matchedLogs);
                recordings.clear();
                recordings.addAll(matchedRecs);
                voicemails.clear();
                voicemails.addAll(matchedVms);
                if (expandedVmId == null) {
                    if (activeDetailsTab == 1 && recordings.size() == 1) {
                        expandedVmId = recordings.get(0).id;
                    } else if (voicemails.size() == 1) {
                        expandedVmId = voicemails.get(0).id;
                    }
                }

                renderHeader();
                renderHistoryList();
                renderAudioLists();
            });
        });
    }

    private Cursor queryCallLogsSafe(Context appCtx) {
        String[] fullCols = {
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.DATE,
                CallLog.Calls.TYPE,
                CallLog.Calls.DURATION,
                CallLog.Calls.GEOCODED_LOCATION,
                CallLog.Calls.PREFERRED_DISPLAY_NAME,
                CallLog.Calls.ASSERTED_DISPLAY_NAME,
                CallLog.Calls.PHONE_ACCOUNT_ID
        };
        try {
            return appCtx.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI, fullCols, null, null,
                    CallLog.Calls.DATE + " DESC LIMIT 350");
        } catch (Exception e) {
            String[] basicCols = {
                    CallLog.Calls._ID,
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.DATE,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DURATION,
                    CallLog.Calls.GEOCODED_LOCATION,
                    CallLog.Calls.PHONE_ACCOUNT_ID
            };
            return appCtx.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI, basicCols, null, null,
                    CallLog.Calls.DATE + " DESC LIMIT 350");
        }
    }

    private static boolean matchesNumber(String targetKey, String rawTarget, String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) {
            return rawTarget.isEmpty();
        }
        String candKey = LiveVoicemailApp.normalizeNumberKey(candidate);
        if (!targetKey.isEmpty() && !candKey.isEmpty()) {
            return targetKey.equals(candKey);
        }
        return rawTarget.equalsIgnoreCase(candidate.trim());
    }

    private void renderHeader() {
        boolean saved = !contactName.isEmpty();
        String formatted = DialerFormatters.formatPhoneDisplay(phoneNumber);
        String title = saved ? contactName : (!formatted.isEmpty() ? formatted : "Unknown");
        String initialSource = saved ? contactName : (!cnapName.isEmpty() ? cnapName : title);
        DialerFormatters.bindAvatarView(
                this, photoUri, initialsFor(initialSource),
                Color.parseColor("#3A3A40"), Color.WHITE, tvAvatar, ivAvatar);
        tvName.setText(title);

        if (saved) {
            String sub = !formatted.isEmpty()
                    ? (firstGeo.isEmpty() ? formatted : formatted + " · " + firstGeo)
                    : firstGeo;
            tvSub.setText(sub);
            tvSub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
        } else {
            tvSub.setText(firstGeo);
            tvSub.setVisibility(firstGeo.isEmpty() ? View.GONE : View.VISIBLE);
        }

        if (!cnapName.isEmpty() && !cnapName.equalsIgnoreCase(contactName)) {
            tvCnapPill.setText("Verified SIM: " + cnapName);
            tvCnapPill.setVisibility(View.VISIBLE);
            layoutCnapRow.setVisibility(View.VISIBLE);
            tvCnapValue.setText(cnapName);
        } else {
            tvCnapPill.setVisibility(View.GONE);
            layoutCnapRow.setVisibility(View.GONE);
        }

        renderContactNumbersList();

        boolean hasContactRecord = contactId > 0 && !lookupKey.isEmpty();
        ivActionContact.setImageResource(hasContactRecord ? R.drawable.ic_edit : R.drawable.ic_person_add);
        lblActionContact.setText(hasContactRecord ? "Edit" : "Save");
        btnRowContactAction.setText(hasContactRecord ? "Edit Contact" : "Add to Contacts");
        if (btnRowFavorite != null && divRowFavorite != null) {
            btnRowFavorite.setVisibility(hasContactRecord ? View.VISIBLE : View.GONE);
            divRowFavorite.setVisibility(hasContactRecord ? View.VISIBLE : View.GONE);
            btnRowFavorite.setText(contactStarred ? "★ Remove from Favorites" : "Add to Favorites");
            btnRowFavorite.setTextColor(contactStarred ? Color.parseColor("#FFD60A") : getColor(R.color.ios_blue));
        }
        if (btnRowGreeting != null) {
            boolean hasNum = !phoneNumber.isEmpty();
            btnRowGreeting.setVisibility(hasNum ? View.VISIBLE : View.GONE);
            btnRowGreeting.setText("Voicemail Greeting · "
                    + GreetingManager.getCallerGreetingLabel(this, phoneNumber) + " ›");
        }
        if (btnRowBlock != null && divRowBlock != null) {
            boolean hasNum = !phoneNumber.isEmpty();
            btnRowBlock.setVisibility(hasNum ? View.VISIBLE : View.GONE);
            divRowBlock.setVisibility(hasNum ? View.VISIBLE : View.GONE);
            boolean blocked = hasNum && BlockedCallHelper.isBlocked(this, phoneNumber);
            btnRowBlock.setText(blocked ? "Unblock Caller" : "Block Caller");
            btnRowBlock.setTextColor(getColor(blocked ? R.color.ios_green : R.color.ios_red));
        }
        if (divRowDeleteContact != null && btnRowDeleteContact != null) {
            divRowDeleteContact.setVisibility(hasContactRecord ? View.VISIBLE : View.GONE);
            btnRowDeleteContact.setVisibility(hasContactRecord ? View.VISIBLE : View.GONE);
        }
        btnRowDeleteAll.setVisibility(logs.isEmpty() ? View.GONE : View.VISIBLE);
        segRecordings.setText(recordings.isEmpty() ? "Recordings" : "Recordings (" + recordings.size() + ")");
        segVoicemails.setText(voicemails.isEmpty() ? "Voicemails" : "Voicemails (" + voicemails.size() + ")");
    }

    private void renderContactNumbersList() {
        layoutInfoNumbers.removeAllViews();
        if (phoneItems.isEmpty()) {
            TextView emptyNum = new TextView(this);
            emptyNum.setText(phoneNumber.isEmpty() ? "Hidden Number" : DialerFormatters.formatPhoneDisplay(phoneNumber));
            emptyNum.setTextColor(getColor(R.color.ios_blue));
            emptyNum.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            layoutInfoNumbers.addView(emptyNum);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        boolean multiple = phoneItems.size() > 1;
        for (int i = 0; i < phoneItems.size(); i++) {
            final ContactPhoneItem item = phoneItems.get(i);
            if (i > 0) {
                View div = new View(this);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, (int) Math.max(1f, density));
                dlp.setMargins(0, (int) (10 * density), 0, (int) (10 * density));
                div.setLayoutParams(dlp);
                div.setBackgroundColor(getColor(R.color.divider));
                layoutInfoNumbers.addView(div);
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView lbl = new TextView(this);
            lbl.setText((multiple && item.lastUsed) ? (item.label + " · Last Used") : item.label);
            lbl.setTextColor(getColor(item.lastUsed && multiple ? R.color.ios_green : R.color.text_secondary));
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            col.addView(lbl);

            TextView val = new TextView(this);
            val.setText(DialerFormatters.formatPhoneDisplay(item.number));
            val.setTextColor(getColor(R.color.ios_blue));
            val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            val.setOnClickListener(v -> placeCall(item.number));
            val.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showDetailsNumberContextMenu(item.label, item.number);
                return true;
            });
            col.addView(val);
            row.addView(col);

            if (multiple) {
                ImageView smsBtn = new ImageView(this);
                int sz = (int) (26 * density);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(sz, sz);
                slp.setMarginStart((int) (10 * density));
                smsBtn.setLayoutParams(slp);
                smsBtn.setPadding((int) (4 * density), (int) (4 * density), (int) (4 * density), (int) (4 * density));
                smsBtn.setImageResource(R.drawable.ic_message);
                smsBtn.setColorFilter(getColor(R.color.ios_blue));
                smsBtn.setOnClickListener(v -> openSms(item.number));
                row.addView(smsBtn);
            }
            layoutInfoNumbers.addView(row);
        }
    }

    private void renderHistoryList() {
        layoutHistoryRows.removeAllViews();
        int total = logs.size();
        int shownCount = (showAllHistory || total <= 10) ? total : 10;
        tvHistoryCount.setText(total == 1 ? "1 call"
                : (shownCount < total ? ("Recent " + shownCount + " of " + total) : total + " calls"));
        tvHistoryEmpty.setVisibility(total == 0 ? View.VISIBLE : View.GONE);
        if (total > 10) {
            btnHistoryShowAll.setVisibility(View.VISIBLE);
            btnHistoryShowAll.setText(showAllHistory ? "Show Recent 10" : ("Show All " + total + " Calls"));
        } else {
            btnHistoryShowAll.setVisibility(View.GONE);
        }

        LayoutInflater inf = LayoutInflater.from(this);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < shownCount; i++) {
            final LogItem item = logs.get(i);
            if (i > 0) {
                View div = new View(this);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, (int) Math.max(1f, density)));
                div.setBackgroundColor(getColor(R.color.divider));
                layoutHistoryRows.addView(div);
            }

            View row = inf.inflate(R.layout.item_caller_log, layoutHistoryRows, false);
            ImageView ivDir = row.findViewById(R.id.iv_log_dir);
            TextView tvType = row.findViewById(R.id.tv_log_type);
            TextView tvLogSub = row.findViewById(R.id.tv_log_sub);
            TextView tvTime = row.findViewById(R.id.tv_log_time);
            ImageView btnDel = row.findViewById(R.id.btn_log_delete);

            boolean missed = item.type == CallLog.Calls.MISSED_TYPE;
            boolean out = item.type == CallLog.Calls.OUTGOING_TYPE;
            boolean rej = item.type == CallLog.Calls.REJECTED_TYPE;

            if (item.isVoicemail) {
                ivDir.setImageResource(R.drawable.ic_tab_voicemail);
                ivDir.setColorFilter(getColor(R.color.ios_purple));
                tvType.setText("Voicemail");
                tvType.setTextColor(getColor(R.color.ios_purple));
                row.setOnClickListener(v -> {
                    activeDetailsTab = 2;
                    updateSegmentUi();
                });
            } else {
                ivDir.clearColorFilter();
                ivDir.setImageResource(missed ? R.drawable.ic_arrow_missed
                        : (out ? R.drawable.ic_arrow_out : R.drawable.ic_arrow_in));
                tvType.setText(missed ? "Missed Call"
                        : out ? "Outgoing Call"
                        : rej ? "Declined Call" : "Incoming Call");
                tvType.setTextColor(getColor(missed ? R.color.ios_red : R.color.text_primary));
                row.setOnClickListener(null);
            }

            StringBuilder sub = new StringBuilder();
            if (item.durationSec > 0 && !missed) {
                sub.append(formatVerboseDuration(item.durationSec));
            } else {
                sub.append(missed ? "Unanswered" : (rej ? "Declined" : "0s"));
            }
            if (!item.simLabel.isEmpty()) {
                sub.append(" · ").append(item.simLabel);
            }
            if (!item.geo.isEmpty()) {
                sub.append(" · ").append(item.geo);
            }
            tvLogSub.setText(sub.toString());
            tvTime.setText(formatHistoryTimestamp(item.dateMs));

            btnDel.setVisibility(editMode ? View.VISIBLE : View.GONE);
            btnDel.setOnClickListener(v -> deleteSingleLogAsync(item.id));
            row.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showLogLongPressMenu(item);
                return true;
            });
            layoutHistoryRows.addView(row);
        }
    }

    private void renderAudioLists() {
        renderAudioSection(layoutRecRows, tvRecEmpty, recordings);
        renderAudioSection(layoutVmRows, tvVmEmpty, voicemails);
    }

    private void renderAudioSection(LinearLayout rowsContainer, TextView emptyView,
                                    List<VoicemailStore.VoicemailEntry> list) {
        rowsContainer.removeAllViews();
        emptyView.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        rowsContainer.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);

        LayoutInflater inf = LayoutInflater.from(this);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < list.size(); i++) {
            final VoicemailStore.VoicemailEntry entry = list.get(i);
            if (i > 0) {
                View div = new View(this);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, (int) Math.max(1f, density)));
                div.setBackgroundColor(getColor(R.color.divider));
                rowsContainer.addView(div);
            }
            View card = inf.inflate(R.layout.item_voicemail, rowsContainer, false);
            bindVoicemailRow(card, entry);
            rowsContainer.addView(card);
        }
    }

    private void bindVoicemailRow(View card, VoicemailStore.VoicemailEntry entry) {
        View unreadDot = card.findViewById(R.id.view_vm_unread_dot);
        TextView caller = card.findViewById(R.id.tv_vm_caller);
        TextView snippet = card.findViewById(R.id.tv_vm_snippet);
        TextView date = card.findViewById(R.id.tv_vm_date);
        TextView dur = card.findViewById(R.id.tv_vm_dur);
        ImageView btnInfo = card.findViewById(R.id.btn_vm_info);
        ImageView btnQuickDel = card.findViewById(R.id.btn_vm_quick_delete);
        View expanded = card.findViewById(R.id.layout_vm_expanded);
        View btnPlay = card.findViewById(R.id.btn_vm_play);
        ImageView icPlay = card.findViewById(R.id.ic_vm_play);
        SeekBar seek = card.findViewById(R.id.seek_vm);
        TextView playPos = card.findViewById(R.id.tv_vm_play_pos);
        View btnSpeaker = card.findViewById(R.id.btn_vm_speaker);
        ImageView icSpeaker = card.findViewById(R.id.ic_vm_speaker);
        TextView transcript = card.findViewById(R.id.tv_vm_transcript);
        View btnShare = card.findViewById(R.id.btn_vm_share);
        View btnCallBack = card.findViewById(R.id.btn_vm_call_back);
        View btnDelete = card.findViewById(R.id.btn_vm_delete);

        unreadDot.setVisibility(entry.unread ? View.VISIBLE : View.INVISIBLE);
        caller.setText(formatHistoryTimestamp(entry.timestampMs));
        String emptyNote = entry.isCallRecording ? "Recorded Call" : "(No speech transcript)";
        snippet.setText(entry.transcript.isEmpty() ? emptyNote : entry.transcript);
        date.setText(entry.isCallRecording && !entry.callDirection.isEmpty() ? entry.callDirection : "");
        dur.setText(entry.formattedDuration());

        btnInfo.setVisibility(View.GONE);
        btnQuickDel.setVisibility(editMode ? View.VISIBLE : View.GONE);

        View.OnClickListener delAction = v -> {
            if (audioPlayer != null && audioPlayer.isPlaying(entry.id)) {
                stopAudioPlayback();
            }
            VoicemailStore.deleteEntry(entry);
            loadCallerDataAsync();
        };
        btnQuickDel.setOnClickListener(delAction);

        card.setOnClickListener(v -> {
            if (entry.id.equals(expandedVmId)) {
                expandedVmId = null;
            } else {
                expandedVmId = entry.id;
                if (entry.unread) {
                    LiveVoicemailApp.ioExecutor().execute(() -> {
                        VoicemailStore.markRead(entry);
                        loadCallerDataAsync();
                    });
                }
            }
            renderAudioLists();
        });

        boolean isExpanded = entry.id.equals(expandedVmId);
        expanded.setVisibility(isExpanded ? View.VISIBLE : View.GONE);
        if (isExpanded && !entry.id.equals(lastAnimatedExpandedVmId)) {
            lastAnimatedExpandedVmId = entry.id;
            UiMotion.animatePopReveal(expanded);
        }
        if (isExpanded) {
            boolean isPlaying = audioPlayer != null && audioPlayer.isPlaying(entry.id);
            boolean speakerOn = audioPlayer == null || audioPlayer.isSpeakerOn();
            icPlay.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
            btnSpeaker.setBackgroundResource(speakerOn ? R.drawable.bg_ios_pill_blue : R.drawable.bg_ios_glass_circle);
            icSpeaker.setAlpha(speakerOn ? 1f : 0.72f);

            int totalMs = isPlaying ? audioPlayer.getDurationMs(entry.durationSec)
                    : Math.max(1, entry.durationSec) * 1000;
            seek.setMax(totalMs);
            int curMs = isPlaying ? audioPlayer.getCurrentPositionMs() : 0;
            seek.setProgress(Math.min(curMs, totalMs));
            playPos.setText(UiMotion.formatDurationClock(
                    isPlaying ? audioPlayer.getPlayingPosSec() : entry.durationSec));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    if (fromUser && audioPlayer != null && audioPlayer.isPlaying(entry.id)) {
                        audioPlayer.seekTo(progress);
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) {}
            });
            String noTxt = entry.isCallRecording ? "Tap Play to listen to this call recording."
                    : "(No speech transcript captured)";
            transcript.setText(entry.transcript.isEmpty() ? noTxt : entry.transcript);
            btnPlay.setOnClickListener(v -> togglePlayback(entry));
            btnSpeaker.setOnClickListener(v -> {
                if (audioPlayer != null) {
                    boolean nowSpk = audioPlayer.toggleSpeaker();
                    Toast.makeText(this, nowSpk ? "Speaker audio" : "Earpiece audio", Toast.LENGTH_SHORT).show();
                }
            });
            if (btnShare != null) {
                UiMotion.attachIosPressSpring(btnShare, 0.94f, true);
                btnShare.setOnClickListener(v -> DialerFormatters.shareAudioEntry(this, entry));
            }
            btnCallBack.setOnClickListener(v -> placeCall(phoneNumber));
            btnDelete.setOnClickListener(delAction);
        }
    }

    private void togglePlayback(VoicemailStore.VoicemailEntry entry) {
        if (audioPlayer == null) {
            return;
        }
        try {
            audioPlayer.togglePlay(entry);
            renderAudioLists();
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

    private void placeCall(String target) {
        String num = (target == null || target.trim().isEmpty()) ? phoneNumber : target.trim();
        if (num.isEmpty()) {
            Toast.makeText(this, "No phone number", Toast.LENGTH_SHORT).show();
            return;
        }
        DialerFormatters.placeCall(this, num);
    }

    private void openSms(String target) {
        String num = (target == null || target.trim().isEmpty()) ? phoneNumber : target.trim();
        if (num.isEmpty()) {
            Toast.makeText(this, "No phone number", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + num)));
        } catch (Exception e) {
            Toast.makeText(this, "No messaging app found", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyNumber(String target) {
        String num = (target == null || target.trim().isEmpty()) ? phoneNumber : target.trim();
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null && !num.isEmpty()) {
            cm.setPrimaryClip(ClipData.newPlainText("phone", num));
            Toast.makeText(this, "Copied " + DialerFormatters.formatPhoneDisplay(num), Toast.LENGTH_SHORT).show();
        }
    }

    private void openOrAddContact() {
        try {
            if (contactId > 0 && !lookupKey.isEmpty()) {
                Uri uri = ContactsContract.Contacts.getLookupUri(contactId, lookupKey);
                try {
                    startActivity(new Intent(Intent.ACTION_EDIT, uri));
                } catch (Exception fallback) {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                }
                return;
            }
            Intent intent = new Intent(ContactsContract.Intents.Insert.ACTION);
            intent.setType(ContactsContract.RawContacts.CONTENT_TYPE);
            if (!phoneNumber.isEmpty()) {
                intent.putExtra(ContactsContract.Intents.Insert.PHONE, phoneNumber);
            }
            if (!cnapName.isEmpty()) {
                intent.putExtra(ContactsContract.Intents.Insert.NAME, cnapName);
            }
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Unable to open Contacts app", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareCaller() {
        StringBuilder sb = new StringBuilder();
        if (!contactName.isEmpty()) {
            sb.append(contactName).append('\n');
        } else if (!cnapName.isEmpty()) {
            sb.append(cnapName).append('\n');
        }
        if (!phoneNumber.isEmpty()) {
            sb.append(phoneNumber);
        }
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, sb.toString().trim());
        startActivity(Intent.createChooser(send, "Share Number"));
    }

    private void showDetailsNumberContextMenu(String label, String num) {
        String title = !contactName.isEmpty() ? contactName : DialerFormatters.formatPhoneDisplay(num);
        String sub = label + " · " + DialerFormatters.formatPhoneDisplay(num);
        List<IosContextMenu.Action> actions = new ArrayList<>();
        actions.add(new IosContextMenu.Action("Call " + DialerFormatters.formatPhoneDisplay(num),
                R.drawable.ic_call, false, () -> placeCall(num)));
        actions.add(new IosContextMenu.Action("Send Message",
                R.drawable.ic_message, false, () -> openSms(num)));
        actions.add(new IosContextMenu.Action("Copy Number",
                R.drawable.ic_copy, false, () -> copyNumber(num)));
        IosContextMenu.show(this, title, sub, initialsFor(title), photoUri,
                getColor(R.color.glass_fill), android.graphics.Color.WHITE, actions);
    }

    private void showLogLongPressMenu(LogItem item) {
        String typeLabel = item.isVoicemail ? "Voicemail"
                : item.type == CallLog.Calls.MISSED_TYPE ? "Missed Call"
                : item.type == CallLog.Calls.OUTGOING_TYPE ? "Outgoing Call"
                : item.type == CallLog.Calls.REJECTED_TYPE ? "Declined Call" : "Incoming Call";
        String title = !contactName.isEmpty() ? contactName : DialerFormatters.formatPhoneDisplay(phoneNumber);
        String sub = typeLabel + " · " + formatHistoryTimestamp(item.dateMs);
        List<IosContextMenu.Action> actions = new ArrayList<>();
        if (!phoneNumber.isEmpty()) {
            actions.add(new IosContextMenu.Action("Call " + DialerFormatters.formatPhoneDisplay(phoneNumber),
                    R.drawable.ic_call, false, () -> placeCall(phoneNumber)));
            actions.add(new IosContextMenu.Action("Copy Number",
                    R.drawable.ic_copy, false, () -> copyNumber(phoneNumber)));
        }
        actions.add(new IosContextMenu.Action("Delete This Call Log",
                R.drawable.ic_trash, true, () -> deleteSingleLogAsync(item.id)));
        IosContextMenu.show(this, title, sub, initialsFor(title), photoUri,
                getColor(R.color.glass_fill), android.graphics.Color.WHITE, actions);
    }

    private void deleteSingleLogAsync(long callLogId) {
        if (checkSelfPermission(Manifest.permission.WRITE_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant Call Log permission in Settings", Toast.LENGTH_SHORT).show();
            return;
        }
        final Context appCtx = getApplicationContext();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            try {
                appCtx.getContentResolver().delete(
                        CallLog.Calls.CONTENT_URI,
                        CallLog.Calls._ID + "=?",
                        new String[]{String.valueOf(callLogId)});
            } catch (Exception ignored) {
            }
            runOnUiThread(this::loadCallerDataAsync);
        });
    }

    private void triggerDeleteContact() {
        String label = !contactName.isEmpty() ? contactName
                : DialerFormatters.formatPhoneDisplay(phoneNumber);
        DialerFormatters.confirmAndDeleteContact(
                this,
                contactId,
                lookupKey,
                label,
                phoneNumber,
                () -> {
                    pendingDeleteAfterPerm = true;
                    requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, REQ_WRITE_CONTACTS);
                },
                () -> {
                    contactId = -1L;
                    lookupKey = "";
                    contactName = "";
                    photoUri = "";
                    contactStarred = false;
                    loadCallerDataAsync();
                });
    }

    private void triggerToggleFavorite() {
        final boolean targetStar = !contactStarred;
        String label = !contactName.isEmpty() ? contactName
                : DialerFormatters.formatPhoneDisplay(phoneNumber);
        DialerFormatters.setContactStarred(
                this,
                contactId,
                lookupKey,
                label,
                targetStar,
                () -> {
                    pendingFavoriteAfterPerm = true;
                    requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, REQ_WRITE_CONTACTS);
                },
                () -> {
                    contactStarred = targetStar;
                    renderHeader();
                });
    }

    private void showCallerGreetingPicker() {
        if (phoneNumber.isEmpty()) {
            return;
        }
        String currentId = GreetingManager.getCallerGreetingId(this, phoneNumber);
        GreetingManager.Preset[] presets = GreetingManager.PRESETS;
        String[] labels = new String[presets.length + 1];
        labels[0] = (currentId.isEmpty() ? "✓ " : "") + "Global Default (" + LiveVoicemailApp.getGreetingLabel(this) + ")";
        for (int i = 0; i < presets.length; i++) {
            boolean cur = presets[i].id.equals(currentId);
            labels[i + 1] = (cur ? "✓ " : "") + presets[i].title;
        }
        String callerTitle = !contactName.isEmpty() ? contactName : DialerFormatters.formatPhoneDisplay(phoneNumber);
        LiquidGlassDialog.showChoices(
                this,
                "Caller Greeting Rule",
                "Spoken greeting when " + callerTitle + " hits Live Voicemail",
                labels,
                idx -> {
                    String chosenId = idx == 0 ? GreetingManager.PROFILE_DEFAULT : presets[idx - 1].id;
                    GreetingManager.setCallerGreetingId(this, phoneNumber, chosenId);
                    renderHeader();
                    if (idx > 0) {
                        final Context appCtx = getApplicationContext();
                        final String pNum = phoneNumber;
                        LiveVoicemailApp.ioExecutor().execute(() ->
                                GreetingManager.getGreetingPcmPathForCaller(appCtx, pNum));
                    }
                    Toast.makeText(this,
                            idx == 0 ? "Using Global Default greeting"
                                    : ("Set greeting: " + presets[idx - 1].title),
                            Toast.LENGTH_SHORT).show();
                },
                "Cancel");
    }

    private void triggerToggleBlock() {
        if (phoneNumber.isEmpty()) {
            return;
        }
        final String display = !contactName.isEmpty()
                ? (contactName + " (" + DialerFormatters.formatPhoneDisplay(phoneNumber) + ")")
                : DialerFormatters.formatPhoneDisplay(phoneNumber);
        if (BlockedCallHelper.isBlocked(this, phoneNumber)) {
            BlockedCallHelper.unblockNumber(this, phoneNumber);
            renderHeader();
            Toast.makeText(this, "Unblocked " + DialerFormatters.formatPhoneDisplay(phoneNumber), Toast.LENGTH_SHORT).show();
            return;
        }
        LiquidGlassDialog.showConfirm(
                this,
                "Block Caller",
                "Block calls from " + display + "? Incoming calls from this number will be automatically rejected.",
                "Block",
                true,
                () -> {
                    BlockedCallHelper.blockNumber(this, phoneNumber);
                    renderHeader();
                    Toast.makeText(this, "Blocked " + DialerFormatters.formatPhoneDisplay(phoneNumber), Toast.LENGTH_SHORT).show();
                },
                "Cancel");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_WRITE_CONTACTS) {
            if (pendingDeleteAfterPerm) {
                pendingDeleteAfterPerm = false;
                if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                    triggerDeleteContact();
                } else {
                    Toast.makeText(this, "Grant Contacts permission to delete contacts", Toast.LENGTH_SHORT).show();
                }
            }
            if (pendingFavoriteAfterPerm) {
                pendingFavoriteAfterPerm = false;
                if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                    triggerToggleFavorite();
                } else {
                    Toast.makeText(this, "Grant Contacts permission to update Favorites", Toast.LENGTH_SHORT).show();
                }
            }
        }
    }

    private void confirmDeleteAllHistory() {
        if (logs.isEmpty()) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.WRITE_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant Call Log permission in Settings", Toast.LENGTH_SHORT).show();
            return;
        }
        LiquidGlassDialog.showConfirm(
                this,
                "Delete Call History",
                "Delete all " + logs.size() + " call log entries for this caller?",
                "Delete All",
                true,
                () -> {
                    final List<Long> ids = new ArrayList<>();
                    for (LogItem item : logs) {
                        ids.add(item.id);
                    }
                    final Context appCtx = getApplicationContext();
                    LiveVoicemailApp.ioExecutor().execute(() -> {
                        for (Long id : ids) {
                            try {
                                appCtx.getContentResolver().delete(
                                        CallLog.Calls.CONTENT_URI,
                                        CallLog.Calls._ID + "=?",
                                        new String[]{String.valueOf(id)});
                            } catch (Exception ignored) {
                            }
                        }
                        runOnUiThread(this::loadCallerDataAsync);
                    });
                },
                "Cancel");
    }

    private static String nonNullTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String initialsFor(String text) {
        if (text == null || text.trim().isEmpty()) {
            return "#";
        }
        char c = text.trim().charAt(0);
        return Character.isLetter(c) ? String.valueOf(Character.toUpperCase(c)) : "#";
    }

    private static String formatVerboseDuration(int sec) {
        if (sec < 60) {
            return sec + (sec == 1 ? " second" : " seconds");
        }
        int m = sec / 60;
        int s = sec % 60;
        if (s == 0) {
            return m + (m == 1 ? " minute" : " minutes");
        }
        return m + "m " + s + "s";
    }

    private String formatHistoryTimestamp(long tsMs) {
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(tsMs);
        String timeStr = DateFormat.getTimeFormat(this).format(new Date(tsMs));
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) {
            return "Today · " + timeStr;
        }
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) {
            return "Yesterday · " + timeStr;
        }
        String day = new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(tsMs));
        return day + " · " + timeStr;
    }
}
