package io.github.cnnceart.flymeears.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public final class CommandCoordinatorTest {
    private static final DeviceId A = DeviceId.bluetooth("AA:BB:CC:DD:EE:01");
    private static final DeviceId B = DeviceId.bluetooth("AA:BB:CC:DD:EE:02");

    @Test
    public void ackDoesNotConfirmAndLateReadbackConfirmsOnce() {
        CommandCoordinator c = new CommandCoordinator();
        CommandCoordinator.Submission submission = c.submit(A, new Command.SetNoiseMode(NoiseMode.ANC), 10, 500);
        assertEquals(CommandCoordinator.Submission.Disposition.NEW, submission.disposition());
        long token = submission.pending().token();
        assertNotNull(c.accepted(A, token));
        assertNull(c.accepted(A, token));
        assertTrue(c.current(A, "SET_NOISE_MODE").accepted());
        assertNotNull(c.confirmed(A, token, 20));
        assertNull(c.confirmed(A, token, 21));
        assertNull(c.current(A, "SET_NOISE_MODE"));
    }

    @Test
    public void newerTargetReplacesOlderAndOldTokenCannotComplete() {
        CommandCoordinator c = new CommandCoordinator();
        long first = c.submit(A, new Command.SetNoiseMode(NoiseMode.ANC), 10, 500).pending().token();
        CommandCoordinator.Submission second = c.submit(A, new Command.SetNoiseMode(NoiseMode.OFF), 11, 500);
        assertEquals(CommandCoordinator.Submission.Disposition.REPLACED, second.disposition());
        assertTrue(first != second.pending().token());
        assertNull(c.confirmed(A, first, 12));
        assertNotNull(c.confirmed(A, second.pending().token(), 12));
    }

    @Test
    public void duplicateDoesNotConsumeNewToken() {
        CommandCoordinator c = new CommandCoordinator();
        Command cmd = new Command.SetCodec(Codec.LDAC);
        long t1 = c.submit(A, cmd, 10, 500).pending().token();
        CommandCoordinator.Submission dup = c.submit(A, cmd, 11, 500);
        assertEquals(CommandCoordinator.Submission.Disposition.DUPLICATE, dup.disposition());
        assertEquals(t1, dup.pending().token());
    }

    @Test
    public void timeoutRemovesOnlyExpiredDevice() {
        CommandCoordinator c = new CommandCoordinator();
        c.submit(A, new Command.SetLowLatency(true), 100, 200);
        long b = c.submit(B, new Command.SetLowLatency(true), 100, 1000).pending().token();
        List<CommandResult> expired = c.expire(301);
        assertEquals(1, expired.size());
        assertEquals(A, expired.get(0).deviceId());
        assertEquals(CommandStatus.TIMEOUT, expired.get(0).status());
        assertNotNull(c.current(B, "SET_LOW_LATENCY"));
        assertNotNull(c.confirmed(B, b, 302));
    }

    @Test
    public void eqKindsShareOneCoalescingWindow() {
        CommandCoordinator c = new CommandCoordinator();
        c.submit(A, new Command.SetEqPreset(1), 10, 500);
        CommandCoordinator.Submission replaced = c.submit(A, new Command.SetCustomEq(new int[]{1, 2, 3}), 11, 500);
        assertEquals(CommandCoordinator.Submission.Disposition.REPLACED, replaced.disposition());
        assertEquals(1, c.pending(A).size());
        assertEquals("EQ", c.pending(A).get(0).key());
    }

    @Test
    public void disconnectCancelsPendingCommandsForThatDeviceOnly() {
        CommandCoordinator c = new CommandCoordinator();
        c.submit(A, new Command.SetDualConnection(true), 10, 500);
        c.submit(B, new Command.SetDualConnection(true), 10, 500);
        List<CommandResult> cancelled = c.cancelDevice(A, "link closed", 20);
        assertEquals(1, cancelled.size());
        assertEquals(CommandStatus.CANCELLED, cancelled.get(0).status());
        assertFalse(c.pending(B).isEmpty());
    }
}
