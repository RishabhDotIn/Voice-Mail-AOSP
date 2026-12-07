package com.poco.livevoicemail;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.provider.BlockedNumberContract;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Manages blocked phone numbers using Android's system {@link BlockedNumberContract} when
 * default dialer privileges apply, mirrored into fast local storage for instant screening
 * and fallback blocking across ROM configurations.
 */
public final class BlockedCallHelper {
    public static final class BlockedEntry {
        public final String numberKey;
        public final String displayNumber;
        public final long addedMs;
        public final boolean systemBlocked;

        BlockedEntry(String numberKey, String displayNumber, long addedMs, boolean systemBlocked) {
            this.numberKey = numberKey;
            this.displayNumber = displayNumber;
            this.addedMs = addedMs;
            this.systemBlocked = systemBlocked;
        }
    }

    private static final String PREFS_BLOCKED = "live_voicemail_blocked_numbers";
    private static final String KEY_BLOCKED_JSON = "blocked_json";
    private static final Object LOCK = new Object();
    private static volatile Map<String, BlockedEntry> cachedLocal;

    private BlockedCallHelper() {}

    public static boolean canUseSystemBlockList(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return BlockedNumberContract.canCurrentUserBlockNumbers(context);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLocalBlockedFast(Context context, String rawNumber) {
        if (context == null || rawNumber == null || rawNumber.trim().isEmpty()) {
            return false;
        }
        String key = LiveVoicemailApp.normalizeNumberKey(rawNumber);
        if (key.isEmpty()) {
            key = rawNumber.trim();
        }
        synchronized (LOCK) {
            return ensureLoadedLocked(context).containsKey(key);
        }
    }

    public static boolean isBlocked(Context context, String rawNumber) {
        if (context == null || rawNumber == null || rawNumber.trim().isEmpty()) {
            return false;
        }
        if (isLocalBlockedFast(context, rawNumber)) {
            return true;
        }
        if (canUseSystemBlockList(context)) {
            try {
                return BlockedNumberContract.isBlocked(context, rawNumber.trim());
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static boolean blockNumber(Context context, String rawNumber) {
        if (context == null || rawNumber == null || rawNumber.trim().isEmpty()) {
            return false;
        }
        String trimmed = rawNumber.trim();
        String key = LiveVoicemailApp.normalizeNumberKey(trimmed);
        if (key.isEmpty()) {
            key = trimmed;
        }
        synchronized (LOCK) {
            Map<String, BlockedEntry> map = new LinkedHashMap<>(ensureLoadedLocked(context));
            map.put(key, new BlockedEntry(key, trimmed, System.currentTimeMillis(), false));
            saveLocalLocked(context, map);
        }
        if (canUseSystemBlockList(context)) {
            try {
                if (!BlockedNumberContract.isBlocked(context, trimmed)) {
                    ContentValues cv = new ContentValues();
                    cv.put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, trimmed);
                    context.getContentResolver().insert(
                            BlockedNumberContract.BlockedNumbers.CONTENT_URI, cv);
                }
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    public static boolean unblockNumber(Context context, String rawNumber) {
        if (context == null || rawNumber == null || rawNumber.trim().isEmpty()) {
            return false;
        }
        String trimmed = rawNumber.trim();
        String key = LiveVoicemailApp.normalizeNumberKey(trimmed);
        if (key.isEmpty()) {
            key = trimmed;
        }
        synchronized (LOCK) {
            Map<String, BlockedEntry> map = new LinkedHashMap<>(ensureLoadedLocked(context));
            map.remove(key);
            map.remove(trimmed);
            saveLocalLocked(context, map);
        }
        if (canUseSystemBlockList(context)) {
            try {
                BlockedNumberContract.unblock(context, trimmed);
                if (!key.equals(trimmed)) {
                    BlockedNumberContract.unblock(context, key);
                }
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    public static List<BlockedEntry> listBlocked(Context context) {
        if (context == null) {
            return Collections.emptyList();
        }
        Map<String, BlockedEntry> merged = new LinkedHashMap<>();
        synchronized (LOCK) {
            merged.putAll(ensureLoadedLocked(context));
        }
        if (canUseSystemBlockList(context)) {
            try (Cursor c = context.getContentResolver().query(
                    BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                    new String[]{BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER},
                    null, null, null)) {
                while (c != null && c.moveToNext()) {
                    String num = c.getString(0);
                    if (num == null || num.trim().isEmpty()) {
                        continue;
                    }
                    String trimmed = num.trim();
                    String key = LiveVoicemailApp.normalizeNumberKey(trimmed);
                    if (key.isEmpty()) {
                        key = trimmed;
                    }
                    if (!merged.containsKey(key)) {
                        merged.put(key, new BlockedEntry(key, trimmed, 0L, true));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        List<BlockedEntry> out = new ArrayList<>(merged.values());
        out.sort((a, b) -> Long.compare(b.addedMs, a.addedMs));
        return out;
    }

    private static Map<String, BlockedEntry> ensureLoadedLocked(Context context) {
        if (cachedLocal != null) {
            return cachedLocal;
        }
        Map<String, BlockedEntry> loaded = new LinkedHashMap<>();
        SharedPreferences sp = context.getSharedPreferences(PREFS_BLOCKED, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_BLOCKED_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String k = o.optString("k", "").trim();
                String n = o.optString("n", k).trim();
                if (!k.isEmpty()) {
                    loaded.put(k, new BlockedEntry(k, n, o.optLong("t", 0L), false));
                }
            }
        } catch (Exception ignored) {
        }
        cachedLocal = Collections.unmodifiableMap(loaded);
        return cachedLocal;
    }

    private static void saveLocalLocked(Context context, Map<String, BlockedEntry> map) {
        cachedLocal = Collections.unmodifiableMap(new LinkedHashMap<>(map));
        JSONArray arr = new JSONArray();
        for (BlockedEntry e : map.values()) {
            try {
                JSONObject o = new JSONObject();
                o.put("k", e.numberKey);
                o.put("n", e.displayNumber);
                o.put("t", e.addedMs);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        context.getSharedPreferences(PREFS_BLOCKED, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BLOCKED_JSON, arr.toString())
                .apply();
    }
}
