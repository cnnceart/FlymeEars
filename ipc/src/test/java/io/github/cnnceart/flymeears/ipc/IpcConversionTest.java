package io.github.cnnceart.flymeears.ipc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.DualDevice;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.Observation;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.core.StateReducer;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.core.WearState;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public final class IpcConversionTest {
    private static final DeviceId ID = DeviceId.bluetooth("AA:BB:CC:DD:EE:20");

    @Test
    public void everyCanonicalCommandMapsToTypedRequestAndBack() {
        Command[] commands = {
                new Command.Connect(), new Command.Disconnect(), new Command.Refresh(),
                new Command.SetNoiseMode(NoiseMode.TRANSPARENCY),
                new Command.SetNoiseLevel(NoiseLevel.SMART),
                new Command.SetCodec(Codec.LDAC), new Command.SetHighResolution(true),
                new Command.SetEqPreset(2), new Command.SetCustomEq(new int[]{-6, 0, 4}),
                new Command.SetLowLatency(true), new Command.SetDualConnection(false),
                new Command.FindEarphone(true), new Command.RenameLocal("My buds")
        };
        for (Command command : commands) {
            CommandRequestParcel request = CommandRequestParcel.from(ID.address(), command);
            assertEquals(ID, request.target());
            Command restored = request.toCommand();
            assertEquals(command.kind(), restored.kind());
            if (command instanceof Command.SetCustomEq) {
                assertTrue(Arrays.equals(((Command.SetCustomEq) command).decibels(),
                        ((Command.SetCustomEq) restored).decibels()));
            } else if (command instanceof Command.RenameLocal) {
                assertEquals(((Command.RenameLocal) command).alias(),
                        ((Command.RenameLocal) restored).alias());
            }
        }
    }

    @Test
    public void snapshotConversionPreservesCapabilitiesAndAllValueKinds() {
        CapabilitySet caps = CapabilitySet.builder()
                .verified(Capability.BATTERY, Capability.NOISE_MODES)
                .experimental(Capability.CUSTOM_EQ).build();
        DeviceSnapshot snapshot = DeviceSnapshot.empty(
                new DeviceIdentity(ID, "Enco X2", "我的耳机", "oppo-enco"), caps);
        snapshot = StateReducer.beginEpoch(snapshot, 7);
        snapshot = snapshot.toBuilder()
                .observation(new Observation(Attribute.CONNECTION, ConnectionState.READY,
                        Source.SYSTEM, 100, 7))
                .observation(new Observation(Attribute.BATTERY,
                        new BatteryState(80, null, 55, true, null, false), Source.REPORTED, 100, 7))
                .observation(new Observation(Attribute.WEAR,
                        new WearState(true, false, null, false), Source.REPORTED, 100, 7))
                .observation(new Observation(Attribute.NOISE_MODE, NoiseMode.ANC,
                        Source.CONFIRMED, 100, 7))
                .observation(new Observation(Attribute.CUSTOM_EQ, new int[]{-1, 2, 3},
                        Source.CONFIRMED, 100, 7))
                .observation(new Observation(Attribute.DUAL_DEVICES,
                        List.of(new DualDevice("11:22:33:44:55:66", "Phone", true)),
                        Source.REPORTED, 100, 7))
                .observation(new Observation(Attribute.FIRMWARE, "154", Source.REPORTED, 100, 7))
                .build();
        DeviceSnapshotParcel parcel = DeviceSnapshotParcel.from(snapshot);
        assertNotNull(parcel);
        DeviceSnapshot restored = parcel.toSnapshot();
        assertEquals(snapshot.identity().displayName(), restored.identity().displayName());
        assertEquals(7, restored.sessionEpoch());
        assertEquals(Verification.EXPERIMENTAL,
                restored.capabilities().verification(Capability.CUSTOM_EQ));
        assertEquals(Integer.valueOf(80),
                restored.value(Attribute.BATTERY, BatteryState.class).leftPercent());
        assertEquals(null, restored.value(Attribute.BATTERY, BatteryState.class).rightPercent());
        assertEquals(Boolean.FALSE, restored.value(Attribute.WEAR, WearState.class).rightInCase());
        assertEquals(NoiseMode.ANC, restored.value(Attribute.NOISE_MODE, NoiseMode.class));
        assertEquals(2, restored.value(Attribute.CUSTOM_EQ, int[].class)[1]);
        assertEquals(1, ((List<?>) restored.value(Attribute.DUAL_DEVICES, List.class)).size());
        assertEquals("154", restored.value(Attribute.FIRMWARE, String.class));
    }

    @Test
    public void resultConversionPreservesTargetAndStatus() {
        CommandResult result = new CommandResult(ID, Command.Kind.SET_NOISE_MODE,
                CommandStatus.CONFIRMED, "ok", 1234);
        CommandResult restored = new CommandResultParcel(result).toResult();
        assertEquals(ID, restored.deviceId());
        assertEquals(Command.Kind.SET_NOISE_MODE, restored.kind());
        assertEquals(CommandStatus.CONFIRMED, restored.status());
        assertEquals("ok", restored.message());
        assertEquals(1234, restored.atMillis());
    }
}
