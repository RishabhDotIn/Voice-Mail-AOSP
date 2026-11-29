package com.poco.livevoicemail;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import java.io.File;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class LiveVoicemailApp extends Application {
    public static final String PREFS_NAME = "live_voicemail_prefs";
    public static final String CNAP_PREFS_NAME = "live_voicemail_cnap_cache";
    public static final String KEY_RING_TIMEOUT_SEC = "ring_timeout_sec";
    public static final String KEY_MAX_RECORD_SEC = "max_record_sec";
    public static final String KEY_GREETING_PCM = "greeting_pcm_path";
    public static final String KEY_BANNER_WHEN_UNLOCKED = "banner_when_unlocked";
    public static final String KEY_PROXIMITY_SCREEN_OFF = "proximity_screen_off";
    public static final String KEY_AUTO_CALL_RECORD = "auto_call_record";
    public static final String KEY_DOUBLE_TAP_TO_CALL = "double_tap_to_call";
    public static final String KEY_SHOW_CONTACT_CALL_DETAILS = "show_contact_call_details";
    public static final String KEY_PENDING_RESTORE_DISCONNECT_VIBRATE = "pending_restore_disconnect_vibrate";
    public static final String KEY_TRANSCRIPT_LANG = "transcript_lang";
    public static final String KEY_GREETING_PROFILE_ID = "greeting_profile_id";
    public static final String KEY_GREETING_LABEL = "greeting_label";
    public static final String KEY_GREETING_CUSTOM_TEXT = "greeting_custom_text";
    public static final String KEY_GREETING_EXPIRES_MS = "greeting_expires_at_ms";
    public static final String LANG_HINGLISH = "hinglish";
    public static final String LANG_ENGLISH = "english";
    public static final String LANG_HINDI = "hindi";
    public static final String DEFAULT_GREETING_PCM = "/data/local/tmp/poco-pal-greeting.pcm";

    private static final AtomicInteger STARTED_ACTIVITIES = new AtomicInteger(0);
    private static final ExecutorService IO_EXECUTOR = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "dialer-io");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onCreate() {
        super.onCreate();
        VoicemailNotificationHelper.ensureChannels(this);
        CallSessionManager.getInstance().init(getApplicationContext());
        IO_EXECUTOR.execute(() -> {
            PrivilegedAudioBridge.ensureAllHelpersSynced(getApplicationContext());
            if (CallSessionManager.getInstance().getActiveCall() == null) {
                PrivilegedAudioBridge.restoreDisconnectVibrationIfPending(getApplicationContext());
            }
            GreetingManager.checkAndApplyExpiry(getApplicationContext());
            cleanStaleStorage(getApplicationContext());
        });
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
            @Override public void onActivityStarted(Activity activity) {
                STARTED_ACTIVITIES.incrementAndGet();
            }
            @Override public void onActivityResumed(Activity activity) {}
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {
                STARTED_ACTIVITIES.updateAndGet(c -> Math.max(0, c - 1));
            }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}
            @Override public void onActivityDestroyed(Activity activity) {}
        });
    }

    public static boolean isAnyUiVisible() {
        return STARTED_ACTIVITIES.get() > 0;
    }

    public static ExecutorService ioExecutor() {
        return IO_EXECUTOR;
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
    }

    public static int getRingTimeoutSec(Context context) {
        return prefs(context).getInt(KEY_RING_TIMEOUT_SEC, 0);
    }

    public static void setRingTimeoutSec(Context context, int seconds) {
        prefs(context).edit().putInt(KEY_RING_TIMEOUT_SEC, seconds).apply();
    }

    public static int getMaxRecordSec(Context context) {
        return prefs(context).getInt(KEY_MAX_RECORD_SEC, 180);
    }

    public static void setMaxRecordSec(Context context, int seconds) {
        prefs(context).edit().putInt(KEY_MAX_RECORD_SEC, seconds).apply();
    }

    public static String getTranscriptLang(Context context) {
        return prefs(context).getString(KEY_TRANSCRIPT_LANG, LANG_HINGLISH);
    }

    public static void setTranscriptLang(Context context, String lang) {
        prefs(context).edit().putString(KEY_TRANSCRIPT_LANG, lang).apply();
    }

    public static boolean isCallBannerWhenUnlocked(Context context) {
        return prefs(context).getBoolean(KEY_BANNER_WHEN_UNLOCKED, true);
    }

    public static void setCallBannerWhenUnlocked(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_BANNER_WHEN_UNLOCKED, enabled).apply();
    }

    public static String getGreetingPcmPath(Context context) {
        return prefs(context).getString(KEY_GREETING_PCM, DEFAULT_GREETING_PCM);
    }

    public static String getGreetingProfileId(Context context) {
        return prefs(context).getString(KEY_GREETING_PROFILE_ID, GreetingManager.PROFILE_DEFAULT);
    }

    public static String getGreetingLabel(Context context) {
        return prefs(context).getString(KEY_GREETING_LABEL, "Normal (Default)");
    }

    public static String getGreetingCustomText(Context context) {
        return prefs(context).getString(KEY_GREETING_CUSTOM_TEXT, "");
    }

    public static long getGreetingExpiresAtMs(Context context) {
        return prefs(context).getLong(KEY_GREETING_EXPIRES_MS, 0L);
    }

    public static void setGreetingProfileState(Context context, String profileId, String label,
                                               String customText, long expiresAtMs) {
        prefs(context).edit()
                .putString(KEY_GREETING_PROFILE_ID, profileId != null ? profileId : GreetingManager.PROFILE_DEFAULT)
                .putString(KEY_GREETING_LABEL, label != null ? label : "Normal (Default)")
                .putString(KEY_GREETING_CUSTOM_TEXT, customText != null ? customText : "")
                .putLong(KEY_GREETING_EXPIRES_MS, Math.max(0L, expiresAtMs))
                .apply();
    }

    public static void clearGreetingTimer(Context context) {
        prefs(context).edit().putLong(KEY_GREETING_EXPIRES_MS, 0L).apply();
    }

    public static boolean isGreetingExpired(Context context) {
        long expiresAt = getGreetingExpiresAtMs(context);
        return expiresAt > 0L && System.currentTimeMillis() >= expiresAt;
    }

    public static boolean isProximityScreenOffEnabled(Context context) {
        return prefs(context).getBoolean(KEY_PROXIMITY_SCREEN_OFF, true);
    }

    public static void setProximityScreenOffEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_PROXIMITY_SCREEN_OFF, enabled).apply();
    }

    public static boolean isAutoCallRecordEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_CALL_RECORD, true);
    }

    public static void setAutoCallRecordEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_CALL_RECORD, enabled).apply();
    }

    public static boolean isDoubleTapToCallEnabled(Context context) {
        return prefs(context).getBoolean(KEY_DOUBLE_TAP_TO_CALL, false);
    }

    public static void setDoubleTapToCallEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DOUBLE_TAP_TO_CALL, enabled).apply();
    }

    public static boolean isShowContactCallDetailsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_CONTACT_CALL_DETAILS, false);
    }

    public static void setShowContactCallDetailsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SHOW_CONTACT_CALL_DETAILS, enabled).apply();
    }

    public static boolean shouldHideDetailsForContact(Context context, String savedContactName) {
        return context != null
                && !isShowContactCallDetailsEnabled(context)
                && savedContactName != null
                && !savedContactName.trim().isEmpty();
    }

    public static int getPendingRestoreDisconnectVibrate(Context context) {
        return prefs(context).getInt(KEY_PENDING_RESTORE_DISCONNECT_VIBRATE, -1);
    }

    public static void setPendingRestoreDisconnectVibrate(Context context, int value) {
        // Commit synchronously so a prior setting isn't lost if the process is killed mid-voicemail.
        prefs(context).edit().putInt(KEY_PENDING_RESTORE_DISCONNECT_VIBRATE, value).commit();
    }

    public static void saveCnapName(Context context, String number, String cnapName) {
        if (context == null || cnapName == null) {
            return;
        }
        String trimmedName = cnapName.trim();
        if (trimmedName.isEmpty() || looksLikePhoneNumber(trimmedName)) {
            return;
        }
        String key = normalizeNumberKey(number);
        if (key.isEmpty()) {
            return;
        }
        context.getSharedPreferences(CNAP_PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(key, trimmedName)
                .apply();
    }

    public static String lookupCnapName(Context context, String number) {
        if (context == null) {
            return "";
        }
        String key = normalizeNumberKey(number);
        if (key.isEmpty()) {
            return "";
        }
        return context.getSharedPreferences(CNAP_PREFS_NAME, MODE_PRIVATE)
                .getString(key, "");
    }

    public static String normalizeNumberKey(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder digits = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            }
        }
        if (digits.length() > 10) {
            return digits.substring(digits.length() - 10);
        }
        return digits.toString();
    }

    private static boolean looksLikePhoneNumber(String s) {
        int digits = 0;
        int letters = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isDigit(c)) {
                digits++;
            } else if (Character.isLetter(c)) {
                letters++;
            }
        }
        return letters == 0 && digits >= 5;
    }

    public static int cleanStaleStorage(Context context) {
        if (context == null) {
            return 0;
        }
        int deleted = 0;
        long cutoffMs = System.currentTimeMillis() - 120_000L;

        File cacheDir = context.getCacheDir();
        if (cacheDir != null && cacheDir.isDirectory()) {
            File[] cached = cacheDir.listFiles();
            if (cached != null) {
                for (File f : cached) {
                    if (f.isFile()) {
                        String n = f.getName();
                        if ((n.endsWith(".pcm") || n.endsWith(".tmp") || n.endsWith(".wav"))
                                && f.lastModified() < cutoffMs && f.delete()) {
                            deleted++;
                        }
                    }
                }
            }
        }

        deleted += cleanAudioDir(new File(context.getFilesDir(), "voicemails"), "vm_", cutoffMs);
        deleted += cleanAudioDir(new File(context.getFilesDir(), "recordings"), "rec_", cutoffMs);
        return deleted;
    }

    private static int cleanAudioDir(File dir, String prefix, long cutoffMs) {
        int deleted = 0;
        if (!dir.isDirectory()) {
            return 0;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        Set<String> validIds = new HashSet<>();
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith(prefix) && n.endsWith(".json") && f.length() > 10) {
                String id = n.substring(0, n.length() - 5);
                File wav = new File(dir, id + ".wav");
                if (wav.exists() && wav.length() > 44) {
                    validIds.add(id);
                } else if (f.lastModified() < cutoffMs && f.delete()) {
                    deleted++;
                }
            }
        }
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith(prefix) && n.endsWith(".wav")) {
                String id = n.substring(0, n.length() - 4);
                if ((!validIds.contains(id) || f.length() <= 44)
                        && f.lastModified() < cutoffMs && f.delete()) {
                    deleted++;
                }
            }
        }
        return deleted;
    }

    public static String getStorageSummary(Context context) {
        if (context == null) {
            return "";
        }
        long vmBytes = dirBytes(new File(context.getFilesDir(), "voicemails"));
        long recBytes = dirBytes(new File(context.getFilesDir(), "recordings"));
        long cacheBytes = dirBytes(context.getCacheDir());
        return "Voicemails: " + formatBytes(vmBytes)
                + " · Recordings: " + formatBytes(recBytes)
                + " · Temp Cache: " + formatBytes(cacheBytes);
    }

    private static long dirBytes(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return 0L;
        }
        long total = 0L;
        File[] list = dir.listFiles();
        if (list == null) {
            return 0L;
        }
        for (File f : list) {
            total += f.isDirectory() ? dirBytes(f) : f.length();
        }
        return total;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return (bytes / 1024) + " KB";
        }
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    public static final class SpeedDialEntry {
        public final String digit;
        public final String number;
        public final String name;

        public SpeedDialEntry(String digit, String number, String name) {
            this.digit = digit;
            this.number = number;
            this.name = name;
        }
    }

    public static SpeedDialEntry getSpeedDial(Context context, String digit) {
        if (context == null || digit == null || digit.length() != 1) {
            return null;
        }
        SharedPreferences sp = prefs(context);
        String num = sp.getString("speed_dial_num_" + digit, "");
        if (num == null || num.trim().isEmpty()) {
            return null;
        }
        String name = sp.getString("speed_dial_name_" + digit, "");
        return new SpeedDialEntry(digit, num.trim(), name != null ? name.trim() : "");
    }

    public static void setSpeedDial(Context context, String digit, String number, String name) {
        if (context == null || digit == null || digit.length() != 1) {
            return;
        }
        prefs(context).edit()
                .putString("speed_dial_num_" + digit, number != null ? number.trim() : "")
                .putString("speed_dial_name_" + digit, name != null ? name.trim() : "")
                .apply();
    }

    public static void clearSpeedDial(Context context, String digit) {
        if (context == null || digit == null || digit.length() != 1) {
            return;
        }
        prefs(context).edit()
                .remove("speed_dial_num_" + digit)
                .remove("speed_dial_name_" + digit)
                .apply();
    }
}
