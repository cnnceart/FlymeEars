package io.github.cnnceart.flymeears.oppo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DualDevice;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.core.WearState;
import io.github.cnnceart.flymeears.protocol.OppoWireCodec;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class OppoEncoSessionTest {
    private static final String X2 = "OPPO Enco X2";

    @Test
    public void handshakePublishesProtocolReadyAndRegistersNotifications() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(1_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoWireCodec.NOTIFICATION_SUPPORT_RESPONSE, "00 04 01 02 03 F1"));
            fixture.listener.awaitPublication(Attribute.PROTOCOL_READY, Source.REPORTED);
            OppoTestSupport.await("notification registration", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.REGISTER_NOTIFICATIONS,
                            OppoTestSupport.hex("03 01 02 03")));
            assertTrue("full advertisement must not narrow X2 claims",
                    fixture.listener.capabilityChanges.isEmpty());
        }
    }

    @Test
    public void batteryReadbackPublishesDeviceReportedChargingBitsOnly() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(5_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.BATTERY_RESPONSE,
                    "01 4B 02 CA 03 64"));
            fixture.listener.awaitPublication(Attribute.BATTERY, Source.REPORTED);
            BatteryState first = (BatteryState) fixture.listener
                    .lastPublication(Attribute.BATTERY).value;
            assertEquals(Integer.valueOf(75), first.leftPercent());
            assertEquals(Boolean.FALSE, first.leftCharging());
            assertEquals(Integer.valueOf(74), first.rightPercent());
            assertEquals(Boolean.TRUE, first.rightCharging());
            assertEquals(Integer.valueOf(100), first.casePercent());
            assertEquals(Boolean.FALSE, first.caseCharging());

            // 在盒状态来自设备上报；盒子充电位仍是设备给的值，不因在盒推断为充电。
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EAR_STATUS_RESPONSE,
                    "00 03 01 04 02 04 03 04"));
            fixture.listener.awaitPublication(Attribute.WEAR, Source.REPORTED);
            WearState wear = (WearState) fixture.listener
                    .lastPublication(Attribute.WEAR).value;
            assertEquals(Boolean.TRUE, wear.leftInCase());
            assertEquals(Boolean.FALSE, wear.leftWearing());

            // 主动上报只带左右耳：盒子保留上次的设备上报值，不补成充电。
            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ACTIVE_REPORT,
                    "01 02 01 5A 02 52"));
            OppoTestSupport.await("second battery publication", () ->
                    fixture.listener.publicationsOf(Attribute.BATTERY).size() >= 2);
            BatteryState second = (BatteryState) fixture.listener
                    .lastPublication(Attribute.BATTERY).value;
            assertEquals(Integer.valueOf(90), second.leftPercent());
            assertEquals(Boolean.FALSE, second.leftCharging());
            assertEquals(Integer.valueOf(82), second.rightPercent());
            assertEquals(Boolean.FALSE, second.rightCharging());
            assertEquals(Integer.valueOf(100), second.casePercent());
            assertEquals(Boolean.FALSE, second.caseCharging());
        }
    }

    @Test
    public void ancAndWearReadbacksPublishCanonicalState() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(6_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ANC_RESPONSE,
                    "00 01 01 10 00"));
            fixture.listener.awaitPublication(Attribute.NOISE_MODE, Source.REPORTED);
            assertEquals(NoiseMode.ANC, fixture.listener
                    .lastPublication(Attribute.NOISE_MODE).value);
            assertEquals(NoiseLevel.DEEP, fixture.listener
                    .lastPublication(Attribute.NOISE_LEVEL).value);
            assertEquals(Source.REPORTED, fixture.listener
                    .lastPublication(Attribute.NOISE_LEVEL).source);

            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EAR_STATUS_RESPONSE,
                    "00 03 01 07 02 05 03 04"));
            fixture.listener.awaitPublication(Attribute.WEAR, Source.REPORTED);
            WearState wear = (WearState) fixture.listener
                    .lastPublication(Attribute.WEAR).value;
            assertEquals(Boolean.TRUE, wear.leftWearing());
            assertEquals(Boolean.FALSE, wear.rightWearing());
            assertEquals(Boolean.FALSE, wear.leftInCase());
            assertEquals(Boolean.FALSE, wear.rightInCase());

            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ACTIVE_REPORT,
                    "02 03 01 04 02 04 03 04"));
            OppoTestSupport.await("active wear report", () ->
                    fixture.listener.publicationsOf(Attribute.WEAR).size() >= 2);
            WearState inCase = (WearState) fixture.listener
                    .lastPublication(Attribute.WEAR).value;
            assertEquals(Boolean.FALSE, inCase.leftWearing());
            assertEquals(Boolean.TRUE, inCase.leftInCase());
            assertEquals(Boolean.TRUE, inCase.rightInCase());
        }
    }

    @Test
    public void codecEqAndDualTableReadbacksPublishCanonicalState() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(7_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.CODEC_RESPONSE,
                    "00 08"));
            fixture.listener.awaitPublication(Attribute.CODEC, Source.REPORTED);
            assertEquals(Codec.LHDC, fixture.listener
                    .lastPublication(Attribute.CODEC).value);

            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EQ_MODE_RESPONSE,
                    "00 02"));
            fixture.listener.awaitPublication(Attribute.EQ_PRESET, Source.REPORTED);
            assertEquals(Integer.valueOf(2), fixture.listener
                    .lastPublication(Attribute.EQ_PRESET).value);
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EQ_MODE_CHANGED,
                    "01"));
            OppoTestSupport.await("EQ notification", () ->
                    fixture.listener.publicationsOf(Attribute.EQ_PRESET).size() >= 2);
            assertEquals(Integer.valueOf(1), fixture.listener
                    .lastPublication(Attribute.EQ_PRESET).value);

            byte[] table = OppoTestSupport.multiConnectPayload(new String[][]{
                    {"99:28:C8:52:F0:90", "MEIZU 21 Pro", "01"},
                    {"25:75:69:F8:CC:E0", "Mi 10 Pro", "00"},
            });
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoProtocol.MULTI_CONNECT_RESPONSE, table));
            fixture.listener.awaitPublication(Attribute.DUAL_DEVICES, Source.REPORTED);
            @SuppressWarnings("unchecked")
            List<DualDevice> devices = (List<DualDevice>) fixture.listener
                    .lastPublication(Attribute.DUAL_DEVICES).value;
            assertEquals(2, devices.size());
            assertEquals("99:28:C8:52:F0:90", devices.get(0).address());
            assertEquals("MEIZU 21 Pro", devices.get(0).name());
            assertTrue(devices.get(0).current());
            assertEquals("25:75:69:F8:CC:E0", devices.get(1).address());
            assertEquals("Mi 10 Pro", devices.get(1).name());
            assertFalse(devices.get(1).current());
            assertEquals(Boolean.TRUE, fixture.listener
                    .lastPublication(Attribute.DUAL_CONNECTION).value);
            assertEquals(Source.REPORTED, fixture.listener
                    .lastPublication(Attribute.DUAL_CONNECTION).source);
        }
    }

    @Test
    public void ackOnlyAcceptsAndMatchingReadbackConfirms() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(10_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetNoiseMode command = new Command.SetNoiseMode(NoiseMode.ANC);
            fixture.session.submit(command);
            OppoTestSupport.await("ANC command frame", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.SET_ANC,
                            OppoTestSupport.hex("01 01 02")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_ANC_ACK, "00"));
            fixture.listener.awaitAccepted(command);
            OppoTestSupport.sleep(60L);
            assertTrue("ACK must not confirm", fixture.listener.confirmed.isEmpty());
            assertTrue("ACK must not publish state",
                    fixture.listener.publicationsOf(Attribute.NOISE_MODE).isEmpty());

            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ANC_RESPONSE,
                    "00 01 01 02 00"));
            fixture.listener.awaitConfirmed(command);
            OppoTestSupport.await("confirmed noise mode publication", () ->
                    fixture.listener.publicationsOf(Attribute.NOISE_MODE).size() == 1);
            OppoTestSupport.RecordingListener.Publication published =
                    fixture.listener.lastPublication(Attribute.NOISE_MODE);
            assertEquals(NoiseMode.ANC, published.value);
            assertEquals(Source.CONFIRMED, published.source);
            assertEquals(1, fixture.listener.accepted.size());
            assertEquals(command, fixture.listener.confirmed.get(0));
        }
    }

    @Test
    public void wrongReadbackIsReportedButNeverConfirmsCommand() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(11_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetNoiseMode command = new Command.SetNoiseMode(NoiseMode.ANC);
            fixture.session.submit(command);
            fixture.transport.awaitWritten(OppoWireCodec.SET_ANC);
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_ANC_ACK, "00"));
            fixture.listener.awaitAccepted(command);

            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ANC_RESPONSE,
                    "00 01 01 01 00"));
            fixture.listener.awaitPublication(Attribute.NOISE_MODE, Source.REPORTED);
            assertEquals(NoiseMode.OFF, fixture.listener
                    .lastPublication(Attribute.NOISE_MODE).value);
            assertEquals(Source.REPORTED, fixture.listener
                    .lastPublication(Attribute.NOISE_MODE).source);
            OppoTestSupport.sleep(60L);
            assertTrue("mismatched readback must not confirm",
                    fixture.listener.confirmed.isEmpty());

            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ANC_RESPONSE,
                    "00 01 01 02 00"));
            fixture.listener.awaitConfirmed(command);
            assertEquals(NoiseMode.ANC, fixture.listener
                    .lastPublication(Attribute.NOISE_MODE).value);
            assertEquals(Source.CONFIRMED, fixture.listener
                    .lastPublication(Attribute.NOISE_MODE).source);
        }
    }

    @Test
    public void lateReadbackAfterDeadlineDoesNotConfirm() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(20_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetEqPreset command = new Command.SetEqPreset(2);
            fixture.session.submit(command);
            OppoTestSupport.await("EQ command frame", () ->
                    fixture.transport.hasWrittenBytes(OppoProtocol.SET_EQ_MODE,
                            OppoTestSupport.hex("02")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_EQ_MODE_ACK, "00"));
            fixture.listener.awaitAccepted(command);
            clock.advance(OppoEncoSession.READBACK_TIMEOUT_MILLIS + 1L);
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EQ_MODE_RESPONSE,
                    "00 02"));
            fixture.listener.awaitPublication(Attribute.EQ_PRESET, Source.REPORTED);
            assertEquals(Integer.valueOf(2), fixture.listener
                    .lastPublication(Attribute.EQ_PRESET).value);
            assertEquals(Source.REPORTED, fixture.listener
                    .lastPublication(Attribute.EQ_PRESET).source);
            OppoTestSupport.sleep(60L);
            assertTrue("late readback must not confirm", fixture.listener.confirmed.isEmpty());
        }
    }

    @Test
    public void replacementCommandOnSharedEqKeyOnlyConfirmsLatestTarget() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(25_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetEqPreset first = new Command.SetEqPreset(1);
            Command.SetEqPreset second = new Command.SetEqPreset(2);
            fixture.session.submit(first);
            fixture.session.submit(second);
            OppoTestSupport.await("second EQ frame", () ->
                    fixture.transport.hasWrittenBytes(OppoProtocol.SET_EQ_MODE,
                            OppoTestSupport.hex("02")));

            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EQ_MODE_RESPONSE,
                    "00 01"));
            fixture.listener.awaitPublication(Attribute.EQ_PRESET, Source.REPORTED);
            OppoTestSupport.sleep(60L);
            assertTrue("old target readback must not confirm replacement",
                    fixture.listener.confirmed.isEmpty());

            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.EQ_MODE_RESPONSE,
                    "00 02"));
            fixture.listener.awaitConfirmed(second);
            assertFalse(fixture.listener.confirmed.contains(first));
            assertEquals(1, fixture.listener.confirmed.size());
            assertEquals(Integer.valueOf(2), fixture.listener
                    .lastPublication(Attribute.EQ_PRESET).value);
            assertEquals(Source.CONFIRMED, fixture.listener
                    .lastPublication(Attribute.EQ_PRESET).source);
        }
    }

    @Test
    public void customEqRequiresDeviceFilterResponseBeforeConfirming() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(30_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            int[] curve = {3, 3, 3, 3, 3, 3};
            Command.SetCustomEq command = new Command.SetCustomEq(curve);
            fixture.session.submit(command);
            OppoTestSupport.await("custom EQ four-frame flow", () ->
                    fixture.transport.hasWritten(OppoWireCodec.SET_EAR_RESTORE)
                            && fixture.transport.hasWritten(OppoWireCodec.SET_HEARING_CURVE)
                            && fixture.transport.hasWritten(OppoWireCodec.QUERY_HEARING_FILTER)
                            && fixture.transport.hasWritten(OppoWireCodec.FEATURE_SWITCH));
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoProtocol.SET_HEARING_PROFILE_ACK, "00"));
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoProtocol.SET_HEARING_CURVE_ACK, "00"));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_FEATURE_ACK, "00"));
            fixture.listener.awaitAccepted(command);
            OppoTestSupport.sleep(60L);
            assertTrue("custom EQ ACKs must not confirm", fixture.listener.confirmed.isEmpty());
            assertTrue(fixture.listener.publicationsOf(Attribute.CUSTOM_EQ).isEmpty());

            byte[] data = {0x11, 0x22, 0x33, 0x44};
            // 错误 uid 的滤波响应不能确认。
            fixture.transport.feed(OppoTestSupport.frame(0x8416,
                    OppoTestSupport.hearingFilterBlob(data, 0x13)));
            OppoTestSupport.sleep(60L);
            assertTrue(fixture.listener.confirmed.isEmpty());

            fixture.transport.feed(OppoTestSupport.frame(0x8416,
                    OppoTestSupport.hearingFilterBlob(data,
                            OppoWireCodec.HEARING_PROFILE_ID)));
            fixture.listener.awaitConfirmed(command);
            OppoTestSupport.await("confirmed custom EQ publication", () ->
                    fixture.listener.publicationsOf(Attribute.CUSTOM_EQ).size() == 1);
            OppoTestSupport.RecordingListener.Publication published =
                    fixture.listener.lastPublication(Attribute.CUSTOM_EQ);
            assertArrayEquals(curve, (int[]) published.value);
            assertEquals(Source.CONFIRMED, published.source);
            OppoTestSupport.await("filter coefficient replay", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.SET_EAR_SCAN,
                            OppoTestSupport.hex("03 04 00 11 22 33 44 00 00 00 12")));
            OppoTestSupport.await("golden sound enabled again", () ->
                    fixture.transport.countWrittenBytes(OppoWireCodec.FEATURE_SWITCH,
                            OppoTestSupport.hex("0B 01")) >= 2);
        }
    }

    @Test
    public void dualConnectionIsConfirmedByDevicesTableNotByAck() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(40_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetDualConnection command = new Command.SetDualConnection(true);
            fixture.session.submit(command);
            OppoTestSupport.await("dual connection frame", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.FEATURE_SWITCH,
                            OppoTestSupport.hex("11 01")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_FEATURE_ACK, "00"));
            fixture.listener.awaitAccepted(command);
            OppoTestSupport.sleep(60L);
            assertTrue("dual connection ACK must not confirm",
                    fixture.listener.confirmed.isEmpty());
            assertTrue(fixture.listener.publicationsOf(Attribute.DUAL_CONNECTION).isEmpty());

            byte[] table = OppoTestSupport.multiConnectPayload(new String[][]{
                    {"99:28:C8:52:F0:90", "MEIZU 21 Pro", "01"},
                    {"25:75:69:F8:CC:E0", "Mi 10 Pro", "00"},
            });
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoProtocol.MULTI_CONNECT_RESPONSE, table));
            fixture.listener.awaitConfirmed(command);
            OppoTestSupport.RecordingListener.Publication dual =
                    fixture.listener.lastPublication(Attribute.DUAL_CONNECTION);
            assertEquals(Boolean.TRUE, dual.value);
            assertEquals(Source.CONFIRMED, dual.source);
            assertEquals(Source.CONFIRMED, fixture.listener
                    .lastPublication(Attribute.DUAL_DEVICES).source);
        }
    }

    @Test
    public void dualConnectionOffConfirmedBySingleCurrentDeviceTable() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(41_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetDualConnection command = new Command.SetDualConnection(false);
            fixture.session.submit(command);
            OppoTestSupport.await("dual connection off frame", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.FEATURE_SWITCH,
                            OppoTestSupport.hex("11 00")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_FEATURE_ACK, "00"));
            fixture.listener.awaitAccepted(command);
            byte[] table = OppoTestSupport.multiConnectPayload(new String[][]{
                    {"AA:BB:CC:DD:EE:FF", "MEIZU 21 Pro", "01"},
            });
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoProtocol.MULTI_CONNECT_RESPONSE, table));
            fixture.listener.awaitConfirmed(command);
            OppoTestSupport.RecordingListener.Publication dual =
                    fixture.listener.lastPublication(Attribute.DUAL_CONNECTION);
            assertEquals(Boolean.FALSE, dual.value);
            assertEquals(Source.CONFIRMED, dual.source);
        }
    }

    @Test
    public void findEarphoneAckOnlyAcceptsAndNeverConfirms() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(45_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.FindEarphone command = new Command.FindEarphone(true);
            fixture.session.submit(command);
            OppoTestSupport.await("find earphone frame", () ->
                    fixture.transport.hasWrittenBytes(OppoProtocol.SET_FIND_MODE,
                            OppoTestSupport.hex("01")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_FIND_MODE_ACK, "00"));
            fixture.listener.awaitAccepted(command);
            OppoTestSupport.sleep(60L);
            assertTrue(fixture.listener.confirmed.isEmpty());
            assertTrue(fixture.listener.publications.isEmpty());
        }
    }

    @Test
    public void codecReadbackConfirmsCodecButAckAndCodecOnlyReadbackNeverConfirmHiRes() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(50_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command.SetCodec setCodec = new Command.SetCodec(Codec.LHDC);
            fixture.session.submit(setCodec);
            OppoTestSupport.await("LHDC codec frame", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.SET_CODEC,
                            OppoTestSupport.hex("08 00 00")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_CODEC_ACK, "00"));
            fixture.listener.awaitAccepted(setCodec);
            OppoTestSupport.sleep(60L);
            assertTrue("codec ACK must not confirm", fixture.listener.confirmed.isEmpty());

            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.CODEC_RESPONSE,
                    "00 02"));
            fixture.listener.awaitPublication(Attribute.CODEC, Source.REPORTED);
            assertEquals(Codec.AAC, fixture.listener
                    .lastPublication(Attribute.CODEC).value);
            assertTrue(fixture.listener.confirmed.isEmpty());

            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.CODEC_RESPONSE,
                    "00 08"));
            fixture.listener.awaitConfirmed(setCodec);
            assertEquals(Codec.LHDC, fixture.listener
                    .lastPublication(Attribute.CODEC).value);
            assertEquals(Source.CONFIRMED, fixture.listener
                    .lastPublication(Attribute.CODEC).source);

            Command.SetHighResolution hiRes = new Command.SetHighResolution(true);
            fixture.session.submit(hiRes);
            OppoTestSupport.await("hi-res frame", () ->
                    fixture.transport.hasWrittenBytes(OppoWireCodec.SET_CODEC,
                            OppoTestSupport.hex("08 01 00")));
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.SET_CODEC_ACK, "00"));
            fixture.listener.awaitAccepted(hiRes);
            // 0x0114 只回传编码 id，没有 Hi-Res 位：编码回读不得伪造 HI_RES 确认。
            fixture.transport.feed(OppoTestSupport.frame(OppoProtocol.CODEC_RESPONSE,
                    "00 08"));
            OppoTestSupport.sleep(80L);
            assertFalse(fixture.listener.confirmed.contains(hiRes));
            assertTrue(fixture.listener.publicationsOf(Attribute.HI_RES).isEmpty());
        }
    }

    @Test
    public void refreshRequestsAllReadbackQueries() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(55_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            int[] commands = {
                    OppoWireCodec.QUERY_BATTERY, OppoWireCodec.QUERY_ANC,
                    OppoProtocol.QUERY_EAR_STATUS, OppoProtocol.QUERY_EQ_MODE,
                    OppoProtocol.QUERY_CODEC, OppoProtocol.QUERY_CODEC_LIST,
                    OppoProtocol.QUERY_MULTI_CONNECT,
            };
            int[] before = new int[commands.length];
            for (int index = 0; index < commands.length; index++) {
                before[index] = fixture.transport.countWritten(commands[index]);
            }
            fixture.session.submit(new Command.Refresh());
            for (int index = 0; index < commands.length; index++) {
                final int command = commands[index];
                final int previous = before[index];
                OppoTestSupport.await("refresh query 0x" + Integer.toHexString(command),
                        () -> fixture.transport.countWritten(command) > previous);
            }
            assertTrue(fixture.listener.confirmed.isEmpty());
            assertTrue(fixture.listener.accepted.isEmpty());
        }
    }

    @Test
    public void x2CapabilitiesNarrowWhenDeviceOmitsExpectedActiveReports() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(60_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            fixture.transport.feed(OppoTestSupport.frame(
                    OppoWireCodec.NOTIFICATION_SUPPORT_RESPONSE, "00 01 01"));
            OppoTestSupport.await("capabilities narrowed", () ->
                    fixture.listener.lastCapabilities() != null);
            CapabilitySet changed = fixture.listener.lastCapabilities();
            assertEquals(Verification.VERIFIED, changed.verification(Capability.BATTERY));
            assertEquals(Verification.VERIFIED,
                    changed.verification(Capability.CHARGING_STATE));
            assertEquals(Verification.EXPERIMENTAL,
                    changed.verification(Capability.WEAR_DETECTION));
            assertEquals(Verification.EXPERIMENTAL,
                    changed.verification(Capability.NOISE_MODES));
            assertEquals(Verification.EXPERIMENTAL,
                    changed.verification(Capability.NOISE_LEVELS));
            assertEquals(Verification.VERIFIED,
                    changed.verification(Capability.EQ_PRESETS));
        }
    }

    @Test
    public void unverifiedModelCapabilitiesAreSupplementedFromReadbacksOnly() {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(65_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(
                "OPPO Enco Air3", clock)) {
            assertTrue("no capability claimed before evidence",
                    fixture.listener.capabilityChanges.isEmpty());
            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.BATTERY_RESPONSE,
                    "01 4B 02 CA 03 64"));
            fixture.listener.awaitPublication(Attribute.BATTERY, Source.REPORTED);
            OppoTestSupport.await("battery capability supplement", () ->
                    fixture.listener.lastCapabilities() != null
                            && fixture.listener.lastCapabilities().verification(
                                    Capability.BATTERY) == Verification.EXPERIMENTAL);
            CapabilitySet batteryCaps = fixture.listener.lastCapabilities();
            assertEquals(Verification.EXPERIMENTAL,
                    batteryCaps.verification(Capability.CHARGING_STATE));
            assertNotEquals(Verification.VERIFIED,
                    batteryCaps.verification(Capability.BATTERY));
            assertEquals(Verification.UNKNOWN,
                    batteryCaps.verification(Capability.NOISE_MODES));

            fixture.transport.feed(OppoTestSupport.frame(OppoWireCodec.ANC_RESPONSE,
                    "00 01 01 10 00"));
            OppoTestSupport.await("ANC capability supplement", () -> {
                CapabilitySet caps = fixture.listener.lastCapabilities();
                return caps != null
                        && caps.verification(Capability.NOISE_MODES)
                                == Verification.EXPERIMENTAL
                        && caps.verification(Capability.NOISE_LEVELS)
                                == Verification.EXPERIMENTAL;
            });
            assertNotEquals(Verification.VERIFIED,
                    fixture.listener.lastCapabilities().verification(Capability.NOISE_MODES));
        }
    }

    @Test
    public void closingOldSessionDoesNotAffectNewSession() throws Exception {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(70_000L);
        OppoEncoAdapter adapter = new OppoEncoAdapter();
        DeviceIdentity identity = new DeviceIdentity(
                io.github.cnnceart.flymeears.core.DeviceId.bluetooth(
                        OppoTestSupport.DEVICE_ADDRESS), X2, null, adapter.id());
        OppoTestSupport.RecordingListener oldListener =
                new OppoTestSupport.RecordingListener();
        OppoTestSupport.RecordingListener newListener =
                new OppoTestSupport.RecordingListener();
        OppoEncoSession oldSession = (OppoEncoSession) adapter.open(identity,
                new SessionContext(identity, 1L, clock, oldListener));
        OppoEncoSession newSession = (OppoEncoSession) adapter.open(identity,
                new SessionContext(identity, 2L, clock, newListener));
        OppoTestSupport.FakeTransport oldTransport = new OppoTestSupport.FakeTransport();
        OppoTestSupport.FakeTransport newTransport = new OppoTestSupport.FakeTransport();
        Thread oldReader = new Thread(() -> oldSession.start(oldTransport), "old-reader");
        Thread newReader = new Thread(() -> newSession.start(newTransport), "new-reader");
        oldReader.setDaemon(true);
        newReader.setDaemon(true);
        oldReader.start();
        newReader.start();
        oldTransport.awaitWritten(OppoWireCodec.QUERY_NOTIFICATION_SUPPORT);
        newTransport.awaitWritten(OppoWireCodec.QUERY_NOTIFICATION_SUPPORT);

        Command.SetEqPreset oldCommand = new Command.SetEqPreset(1);
        oldSession.submit(oldCommand);
        oldTransport.awaitWritten(OppoProtocol.SET_EQ_MODE);
        long oldGeneration = oldSession.generation();
        long newGeneration = newSession.generation();

        oldSession.close();
        assertTrue(oldSession.isClosed());
        assertTrue(oldSession.generation() > oldGeneration);
        assertFalse("new session stays open", newSession.isClosed());
        assertEquals("new session generation is independent",
                newGeneration, newSession.generation());
        assertTrue("session close must not close the runtime-owned transport",
                oldTransport.isOpen());
        oldReader.join(2000L);
        assertFalse("old read loop stops on close", oldReader.isAlive());

        int oldPublications = oldListener.publications.size();
        oldTransport.feed(OppoTestSupport.frame(OppoWireCodec.BATTERY_RESPONSE,
                "01 4B 02 CA 03 64"));
        int oldWrittenAfterClose = oldTransport.capturedBytes().length;
        OppoTestSupport.sleep(400L);
        assertEquals("closed session publishes nothing",
                oldPublications, oldListener.publications.size());
        assertEquals("queued writes of the old session are cancelled",
                oldWrittenAfterClose, oldTransport.capturedBytes().length);
        assertTrue(oldListener.confirmed.isEmpty());

        Command.SetNoiseMode newCommand = new Command.SetNoiseMode(NoiseMode.TRANSPARENCY);
        newSession.submit(newCommand);
        newTransport.awaitWritten(OppoWireCodec.SET_ANC);
        newTransport.feed(OppoTestSupport.frame(OppoProtocol.SET_ANC_ACK, "00"));
        newListener.awaitAccepted(newCommand);
        newTransport.feed(OppoTestSupport.frame(OppoWireCodec.ANC_RESPONSE,
                "00 01 01 04 00"));
        newListener.awaitConfirmed(newCommand);
        assertEquals(NoiseMode.TRANSPARENCY,
                newListener.lastPublication(Attribute.NOISE_MODE).value);
        assertEquals(Source.CONFIRMED,
                newListener.lastPublication(Attribute.NOISE_MODE).source);
        assertEquals(oldPublications, oldListener.publications.size());
        assertEquals(0, oldListener.confirmed.size());

        newSession.close();
        newTransport.close();
        oldTransport.close();
        newReader.join(2000L);
        assertFalse(newReader.isAlive());
    }

    @Test
    public void submitIsThreadSafeAndWritesStayOnOneSessionWriterThread() throws Exception {
        OppoTestSupport.MutableClock clock = new OppoTestSupport.MutableClock(80_000L);
        try (OppoTestSupport.SessionFixture fixture = OppoTestSupport.open(X2, clock)) {
            Command[] commands = {
                    new Command.SetNoiseMode(NoiseMode.ANC),
                    new Command.SetNoiseMode(NoiseMode.OFF),
                    new Command.SetEqPreset(2),
                    new Command.SetCodec(Codec.AAC),
                    new Command.SetDualConnection(false),
                    new Command.FindEarphone(false),
                    new Command.SetLowLatency(true),
                    new Command.Refresh(),
            };
            Thread[] threads = new Thread[commands.length];
            for (int index = 0; index < commands.length; index++) {
                final Command command = commands[index];
                threads[index] = new Thread(() -> fixture.session.submit(command),
                        "test-submit-" + index);
                threads[index].start();
            }
            for (Thread thread : threads) {
                thread.join(2000L);
            }
            OppoTestSupport.await("all concurrent commands written", () ->
                    fixture.transport.hasWritten(OppoWireCodec.SET_ANC)
                            && fixture.transport.hasWritten(OppoProtocol.SET_EQ_MODE)
                            && fixture.transport.hasWritten(OppoWireCodec.SET_CODEC)
                            && fixture.transport.hasWritten(OppoProtocol.SET_FIND_MODE)
                            && fixture.transport.hasWrittenBytes(OppoWireCodec.FEATURE_SWITCH,
                                    OppoTestSupport.hex("11 00"))
                            && fixture.transport.hasWrittenBytes(OppoWireCodec.FEATURE_SWITCH,
                                    OppoTestSupport.hex("06 01")));
            List<String> writerThreads = fixture.transport.writeThreads();
            assertFalse(writerThreads.isEmpty());
            Set<String> distinct = new HashSet<>(writerThreads);
            assertEquals("all writes come from one per-session writer thread",
                    1, distinct.size());
            assertTrue(distinct.iterator().next().contains("FlymeEars-oppo-"));
            assertFalse(fixture.transport.writtenFrames().isEmpty());
        }
    }
}
