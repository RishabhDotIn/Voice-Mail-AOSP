package com.poco.livevoicemail;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class LiveTranscriber {
    public interface Listener {
        void onTranscriptUpdate(String fullText);
        void onTranscriberStatus(String status);
    }

    private static final int MAX_PREROLL_BYTES = 320_000; // ~10s at 16kHz mono 16-bit
    private static final int MAX_REPLAY_BYTES = 256_000;  // ~8s fallback replay budget

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Listener listener;

    private final Object pipeLock = new Object();
    private final Object textLock = new Object();
    private final ByteArrayOutputStream preRollBuffer = new ByteArrayOutputStream(32768);
    private final ByteArrayOutputStream replayBuffer = new ByteArrayOutputStream(32768);
    private final StringBuilder committedText = new StringBuilder();
    private String currentPartial = "";

    private SpeechRecognizer recognizer;
    private ParcelFileDescriptor readPipe;
    private volatile OutputStream writeStream;
    private volatile boolean active = false;
    private volatile boolean finishing = false;
    private volatile boolean readyForSpeech = false;
    private volatile boolean usingOnDeviceFallback = false;
    private volatile boolean useLanguageSwitchExtras = true;
    private volatile boolean receivedAnyText = false;
    private volatile CountDownLatch endLatch = new CountDownLatch(1);

    private int sampleRate = 16000;
    private int channels = 1;
    private String languageMode = LiveVoicemailApp.LANG_HINGLISH;

    public LiveTranscriber(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
    }

    public static boolean isAvailable(Context context) {
        Context app = context.getApplicationContext();
        return SpeechRecognizer.isRecognitionAvailable(app)
                || SpeechRecognizer.isOnDeviceRecognitionAvailable(app);
    }

    public static void preloadLanguageModel(Context context, String mode) {
        try {
            Context app = context.getApplicationContext();
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) {
                return;
            }
            SpeechRecognizer sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(app);
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, primaryLocaleFor(mode));
            sr.triggerModelDownload(intent);
            sr.destroy();
        } catch (Throwable ignored) {
        }
    }

    public boolean start(int sampleRate, int channels) {
        return start(sampleRate, channels, LiveVoicemailApp.getTranscriptLang(appContext));
    }

    public boolean start(int sampleRate, int channels, String languageMode) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.languageMode = languageMode != null ? languageMode : LiveVoicemailApp.LANG_HINGLISH;
        if (!isAvailable(appContext)) {
            listener.onTranscriberStatus("Speech recognizer unavailable; saving audio locally.");
            return false;
        }
        synchronized (textLock) {
            committedText.setLength(0);
            currentPartial = "";
        }
        synchronized (pipeLock) {
            preRollBuffer.reset();
            replayBuffer.reset();
            readyForSpeech = false;
        }
        usingOnDeviceFallback = !SpeechRecognizer.isRecognitionAvailable(appContext);
        useLanguageSwitchExtras = !usingOnDeviceFallback;
        receivedAnyText = false;
        finishing = false;
        endLatch = new CountDownLatch(1);

        if (!openFreshPipe()) {
            return false;
        }
        active = true;
        mainHandler.post(this::startRecognizerTurn);
        return true;
    }

    private boolean openFreshPipe() {
        closePipes();
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            synchronized (pipeLock) {
                readPipe = pipe[0];
                writeStream = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
                readyForSpeech = false;
            }
            return true;
        } catch (IOException e) {
            listener.onTranscriberStatus("Pipe setup failed: " + e.getMessage());
            return false;
        }
    }

    private void startRecognizerTurn() {
        if ((!active && !finishing) || readPipe == null) {
            return;
        }
        try {
            if (recognizer != null) {
                try {
                    recognizer.destroy();
                } catch (Throwable ignored) {
                }
                recognizer = null;
            }
            recognizer = usingOnDeviceFallback
                    ? SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                    : SpeechRecognizer.createSpeechRecognizer(appContext);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    readyForSpeech = true;
                    String label = LiveVoicemailApp.LANG_HINDI.equals(languageMode)
                            ? "Hindi" : (LiveVoicemailApp.LANG_ENGLISH.equals(languageMode)
                            ? "English" : "Hinglish");
                    listener.onTranscriberStatus("Live transcript (" + label + ") · RX muted");
                }

                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}

                @Override
                public void onError(int error) {
                    if (finishing) {
                        endLatch.countDown();
                        return;
                    }
                    if (!active) {
                        return;
                    }
                    if (!usingOnDeviceFallback && !receivedAnyText
                            && SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
                            && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                            || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                            || error == SpeechRecognizer.ERROR_CLIENT
                            || error == SpeechRecognizer.ERROR_NETWORK
                            || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                            || error == SpeechRecognizer.ERROR_AUDIO)) {
                        if (useLanguageSwitchExtras
                                && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                                || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                                || error == SpeechRecognizer.ERROR_CLIENT)) {
                            useLanguageSwitchExtras = false;
                            restartTurn();
                            return;
                        }
                        switchToOnDeviceFallback();
                        return;
                    }
                    if (error == SpeechRecognizer.ERROR_NO_MATCH
                            || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        commitCurrentPartial();
                        restartTurn();
                    } else {
                        listener.onTranscriberStatus("Speech note " + error + " (audio still recording)");
                    }
                }

                @Override
                public void onSegmentResults(Bundle segmentResults) {
                    handleCommittedResult(segmentResults);
                }

                @Override
                public void onEndOfSegmentedSession() {
                    commitCurrentPartial();
                    endLatch.countDown();
                    if (active && !finishing) {
                        restartTurn();
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    handleCommittedResult(results);
                    if (finishing) {
                        endLatch.countDown();
                    } else if (active) {
                        restartTurn();
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    String partial = extractBest(partialResults);
                    if (!partial.isEmpty()) {
                        receivedAnyText = true;
                        String preview;
                        synchronized (textLock) {
                            currentPartial = partial;
                            preview = joinWithOverlap(committedText.toString(), currentPartial);
                        }
                        listener.onTranscriptUpdate(preview);
                    }
                }

                @Override public void onEvent(int eventType, Bundle params) {}
            });

            Intent intent = buildRecognitionIntent();
            recognizer.startListening(intent);
        } catch (Throwable t) {
            if (!usingOnDeviceFallback && SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                switchToOnDeviceFallback();
            } else {
                listener.onTranscriberStatus("Transcriber init failed: " + t.getMessage());
            }
        }
    }

    private Intent buildRecognitionIntent() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);

        if (usingOnDeviceFallback) {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
        } else if (LiveVoicemailApp.LANG_HINGLISH.equals(languageMode)) {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
            intent.putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    new ArrayList<>(Arrays.asList("en-IN", "hi-IN", "en-US")));
            if (useLanguageSwitchExtras) {
                intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                        RecognizerIntent.LANGUAGE_SWITCH_QUICK_RESPONSE);
                intent.putStringArrayListExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                        new ArrayList<>(Arrays.asList("en-IN", "hi-IN")));
                intent.putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_SWITCH_INITIAL_ACTIVE_DURATION_TIME_MILLIS,
                        300);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_MAX_SWITCHES, 25);
            }
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY);
        } else {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, primaryLocaleFor(languageMode));
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY);
        }

        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L);
        intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readPipe);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, channels);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRate);
        return intent;
    }

    private void switchToOnDeviceFallback() {
        usingOnDeviceFallback = true;
        byte[] saved;
        synchronized (pipeLock) {
            saved = replayBuffer.toByteArray();
            preRollBuffer.reset();
            if (saved.length > 0) {
                preRollBuffer.write(saved, 0, saved.length);
            }
        }
        if (openFreshPipe()) {
            listener.onTranscriberStatus("Switched to offline engine · RX muted");
            mainHandler.postDelayed(this::startRecognizerTurn, 40L);
        }
    }

    private void restartTurn() {
        if (!active || finishing) {
            return;
        }
        if (openFreshPipe()) {
            mainHandler.postDelayed(this::startRecognizerTurn, 40L);
        }
    }

    private void handleCommittedResult(Bundle bundle) {
        String text = extractBest(bundle);
        String snapshot;
        synchronized (textLock) {
            if (!text.isEmpty()) {
                receivedAnyText = true;
                String merged = joinWithOverlap(committedText.toString(), text);
                committedText.setLength(0);
                committedText.append(merged);
                currentPartial = "";
            } else {
                commitCurrentPartialLocked();
            }
            snapshot = committedText.toString().trim();
        }
        if (!snapshot.isEmpty()) {
            listener.onTranscriptUpdate(snapshot);
        }
    }

    private void commitCurrentPartial() {
        synchronized (textLock) {
            commitCurrentPartialLocked();
        }
    }

    private void commitCurrentPartialLocked() {
        if (!currentPartial.isEmpty()) {
            String merged = joinWithOverlap(committedText.toString(), currentPartial);
            committedText.setLength(0);
            committedText.append(merged);
            currentPartial = "";
        }
    }

    public void feedPcm(byte[] buffer, int offset, int length) {
        if (!active || finishing || length <= 0) {
            return;
        }
        synchronized (pipeLock) {
            if (!usingOnDeviceFallback && !receivedAnyText && replayBuffer.size() < MAX_REPLAY_BYTES) {
                int cap = Math.min(length, MAX_REPLAY_BYTES - replayBuffer.size());
                replayBuffer.write(buffer, offset, cap);
            }
            OutputStream out = writeStream;
            if (!readyForSpeech || out == null) {
                if (preRollBuffer.size() + length <= MAX_PREROLL_BYTES) {
                    preRollBuffer.write(buffer, offset, length);
                }
                return;
            }
            try {
                if (preRollBuffer.size() > 0) {
                    byte[] pre = preRollBuffer.toByteArray();
                    preRollBuffer.reset();
                    out.write(pre);
                }
                out.write(buffer, offset, length);
            } catch (IOException ignored) {
            }
        }
    }

    public String getFinalTranscript() {
        synchronized (textLock) {
            commitCurrentPartialLocked();
            return committedText.toString().trim();
        }
    }

    public void stopAndAwaitFinal(long timeoutMs) {
        finishing = true;
        active = false;
        synchronized (pipeLock) {
            OutputStream ws = writeStream;
            if (ws != null) {
                try {
                    if (readyForSpeech && preRollBuffer.size() > 0) {
                        ws.write(preRollBuffer.toByteArray());
                        preRollBuffer.reset();
                    }
                    ws.flush();
                    ws.close();
                } catch (IOException ignored) {
                }
                writeStream = null;
            }
        }
        if (timeoutMs > 0 && recognizer != null) {
            try {
                endLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
            }
        }
        commitCurrentPartial();
        closePipes();
        mainHandler.post(() -> {
            if (recognizer != null) {
                try {
                    recognizer.stopListening();
                } catch (Exception ignored) {
                }
                try {
                    recognizer.destroy();
                } catch (Exception ignored) {
                }
                recognizer = null;
            }
        });
    }

    public void stop() {
        stopAndAwaitFinal(0L);
    }

    private void closePipes() {
        synchronized (pipeLock) {
            OutputStream ws = writeStream;
            writeStream = null;
            if (ws != null) {
                try {
                    ws.close();
                } catch (IOException ignored) {
                }
            }
            ParcelFileDescriptor rp = readPipe;
            readPipe = null;
            if (rp != null) {
                try {
                    rp.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String primaryLocaleFor(String mode) {
        if (LiveVoicemailApp.LANG_HINDI.equals(mode)) {
            return "hi-IN";
        }
        if (LiveVoicemailApp.LANG_ENGLISH.equals(mode)) {
            return "en-US";
        }
        return "en-IN";
    }

    private String extractBest(Bundle bundle) {
        if (bundle == null) {
            return "";
        }
        ArrayList<String> list = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty()) {
            return "";
        }
        String first = list.get(0);
        if (first == null) {
            return "";
        }
        String trimmed = first.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        return LiveVoicemailApp.LANG_HINGLISH.equals(languageMode)
                ? HinglishTransliterator.toHinglish(trimmed)
                : trimmed;
    }

    private static String joinWithOverlap(String existing, String addition) {
        String a = existing == null ? "" : existing.trim();
        String b = addition == null ? "" : addition.trim();
        if (a.isEmpty()) {
            return b;
        }
        if (b.isEmpty()) {
            return a;
        }
        String aLow = a.toLowerCase(Locale.ROOT);
        String bLow = b.toLowerCase(Locale.ROOT);
        if (aLow.endsWith(bLow)) {
            return a;
        }
        if (bLow.startsWith(aLow)) {
            return b;
        }
        return a + " " + b;
    }
}
