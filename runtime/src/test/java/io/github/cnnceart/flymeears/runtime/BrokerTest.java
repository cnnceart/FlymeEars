package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Clock;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.EarphoneAdapter;
import io.github.cnnceart.flymeears.core.EarphoneSession;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.SessionListener;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.core.SystemFacts;
import io.github.cnnceart.flymeears.core.TransportSpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class BrokerTest {
    private static final DeviceId A = DeviceId.bluetooth("AA:BB:CC:DD:EE:01");
    private static final DeviceId B = DeviceId.bluetooth("AA:BB:CC:DD:EE:02");

    @Test(timeout = 6000)
    public void twoDevicesStayIsolatedAcrossStateAndDisconnect() throws Exception {
        Fixture f = new Fixture(true, true);
        f.connect("Test A", A);
        f.connect("Test B", B);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.awaitSnapshot(B, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        assertEquals(2, f.adapter.sessions.size());
        assertEquals(Integer.valueOf(80), f.broker.snapshot(A).value(Attribute.BATTERY, BatteryState.class).leftPercent());
        assertEquals(Integer.valueOf(40), f.broker.snapshot(B).value(Attribute.BATTERY, BatteryState.class).leftPercent());

        f.broker.submit(A, new Command.SetNoiseMode(NoiseMode.ANC));
        FakeSession sessionA = f.adapter.session(A);
        sessionA.awaitSubmitted(1);
        assertTrue(f.results.poll(150, TimeUnit.MILLISECONDS) == null); // ACK only is not terminal
        sessionA.confirm(new Command.SetNoiseMode(NoiseMode.ANC));
        CommandResult confirmed = f.results.poll(2, TimeUnit.SECONDS);
        assertNotNull(confirmed);
        assertEquals(A, confirmed.deviceId());
        assertEquals(CommandStatus.CONFIRMED, confirmed.status());
        assertEquals(NoiseMode.ANC, f.broker.snapshot(A).value(Attribute.NOISE_MODE, NoiseMode.class));
        assertEquals(NoiseMode.OFF, f.broker.snapshot(B).value(Attribute.NOISE_MODE, NoiseMode.class));

        f.disconnect("Test A", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.DISCONNECTED);
        assertTrue(sessionA.closed.getCount() == 0);
        assertTrue(f.adapter.session(A).transportClosed);
        FakeSession sessionB = f.adapter.session(B);
        assertFalse(sessionB.transportClosed);
        assertEquals(ConnectionState.READY,
                f.broker.snapshot(B).value(Attribute.CONNECTION, ConnectionState.class));
        assertEquals(Integer.valueOf(40), f.broker.snapshot(B).value(Attribute.BATTERY, BatteryState.class).leftPercent());
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void unsupportedCapabilityNeverReachesTheAdapter() throws Exception {
        Fixture f = new Fixture(false, true);
        f.connect("Test Offline", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.broker.submit(A, new Command.SetNoiseMode(NoiseMode.ANC));
        CommandResult result = f.results.poll(1, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(CommandStatus.UNAVAILABLE, result.status());
        assertTrue(f.adapter.session(A).submitted.isEmpty());
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void ackWithoutReadbackTimesOutAndDoesNotChangeState() throws Exception {
        Fixture f = new Fixture(true, false);
        f.connect("Test Ack", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.broker.submit(A, new Command.SetNoiseMode(NoiseMode.ANC));
        FakeSession session = f.adapter.session(A);
        session.awaitSubmitted(1);
        assertTrue(session.accepted);
        assertEquals(NoiseMode.OFF, f.broker.snapshot(A).value(Attribute.NOISE_MODE, NoiseMode.class));
        CommandResult result = f.results.poll(2, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(CommandStatus.TIMEOUT, result.status());
        assertEquals(NoiseMode.OFF, f.broker.snapshot(A).value(Attribute.NOISE_MODE, NoiseMode.class));
        // A late confirmation for an expired token must not resurrect terminal state.
        session.lateConfirmOnly(new Command.SetNoiseMode(NoiseMode.ANC));
        assertTrue(f.results.poll(200, TimeUnit.MILLISECONDS) == null);
        assertEquals(NoiseMode.OFF, f.broker.snapshot(A).value(Attribute.NOISE_MODE, NoiseMode.class));
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void lateValuesFromSupersededSessionAreIgnored() throws Exception {
        Fixture f = new Fixture(true, false);
        f.connect("Test Reconnect", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        FakeSession first = f.adapter.session(A);
        first.end();
        f.adapter.awaitSessionCount(2);
        FakeSession second = f.adapter.session(A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        first.publish(Attribute.NOISE_MODE, NoiseMode.TRANSPARENCY, Source.REPORTED);
        Thread.sleep(80);
        assertEquals(NoiseMode.OFF, f.broker.snapshot(A).value(Attribute.NOISE_MODE, NoiseMode.class));
        assertTrue(first.transportClosed);
        assertFalse(second.transportClosed);
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void disconnectIsConfirmedOnlyWhenTheAudioFactChanges() throws Exception {
        Fixture f = new Fixture(true, false);
        f.connect("Test Disconnect", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.audio.disconnect = () -> f.disconnect("Test Disconnect", A);
        f.broker.submit(A, new Command.Disconnect());
        CommandResult result = f.results.poll(2, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(CommandStatus.CONFIRMED, result.status());
        assertEquals(ConnectionState.DISCONNECTED,
                f.broker.snapshot(A).value(Attribute.CONNECTION, ConnectionState.class));
        f.broker.shutdown();
    }

    @Test
    public void closingOldHandleNeverClosesNewTransport() {
        LinkHandle first = new LinkHandle(1, TransportSpec.rfcomm("uuid", 15));
        LinkHandle second = new LinkHandle(2, TransportSpec.rfcomm("uuid", 15));
        DummyTransport t1 = new DummyTransport();
        DummyTransport t2 = new DummyTransport();
        first.transport = t1;
        second.transport = t2;
        first.markClosed();
        first.close();
        assertFalse(t1.isOpen());
        assertTrue(t2.isOpen());
        second.close();
        assertFalse(t2.isOpen());
    }

    @Test(timeout = 6000)
    public void disconnectKeepsStateUntilTheAudioFactChanges() throws Exception {
        Fixture f = new Fixture(true, false);
        f.connect("Test Wait", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.audio.disconnect = () -> { };
        f.broker.submit(A, new Command.Disconnect());
        assertTrue(f.results.poll(150, TimeUnit.MILLISECONDS) == null);
        assertEquals(ConnectionState.READY,
                f.broker.snapshot(A).value(Attribute.CONNECTION, ConnectionState.class));
        f.disconnect("Test Wait", A);
        CommandResult result = f.results.poll(2, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(CommandStatus.CONFIRMED, result.status());
        assertEquals(ConnectionState.DISCONNECTED,
                f.broker.snapshot(A).value(Attribute.CONNECTION, ConnectionState.class));
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void rejectedDisconnectRequestKeepsTheDeviceConnected() throws Exception {
        Fixture f = new Fixture(true, false);
        f.connect("Test Reject", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.audio.accept = false;
        f.broker.submit(A, new Command.Disconnect());
        CommandResult result = f.results.poll(2, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(CommandStatus.FAILED, result.status());
        assertEquals(ConnectionState.READY,
                f.broker.snapshot(A).value(Attribute.CONNECTION, ConnectionState.class));
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void pendingConnectIsNotCancelledByIntermediateRefresh() throws Exception {
        Fixture f = new Fixture(true, false);
        f.connect("Test Connect", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class) == ConnectionState.READY);
        f.disconnect("Test Connect", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class)
                == ConnectionState.DISCONNECTED);
        f.results.clear();
        f.audio.connect = () -> { };
        f.broker.submit(A, new Command.Connect());
        // A refresh that still reports "not connected" while the request is in flight must not
        // cancel or fail the pending command.
        f.broker.onSystemFacts(SystemFacts.disconnected(A, true, "Test Connect"));
        assertTrue(f.results.poll(200, TimeUnit.MILLISECONDS) == null);
        f.connect("Test Connect", A);
        CommandResult result = f.results.poll(2, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(CommandStatus.CONFIRMED, result.status());
        f.broker.shutdown();
    }

    @Test
    public void repeatedDisconnectedFactsDoNotRepublishOrResetEpoch() {
        Fixture f = new Fixture(false, true);
        f.disconnect("Test Idle", A);
        DeviceSnapshot settled = f.broker.snapshot(A);
        assertNotNull(settled);
        assertEquals(ConnectionState.DISCONNECTED,
                settled.value(Attribute.CONNECTION, ConnectionState.class));
        int events = f.snapshots.size();

        f.disconnect("Test Idle", A);
        f.disconnect("Test Idle", A);

        assertEquals(events, f.snapshots.size());
        DeviceSnapshot after = f.broker.snapshot(A);
        assertEquals(settled.revision(), after.revision());
        assertEquals(settled.sessionEpoch(), after.sessionEpoch());

        // A real identity change is still published once, without opening a new connection epoch.
        f.broker.onSystemFacts(new SystemFacts(A, true, false, false, "Test Idle Renamed",
                java.util.Set.of()));
        assertEquals(events + 1, f.snapshots.size());
        assertEquals("Test Idle Renamed", f.broker.snapshot(A).identity().bluetoothName());
        assertEquals(settled.sessionEpoch(), f.broker.snapshot(A).sessionEpoch());
        f.broker.shutdown();
    }

    @Test(timeout = 6000)
    public void aRealDisconnectPublishesOnceThenRepeatedFactsAreIgnored() throws Exception {
        Fixture f = new Fixture(true, true);
        f.connect("Test Disconnect Once", A);
        f.awaitSnapshot(A, s -> s.value(Attribute.CONNECTION, ConnectionState.class)
                == ConnectionState.READY);
        f.snapshots.clear();

        f.disconnect("Test Disconnect Once", A);
        assertEquals(1, f.snapshots.size());
        DeviceSnapshot disconnected = f.broker.snapshot(A);
        assertEquals(ConnectionState.DISCONNECTED,
                disconnected.value(Attribute.CONNECTION, ConnectionState.class));

        f.disconnect("Test Disconnect Once", A);
        assertEquals(1, f.snapshots.size());
        assertEquals(disconnected.revision(), f.broker.snapshot(A).revision());
        assertEquals(disconnected.sessionEpoch(), f.broker.snapshot(A).sessionEpoch());
        f.broker.shutdown();
    }

    @Test
    public void audioActionQueueHandsActionsToTheSystemProcess() {
        AudioActionQueue queue = new AudioActionQueue();
        AudioActionQueue.Action action = queue.enqueue(A, AudioActionQueue.DISCONNECT);
        assertEquals(A.address(), action.address());
        assertEquals(AudioActionQueue.DISCONNECT, action.action());
        List<AudioActionQueue.Action> drained = queue.drain();
        assertEquals(1, drained.size());
        assertEquals(action.token(), drained.get(0).token());
        assertTrue(queue.drain().isEmpty());
        assertNull(queue.takeResult(action.token()));
        queue.report(action.token(), true);
        assertEquals(Boolean.TRUE, queue.takeResult(action.token()));
        assertNull(queue.takeResult(action.token()));
    }

    @Test(timeout = 6000)
    public void queuedAudioControllerWaitsForTheSystemProcessReport() throws Exception {
        AudioActionQueue queue = new AudioActionQueue();
        QueuedAudioController controller = new QueuedAudioController(queue, 2_000L);
        Thread worker = new Thread(() -> {
            long deadline = System.currentTimeMillis() + 2_000L;
            while (System.currentTimeMillis() < deadline) {
                for (AudioActionQueue.Action action : queue.drain()) {
                    queue.report(action.token(), true);
                }
                try {
                    Thread.sleep(20L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
        worker.start();
        assertTrue(controller.disconnect(A));
        worker.join(2_500L);

        AudioActionQueue silent = new AudioActionQueue();
        QueuedAudioController ignored = new QueuedAudioController(silent, 200L);
        assertFalse(ignored.disconnect(A));
    }

    private static final class Fixture {
        final FakeAdapter adapter;
        final TestAudio audio = new TestAudio();
        final Broker broker;
        final BlockingQueue<CommandResult> results = new LinkedBlockingQueue<>();
        final ConcurrentLinkedQueue<DeviceSnapshot> snapshots = new ConcurrentLinkedQueue<>();
        final TestClock clock = new TestClock();
        final InMemoryStateStore store = new InMemoryStateStore();

        Fixture(boolean noiseCapable, boolean ackOnly) {
            // BATTERY is always available; protocol capability is optionally added below.
            CapabilitySet.Builder builder = CapabilitySet.builder().verified(Capability.BATTERY);
            if (noiseCapable) builder.verified(Capability.NOISE_MODES, Capability.CODEC_SELECTION);
            adapter = new FakeAdapter(builder.build(), ackOnly);
            broker = new Broker(List.of(adapter), clock,
                    new RuntimeConfig(400, 10_000, 40, 80),
                    (id, spec) -> new DummyTransport(), audio, store);
            broker.addListener(new BrokerListener() {
                @Override public void onSnapshot(DeviceSnapshot snapshot) { snapshots.add(snapshot); }
                @Override public void onCommandResult(CommandResult result) { results.add(result); }
            });
            audio.broker = broker;
        }

        void connect(String name, DeviceId id) {
            broker.onSystemFacts(new SystemFacts(id, true, true, false, name,
                    java.util.Set.of()));
        }

        void disconnect(String name, DeviceId id) {
            broker.onSystemFacts(SystemFacts.disconnected(id, true, name));
        }

        void awaitSnapshot(DeviceId id, java.util.function.Predicate<DeviceSnapshot> predicate)
                throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < deadline) {
                DeviceSnapshot snapshot = broker.snapshot(id);
                if (snapshot != null && predicate.test(snapshot)) return;
                Thread.sleep(10);
            }
            throw new AssertionError("snapshot condition not met for " + id + ": " + broker.snapshot(id));
        }
    }

    private static final class TestAudio implements AudioController {
        Broker broker;
        volatile Runnable disconnect;
        volatile Runnable connect;
        volatile boolean accept = true;

        @Override public boolean connect(DeviceId deviceId) {
            Runnable action = connect;
            if (action != null) action.run();
            return accept;
        }

        @Override public boolean disconnect(DeviceId deviceId) {
            Runnable action = disconnect;
            if (action != null) action.run();
            return accept;
        }
    }

    private static final class TestClock implements Clock {
        @Override public long nowMillis() { return System.currentTimeMillis(); }
    }

    private static final class DummyTransport implements ByteTransport {
        private final java.util.concurrent.atomic.AtomicBoolean open = new java.util.concurrent.atomic.AtomicBoolean(true);
        private final ByteArrayInputStream input = new ByteArrayInputStream(new byte[0]);
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        @Override public InputStream input() { return input; }
        @Override public OutputStream output() { return output; }
        @Override public boolean isOpen() { return open.get(); }
        @Override public void close() { open.set(false); }
    }

    private static final class FakeAdapter implements EarphoneAdapter {
        final CapabilitySet capabilities;
        final boolean ackOnly;
        final List<FakeSession> sessions = new CopyOnWriteArrayList<>();
        FakeAdapter(CapabilitySet capabilities, boolean ackOnly) {
            this.capabilities = capabilities;
            this.ackOnly = ackOnly;
        }
        @Override public String id() { return "fake"; }
        @Override public boolean matches(DeviceIdentity identity, SystemFacts facts) {
            return identity.displayName().startsWith("Test");
        }
        @Override public TransportSpec transportSpec(DeviceIdentity identity, SystemFacts facts) {
            return TransportSpec.rfcomm("00000000-0000-0000-0000-000000000001", 15);
        }
        @Override public CapabilitySet capabilities(DeviceIdentity identity, SystemFacts facts,
                                                    DeviceSnapshot knownState) {
            return capabilities;
        }
        @Override public EarphoneSession open(DeviceIdentity identity, SessionContext context) {
            FakeSession session = new FakeSession(context);
            sessions.add(session);
            return session;
        }
        FakeSession session(DeviceId id) {
            for (int i = sessions.size() - 1; i >= 0; i--) {
                if (sessions.get(i).context.deviceId().equals(id)) return sessions.get(i);
            }
            return null;
        }
        void awaitSessionCount(int count) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < deadline) {
                if (sessions.size() >= count) return;
                Thread.sleep(10);
            }
            throw new AssertionError("expected " + count + " sessions, got " + sessions.size());
        }
    }

    private static final class FakeSession implements EarphoneSession {
        final SessionContext context;
        final List<Command> submitted = new CopyOnWriteArrayList<>();
        final CountDownLatch closed = new CountDownLatch(1);
        final CountDownLatch firstSubmit = new CountDownLatch(1);
        volatile boolean accepted;
        volatile boolean transportClosed;

        FakeSession(SessionContext context) { this.context = context; }

        @Override
        public void start(ByteTransport transport) {
            context.listener().publish(Attribute.BATTERY, new BatteryState(
                    context.deviceId().equals(A) ? 80 : 40, null, null, null, null, null),
                    Source.REPORTED);
            context.listener().publish(Attribute.NOISE_MODE, NoiseMode.OFF, Source.REPORTED);
            context.listener().publish(Attribute.PROTOCOL_READY, true, Source.REPORTED);
            try {
                while (closed.getCount() > 0) {
                    if (!closed.await(20, TimeUnit.MILLISECONDS)) {
                        if (!transport.isOpen()) break;
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                transportClosed = !transport.isOpen();
                if (!transport.isOpen()) closed.countDown();
            }
        }

        @Override
        public void submit(Command command) {
            submitted.add(command);
            context.listener().commandAccepted(command);
            accepted = true;
            firstSubmit.countDown();
        }

        @Override
        public void close() {
            closed.countDown();
            transportClosed = true;
        }

        void end() {
            closed.countDown();
        }

        void publish(Attribute attribute, Object value, Source source) {
            context.listener().publish(attribute, value, source);
        }

        void confirm(Command command) {
            if (command instanceof Command.SetNoiseMode) {
                publish(Attribute.NOISE_MODE, ((Command.SetNoiseMode) command).mode(), Source.CONFIRMED);
            } else if (command instanceof Command.SetCodec) {
                publish(Attribute.CODEC, ((Command.SetCodec) command).codec(), Source.CONFIRMED);
            } else if (command instanceof Command.SetLowLatency) {
                publish(Attribute.LOW_LATENCY, ((Command.SetLowLatency) command).enabled(), Source.CONFIRMED);
            }
            context.listener().commandConfirmed(command);
        }

        void lateConfirmOnly(Command command) {
            context.listener().commandConfirmed(command);
        }

        void awaitSubmitted(int count) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (System.nanoTime() < deadline) {
                if (submitted.size() >= count) return;
                Thread.sleep(5);
            }
            throw new AssertionError("command was not submitted");
        }
    }
}
