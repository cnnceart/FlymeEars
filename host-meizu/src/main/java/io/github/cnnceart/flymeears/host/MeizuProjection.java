package io.github.cnnceart.flymeears.host;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.DualDevice;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.Observation;
import io.github.cnnceart.flymeears.core.WearState;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Pure projection from confirmed canonical state to Meizu UI semantics. */
public final class MeizuProjection {
    public static final int ANC_OFF = 1;
    public static final int ANC_ON = 2;
    public static final int ANC_TRANSPARENCY = 3;
    public static final int LEVEL_SMART = 17;
    public static final int LEVEL_DEEP = 18;
    public static final int LEVEL_BALANCED = 19;
    public static final int LEVEL_LIGHT = 20;
    public static final int QUALITY_AAC = 1;
    public static final int QUALITY_LHDC = 2;
    public static final int QUALITY_LDAC = 3;

    private final ConnectionState connection;
    private final String name;
    private final boolean supportsBattery;
    private final Integer leftBattery;
    private final Integer rightBattery;
    private final Integer caseBattery;
    private final Boolean leftCharging;
    private final Boolean rightCharging;
    private final Boolean caseCharging;
    private final Boolean leftWearing;
    private final Boolean rightWearing;
    private final Boolean leftInCase;
    private final Boolean rightInCase;
    private final Integer hostNoiseMode;
    private final Integer hostNoiseLevel;
    private final Integer hostEqPreset;
    private final Integer hostHighQuality;
    private final Integer hostLhdcMode;
    private final Boolean hostLowLatency;
    private final Boolean hostDualConnection;
    private final Map<String, String> dualDevices;
    private final boolean canRenameLocal;
    private final boolean canRenameDevice;

    private MeizuProjection(Builder b) {
        connection = b.connection;
        name = b.name;
        supportsBattery = b.supportsBattery;
        leftBattery = b.leftBattery;
        rightBattery = b.rightBattery;
        caseBattery = b.caseBattery;
        leftCharging = b.leftCharging;
        rightCharging = b.rightCharging;
        caseCharging = b.caseCharging;
        leftWearing = b.leftWearing;
        rightWearing = b.rightWearing;
        leftInCase = b.leftInCase;
        rightInCase = b.rightInCase;
        hostNoiseMode = b.hostNoiseMode;
        hostNoiseLevel = b.hostNoiseLevel;
        hostEqPreset = b.hostEqPreset;
        hostHighQuality = b.hostHighQuality;
        hostLhdcMode = b.hostLhdcMode;
        hostLowLatency = b.hostLowLatency;
        hostDualConnection = b.hostDualConnection;
        dualDevices = Collections.unmodifiableMap(new LinkedHashMap<>(b.dualDevices));
        canRenameLocal = b.canRenameLocal;
        canRenameDevice = b.canRenameDevice;
    }

    /** Returns only fresh, supported projections; missing fields are unknown, never defaults. */
    public static MeizuProjection project(DeviceSnapshot snapshot, HostUiSupport host,
                                           Set<Capability> experimentalOptIn,
                                           long nowMillis, long ttlMillis) {
        Builder b = new Builder();
        b.name = snapshot.identity().displayName();
        Observation connection = fresh(snapshot, Attribute.CONNECTION, nowMillis, ttlMillis);
        b.connection = connection == null ? ConnectionState.UNKNOWN
                : connection.value(ConnectionState.class);

        boolean battery = available(snapshot, host, experimentalOptIn, Capability.BATTERY);
        boolean charging = available(snapshot, host, experimentalOptIn, Capability.CHARGING_STATE);
        boolean wear = available(snapshot, host, experimentalOptIn, Capability.WEAR_DETECTION);
        b.supportsBattery = battery;
        Observation batteryObs = fresh(snapshot, Attribute.BATTERY, nowMillis, ttlMillis);
        if (battery && batteryObs != null) {
            BatteryState value = batteryObs.value(BatteryState.class);
            b.leftBattery = value.leftPercent();
            b.rightBattery = value.rightPercent();
            b.caseBattery = value.casePercent();
            if (charging) {
                b.leftCharging = value.leftCharging();
                b.rightCharging = value.rightCharging();
                b.caseCharging = value.caseCharging();
            }
        }
        Observation wearObs = fresh(snapshot, Attribute.WEAR, nowMillis, ttlMillis);
        if (wear && wearObs != null) {
            WearState value = wearObs.value(WearState.class);
            b.leftWearing = value.leftWearing();
            b.rightWearing = value.rightWearing();
            b.leftInCase = value.leftInCase();
            b.rightInCase = value.rightInCase();
        }

        if (available(snapshot, host, experimentalOptIn, Capability.NOISE_MODES)) {
            Observation noise = fresh(snapshot, Attribute.NOISE_MODE, nowMillis, ttlMillis);
            if (noise != null) b.hostNoiseMode = hostNoiseMode(noise.value(NoiseMode.class));
        }
        if (available(snapshot, host, experimentalOptIn, Capability.NOISE_LEVELS)) {
            Observation level = fresh(snapshot, Attribute.NOISE_LEVEL, nowMillis, ttlMillis);
            if (level != null) b.hostNoiseLevel = hostNoiseLevel(level.value(NoiseLevel.class));
        }
        if (available(snapshot, host, experimentalOptIn, Capability.EQ_PRESETS)) {
            Observation eq = fresh(snapshot, Attribute.EQ_PRESET, nowMillis, ttlMillis);
            if (eq != null) b.hostEqPreset = eq.value(Integer.class);
        }
        boolean highQuality = available(snapshot, host, experimentalOptIn, Capability.CODEC_SELECTION);
        boolean highResolution = available(snapshot, host, experimentalOptIn, Capability.HIGH_RESOLUTION);
        Observation codec = fresh(snapshot, Attribute.CODEC, nowMillis, ttlMillis);
        if (highQuality && codec != null) {
            b.hostHighQuality = hostHighQuality(codec.value(Codec.class));
        }
        Observation hiRes = fresh(snapshot, Attribute.HI_RES, nowMillis, ttlMillis);
        if (highResolution && codec != null && codec.value(Codec.class) == Codec.LHDC) {
            b.hostLhdcMode = Boolean.TRUE.equals(hiRes != null ? hiRes.value(Boolean.class) : null)
                    ? 18 : 17;
        }
        if (available(snapshot, host, experimentalOptIn, Capability.LOW_LATENCY)) {
            Observation value = fresh(snapshot, Attribute.LOW_LATENCY, nowMillis, ttlMillis);
            if (value != null) b.hostLowLatency = value.value(Boolean.class);
        }
        if (available(snapshot, host, experimentalOptIn, Capability.DUAL_CONNECTION)) {
            Observation value = fresh(snapshot, Attribute.DUAL_CONNECTION, nowMillis, ttlMillis);
            if (value != null) b.hostDualConnection = value.value(Boolean.class);
            Observation devices = fresh(snapshot, Attribute.DUAL_DEVICES, nowMillis, ttlMillis);
            if (devices != null) {
                for (DualDevice device : castDual(devices.<Iterable>value(Iterable.class))) {
                    b.dualDevices.put(device.address(), device.name());
                }
            }
        }
        b.canRenameLocal = available(snapshot, host, experimentalOptIn, Capability.RENAME_LOCAL);
        b.canRenameDevice = available(snapshot, host, experimentalOptIn, Capability.RENAME_DEVICE);
        return new MeizuProjection(b);
    }

    @SuppressWarnings("unchecked")
    private static Iterable<DualDevice> castDual(Iterable<?> raw) {
        java.util.ArrayList<DualDevice> out = new java.util.ArrayList<>();
        for (Object item : raw) {
            if (item instanceof DualDevice) out.add((DualDevice) item);
        }
        return out;
    }

    private static boolean available(DeviceSnapshot snapshot, HostUiSupport host,
                                     Set<Capability> optIn, Capability capability) {
        return host.supports(capability)
                && snapshot.capabilities().isAvailable(capability, optIn);
    }

    private static Observation fresh(DeviceSnapshot snapshot, Attribute attribute,
                                     long now, long ttl) {
        Observation observation = snapshot.observation(attribute);
        return observation != null && observation.isFresh(now, ttl) ? observation : null;
    }

    private static int hostNoiseMode(NoiseMode mode) {
        switch (mode) {
            case OFF: return ANC_OFF;
            case ANC: return ANC_ON;
            default: return ANC_TRANSPARENCY;
        }
    }

    private static int hostNoiseLevel(NoiseLevel level) {
        switch (level) {
            case SMART: return LEVEL_SMART;
            case DEEP: return LEVEL_DEEP;
            case BALANCED: return LEVEL_BALANCED;
            default: return LEVEL_LIGHT;
        }
    }

    private static Integer hostHighQuality(Codec codec) {
        switch (codec) {
            case AAC: return QUALITY_AAC;
            case LHDC: return QUALITY_LHDC;
            case LDAC: return QUALITY_LDAC;
            default: return null;
        }
    }

    public ConnectionState connection() { return connection; }
    public String name() { return name; }
    public boolean supportsBattery() { return supportsBattery; }
    public Integer leftBattery() { return leftBattery; }
    public Integer rightBattery() { return rightBattery; }
    public Integer caseBattery() { return caseBattery; }
    public Boolean leftCharging() { return leftCharging; }
    public Boolean rightCharging() { return rightCharging; }
    public Boolean caseCharging() { return caseCharging; }
    public Boolean leftWearing() { return leftWearing; }
    public Boolean rightWearing() { return rightWearing; }
    public Boolean leftInCase() { return leftInCase; }
    public Boolean rightInCase() { return rightInCase; }
    public Integer hostNoiseMode() { return hostNoiseMode; }
    public Integer hostNoiseLevel() { return hostNoiseLevel; }
    public Integer hostEqPreset() { return hostEqPreset; }
    public Integer hostHighQuality() { return hostHighQuality; }
    public Integer hostLhdcMode() { return hostLhdcMode; }
    public Boolean hostLowLatency() { return hostLowLatency; }
    public Boolean hostDualConnection() { return hostDualConnection; }
    public Map<String, String> dualDevices() { return dualDevices; }
    public boolean canRenameLocal() { return canRenameLocal; }
    public boolean canRenameDevice() { return canRenameDevice; }

    private static final class Builder {
        ConnectionState connection = ConnectionState.UNKNOWN;
        String name;
        boolean supportsBattery;
        Integer leftBattery, rightBattery, caseBattery;
        Boolean leftCharging, rightCharging, caseCharging;
        Boolean leftWearing, rightWearing, leftInCase, rightInCase;
        Integer hostNoiseMode, hostNoiseLevel, hostEqPreset, hostHighQuality, hostLhdcMode;
        Boolean hostLowLatency, hostDualConnection;
        Map<String, String> dualDevices = new LinkedHashMap<>();
        boolean canRenameLocal, canRenameDevice;
    }
}
