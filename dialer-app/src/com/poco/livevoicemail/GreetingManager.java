package com.poco.livevoicemail;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages seamless voicemail greeting presets, custom middle speech synthesis/recording,
 * 48kHz stereo PCM splicing between fixed head and tail anchors, preview playback, and expiry.
 */
public final class GreetingManager {
    public static final String PROFILE_DEFAULT = "default";
    public static final String PROFILE_CUSTOM_TTS = "custom_tts";
    public static final String PROFILE_CUSTOM_REC = "custom_rec";

    private static final int OUT_SAMPLE_RATE = 48000;
    private static final int BYTES_PER_MS_STEREO = 192; // 48000 Hz * 2 ch * 2 bytes / 1000
    private static final double TARGET_ACTIVE_RMS = 4715.0;

    public static final class Preset {
        public final String id;
        public final String title;
        public final String spokenPhrase;
        public final int midRawResId;

        public Preset(String id, String title, String spokenPhrase, int midRawResId) {
            this.id = id;
            this.title = title;
            this.spokenPhrase = spokenPhrase;
            this.midRawResId = midRawResId;
        }
    }

    public static final Preset[] PRESETS = new Preset[] {
            new Preset("college", "At college", "is at college right now.", R.raw.vm_mid_college),
            new Preset("class", "In a class", "is in a class right now.", R.raw.vm_mid_class),
            new Preset("studying", "Studying", "is studying right now.", R.raw.vm_mid_studying),
            new Preset("exam", "In an exam", "is in an exam right now.", R.raw.vm_mid_exam),
            new Preset("driving", "Driving", "is driving right now.", R.raw.vm_mid_driving),
            new Preset("meeting", "In a meeting", "is in a meeting right now.", R.raw.vm_mid_meeting),
            new Preset("gym", "Working out", "is working out right now.", R.raw.vm_mid_gym),
            new Preset("sleeping", "Sleeping", "is sleeping right now.", R.raw.vm_mid_sleeping),
            new Preset("away", "Can't answer", "cannot answer the phone right now.", R.raw.vm_mid_away)
    };

    private static final Object PREVIEW_LOCK = new Object();
    private static final String PREFS_CALLER_GREETINGS = "live_voicemail_caller_greetings";
    private static volatile Thread previewThread;
    private static volatile AudioTrack previewTrack;
    private static volatile boolean previewCancelled;

    private GreetingManager() {
    }

    public static String getCallerGreetingId(Context context, String number) {
        if (context == null || number == null) {
            return "";
        }
        String key = LiveVoicemailApp.normalizeNumberKey(number);
        if (key.isEmpty()) {
            return "";
        }
        return context.getSharedPreferences(PREFS_CALLER_GREETINGS, Context.MODE_PRIVATE)
                .getString(key, "");
    }

    public static void setCallerGreetingId(Context context, String number, String presetId) {
        if (context == null || number == null) {
            return;
        }
        String key = LiveVoicemailApp.normalizeNumberKey(number);
        if (key.isEmpty()) {
            return;
        }
        android.content.SharedPreferences.Editor ed =
                context.getSharedPreferences(PREFS_CALLER_GREETINGS, Context.MODE_PRIVATE).edit();
        if (presetId == null || presetId.trim().isEmpty() || PROFILE_DEFAULT.equals(presetId)) {
            ed.remove(key);
        } else {
            ed.putString(key, presetId.trim());
        }
        ed.apply();
    }

    public static String getCallerGreetingLabel(Context context, String number) {
        String id = getCallerGreetingId(context, number);
        if (id.isEmpty()) {
            return "Global Default";
        }
        Preset p = findPreset(id);
        return p != null ? p.title : "Global Default";
    }

    /**
     * Resolves a caller-specific spliced PCM greeting if configured for {@code number},
     * caching the synthesized preset PCM under filesDir/greetings, or falls back to the
     * global active greeting.
     */
    public static String getGreetingPcmPathForCaller(Context context, String number) {
        if (context == null) {
            return LiveVoicemailApp.DEFAULT_GREETING_PCM;
        }
        String customId = getCallerGreetingId(context, number);
        if (!customId.isEmpty()) {
            Preset preset = findPreset(customId);
            if (preset != null) {
                File dir = new File(context.getFilesDir(), "greetings");
                if (dir.exists() || dir.mkdirs()) {
                    File presetFile = new File(dir, "preset_" + preset.id + ".pcm");
                    if (!presetFile.exists() || presetFile.length() < 32000L) {
                        byte[] pcm = buildPresetPcm(context, preset);
                        if (pcm != null && pcm.length >= 32000) {
                            try (FileOutputStream fos = new FileOutputStream(presetFile)) {
                                fos.write(pcm);
                                fos.flush();
                            } catch (Exception ignored) {
                            }
                        }
                    }
                    if (presetFile.exists() && presetFile.length() >= 32000L) {
                        return presetFile.getAbsolutePath();
                    }
                }
            }
        }
        return LiveVoicemailApp.getGreetingPcmPath(context);
    }

    public static Preset findPreset(String id) {
        if (id == null) {
            return null;
        }
        for (Preset p : PRESETS) {
            if (p.id.equals(id)) {
                return p;
            }
        }
        return null;
    }

    public static synchronized boolean checkAndApplyExpiry(Context context) {
        if (context == null || !LiveVoicemailApp.isGreetingExpired(context)) {
            return false;
        }
        return revertToDefault(context);
    }

    public static synchronized boolean revertToDefault(Context context) {
        if (context == null) {
            return false;
        }
        boolean ok = PrivilegedAudioBridge.restoreDefaultGreeting(context);
        if (ok) {
            LiveVoicemailApp.setGreetingProfileState(
                    context, PROFILE_DEFAULT, "Normal (Default)", "", 0L);
        }
        return ok;
    }

    public static void removeTimer(Context context) {
        if (context != null) {
            LiveVoicemailApp.clearGreetingTimer(context);
        }
    }

    public static String formatStatusSummary(Context context) {
        if (context == null) {
            return "Normal (Default)";
        }
        String profileId = LiveVoicemailApp.getGreetingProfileId(context);
        String label = LiveVoicemailApp.getGreetingLabel(context);
        if (PROFILE_DEFAULT.equals(profileId)) {
            return "Normal (Default) · Fixed Ava voice";
        }
        long expiresAt = LiveVoicemailApp.getGreetingExpiresAtMs(context);
        if (expiresAt > 0L) {
            String timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(expiresAt));
            return label + " · Switches back at " + timeStr;
        }
        return label + " · Stays active until switched";
    }

    public static byte[] buildDefaultPcm(Context context) {
        return readRawBytes(context, R.raw.default_greeting);
    }

    public static byte[] buildPresetPcm(Context context, Preset preset) {
        if (context == null || preset == null) {
            return null;
        }
        byte[] mid24Mono = readRawBytes(context, preset.midRawResId);
        if (mid24Mono == null || mid24Mono.length < 4) {
            return null;
        }
        short[] samples = bytesToShortsLe(mid24Mono, mid24Mono.length);
        // Presets from gen_middle_clips are already RMS-matched and edge-faded at 24kHz mono.
        byte[] mid48Stereo = resampleMonoTo48kStereo(samples, 24000, false);
        return spliceHeadMidTail(context, mid48Stereo);
    }

    public static byte[] buildCustomFromMono(Context context, short[] monoSamples, int srcSampleRate) {
        if (context == null || monoSamples == null || monoSamples.length < srcSampleRate / 10) {
            return null;
        }
        byte[] mid48Stereo = resampleMonoTo48kStereo(monoSamples, srcSampleRate, true);
        if (mid48Stereo == null || mid48Stereo.length == 0) {
            return null;
        }
        return spliceHeadMidTail(context, mid48Stereo);
    }

    public static String normalizeSpokenMiddle(String rawInput) {
        String s = rawInput == null ? "" : rawInput.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            return "is unavailable right now.";
        }
        String lower = s.toLowerCase(Locale.US);
        boolean hasVerbPrefix = lower.startsWith("is ")
                || lower.startsWith("are ")
                || lower.startsWith("was ")
                || lower.startsWith("can't ")
                || lower.startsWith("cannot ")
                || lower.startsWith("could ")
                || lower.startsWith("won't ")
                || lower.startsWith("will ")
                || lower.startsWith("has ")
                || lower.startsWith("might ");
        if (!hasVerbPrefix) {
            s = "is " + s;
        }
        if (!s.endsWith(".") && !s.endsWith("!") && !s.endsWith("?")) {
            s = s + ".";
        }
        return s;
    }

    /**
     * Synthesizes a short custom middle phrase on-device using Android TTS and splices it between
     * vm_head and vm_tail. Call from a background thread only.
     */
    public static byte[] synthesizeCustomMiddlePcm(Context context, String rawPhrase) {
        if (context == null) {
            return null;
        }
        String phrase = normalizeSpokenMiddle(rawPhrase);
        File tempWav = new File(context.getCacheDir(), "custom_mid_" + System.currentTimeMillis() + ".wav");
        final CountDownLatch initLatch = new CountDownLatch(1);
        final CountDownLatch synthLatch = new CountDownLatch(1);
        final AtomicBoolean initOk = new AtomicBoolean(false);
        final AtomicBoolean synthOk = new AtomicBoolean(false);
        final AtomicReference<TextToSpeech> ttsRef = new AtomicReference<>();

        TextToSpeech tts = new TextToSpeech(context.getApplicationContext(), status -> {
            initOk.set(status == TextToSpeech.SUCCESS);
            initLatch.countDown();
        });
        ttsRef.set(tts);

        try {
            if (!initLatch.await(8, TimeUnit.SECONDS) || !initOk.get()) {
                return null;
            }
            configurePreferredVoice(tts);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                }

                @Override
                public void onDone(String utteranceId) {
                    synthOk.set(true);
                    synthLatch.countDown();
                }

                @Override
                public void onError(String utteranceId) {
                    synthLatch.countDown();
                }

                @Override
                public void onError(String utteranceId, int errorCode) {
                    synthLatch.countDown();
                }
            });

            Bundle params = new Bundle();
            int res = tts.synthesizeToFile(phrase, params, tempWav, "custom_mid_utt");
            if (res != TextToSpeech.SUCCESS) {
                return null;
            }
            if (!synthLatch.await(15, TimeUnit.SECONDS) || !synthOk.get() || !tempWav.exists()) {
                return null;
            }
            WavData wav = decodeWavToMono(tempWav);
            if (wav == null || wav.samples.length < wav.sampleRate / 10) {
                return null;
            }
            return buildCustomFromMono(context, wav.samples, wav.sampleRate);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            tempWav.delete();
            TextToSpeech active = ttsRef.get();
            if (active != null) {
                try {
                    active.stop();
                    active.shutdown();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static synchronized boolean installAndActivate(Context context, byte[] stitchedPcm,
                                                          String profileId, String label,
                                                          String customText, long expiresAtMs) {
        if (context == null || stitchedPcm == null || stitchedPcm.length < 32000) {
            return false;
        }
        File dir = new File(context.getFilesDir(), "greetings");
        if (!dir.exists() && !dir.mkdirs()) {
            return false;
        }
        File activeFile = new File(dir, "active_custom.pcm");
        try (FileOutputStream fos = new FileOutputStream(activeFile)) {
            fos.write(stitchedPcm);
            fos.flush();
        } catch (Exception e) {
            return false;
        }
        boolean ok = PrivilegedAudioBridge.installGreetingPcm(context, activeFile);
        if (ok) {
            LiveVoicemailApp.setGreetingProfileState(
                    context, profileId, label, customText, expiresAtMs);
        }
        return ok;
    }

    public static byte[] loadCurrentlyActivePcm(Context context) {
        if (context == null) {
            return null;
        }
        String profileId = LiveVoicemailApp.getGreetingProfileId(context);
        if (PROFILE_DEFAULT.equals(profileId)) {
            return buildDefaultPcm(context);
        }
        File activeFile = new File(new File(context.getFilesDir(), "greetings"), "active_custom.pcm");
        if (activeFile.exists() && activeFile.length() > 32000) {
            byte[] disk = readFileBytes(activeFile);
            if (disk != null) {
                return disk;
            }
        }
        Preset preset = findPreset(profileId);
        if (preset != null) {
            return buildPresetPcm(context, preset);
        }
        return buildDefaultPcm(context);
    }

    public static void playPreview(byte[] pcm48Stereo, Runnable onCompleted) {
        stopPreview();
        if (pcm48Stereo == null || pcm48Stereo.length < 4) {
            if (onCompleted != null) {
                onCompleted.run();
            }
            return;
        }
        synchronized (PREVIEW_LOCK) {
            previewCancelled = false;
            Thread t = new Thread(() -> {
                AudioTrack track = null;
                try {
                    int minBuf = AudioTrack.getMinBufferSize(
                            OUT_SAMPLE_RATE,
                            AudioFormat.CHANNEL_OUT_STEREO,
                            AudioFormat.ENCODING_PCM_16BIT);
                    int bufSize = Math.max(minBuf * 2, 16384);
                    track = new AudioTrack.Builder()
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build())
                            .setAudioFormat(new AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(OUT_SAMPLE_RATE)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                    .build())
                            .setBufferSizeInBytes(bufSize)
                            .setTransferMode(AudioTrack.MODE_STREAM)
                            .build();
                    previewTrack = track;
                    track.play();
                    int offset = 0;
                    int chunk = 8192;
                    while (!previewCancelled && offset < pcm48Stereo.length) {
                        int count = Math.min(chunk, pcm48Stereo.length - offset);
                        int written = track.write(pcm48Stereo, offset, count);
                        if (written <= 0) {
                            break;
                        }
                        offset += written;
                    }
                    if (!previewCancelled) {
                        try {
                            track.stop();
                        } catch (Exception ignored) {
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (track != null) {
                        try {
                            track.release();
                        } catch (Exception ignored) {
                        }
                    }
                    synchronized (PREVIEW_LOCK) {
                        if (previewTrack == track) {
                            previewTrack = null;
                        }
                        if (previewThread == Thread.currentThread()) {
                            previewThread = null;
                        }
                    }
                    if (onCompleted != null) {
                        onCompleted.run();
                    }
                }
            }, "greeting-preview");
            t.setDaemon(true);
            previewThread = t;
            t.start();
        }
    }

    public static void stopPreview() {
        previewCancelled = true;
        AudioTrack track = previewTrack;
        if (track != null) {
            try {
                track.pause();
                track.flush();
                track.release();
            } catch (Exception ignored) {
            }
            previewTrack = null;
        }
        Thread t = previewThread;
        if (t != null) {
            t.interrupt();
        }
    }

    private static void configurePreferredVoice(TextToSpeech tts) {
        tts.setLanguage(Locale.US);
        tts.setSpeechRate(1.02f);
        tts.setPitch(1.0f);
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) {
                return;
            }
            Voice best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) {
                    continue;
                }
                if (!"en".equalsIgnoreCase(v.getLocale().getLanguage())) {
                    continue;
                }
                int score = 0;
                if ("US".equalsIgnoreCase(v.getLocale().getCountry())) {
                    score += 50;
                }
                if (!v.isNetworkConnectionRequired()) {
                    score += 30;
                }
                if (v.getQuality() >= Voice.QUALITY_HIGH) {
                    score += 20;
                }
                String n = v.getName() != null ? v.getName().toLowerCase(Locale.US) : "";
                if (n.contains("ava") || n.contains("sfg") || n.contains("iol") || n.contains("tpf")) {
                    score += 15;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = v;
                }
            }
            if (best != null) {
                tts.setVoice(best);
            }
        } catch (Exception ignored) {
        }
    }

    private static byte[] spliceHeadMidTail(Context context, byte[] mid48Stereo) {
        byte[] head = readRawBytes(context, R.raw.vm_head);
        byte[] tail = readRawBytes(context, R.raw.vm_tail);
        if (head == null || tail == null) {
            return null;
        }
        int gap1Bytes = 85 * BYTES_PER_MS_STEREO;
        int gap2Bytes = 220 * BYTES_PER_MS_STEREO;
        int total = head.length + gap1Bytes + mid48Stereo.length + gap2Bytes + tail.length;
        byte[] out = new byte[total];
        int pos = 0;
        System.arraycopy(head, 0, out, pos, head.length);
        pos += head.length + gap1Bytes;
        System.arraycopy(mid48Stereo, 0, out, pos, mid48Stereo.length);
        pos += mid48Stereo.length + gap2Bytes;
        System.arraycopy(tail, 0, out, pos, tail.length);
        return out;
    }

    private static byte[] resampleMonoTo48kStereo(short[] input, int srcRate, boolean trimAndNormalize) {
        if (input == null || input.length == 0 || srcRate <= 0) {
            return null;
        }
        int start = 0;
        int end = input.length;
        double gain = 1.0;

        if (trimAndNormalize) {
            int win = Math.max(1, srcRate / 100);
            while (start < end - win && windowRms(input, start, start + win) < 140.0) {
                start += win / 2;
            }
            start = Math.max(0, start - win);
            while (end > start + win && windowRms(input, end - win, end) < 140.0) {
                end -= win / 2;
            }
            end = Math.min(input.length, end + win * 2);
            if (end - start < win) {
                return null;
            }
            double sumSq = 0.0;
            int activeCount = 0;
            for (int i = start; i < end; i++) {
                int av = Math.abs((int) input[i]);
                if (av > 300) {
                    sumSq += (double) av * av;
                    activeCount++;
                }
            }
            double rms = activeCount > 0 ? Math.sqrt(sumSq / activeCount) : TARGET_ACTIVE_RMS;
            gain = Math.min(TARGET_ACTIVE_RMS / Math.max(rms, 1.0), 4.0);
        }

        int srcLen = end - start;
        int outFrames = (int) Math.round(srcLen * (OUT_SAMPLE_RATE / (double) srcRate));
        if (outFrames <= 0) {
            return null;
        }
        int fadeFrames = trimAndNormalize ? Math.min(OUT_SAMPLE_RATE / 100, outFrames / 4) : 0;
        byte[] out = new byte[outFrames * 4];
        double step = srcRate / (double) OUT_SAMPLE_RATE;

        for (int i = 0; i < outFrames; i++) {
            double pos = i * step;
            int idx0 = (int) pos;
            int idx1 = Math.min(srcLen - 1, idx0 + 1);
            double frac = pos - idx0;
            double s = input[start + idx0] * (1.0 - frac) + input[start + idx1] * frac;
            if (trimAndNormalize) {
                double env = 1.0;
                if (fadeFrames > 0) {
                    if (i < fadeFrames) {
                        env = i / (double) fadeFrames;
                    } else if (i >= outFrames - fadeFrames) {
                        env = (outFrames - 1 - i) / (double) fadeFrames;
                    }
                }
                s = s * gain * env;
            }
            int sample = (int) Math.round(s);
            if (sample > 32767) {
                sample = 32767;
            } else if (sample < -32768) {
                sample = -32768;
            }
            byte lo = (byte) (sample & 0xFF);
            byte hi = (byte) ((sample >> 8) & 0xFF);
            int base = i * 4;
            out[base] = lo;
            out[base + 1] = hi;
            out[base + 2] = lo;
            out[base + 3] = hi;
        }
        return out;
    }

    private static double windowRms(short[] samples, int from, int to) {
        double sum = 0.0;
        int n = Math.max(1, to - from);
        for (int i = from; i < to; i++) {
            double v = samples[i];
            sum += v * v;
        }
        return Math.sqrt(sum / n);
    }

    private static short[] bytesToShortsLe(byte[] bytes, int len) {
        int n = len / 2;
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            int lo = bytes[i * 2] & 0xFF;
            int hi = bytes[i * 2 + 1];
            out[i] = (short) ((hi << 8) | lo);
        }
        return out;
    }

    private static final class WavData {
        final int sampleRate;
        final short[] samples;

        WavData(int sampleRate, short[] samples) {
            this.sampleRate = sampleRate;
            this.samples = samples;
        }
    }

    private static WavData decodeWavToMono(File wavFile) {
        byte[] all = readFileBytes(wavFile);
        if (all == null || all.length < 44) {
            return null;
        }
        int channels = 1;
        int sampleRate = 22050;
        int bitsPerSample = 16;
        int dataOffset = -1;
        int dataSize = 0;

        int pos = 12;
        while (pos + 8 <= all.length) {
            String chunkId = new String(all, pos, 4);
            int chunkSize = readIntLe(all, pos + 4);
            pos += 8;
            if (chunkSize < 0 || pos + chunkSize > all.length) {
                chunkSize = Math.max(0, all.length - pos);
            }
            if ("fmt ".equals(chunkId) && chunkSize >= 16) {
                channels = Math.max(1, readShortLe(all, pos + 2));
                sampleRate = Math.max(8000, readIntLe(all, pos + 4));
                bitsPerSample = readShortLe(all, pos + 14);
            } else if ("data".equals(chunkId)) {
                dataOffset = pos;
                dataSize = chunkSize;
                break;
            }
            pos += chunkSize + (chunkSize & 1);
        }
        if (dataOffset < 0 || bitsPerSample != 16 || dataSize < 4) {
            return null;
        }
        int totalFrames = dataSize / (2 * channels);
        short[] mono = new short[totalFrames];
        for (int f = 0; f < totalFrames; f++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                int idx = dataOffset + (f * channels + c) * 2;
                int lo = all[idx] & 0xFF;
                int hi = all[idx + 1];
                sum += (short) ((hi << 8) | lo);
            }
            mono[f] = (short) (sum / channels);
        }
        return new WavData(sampleRate, mono);
    }

    private static int readShortLe(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readIntLe(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static byte[] readRawBytes(Context context, int resId) {
        try (InputStream in = context.getResources().openRawResource(resId)) {
            return readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readFileBytes(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            return readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            baos.write(buf, 0, n);
        }
        return baos.toByteArray();
    }
}
