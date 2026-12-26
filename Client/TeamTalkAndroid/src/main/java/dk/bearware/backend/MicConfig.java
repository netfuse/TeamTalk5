package dk.bearware.backend;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaRecorder;
import android.preference.PreferenceManager;

public final class MicConfig {
    public static final String PREF_CUSTOM_ENGINE = "mic_cfg_custom_engine";
    public static final String PREF_MIC_MODE = "mic_cfg_mode";
    public static final String PREF_AUDIO_SOURCE = "mic_cfg_audio_source";
    public static final String PREF_PHONE_POS = "mic_cfg_phone_pos";
    public static final String PREF_ZOOM_ENABLED = "mic_cfg_zoom_enabled";
    public static final String PREF_ZOOM_DIR = "mic_cfg_zoom_dir";
    public static final String PREF_ZOOM_LEVEL = "mic_cfg_zoom_level";
    public static final String PREF_STEREO_PRESET = "mic_cfg_stereo_preset";
    public static final String PREF_PAN_LEFT = "mic_cfg_pan_left";
    public static final String PREF_PAN_RIGHT = "mic_cfg_pan_right";
    public static final String PREF_GAIN_LEFT_DB = "mic_cfg_gain_left_db";
    public static final String PREF_GAIN_RIGHT_DB = "mic_cfg_gain_right_db";

    public static final String MIC_AUTO = "AUTO";
    public static final String MIC_BUDS = "BUDS";
    public static final String MIC_PHONE = "PHONE";
    public static final String[] MIC_MODES = { MIC_AUTO, MIC_BUDS, MIC_PHONE };

    public static final int[] AUDIO_SOURCES = {
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.DEFAULT
    };

    public static final String PHONE_POS_DEFAULT = "DEFAULT";
    public static final String PHONE_POS_BOTTOM = "BOTTOM";
    public static final String PHONE_POS_BACK = "BACK";
    public static final String[] PHONE_POSITIONS = {
            PHONE_POS_DEFAULT, PHONE_POS_BOTTOM, PHONE_POS_BACK
    };

    public static final int ZOOM_DIR_REAR = 1;
    public static final int ZOOM_DIR_FRONT = 0;
    public static final int[] ZOOM_DIRS = { ZOOM_DIR_REAR, ZOOM_DIR_FRONT };

    public static final String PRESET_NORMAL = "NORMAL";
    public static final String PRESET_SWAP = "SWAP";
    public static final String PRESET_MONO = "MONO";
    public static final String PRESET_LEFT_ONLY = "LEFT_ONLY";
    public static final String PRESET_RIGHT_ONLY = "RIGHT_ONLY";
    public static final String PRESET_CUSTOM = "CUSTOM";
    public static final String[] STEREO_PRESETS = {
            PRESET_NORMAL, PRESET_SWAP, PRESET_MONO,
            PRESET_LEFT_ONLY, PRESET_RIGHT_ONLY, PRESET_CUSTOM
    };

    private final SharedPreferences prefs;

    public MicConfig(Context ctx) {
        this.prefs = PreferenceManager.getDefaultSharedPreferences(ctx.getApplicationContext());
    }

    public boolean isCustomEngineEnabled() { return prefs.getBoolean(PREF_CUSTOM_ENGINE, true); }
    public void setCustomEngineEnabled(boolean v) { prefs.edit().putBoolean(PREF_CUSTOM_ENGINE, v).apply(); }

    public String getMicMode() { return prefs.getString(PREF_MIC_MODE, MIC_AUTO); }
    public void setMicMode(String v) { prefs.edit().putString(PREF_MIC_MODE, v).apply(); }

    public int getAudioSource() { return prefs.getInt(PREF_AUDIO_SOURCE, MediaRecorder.AudioSource.CAMCORDER); }
    public void setAudioSource(int v) { prefs.edit().putInt(PREF_AUDIO_SOURCE, v).apply(); }

    public String getPhoneMicPos() { return prefs.getString(PREF_PHONE_POS, PHONE_POS_DEFAULT); }
    public void setPhoneMicPos(String v) { prefs.edit().putString(PREF_PHONE_POS, v).apply(); }

    public boolean isZoomMicEnabled() { return prefs.getBoolean(PREF_ZOOM_ENABLED, false); }
    public void setZoomMicEnabled(boolean v) { prefs.edit().putBoolean(PREF_ZOOM_ENABLED, v).apply(); }

    public int getZoomDirection() { return prefs.getInt(PREF_ZOOM_DIR, ZOOM_DIR_REAR); }
    public void setZoomDirection(int v) { prefs.edit().putInt(PREF_ZOOM_DIR, v).apply(); }

    public int getZoomLevel() { return prefs.getInt(PREF_ZOOM_LEVEL, 5); }
    public void setZoomLevel(int v) { prefs.edit().putInt(PREF_ZOOM_LEVEL, clamp(v, 1, 10)).apply(); }

    public String getStereoPreset() { return prefs.getString(PREF_STEREO_PRESET, PRESET_NORMAL); }
    public void setStereoPreset(String v) { prefs.edit().putString(PREF_STEREO_PRESET, v).apply(); }

    public int getPanLeft() { return prefs.getInt(PREF_PAN_LEFT, -100); }
    public void setPanLeft(int v) { prefs.edit().putInt(PREF_PAN_LEFT, clamp(v, -100, 100)).apply(); }

    public int getPanRight() { return prefs.getInt(PREF_PAN_RIGHT, 100); }
    public void setPanRight(int v) { prefs.edit().putInt(PREF_PAN_RIGHT, clamp(v, -100, 100)).apply(); }

    public int getGainLeftDb() { return prefs.getInt(PREF_GAIN_LEFT_DB, 0); }
    public void setGainLeftDb(int v) { prefs.edit().putInt(PREF_GAIN_LEFT_DB, clamp(v, -12, 12)).apply(); }

    public int getGainRightDb() { return prefs.getInt(PREF_GAIN_RIGHT_DB, 0); }
    public void setGainRightDb(int v) { prefs.edit().putInt(PREF_GAIN_RIGHT_DB, clamp(v, -12, 12)).apply(); }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static int indexOf(String[] arr, String val) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].equals(val)) return i;
        }
        return 0;
    }

    public static int indexOf(int[] arr, int val) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == val) return i;
        }
        return 0;
    }

    public static String sourceShortName(int source) {
        switch (source) {
            case MediaRecorder.AudioSource.CAMCORDER: return "CAMCORDER";
            case MediaRecorder.AudioSource.UNPROCESSED: return "UNPROCESSED";
            case MediaRecorder.AudioSource.MIC: return "MIC";
            case MediaRecorder.AudioSource.VOICE_RECOGNITION: return "VOICE_RECOGNITION";
            default: return "DEFAULT";
        }
    }
}
