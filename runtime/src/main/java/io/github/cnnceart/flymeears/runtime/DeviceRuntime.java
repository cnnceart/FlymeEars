package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Clock;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandCoordinator;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.EarphoneAdapter;
import io.github.cnnceart.flymeears.core.EarphoneSession;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.ObservationEvent;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.SessionListener;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.core.StateReducer;
import io.github.cnnceart.flymeears.core.SystemFacts;
import io.github.cnnceart.flymeears.core.TransportSpec;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Per-device owner of transport, session epoch, canonical state and command transactions. */
final class DeviceRuntime {
    private static final AtomicInteger THREAD_IDS = new AtomicInteger();

    private final DeviceId id;
    private final Clock clock;
    private final RuntimeConfig config;
    private final TransportFactory transportFactory;
    private final AudioController audioController;
    private final StateStore stateStore;
    private final BrokerListener events;
    private final Object lock = new Object();
    private final CommandCoordinator commands = new CommandCoordinator();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable,
                            "FlymeEars-control-" + THREAD_IDS.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }
            });
    private final ExecutorService ioExecutor = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "FlymeEars-io-" + THREAD_IDS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    });

    private StateStore.DeviceSettings settings;
    private DeviceIdentity identity;
    private EarphoneAdapter adapter;
    private CapabilitySet capabilities = CapabilitySet.empty();
    private DeviceSnapshot snapshot;
    private SystemFacts facts;
    private boolean audioConnected;
    private boolean userDisconnected;
    private boolean shutdown;
    private long nextEpoch = 1;
    private int reconnectFailures;
    private LinkHandle handle;
    private ScheduledFuture<?> reconnectFuture;
    private Long pendingConnectToken;
    private Long pendingDisconnectToken;

    DeviceRuntime(DeviceId id, EarphoneAdapter adapter, SystemFacts initialFacts,
                  Clock clock, RuntimeConfig config, TransportFactory transportFactory,
                  AudioController audioController, StateStore stateStore, BrokerListener events) {
        this.id = id;
        this.clock = clock;
        this.config = config;
        this.transportFactory = transportFactory;
        this.audioController = audioController;
        this.stateStore = stateStore;
        this.events = events;
        this.adapter = adapter;
        this.facts = initialFacts;
        this.audioConnected = initialFacts.audioConnected();
        this.settings = stateStore.loadSettings(id);
        this.identity = new DeviceIdentity(id, initialFacts.name(), settings.localAlias(),
                adapter == null ? null : adapter.id());
        this.snapshot = DeviceSnapshot.empty(identity, CapabilitySet.empty());
        if (adapter != null) {
            this.capabilities = adapter.capabilities(identity, initialFacts, snapshot);
            this.snapshot = snapshot.toBuilder().capabilities(capabilities).build();
        }
    }

    DeviceSnapshot snapshot() {
        synchronized (lock) {
            return snapshot;
        }
    }

    void setExperimentalOptIn(Set<Capability> optIn) {
        DeviceSnapshot changed;
        synchronized (lock) {
            if (shutdown) return;
            Set<Capability> copy = optIn == null || optIn.isEmpty()
                    ? Collections.emptySet() : EnumSet.copyOf(optIn);
            settings = new StateStore.DeviceSettings(settings.localAlias(), copy);
            stateStore.saveSettings(id, settings);
            snapshot = snapshot.toBuilder().revision(snapshot.revision() + 1).build();
            changed = snapshot;
        }
        events.onSnapshot(changed);
    }

    Set<Capability> experimentalOptIn() {
        synchronized (lock) {
            return settings.experimentalOptIn();
        }
    }

    /** Applies system facts; only the Broker may call this. */
    void updateSystemFacts(SystemFacts newFacts, EarphoneAdapter resolved) {
        DeviceSnapshot changed = null;
        LinkHandle closing = null;
        List<CommandResult> results = Collections.emptyList();
        synchronized (lock) {
            if (shutdown) return;
            boolean adapterChanged = resolved != null && !sameAdapter(resolved, adapter);
            if (adapterChanged) {
                closing = detachCurrentLocked();
                cancelReconnectLocked();
                results = commands.cancelDevice(id, "adapter changed", clock.nowMillis());
                pendingConnectToken = null;
                pendingDisconnectToken = null;
                adapter = resolved;
            }
            facts = newFacts;
            DeviceIdentity nextIdentity = new DeviceIdentity(id, newFacts.name(),
                    settings.localAlias(), adapter == null ? null : adapter.id());
            if (!sameIdentity(identity, nextIdentity)) {
                identity = nextIdentity;
                snapshot = snapshot.toBuilder().identity(identity)
                        .revision(snapshot.revision() + 1).build();
                changed = snapshot;
            }
            if (adapter != null && (adapterChanged || changed != null)) {
                capabilities = adapter.capabilities(identity, newFacts, snapshot);
                snapshot = snapshot.toBuilder().capabilities(capabilities)
                        .revision(snapshot.revision() + 1).build();
                changed = snapshot;
            }

            long now = clock.nowMillis();
            if (newFacts.audioConnected()) {
                audioConnected = true;
                if (pendingConnectToken != null) {
                    CommandResult result = commands.confirmed(id, pendingConnectToken, now);
                    if (result != null) results = append(results, result);
                    pendingConnectToken = null;
                }
                if (!userDisconnected && handle == null && reconnectFuture == null) {
                    DeviceSnapshot started = startAttemptLocked();
                    if (started != null) changed = started;
                }
            } else if (pendingConnectToken != null) {
                // A connect request is in flight: an intermediate refresh that still reports
                // "not connected" is stale. Keep the pending command and the session; only the
                // command timeout, an explicit rejection, or the next connected fact decides.
                audioConnected = false;
            } else {
                audioConnected = false;
                boolean alreadyDisconnected = snapshot.value(
                        Attribute.CONNECTION, ConnectionState.class) == ConnectionState.DISCONNECTED;
                boolean needsCleanup = handle != null || reconnectFuture != null
                        || pendingDisconnectToken != null;
                if (!alreadyDisconnected || needsCleanup) {
                    if (pendingDisconnectToken != null) {
                        CommandResult result = commands.confirmed(id, pendingDisconnectToken, now);
                        if (result != null) results = append(results, result);
                        pendingDisconnectToken = null;
                    }
                    LinkHandle detached = detachCurrentLocked();
                    if (detached != null) closing = detached;
                    cancelReconnectLocked();
                    reconnectFailures = 0;
                    userDisconnected = false;
                    List<CommandResult> cancelled = commands.cancelDevice(id, "audio disconnected", now);
                    results = appendAll(results, cancelled);
                    if (!alreadyDisconnected) {
                        nextEpoch++;
                        snapshot = StateReducer.beginEpoch(snapshot, nextEpoch);
                        snapshot = StateReducer.accept(snapshot, new ObservationEvent(id, nextEpoch,
                                Attribute.CONNECTION, ConnectionState.DISCONNECTED, Source.SYSTEM, now));
                        changed = snapshot;
                    }
                }
            }
            if (changed != null) {
                // Keep the local copy fresh even when only state timer work follows.
                this.snapshot = changed;
            }
        }
        if (closing != null) closing.close();
        if (changed != null) events.onSnapshot(changed);
        deliver(results);
    }

    private static boolean sameAdapter(EarphoneAdapter a, EarphoneAdapter b) {
        return a == b || (a != null && b != null && a.id().equals(b.id()));
    }

    private static boolean sameIdentity(DeviceIdentity a, DeviceIdentity b) {
        return a.id().equals(b.id())
                && equal(a.bluetoothName(), b.bluetoothName())
                && equal(a.localAlias(), b.localAlias())
                && equal(a.adapterId(), b.adapterId());
    }

    private static boolean equal(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    private DeviceSnapshot startAttemptLocked() {
        if (shutdown || adapter == null || !audioConnected || userDisconnected || handle != null) {
            return null;
        }
        TransportSpec spec = adapter.transportSpec(identity, facts);
        long now = clock.nowMillis();
        long epoch = nextEpoch++;
        snapshot = StateReducer.beginEpoch(snapshot, epoch);
        snapshot = StateReducer.accept(snapshot, new ObservationEvent(id, epoch,
                Attribute.CONNECTION, ConnectionState.AUDIO_CONNECTED, Source.SYSTEM, now));
        if (spec.kind() == TransportSpec.Kind.NONE) {
            // Generic adapter: no private protocol session, only system-level connection truth.
            return snapshot;
        }
        snapshot = StateReducer.accept(snapshot, new ObservationEvent(id, epoch,
                Attribute.CONNECTION, ConnectionState.PROTOCOL_CONNECTING, Source.SYSTEM, now));
        LinkHandle next = new LinkHandle(epoch, spec);
        handle = next;
        ioExecutor.execute(() -> runAttempt(next));
        return snapshot;
    }

    private void runAttempt(LinkHandle attempt) {
        ByteTransport transport = null;
        try {
            transport = transportFactory.connect(id, attempt.spec);
            if (!claimTransport(attempt, transport)) {
                transport.close();
                return;
            }
            EarphoneSession session = adapter.open(identity, new SessionContext(identity,
                    attempt.epoch, clock, new SessionBridge(attempt)));
            if (!claimSession(attempt, session)) {
                session.close();
                attempt.close();
                return;
            }
            session.start(transport);
            onAttemptEnded(attempt);
        } catch (Throwable error) {
            attempt.close();
            onAttemptEnded(attempt);
        }
    }

    private boolean claimTransport(LinkHandle attempt, ByteTransport transport) {
        synchronized (attempt.resourceLock) {
            synchronized (lock) {
                if (shutdown || handle != attempt || attempt.closed.get() || !audioConnected
                        || userDisconnected) {
                    return false;
                }
            }
            if (attempt.closed.get()) return false;
            attempt.transport = transport;
            return true;
        }
    }

    private boolean claimSession(LinkHandle attempt, EarphoneSession session) {
        synchronized (attempt.resourceLock) {
            synchronized (lock) {
                if (shutdown || handle != attempt || attempt.closed.get() || !audioConnected
                        || userDisconnected) {
                    return false;
                }
            }
            if (attempt.closed.get()) return false;
            attempt.session = session;
            return true;
        }
    }

    private void onAttemptEnded(LinkHandle attempt) {
        LinkHandle closing = null;
        DeviceSnapshot changed = null;
        List<CommandResult> results = Collections.emptyList();
        synchronized (lock) {
            if (shutdown || handle != attempt) return;
            handle = null;
            closing = attempt;
            if (!audioConnected || userDisconnected) return;
            long now = clock.nowMillis();
            results = commands.cancelDevice(id, "protocol session ended", now);
            pendingConnectToken = null;
            pendingDisconnectToken = null;
            reconnectFailures++;
            long delay = Math.min(config.reconnectMaxMillis,
                    config.reconnectBaseMillis << Math.min(reconnectFailures - 1, 20));
            nextEpoch++;
            snapshot = StateReducer.beginEpoch(snapshot, nextEpoch);
            snapshot = StateReducer.accept(snapshot, new ObservationEvent(id, nextEpoch,
                    Attribute.CONNECTION, ConnectionState.RECONNECTING, Source.SYSTEM, now));
            changed = snapshot;
            reconnectFuture = scheduler.schedule(this::reconnectFromTimer, delay,
                    TimeUnit.MILLISECONDS);
        }
        closing.close();
        if (changed != null) events.onSnapshot(changed);
        deliver(results);
    }

    private void reconnectFromTimer() {
        DeviceSnapshot changed = null;
        List<CommandResult> results = Collections.emptyList();
        synchronized (lock) {
            reconnectFuture = null;
            if (shutdown || !audioConnected || userDisconnected || handle != null) {
                return;
            }
            changed = startAttemptLocked();
            if (changed != null) {
                long now = clock.nowMillis();
                // Commands cancelled when the previous session ended are already delivered;
                // expire any stale leftovers here as a safety net.
                results = commands.expire(now);
            }
        }
        if (changed != null) events.onSnapshot(changed);
        deliver(results);
    }

    private LinkHandle detachCurrentLocked() {
        cancelReconnectLocked();
        LinkHandle current = handle;
        handle = null;
        if (current != null) {
            current.markClosed();
        }
        return current;
    }

    private void cancelReconnectLocked() {
        if (reconnectFuture != null) {
            reconnectFuture.cancel(false);
            reconnectFuture = null;
        }
    }

    /** Applies a user or host action to this device. All results are emitted asynchronously. */
    void execute(Command command) {
        if (command == null) return;
        DeviceSnapshot changed = null;
        LinkHandle closing = null;
        List<CommandResult> results = Collections.emptyList();
        boolean callDisconnect = false;
        boolean callConnect = false;
        Long connectToken = null;
        synchronized (lock) {
            long now = clock.nowMillis();
            if (shutdown) {
                results = Collections.singletonList(outcome(command, CommandStatus.UNAVAILABLE,
                        "runtime is shut down", now));
            } else if (command instanceof Command.Disconnect) {
                if (!audioConnected) {
                    results = Collections.singletonList(outcome(command, CommandStatus.CONFIRMED,
                            "already disconnected", now));
                } else if (commands.current(id, command.key()) != null) {
                    return;
                } else {
                    CommandCoordinator.Submission sub = commands.submit(id, command, now,
                            config.commandTimeoutMillis);
                    if (sub.disposition() == CommandCoordinator.Submission.Disposition.DUPLICATE) {
                        return;
                    }
                    pendingDisconnectToken = sub.pending().token();
                    // The private link and the projected connection state stay untouched until the
                    // audio fact really changes; updateSystemFacts then confirms and detaches.
                    // Flipping state early is what made the UI claim a disconnect that never happened.
                    callDisconnect = true;
                    scheduleExpiryLocked();
                }
            } else if (command instanceof Command.Connect) {
                if (audioConnected && !userDisconnected && handle != null) {
                    results = Collections.singletonList(outcome(command, CommandStatus.CONFIRMED,
                            "already connected", now));
                } else if (commands.current(id, command.key()) != null) {
                    return;
                } else {
                    CommandCoordinator.Submission sub = commands.submit(id, command, now,
                            config.commandTimeoutMillis);
                    if (sub.disposition() == CommandCoordinator.Submission.Disposition.DUPLICATE) {
                        return;
                    }
                    pendingConnectToken = sub.pending().token();
                    connectToken = pendingConnectToken;
                    if (audioConnected && userDisconnected) {
                        userDisconnected = false;
                        changed = startAttemptLocked();
                    } else {
                        callConnect = true;
                    }
                    scheduleExpiryLocked();
                }
            } else if (command instanceof Command.RenameLocal) {
                Command.RenameLocal rename = (Command.RenameLocal) command;
                settings = new StateStore.DeviceSettings(rename.alias(), settings.experimentalOptIn());
                stateStore.saveSettings(id, settings);
                identity = new DeviceIdentity(id, facts.name(), settings.localAlias(),
                        adapter == null ? null : adapter.id());
                snapshot = snapshot.toBuilder().identity(identity)
                        .revision(snapshot.revision() + 1).build();
                changed = snapshot;
                results = Collections.singletonList(outcome(command, CommandStatus.CONFIRMED,
                        "local alias updated", now));
            } else if (command instanceof Command.Refresh) {
                if (handle != null && handle.session != null) {
                    try {
                        handle.session.submit(command);
                        results = Collections.singletonList(outcome(command, CommandStatus.CONFIRMED,
                                "refresh queued", now));
                    } catch (Throwable error) {
                        results = Collections.singletonList(outcome(command, CommandStatus.FAILED,
                                "refresh failed", now));
                    }
                } else if (audioConnected && handle == null && !userDisconnected) {
                    changed = startAttemptLocked();
                    results = Collections.singletonList(outcome(command, CommandStatus.CONFIRMED,
                            "refresh requested", now));
                } else {
                    results = Collections.singletonList(outcome(command, CommandStatus.UNAVAILABLE,
                            "protocol session is not active", now));
                }
            } else {
                Capability required = capabilityFor(command);
                if (required == null || !snapshot.capabilities().isAvailable(required,
                        settings.experimentalOptIn())) {
                    results = Collections.singletonList(outcome(command, CommandStatus.UNAVAILABLE,
                            "capability not available", now));
                } else if (handle == null || handle.session == null
                        || snapshot.observation(Attribute.CONNECTION) == null
                        || snapshot.value(Attribute.CONNECTION, ConnectionState.class)
                        != ConnectionState.READY) {
                    results = Collections.singletonList(outcome(command, CommandStatus.UNAVAILABLE,
                            "protocol is not ready", now));
                } else {
                    CommandCoordinator.Submission sub = commands.submit(id, command, now,
                            config.commandTimeoutMillis);
                    if (sub.disposition() == CommandCoordinator.Submission.Disposition.DUPLICATE) {
                        return;
                    }
                    try {
                        handle.session.submit(command);
                        scheduleExpiryLocked();
                    } catch (Throwable error) {
                        CommandResult failed = commands.failed(id, sub.pending().token(),
                                "submit failed: " + error.getMessage(), now);
                        if (failed != null) results = append(results, failed);
                    }
                }
            }
        }
        if (closing != null) closing.close();
        if (changed != null) events.onSnapshot(changed);
        deliver(results);
        if (callDisconnect) {
            ioExecutor.execute(() -> {
                boolean accepted;
                try {
                    accepted = audioController.disconnect(id);
                } catch (Throwable error) {
                    accepted = false;
                }
                if (!accepted) {
                    CommandSnapshotFailure failure =
                            failPendingDisconnect("audio disconnect request failed");
                    if (failure.snapshot != null) events.onSnapshot(failure.snapshot);
                    deliver(failure.results);
                }
            });
        }
        if (callConnect && connectToken != null) {
            final Long token = connectToken;
            ioExecutor.execute(() -> {
                boolean accepted;
                try {
                    accepted = audioController.connect(id);
                } catch (Throwable error) {
                    accepted = false;
                }
                if (!accepted) {
                    failPendingConnect(token, "audio connect request failed");
                }
            });
        }
    }

    private CommandSnapshotFailure failPendingDisconnect(String message) {
        DeviceSnapshot changed = null;
        List<CommandResult> results = Collections.emptyList();
        synchronized (lock) {
            if (pendingDisconnectToken != null) {
                CommandResult result = commands.failed(id, pendingDisconnectToken,
                        message, clock.nowMillis());
                pendingDisconnectToken = null;
                userDisconnected = false;
                if (result != null) results = append(results, result);
            }
        }
        return new CommandSnapshotFailure(changed, results);
    }

    private void failPendingConnect(Long token, String message) {
        List<CommandResult> results = Collections.emptyList();
        synchronized (lock) {
            if (pendingConnectToken != null && pendingConnectToken.equals(token)) {
                CommandResult result = commands.failed(id, token, message, clock.nowMillis());
                pendingConnectToken = null;
                if (result != null) results = append(results, result);
            }
        }
        deliver(results);
    }

    private void scheduleExpiryLocked() {
        scheduler.schedule(this::expireCommands, config.commandTimeoutMillis + 50L,
                TimeUnit.MILLISECONDS);
    }

    private void expireCommands() {
        List<CommandResult> results;
        synchronized (lock) {
            results = commands.expire(clock.nowMillis());
            for (CommandResult result : results) {
                if (result.kind() == Command.Kind.CONNECT) pendingConnectToken = null;
                if (result.kind() == Command.Kind.DISCONNECT) {
                    pendingDisconnectToken = null;
                    userDisconnected = false;
                }
            }
        }
        deliver(results);
    }

    private static Capability capabilityFor(Command command) {
        if (command instanceof Command.SetNoiseMode) return Capability.NOISE_MODES;
        if (command instanceof Command.SetNoiseLevel) return Capability.NOISE_LEVELS;
        if (command instanceof Command.SetCodec) return Capability.CODEC_SELECTION;
        if (command instanceof Command.SetHighResolution) return Capability.HIGH_RESOLUTION;
        if (command instanceof Command.SetEqPreset) return Capability.EQ_PRESETS;
        if (command instanceof Command.SetCustomEq) return Capability.CUSTOM_EQ;
        if (command instanceof Command.SetLowLatency) return Capability.LOW_LATENCY;
        if (command instanceof Command.SetDualConnection) return Capability.DUAL_CONNECTION;
        if (command instanceof Command.FindEarphone) return Capability.FIND_EARPHONE;
        return null;
    }

    private CommandResult outcome(Command command, CommandStatus status, String message, long now) {
        return new CommandResult(id, command.kind(), status, message, now);
    }

    private void deliver(List<CommandResult> results) {
        if (results == null) return;
        for (CommandResult result : results) {
            if (result != null) events.onCommandResult(result);
        }
    }

    private static List<CommandResult> append(List<CommandResult> source, CommandResult value) {
        java.util.ArrayList<CommandResult> copy = new java.util.ArrayList<>(source);
        if (value != null) copy.add(value);
        return copy;
    }

    private static List<CommandResult> appendAll(List<CommandResult> source, List<CommandResult> more) {
        java.util.ArrayList<CommandResult> copy = new java.util.ArrayList<>(source);
        if (more != null) copy.addAll(more);
        return copy;
    }

    boolean isCurrent(LinkHandle candidate) {
        synchronized (lock) {
            return !shutdown && handle == candidate && !candidate.closed.get()
                    && candidate.epoch == snapshot.sessionEpoch();
        }
    }

    void shutdown() {
        LinkHandle closing;
        List<CommandResult> results;
        synchronized (lock) {
            shutdown = true;
            closing = detachCurrentLocked();
            results = commands.cancelDevice(id, "runtime shutdown", clock.nowMillis());
        }
        if (closing != null) closing.close();
        deliver(results);
        scheduler.shutdownNow();
        ioExecutor.shutdownNow();
    }

    private final class SessionBridge implements SessionListener {
        private final LinkHandle attempt;

        SessionBridge(LinkHandle attempt) {
            this.attempt = attempt;
        }

        @Override
        public void publish(Attribute attribute, Object value, Source source) {
            if (attribute == Attribute.CONNECTION) return;
            DeviceSnapshot changed = null;
            synchronized (lock) {
                if (!isCurrent(attempt)) return;
                long now = clock.nowMillis();
                ObservationEvent event = new ObservationEvent(id, attempt.epoch,
                        attribute, value, source, now);
                snapshot = StateReducer.accept(snapshot, event);
                if (attribute == Attribute.PROTOCOL_READY
                        && Boolean.TRUE.equals(snapshot.value(Attribute.PROTOCOL_READY, Boolean.class))) {
                    snapshot = StateReducer.accept(snapshot, new ObservationEvent(id, attempt.epoch,
                            Attribute.CONNECTION, ConnectionState.READY, Source.SYSTEM, now));
                    reconnectFailures = 0;
                }
                changed = snapshot;
            }
            if (changed != null) events.onSnapshot(changed);
        }

        @Override
        public void capabilitiesChanged(CapabilitySet next) {
            DeviceSnapshot changed = null;
            synchronized (lock) {
                if (!isCurrent(attempt) || next == null) return;
                capabilities = next;
                snapshot = snapshot.toBuilder().capabilities(next)
                        .revision(snapshot.revision() + 1).build();
                changed = snapshot;
            }
            if (changed != null) events.onSnapshot(changed);
        }

        @Override
        public void commandAccepted(Command command) {
            synchronized (lock) {
                if (!isCurrent(attempt)) return;
                CommandCoordinator.Pending pending = commands.current(id, command.key());
                if (pending != null && pending.command().equals(command)) {
                    commands.accepted(id, pending.token());
                }
            }
        }

        @Override
        public void commandConfirmed(Command command) {
            CommandResult result = null;
            synchronized (lock) {
                if (!isCurrent(attempt)) return;
                CommandCoordinator.Pending pending = commands.current(id, command.key());
                if (pending != null && pending.command().equals(command)) {
                    result = commands.confirmed(id, pending.token(), clock.nowMillis());
                }
            }
            deliver(Collections.singletonList(result));
        }

        @Override
        public void commandRejected(Command command, String reason) {
            finishSessionCommand(command, CommandStatus.REJECTED, reason);
        }

        @Override
        public void commandFailed(Command command, String reason) {
            finishSessionCommand(command, CommandStatus.FAILED, reason);
        }

        private void finishSessionCommand(Command command, CommandStatus status, String reason) {
            CommandResult result = null;
            synchronized (lock) {
                if (!isCurrent(attempt)) return;
                CommandCoordinator.Pending pending = commands.current(id, command.key());
                if (pending != null && pending.command().equals(command)) {
                    result = commands.complete(id, pending.token(), status, reason,
                            clock.nowMillis());
                }
            }
            deliver(Collections.singletonList(result));
        }

        @Override
        public void log(String message) {
            // Structured host diagnostics are layered on top of this runtime later.
        }
    }

    private static final class CommandSnapshotFailure {
        final DeviceSnapshot snapshot;
        final List<CommandResult> results;

        CommandSnapshotFailure(DeviceSnapshot snapshot, List<CommandResult> results) {
            this.snapshot = snapshot;
            this.results = results;
        }
    }
}
