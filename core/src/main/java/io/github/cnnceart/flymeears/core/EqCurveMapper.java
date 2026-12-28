package io.github.cnnceart.flymeears.core;

/**
 * Band-grid conversion between the canonical 10-band host slider grid and the
 * 6-band device equalizer grid. Pure math only; decibels on both sides.
 */
public final class EqCurveMapper {

    /** Canonical 10 slider center frequencies in Hz. */
    public static final int[] NATIVE_BANDS = {62, 100, 200, 400, 800, 1600, 3200, 6400, 12800, 16000};

    /** Exclusive upper frequency edges of the 6 device bands. */
    private static final int[] DEVICE_EDGES = {150, 400, 1000, 2500, 6000, Integer.MAX_VALUE};

    private EqCurveMapper() { }

    /** Folds 10-band decibel gains into 6 bands (average inside each band, nearest for gaps). */
    public static int[] toDeviceBands(int[] nativeDb) {
        int[] out = new int[DEVICE_EDGES.length];
        if (nativeDb == null) return out;
        for (int band = 0; band < DEVICE_EDGES.length; band++) {
            int lower = band == 0 ? 0 : DEVICE_EDGES[band - 1];
            int sum = 0;
            int count = 0;
            for (int i = 0; i < NATIVE_BANDS.length && i < nativeDb.length; i++) {
                int freq = NATIVE_BANDS[i];
                if (freq >= lower && freq < DEVICE_EDGES[band]) {
                    sum += nativeDb[i];
                    count++;
                }
            }
            out[band] = count > 0 ? Math.round(sum / (float) count) : nearest(nativeDb, lower);
        }
        return out;
    }

    /** Expands 6-band decibel gains onto the 10-band host grid by band membership. */
    public static int[] toNativeBands(int[] deviceDb) {
        int[] out = new int[NATIVE_BANDS.length];
        if (deviceDb == null) return out;
        for (int i = 0; i < NATIVE_BANDS.length; i++) {
            int band = 0;
            while (band < DEVICE_EDGES.length - 1 && NATIVE_BANDS[i] >= DEVICE_EDGES[band]) {
                band++;
            }
            out[i] = band < deviceDb.length ? deviceDb[band] : 0;
        }
        return out;
    }

    private static int nearest(int[] nativeDb, int lower) {
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < NATIVE_BANDS.length && i < nativeDb.length; i++) {
            int distance = Math.abs(NATIVE_BANDS[i] - lower);
            if (distance < bestDistance) {
                best = nativeDb[i];
                bestDistance = distance;
            }
        }
        return best;
    }
}
