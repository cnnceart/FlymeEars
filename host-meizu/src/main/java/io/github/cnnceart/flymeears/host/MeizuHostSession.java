package io.github.cnnceart.flymeears.host;

import android.content.Context;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** Host-process facade over {@link MeizuBrokerBridge}. It owns no socket and no protocol state. */
public final class MeizuHostSession implements MeizuBrokerBridge.Listener {
    public interface Listener {
        default void onSnapshot(DeviceSnapshot snapshot) { }
        default void onCommandResult(CommandResult result) { }
        default void onConnectionChanged(boolean connected) { }
    }

    private final MeizuHostProfile profile;
    private final MeizuBrokerBridge bridge;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private MeizuHostSession(MeizuHostProfile profile, MeizuBrokerBridge bridge) {
        this.profile = profile;
        this.bridge = bridge;
    }

    /** Begins binding only for an exactly verified host profile. Unknown hosts stay untouched. */
    public static MeizuHostSession start(Context hostContext) {
        MeizuHostProfile profile = HostEnvironment.profile(hostContext);
        if (!profile.supported()) {
            return new MeizuHostSession(profile, null);
        }
        MeizuBrokerBridge bridge = new MeizuBrokerBridge(hostContext,
                MeizuBrokerBridge.MODULE_PACKAGE, HostUiSupport.full(),
                MeizuBrokerBridge.DEFAULT_TTL_MILLIS);
        MeizuHostSession session = new MeizuHostSession(profile, bridge);
        bridge.addListener(session);
        bridge.connect();
        return session;
    }

    public MeizuHostProfile profile() { return profile; }
    public boolean enabled() { return bridge != null; }

    public void addListener(Listener listener) {
        if (listener != null) listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** True once the broker provider answered; false means the host cannot reach the module. */
    public boolean connected() {
        return bridge != null && bridge.isConnected();
    }

    public void stop() {
        if (bridge != null) {
            bridge.removeListener(this);
            bridge.disconnect();
        }
    }

    @Override
    public void onSnapshot(DeviceSnapshot snapshot) {
        for (Listener listener : listeners) listener.onSnapshot(snapshot);
    }

    @Override
    public void onCommandResult(CommandResult result) {
        for (Listener listener : listeners) listener.onCommandResult(result);
    }

    @Override
    public void onConnectionChanged(boolean connected) {
        for (Listener listener : listeners) listener.onConnectionChanged(connected);
    }

    public boolean isManaged(String deviceAddress) {
        DeviceId id = parse(deviceAddress);
        return id != null && bridge != null && bridge.snapshot(id) != null;
    }

    public DeviceSnapshot snapshot(String deviceAddress) {
        DeviceId id = parse(deviceAddress);
        return id == null || bridge == null ? null : bridge.snapshot(id);
    }

    public List<DeviceSnapshot> snapshots() {
        if (bridge == null) return Collections.emptyList();
        return new ArrayList<>(bridge.snapshots());
    }

    public MeizuProjection projection(String deviceAddress) {
        DeviceId id = parse(deviceAddress);
        return id == null || bridge == null ? null
                : bridge.project(id, optIn(deviceAddress));
    }

    public boolean isConnected(String deviceAddress) {
        MeizuProjection projection = projection(deviceAddress);
        if (projection == null) return false;
        ConnectionState state = projection.connection();
        return state == ConnectionState.AUDIO_CONNECTED
                || state == ConnectionState.PROTOCOL_CONNECTING
                || state == ConnectionState.READY
                || state == ConnectionState.RECONNECTING;
    }

    public boolean supports(String deviceAddress, Capability capability) {
        DeviceSnapshot snapshot = snapshot(deviceAddress);
        return snapshot != null && snapshot.capabilities()
                .isAvailable(capability, optIn(deviceAddress));
    }

    public boolean submit(String deviceAddress, Command command) {
        DeviceId id = parse(deviceAddress);
        return id != null && bridge != null && bridge.submit(id, command);
    }

    public Set<Capability> optIn(String deviceAddress) {
        DeviceId id = parse(deviceAddress);
        return id == null || bridge == null ? Collections.emptySet() : bridge.optIn(id);
    }

    public boolean setOptIn(String deviceAddress, Set<Capability> optIn) {
        DeviceId id = parse(deviceAddress);
        return id != null && bridge != null && bridge.setOptIn(id, optIn);
    }

    private static DeviceId parse(String address) {
        if (address == null) return null;
        try {
            return DeviceId.bluetooth(address);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }
}
