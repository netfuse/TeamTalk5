package dk.bearware.backend;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothLeAudio;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.List;

import dk.bearware.data.Permissions;

public final class BleAudioStatusHelper {

    public static final class DeviceStatus {
        public final int connectedBudsCount;
        public final boolean binauralReady;
        public final boolean cisConnected;
        public final String budsName;
        public final AudioDeviceInfo bleInputDevice;
        public final AudioDeviceInfo phoneBottomMic;
        public final AudioDeviceInfo phoneBackMic;

        DeviceStatus(int connectedBudsCount, boolean binauralReady, boolean cisConnected,
                     String budsName, AudioDeviceInfo bleInputDevice,
                     AudioDeviceInfo phoneBottomMic, AudioDeviceInfo phoneBackMic) {
            this.connectedBudsCount = connectedBudsCount;
            this.binauralReady = binauralReady;
            this.cisConnected = cisConnected;
            this.budsName = budsName;
            this.bleInputDevice = bleInputDevice;
            this.phoneBottomMic = phoneBottomMic;
            this.phoneBackMic = phoneBackMic;
        }
    }

    private final Context context;
    private final AudioManager audioManager;
    private BluetoothLeAudio leAudioProxy;
    private volatile Runnable onChanged;

    public BleAudioStatusHelper(Context context) {
        this.context = context.getApplicationContext();
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        connectProxy();
    }

    public void setOnChangedListener(Runnable listener) {
        this.onChanged = listener;
    }

    public void connectProxy() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        try {
            if (!Permissions.BLUETOOTH.isGranted(context)) return;
            BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm == null) return;
            BluetoothAdapter adapter = bm.getAdapter();
            if (adapter == null || !adapter.isEnabled() || leAudioProxy != null) return;

            adapter.getProfileProxy(context, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (profile == BluetoothProfile.LE_AUDIO && proxy instanceof BluetoothLeAudio) {
                        leAudioProxy = (BluetoothLeAudio) proxy;
                        Runnable r = onChanged;
                        if (r != null) r.run();
                    }
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    if (profile == BluetoothProfile.LE_AUDIO) {
                        leAudioProxy = null;
                        Runnable r = onChanged;
                        if (r != null) r.run();
                    }
                }
            }, BluetoothProfile.LE_AUDIO);
        } catch (Throwable ignored) {}
    }

    public void close() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        try {
            if (leAudioProxy != null) {
                BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
                if (bm != null && bm.getAdapter() != null) {
                    bm.getAdapter().closeProfileProxy(BluetoothProfile.LE_AUDIO, leAudioProxy);
                }
                leAudioProxy = null;
            }
        } catch (Throwable ignored) {}
    }

    public DeviceStatus query() {
        AudioDeviceInfo ble = null;
        AudioDeviceInfo bottom = null;
        AudioDeviceInfo back = null;

        if (audioManager != null) {
            AudioDeviceInfo[] inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS);
            for (AudioDeviceInfo d : inputs) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET && ble == null) {
                    ble = d;
                } else if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        String addr = d.getAddress();
                        if ("bottom".equalsIgnoreCase(addr)) bottom = d;
                        else if ("back".equalsIgnoreCase(addr)) back = d;
                    }
                }
            }
        }

        int count = 0;
        boolean binauralReady = false;
        boolean cis = false;
        String name = (ble != null && ble.getProductName() != null) ? ble.getProductName().toString() : "";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && Permissions.BLUETOOTH.isGranted(context)
                && leAudioProxy != null) {
            try {
                List<BluetoothDevice> devs = leAudioProxy.getConnectedDevices();
                count = devs.size();
                for (BluetoothDevice bd : devs) {
                    if (name.isEmpty()) {
                        String bn = bd.getName();
                        if (bn != null) name = bn;
                    }
                    if (invokeBool(leAudioProxy, "semIsBinauralRecordingReady", bd)) binauralReady = true;
                    if (invokeBool(leAudioProxy, "semIsCisConnected", bd)) cis = true;
                }
            } catch (Throwable ignored) {}
        }

        if (ble != null && count == 0) count = 1;
        boolean twoReady = (ble != null) && (binauralReady || count >= 2);
        return new DeviceStatus(count, twoReady, cis, name, ble, bottom, back);
    }

    private static boolean invokeBool(Object target, String methodName, BluetoothDevice bd) {
        try {
            Method m = target.getClass().getMethod(methodName, BluetoothDevice.class);
            return Boolean.TRUE.equals(m.invoke(target, bd));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
