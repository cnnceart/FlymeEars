package io.github.cnnceart.flymeears.oppo;

import static org.junit.Assert.fail;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Clock;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.SessionListener;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.protocol.OppoWireCodec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** 测试替身：可注入字节的 transport、可记录回调的 listener、可控时钟。 */
final class OppoTestSupport {
    static final String DEVICE_ADDRESS = "AA:BB:CC:DD:EE:FF";

    private OppoTestSupport() {
    }

    static byte[] hex(String value) {
        String compact = value.replaceAll("[^0-9a-fA-F]", "");
        byte[] out = new byte[compact.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(compact.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static byte[] frame(int command, String payloadHex) {
        return OppoWireCodec.packet(command, hex(payloadHex));
    }

    static byte[] frame(int command, byte[] payload) {
        return OppoWireCodec.packet(command, payload);
    }

    /** 组装 0x0112 多设备表 payload：每项 {mac, name, flagsHex}。 */
    static byte[] multiConnectPayload(String[][] devices) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x00);
        out.write(devices.length);
        for (String[] device : devices) {
            for (String part : device[0].split(":")) {
                out.write(Integer.parseInt(part, 16));
            }
            byte[] name = device[1].getBytes(StandardCharsets.UTF_8);
            out.write(4 + name.length);
            out.write(2);
            out.write(Integer.parseInt(device[2], 16));
            out.write(name.length);
            out.write(name, 0, name.length);
        }
        return out.toByteArray();
    }

    /** 组装 0x0116 回传的滤波系数结构：03 | len(LE16) | data | uid(BE)。 */
    static byte[] hearingFilterBlob(byte[] data, int uid) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x03);
        out.write(data.length & 0xFF);
        out.write((data.length >>> 8) & 0xFF);
        out.write(data, 0, data.length);
        out.write((uid >>> 24) & 0xFF);
        out.write((uid >>> 16) & 0xFF);
        out.write((uid >>> 8) & 0xFF);
        out.write(uid & 0xFF);
        return out.toByteArray();
    }

    static void await(String what, BooleanSupplier condition) {
        await(what, condition, 3000L);
    }

    static void await(String what, BooleanSupplier condition, long timeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(5L);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                fail("interrupted while waiting for " + what);
            }
        }
        fail("timed out waiting for " + what);
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    static SessionFixture open(String modelName, MutableClock clock) {
        return open(modelName, clock, 1L);
    }

    static SessionFixture open(String modelName, MutableClock clock, long epoch) {
        OppoEncoAdapter adapter = new OppoEncoAdapter();
        DeviceIdentity identity = new DeviceIdentity(DeviceId.bluetooth(DEVICE_ADDRESS),
                modelName, null, adapter.id());
        RecordingListener listener = new RecordingListener();
        SessionContext context = new SessionContext(identity, epoch, clock, listener);
        OppoEncoSession session = (OppoEncoSession) adapter.open(identity, context);
        FakeTransport transport = new FakeTransport();
        Thread reader = new Thread(() -> session.start(transport), "test-oppo-reader-" + epoch);
        reader.setDaemon(true);
        reader.start();
        transport.awaitWritten(OppoWireCodec.QUERY_NOTIFICATION_SUPPORT);
        return new SessionFixture(session, transport, listener, reader, identity);
    }

    static final class MutableClock implements Clock {
        private volatile long now;

        MutableClock(long now) {
            this.now = now;
        }

        @Override
        public long nowMillis() {
            return now;
        }

        void advance(long millis) {
            now += millis;
        }
    }

    static final class FakeTransport implements ByteTransport {
        private static final byte[] EOF = new byte[0];
        private final BlockingQueue<byte[]> inbound = new LinkedBlockingQueue<>();
        private final Object lock = new Object();
        private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        private final List<String> writeThreads = new CopyOnWriteArrayList<>();
        private final AtomicBoolean open = new AtomicBoolean(true);

        private final InputStream input = new InputStream() {
            private byte[] current;
            private int position;

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                int count = read(one, 0, 1);
                return count < 0 ? -1 : one[0] & 0xFF;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                if (length == 0) {
                    return 0;
                }
                if (!open.get()) {
                    return -1;
                }
                if (current == null || position >= current.length) {
                    byte[] chunk;
                    try {
                        chunk = inbound.take();
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException("reader interrupted");
                    }
                    if (chunk == EOF) {
                        return -1;
                    }
                    current = chunk;
                    position = 0;
                }
                int count = Math.min(length, current.length - position);
                System.arraycopy(current, position, buffer, offset, count);
                position += count;
                return count;
            }
        };

        private final OutputStream output = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                write(new byte[]{(byte) value}, 0, 1);
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                if (!open.get()) {
                    throw new IOException("transport closed");
                }
                synchronized (lock) {
                    captured.write(buffer, offset, length);
                }
                writeThreads.add(Thread.currentThread().getName());
            }
        };

        void feed(byte[] bytes) {
            inbound.offer(bytes);
        }

        @Override
        public InputStream input() {
            return input;
        }

        @Override
        public OutputStream output() {
            return output;
        }

        @Override
        public boolean isOpen() {
            return open.get();
        }

        @Override
        public void close() {
            if (open.compareAndSet(true, false)) {
                inbound.offer(EOF);
            }
        }

        byte[] capturedBytes() {
            synchronized (lock) {
                return captured.toByteArray();
            }
        }

        List<OppoWireCodec.Frame> writtenFrames() {
            return new OppoWireCodec.Decoder().offer(capturedBytes());
        }

        boolean hasWritten(int command) {
            for (OppoWireCodec.Frame frame : writtenFrames()) {
                if (frame.command() == command) {
                    return true;
                }
            }
            return false;
        }

        boolean hasWrittenBytes(int command, byte[] payload) {
            for (OppoWireCodec.Frame frame : writtenFrames()) {
                if (frame.command() == command && Arrays.equals(frame.payload(), payload)) {
                    return true;
                }
            }
            return false;
        }

        int countWritten(int command) {
            int count = 0;
            for (OppoWireCodec.Frame frame : writtenFrames()) {
                if (frame.command() == command) {
                    count++;
                }
            }
            return count;
        }

        int countWrittenBytes(int command, byte[] payload) {
            int count = 0;
            for (OppoWireCodec.Frame frame : writtenFrames()) {
                if (frame.command() == command && Arrays.equals(frame.payload(), payload)) {
                    count++;
                }
            }
            return count;
        }

        void awaitWritten(int command) {
            await("written frame 0x" + Integer.toHexString(command), () -> hasWritten(command));
        }

        List<String> writeThreads() {
            return new ArrayList<>(writeThreads);
        }
    }

    static final class RecordingListener implements SessionListener {
        static final class Publication {
            final Attribute attribute;
            final Object value;
            final Source source;

            Publication(Attribute attribute, Object value, Source source) {
                this.attribute = attribute;
                this.value = value;
                this.source = source;
            }
        }

        final List<Publication> publications = new CopyOnWriteArrayList<>();
        final List<CapabilitySet> capabilityChanges = new CopyOnWriteArrayList<>();
        final List<Command> accepted = new CopyOnWriteArrayList<>();
        final List<Command> confirmed = new CopyOnWriteArrayList<>();
        final List<Command> rejected = new CopyOnWriteArrayList<>();
        final List<Command> failed = new CopyOnWriteArrayList<>();
        final List<String> logs = new CopyOnWriteArrayList<>();

        @Override
        public void publish(Attribute attribute, Object value, Source source) {
            publications.add(new Publication(attribute, value, source));
        }

        @Override
        public void capabilitiesChanged(CapabilitySet capabilities) {
            capabilityChanges.add(capabilities);
        }

        @Override
        public void commandAccepted(Command command) {
            accepted.add(command);
        }

        @Override
        public void commandConfirmed(Command command) {
            confirmed.add(command);
        }

        @Override
        public void commandRejected(Command command, String reason) {
            rejected.add(command);
        }

        @Override
        public void commandFailed(Command command, String reason) {
            failed.add(command);
        }

        @Override
        public void log(String message) {
            logs.add(message == null ? "" : message);
        }

        List<Publication> publicationsOf(Attribute attribute) {
            List<Publication> out = new ArrayList<>();
            for (Publication publication : publications) {
                if (publication.attribute == attribute) {
                    out.add(publication);
                }
            }
            return out;
        }

        Publication lastPublication(Attribute attribute) {
            List<Publication> list = publicationsOf(attribute);
            return list.isEmpty() ? null : list.get(list.size() - 1);
        }

        CapabilitySet lastCapabilities() {
            return capabilityChanges.isEmpty() ? null
                    : capabilityChanges.get(capabilityChanges.size() - 1);
        }

        void awaitPublication(Attribute attribute, Source source) {
            await("publication " + attribute + "/" + source, () -> {
                for (Publication publication : publications) {
                    if (publication.attribute == attribute && publication.source == source) {
                        return true;
                    }
                }
                return false;
            });
        }

        void awaitAccepted(Command command) {
            await("command accepted " + command.kind(), () -> accepted.contains(command));
        }

        void awaitConfirmed(Command command) {
            await("command confirmed " + command.kind(), () -> confirmed.contains(command));
        }
    }

    static final class SessionFixture implements AutoCloseable {
        final OppoEncoSession session;
        final FakeTransport transport;
        final RecordingListener listener;
        final Thread reader;
        final DeviceIdentity identity;

        SessionFixture(OppoEncoSession session, FakeTransport transport,
                       RecordingListener listener, Thread reader, DeviceIdentity identity) {
            this.session = session;
            this.transport = transport;
            this.listener = listener;
            this.reader = reader;
            this.identity = identity;
        }

        @Override
        public void close() {
            session.close();
            transport.close();
            try {
                reader.join(2000L);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
            if (reader.isAlive()) {
                fail("session read loop did not stop");
            }
        }
    }
}
