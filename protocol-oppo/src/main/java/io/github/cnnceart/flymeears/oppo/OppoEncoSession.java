package io.github.cnnceart.flymeears.oppo;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Clock;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DualDevice;
import io.github.cnnceart.flymeears.core.EarphoneSession;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.SessionListener;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.core.WearState;
import io.github.cnnceart.flymeears.protocol.AncMapper;
import io.github.cnnceart.flymeears.protocol.EqMapper;
import io.github.cnnceart.flymeears.protocol.OppoWireCodec;
import io.github.cnnceart.flymeears.protocol.OppoWireConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一次 OPPO Enco 协议会话。
 *
 * <p>每个实例独占自己的读循环（运行在调用 {@link #start} 的 runtime 线程上）、
 * 单线程写队列、generation 与关闭逻辑。{@link #close()} 只释放本会话拥有的资源，
 * 不关闭 runtime 持有的 {@link ByteTransport}，也不会影响其它会话。
 *
 * <p>状态确认原则：命令 ACK 只触发 {@code commandAccepted}；只有设备主动上报或
 * 查询回读的值与待确认命令目标一致时，才发布 {@link Source#CONFIRMED} 并调用
 * {@code commandConfirmed}。没有可靠回读证据的能力不伪造成功。
 */
public final class OppoEncoSession implements EarphoneSession {
    /** 与 runtime 默认命令窗口对齐的回读等待窗口。 */
    static final long READBACK_TIMEOUT_MILLIS = 6_000L;
    private static final long HEARTBEAT_MILLIS = 6_000L;
    private static final long READBACK_DELAY_MILLIS = 300L;
    private static final int HEARING_PROFILE_ID = OppoWireCodec.HEARING_PROFILE_ID;
    private static final String KEY_EQ = "EQ";
    private static final AtomicInteger SESSION_IDS = new AtomicInteger();
    private static final DateTimeFormatter CURVE_NAME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.ROOT)
                    .withZone(ZoneId.systemDefault());

    private static final byte[][] INITIAL_QUERIES = {
            OppoWireCodec.QUERY_NOTIFICATION_SUPPORT_PACKET,
            OppoWireCodec.QUERY_BATTERY_PACKET,
            OppoWireCodec.QUERY_ANC_PACKET,
            OppoWireCodec.packet(OppoProtocol.QUERY_EAR_STATUS),
            OppoWireCodec.packet(OppoProtocol.QUERY_EQ_MODE),
            OppoWireCodec.packet(OppoProtocol.QUERY_CODEC),
            OppoWireCodec.packet(OppoProtocol.QUERY_CODEC_LIST),
            OppoWireCodec.packet(OppoProtocol.QUERY_MULTI_CONNECT)
    };

    private static final byte[][] REFRESH_QUERIES = {
            OppoWireCodec.QUERY_BATTERY_PACKET,
            OppoWireCodec.QUERY_ANC_PACKET,
            OppoWireCodec.packet(OppoProtocol.QUERY_EAR_STATUS),
            OppoWireCodec.packet(OppoProtocol.QUERY_EQ_MODE),
            OppoWireCodec.packet(OppoProtocol.QUERY_CODEC),
            OppoWireCodec.packet(OppoProtocol.QUERY_CODEC_LIST),
            OppoWireCodec.packet(OppoProtocol.QUERY_MULTI_CONNECT)
    };

    private final SessionContext context;
    private final SessionListener listener;
    private final Clock clock;
    private final DeviceId deviceId;
    private final OppoDeviceProfile profile;
    private final OppoWireConfig wireConfig;
    private final int sessionId;
    private final ScheduledExecutorService writer;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicLong generation = new AtomicLong();
    private final Object stateLock = new Object();

    private volatile ByteTransport transport;
    private volatile InputStream input;
    private volatile OutputStream output;
    private volatile Thread readerThread;

    private CapabilitySet capabilities;
    private final Map<String, Pending> pending = new LinkedHashMap<>();
    private final List<AckExpectation> ackExpectations = new ArrayList<>();
    private boolean protocolReady;
    private boolean highResolutionRequested;
    private int knownCodecWire = -1;
    private BatteryState lastBattery = BatteryState.unknown();
    private WearState lastWear = new WearState(null, null, null, null);

    OppoEncoSession(SessionContext context, OppoDeviceProfile profile) {
        this.context = Objects.requireNonNull(context, "context");
        this.listener = context.listener();
        this.clock = context.clock();
        this.deviceId = context.deviceId();
        this.profile = Objects.requireNonNull(profile, "profile");
        this.wireConfig = profile.wireConfig();
        this.capabilities = profile.capabilities();
        this.sessionId = SESSION_IDS.incrementAndGet();
        this.writer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "FlymeEars-oppo-" + sessionId + "-writer");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public void start(ByteTransport transport) {
        Objects.requireNonNull(transport, "transport");
        if (closed.get() || !started.compareAndSet(false, true)) {
            return;
        }
        this.transport = transport;
        this.readerThread = Thread.currentThread();
        try {
            this.input = transport.input();
            this.output = transport.output();
        } catch (IOException | RuntimeException error) {
            log("failed to open transport streams: " + describe(error));
            this.readerThread = null;
            return;
        }
        enqueueWrite(0L, INITIAL_QUERIES);
        try {
            writer.scheduleWithFixedDelay(() -> {
                if (!closed.get()) {
                    enqueueWrite(0L, REFRESH_QUERIES);
                }
            }, HEARTBEAT_MILLIS, HEARTBEAT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // Closed concurrently; nothing to schedule.
        }
        try {
            OppoWireCodec.Decoder decoder = new OppoWireCodec.Decoder();
            byte[] buffer = new byte[256];
            InputStream in = input;
            while (!closed.get()) {
                int count;
                try {
                    count = in.read(buffer);
                } catch (IOException error) {
                    if (!closed.get()) {
                        log("read failed: " + describe(error));
                    }
                    break;
                }
                if (count < 0) {
                    if (!closed.get()) {
                        log("link closed by device");
                    }
                    break;
                }
                if (count == 0) {
                    continue;
                }
                List<OppoWireCodec.Frame> frames =
                        decoder.offer(Arrays.copyOf(buffer, count));
                for (OppoWireCodec.Frame frame : frames) {
                    if (closed.get()) {
                        break;
                    }
                    try {
                        handleFrame(frame);
                    } catch (RuntimeException error) {
                        log("frame handling failed: " + describe(error));
                    }
                }
            }
        } finally {
            // Clear an interrupt sent by close() so the runtime worker thread stays clean.
            if (Thread.currentThread() == readerThread) {
                Thread.interrupted();
            }
            readerThread = null;
        }
    }

    @Override
    public void submit(Command command) {
        if (command == null) {
            return;
        }
        if (closed.get()) {
            notifyFailed(command, "session is closed");
            return;
        }
        if (command instanceof Command.Refresh) {
            enqueueWrite(0L, REFRESH_QUERIES);
            return;
        }
        if (command instanceof Command.RenameLocal) {
            log("RenameLocal is handled by the runtime, not by the OPPO adapter");
            return;
        }
        if (command instanceof Command.Connect || command instanceof Command.Disconnect) {
            log("connect/disconnect is handled by the runtime");
            return;
        }
        if (output == null || transport == null || !transport.isOpen()) {
            notifyFailed(command, "transport is not ready");
            return;
        }
        long now = clock.nowMillis();
        if (command instanceof Command.SetNoiseMode) {
            submitNoiseMode((Command.SetNoiseMode) command, now);
        } else if (command instanceof Command.SetNoiseLevel) {
            submitNoiseLevel((Command.SetNoiseLevel) command, now);
        } else if (command instanceof Command.SetCodec) {
            submitCodec((Command.SetCodec) command, now);
        } else if (command instanceof Command.SetHighResolution) {
            submitHighResolution((Command.SetHighResolution) command, now);
        } else if (command instanceof Command.SetEqPreset) {
            submitEqPreset((Command.SetEqPreset) command, now);
        } else if (command instanceof Command.SetCustomEq) {
            submitCustomEq((Command.SetCustomEq) command, now);
        } else if (command instanceof Command.SetLowLatency) {
            submitLowLatency((Command.SetLowLatency) command, now);
        } else if (command instanceof Command.SetDualConnection) {
            submitDualConnection((Command.SetDualConnection) command, now);
        } else if (command instanceof Command.FindEarphone) {
            submitFindEarphone((Command.FindEarphone) command, now);
        } else {
            notifyRejected(command, "unsupported command: " + command.kind());
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        generation.incrementAndGet();
        Thread reader = readerThread;
        readerThread = null;
        if (reader != null && reader != Thread.currentThread()) {
            reader.interrupt();
        }
        writer.shutdownNow();
        synchronized (stateLock) {
            pending.clear();
            ackExpectations.clear();
        }
    }

    /** 测试用：会话 generation，close 时递增，写队列据此丢弃迟到任务。 */
    long generation() {
        return generation.get();
    }

    boolean isClosed() {
        return closed.get();
    }

    // ---------------------------------------------------------------- commands

    private void submitNoiseMode(Command.SetNoiseMode command, long now) {
        int primary = AncMapper.toPrimary(flymeMode(command.mode()), wireConfig);
        if (primary < 0) {
            notifyRejected(command, "unsupported noise mode: " + command.mode());
            return;
        }
        byte[] frame = OppoWireCodec.setAnc(primary);
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_ANC_ACK, command, now);
            enqueueWrite(0L, frame);
            enqueueWrite(READBACK_DELAY_MILLIS, OppoWireCodec.QUERY_ANC_PACKET);
        }
    }

    private void submitNoiseLevel(Command.SetNoiseLevel command, long now) {
        int primary = AncMapper.levelToPrimary(flymeLevel(command.level()));
        if (primary < 0) {
            notifyRejected(command, "unsupported noise level: " + command.level());
            return;
        }
        byte[] frame = OppoWireCodec.setAnc(primary);
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_ANC_ACK, command, now);
            enqueueWrite(0L, frame);
            enqueueWrite(READBACK_DELAY_MILLIS, OppoWireCodec.QUERY_ANC_PACKET);
        }
    }

    private void submitCodec(Command.SetCodec command, long now) {
        int wire = codecToWire(command.codec());
        if (wire < 0) {
            notifyRejected(command, "codec is not selectable over the OPPO protocol: "
                    + command.codec());
            return;
        }
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            boolean hiRes = highResolutionRequested && wire == OppoWireCodec.CODEC_LHDC;
            byte[] frame = OppoWireCodec.setCodec(wire, hiRes);
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_CODEC_ACK, command, now);
            enqueueWrite(0L, frame);
            enqueueWrite(READBACK_DELAY_MILLIS, OppoWireCodec.packet(OppoProtocol.QUERY_CODEC));
        }
    }

    private void submitHighResolution(Command.SetHighResolution command, long now) {
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            // Hi-Res 仅适用于 LHDC：开启时强制 LHDC；关闭时保留已知编码（未知则用 LHDC）。
            int wire = command.enabled()
                    ? OppoWireCodec.CODEC_LHDC
                    : (knownCodecWire >= 0 ? knownCodecWire : OppoWireCodec.CODEC_LHDC);
            highResolutionRequested = command.enabled();
            // 现有文档里 0x0114 只回传编码 id，不含 Hi-Res 位；ACK 不等于成功，
            // 所以这里只登记待确认与 ACK 期望，绝不凭 ACK/编码回读伪造 HI_RES。
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_CODEC_ACK, command, now);
            enqueueWrite(0L, OppoWireCodec.setCodec(wire, command.enabled()));
            enqueueWrite(READBACK_DELAY_MILLIS, OppoWireCodec.packet(OppoProtocol.QUERY_CODEC));
        }
    }

    private void submitEqPreset(Command.SetEqPreset command, long now) {
        byte[] frame = OppoWireCodec.packet(OppoProtocol.SET_EQ_MODE,
                new byte[]{(byte) command.preset()});
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_EQ_MODE_ACK, command, now);
            enqueueWrite(0L, frame);
            enqueueWrite(READBACK_DELAY_MILLIS, OppoWireCodec.packet(OppoProtocol.QUERY_EQ_MODE));
        }
    }

    private void submitCustomEq(Command.SetCustomEq command, long now) {
        int[] bands = customBands(command.decibels());
        if (bands == null) {
            notifyRejected(command, "custom EQ expects a 10-band or 6-band curve");
            return;
        }
        String label = CURVE_NAME_FORMAT.format(Instant.ofEpochMilli(now));
        byte[] select = OppoWireCodec.selectHearingProfile(HEARING_PROFILE_ID);
        byte[] curve = OppoWireCodec.hearingCurve(bands, bands, HEARING_PROFILE_ID, label);
        byte[] filter = OppoWireCodec.hearingFilterRequest(bands, bands, HEARING_PROFILE_ID);
        byte[] enable = OppoWireCodec.featureSwitch(OppoWireCodec.FEATURE_PERSONAL_SOUND, true);
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            registerPendingLocked(command, now, bands, HEARING_PROFILE_ID);
            addAckLocked(OppoProtocol.SET_HEARING_PROFILE_ACK, command, now);
            addAckLocked(OppoProtocol.SET_HEARING_CURVE_ACK, command, now);
            // 黄金听感开关的 ACK 属于内部帧，消费掉以免被误认成后续双连命令的 ACK。
            addAckLocked(OppoProtocol.SET_FEATURE_ACK, null, now);
            // 四帧必须连续写出，合并成一个写任务。
            enqueueWrite(0L, select, curve, filter, enable);
        }
    }

    private void submitLowLatency(Command.SetLowLatency command, long now) {
        byte[] frame = OppoWireCodec.featureSwitch(OppoWireCodec.FEATURE_GAME_MODE,
                command.enabled());
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            // 游戏模式没有已验证的独立 ACK / 回读，因此不登记 ACK 期望、不伪造确认。
            registerPendingLocked(command, now, null, -1);
            enqueueWrite(0L, frame);
        }
    }

    private void submitDualConnection(Command.SetDualConnection command, long now) {
        byte[] frame = OppoWireCodec.featureSwitch(OppoWireCodec.FEATURE_DUAL_CONNECTION,
                command.enabled());
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_FEATURE_ACK, command, now);
            enqueueWrite(0L, frame);
            enqueueWrite(READBACK_DELAY_MILLIS,
                    OppoWireCodec.packet(OppoProtocol.QUERY_MULTI_CONNECT));
        }
    }

    private void submitFindEarphone(Command.FindEarphone command, long now) {
        byte[] frame = OppoWireCodec.packet(OppoProtocol.SET_FIND_MODE,
                new byte[]{(byte) (command.ring() ? 1 : 0)});
        synchronized (stateLock) {
            if (closed.get()) {
                return;
            }
            registerPendingLocked(command, now, null, -1);
            addAckLocked(OppoProtocol.SET_FIND_MODE_ACK, command, now);
            enqueueWrite(0L, frame);
        }
    }

    private void registerPendingLocked(Command command, long now, int[] customBands,
                                       int customProfileId) {
        pruneExpiredLocked(now);
        pending.remove(command.key());
        pending.put(command.key(), new Pending(command, now, now + READBACK_TIMEOUT_MILLIS,
                customBands, customProfileId));
    }

    private void addAckLocked(int ackCommand, Command command, long now) {
        ackExpectations.add(new AckExpectation(ackCommand, command,
                now + READBACK_TIMEOUT_MILLIS));
    }

    // ---------------------------------------------------------------- writer

    private void enqueueWrite(long delayMillis, byte[]... frames) {
        if (frames == null || frames.length == 0 || closed.get()) {
            return;
        }
        int total = 0;
        for (byte[] frame : frames) {
            if (frame == null || frame.length == 0) {
                return;
            }
            total += frame.length;
        }
        byte[] data = new byte[total];
        int offset = 0;
        for (byte[] frame : frames) {
            System.arraycopy(frame, 0, data, offset, frame.length);
            offset += frame.length;
        }
        long ticket = generation.get();
        try {
            writer.schedule(() -> writeBatch(ticket, data), Math.max(0L, delayMillis),
                    TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // Session closed concurrently.
        }
    }

    private void writeBatch(long ticket, byte[] data) {
        if (closed.get() || ticket != generation.get()) {
            return;
        }
        OutputStream stream = output;
        if (stream == null) {
            return;
        }
        try {
            stream.write(data);
            stream.flush();
        } catch (IOException error) {
            if (closed.get()) {
                return;
            }
            String reason = "write failed: " + describe(error);
            log(reason);
            failPendingCommands(reason);
        }
    }

    private void failPendingCommands(String reason) {
        List<Command> commands = new ArrayList<>();
        synchronized (stateLock) {
            for (Pending item : pending.values()) {
                commands.add(item.command);
            }
            pending.clear();
            ackExpectations.clear();
        }
        for (Command command : commands) {
            notifyFailed(command, reason);
        }
    }

    // ---------------------------------------------------------------- reader

    private void handleFrame(OppoWireCodec.Frame frame) {
        if (closed.get()) {
            return;
        }
        log("rx cmd=0x" + String.format(Locale.ROOT, "%04X", frame.command())
                + " payload=" + OppoWireCodec.hex(frame.payload()));
        if (tryHandleHearingFilter(frame)) {
            return;
        }
        int command = frame.command();
        if (command == OppoWireCodec.NOTIFICATION_SUPPORT_RESPONSE) {
            handleNotificationSupport(frame);
        } else if (command == OppoWireCodec.BATTERY_RESPONSE) {
            handleBattery(frame);
        } else if (command == OppoWireCodec.ANC_RESPONSE) {
            handleAnc(frame);
        } else if (command == OppoWireCodec.ACTIVE_REPORT) {
            handleActiveReport(frame);
        } else if (command == OppoProtocol.EAR_STATUS_RESPONSE) {
            handleEarStatus(frame.payload());
        } else if (command == OppoProtocol.CODEC_RESPONSE) {
            handleCodecReadback(frame.payload());
        } else if (command == OppoProtocol.CODEC_LIST_RESPONSE) {
            log("high audio codec list: " + OppoWireCodec.hex(frame.payload()));
        } else if (command == OppoProtocol.EQ_MODE_RESPONSE) {
            handleEqResponse(frame.payload());
        } else if (command == OppoProtocol.EQ_MODE_CHANGED) {
            handleEqNotification(frame.payload());
        } else if (command == OppoProtocol.MULTI_CONNECT_RESPONSE) {
            handleDualDevices(frame.payload());
        } else if (isAckCommand(command)) {
            handleAck(command, frame.payload());
        } else {
            log("unhandled frame cmd=0x" + String.format(Locale.ROOT, "%04X", command));
        }
    }

    private static boolean isAckCommand(int command) {
        return command == OppoProtocol.SET_FIND_MODE_ACK
                || command == OppoProtocol.SET_FEATURE_ACK
                || command == OppoProtocol.SET_ANC_ACK
                || command == OppoProtocol.SET_EQ_MODE_ACK
                || command == OppoProtocol.SET_HEARING_PROFILE_ACK
                || command == OppoProtocol.SET_HEARING_CURVE_ACK
                || command == OppoProtocol.SET_CODEC_ACK;
    }

    private void handleNotificationSupport(OppoWireCodec.Frame frame) {
        byte[] ids = OppoWireCodec.parseNotificationSupport(frame);
        if (ids == null) {
            log("notification support response was rejected or malformed");
            return;
        }
        byte[] subscribable = filterDebugNotifications(ids);
        if (subscribable.length > 0) {
            enqueueWrite(0L, OppoWireCodec.registerNotifications(subscribable));
        }
        markReady();
        refineCapabilitiesFromAdvertisement(ids);
        // 注册完成后再问一次，确保拿到当前电量与模式。
        enqueueWrite(0L, OppoWireCodec.QUERY_BATTERY_PACKET, OppoWireCodec.QUERY_ANC_PACKET);
    }

    private void handleBattery(OppoWireCodec.Frame frame) {
        OppoWireCodec.BatteryState parsed = OppoWireCodec.parseBatteryState(frame);
        if (parsed == null) {
            return;
        }
        BatteryState merged;
        synchronized (stateLock) {
            // 只合并设备上报的组件与充电位；不因在盒/佩戴推断充电。
            lastBattery = mergeBattery(lastBattery, parsed);
            merged = lastBattery;
        }
        if (!merged.hasValue()) {
            return;
        }
        publish(Attribute.BATTERY, merged, Source.REPORTED);
        markReady();
        promoteCapabilities(Capability.BATTERY, Capability.CHARGING_STATE);
    }

    private void handleAnc(OppoWireCodec.Frame frame) {
        OppoWireCodec.AncState state = OppoWireCodec.parseAncState(frame);
        if (state == null) {
            return;
        }
        NoiseMode mode = noiseModeFromFlyme(AncMapper.toFlymeMode(state, wireConfig));
        NoiseLevel level = noiseLevelFromMapper(AncMapper.primaryToLevel(state.primary()));
        if (mode == null && level == null) {
            log("unrecognized ANC state primary=0x"
                    + String.format(Locale.ROOT, "%02X", state.primary()) + " secondary="
                    + (state.secondary() == null ? "none"
                    : String.format(Locale.ROOT, "%02X", state.secondary())));
            return;
        }
        long now = clock.nowMillis();
        Command modeCommand = null;
        Command levelCommand = null;
        synchronized (stateLock) {
            pruneExpiredLocked(now);
            if (mode != null) {
                Pending item = pending.get(Command.Kind.SET_NOISE_MODE.name());
                if (item != null && item.command instanceof Command.SetNoiseMode
                        && ((Command.SetNoiseMode) item.command).mode() == mode) {
                    pending.remove(item.command.key());
                    modeCommand = item.command;
                }
            }
            if (level != null) {
                Pending item = pending.get(Command.Kind.SET_NOISE_LEVEL.name());
                if (item != null && item.command instanceof Command.SetNoiseLevel
                        && ((Command.SetNoiseLevel) item.command).level() == level) {
                    pending.remove(item.command.key());
                    levelCommand = item.command;
                }
            }
        }
        boolean matched = modeCommand != null || levelCommand != null;
        Source source = matched ? Source.CONFIRMED : Source.REPORTED;
        if (mode != null) {
            publish(Attribute.NOISE_MODE, mode, source);
        }
        if (level != null) {
            publish(Attribute.NOISE_LEVEL, level, source);
        }
        if (modeCommand != null) {
            notifyConfirmed(modeCommand);
        }
        if (levelCommand != null) {
            notifyConfirmed(levelCommand);
        }
        markReady();
        promoteCapabilities(Capability.NOISE_MODES);
        if (level != null) {
            promoteCapabilities(Capability.NOISE_LEVELS);
        }
    }

    private void handleActiveReport(OppoWireCodec.Frame frame) {
        byte[] payload = frame.payload();
        if (payload.length == 0) {
            return;
        }
        int type = payload[0] & 0xFF;
        if (type == OppoProtocol.REPORT_BATTERY) {
            handleBattery(frame);
        } else if (type == OppoProtocol.REPORT_WEAR) {
            applyEarStatus(payload);
        } else if (type == OppoProtocol.REPORT_ANC) {
            handleAnc(frame);
        } else {
            log("unhandled active report type 0x" + String.format(Locale.ROOT, "%02X", type));
        }
    }

    private void handleEarStatus(byte[] payload) {
        if (payload.length < 2 || (payload[0] & 0xFF) != 0) {
            return;
        }
        applyEarStatus(payload);
    }

    private void applyEarStatus(byte[] payload) {
        if (payload.length < 2) {
            return;
        }
        int count = payload[1] & 0xFF;
        int left = -1;
        int right = -1;
        for (int index = 0; index < count; index++) {
            int base = 2 + index * 2;
            if (base + 1 >= payload.length) {
                break;
            }
            int component = payload[base] & 0xFF;
            int value = payload[base + 1] & 0xFF;
            if (component == OppoProtocol.COMPONENT_LEFT) {
                left = value;
            } else if (component == OppoProtocol.COMPONENT_RIGHT) {
                right = value;
            }
        }
        WearState merged;
        synchronized (stateLock) {
            lastWear = mergeWear(lastWear, left, right);
            merged = lastWear;
        }
        if (!merged.hasValue()) {
            return;
        }
        publish(Attribute.WEAR, merged, Source.REPORTED);
        markReady();
        promoteCapabilities(Capability.WEAR_DETECTION);
    }

    private void handleCodecReadback(byte[] payload) {
        if (payload.length < 2 || (payload[0] & 0xFF) != 0) {
            return;
        }
        int wire = payload[1] & 0xFF;
        Codec codec = codecFromWire(wire);
        if (codec == null) {
            log("unrecognized codec id 0x" + String.format(Locale.ROOT, "%02X", wire));
            return;
        }
        long now = clock.nowMillis();
        Command confirmed = null;
        synchronized (stateLock) {
            pruneExpiredLocked(now);
            knownCodecWire = wire;
            Pending item = pending.get(Command.Kind.SET_CODEC.name());
            if (item != null && item.command instanceof Command.SetCodec
                    && ((Command.SetCodec) item.command).codec() == codec) {
                pending.remove(item.command.key());
                confirmed = item.command;
            }
        }
        // 0x0114 只回传编码 id；没有显式 Hi-Res 位时不发布/不确认 HI_RES。
        publish(Attribute.CODEC, codec,
                confirmed != null ? Source.CONFIRMED : Source.REPORTED);
        if (confirmed != null) {
            notifyConfirmed(confirmed);
        }
        markReady();
        promoteCapabilities(Capability.CODEC_SELECTION);
    }

    private void handleEqResponse(byte[] payload) {
        if (payload.length < 2 || (payload[0] & 0xFF) != 0) {
            return;
        }
        handleEqValue(payload[1] & 0xFF);
    }

    private void handleEqNotification(byte[] payload) {
        if (payload.length < 1) {
            return;
        }
        handleEqValue(payload[0] & 0xFF);
    }

    private void handleEqValue(int preset) {
        long now = clock.nowMillis();
        Command confirmed = null;
        synchronized (stateLock) {
            pruneExpiredLocked(now);
            Pending item = pending.get(KEY_EQ);
            if (item != null && item.command instanceof Command.SetEqPreset
                    && ((Command.SetEqPreset) item.command).preset() == preset) {
                pending.remove(KEY_EQ);
                confirmed = item.command;
            }
        }
        if (preset >= 0 && preset <= 255) {
            publish(Attribute.EQ_PRESET, preset,
                    confirmed != null ? Source.CONFIRMED : Source.REPORTED);
        }
        if (confirmed != null) {
            notifyConfirmed(confirmed);
        }
        markReady();
        promoteCapabilities(Capability.EQ_PRESETS);
    }

    private void handleDualDevices(byte[] payload) {
        List<DualDevice> devices = parseDualDevices(payload);
        if (devices == null) {
            return;
        }
        long now = clock.nowMillis();
        Command confirmed = null;
        synchronized (stateLock) {
            pruneExpiredLocked(now);
            Pending item = pending.get(Command.Kind.SET_DUAL_CONNECTION.name());
            if (item != null && item.command instanceof Command.SetDualConnection) {
                boolean enabled = ((Command.SetDualConnection) item.command).enabled();
                if (dualTableMatches(enabled, devices)) {
                    pending.remove(item.command.key());
                    confirmed = item.command;
                }
            }
        }
        boolean dual = devices.size() >= 2;
        Source source = confirmed != null ? Source.CONFIRMED : Source.REPORTED;
        publish(Attribute.DUAL_DEVICES, Collections.unmodifiableList(devices), source);
        if (confirmed != null) {
            publish(Attribute.DUAL_CONNECTION, Boolean.valueOf(dual), Source.CONFIRMED);
            notifyConfirmed(confirmed);
        } else if (!devices.isEmpty()) {
            publish(Attribute.DUAL_CONNECTION, Boolean.valueOf(dual), Source.REPORTED);
        }
        markReady();
        promoteCapabilities(Capability.DUAL_CONNECTION);
    }

    private static boolean dualTableMatches(boolean enabled, List<DualDevice> devices) {
        if (enabled) {
            return devices.size() >= 2;
        }
        return devices.size() == 1 && devices.get(0).current();
    }

    private boolean tryHandleHearingFilter(OppoWireCodec.Frame frame) {
        byte[] payload = frame.payload();
        if (payload.length < 8 || (payload[0] & 0xFF) != 0x03) {
            return false;
        }
        int length = (payload[1] & 0xFF) | ((payload[2] & 0xFF) << 8);
        if (length <= 0 || payload.length != length + 7) {
            return false;
        }
        int offset = 3 + length;
        int uid = ((payload[offset] & 0xFF) << 24)
                | ((payload[offset + 1] & 0xFF) << 16)
                | ((payload[offset + 2] & 0xFF) << 8)
                | (payload[offset + 3] & 0xFF);
        long now = clock.nowMillis();
        Pending matched = null;
        synchronized (stateLock) {
            pruneExpiredLocked(now);
            Pending item = pending.get(KEY_EQ);
            if (item != null && item.command instanceof Command.SetCustomEq
                    && item.customProfileId >= 0 && item.customProfileId == uid) {
                pending.remove(KEY_EQ);
                matched = item;
            }
        }
        if (matched == null) {
            return false;
        }
        byte[] data = Arrays.copyOfRange(payload, 3, 3 + length);
        log("received hearing filter data (" + length + " bytes) for profile"
                + " 0x" + String.format(Locale.ROOT, "%02X", matched.customProfileId));
        // 把耳机回传的滤波系数原样回填，并打开黄金听感。
        enqueueWrite(0L,
                OppoWireCodec.earScanData(data, matched.customProfileId),
                OppoWireCodec.featureSwitch(OppoWireCodec.FEATURE_PERSONAL_SOUND, true));
        int[] bands = matched.customBands == null ? new int[0] : matched.customBands.clone();
        if (bands.length > 0) {
            publish(Attribute.CUSTOM_EQ, bands, Source.CONFIRMED);
        }
        notifyConfirmed(matched.command);
        return true;
    }

    private void handleAck(int ackCommand, byte[] payload) {
        long now = clock.nowMillis();
        int status = payload.length > 0 ? payload[0] & 0xFF : 0;
        AckExpectation matched = null;
        Command accepted = null;
        Command rejected = null;
        synchronized (stateLock) {
            pruneExpiredLocked(now);
            for (int index = 0; index < ackExpectations.size(); index++) {
                if (ackExpectations.get(index).ackCommand == ackCommand) {
                    matched = ackExpectations.remove(index);
                    break;
                }
            }
            if (matched != null && matched.command != null) {
                Pending item = pending.get(matched.command.key());
                if (item != null && item.command == matched.command) {
                    if (status == 0) {
                        if (!item.accepted) {
                            item.accepted = true;
                            accepted = item.command;
                        }
                    } else {
                        pending.remove(matched.command.key());
                        rejected = item.command;
                    }
                }
            }
        }
        if (matched == null) {
            log("unexpected ACK cmd=0x" + String.format(Locale.ROOT, "%04X", ackCommand)
                    + " status=0x" + String.format(Locale.ROOT, "%02X", status));
            return;
        }
        if (accepted != null) {
            notifyAccepted(accepted);
        }
        if (rejected != null) {
            notifyRejected(rejected, "device rejected command with status 0x"
                    + String.format(Locale.ROOT, "%02X", status));
        }
    }

    private void pruneExpiredLocked(long now) {
        Iterator<Map.Entry<String, Pending>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            if (now - iterator.next().getValue().deadlineMillis > 0L) {
                iterator.remove();
            }
        }
        ackExpectations.removeIf(item -> now - item.deadlineMillis > 0L);
    }

    // ---------------------------------------------------------------- capabilities

    private void markReady() {
        synchronized (stateLock) {
            if (protocolReady) {
                return;
            }
            protocolReady = true;
        }
        publish(Attribute.PROTOCOL_READY, Boolean.TRUE, Source.REPORTED);
    }

    /** 对未验证型号：仅有实际回读证据时才把 UNKNOWN 补成 EXPERIMENTAL，绝不升级为 VERIFIED。 */
    private void promoteCapabilities(Capability... caps) {
        CapabilitySet next = null;
        synchronized (stateLock) {
            CapabilitySet candidate = capabilities;
            for (Capability capability : caps) {
                if (candidate.verification(capability) == Verification.UNKNOWN) {
                    candidate = candidate.with(capability, Verification.EXPERIMENTAL);
                }
            }
            if (!candidate.asMap().equals(capabilities.asMap())) {
                capabilities = candidate;
                next = candidate;
            }
        }
        if (next != null) {
            notifyCapabilities(next);
        }
    }

    /**
     * 握手拿到设备主动上报能力表后：
     * 设备未声明某类上报 → 把依赖它的 VERIFIED 声明收窄为 EXPERIMENTAL；
     * 设备声明了 → 把尚未证明的 UNKNOWN 补为 EXPERIMENTAL。
     */
    private void refineCapabilitiesFromAdvertisement(byte[] ids) {
        boolean battery = containsId(ids, OppoProtocol.REPORT_BATTERY);
        boolean wear = containsId(ids, OppoProtocol.REPORT_WEAR);
        boolean anc = containsId(ids, OppoProtocol.REPORT_ANC);
        CapabilitySet next = null;
        synchronized (stateLock) {
            CapabilitySet candidate = capabilities;
            candidate = battery
                    ? promoteOne(candidate, Capability.BATTERY, Capability.CHARGING_STATE)
                    : narrowOne(candidate, Capability.BATTERY, Capability.CHARGING_STATE);
            candidate = wear
                    ? promoteOne(candidate, Capability.WEAR_DETECTION)
                    : narrowOne(candidate, Capability.WEAR_DETECTION);
            candidate = anc
                    ? promoteOne(candidate, Capability.NOISE_MODES, Capability.NOISE_LEVELS)
                    : narrowOne(candidate, Capability.NOISE_MODES, Capability.NOISE_LEVELS);
            if (!candidate.asMap().equals(capabilities.asMap())) {
                capabilities = candidate;
                next = candidate;
            }
        }
        if (next != null) {
            notifyCapabilities(next);
        }
    }

    private static CapabilitySet promoteOne(CapabilitySet set, Capability... caps) {
        CapabilitySet out = set;
        for (Capability capability : caps) {
            if (out.verification(capability) == Verification.UNKNOWN) {
                out = out.with(capability, Verification.EXPERIMENTAL);
            }
        }
        return out;
    }

    private static CapabilitySet narrowOne(CapabilitySet set, Capability... caps) {
        CapabilitySet out = set;
        for (Capability capability : caps) {
            if (out.verification(capability) == Verification.VERIFIED) {
                out = out.with(capability, Verification.EXPERIMENTAL);
            }
        }
        return out;
    }

    private static boolean containsId(byte[] ids, int id) {
        for (byte value : ids) {
            if ((value & 0xFF) == id) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- mapping

    private static int flymeMode(NoiseMode mode) {
        switch (mode) {
            case OFF:
                return AncMapper.MODE_OFF;
            case ANC:
                return AncMapper.MODE_ANC;
            case TRANSPARENCY:
                return AncMapper.MODE_TRANSPARENCY;
            default:
                return AncMapper.MODE_UNKNOWN;
        }
    }

    private static NoiseMode noiseModeFromFlyme(int mode) {
        switch (mode) {
            case AncMapper.MODE_OFF:
                return NoiseMode.OFF;
            case AncMapper.MODE_ANC:
                return NoiseMode.ANC;
            case AncMapper.MODE_TRANSPARENCY:
                return NoiseMode.TRANSPARENCY;
            default:
                return null;
        }
    }

    private static int flymeLevel(NoiseLevel level) {
        switch (level) {
            case SMART:
                return AncMapper.LEVEL_SMART;
            case DEEP:
                return AncMapper.LEVEL_DEEP;
            case BALANCED:
                return AncMapper.LEVEL_BALANCE;
            case LIGHT:
                return AncMapper.LEVEL_LIGHT;
            default:
                return -1;
        }
    }

    private static NoiseLevel noiseLevelFromMapper(int level) {
        switch (level) {
            case AncMapper.LEVEL_SMART:
                return NoiseLevel.SMART;
            case AncMapper.LEVEL_DEEP:
                return NoiseLevel.DEEP;
            case AncMapper.LEVEL_BALANCE:
                return NoiseLevel.BALANCED;
            case AncMapper.LEVEL_LIGHT:
                return NoiseLevel.LIGHT;
            default:
                return null;
        }
    }

    private static int codecToWire(Codec codec) {
        switch (codec) {
            case AAC:
                return OppoWireCodec.CODEC_AAC;
            case LDAC:
                return OppoWireCodec.CODEC_LDAC;
            case LHDC:
                return OppoWireCodec.CODEC_LHDC;
            default:
                // SBC 没有已验证的 OPPO 0x041A 编码值。
                return -1;
        }
    }

    private static Codec codecFromWire(int wire) {
        switch (wire) {
            case OppoWireCodec.CODEC_AAC:
                return Codec.AAC;
            case OppoWireCodec.CODEC_LDAC:
                return Codec.LDAC;
            case OppoWireCodec.CODEC_LHDC:
                return Codec.LHDC;
            default:
                return null;
        }
    }

    /** 10 段原生曲线按现有 EqMapper 折叠；也接受已经是 6 段的设备曲线。 */
    private static int[] customBands(int[] decibels) {
        int[] bands;
        if (decibels.length == EqMapper.NATIVE_BANDS.length) {
            bands = EqMapper.toOppoBands(decibels);
        } else if (decibels.length == 6) {
            bands = decibels.clone();
        } else {
            return null;
        }
        for (int index = 0; index < bands.length; index++) {
            bands[index] = OppoWireCodec.hearStep(bands[index]);
        }
        return bands;
    }

    private static BatteryState mergeBattery(BatteryState previous,
                                             OppoWireCodec.BatteryState reading) {
        BatteryState out = previous == null ? BatteryState.unknown() : previous;
        if (reading.left() != null) {
            out = out.withLeft(reading.left().percent(), reading.left().charging());
        }
        if (reading.right() != null) {
            out = out.withRight(reading.right().percent(), reading.right().charging());
        }
        if (reading.caseBattery() != null) {
            out = out.withCase(reading.caseBattery().percent(),
                    reading.caseBattery().charging());
        }
        return out;
    }

    private static WearState mergeWear(WearState previous, int leftValue, int rightValue) {
        Boolean leftWearing = previous.leftWearing();
        Boolean rightWearing = previous.rightWearing();
        Boolean leftInCase = previous.leftInCase();
        Boolean rightInCase = previous.rightInCase();
        switch (leftValue) {
            case OppoProtocol.EAR_IN_CASE:
                leftWearing = Boolean.FALSE;
                leftInCase = Boolean.TRUE;
                break;
            case OppoProtocol.EAR_OUT_OF_CASE:
                leftWearing = Boolean.FALSE;
                leftInCase = Boolean.FALSE;
                break;
            case OppoProtocol.EAR_WEARING:
                leftWearing = Boolean.TRUE;
                leftInCase = Boolean.FALSE;
                break;
            default:
                break;
        }
        switch (rightValue) {
            case OppoProtocol.EAR_IN_CASE:
                rightWearing = Boolean.FALSE;
                rightInCase = Boolean.TRUE;
                break;
            case OppoProtocol.EAR_OUT_OF_CASE:
                rightWearing = Boolean.FALSE;
                rightInCase = Boolean.FALSE;
                break;
            case OppoProtocol.EAR_WEARING:
                rightWearing = Boolean.TRUE;
                rightInCase = Boolean.FALSE;
                break;
            default:
                break;
        }
        return new WearState(leftWearing, rightWearing, leftInCase, rightInCase);
    }

    private static List<DualDevice> parseDualDevices(byte[] payload) {
        if (payload.length < 2 || (payload[0] & 0xFF) != 0) {
            return null;
        }
        int count = payload[1] & 0xFF;
        int offset = 2;
        List<DualDevice> devices = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            if (offset + 6 > payload.length) {
                return null;
            }
            StringBuilder mac = new StringBuilder(17);
            for (int part = 0; part < 6; part++) {
                if (part > 0) {
                    mac.append(":");
                }
                mac.append(String.format(Locale.ROOT, "%02X", payload[offset + part] & 0xFF));
            }
            offset += 6;
            if (offset + 4 > payload.length) {
                return null;
            }
            offset++; // block length
            offset++; // state
            int flags = payload[offset++] & 0xFF;
            int nameLength = payload[offset++] & 0xFF;
            if (offset + nameLength > payload.length) {
                return null;
            }
            String name = new String(payload, offset, nameLength, StandardCharsets.UTF_8);
            offset += nameLength;
            devices.add(new DualDevice(mac.toString(), name, (flags & 0x01) != 0));
        }
        // 当前设备排在最前，保持与旧链路一致。
        devices.sort((first, second) -> Boolean.compare(second.current(), first.current()));
        return devices;
    }

    private static byte[] filterDebugNotifications(byte[] ids) {
        int size = 0;
        for (byte id : ids) {
            if ((id & 0xF0) != 0xF0) {
                size++;
            }
        }
        byte[] out = new byte[size];
        int index = 0;
        for (byte id : ids) {
            if ((id & 0xF0) != 0xF0) {
                out[index++] = id;
            }
        }
        return out;
    }

    private static String describe(Throwable error) {
        return error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : " / " + error.getMessage());
    }

    // ---------------------------------------------------------------- listener

    private void publish(Attribute attribute, Object value, Source source) {
        if (closed.get()) {
            return;
        }
        try {
            listener.publish(attribute, value, source);
        } catch (RuntimeException ignored) {
            // A listener failure must not kill the protocol read loop.
        }
    }

    private void notifyCapabilities(CapabilitySet next) {
        if (closed.get()) {
            return;
        }
        try {
            listener.capabilitiesChanged(next);
        } catch (RuntimeException ignored) {
        }
    }

    private void notifyAccepted(Command command) {
        if (closed.get()) {
            return;
        }
        try {
            listener.commandAccepted(command);
        } catch (RuntimeException ignored) {
        }
    }

    private void notifyConfirmed(Command command) {
        if (closed.get()) {
            return;
        }
        try {
            listener.commandConfirmed(command);
        } catch (RuntimeException ignored) {
        }
    }

    private void notifyRejected(Command command, String reason) {
        if (closed.get()) {
            return;
        }
        try {
            listener.commandRejected(command, reason);
        } catch (RuntimeException ignored) {
        }
    }

    private void notifyFailed(Command command, String reason) {
        if (closed.get()) {
            return;
        }
        try {
            listener.commandFailed(command, reason);
        } catch (RuntimeException ignored) {
        }
    }

    private void log(String message) {
        try {
            listener.log(message);
        } catch (RuntimeException ignored) {
        }
    }

    // ---------------------------------------------------------------- types

    private static final class Pending {
        final Command command;
        final long sentAtMillis;
        final long deadlineMillis;
        final int[] customBands;
        final int customProfileId;
        boolean accepted;

        Pending(Command command, long sentAtMillis, long deadlineMillis,
                int[] customBands, int customProfileId) {
            this.command = command;
            this.sentAtMillis = sentAtMillis;
            this.deadlineMillis = deadlineMillis;
            this.customBands = customBands == null ? null : customBands.clone();
            this.customProfileId = customProfileId;
        }
    }

    private static final class AckExpectation {
        final int ackCommand;
        final Command command;
        final long deadlineMillis;

        AckExpectation(int ackCommand, Command command, long deadlineMillis) {
            this.ackCommand = ackCommand;
            this.command = command;
            this.deadlineMillis = deadlineMillis;
        }
    }
}
