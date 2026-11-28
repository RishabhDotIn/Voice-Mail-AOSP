import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class DownlinkProbe {
    private static final int MODE_IN_CALL = 2;
    private static final int ENCODING_PCM_16BIT = 2;
    private static final int CHANNEL_IN_MONO = 16;
    private static final int AUDIO_RECORD_STATE_INITIALIZED = 1;
    private static final int RECORDSTATE_RECORDING = 3;

    private static volatile boolean stopRequested = false;

    public static void main(String[] args) {
        try {
            run(args);
            System.exit(0);
        } catch (Throwable error) {
            Throwable failure = error instanceof InvocationTargetException && error.getCause() != null
                    ? error.getCause() : error;
            failure.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        boolean preflightOnly = args.length == 0 || "--preflight".equals(args[0]);
        boolean streamMode = args.length >= 1 && "--stream".equals(args[0]);
        boolean recordCallMode = args.length >= 1 && "--record-call".equals(args[0]);
        boolean setRxMuteMode = args.length == 2 && "--set-rx-mute".equals(args[0]);

        Object shell = createShellContext(!streamMode);
        Class<?> contextClass = Class.forName("android.content.Context");
        Object audio = contextClass.getMethod("getSystemService", String.class).invoke(shell, "audio");
        ensureAudioManagerContext(audio, shell);

        Class<?> audioManagerClass = Class.forName("android.media.AudioManager");
        Method setParameters = audioManagerClass.getMethod("setParameters", String.class);

        if (setRxMuteMode) {
            boolean mute = "true".equalsIgnoreCase(args[1]) || "1".equals(args[1]);
            setParameters.invoke(audio, "SIM_CALL_DL_MUTE=" + (mute ? "true" : "false"));
            System.out.println("SIM_CALL_DL_MUTE=" + mute);
            return;
        }

        boolean interceptable = (Boolean) audioManagerClass
                .getMethod("isPstnCallAudioInterceptable")
                .invoke(audio);
        int mode = (Integer) audioManagerClass.getMethod("getMode").invoke(audio);
        boolean micMuted = (Boolean) audioManagerClass.getMethod("isMicrophoneMute").invoke(audio);

        Class<?> speechClass = Class.forName("android.speech.SpeechRecognizer");
        boolean onDeviceSpeech = (Boolean) speechClass
                .getMethod("isOnDeviceRecognitionAvailable", contextClass)
                .invoke(null, shell);

        if (preflightOnly) {
            System.out.println("CELLULAR_AUDIO_SUPPORTED=" + interceptable);
            System.out.println("AUDIO_MODE=" + mode);
            System.out.println("MIC_MUTED=" + micMuted);
            System.out.println("ON_DEVICE_SPEECH_AVAILABLE=" + onDeviceSpeech);
            return;
        }

        String outputPath;
        int seconds;
        String sourceArg;
        int[] candidateRates;
        boolean muteRxDuringCapture = false;

        if (streamMode) {
            if (args.length < 3 || args.length > 4) {
                throw new IllegalArgumentException(
                        "Usage: DownlinkProbe --stream <output.wav> <seconds> [--mute-rx]");
            }
            outputPath = args[1];
            seconds = Integer.parseInt(args[2]);
            sourceArg = "3";
            candidateRates = new int[]{16000, 8000};
            muteRxDuringCapture = args.length == 4 && "--mute-rx".equals(args[3]);
        } else if (recordCallMode) {
            if (args.length != 3) {
                throw new IllegalArgumentException(
                        "Usage: DownlinkProbe --record-call <output.wav> <seconds>");
            }
            outputPath = args[1];
            seconds = Integer.parseInt(args[2]);
            sourceArg = "4";
            candidateRates = new int[]{16000, 8000, 48000};
            muteRxDuringCapture = false;
        } else {
            if (args.length < 1 || args.length > 4) {
                throw new IllegalArgumentException(
                        "Usage: DownlinkProbe [--preflight | --set-rx-mute <true|false> | --stream <wav> <sec> | --record-call <wav> <sec> | <wav> [sec] [src] [rate]]");
            }
            outputPath = args[0];
            seconds = args.length >= 2 ? Integer.parseInt(args[1]) : 5;
            sourceArg = args.length >= 3 ? args[2] : "3";
            candidateRates = args.length >= 4
                    ? new int[]{Integer.parseInt(args[3])}
                    : new int[]{16000, 8000, 48000};
        }

        if (mode != MODE_IN_CALL) {
            throw new IllegalStateException("No active cellular voice call (AUDIO_MODE=" + mode + ").");
        }

        boolean quietLog = streamMode || recordCallMode;
        Object record = initAudioRecord(shell, audio, audioManagerClass, sourceArg, candidateRates, quietLog);
        if (record == null && recordCallMode) {
            // Fall back to cellular downlink if two-way VOICE_CALL (4) is restricted on carrier/codec
            record = initAudioRecord(shell, audio, audioManagerClass, "3", new int[]{16000, 8000}, true);
        }
        if (record == null) {
            throw new IllegalStateException("Could not initialize AudioRecord for mode=" + sourceArg);
        }

        Class<?> audioRecordClass = Class.forName("android.media.AudioRecord");
        Method startRecording = audioRecordClass.getMethod("startRecording");
        Method stop = audioRecordClass.getMethod("stop");
        Method release = audioRecordClass.getMethod("release");
        Method read = audioRecordClass.getMethod("read", byte[].class, int.class, int.class);
        Method getRecordingState = audioRecordClass.getMethod("getRecordingState");
        Method getRoutedDevice = audioRecordClass.getMethod("getRoutedDevice");
        Method getAudioSource = audioRecordClass.getMethod("getAudioSource");
        Method getChannelCount = audioRecordClass.getMethod("getChannelCount");
        Method getSampleRate = audioRecordClass.getMethod("getSampleRate");
        Class<?> deviceInfoClass = Class.forName("android.media.AudioDeviceInfo");
        Method deviceTypeMethod = deviceInfoClass.getMethod("getType");

        int actualRate = (Integer) getSampleRate.invoke(record);
        int channels = (Integer) getChannelCount.invoke(record);
        if (!streamMode && !recordCallMode) {
            System.out.println("RECORD_INITIALIZED=true");
            System.out.println("SAMPLE_RATE=" + actualRate);
            System.out.println("CHANNEL_COUNT=" + channels);
            System.out.println("AUDIO_SOURCE=" + getAudioSource.invoke(record));
        } else {
            System.err.println((recordCallMode ? "CALL_REC_START" : "STREAM_START")
                    + " source=" + getAudioSource.invoke(record)
                    + " rate=" + actualRate + " ch=" + channels);
            startStdinStopWatcher();
        }

        long peakAbs = 0;
        double sumSquares = 0;
        long totalSamples = 0;
        int totalBytes = 0;
        int routedType = -1;

        FileOutputStream pcmStdout = streamMode ? new FileOutputStream(FileDescriptor.out) : null;
        RandomAccessFile wavFile = new RandomAccessFile(outputPath, "rw");
        wavFile.setLength(0);
        wavFile.write(buildWavHeader(0, actualRate, channels, 16));

        try {
            if (muteRxDuringCapture) {
                setParameters.invoke(audio, "SIM_CALL_DL_MUTE=true");
            }
            startRecording.invoke(record);
            int recState = (Integer) getRecordingState.invoke(record);
            if (!streamMode) {
                System.out.println("RECORDING_STATE=" + recState);
            }
            if (recState != RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord did not enter RECORDSTATE_RECORDING (" + recState + ").");
            }

            byte[] buffer = new byte[1280]; // 40ms at 16kHz mono
            long deadlineNs = System.nanoTime() + seconds * 1_000_000_000L;
            while (!stopRequested && System.nanoTime() < deadlineNs) {
                int currentMode = (Integer) audioManagerClass.getMethod("getMode").invoke(audio);
                if (currentMode != MODE_IN_CALL) {
                    (streamMode ? System.err : System.out).println("CALL_ENDED_EARLY_MODE=" + currentMode);
                    break;
                }
                int count = (Integer) read.invoke(record, buffer, 0, buffer.length);
                if (count < 0) {
                    throw new IllegalStateException("AudioRecord.read returned " + count);
                }
                if (count == 0) {
                    Thread.sleep(10);
                    continue;
                }
                wavFile.write(buffer, 0, count);
                totalBytes += count;

                if (pcmStdout != null) {
                    try {
                        pcmStdout.write(buffer, 0, count);
                        pcmStdout.flush();
                    } catch (IOException pipeClosed) {
                        stopRequested = true;
                        break;
                    }
                }

                for (int i = 0; i + 1 < count; i += 2) {
                    int lo = buffer[i] & 0xFF;
                    int hi = buffer[i + 1];
                    int sample = (hi << 8) | lo;
                    long abs = sample < 0 ? -(long) sample : (long) sample;
                    if (abs > peakAbs) {
                        peakAbs = abs;
                    }
                    sumSquares += (double) sample * (double) sample;
                    totalSamples++;
                }
                if (routedType == -1) {
                    Object routed = getRoutedDevice.invoke(record);
                    if (routed != null) {
                        routedType = (Integer) deviceTypeMethod.invoke(routed);
                    }
                }
            }

            Object routed = getRoutedDevice.invoke(record);
            if (routed != null) {
                routedType = (Integer) deviceTypeMethod.invoke(routed);
            }
            stop.invoke(record);
        } finally {
            if (muteRxDuringCapture) {
                try {
                    setParameters.invoke(audio, "SIM_CALL_DL_MUTE=false");
                } catch (Throwable ignored) {
                }
            }
            try {
                wavFile.seek(0);
                wavFile.write(buildWavHeader(totalBytes, actualRate, channels, 16));
                wavFile.close();
            } catch (IOException ignored) {
            }
            release.invoke(record);
        }

        double rms = totalSamples > 0 ? Math.sqrt(sumSquares / totalSamples) : 0.0;
        java.io.PrintStream diag = (streamMode || recordCallMode) ? System.err : System.out;
        diag.println("ROUTED_DEVICE_TYPE=" + routedType);
        diag.println("PCM_BYTES_READ=" + totalBytes);
        diag.println("PEAK_ABS=" + peakAbs);
        diag.println(String.format("RMS=%.2f", rms));
        diag.println("WAV_SAVED=" + outputPath);
    }

    private static void startStdinStopWatcher() {
        Thread t = new Thread(() -> {
            try {
                byte[] b = new byte[64];
                while (!stopRequested) {
                    int n = System.in.read(b);
                    if (n <= 0) {
                        stopRequested = true;
                        break;
                    }
                    for (int i = 0; i < n; i++) {
                        if (b[i] == 'q' || b[i] == 'Q' || b[i] == '\n') {
                            stopRequested = true;
                            return;
                        }
                    }
                }
            } catch (IOException e) {
                stopRequested = true;
            }
        }, "stdin-stop-watcher");
        t.setDaemon(true);
        t.start();
    }

    private static Object initAudioRecord(Object shell, Object audio, Class<?> audioManagerClass,
                                          String sourceArg, int[] candidateRates, boolean quiet) throws Exception {
        Class<?> audioRecordClass = Class.forName("android.media.AudioRecord");
        Method getState = audioRecordClass.getMethod("getState");
        Class<?> contextClass = Class.forName("android.content.Context");

        if ("downlink_api".equals(sourceArg)) {
            Class<?> audioFormatClass = Class.forName("android.media.AudioFormat");
            Method getDownlinkRecord = audioManagerClass.getMethod(
                    "getCallDownlinkExtractionAudioRecord", audioFormatClass);
            for (int rate : candidateRates) {
                Object fmt = buildFormat(rate, ENCODING_PCM_16BIT, CHANNEL_IN_MONO);
                Object cand = getDownlinkRecord.invoke(audio, fmt);
                if (cand != null && (Integer) getState.invoke(cand) == AUDIO_RECORD_STATE_INITIALIZED) {
                    return cand;
                }
                if (cand != null) {
                    audioRecordClass.getMethod("release").invoke(cand);
                }
            }
            return null;
        }

        int audioSource = Integer.parseInt(sourceArg);
        Class<?> builderClass = Class.forName("android.media.AudioRecord$Builder");
        Class<?> formatClass = Class.forName("android.media.AudioFormat");
        Method getMinBuf = audioRecordClass.getMethod("getMinBufferSize", int.class, int.class, int.class);
        for (int rate : candidateRates) {
            try {
                int minBuf = (Integer) getMinBuf.invoke(null, rate, CHANNEL_IN_MONO, ENCODING_PCM_16BIT);
                int bufSize = Math.max(minBuf * 2, rate * 2 / 5);
                Object fmt = buildFormat(rate, ENCODING_PCM_16BIT, CHANNEL_IN_MONO);
                Object b = builderClass.getConstructor().newInstance();
                builderClass.getMethod("setContext", contextClass).invoke(b, shell);
                builderClass.getMethod("setAudioSource", int.class).invoke(b, audioSource);
                builderClass.getMethod("setAudioFormat", formatClass).invoke(b, fmt);
                builderClass.getMethod("setBufferSizeInBytes", int.class).invoke(b, bufSize);
                Object cand = builderClass.getMethod("build").invoke(b);
                int state = (Integer) getState.invoke(cand);
                if (!quiet) {
                    System.out.println("SOURCE_" + audioSource + "_RATE_" + rate + "_STATE=" + state);
                }
                if (state == AUDIO_RECORD_STATE_INITIALIZED) {
                    return cand;
                }
                audioRecordClass.getMethod("release").invoke(cand);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                (quiet ? System.err : System.out).println("SOURCE_" + audioSource + "_RATE_" + rate
                        + "_ERR=" + cause.getClass().getName() + ": " + cause.getMessage());
            }
        }
        return null;
    }

    private static Object createShellContext(boolean logAttr) throws Exception {
        Class<?> looper = Class.forName("android.os.Looper");
        if (looper.getMethod("getMainLooper").invoke(null) == null) {
            looper.getMethod("prepareMainLooper").invoke(null);
        }
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Object system = activityThread.getMethod("getSystemContext").invoke(thread);
        Class<?> context = Class.forName("android.content.Context");
        Object shell = context.getMethod("createPackageContext", String.class, int.class)
                .invoke(system, "com.android.shell", 0);
        Class<?> contextImpl = Class.forName("android.app.ContextImpl");
        Class<?> appInfoClass = Class.forName("android.content.pm.ApplicationInfo");
        Class<?> compatClass = Class.forName("android.content.res.CompatibilityInfo");
        Object appInfo = context.getMethod("getApplicationInfo").invoke(shell);
        Object compat = compatClass.getField("DEFAULT_COMPATIBILITY_INFO").get(null);
        Class<?> loadedApkClass = Class.forName("android.app.LoadedApk");
        Object loadedApk = activityThread.getMethod("getPackageInfo", appInfoClass, compatClass, int.class)
                .invoke(thread, appInfo, compat, 0);
        Method createAppContext = contextImpl.getDeclaredMethod("createAppContext", activityThread, loadedApkClass);
        createAppContext.setAccessible(true);
        shell = createAppContext.invoke(null, thread, loadedApk);

        Method makeApp = loadedApkClass.getDeclaredMethod(
                "makeApplication", boolean.class, Class.forName("android.app.Instrumentation"));
        makeApp.setAccessible(true);
        Object shellApp = makeApp.invoke(loadedApk, false, null);
        Field initialAppField = activityThread.getDeclaredField("mInitialApplication");
        initialAppField.setAccessible(true);
        initialAppField.set(thread, shellApp);

        if (logAttr) {
            Object source = context.getMethod("getAttributionSource").invoke(shell);
            String attributionPackage = (String) source.getClass().getMethod("getPackageName").invoke(source);
            System.out.println("ATTRIBUTION_PACKAGE=" + attributionPackage);
        }
        return shell;
    }

    private static void ensureAudioManagerContext(Object audio, Object shell) {
        try {
            Field appCtxField = audio.getClass().getDeclaredField("mApplicationContext");
            appCtxField.setAccessible(true);
            if (appCtxField.get(audio) == null) {
                Object shellAppCtx = shell.getClass().getMethod("getApplicationContext").invoke(shell);
                appCtxField.set(audio, shellAppCtx != null ? shellAppCtx : shell);
            }
            Field origCtxField = audio.getClass().getDeclaredField("mOriginalContext");
            origCtxField.setAccessible(true);
            origCtxField.set(audio, shell);
        } catch (Throwable ignored) {
        }
    }

    private static Object buildFormat(int sampleRate, int encoding, int channelMask) throws Exception {
        Class<?> formatBuilder = Class.forName("android.media.AudioFormat$Builder");
        Object builder = formatBuilder.getConstructor().newInstance();
        formatBuilder.getMethod("setSampleRate", int.class).invoke(builder, sampleRate);
        formatBuilder.getMethod("setEncoding", int.class).invoke(builder, encoding);
        formatBuilder.getMethod("setChannelMask", int.class).invoke(builder, channelMask);
        return formatBuilder.getMethod("build").invoke(builder);
    }

    private static byte[] buildWavHeader(int dataBytes, int sampleRate, int channels, int bitsPerSample) {
        int byteRate = sampleRate * channels * (bitsPerSample / 8);
        int blockAlign = channels * (bitsPerSample / 8);
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put(new byte[] {'R', 'I', 'F', 'F'});
        header.putInt(36 + dataBytes);
        header.put(new byte[] {'W', 'A', 'V', 'E'});
        header.put(new byte[] {'f', 'm', 't', ' '});
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) channels);
        header.putInt(sampleRate);
        header.putInt(byteRate);
        header.putShort((short) blockAlign);
        header.putShort((short) bitsPerSample);
        header.put(new byte[] {'d', 'a', 't', 'a'});
        header.putInt(dataBytes);
        return header.array();
    }
}
