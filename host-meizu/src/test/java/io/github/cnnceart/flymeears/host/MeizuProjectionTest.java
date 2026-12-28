package io.github.cnnceart.flymeears.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.Observation;
import io.github.cnnceart.flymeears.core.StateReducer;
import java.util.Collections;
import java.util.EnumSet;
import org.junit.Test;

public final class MeizuProjectionTest {
    private static final DeviceId ID = DeviceId.bluetooth("AA:BB:CC:DD:EE:10");

    private static DeviceSnapshot state(CapabilitySet caps, long at) {
        DeviceSnapshot snapshot = DeviceSnapshot.empty(
                new DeviceIdentity(ID, "Enco X2", null, "oppo"), caps);
        snapshot = StateReducer.beginEpoch(snapshot, 1);
        snapshot = snapshot.toBuilder()
                .observation(new Observation(Attribute.CONNECTION, ConnectionState.READY,
                        io.github.cnnceart.flymeears.core.Source.SYSTEM, at, 1))
                .observation(new Observation(Attribute.BATTERY,
                        new BatteryState(80, 70, 60, true, null, null),
                        io.github.cnnceart.flymeears.core.Source.REPORTED, at, 1))
                .observation(new Observation(Attribute.NOISE_MODE, NoiseMode.ANC,
                        io.github.cnnceart.flymeears.core.Source.CONFIRMED, at, 1))
                .observation(new Observation(Attribute.NOISE_LEVEL, NoiseLevel.BALANCED,
                        io.github.cnnceart.flymeears.core.Source.REPORTED, at, 1))
                .observation(new Observation(Attribute.CODEC, Codec.LHDC,
                        io.github.cnnceart.flymeears.core.Source.REPORTED, at, 1))
                .observation(new Observation(Attribute.HI_RES, true,
                        io.github.cnnceart.flymeears.core.Source.CONFIRMED, at, 1))
                .build();
        return snapshot;
    }

    @Test
    public void mapsOnlySupportedFreshCapabilitiesToHostSemantics() {
        CapabilitySet caps = CapabilitySet.builder()
                .verified(Capability.BATTERY, Capability.NOISE_MODES, Capability.NOISE_LEVELS,
                        Capability.CODEC_SELECTION, Capability.HIGH_RESOLUTION)
                .build();
        MeizuProjection projection = MeizuProjection.project(state(caps, 100),
                HostUiSupport.full(), Collections.emptySet(), 200, 1000);
        assertEquals(Integer.valueOf(2), projection.hostNoiseMode());
        assertEquals(Integer.valueOf(19), projection.hostNoiseLevel());
        assertEquals(Integer.valueOf(2), projection.hostHighQuality());
        assertEquals(Integer.valueOf(18), projection.hostLhdcMode());
        assertEquals(Integer.valueOf(80), projection.leftBattery());
        // CHARGING_STATE is unknown for this device, so charging must stay unknown.
        assertNull(projection.leftCharging());
        // LOW_LATENCY is not supported even though no observation exists.
        assertNull(projection.hostLowLatency());
    }

    @Test
    public void unsupportedCapabilityHidesValuesEvenIfAdapterPublishedThem() {
        CapabilitySet caps = CapabilitySet.builder().verified(Capability.BATTERY).build();
        MeizuProjection projection = MeizuProjection.project(state(caps, 100),
                HostUiSupport.full(), Collections.emptySet(), 200, 1000);
        assertNull(projection.hostNoiseMode());
        assertNull(projection.hostNoiseLevel());
        assertNull(projection.hostHighQuality());
        assertNull(projection.hostLhdcMode());
        assertTrue(projection.supportsBattery());
        assertEquals(ConnectionState.READY, projection.connection());
    }

    @Test
    public void hostUiLimitsAlsoHideValues() {
        CapabilitySet caps = CapabilitySet.builder()
                .verified(Capability.BATTERY, Capability.NOISE_MODES).build();
        MeizuProjection projection = MeizuProjection.project(state(caps, 100),
                HostUiSupport.only(Capability.BATTERY), Collections.emptySet(), 200, 1000);
        assertNull(projection.hostNoiseMode());
        assertEquals(Integer.valueOf(80), projection.leftBattery());
    }

    @Test
    public void expiredObservationsBecomeUnknown() {
        CapabilitySet caps = CapabilitySet.builder()
                .verified(Capability.BATTERY, Capability.NOISE_MODES).build();
        MeizuProjection projection = MeizuProjection.project(state(caps, 100),
                HostUiSupport.full(), Collections.emptySet(), 2000, 1000);
        assertEquals(ConnectionState.UNKNOWN, projection.connection());
        assertNull(projection.leftBattery());
        assertNull(projection.hostNoiseMode());
    }

    @Test
    public void experimentalCapabilityRequiresPerDeviceOptIn() {
        CapabilitySet caps = CapabilitySet.builder()
                .verified(Capability.BATTERY).experimental(Capability.LOW_LATENCY).build();
        DeviceSnapshot snapshot = state(caps, 100).toBuilder()
                .observation(new Observation(Attribute.LOW_LATENCY, true,
                        io.github.cnnceart.flymeears.core.Source.CONFIRMED, 100, 1))
                .build();
        assertNull(MeizuProjection.project(snapshot, HostUiSupport.full(),
                Collections.emptySet(), 200, 1000).hostLowLatency());
        assertEquals(Boolean.TRUE, MeizuProjection.project(snapshot, HostUiSupport.full(),
                EnumSet.of(Capability.LOW_LATENCY), 200, 1000).hostLowLatency());
    }
}
