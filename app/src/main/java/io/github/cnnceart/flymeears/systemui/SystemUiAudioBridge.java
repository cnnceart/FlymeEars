package io.github.cnnceart.flymeears.systemui;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import io.github.cnnceart.flymeears.ipc.BrokerContract;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import io.github.cnnceart.flymeears.ipc.BrokerClient;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes Bluetooth profile connect/disconnect inside SystemUI, where the hidden profile APIs
 * are reachable. The module process only enqueues actions through the broker provider and is
 * woken by a dedicated action notification; a slow fallback poll covers a lost notification.
 */
final class SystemUiAudioBridge {
    private static final String TAG = "FlymeEars";
    private static final int MSG_DRAIN = 1;
    private static final long FALLBACK_POLL_MS = 5_000L;
    private static final long ACTION_TIMEOUT_MS = 3_000L;
    private static final int LE_AUDIO_PROFILE = 22;
    private static final int[] PROFILES = {
            BluetoothProfile.A2DP, BluetoothProfile.HEADSET, LE_AUDIO_PROFILE};

    private static volatile SystemUiAudioBridge instance;

    private final Context context;
    private final BrokerClient client;
    private final Handler handler;
    private final ContentObserver observer;

    private SystemUiAudioBridge(Context context) {
        this.context = context.getApplicationContext();
        String authority = MeizuBrokerBridge.MODULE_PACKAGE
                + MeizuBrokerBridge.BROKER_AUTHORITY_SUFFIX;
        this.client = new BrokerClient(this.context, authority);
        HandlerThread thread = new HandlerThread("FlymeEars-audio-bridge");
        thread.start();
        this.handler = new Handler(thread.getLooper(), message -> {
            if (message.what == MSG_DRAIN) {
                drain();
                return true;
            }
            return false;
        });
        this.observer = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange) { requestDrain(); }
            @Override public void onChange(boolean selfChange, Uri uri) { requestDrain(); }
        };
        try {
            this.context.getContentResolver().registerContentObserver(
                    BrokerContract.audioActionsUri(MeizuBrokerBridge.MODULE_PACKAGE), true, observer);
        } catch (Throwable error) {
            Log.w(TAG, "audio bridge: 注册观察者失败", error);
        }
    }

    static void start(Context context) {
        if (instance == null) {
            synchronized (SystemUiAudioBridge.class) {
                if (instance == null) {
                    SystemUiAudioBridge created = new SystemUiAudioBridge(context);
                    instance = created;
                    created.requestDrain();
                }
            }
        }
    }

    private void requestDrain() {
        handler.removeMessages(MSG_DRAIN);
        handler.sendEmptyMessage(MSG_DRAIN);
    }

    private void scheduleFallback() {
        handler.removeMessages(MSG_DRAIN);
        handler.sendEmptyMessageDelayed(MSG_DRAIN, FALLBACK_POLL_MS);
    }

    private void drain() {
        try {
            List<String[]> actions = client.pollAudioActions();
            for (String[] action : actions) {
                if (action == null || action.length < 3) continue;
                boolean ok = execute(action[1], action[2]);
                client.reportAudioAction(action[0], ok);
            }
        } catch (Throwable error) {
            Log.w(TAG, "audio bridge: 处理动作失败", error);
        } finally {
            scheduleFallback();
        }
    }

    private boolean execute(String address, String action) {
        if (address == null) return false;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return false;
        final BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(address);
        } catch (Throwable error) {
            return false;
        }
        final boolean connect = "connect".equals(action);
        final CountDownLatch latch = new CountDownLatch(PROFILES.length);
        final AtomicBoolean a2dpAccepted = new AtomicBoolean(false);
        final List<Object[]> proxies = new ArrayList<>();
        for (final int profile : PROFILES) {
            try {
                boolean requested = adapter.getProfileProxy(context,
                        new BluetoothProfile.ServiceListener() {
                            @Override public void onServiceConnected(int id, BluetoothProfile proxy) {
                                synchronized (proxies) { proxies.add(new Object[]{id, proxy}); }
                                try {
                                    Method method = proxy.getClass().getMethod(
                                            connect ? "connect" : "disconnect",
                                            BluetoothDevice.class);
                                    method.setAccessible(true);
                                    method.invoke(proxy, device);
                                    if (id == BluetoothProfile.A2DP) a2dpAccepted.set(true);
                                } catch (Throwable error) {
                                    Log.w(TAG, "audio bridge: profile " + id + " " + action
                                            + " 失败", error);
                                } finally {
                                    latch.countDown();
                                }
                            }

                            @Override public void onServiceDisconnected(int profile) { }
                        }, profile);
                if (!requested) latch.countDown();
            } catch (Throwable error) {
                latch.countDown();
            }
        }
        try {
            latch.await(ACTION_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        // Release the proxies a moment later so a pending request is not cancelled by closing
        // the only client of the profile.
        try {
            Thread.sleep(300L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        synchronized (proxies) {
            for (Object[] entry : proxies) {
                try {
                    adapter.closeProfileProxy((Integer) entry[0], (BluetoothProfile) entry[1]);
                } catch (Throwable ignored) { }
            }
            proxies.clear();
        }
        return a2dpAccepted.get();
    }
}
