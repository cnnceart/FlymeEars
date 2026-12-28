package io.github.cnnceart.flymeears.host;

import io.github.cnnceart.flymeears.core.EqCurveMapper;
import java.util.Arrays;

/**
 * Pure conversion between canonical custom-EQ observations (device bands in integer dB)
 * and the Meizu CfgEQActivity slider curve (10 native bands in integer dB, range -60..60).
 */
public final class EqCurveProjection {
    public static final int PAGE_BANDS = EqCurveMapper.NATIVE_BANDS.length;

    private EqCurveProjection() { }

    /** Missing or unrecognized observations produce a flat 10-band curve (0 dB). */
    public static int[] fromObservation(int[] canonicalBands) {
        if (canonicalBands == null || canonicalBands.length == 0) return new int[PAGE_BANDS];
        int[] native10;
        if (canonicalBands.length == 6) {
            native10 = EqCurveMapper.toNativeBands(canonicalBands);
        } else if (canonicalBands.length == PAGE_BANDS) {
            native10 = canonicalBands.clone();
        } else {
            return new int[PAGE_BANDS];
        }
        for (int i = 0; i < native10.length; i++) native10[i] = clampDb(native10[i]);
        return native10;
    }

    /** Folds 10 slider dB values into the canonical 6 device bands, clamping to -60..60 dB. */
    public static int[] toCommandBands(int[] pageGains) {
        if (pageGains == null || pageGains.length != PAGE_BANDS) {
            throw new IllegalArgumentException("custom EQ expects " + PAGE_BANDS + " bands");
        }
        int[] folded = EqCurveMapper.toDeviceBands(pageGains);
        for (int i = 0; i < folded.length; i++) folded[i] = clampDb(folded[i]);
        return folded;
    }

    private static int clampDb(int value) {
        return Math.max(-60, Math.min(60, value));
    }
}
