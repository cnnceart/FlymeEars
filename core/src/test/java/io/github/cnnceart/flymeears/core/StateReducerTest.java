package io.github.cnnceart.flymeears.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class StateReducerTest {
    private static final DeviceId ID = DeviceId.bluetooth("2C:4D:79:66:AE:74");

    private static DeviceSnapshot base() {
        return DeviceSnapshot.empty(new DeviceIdentity(ID, "Enco X2", null, "oppo"),
                CapabilitySet.builder().verified(Capability.BATTERY).build());
    }

    @Test
    public void staleValuesCannotOverwriteNewerOnes() {
        DeviceSnapshot state = StateReducer.beginEpoch(base(), 1);
        state = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.BATTERY,
                new BatteryState(80, null, null, null, null, null), Source.REPORTED, 100));
        DeviceSnapshot stale = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.BATTERY,
                new BatteryState(20, null, null, null, null, null), Source.REPORTED, 90));
        assertSame(state, stale);
        assertEquals(Integer.valueOf(80), stale.value(Attribute.BATTERY, BatteryState.class).leftPercent());
    }

    @Test
    public void confirmedAtSameTimeWinsButReportedDoesNotReplaceConfirmed() {
        DeviceSnapshot state = StateReducer.beginEpoch(base(), 1);
        state = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.NOISE_MODE,
                NoiseMode.OFF, Source.REPORTED, 100));
        state = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.NOISE_MODE,
                NoiseMode.ANC, Source.CONFIRMED, 100));
        assertEquals(NoiseMode.ANC, state.value(Attribute.NOISE_MODE, NoiseMode.class));
        DeviceSnapshot laterReport = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.NOISE_MODE,
                NoiseMode.OFF, Source.REPORTED, 100));
        assertSame(state, laterReport);
    }

    @Test
    public void oldEpochAndUnknownEpochAreIgnored() {
        DeviceSnapshot state = StateReducer.beginEpoch(base(), 2);
        ObservationEvent old = new ObservationEvent(ID, 1, Attribute.BATTERY,
                new BatteryState(50, null, null, null, null, null), Source.REPORTED, 200);
        assertSame(state, StateReducer.accept(state, old));
        ObservationEvent future = new ObservationEvent(ID, 3, Attribute.BATTERY,
                new BatteryState(50, null, null, null, null, null), Source.REPORTED, 200);
        assertSame(state, StateReducer.accept(state, future));
    }

    @Test
    public void newEpochDropsDynamicStateButKeepsIdentityAndFirmware() {
        DeviceSnapshot state = StateReducer.beginEpoch(base(), 1);
        state = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.BATTERY,
                new BatteryState(80, null, null, null, null, null), Source.REPORTED, 100));
        state = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.FIRMWARE,
                "1.2.3", Source.REPORTED, 100));
        DeviceSnapshot next = StateReducer.beginEpoch(state, 2);
        assertNull(next.observation(Attribute.BATTERY));
        assertEquals("1.2.3", next.value(Attribute.FIRMWARE, String.class));
        assertEquals(2, next.sessionEpoch());
    }

    @Test
    public void expiredObservationIsPrunedInsteadOfReused() {
        DeviceSnapshot state = StateReducer.beginEpoch(base(), 1);
        state = StateReducer.accept(state, new ObservationEvent(ID, 1, Attribute.BATTERY,
                new BatteryState(80, null, null, null, null, null), Source.REPORTED, 100));
        DeviceSnapshot fresh = StateReducer.pruneExpired(state, 200, 1000);
        assertSame(state, fresh);
        DeviceSnapshot expired = StateReducer.pruneExpired(state, 1101, 1000);
        assertNull(expired.observation(Attribute.BATTERY));
        assertFalse(expired.hasFresh(Attribute.BATTERY, 1101, 1000));
        assertTrue(expired.identity().id().equals(ID));
    }
}
