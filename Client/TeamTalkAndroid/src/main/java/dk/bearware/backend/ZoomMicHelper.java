package dk.bearware.backend;

import android.content.Context;
import android.media.AudioManager;
import android.util.Log;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public final class ZoomMicHelper {
    private static final String TAG = "bearware-zoom";

    public static final class ZoomResult {
        public final boolean supported;
        public final boolean active;
        public final boolean blockedByPermission;
        public final String detail;

        public ZoomResult(boolean supported, boolean active, boolean blockedByPermission, String detail) {
            this.supported = supported;
            this.active = active;
            this.blockedByPermission = blockedByPermission;
            this.detail = detail;
        }
    }

    private Object managerInstance;
    private Class<?> managerClass;
    private boolean enabledByUs = false;

    public ZoomResult checkSupport() {
        try {
            Class<?> cls = Class.forName("com.samsung.android.camera.mic.SemMultiMicManager");
            Method isSup = cls.getMethod("isSupported", int.class);
            boolean ok = Boolean.TRUE.equals(isSup.invoke(null, 0));
            return new ZoomResult(ok, false, false, ok ? "supported" : "unsupported");
        } catch (Throwable t) {
            return new ZoomResult(false, false, false, t.getClass().getSimpleName());
        }
    }

    public ZoomResult enable(Context ctx, int soundLocation, int zoomLevel1to10) {
        try {
            managerClass = Class.forName("com.samsung.android.camera.mic.SemMultiMicManager");
            Method isSup = managerClass.getMethod("isSupported", int.class);
            boolean ok = Boolean.TRUE.equals(isSup.invoke(null, 0));
            if (!ok) {
                return new ZoomResult(false, false, false, "unsupported");
            }

            Method getInst = managerClass.getMethod("getInstance");
            managerInstance = getInst.invoke(null);
            if (managerInstance == null) {
                return new ZoomResult(false, false, false, "null instance");
            }

            Method init = managerClass.getMethod("initialize", int.class, int.class, float.class, float.class);
            init.invoke(managerInstance, soundLocation, 0, 10.0f, 1.0f);

            Method setMode = managerClass.getMethod("setMode", int.class);
            boolean modeOk = Boolean.TRUE.equals(setMode.invoke(managerInstance, 0));

            Method setEnabled = managerClass.getMethod("setEnabled", boolean.class);
            setEnabled.invoke(managerInstance, true);

            Method setZoom = managerClass.getMethod("setAudioZoomLevel", float.class);
            setZoom.invoke(managerInstance, (float) zoomLevel1to10);

            enabledByUs = true;
            if (!modeOk) {
                try {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        am.setParameters("l_multi_mic_key;audio_focus_enable=1;zoom_level=" + zoomLevel1to10 + ";camera_direction=" + soundLocation);
                    }
                } catch (Throwable ignored) {}
                return new ZoomResult(true, false, true, "setMode returned false (system permission)");
            }
            return new ZoomResult(true, true, false, "ok");
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
            boolean perm = cause instanceof SecurityException;
            Log.w(TAG, "ZoomMic failed: " + cause);
            return new ZoomResult(true, false, perm, cause.getMessage());
        } catch (Throwable t) {
            boolean perm = t instanceof SecurityException;
            Log.w(TAG, "ZoomMic error: " + t);
            return new ZoomResult(false, false, perm, t.getMessage());
        }
    }

    public void release() {
        if (managerInstance != null && managerClass != null && enabledByUs) {
            try {
                Method setEnabled = managerClass.getMethod("setEnabled", boolean.class);
                setEnabled.invoke(managerInstance, false);
            } catch (Throwable ignored) {}
            try {
                Method rel = managerClass.getMethod("release");
                rel.invoke(managerInstance);
            } catch (Throwable ignored) {}
        }
        enabledByUs = false;
        managerInstance = null;
    }
}
