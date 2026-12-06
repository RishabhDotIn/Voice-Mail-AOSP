package com.poco.livevoicemail;

import android.Manifest;
import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

/**
 * Interactive Voicemail Greeting Studio: keeps the carrier-style Ava intro & outro intact while
 * letting users swap only the middle reason via presets, typed voice, or short mic recording,
 * plus optional auto-revert timer back to Normal (Default).
 */
public class GreetingStudioActivity extends Activity {
    private static final int REQ_RECORD_AUDIO = 401;

    private LinearLayout cardActive;
    private TextView tvActiveTitle;
    private TextView tvActiveSub;
    private LinearLayout layoutActiveQuickActions;
    private Button btnRemoveTimer;
    private Button btnSwitchDefault;
    private TextView tvScriptMiddle;
    private LinearLayout layoutPresetGrid;
    private EditText etCustomMiddle;
    private TextView tvCustomHint;
    private Button btnCustomTts;
    private Button btnCustomMic;
    private LinearLayout layoutTimerChips;
    private TextView tvTimerSelection;
    private Button btnPreviewGreeting;
    private Button btnActivateGreeting;

    private final List<PresetChip> presetChips = new ArrayList<>();
    private final List<TimerChip> timerChips = new ArrayList<>();

    private String selectedProfileId = GreetingManager.PROFILE_DEFAULT;
    private String selectedLabel = "Normal (Default)";
    private String selectedCustomText = "";
    private byte[] draftPcm;
    private long selectedExpiresAtMs = 0L;
    private String selectedTimerKey = "none";

    private volatile boolean previewPlaying = false;
    private volatile boolean recordingMiddle = false;
    private Thread micRecordThread;

    private static final class PresetChip {
        final String id;
        final LinearLayout view;
        final TextView titleView;
        final TextView subView;

        PresetChip(String id, LinearLayout view, TextView titleView, TextView subView) {
            this.id = id;
            this.view = view;
            this.titleView = titleView;
            this.subView = subView;
        }
    }

    private static final class TimerChip {
        final String key;
        final TextView view;

        TimerChip(String key, TextView view) {
            this.key = key;
            this.view = view;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_greeting_studio);
        applyRootInsets();
        bindViews();
        buildPresetGrid();
        buildTimerChips();
        wireActions();
        initInitialSelection();
    }

    @Override
    protected void onResume() {
        super.onResume();
        LiveVoicemailApp.ioExecutor().execute(() -> {
            boolean reverted = GreetingManager.checkAndApplyExpiry(getApplicationContext());
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    if (reverted) {
                        Toast.makeText(this, "Greeting timer expired · Reverted to Normal", Toast.LENGTH_SHORT).show();
                    }
                    refreshActiveCard();
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        recordingMiddle = false;
        GreetingManager.stopPreview();
        super.onDestroy();
    }

    private void applyRootInsets() {
        View root = findViewById(R.id.greeting_studio_root);
        if (root == null) {
            return;
        }
        final int pL = root.getPaddingLeft();
        final int pT = root.getPaddingTop();
        final int pR = root.getPaddingRight();
        final int pB = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(pL + bars.left, pT + bars.top, pR + bars.right, pB + bars.bottom);
            return insets;
        });
    }

    private void bindViews() {
        cardActive = findViewById(R.id.card_active_greeting);
        tvActiveTitle = findViewById(R.id.tv_active_greeting_title);
        tvActiveSub = findViewById(R.id.tv_active_greeting_sub);
        layoutActiveQuickActions = findViewById(R.id.layout_active_quick_actions);
        btnRemoveTimer = findViewById(R.id.btn_remove_timer);
        btnSwitchDefault = findViewById(R.id.btn_switch_default);
        tvScriptMiddle = findViewById(R.id.tv_script_middle);
        layoutPresetGrid = findViewById(R.id.layout_preset_grid);
        etCustomMiddle = findViewById(R.id.et_custom_middle);
        tvCustomHint = findViewById(R.id.tv_custom_hint);
        btnCustomTts = findViewById(R.id.btn_custom_tts);
        btnCustomMic = findViewById(R.id.btn_custom_mic);
        layoutTimerChips = findViewById(R.id.layout_timer_chips);
        tvTimerSelection = findViewById(R.id.tv_timer_selection);
        btnPreviewGreeting = findViewById(R.id.btn_preview_greeting);
        btnActivateGreeting = findViewById(R.id.btn_activate_greeting);
    }

    private void buildPresetGrid() {
        layoutPresetGrid.removeAllViews();
        presetChips.clear();
        List<GreetingManager.Preset> items = new ArrayList<>();
        items.add(new GreetingManager.Preset(
                GreetingManager.PROFILE_DEFAULT,
                "Normal (Default)",
                "is unavailable right now.",
                R.raw.default_greeting));
        for (GreetingManager.Preset p : GreetingManager.PRESETS) {
            items.add(p);
        }

        int margin = dp(4);
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                layoutPresetGrid.addView(row, rlp);
            }
            final GreetingManager.Preset item = items.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_ios_segmented);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(i % 2 == 0 ? 0 : margin, 0, i % 2 == 0 ? margin : 0, 0);

            TextView title = new TextView(this);
            title.setText(item.title);
            title.setTextColor(Color.WHITE);
            title.setTextSize(14f);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setSingleLine(true);

            TextView sub = new TextView(this);
            sub.setText(item.spokenPhrase);
            sub.setTextColor(Color.parseColor("#8E8E93"));
            sub.setTextSize(11f);
            sub.setSingleLine(true);
            sub.setPadding(0, dp(2), 0, 0);

            card.addView(title);
            card.addView(sub);
            UiMotion.attachIosPressSpring(card, 0.96f, true);
            card.setOnClickListener(v -> selectPreset(item));

            row.addView(card, clp);
            presetChips.add(new PresetChip(item.id, card, title, sub));
        }
    }

    private void buildTimerChips() {
        layoutTimerChips.removeAllViews();
        timerChips.clear();
        String[][] specs = new String[][]{
                {"none", "No Timer"},
                {"1h", "+1 hr"},
                {"2h", "+2 hrs"},
                {"4h", "+4 hrs"},
                {"custom", "Pick Time…"}
        };
        for (int i = 0; i < specs.length; i++) {
            final String key = specs[i][0];
            TextView tv = new TextView(this);
            tv.setText(specs[i][1]);
            tv.setTextSize(13f);
            tv.setTextColor(Color.WHITE);
            tv.setGravity(Gravity.CENTER);
            tv.setBackgroundResource(R.drawable.bg_ios_segmented);
            tv.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lp.setMarginStart(dp(8));
            }
            UiMotion.attachIosPressSpring(tv, 0.94f, true);
            tv.setOnClickListener(v -> onTimerChipClicked(key));
            layoutTimerChips.addView(tv, lp);
            timerChips.add(new TimerChip(key, tv));
        }
    }

    private void wireActions() {
        View backBtn = findViewById(R.id.btn_studio_back);
        UiMotion.attachIosPressSpring(backBtn, 0.90f, true);
        backBtn.setOnClickListener(v -> finish());
        UiMotion.attachIosPressSpring(btnRemoveTimer, 0.96f, true);
        UiMotion.attachIosPressSpring(btnSwitchDefault, 0.96f, true);
        UiMotion.attachIosPressSpring(btnCustomTts, 0.96f, true);
        UiMotion.attachIosPressSpring(btnCustomMic, 0.96f, true);
        UiMotion.attachIosPressSpring(btnPreviewGreeting, 0.96f, true);
        UiMotion.attachIosPressSpring(btnActivateGreeting, 0.96f, true);

        btnRemoveTimer.setOnClickListener(v -> {
            GreetingManager.removeTimer(this);
            selectedTimerKey = "none";
            selectedExpiresAtMs = 0L;
            updateTimerChipsUi();
            refreshActiveCard();
            Toast.makeText(this, "Timer removed · Custom greeting kept active", Toast.LENGTH_SHORT).show();
        });

        btnSwitchDefault.setOnClickListener(v -> {
            btnSwitchDefault.setEnabled(false);
            LiveVoicemailApp.ioExecutor().execute(() -> {
                boolean ok = GreetingManager.revertToDefault(getApplicationContext());
                runOnUiThread(() -> {
                    btnSwitchDefault.setEnabled(true);
                    if (ok) {
                        selectedTimerKey = "none";
                        selectedExpiresAtMs = 0L;
                        updateTimerChipsUi();
                        selectPresetById(GreetingManager.PROFILE_DEFAULT);
                        refreshActiveCard();
                        Toast.makeText(this, "Switched back to Normal (Default)", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Could not restore default (root required)", Toast.LENGTH_SHORT).show();
                    }
                });
            });
        });

        etCustomMiddle.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String txt = s != null ? s.toString().trim() : "";
                tvCustomHint.setText(txt.isEmpty()
                        ? "Type what happens after “The person you're trying to reach…”"
                        : "Spoken middle: “" + GreetingManager.normalizeSpokenMiddle(txt) + "”");
            }
        });

        btnCustomTts.setOnClickListener(v -> generateTypedCustomMiddle());
        btnCustomMic.setOnClickListener(v -> toggleRecordCustomMiddle());
        btnPreviewGreeting.setOnClickListener(v -> togglePreviewPlayback());
        btnActivateGreeting.setOnClickListener(v -> activateSelectedGreeting());
    }

    private void initInitialSelection() {
        String activeId = LiveVoicemailApp.getGreetingProfileId(this);
        String activeLabel = LiveVoicemailApp.getGreetingLabel(this);
        String activeCustom = LiveVoicemailApp.getGreetingCustomText(this);
        long activeExpires = LiveVoicemailApp.getGreetingExpiresAtMs(this);

        if (activeExpires > System.currentTimeMillis()) {
            selectedExpiresAtMs = activeExpires;
            selectedTimerKey = "custom";
        } else {
            selectedExpiresAtMs = 0L;
            selectedTimerKey = "none";
        }
        if (!activeCustom.isEmpty()) {
            etCustomMiddle.setText(activeCustom);
        }
        updateTimerChipsUi();
        refreshActiveCard();

        selectedProfileId = activeId;
        selectedLabel = activeLabel;
        selectedCustomText = activeCustom;
        updatePresetChipsUi();
        updateScriptMiddleForSelection();

        LiveVoicemailApp.ioExecutor().execute(() -> {
            byte[] currentPcm = GreetingManager.loadCurrentlyActivePcm(getApplicationContext());
            runOnUiThread(() -> draftPcm = currentPcm);
        });
    }

    private void refreshActiveCard() {
        String activeId = LiveVoicemailApp.getGreetingProfileId(this);
        String activeLabel = LiveVoicemailApp.getGreetingLabel(this);
        long expiresAt = LiveVoicemailApp.getGreetingExpiresAtMs(this);
        boolean isDefault = GreetingManager.PROFILE_DEFAULT.equals(activeId);

        tvActiveTitle.setText(activeLabel);
        if (isDefault) {
            tvActiveSub.setText("Fixed Ava voice · Default voicemail active");
            tvActiveSub.setTextColor(Color.parseColor("#8E8E93"));
        } else if (expiresAt > 0L) {
            String timeStr = formatTimeWithDay(expiresAt);
            tvActiveSub.setText("Switches back to Normal at " + timeStr);
            tvActiveSub.setTextColor(Color.parseColor("#FF9F0A"));
        } else {
            tvActiveSub.setText("Active indefinitely · No switch-back timer");
            tvActiveSub.setTextColor(Color.parseColor("#30D158"));
        }

        boolean showRemoveTimer = expiresAt > 0L;
        boolean showSwitchDefault = !isDefault;
        btnRemoveTimer.setVisibility(showRemoveTimer ? View.VISIBLE : View.GONE);
        btnSwitchDefault.setVisibility(showSwitchDefault ? View.VISIBLE : View.GONE);
        layoutActiveQuickActions.setVisibility((showRemoveTimer || showSwitchDefault) ? View.VISIBLE : View.GONE);
        UiMotion.animatePopReveal(cardActive);
    }

    private void selectPresetById(String id) {
        if (GreetingManager.PROFILE_DEFAULT.equals(id)) {
            selectPreset(new GreetingManager.Preset(
                    GreetingManager.PROFILE_DEFAULT, "Normal (Default)",
                    "is unavailable right now.", R.raw.default_greeting));
            return;
        }
        GreetingManager.Preset p = GreetingManager.findPreset(id);
        if (p != null) {
            selectPreset(p);
        }
    }

    private void selectPreset(GreetingManager.Preset preset) {
        GreetingManager.stopPreview();
        previewPlaying = false;
        btnPreviewGreeting.setText("Play Preview");

        selectedProfileId = preset.id;
        selectedLabel = preset.title;
        selectedCustomText = preset.spokenPhrase;
        updatePresetChipsUi();
        tvScriptMiddle.setText(preset.spokenPhrase);
        UiMotion.animatePopReveal(tvScriptMiddle);
        btnActivateGreeting.setText("Set " + preset.title);

        if (GreetingManager.PROFILE_DEFAULT.equals(preset.id)) {
            selectedTimerKey = "none";
            selectedExpiresAtMs = 0L;
            updateTimerChipsUi();
        }

        LiveVoicemailApp.ioExecutor().execute(() -> {
            byte[] pcm = GreetingManager.PROFILE_DEFAULT.equals(preset.id)
                    ? GreetingManager.buildDefaultPcm(getApplicationContext())
                    : GreetingManager.buildPresetPcm(getApplicationContext(), preset);
            runOnUiThread(() -> draftPcm = pcm);
        });
    }

    private void generateTypedCustomMiddle() {
        String raw = etCustomMiddle.getText() != null ? etCustomMiddle.getText().toString().trim() : "";
        if (raw.isEmpty()) {
            Toast.makeText(this, "Enter a short phrase first (e.g. at library)", Toast.LENGTH_SHORT).show();
            return;
        }
        GreetingManager.stopPreview();
        previewPlaying = false;
        btnPreviewGreeting.setText("Play Preview");

        final String phrase = GreetingManager.normalizeSpokenMiddle(raw);
        btnCustomTts.setEnabled(false);
        btnCustomTts.setText("Generating…");

        LiveVoicemailApp.ioExecutor().execute(() -> {
            byte[] pcm = GreetingManager.synthesizeCustomMiddlePcm(getApplicationContext(), raw);
            runOnUiThread(() -> {
                btnCustomTts.setEnabled(true);
                btnCustomTts.setText("Use Typed Voice");
                if (pcm == null) {
                    Toast.makeText(this, "Speech synthesis unavailable offline. Try Record Middle!", Toast.LENGTH_LONG).show();
                    return;
                }
                draftPcm = pcm;
                selectedProfileId = GreetingManager.PROFILE_CUSTOM_TTS;
                selectedLabel = "Custom (" + (raw.length() > 18 ? raw.substring(0, 18) + "…" : raw) + ")";
                selectedCustomText = phrase;
                updatePresetChipsUi();
                tvScriptMiddle.setText(phrase);
                UiMotion.animatePopReveal(tvScriptMiddle);
                btnActivateGreeting.setText("Set Custom Greeting");
                startPreviewPlayback(pcm);
            });
        });
    }

    private void toggleRecordCustomMiddle() {
        if (recordingMiddle) {
            recordingMiddle = false;
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        startMicMiddleCapture();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startMicMiddleCapture();
        }
    }

    private void startMicMiddleCapture() {
        GreetingManager.stopPreview();
        previewPlaying = false;
        btnPreviewGreeting.setText("Play Preview");

        recordingMiddle = true;
        btnCustomMic.setText("Recording… Tap Stop");
        btnCustomMic.setBackgroundResource(R.drawable.bg_ios_pill_red);
        btnCustomMic.setTextColor(Color.parseColor("#FF453A"));

        micRecordThread = new Thread(() -> {
            final int rate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord recorder = null;
            ByteArrayOutputStream pcmBytes = new ByteArrayOutputStream();
            try {
                recorder = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBuf * 2, 8192));
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                    throw new IllegalStateException("AudioRecord init failed");
                }
                recorder.startRecording();
                byte[] buf = new byte[2048];
                long deadline = System.currentTimeMillis() + 5500L;
                while (recordingMiddle && System.currentTimeMillis() < deadline) {
                    int n = recorder.read(buf, 0, buf.length);
                    if (n > 0) {
                        pcmBytes.write(buf, 0, n);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                recordingMiddle = false;
                if (recorder != null) {
                    try {
                        recorder.stop();
                        recorder.release();
                    } catch (Exception ignored) {
                    }
                }
            }

            byte[] recorded = pcmBytes.toByteArray();
            int nSamples = recorded.length / 2;
            short[] mono = new short[nSamples];
            for (int i = 0; i < nSamples; i++) {
                int lo = recorded[i * 2] & 0xFF;
                int hi = recorded[i * 2 + 1];
                mono[i] = (short) ((hi << 8) | lo);
            }
            byte[] stitched = GreetingManager.buildCustomFromMono(getApplicationContext(), mono, rate);

            runOnUiThread(() -> {
                btnCustomMic.setText("Record Middle (5s)");
                btnCustomMic.setBackgroundResource(R.drawable.bg_ios_pill_purple);
                btnCustomMic.setTextColor(Color.parseColor("#BF5AF2"));
                if (stitched == null) {
                    Toast.makeText(this, "Recording too short — speak your middle phrase clearly", Toast.LENGTH_SHORT).show();
                    return;
                }
                draftPcm = stitched;
                selectedProfileId = GreetingManager.PROFILE_CUSTOM_REC;
                selectedLabel = "Custom Voice Clip";
                selectedCustomText = "[Your recorded voice middle]";
                updatePresetChipsUi();
                tvScriptMiddle.setText("[Your recorded middle clip between Ava intro & outro]");
                UiMotion.animatePopReveal(tvScriptMiddle);
                btnActivateGreeting.setText("Set Voice Greeting");
                startPreviewPlayback(stitched);
            });
        }, "mid-mic-capture");
        micRecordThread.start();
    }

    private void onTimerChipClicked(String key) {
        if ("none".equals(key)) {
            selectedTimerKey = "none";
            selectedExpiresAtMs = 0L;
            updateTimerChipsUi();
            return;
        }
        if ("1h".equals(key) || "2h".equals(key) || "4h".equals(key)) {
            int hrs = "1h".equals(key) ? 1 : ("2h".equals(key) ? 2 : 4);
            selectedTimerKey = key;
            selectedExpiresAtMs = System.currentTimeMillis() + hrs * 3600_000L;
            updateTimerChipsUi();
            return;
        }
        Calendar now = Calendar.getInstance();
        int initHour = (now.get(Calendar.HOUR_OF_DAY) + 2) % 24;
        int initMin = now.get(Calendar.MINUTE);
        new TimePickerDialog(
                this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert,
                (view, hourOfDay, minute) -> {
                    Calendar target = Calendar.getInstance();
                    target.set(Calendar.HOUR_OF_DAY, hourOfDay);
                    target.set(Calendar.MINUTE, minute);
                    target.set(Calendar.SECOND, 0);
                    target.set(Calendar.MILLISECOND, 0);
                    if (target.getTimeInMillis() <= System.currentTimeMillis() + 60_000L) {
                        target.add(Calendar.DAY_OF_YEAR, 1);
                    }
                    selectedTimerKey = "custom";
                    selectedExpiresAtMs = target.getTimeInMillis();
                    updateTimerChipsUi();
                },
                initHour,
                initMin,
                false).show();
    }

    private void updatePresetChipsUi() {
        for (PresetChip chip : presetChips) {
            boolean active = chip.id.equals(selectedProfileId);
            chip.view.setBackgroundResource(
                    active ? R.drawable.bg_ios_segmented_active : R.drawable.bg_ios_segmented);
            chip.titleView.setTextColor(active ? Color.parseColor("#0A84FF") : Color.WHITE);
        }
    }

    private void updateTimerChipsUi() {
        for (TimerChip chip : timerChips) {
            boolean active = chip.key.equals(selectedTimerKey);
            chip.view.setBackgroundResource(
                    active ? R.drawable.bg_ios_segmented_active : R.drawable.bg_ios_segmented);
            chip.view.setTextColor(active ? Color.parseColor("#0A84FF") : Color.parseColor("#AEAEB2"));
        }
        if (selectedExpiresAtMs > 0L) {
            tvTimerSelection.setText("Auto-switches back to Normal at " + formatTimeWithDay(selectedExpiresAtMs));
            tvTimerSelection.setTextColor(Color.parseColor("#FF9F0A"));
        } else {
            tvTimerSelection.setText("No timer · Stays active until you switch back");
            tvTimerSelection.setTextColor(Color.parseColor("#8E8E93"));
        }
    }

    private void updateScriptMiddleForSelection() {
        if (GreetingManager.PROFILE_DEFAULT.equals(selectedProfileId)) {
            tvScriptMiddle.setText("is unavailable right now.");
            btnActivateGreeting.setText("Set Normal (Default)");
            return;
        }
        GreetingManager.Preset p = GreetingManager.findPreset(selectedProfileId);
        if (p != null) {
            tvScriptMiddle.setText(p.spokenPhrase);
            btnActivateGreeting.setText("Set " + p.title);
        } else {
            tvScriptMiddle.setText(selectedCustomText.isEmpty()
                    ? "Custom greeting middle active"
                    : selectedCustomText);
            btnActivateGreeting.setText("Set Custom Greeting");
        }
    }

    private void togglePreviewPlayback() {
        if (previewPlaying) {
            GreetingManager.stopPreview();
            previewPlaying = false;
            btnPreviewGreeting.setText("Play Preview");
            return;
        }
        if (draftPcm == null) {
            Toast.makeText(this, "Preparing greeting audio…", Toast.LENGTH_SHORT).show();
            return;
        }
        startPreviewPlayback(draftPcm);
    }

    private void startPreviewPlayback(byte[] pcm) {
        previewPlaying = true;
        btnPreviewGreeting.setText("Stop Preview");
        GreetingManager.playPreview(pcm, () -> runOnUiThread(() -> {
            previewPlaying = false;
            if (!isFinishing() && !isDestroyed()) {
                btnPreviewGreeting.setText("Play Preview");
            }
        }));
    }

    private void activateSelectedGreeting() {
        if (GreetingManager.PROFILE_DEFAULT.equals(selectedProfileId)) {
            btnActivateGreeting.setEnabled(false);
            LiveVoicemailApp.ioExecutor().execute(() -> {
                boolean ok = GreetingManager.revertToDefault(getApplicationContext());
                runOnUiThread(() -> {
                    btnActivateGreeting.setEnabled(true);
                    refreshActiveCard();
                    Toast.makeText(this,
                            ok ? "Normal (Default) greeting active" : "Root install failed",
                            Toast.LENGTH_SHORT).show();
                });
            });
            return;
        }
        if (draftPcm == null) {
            Toast.makeText(this, "Audio not ready yet, tap again in a second", Toast.LENGTH_SHORT).show();
            return;
        }
        final byte[] pcmToInstall = draftPcm;
        final String pid = selectedProfileId;
        final String label = selectedLabel;
        final String custom = selectedCustomText;
        final long expiresAt = selectedExpiresAtMs;

        btnActivateGreeting.setEnabled(false);
        LiveVoicemailApp.ioExecutor().execute(() -> {
            boolean ok = GreetingManager.installAndActivate(
                    getApplicationContext(), pcmToInstall, pid, label, custom, expiresAt);
            runOnUiThread(() -> {
                btnActivateGreeting.setEnabled(true);
                refreshActiveCard();
                if (ok) {
                    Toast.makeText(this, "Greeting updated: " + label, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Failed to update greeting (grant root access)", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private String formatTimeWithDay(long targetMs) {
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(targetMs);
        Calendar now = Calendar.getInstance();
        String timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(targetMs));
        if (target.get(Calendar.DAY_OF_YEAR) != now.get(Calendar.DAY_OF_YEAR)
                || target.get(Calendar.YEAR) != now.get(Calendar.YEAR)) {
            return timeStr + " (Tomorrow)";
        }
        return timeStr + " (Today)";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
