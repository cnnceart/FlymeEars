package io.github.cnnceart.flymeears.systemui;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.cnnceart.flymeears.popup.PopupLauncher;
import io.github.cnnceart.flymeears.popup.PopupLauncher.Appearance;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * SystemUI edge for host-v2: binds the module broker and raises the native popup once per
 * connection epoch. It owns no transport and never synthesizes connection state.
 */
public final class BrokerSystemUiSession implements MeizuBrokerBridge.Listener {
    private static final String TAG = "FlymeEars";
    private static final String OPPO_ADAPTER_ID = "oppo-enco";
    private static final String GENERIC_ADAPTER_ID = "generic-audio";
    private static volatile BrokerSystemUiSession instance;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MeizuBrokerBridge bridge;
    private final Map<String, Long> shownEpochs = new HashMap<>();
    private volatile String lastPopupAddress;

    private BrokerSystemUiSession(Context context) {
        this.context = context.getApplicationContext();
        this.bridge = new MeizuBrokerBridge(this.context, MeizuBrokerBridge.MODULE_PACKAGE,
                io.github.cnnceart.flymeears.host.HostUiSupport.full(),
                MeizuBrokerBridge.DEFAULT_TTL_MILLIS);
        this.bridge.addListener(this);
        this.bridge.connect();
    }

    public static void start(Context context) {
        if (instance == null) {
            synchronized (BrokerSystemUiSession.class) {
                if (instance == null) instance = new BrokerSystemUiSession(context);
            }
        }
        SystemUiAudioBridge.start(context);
        scheduleVisibilityCheck();
    }

    private static void scheduleVisibilityCheck() {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                BrokerSystemUiSession current = instance;
                if (current == null || current.bridge.isConnected()) return;
                Log.e(TAG, "popup-v2: 无法连接模块 Broker，请用 adb install -r -g --force-queryable 重装");
            } catch (Throwable ignored) { }
        }, 8_000L);
    }

    public static BrokerSystemUiSession current() {
        return instance;
    }

    public MeizuBrokerBridge bridge() {
        return bridge;
    }

    /** Device address whose state should back the SystemUI earphone card, or null when none. */
    public String cardDeviceAddress() {
        String preferred = lastPopupAddress;
        if (preferred != null) {
            DeviceSnapshot snap = bridge.snapshot(DeviceId.bluetooth(preferred));
            if (snap != null && isConnectedProjected(snap)) return preferred;
        }
        for (DeviceSnapshot snapshot : bridge.snapshots()) {
            if (isConnectedProjected(snapshot)) return snapshot.id().address();
        }
        return null;
    }

    private boolean isConnectedProjected(DeviceSnapshot snapshot) {
        MeizuProjection projection = bridge.project(snapshot.id(), bridge.optIn(snapshot.id()));
        if (projection == null) return false;
        ConnectionState state = projection.connection();
        return state == ConnectionState.READY || state == ConnectionState.AUDIO_CONNECTED
                || state == ConnectionState.PROTOCOL_CONNECTING
                || state == ConnectionState.RECONNECTING;
    }

    @Override
    public void onSnapshot(DeviceSnapshot snapshot) {
        try {
            handleSnapshot(snapshot);
        } catch (Throwable error) {
            Log.w(TAG, "popup-v2: 处理快照失败", error);
        }
    }

    private void handleSnapshot(DeviceSnapshot snapshot) {
        if (snapshot == null) return;
        String adapterId = snapshot.identity().adapterId();
        final Appearance appearance;
        if (OPPO_ADAPTER_ID.equals(adapterId)) appearance = Appearance.OPPO_ENCO;
        else if (GENERIC_ADAPTER_ID.equals(adapterId)) appearance = Appearance.GENERIC;
        else return;
        MeizuProjection projection = bridge.project(snapshot.id(), bridge.optIn(snapshot.id()));
        if (projection == null) return;
        if (appearance == Appearance.OPPO_ENCO) {
            if (projection.connection() != ConnectionState.READY) return;
            if (projection.leftBattery() == null && projection.rightBattery() == null
                    && projection.caseBattery() == null) return;
        } else {
            if (projection.connection() != ConnectionState.AUDIO_CONNECTED
                    && projection.connection() != ConnectionState.READY) return;
        }
        String address = snapshot.id().address();
        long epoch = snapshot.sessionEpoch();
        synchronized (shownEpochs) {
            Long shown = shownEpochs.get(address);
            if (shown != null && shown == epoch) return;
            shownEpochs.put(address, epoch);
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return;
        final BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(address);
        } catch (Throwable error) {
            return;
        }
        final int left = projection.leftBattery() == null ? -1 : projection.leftBattery();
        final int right = projection.rightBattery() == null ? -1 : projection.rightBattery();
        final int box = projection.caseBattery() == null ? -1 : projection.caseBattery();
        final boolean leftCharging = Boolean.TRUE.equals(projection.leftCharging());
        final boolean rightCharging = Boolean.TRUE.equals(projection.rightCharging());
        final boolean boxCharging = Boolean.TRUE.equals(projection.caseCharging());
        main.post(() -> {
            lastPopupAddress = address;
            PopupLauncher.show(context, device, left, right, box,
                    leftCharging, rightCharging, boxCharging, appearance, projection.name());
        });
    }
}
