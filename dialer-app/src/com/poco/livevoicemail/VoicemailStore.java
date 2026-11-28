package com.poco.livevoicemail;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Environment;
import android.provider.ContactsContract;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import android.content.SharedPreferences;
import org.json.JSONObject;

public final class VoicemailStore {
    public static final class VoicemailEntry {
        public final String id;
        public final String number;
        public final String callerName;
        public final long timestampMs;
        public final int durationSec;
        public final String transcript;
        public final boolean unread;
        public final boolean isCallRecording;
        public final String callDirection;
        public final File wavFile;
        public final File metaFile;

        public VoicemailEntry(String id, String number, String callerName, long timestampMs,
                              int durationSec, String transcript, boolean unread,
                              File wavFile, File metaFile) {
            this(id, number, callerName, timestampMs, durationSec, transcript,
                    unread, false, "", wavFile, metaFile);
        }

        public VoicemailEntry(String id, String number, String callerName, long timestampMs,
                              int durationSec, String transcript, boolean unread,
                              boolean isCallRecording, String callDirection,
                              File wavFile, File metaFile) {
            this.id = id;
            this.number = number;
            this.callerName = callerName;
            this.timestampMs = timestampMs;
            this.durationSec = durationSec;
            this.transcript = transcript;
            this.unread = unread;
            this.isCallRecording = isCallRecording;
            this.callDirection = callDirection != null ? callDirection : "";
            this.wavFile = wavFile;
            this.metaFile = metaFile;
        }

        public String formattedTime() {
            return UiMotion.formatIosRelativeTime(timestampMs);
        }

        public String formattedDuration() {
            return UiMotion.formatDurationClock(durationSec);
        }
    }

    private VoicemailStore() {}

    public static File getVoicemailDir(Context context) {
        File dir = new File(context.getFilesDir(), "voicemails");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static File getRecordingsDir(Context context) {
        File dir = new File(context.getFilesDir(), "recordings");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static File createPendingWavFile(Context context, String sessionId) {
        return new File(getVoicemailDir(context), "vm_" + sessionId + ".wav");
    }

    public static File createPendingRecordingWavFile(Context context, String sessionId) {
        return new File(getRecordingsDir(context), "rec_" + sessionId + ".wav");
    }

    public static int measureWavDurationSec(File wavFile) {
        if (wavFile == null || !wavFile.exists()) {
            return 0;
        }
        long len = wavFile.length();
        if (len <= 44L) {
            return 0;
        }
        int byteRate = 32000; // fallback for 16kHz 16-bit mono PCM
        byte[] hdr = new byte[44];
        try (FileInputStream in = new FileInputStream(wavFile)) {
            int read = in.read(hdr);
            if (read >= 32 && hdr[0] == 'R' && hdr[1] == 'I' && hdr[2] == 'F' && hdr[3] == 'F') {
                int parsedRate = (hdr[28] & 0xFF)
                        | ((hdr[29] & 0xFF) << 8)
                        | ((hdr[30] & 0xFF) << 16)
                        | ((hdr[31] & 0xFF) << 24);
                if (parsedRate >= 8000 && parsedRate <= 384000) {
                    byteRate = parsedRate;
                }
            }
        } catch (Exception ignored) {
        }
        long pcmBytes = len - 44L;
        return Math.max(1, (int) Math.round((double) pcmBytes / byteRate));
    }

    public static void saveMetadata(Context context, String sessionId, String number,
                                    String callerName, long timestampMs, int durationSec,
                                    String transcript, File wavFile) {
        saveEntryMetadata(
                new File(getVoicemailDir(context), "vm_" + sessionId + ".json"),
                sessionId, number, callerName, timestampMs, durationSec,
                transcript, true, false, "", wavFile);
    }

    public static void saveRecordingMetadata(Context context, String sessionId, String number,
                                             String callerName, long timestampMs, int durationSec,
                                             String direction, File wavFile) {
        String dirText = (direction == null || direction.isEmpty()) ? "Phone Call" : direction;
        saveEntryMetadata(
                new File(getRecordingsDir(context), "rec_" + sessionId + ".json"),
                sessionId, number, callerName, timestampMs, durationSec,
                dirText + " · Call Recording", false, true, dirText, wavFile);
    }

    private static void saveEntryMetadata(File metaFile, String sessionId, String number,
                                          String callerName, long timestampMs, int durationSec,
                                          String transcript, boolean unread, boolean isRecording,
                                          String direction, File wavFile) {
        int effectiveDuration = durationSec > 0 ? durationSec : measureWavDurationSec(wavFile);
        try {
            JSONObject json = new JSONObject();
            json.put("id", sessionId);
            json.put("number", number != null ? number : "Unknown");
            json.put("callerName", callerName != null ? callerName : "");
            json.put("timestampMs", timestampMs);
            json.put("durationSec", effectiveDuration);
            json.put("transcript", transcript != null ? transcript : "");
            json.put("unread", unread);
            json.put("isRecording", isRecording);
            json.put("direction", direction != null ? direction : "");
            json.put("wavPath", wavFile != null ? wavFile.getAbsolutePath() : "");
            try (FileOutputStream out = new FileOutputStream(metaFile)) {
                out.write(json.toString(2).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static void markRead(VoicemailEntry entry) {
        if (entry == null || !entry.unread || entry.metaFile == null || !entry.metaFile.exists()) {
            return;
        }
        try {
            JSONObject json = new JSONObject(readUtf8(entry.metaFile));
            json.put("unread", false);
            try (FileOutputStream out = new FileOutputStream(entry.metaFile)) {
                out.write(json.toString(2).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private static final String PREFS_BCR_DUR_CACHE = "bcr_duration_cache";
    private static final Map<String, Integer> MEDIA_DURATION_CACHE = new ConcurrentHashMap<>();
    private static volatile List<VoicemailEntry> cachedVoicemails = Collections.emptyList();
    private static volatile List<VoicemailEntry> cachedRecordings = Collections.emptyList();

    public static List<VoicemailEntry> getCachedVoicemails() {
        return new ArrayList<>(cachedVoicemails);
    }

    public static List<VoicemailEntry> getCachedRecordings() {
        return new ArrayList<>(cachedRecordings);
    }

    public static List<VoicemailEntry> listAll(Context context) {
        List<VoicemailEntry> res = listInDir(getVoicemailDir(context), "vm_", false);
        cachedVoicemails = Collections.unmodifiableList(new ArrayList<>(res));
        return res;
    }

    public static List<VoicemailEntry> listRecordings(Context context) {
        List<VoicemailEntry> list = listInDir(getRecordingsDir(context), "rec_", true);
        if (context != null) {
            appendBcrRecordings(context, list);
        }
        list.sort((a, b) -> Long.compare(b.timestampMs, a.timestampMs));
        cachedRecordings = Collections.unmodifiableList(new ArrayList<>(list));
        return list;
    }

    private static Map<String, String> buildContactSuffixMap(Context context) {
        Map<String, String> map = new HashMap<>();
        if (context == null || context.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return map;
        }
        try (Cursor c = context.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                },
                null, null, null)) {
            while (c != null && c.moveToNext()) {
                String num = c.getString(0);
                String name = c.getString(1);
                if (num != null && name != null && !name.trim().isEmpty()) {
                    String key = LiveVoicemailApp.normalizeNumberKey(num);
                    if (!key.isEmpty() && !map.containsKey(key)) {
                        map.put(key, name.trim());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    private static void appendBcrRecordings(Context context, List<VoicemailEntry> out) {
        if (context.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        File bcrDir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_RECORDINGS), "Call recordings");
        if (!bcrDir.isDirectory()) {
            return;
        }
        File[] files = bcrDir.listFiles();
        if (files == null || files.length == 0) {
            return;
        }
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        SimpleDateFormat bcrFmt = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        Map<String, String> contactMap = buildContactSuffixMap(context);
        SharedPreferences durPrefs = context.getSharedPreferences(PREFS_BCR_DUR_CACHE, Context.MODE_PRIVATE);
        SharedPreferences.Editor durEditor = durPrefs.edit();
        boolean cacheDirty = false;
        int count = 0;
        for (File f : files) {
            if (count >= 120) {
                break;
            }
            if (!f.isFile() || f.length() <= 1024L) {
                continue;
            }
            String fname = f.getName();
            if (fname.startsWith(".")) {
                continue;
            }
            String low = fname.toLowerCase(Locale.ROOT);
            if (!(low.endsWith(".m4a") || low.endsWith(".ogg") || low.endsWith(".opus")
                    || low.endsWith(".wav") || low.endsWith(".mp3") || low.endsWith(".flac"))) {
                continue;
            }
            long ts = f.lastModified();
            String num = "";
            if (fname.startsWith("CallRecord_")) {
                int dot = fname.lastIndexOf('.');
                String stem = dot > 0 ? fname.substring(0, dot) : fname;
                String[] parts = stem.split("_", 3);
                if (parts.length >= 2) {
                    try {
                        Date parsed = bcrFmt.parse(parts[1]);
                        if (parsed != null) {
                            ts = parsed.getTime();
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (parts.length >= 3) {
                    num = parts[2].trim();
                }
            }
            String cName = "";
            if (!num.isEmpty()) {
                String nKey = LiveVoicemailApp.normalizeNumberKey(num);
                if (!nKey.isEmpty()) {
                    cName = contactMap.getOrDefault(nKey, "");
                }
                if (cName.isEmpty()) {
                    cName = LiveVoicemailApp.lookupCnapName(context, num);
                }
            }
            String cacheKey = fname + "|" + f.length() + "|" + f.lastModified();
            int durSec = MEDIA_DURATION_CACHE.containsKey(cacheKey)
                    ? MEDIA_DURATION_CACHE.get(cacheKey)
                    : durPrefs.getInt(cacheKey, -1);
            if (durSec < 0) {
                durSec = measureAnyAudioDurationSec(f);
                durEditor.putInt(cacheKey, durSec);
                cacheDirty = true;
            } else {
                MEDIA_DURATION_CACHE.put(cacheKey, durSec);
            }
            out.add(new VoicemailEntry(
                    "bcr_" + fname,
                    num.isEmpty() ? "Unknown" : num,
                    cName,
                    ts,
                    durSec,
                    "Recorded via BCR",
                    false,
                    true,
                    "BCR",
                    f,
                    null
            ));
            count++;
        }
        if (cacheDirty) {
            durEditor.apply();
        }
    }

    public static int measureAnyAudioDurationSec(File file) {
        if (file == null || !file.exists() || file.length() <= 44L) {
            return 0;
        }
        String key = file.getAbsolutePath() + "|" + file.length();
        Integer cached = MEDIA_DURATION_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".wav")) {
            int wavSec = measureWavDurationSec(file);
            MEDIA_DURATION_CACHE.put(key, wavSec);
            return wavSec;
        }
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(file.getAbsolutePath());
            String durStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (durStr != null) {
                long ms = Long.parseLong(durStr);
                int sec = Math.max(1, (int) Math.round(ms / 1000.0));
                MEDIA_DURATION_CACHE.put(key, sec);
                return sec;
            }
        } catch (Exception ignored) {
        } finally {
            try {
                mmr.release();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    private static List<VoicemailEntry> listInDir(File dir, String prefix, boolean defaultRecording) {
        List<VoicemailEntry> results = new ArrayList<>();
        File[] files = dir.listFiles((d, name) -> name.startsWith(prefix) && name.endsWith(".json"));
        if (files == null) {
            return results;
        }
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        for (File meta : files) {
            try {
                String raw = readUtf8(meta);
                JSONObject json = new JSONObject(raw);
                String wavPath = json.optString("wavPath", "");
                File wav = wavPath.isEmpty() ? null : new File(wavPath);
                int durSec = json.optInt("durationSec", 0);
                if (durSec <= 0 && wav != null && wav.exists()) {
                    durSec = measureWavDurationSec(wav);
                }
                boolean isRec = json.optBoolean("isRecording", defaultRecording);
                String direction = json.optString("direction", "");
                results.add(new VoicemailEntry(
                        json.optString("id", meta.getName()),
                        json.optString("number", "Unknown"),
                        json.optString("callerName", ""),
                        json.optLong("timestampMs", meta.lastModified()),
                        durSec,
                        json.optString("transcript", ""),
                        !isRec && json.optBoolean("unread", true),
                        isRec,
                        direction,
                        wav,
                        meta
                ));
            } catch (Exception ignored) {
            }
        }
        return results;
    }

    public static int countUnread(List<VoicemailEntry> entries) {
        int count = 0;
        if (entries == null) {
            return 0;
        }
        for (VoicemailEntry e : entries) {
            if (e.unread) {
                count++;
            }
        }
        return count;
    }

    public static void deleteEntry(VoicemailEntry entry) {
        if (entry == null) {
            return;
        }
        if (entry.wavFile != null && entry.wavFile.exists()) {
            boolean deleted = entry.wavFile.delete();
            if (!deleted && entry.metaFile == null) {
                try {
                    String q = "'" + entry.wavFile.getAbsolutePath().replace("'", "'\\''") + "'";
                    new ProcessBuilder("su", "-c", "rm -f " + q).start().waitFor();
                } catch (Exception ignored) {
                }
            }
        }
        if (entry.metaFile != null && entry.metaFile.exists()) {
            entry.metaFile.delete();
        }
        evictFromList(cachedVoicemails, entry.id, true);
        evictFromList(cachedRecordings, entry.id, false);
    }

    private static void evictFromList(List<VoicemailEntry> current, String id, boolean vm) {
        if (current == null || current.isEmpty() || id == null) {
            return;
        }
        List<VoicemailEntry> next = new ArrayList<>(current.size());
        for (VoicemailEntry e : current) {
            if (!id.equals(e.id)) {
                next.add(e);
            }
        }
        if (vm) {
            cachedVoicemails = Collections.unmodifiableList(next);
        } else {
            cachedRecordings = Collections.unmodifiableList(next);
        }
    }

    public static String lookupContactName(Context context, String number) {
        if (number == null || number.trim().isEmpty()) {
            return "";
        }
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return "";
        }
        Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                return name != null ? name : "";
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
