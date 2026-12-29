package io.github.cnnceart.flymeears.runtime;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.SystemFacts;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Publishes only Bluetooth audio devices and their real A2DP/LE connection facts to the broker. */
public final class AndroidFactSource {
    private final Context context;
    private final Broker broker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object refreshLock = new Object();
    private final AtomicBoolean refreshScheduled = new AtomicBoolean();
    private final Runnable refreshRunnable = () -> {
        refreshScheduled.set(false);
        refreshNow();
    };
    private AudioManager audioManager;
    private AudioDeviceCallback callback;
    private BroadcastReceiver receiver;
    private volatile boolean started;

    public AndroidFactSource(Context context, Broker broker) {
        this.context = context.getApplicationContext();
        this.broker = broker;
    }

    public void start() {
        if (started) return;
        audioManager = context.getSystemService(AudioManager.class);
        if (audioManager == null) return;
        callback = new AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { scheduleRefresh(); }
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { scheduleRefresh(); }
        };
        audioManager.registerAudioDeviceCallback(callback, main);
        registerBondReceiver();
        started = true;
        refreshNow();
    }

    public void stop() {
        if (!started) return;
        started = false;
        main.removeCallbacks(refreshRunnable);
        refreshScheduled.set(false);
        if (audioManager != null && callback != null) {
            try { audioManager.unregisterAudioDeviceCallback(callback); } catch (Throwable ignored) { }
        }
        callback = null;
        if (receiver != null) {
            try { context.unregisterReceiver(receiver); } catch (Throwable ignored) { }
        }
        receiver = null;
    }

    /** Coalesces bursty Bluetooth/audio callbacks onto the main looper. */
    public void scheduleRefresh() {
        if (!started) return;
        if (refreshScheduled.compareAndSet(false, true)) main.post(refreshRunnable);
    }

    /** Explicit bounded refresh for first-run permission grants and user-triggered rescans. */
    public void refreshNow() {
        if (!started) return;
        synchronized (refreshLock) {
            if (!started) return;
            publishCurrentDevices();
        }
    }

    private void registerBondReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) { scheduleRefresh(); }
        };
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
        } catch (Throwable error) {
            receiver = null;
        }
    }

    /** Publishes current audio devices only; never arbitrary devices. */
    @SuppressLint("MissingPermission")
    private void publishCurrentDevices() {
        if (!started) return;
        BluetoothAdapter adapter;
        try { adapter = BluetoothAdapter.getDefaultAdapter(); } catch (Throwable error) { return; }
        Map<String, String> names = new LinkedHashMap<>();
        Set<String> bonded = new LinkedHashSet<>();
        if (adapter != null) {
            try {
                for (BluetoothDevice device : adapter.getBondedDevices()) {
                    if (!isHeadphoneLike(device)) continue;
                    String address = device.getAddress();
                    if (address == null) continue;
                    bonded.add(address);
                    names.put(address, safeName(device, null));
                }
            } catch (Throwable ignored) { }
        }
        Set<String> connected = new LinkedHashSet<>();
        if (audioManager != null) {
            try {
                for (AudioDeviceInfo output : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                    int type = output.getType();
                    if (type != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            && type != AudioDeviceInfo.TYPE_BLE_HEADSET) continue;
                    String address = output.getAddress();
                    if (address == null || !looksLikeMac(address)) continue;
                    if (adapter != null && !isConnectedHeadphoneLike(adapter, address)) continue;
                    connected.add(address);
                    names.put(address, safeName(null, output));
                }
            } catch (Throwable ignored) { }
        }
        Set<String> all = new LinkedHashSet<>(bonded);
        all.addAll(connected);
        for (String address : all) {
            try {
                DeviceId id = DeviceId.bluetooth(address);
                broker.onSystemFacts(new SystemFacts(id, bonded.contains(address),
                        connected.contains(address), false, names.get(address), Collections.emptySet()));
            } catch (IllegalArgumentException ignored) {
                // Non-classic transport addresses are outside the current BR/EDR scope.
            }
        }
    }

    /**
     * Only headphones/headsets enter the generic baseline. Car kits, speakers and phones also
     * expose A2DP but are not earphones; they must not pollute the Meizu earphone device list.
     */
    @SuppressLint("MissingPermission")
    private static boolean isHeadphoneLike(BluetoothDevice device) {
        try {
            BluetoothClass bluetoothClass = device.getBluetoothClass();
            if (bluetoothClass == null
                    || bluetoothClass.getMajorDeviceClass() != BluetoothClass.Device.Major.AUDIO_VIDEO) {
                return false;
            }
            int minor = bluetoothClass.getDeviceClass() & 0xFF;
            return minor == 0x04  // wearable headset
                    || minor == 0x08  // handsfree / mono headset
                    || minor == 0x18  // headphones
                    || minor == 0x24; // hi-fi audio headphone
        } catch (Throwable error) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private static boolean isConnectedHeadphoneLike(BluetoothAdapter adapter, String address) {
        try {
            BluetoothDevice device = adapter.getRemoteDevice(address);
            BluetoothClass bluetoothClass = device.getBluetoothClass();
            if (bluetoothClass == null) return true;
            int major = bluetoothClass.getMajorDeviceClass();
            if (major != BluetoothClass.Device.Major.AUDIO_VIDEO) return true; // BLE audio buds often report UNCATEGORIZED
            return isHeadphoneLike(device);
        } catch (Throwable error) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private static String safeName(BluetoothDevice device, AudioDeviceInfo output) {
        if (device != null) {
            try {
                String name = device.getName();
                if (name != null && !name.isEmpty()) return name;
            } catch (Throwable ignored) { }
        }
        if (output != null) {
            try {
                CharSequence product = output.getProductName();
                if (product != null && product.length() > 0) return product.toString();
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private static boolean looksLikeMac(String address) {
        return address.matches("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}");
    }
}
