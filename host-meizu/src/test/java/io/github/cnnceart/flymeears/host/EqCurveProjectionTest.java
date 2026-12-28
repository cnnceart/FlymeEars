package io.github.cnnceart.flymeears.host;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public final class EqCurveProjectionTest {
    @Test public void expandsSixDeviceBandsToTenPageBands() {
        int[] nativeCurve = EqCurveProjection.fromObservation(new int[]{-5, 0, 7, 3, 0, 17});
        assertEquals(10, nativeCurve.length);
        // edges 150/400/1000/2500/6000: [62,100]->0, [200]->1, [400,800]->2, [1600]->3, [3200]->4, [6400..16000]->5
        assertArrayEquals(new int[]{-5, -5, 0, 7, 7, 3, 0, 17, 17, 17}, nativeCurve);
    }

    @Test public void foldsTenPageBandsBackToSixDeviceBands() {
        int[] command = EqCurveProjection.toCommandBands(
                new int[]{-6, -4, -1, 1, 4, 6, 8, 10, 14, 20});
        assertEquals(6, command.length);
        assertArrayEquals(new int[]{-5, -1, 3, 6, 8, 15}, command);
    }

    @Test public void rejectsWrongBandCounts() {
        try {
            EqCurveProjection.toCommandBands(new int[9]);
            org.junit.Assert.fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) { }
    }
}
