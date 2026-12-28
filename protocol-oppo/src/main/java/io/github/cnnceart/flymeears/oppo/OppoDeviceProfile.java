package io.github.cnnceart.flymeears.oppo;

import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.protocol.OppoWireConfig;
import java.util.Locale;

/** 按型号声明的协议配置与能力声明。名称只用于挑选 profile，绝不是能力证明。 */
public enum OppoDeviceProfile {
    /** Enco X2：唯一在当前适配器 profile 中真机验证过的型号。 */
    ENCO_X2("enco-x2", OppoWireConfig.STANDARD, x2Capabilities()),
    /** Enco Air2 Pro：ANC 开关值对调，能力未在本 profile 中验证。 */
    ENCO_AIR2_PRO("enco-air2-pro", OppoWireConfig.COMPATIBLE, unverifiedCapabilities()),
    /** 其他 OPPO/Enco 候选：保守起步，会话按设备回读补充证据。 */
    ENCO_GENERIC("enco-generic", OppoWireConfig.STANDARD, unverifiedCapabilities());

    private final String id;
    private final OppoWireConfig wireConfig;
    private final CapabilitySet capabilities;

    OppoDeviceProfile(String id, OppoWireConfig wireConfig, CapabilitySet capabilities) {
        this.id = id;
        this.wireConfig = wireConfig;
        this.capabilities = capabilities;
    }

    public String id() {
        return id;
    }

    public OppoWireConfig wireConfig() {
        return wireConfig;
    }

    public CapabilitySet capabilities() {
        return capabilities;
    }

    /** 按蓝牙名称挑选 profile；未知型号走保守的 {@link #ENCO_GENERIC}。 */
    public static OppoDeviceProfile forName(String deviceName) {
        String normalized = normalize(deviceName);
        if (normalized.equals("encox2") || normalized.endsWith("encox2")) {
            return ENCO_X2;
        }
        if (normalized.contains("encoair2pro")) {
            return ENCO_AIR2_PRO;
        }
        return ENCO_GENERIC;
    }

    private static String normalize(String deviceName) {
        if (deviceName == null) {
            return "";
        }
        return deviceName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static CapabilitySet x2Capabilities() {
        return CapabilitySet.builder()
                .verified(
                        Capability.BATTERY,
                        Capability.CHARGING_STATE,
                        Capability.WEAR_DETECTION,
                        Capability.NOISE_MODES,
                        Capability.NOISE_LEVELS,
                        Capability.CODEC_SELECTION,
                        Capability.EQ_PRESETS,
                        Capability.DUAL_CONNECTION,
                        Capability.RENAME_LOCAL)
                // Hi-Res has no verified readback on X2; Find has no readback and no host
                // entry yet. They must stay opt-in instead of being advertised as proven.
                .experimental(Capability.HIGH_RESOLUTION, Capability.CUSTOM_EQ,
                        Capability.LOW_LATENCY, Capability.FIND_EARPHONE)
                .build();
    }

    /**
     * 未验证型号绝不复制 X2 的 VERIFIED 声明：
     * 能从设备回读证明的能力先留 UNKNOWN，由会话收到有效回读后补成 EXPERIMENTAL；
     * 只能靠写入尝试的能力（HIGH_RESOLUTION / FIND_EARPHONE / CUSTOM_EQ / LOW_LATENCY / RENAME_LOCAL）
     * 直接标 EXPERIMENTAL。RENAME_DEVICE 不在适配器范围内，保持 UNKNOWN。
     */
    private static CapabilitySet unverifiedCapabilities() {
        return CapabilitySet.builder()
                .experimental(
                        Capability.HIGH_RESOLUTION,
                        Capability.FIND_EARPHONE,
                        Capability.CUSTOM_EQ,
                        Capability.LOW_LATENCY,
                        Capability.RENAME_LOCAL)
                .build();
    }
}
