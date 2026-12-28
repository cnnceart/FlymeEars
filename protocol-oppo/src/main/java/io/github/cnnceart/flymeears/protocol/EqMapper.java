package io.github.cnnceart.flymeears.protocol;

import io.github.cnnceart.flymeears.core.EqCurveMapper;

/**
 * 魅族 10 段自定义 EQ ↔ OPPO 6 段听力补偿曲线。
 * Delegates to the canonical pure-Java {@link EqCurveMapper} so host projection and
 * protocol encoding share the exact same band membership rules.
 */
public final class EqMapper {

    /** 原生 EqualizerView 的 10 个频点（Hz）。 */
    public static final int[] NATIVE_BANDS = EqCurveMapper.NATIVE_BANDS;

    private EqMapper() {
    }

    /** 10 段增益 → 6 段（每段取区间内原生频点的均值）。 */
    public static int[] toOppoBands(int[] nativeDb) {
        return EqCurveMapper.toDeviceBands(nativeDb);
    }

    /** 6 段 → 10 段：按频段归属复制，用于把设备侧状态回填到原生滑杆。 */
    public static int[] toNativeBands(int[] oppoDb) {
        return EqCurveMapper.toNativeBands(oppoDb);
    }
}
