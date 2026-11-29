package com.poco.livevoicemail;

import android.content.Context;
import android.media.AudioManager;
import android.provider.Settings;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public final class PrivilegedAudioBridge {
    public interface LevelListener {
        void onAudioLevel(float level);
    }

    public static final String GREETING_BIN = "/data/local/tmp/poco-pal-greeting";
    public static final String DOWNLINK_JAR = "/data/local/tmp/poco-pal-downlink.jar";
    public static final String BACKUP_GREETING_PCM = "/data/local/tmp/poco-pal-greeting.default.pcm";
    private static final int DOWNLINK_JAR_VERSION = 2;
    private static final int GREETING_BIN_VERSION = 1;
    private static final int DEFAULT_PCM_VERSION = 1;
    private static final String SYSTEM_KEY_VIBRATE_ON_DISCONNECT = "vibrate_on_disconnect";
    private static final Object DISCONNECT_VIBRATE_LOCK = new Object();

    private volatile Process activeProcess;
    private volatile boolean cancelled;

    public static boolean hasRootAccess() {
        try {
            Process proc = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            String out = readSmallOutput(proc.getInputStream());
            return proc.waitFor(4, TimeUnit.SECONDS) && proc.exitValue() == 0 && out.contains("uid=0");
        } catch (Exception e) {
            return false;
        }
    }

    public static void ensureAllHelpersSynced(Context context) {
        if (context == null) {
            return;
        }
        ensureGreetingHelperSynced(context);
        ensureDownlinkHelperSynced(context);
    }

    public static String runSelfCheck(Context context) {
        ensureAllHelpersSynced(context);
        StringBuilder sb = new StringBuilder();
        try {
            Process suCheck = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            String idOut = readSmallOutput(suCheck.getInputStream());
            boolean done = suCheck.waitFor(4, TimeUnit.SECONDS);
            if (!done) {
                suCheck.destroyForcibly();
                return "Root check timed out (open Magisk -> Superuser -> Grant Superuser).";
            }
            sb.append("su: ").append(idOut.trim()).append('\n');

            String cmd = "for f in " + GREETING_BIN + " " + DOWNLINK_JAR + " "
                    + LiveVoicemailApp.getGreetingPcmPath(context) + "; do "
                    + "if [ -e \"$f\" ]; then echo \"OK:$f\"; else echo \"MISSING:$f\"; fi; done; "
                    + "CLASSPATH=" + DOWNLINK_JAR + " /system/bin/app_process /system/bin DownlinkProbe --preflight 2>&1";
            Process filesCheck = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            String filesOut = readSmallOutput(filesCheck.getInputStream());
            filesCheck.waitFor(5, TimeUnit.SECONDS);
            sb.append(filesOut.trim()).append('\n');
        } catch (Exception e) {
            sb.append("Root check error: ").append(e.getMessage()).append('\n');
        }
        sb.append("App SpeechRecognizer: ")
                .append(LiveTranscriber.isAvailable(context) ? "Available" : "Unavailable");
        return sb.toString().trim();
    }

    public static boolean installGreetingPcm(Context context, File sourcePcm) {
        if (sourcePcm == null || !sourcePcm.exists() || sourcePcm.length() < 3200) {
            return false;
        }
        String target = shQuote(LiveVoicemailApp.getGreetingPcmPath(context));
        String backup = shQuote(BACKUP_GREETING_PCM);
        String src = shQuote(sourcePcm.getAbsolutePath());
        String cmd = "if [ -f " + target + " ] && [ ! -f " + backup + " ]; then cp " + target + " " + backup + "; fi; "
                + "cp " + src + " " + target + " && chmod 644 " + target;
        try {
            Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            readSmallOutput(proc.getInputStream());
            return proc.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean restoreDefaultGreeting(Context context) {
        File cacheDefault = new File(context.getCacheDir(), "default_greeting.pcm");
        try (InputStream in = context.getResources().openRawResource(R.raw.default_greeting);
             java.io.FileOutputStream out = new java.io.FileOutputStream(cacheDefault)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            String target = shQuote(LiveVoicemailApp.getGreetingPcmPath(context));
            String src = shQuote(cacheDefault.getAbsolutePath());
            String cmd = "cp " + src + " " + target + " && chmod 644 " + target;
            Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            readSmallOutput(proc.getInputStream());
            return proc.waitFor() == 0;
        } catch (Exception e) {
            return false;
        } finally {
            cacheDefault.delete();
        }
    }

    public boolean isInCallAudioActive(Context context) {
        AudioManager am = context.getSystemService(AudioManager.class);
        return am != null && am.getMode() == AudioManager.MODE_IN_CALL;
    }

    public void setRxPlaybackMuted(Context context, boolean muted) {
        AudioManager am = context.getSystemService(AudioManager.class);
        if (am != null) {
            try {
                am.setParameters("SIM_CALL_DL_MUTE=" + (muted ? "true" : "false"));
            } catch (Exception ignored) {
            }
        }
        String cmd = "CLASSPATH=" + DOWNLINK_JAR
                + " /system/bin/app_process /system/bin DownlinkProbe --set-rx-mute "
                + (muted ? "true" : "false");
        try {
            Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            proc.waitFor(2, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    public boolean playGreeting(Context context, String pcmPath) {
        ensureGreetingHelperSynced(context);
        if (cancelled || !isInCallAudioActive(context)) {
            return false;
        }
        String quotedPcm = shQuote(pcmPath);
        String cmd = "/system/bin/timeout 25 /system/bin/env LD_LIBRARY_PATH=/vendor/lib64:/vendor/lib64/hw "
                + GREETING_BIN + " " + quotedPcm;
        try {
            Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            activeProcess = proc;
            String out = readSmallOutput(proc.getInputStream());
            int code = proc.waitFor();
            return !cancelled && code == 0 && out.contains("PAL_PCM_BYTES_WRITTEN=");
        } catch (Exception e) {
            return false;
        } finally {
            activeProcess = null;
        }
    }

    public int recordDownlink(Context context, File outputWav, int maxSeconds,
                              LiveTranscriber transcriber, LevelListener levelListener) {
        ensureDownlinkHelperSynced(context);
        if (cancelled || !isInCallAudioActive(context)) {
            return -1;
        }
        int uid = android.os.Process.myUid();
        String wavPath = shQuote(outputWav.getAbsolutePath());
        String cmd = "CLASSPATH=" + DOWNLINK_JAR
                + " /system/bin/app_process /system/bin DownlinkProbe --stream "
                + wavPath + " " + maxSeconds + " --mute-rx; "
                + "RC=$?; "
                + "chown " + uid + ":" + uid + " " + wavPath + " 2>/dev/null; "
                + "chmod 600 " + wavPath + " 2>/dev/null; "
                + "exit $RC";
        try {
            Process proc = new ProcessBuilder("su", "-c", cmd).start();
            activeProcess = proc;

            Thread errDrain = new Thread(() -> {
                try {
                    readSmallOutput(proc.getErrorStream());
                } catch (IOException ignored) {
                }
            }, "downlink-stderr-drain");
            errDrain.setDaemon(true);
            errDrain.start();

            InputStream pcmIn = proc.getInputStream();
            byte[] buf = new byte[1280];
            int n;
            while (!cancelled && (n = pcmIn.read(buf)) != -1) {
                if (n > 0) {
                    if (transcriber != null) {
                        transcriber.feedPcm(buf, 0, n);
                    }
                    if (levelListener != null) {
                        levelListener.onAudioLevel(computeRmsLevel(buf, n));
                    }
                }
            }
            int code = proc.waitFor();
            return code;
        } catch (Exception e) {
            return -1;
        } finally {
            activeProcess = null;
        }
    }

    public int recordCallAudio(Context context, File outputWav, int maxSeconds) {
        ensureDownlinkHelperSynced(context);
        if (cancelled || !isInCallAudioActive(context)) {
            return -1;
        }
        int uid = android.os.Process.myUid();
        String wavPath = shQuote(outputWav.getAbsolutePath());
        String cmd = "CLASSPATH=" + DOWNLINK_JAR
                + " /system/bin/app_process /system/bin DownlinkProbe --record-call "
                + wavPath + " " + maxSeconds + "; "
                + "RC=$?; "
                + "chown " + uid + ":" + uid + " " + wavPath + " 2>/dev/null; "
                + "chmod 600 " + wavPath + " 2>/dev/null; "
                + "exit $RC";
        try {
            Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            activeProcess = proc;
            readSmallOutput(proc.getInputStream());
            return proc.waitFor();
        } catch (Exception e) {
            return -1;
        } finally {
            activeProcess = null;
        }
    }

    public static synchronized void ensureDownlinkHelperSynced(Context context) {
        ensureRawAssetInstalled(context, "downlink_jar_ver", DOWNLINK_JAR_VERSION,
                R.raw.poco_pal_downlink, DOWNLINK_JAR, "644", "tmp_downlink.jar", false);
    }

    public static synchronized void ensureGreetingHelperSynced(Context context) {
        ensureRawAssetInstalled(context, "greeting_bin_ver", GREETING_BIN_VERSION,
                R.raw.poco_pal_greeting, GREETING_BIN, "755", "tmp_pal_greeting", false);
        String activePcm = LiveVoicemailApp.getGreetingPcmPath(context);
        ensureRawAssetInstalled(context, "default_pcm_ver", DEFAULT_PCM_VERSION,
                R.raw.default_greeting, activePcm, "644", "tmp_default_greeting.pcm", true);
    }

    private static void ensureRawAssetInstalled(Context context, String prefKey, int version,
                                                int rawResId, String destPath, String chmodMode,
                                                String tempName, boolean onlyIfDestMissing) {
        if (context == null) {
            return;
        }
        String quotedDest = shQuote(destPath);
        int savedVer = LiveVoicemailApp.prefs(context).getInt(prefKey, 0);
        if (savedVer >= version) {
            try {
                Process existsProc = new ProcessBuilder("su", "-c", "[ -s " + quotedDest + " ]").start();
                if (existsProc.waitFor(2, TimeUnit.SECONDS) && existsProc.exitValue() == 0) {
                    return;
                }
            } catch (Exception ignored) {
            }
        }
        File tempFile = new File(context.getCacheDir(), tempName);
        try (InputStream in = context.getResources().openRawResource(rawResId);
             java.io.FileOutputStream out = new java.io.FileOutputStream(tempFile)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            String src = shQuote(tempFile.getAbsolutePath());
            String cmd = onlyIfDestMissing
                    ? ("if [ ! -s " + quotedDest + " ]; then cp " + src + " " + quotedDest
                    + " && chmod " + chmodMode + " " + quotedDest + "; fi")
                    : ("cp " + src + " " + quotedDest + " && chmod " + chmodMode + " " + quotedDest);
            Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            readSmallOutput(proc.getInputStream());
            if (proc.waitFor() == 0) {
                LiveVoicemailApp.prefs(context).edit().putInt(prefKey, version).apply();
            }
        } catch (Exception ignored) {
        } finally {
            tempFile.delete();
        }
    }

    public void abortAsync() {
        cancelled = true;
        final Process proc = activeProcess;
        if (proc == null) {
            return;
        }
        Thread stopper = new Thread(() -> {
            try {
                OutputStream os = proc.getOutputStream();
                os.write("q\n".getBytes(StandardCharsets.US_ASCII));
                os.flush();
                os.close();
            } catch (Exception ignored) {
            }
            try {
                if (!proc.waitFor(350, TimeUnit.MILLISECONDS)) {
                    proc.destroy();
                    if (!proc.waitFor(200, TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly();
                    }
                }
            } catch (InterruptedException ignored) {
                proc.destroyForcibly();
            }
        }, "pal-abort");
        stopper.setDaemon(true);
        stopper.start();
    }

    public void reset() {
        cancelled = false;
    }

    private static float computeRmsLevel(byte[] pcm, int bytesRead) {
        int samples = bytesRead / 2;
        if (samples <= 0) {
            return 0.08f;
        }
        double sumSq = 0.0;
        for (int i = 0; i + 1 < bytesRead; i += 2) {
            short s = (short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8));
            sumSq += (double) s * s;
        }
        double rms = Math.sqrt(sumSq / samples);
        float norm = (float) Math.min(1.0, rms / 4200.0);
        return Math.max(0.08f, norm);
    }

    private static String shQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /**
     * Suppresses Telecom's system call-end haptic while a call is handled silently by Live Voicemail,
     * saving the user's prior {@code vibrate_on_disconnect} state so normal calls still vibrate on end.
     */
    public static void suppressDisconnectVibrationForVoicemail(Context context) {
        if (context == null) {
            return;
        }
        synchronized (DISCONNECT_VIBRATE_LOCK) {
            Context app = context.getApplicationContext();
            int pending = LiveVoicemailApp.getPendingRestoreDisconnectVibrate(app);
            if (pending < 0) {
                int current = readDisconnectVibration(app);
                if (current <= 0) {
                    return;
                }
                LiveVoicemailApp.setPendingRestoreDisconnectVibrate(app, current);
                if (!writeDisconnectVibration(app, 0)) {
                    LiveVoicemailApp.setPendingRestoreDisconnectVibrate(app, -1);
                }
            } else {
                writeDisconnectVibration(app, 0);
            }
        }
    }

    /**
     * Restores the saved {@code vibrate_on_disconnect} setting after voicemail ends or when joining live.
     */
    public static void restoreDisconnectVibrationIfPending(Context context) {
        if (context == null) {
            return;
        }
        synchronized (DISCONNECT_VIBRATE_LOCK) {
            Context app = context.getApplicationContext();
            int pending = LiveVoicemailApp.getPendingRestoreDisconnectVibrate(app);
            if (pending < 0) {
                return;
            }
            if (writeDisconnectVibration(app, pending)) {
                LiveVoicemailApp.setPendingRestoreDisconnectVibrate(app, -1);
            }
        }
    }

    private static int readDisconnectVibration(Context context) {
        try {
            int val = Settings.System.getInt(context.getContentResolver(), SYSTEM_KEY_VIBRATE_ON_DISCONNECT, -1);
            if (val >= 0) {
                return val;
            }
        } catch (Throwable ignored) {
        }
        try {
            Process proc = new ProcessBuilder("su", "-c", "settings get system " + SYSTEM_KEY_VIBRATE_ON_DISCONNECT)
                    .redirectErrorStream(true).start();
            String out = readSmallOutput(proc.getInputStream()).trim();
            if (proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0 && !out.isEmpty() && !"null".equals(out)) {
                return Integer.parseInt(out);
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static boolean writeDisconnectVibration(Context context, int value) {
        try {
            if (Settings.System.canWrite(context)) {
                return Settings.System.putInt(context.getContentResolver(), SYSTEM_KEY_VIBRATE_ON_DISCONNECT, value);
            }
        } catch (Throwable ignored) {
        }
        try {
            Process proc = new ProcessBuilder("su", "-c",
                    "settings put system " + SYSTEM_KEY_VIBRATE_ON_DISCONNECT + " " + value)
                    .redirectErrorStream(true).start();
            readSmallOutput(proc.getInputStream());
            return proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String readSmallOutput(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
