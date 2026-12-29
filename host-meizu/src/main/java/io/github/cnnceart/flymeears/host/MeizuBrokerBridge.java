package io.github.cnnceart.flymeears.host;

import android.content.Context;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.ipc.BrokerContract;
import io.github.cnnceart.flymeears.ipc.BrokerClient;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Host-side client cache. It never owns a transport or a protocol session. */
public final class MeizuBrokerBridge implements BrokerClient.EventListener {
    public static final String MODULE_PACKAGE = "io.github.cnnceart.flymeears";
    public static final String BROKER_AUTHORITY_SUFFIX = BrokerContract.AUTHORITY_SUFFIX;
    public static final long DEFAULT_TTL_MILLIS = 15 * 60_000L;

    public interface Listener {
        default void onSnapshot(DeviceSnapshot snapshot) { }
        default void onCommandResult(CommandResult result) { }
        default void onConnectionChanged(boolean connected) { }
    }

    private final BrokerClient client;
    private final Map<DeviceId, DeviceSnapshot> snapshots = new ConcurrentHashMap<>();
    private final Map<DeviceId, Set<Capability>> optIns = new ConcurrentHashMap<>();
    private final Map<DeviceId, Long> optInLoadedAt = new ConcurrentHashMap<>();
    private static final long OPT_IN_REFRESH_MILLIS = 1_500L;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final HostUiSupport hostUi;
    private final long ttlMillis;
    private volatile boolean connected;

    public MeizuBrokerBridge(Context hostContext) {
        this(hostContext, MODULE_PACKAGE, HostUiSupport.full(), DEFAULT_TTL_MILLIS);
    }

    public MeizuBrokerBridge(Context hostContext, String modulePackage,
                             HostUiSupport hostUi, long ttlMillis) {
        this.client = new BrokerClient(hostContext, modulePackage + BROKER_AUTHORITY_SUFFIX);
        this.hostUi = hostUi;
        this.ttlMillis = ttlMillis;
        client.setConnectionListener(this);
    }

    public void addListener(Listener listener) {
        if (listener != null) listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public boolean connect() {
        client.addListener(this);
        return client.connect();
    }

    public void disconnect() {
        client.removeListener(this);
        client.disconnect();
        connected = false;
        snapshots.clear();
        optIns.clear();
        optInLoadedAt.clear();
    }

    public boolean isConnected() {
        return connected;
    }

    @Override
    public void onSnapshot(DeviceSnapshot snapshot) {
        if (snapshot == null) return;
        snapshots.put(snapshot.id(), snapshot);
        for (Listener listener : listeners) listener.onSnapshot(snapshot);
    }

    @Override
    public void onCommandResult(CommandResult result) {
        for (Listener listener : listeners) listener.onCommandResult(result);
    }

    @Override
    public void onConnectionChanged(boolean connectedNow) {
        this.connected = connectedNow;
        optIns.clear();
        optInLoadedAt.clear();
        if (connectedNow) {
            snapshots.clear();
            for (DeviceSnapshot snapshot : client.listSnapshots()) {
                snapshots.put(snapshot.id(), snapshot);
                optIns.put(snapshot.id(), client.getOptIn(snapshot.id()));
                optInLoadedAt.put(snapshot.id(), System.currentTimeMillis());
            }
        } else {
            snapshots.clear();
        }
        for (Listener listener : listeners) listener.onConnectionChanged(connectedNow);
    }

    public List<DeviceSnapshot> snapshots() {
        return Collections.unmodifiableList(new ArrayList<>(snapshots.values()));
    }

    public DeviceSnapshot snapshot(DeviceId id) {
        return snapshots.get(id);
    }

    /**
     * Per-device experimental opt-in with a short revalidation window, so a change made in the
     * module's own settings page reaches an already-running host without an app restart.
     */
    public Set<Capability> optIn(DeviceId id) {
        if (id == null) return Collections.emptySet();
        long now = System.currentTimeMillis();
        Long loadedAt = optInLoadedAt.get(id);
        Set<Capability> cached = optIns.get(id);
        if (cached != null && loadedAt != null && now - loadedAt < OPT_IN_REFRESH_MILLIS) {
            return cached;
        }
        Set<Capability> loaded = client.getOptIn(id);
        Set<Capability> safe = loaded == null ? Collections.emptySet() : loaded;
        optIns.put(id, safe);
        optInLoadedAt.put(id, now);
        return safe;
    }

    public boolean setOptIn(DeviceId id, Set<Capability> optIn) {
        if (id == null) return false;
        Set<Capability> applied = client.setOptIn(id, optIn);
        optIns.put(id, applied == null ? Collections.emptySet() : applied);
        optInLoadedAt.put(id, System.currentTimeMillis());
        DeviceSnapshot current = snapshots.get(id);
        if (current != null) {
            for (Listener listener : listeners) listener.onSnapshot(current);
        }
        return true;
    }

    /** Projects using the device's current experimental opt-in set. */
    public MeizuProjection project(DeviceId id) {
        return project(id, optIn(id));
    }

    public MeizuProjection project(DeviceId id, Set<Capability> experimentalOptIn) {
        DeviceSnapshot snapshot = snapshots.get(id);
        if (snapshot == null) return null;
        return MeizuProjection.project(snapshot, hostUi, experimentalOptIn,
                System.currentTimeMillis(), ttlMillis);
    }

    public boolean submit(DeviceId id, Command command) {
        return client.submit(id, command);
    }
}
