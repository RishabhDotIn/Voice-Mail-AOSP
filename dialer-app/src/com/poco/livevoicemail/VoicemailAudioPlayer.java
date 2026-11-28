package com.poco.livevoicemail;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.util.List;

public final class VoicemailAudioPlayer implements SensorEventListener {
    public interface Listener {
        void onPlaybackProgress(String playingId, int posSec);
        void onPlaybackStopped();
        void onOutputRouteChanged(boolean speakerOn);
    }

    private final Context appContext;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer mediaPlayer;
    private VoicemailStore.VoicemailEntry currentEntry;
    private String playingId;
    private int playingPosSec;
    private boolean userSpeakerOn = true;
    private boolean nearEar = false;
    private SensorManager sensorManager;
    private Sensor proximitySensor;
    private PowerManager.WakeLock proximityWakeLock;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer != null && playingId != null) {
                try {
                    if (mediaPlayer.isPlaying()) {
                        playingPosSec = mediaPlayer.getCurrentPosition() / 1000;
                        listener.onPlaybackProgress(playingId, playingPosSec);
                        handler.postDelayed(this, 250L);
                    }
                } catch (Exception ignored) {
                }
            }
        }
    };

    public VoicemailAudioPlayer(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isPlaying(String id) {
        return id != null && id.equals(playingId) && mediaPlayer != null;
    }

    public String getPlayingId() {
        return playingId;
    }

    public int getPlayingPosSec() {
        return playingPosSec;
    }

    public int getCurrentPositionMs() {
        if (mediaPlayer == null) {
            return 0;
        }
        try {
            return Math.max(0, mediaPlayer.getCurrentPosition());
        } catch (Exception e) {
            return 0;
        }
    }

    public int getDurationMs(int fallbackSec) {
        if (mediaPlayer != null) {
            try {
                int d = mediaPlayer.getDuration();
                if (d > 0) {
                    return d;
                }
            } catch (Exception ignored) {
            }
        }
        return Math.max(1, fallbackSec) * 1000;
    }

    public void seekTo(int msec) {
        if (mediaPlayer != null) {
            try {
                mediaPlayer.seekTo(Math.max(0, msec));
                playingPosSec = msec / 1000;
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isSpeakerOn() {
        return userSpeakerOn && !nearEar;
    }

    public boolean toggleSpeaker() {
        userSpeakerOn = !userSpeakerOn;
        rerouteLivePlayback();
        listener.onOutputRouteChanged(isSpeakerOn());
        return isSpeakerOn();
    }

    public boolean togglePlay(VoicemailStore.VoicemailEntry entry) throws Exception {
        if (entry == null || entry.wavFile == null || !entry.wavFile.exists()) {
            throw new IllegalStateException("Audio file missing");
        }
        if (entry.id.equals(playingId)) {
            stop();
            listener.onPlaybackStopped();
            return false;
        }
        stop();

        currentEntry = entry;
        nearEar = false;
        startProximityWatch();
        startPlayerAt(entry, 0, isSpeakerOn());

        playingId = entry.id;
        playingPosSec = 0;
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 250L);
        listener.onPlaybackProgress(playingId, 0);
        return true;
    }

    private void startPlayerAt(VoicemailStore.VoicemailEntry entry, int seekMs, boolean speaker)
            throws Exception {
        applyAudioRoute(speaker);
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(speaker
                        ? AudioAttributes.USAGE_MEDIA
                        : AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
        mp.setDataSource(entry.wavFile.getAbsolutePath());
        mp.setOnCompletionListener(player -> {
            stop();
            listener.onPlaybackStopped();
        });
        mp.prepare();
        if (seekMs > 0 && seekMs < mp.getDuration()) {
            mp.seekTo(seekMs);
        }
        mp.start();
        mediaPlayer = mp;
    }

    private void rerouteLivePlayback() {
        boolean wantSpeaker = isSpeakerOn();
        if (mediaPlayer == null || currentEntry == null || currentEntry.wavFile == null
                || !currentEntry.wavFile.exists()) {
            applyAudioRoute(wantSpeaker);
            return;
        }
        int curPos = getCurrentPositionMs();
        boolean wasPlaying = false;
        try {
            wasPlaying = mediaPlayer.isPlaying();
        } catch (Exception ignored) {
        }
        try {
            mediaPlayer.stop();
        } catch (Exception ignored) {
        }
        try {
            mediaPlayer.release();
        } catch (Exception ignored) {
        }
        mediaPlayer = null;
        if (!wasPlaying) {
            applyAudioRoute(wantSpeaker);
            return;
        }
        try {
            startPlayerAt(currentEntry, curPos, wantSpeaker);
        } catch (Exception ignored) {
            stop();
            listener.onPlaybackStopped();
        }
    }

    public void stop() {
        handler.removeCallbacks(ticker);
        currentEntry = null;
        playingId = null;
        playingPosSec = 0;
        nearEar = false;
        stopProximityWatch();
        releaseAudioRoute();
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop();
            } catch (Exception ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
    }

    private void applyAudioRoute(boolean useSpeaker) {
        AudioManager am = appContext.getSystemService(AudioManager.class);
        if (am == null) {
            return;
        }
        try {
            if (useSpeaker) {
                am.clearCommunicationDevice();
                am.setMode(AudioManager.MODE_NORMAL);
            } else {
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                List<AudioDeviceInfo> devices = am.getAvailableCommunicationDevices();
                AudioDeviceInfo earpiece = null;
                for (AudioDeviceInfo dev : devices) {
                    int t = dev.getType();
                    if (t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || t == AudioDeviceInfo.TYPE_BLE_HEADSET
                            || t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                            || t == AudioDeviceInfo.TYPE_USB_HEADSET) {
                        am.clearCommunicationDevice();
                        return;
                    }
                    if (t == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                        earpiece = dev;
                    }
                }
                if (earpiece != null) {
                    am.setCommunicationDevice(earpiece);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseAudioRoute() {
        AudioManager am = appContext.getSystemService(AudioManager.class);
        if (am == null) {
            return;
        }
        try {
            am.clearCommunicationDevice();
            if (am.getMode() == AudioManager.MODE_IN_COMMUNICATION) {
                am.setMode(AudioManager.MODE_NORMAL);
            }
        } catch (Throwable ignored) {
        }
    }

    private void startProximityWatch() {
        if (!LiveVoicemailApp.isProximityScreenOffEnabled(appContext)) {
            return;
        }
        try {
            if (sensorManager == null) {
                sensorManager = appContext.getSystemService(SensorManager.class);
            }
            if (sensorManager != null) {
                proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
                if (proximitySensor != null) {
                    sensorManager.registerListener(this, proximitySensor, SensorManager.SENSOR_DELAY_NORMAL);
                }
            }
            if (proximityWakeLock == null) {
                PowerManager pm = appContext.getSystemService(PowerManager.class);
                if (pm != null && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                    proximityWakeLock = pm.newWakeLock(
                            PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                            "com.poco.livevoicemail:VoicemailPlaybackProx");
                    proximityWakeLock.setReferenceCounted(false);
                }
            }
            if (proximityWakeLock != null && !proximityWakeLock.isHeld()) {
                proximityWakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopProximityWatch() {
        try {
            if (sensorManager != null) {
                sensorManager.unregisterListener(this);
            }
            if (proximityWakeLock != null && proximityWakeLock.isHeld()) {
                proximityWakeLock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (mediaPlayer == null || event == null || event.values == null
                || event.values.length == 0 || proximitySensor == null) {
            return;
        }
        boolean isNear = event.values[0] < proximitySensor.getMaximumRange();
        if (isNear != nearEar) {
            nearEar = isNear;
            rerouteLivePlayback();
            listener.onOutputRouteChanged(isSpeakerOn());
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
