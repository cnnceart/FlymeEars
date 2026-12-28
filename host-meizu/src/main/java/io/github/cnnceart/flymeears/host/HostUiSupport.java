package io.github.cnnceart.flymeears.host;

import io.github.cnnceart.flymeears.core.Capability;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Which canonical concepts this Meizu host build can actually represent. */
public final class HostUiSupport {
    private final Set<Capability> supported;

    private HostUiSupport(Set<Capability> supported) {
        this.supported = Collections.unmodifiableSet(EnumSet.copyOf(supported));
    }

    public static HostUiSupport full() {
        return new HostUiSupport(EnumSet.of(
                Capability.BATTERY, Capability.CHARGING_STATE, Capability.WEAR_DETECTION,
                Capability.NOISE_MODES, Capability.NOISE_LEVELS, Capability.CODEC_SELECTION,
                Capability.HIGH_RESOLUTION, Capability.EQ_PRESETS, Capability.CUSTOM_EQ,
                Capability.LOW_LATENCY, Capability.DUAL_CONNECTION, Capability.FIND_EARPHONE,
                Capability.RENAME_LOCAL, Capability.RENAME_DEVICE));
    }

    public static HostUiSupport only(Capability... capabilities) {
        EnumSet<Capability> set = EnumSet.noneOf(Capability.class);
        Collections.addAll(set, capabilities);
        return new HostUiSupport(set);
    }

    public boolean supports(Capability capability) {
        return supported.contains(capability);
    }
}
