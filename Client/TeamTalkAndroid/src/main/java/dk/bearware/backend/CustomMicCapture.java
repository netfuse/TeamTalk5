package dk.bearware.backend;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.os.Build;
import android.util.Log;

import dk.bearware.AudioBlock;
import dk.bearware.StreamType;
import dk.bearware.TeamTalkBase;

/**
 * Custom 48 kHz stereo AudioRecord capture engine that bypasses legacy HFP/BT SCO
 * and feeds Bluetooth LE Audio binaural (TYPE_BLE_HEADSET) or configured phone mics
 * straight into TeamTalk 5 via insertAudioBlock(AudioBlock).
 */
public final class CustomMicCapture {
    private static final String TAG = "bearware-custommic";
    public static final int SAMPLE_RATE = 48000;
    public static final int CHANNELS = 2;
    private static final int CHUNK_FRAMES = 960; // 20 ms at 48 kHz

    private final Context context;
    private final BleAudioStatusHelper statusHelper;
    private Thread worker;
    private volatile boolean running = false;
    private volatile boolean txEnabled = false;
    private volatile boolean voxEnabled = false;
    private volatile boolean voxActive = false;
    private volatile int lastStreamId = 1;
    private volatile ZoomMicHelper.ZoomResult lastZoomResult;
    private volatile String activeDeviceLabel = "";

    public CustomMicCapture(Context context, BleAudioStatusHelper statusHelper) {
        this.context = context.getApplicationContext();
        this.statusHelper = statusHelper;
    }

    public boolean isRunning() { return running; }
    public boolean isTxEnabled() { return txEnabled; }
    public boolean isVoxEnabled() { return voxEnabled; }
    public boolean isVoxActive() { return voxActive; }
    public boolean isTransmitting() { return running && (txEnabled || voxActive); }
    public ZoomMicHelper.ZoomResult getLastZoomResult() { return lastZoomResult; }
    public String getActiveDeviceLabel() { return activeDeviceLabel; }

    public synchronized boolean start(TeamTalkBase ttclient, boolean enableTx, boolean enableVox,
                                      Runnable onVoxStateChanged) {
        txEnabled = enableTx;
        voxEnabled = enableVox;
        if (running) {
            return true;
        }
        if (ttclient == null) return false;

        running = true;
        final int streamId = ++lastStreamId;
        worker = new Thread(() -> runLoop(ttclient, streamId, onVoxStateChanged), "TTCustomMic");
        worker.start();
        return true;
    }

    public synchronized void updateModes(boolean enableTx, boolean enableVox) {
        this.txEnabled = enableTx;
        this.voxEnabled = enableVox;
        if (!enableTx && !enableVox) {
            stop();
        }
    }

    public synchronized void stop() {
        running = false;
        txEnabled = false;
        voxEnabled = false;
        voxActive = false;
        Thread t = worker;
        worker = null;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(600); } catch (InterruptedException ignored) {}
        }
    }

    @SuppressLint("MissingPermission")
    private void runLoop(TeamTalkBase ttclient, int streamId, Runnable onVoxStateChanged) {
        MicConfig cfg = new MicConfig(context);
        BleAudioStatusHelper.DeviceStatus st = statusHelper.query();

        String mode = cfg.getMicMode();
        AudioDeviceInfo preferred = null;
        boolean usingPhoneMic;

        if (MicConfig.MIC_PHONE.equals(mode)) {
            preferred = pickPhoneMic(st, cfg.getPhoneMicPos());
            usingPhoneMic = true;
        } else if (MicConfig.MIC_BUDS.equals(mode)) {
            if (st.bleInputDevice != null) {
                preferred = st.bleInputDevice;
                usingPhoneMic = false;
            } else {
                preferred = pickPhoneMic(st, cfg.getPhoneMicPos());
                usingPhoneMic = true;
            }
        } else {
            // AUTO: binaural with 2 LE Audio buds, otherwise phone mic with user config
            if (st.binauralReady && st.bleInputDevice != null) {
                preferred = st.bleInputDevice;
                usingPhoneMic = false;
            } else {
                preferred = pickPhoneMic(st, cfg.getPhoneMicPos());
                usingPhoneMic = true;
            }
        }

        StereoMixer mixer = new StereoMixer(
                cfg.getStereoPreset(), cfg.getPanLeft(), cfg.getPanRight(),
                cfg.getGainLeftDb(), cfg.getGainRightDb());

        AudioRecord ar = null;
        ZoomMicHelper zoomHelper = null;
        boolean sentAny = false;
        long voxHoldUntilMs = 0;

        try {
            if (usingPhoneMic && cfg.isZoomMicEnabled()) {
                zoomHelper = new ZoomMicHelper();
                lastZoomResult = zoomHelper.enable(context, cfg.getZoomDirection(), cfg.getZoomLevel());
            } else {
                lastZoomResult = null;
            }

            int chConfig = AudioFormat.CHANNEL_IN_STEREO;
            int enc = AudioFormat.ENCODING_PCM_16BIT;
            int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, chConfig, enc);
            int bufSize = Math.max(minBuf * 4, SAMPLE_RATE * CHANNELS * 2 / 5);

            ar = new AudioRecord.Builder()
                    .setAudioSource(cfg.getAudioSource())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(enc)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(chConfig)
                            .build())
                    .setBufferSizeInBytes(bufSize)
                    .build();

            if (preferred != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                boolean ok = ar.setPreferredDevice(preferred);
                Log.i(TAG, "setPreferredDevice(" + preferred.getProductName() + ") = " + ok);
            }

            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize");
                return;
            }

            ar.startRecording();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioDeviceInfo routed = ar.getRoutedDevice();
                activeDeviceLabel = routed != null ? routed.getProductName().toString() : "Default";
            }

            short[] pcm = new short[CHUNK_FRAMES * CHANNELS];
            byte[] raw = new byte[CHUNK_FRAMES * CHANNELS * 2];

            while (running) {
                int read = ar.read(pcm, 0, pcm.length);
                if (read <= 0) continue;
                int frames = read / CHANNELS;
                if (frames <= 0) continue;

                // Apply stereo routing / panning / gain (bit-exact bypass when Normal & 0 dB)
                mixer.processInPlace(pcm, frames);

                boolean shouldSend = txEnabled;
                if (voxEnabled && !txEnabled) {
                    double peak = 0;
                    for (int i = 0; i < frames * CHANNELS; i++) {
                        double a = Math.abs(pcm[i]) / 32768.0;
                        if (a > peak) peak = a;
                    }
                    // Map TeamTalk voice activation level (0..20) to normalized amplitude threshold
                    int voxLvl = ttclient.getVoiceActivationLevel();
                    double thresh = Math.max(0.005, (voxLvl / 20.0) * 0.25);
                    long now = System.currentTimeMillis();
                    if (peak >= thresh) {
                        voxHoldUntilMs = now + Math.max(300, ttclient.getVoiceActivationStopDelay());
                    }
                    boolean active = now < voxHoldUntilMs;
                    if (active != voxActive) {
                        voxActive = active;
                        if (onVoxStateChanged != null) onVoxStateChanged.run();
                    }
                    shouldSend = active;
                }

                if (!shouldSend) {
                    if (sentAny) {
                        ttclient.insertAudioBlock(null);
                        sentAny = false;
                    }
                    continue;
                }

                int byteLen = frames * CHANNELS * 2;
                byte[] outBytes = (byteLen == raw.length) ? raw : new byte[byteLen];
                for (int i = 0; i < frames * CHANNELS; i++) {
                    short s = pcm[i];
                    outBytes[i * 2] = (byte) (s & 0xFF);
                    outBytes[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
                }

                AudioBlock ab = new AudioBlock();
                ab.nStreamID = streamId;
                ab.nSampleRate = SAMPLE_RATE;
                ab.nChannels = CHANNELS;
                ab.lpRawAudio = outBytes;
                ab.nSamples = frames;
                ab.uStreamTypes = StreamType.STREAMTYPE_VOICE;

                if (!ttclient.insertAudioBlock(ab)) {
                    // Internal queue temporarily full — yield briefly
                    try { Thread.sleep(10); } catch (InterruptedException ignored) {}
                } else {
                    sentAny = true;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "CustomMicCapture error", t);
        } finally {
            if (sentAny) {
                try { ttclient.insertAudioBlock(null); } catch (Throwable ignored) {}
            }
            if (ar != null) {
                try { ar.stop(); } catch (Throwable ignored) {}
                try { ar.release(); } catch (Throwable ignored) {}
            }
            if (zoomHelper != null) {
                try { zoomHelper.release(); } catch (Throwable ignored) {}
            }
            running = false;
            voxActive = false;
        }
    }

    private static AudioDeviceInfo pickPhoneMic(BleAudioStatusHelper.DeviceStatus st, String pos) {
        if (MicConfig.PHONE_POS_BOTTOM.equals(pos) && st.phoneBottomMic != null) {
            return st.phoneBottomMic;
        }
        if (MicConfig.PHONE_POS_BACK.equals(pos) && st.phoneBackMic != null) {
            return st.phoneBackMic;
        }
        return null;
    }
}
