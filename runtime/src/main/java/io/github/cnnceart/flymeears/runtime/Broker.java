package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.Clock;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.EarphoneAdapter;
import io.github.cnnceart.flymeears.core.SystemFacts;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** The single owner of all device sessions and canonical state. */
public final class Broker {
    private final List<EarphoneAdapter> adapters;
    private final Clock clock;
    private final RuntimeConfig config;
    private final TransportFactory transportFactory;
    private final AudioController audioController;
    private final StateStore stateStore;
    private final Map<DeviceId, DeviceRuntime> runtimes = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<BrokerListener> listeners = new CopyOnWriteArrayList<>();
    private final BrokerListener fanout = new BrokerListener() {
        @Override
        public void onSnapshot(DeviceSnapshot snapshot) {
            for (BrokerListener listener : listeners) {
                try {
                    listener.onSnapshot(snapshot);
                } catch (Throwable ignored) {
                    // One bad client must not stop delivery to other clients or the session.
                }
            }
        }

        @Override
        public void onCommandResult(CommandResult result) {
            for (BrokerListener listener : listeners) {
                try {
                    listener.onCommandResult(result);
                } catch (Throwable ignored) {
                    // See above: client isolation is part of the broker contract.
                }
            }
        }
    };

    public Broker(List<EarphoneAdapter> adapters, Clock clock, RuntimeConfig config,
                  TransportFactory transportFactory, AudioController audioController,
                  StateStore stateStore) {
        this.adapters = Collections.unmodifiableList(new ArrayList<>(
                Objects.requireNonNull(adapters, "adapters")));
        this.clock = Objects.requireNonNull(clock, "clock");
        this.config = Objects.requireNonNull(config, "config");
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory");
        this.audioController = Objects.requireNonNull(audioController, "audioController");
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
    }

    public void addListener(BrokerListener listener) {
        if (listener != null) listeners.addIfAbsent(listener);
    }

    public void removeListener(BrokerListener listener) {
        listeners.remove(listener);
    }

    /** Feeds current Bluetooth/audio facts. Safe to call from any thread. */
    public void onSystemFacts(SystemFacts facts) {
        if (facts == null) return;
        DeviceId id = facts.deviceId();
        EarphoneAdapter resolved = resolve(facts);
        DeviceRuntime runtime = runtimes.get(id);
        if (runtime == null) {
            DeviceRuntime created = new DeviceRuntime(id, resolved, facts, clock, config,
                    transportFactory, audioController, stateStore, fanout);
            DeviceRuntime prior = runtimes.putIfAbsent(id, created);
            if (prior == null) {
                // Make the initial device visible even before any event arrives.
                fanout.onSnapshot(created.snapshot());
                created.updateSystemFacts(facts, resolved);
                return;
            }
            runtime = prior;
        }
        runtime.updateSystemFacts(facts, resolved);
    }

    private EarphoneAdapter resolve(SystemFacts facts) {
        DeviceIdentity identity = new DeviceIdentity(facts.deviceId(), facts.name(), null, null);
        for (EarphoneAdapter adapter : adapters) {
            try {
                if (adapter.matches(identity, facts)) return adapter;
            } catch (Throwable ignored) {
                // A broken adapter is skipped; generic adapters later in the list can still work.
            }
        }
        return null;
    }

    public DeviceSnapshot snapshot(DeviceId id) {
        DeviceRuntime runtime = runtimes.get(id);
        return runtime == null ? null : runtime.snapshot();
    }

    public List<DeviceSnapshot> snapshots() {
        List<DeviceSnapshot> out = new ArrayList<>();
        for (DeviceRuntime runtime : runtimes.values()) {
            out.add(runtime.snapshot());
        }
        return Collections.unmodifiableList(out);
    }

    public void submit(DeviceId id, Command command) {
        DeviceRuntime runtime = runtimes.get(id);
        if (runtime == null) {
            fanout.onCommandResult(new CommandResult(id, command.kind(),
                    CommandStatus.UNAVAILABLE, "unknown device", clock.nowMillis()));
            return;
        }
        runtime.execute(command);
    }

    /** Updates and persists per-device experimental opt-in and pushes a fresh snapshot. */
    public void setExperimentalOptIn(DeviceId id, Set<Capability> optIn) {
        DeviceRuntime runtime = runtimes.get(id);
        if (runtime != null) {
            runtime.setExperimentalOptIn(optIn);
            return;
        }
        synchronized (stateStore) {
            StateStore.DeviceSettings current = stateStore.loadSettings(id);
            stateStore.saveSettings(id,
                    new StateStore.DeviceSettings(current.localAlias(), optIn));
        }
    }

    public Set<Capability> experimentalOptIn(DeviceId id) {
        DeviceRuntime runtime = runtimes.get(id);
        if (runtime != null) return runtime.experimentalOptIn();
        synchronized (stateStore) {
            return stateStore.loadSettings(id).experimentalOptIn();
        }
    }

    public void shutdown() {
        for (DeviceRuntime runtime : new ArrayList<>(runtimes.values())) {
            runtime.shutdown();
        }
        runtimes.clear();
        listeners.clear();
    }
}
