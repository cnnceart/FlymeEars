package io.github.cnnceart.flymeears.oppo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.SystemFacts;
import io.github.cnnceart.flymeears.core.TransportSpec;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.protocol.OppoWireConfig;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import org.junit.Test;

public class OppoEncoAdapterTest {
    private final OppoEncoAdapter adapter = new OppoEncoAdapter();

    private static DeviceIdentity identity(String name, String adapterId) {
        return new DeviceIdentity(DeviceId.bluetooth(OppoTestSupport.DEVICE_ADDRESS),
                name, null, adapterId);
    }

    private static SystemFacts facts(String name, String... uuids) {
        return new SystemFacts(DeviceId.bluetooth(OppoTestSupport.DEVICE_ADDRESS),
                true, false, false, name, new HashSet<>(Arrays.asList(uuids)));
    }

    @Test
    public void matchesOnlyOppoOrEncoCandidates() {
        assertEquals("oppo-enco", adapter.id());
        assertTrue(adapter.matches(identity("OPPO Enco X2", null), facts("OPPO Enco X2")));
        assertTrue(adapter.matches(identity("Enco X2", null), facts("Enco X2")));
        assertTrue(adapter.matches(identity("OPPO Enco Air3", null), facts("OPPO Enco Air3")));
        assertTrue(adapter.matches(identity("My Earbuds", null),
                facts("My Earbuds",
                        OppoEncoAdapter.OPPO_RFCOMM_UUID.toUpperCase(Locale.ROOT))));
        assertFalse(adapter.matches(identity("WH-1000XM5", null), facts("WH-1000XM5")));
        assertFalse(adapter.matches(identity("My Earbuds", null),
                facts("My Earbuds", "0000110b-0000-1000-8000-00805f9b34fb")));
        assertFalse(adapter.matches(identity("OPPO Enco X2", "other-adapter"),
                facts("OPPO Enco X2")));
        assertTrue(adapter.matches(identity("Anything", OppoEncoAdapter.ID),
                facts("Anything")));
    }

    @Test
    public void transportSpecUsesOppoRfcommUuidAndFallbackChannels() {
        TransportSpec spec = adapter.transportSpec(identity("OPPO Enco X2", null),
                facts("OPPO Enco X2"));
        assertEquals(TransportSpec.Kind.RFCOMM, spec.kind());
        assertEquals("0000079a-d102-11e1-9b23-00025b00a5a5", spec.uuid());
        assertArrayEquals(new int[]{15, 1, 2, 3, 4}, spec.fallbackChannels());
    }

    @Test
    public void encoX2KeepsVerifiedCapabilities() {
        CapabilitySet caps = adapter.capabilities(identity("OPPO Enco X2", null),
                facts("OPPO Enco X2"), null);
        Capability[] verified = {
                Capability.BATTERY, Capability.CHARGING_STATE, Capability.WEAR_DETECTION,
                Capability.NOISE_MODES, Capability.NOISE_LEVELS, Capability.CODEC_SELECTION,
                Capability.EQ_PRESETS, Capability.DUAL_CONNECTION,
                Capability.RENAME_LOCAL
        };
        for (Capability capability : verified) {
            assertEquals(capability.name(), Verification.VERIFIED,
                    caps.verification(capability));
        }
        assertEquals(Verification.EXPERIMENTAL, caps.verification(Capability.CUSTOM_EQ));
        assertEquals(Verification.EXPERIMENTAL, caps.verification(Capability.HIGH_RESOLUTION));
        assertEquals(Verification.EXPERIMENTAL, caps.verification(Capability.FIND_EARPHONE));
        assertEquals(Verification.EXPERIMENTAL, caps.verification(Capability.LOW_LATENCY));
        assertEquals(Verification.UNKNOWN, caps.verification(Capability.RENAME_DEVICE));
        assertEquals(OppoDeviceProfile.ENCO_X2, OppoDeviceProfile.forName("OPPO Enco X2"));
        assertEquals(OppoWireConfig.STANDARD,
                OppoDeviceProfile.forName("OPPO Enco X2").wireConfig());
    }

    @Test
    public void unverifiedModelsNeverInheritVerifiedX2Claims() {
        for (String name : new String[]{"OPPO Enco Air3", "OPPO Enco Air2 Pro", "Enco Free3"}) {
            CapabilitySet caps = adapter.capabilities(identity(name, null), facts(name), null);
            for (Capability capability : Capability.values()) {
                assertNotEquals(name + " " + capability, Verification.VERIFIED,
                        caps.verification(capability));
            }
            assertEquals(name, Verification.EXPERIMENTAL,
                    caps.verification(Capability.HIGH_RESOLUTION));
            assertEquals(name, Verification.UNKNOWN, caps.verification(Capability.BATTERY));
            assertEquals(name, Verification.UNKNOWN, caps.verification(Capability.RENAME_DEVICE));
        }
        assertEquals(OppoDeviceProfile.ENCO_AIR2_PRO,
                OppoDeviceProfile.forName("OPPO Enco Air2 Pro"));
        assertEquals(OppoWireConfig.COMPATIBLE,
                OppoDeviceProfile.forName("OPPO Enco Air2 Pro").wireConfig());
        assertEquals(OppoDeviceProfile.ENCO_GENERIC,
                OppoDeviceProfile.forName("OPPO Enco Air3"));
    }
}
