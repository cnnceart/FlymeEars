package io.github.cnnceart.flymeears.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.EnumSet;
import org.junit.Test;

public final class CapabilitySetTest {
    @Test
    public void verifiedIsVisibleButExperimentalNeedsOptIn() {
        CapabilitySet set = CapabilitySet.builder()
                .verified(Capability.BATTERY)
                .experimental(Capability.CUSTOM_EQ)
                .build();
        assertTrue(set.isAvailable(Capability.BATTERY, EnumSet.noneOf(Capability.class)));
        assertFalse(set.isAvailable(Capability.CUSTOM_EQ, EnumSet.noneOf(Capability.class)));
        assertTrue(set.isAvailable(Capability.CUSTOM_EQ, EnumSet.of(Capability.CUSTOM_EQ)));
        assertFalse(set.isAvailable(Capability.NOISE_MODES, EnumSet.allOf(Capability.class)));
    }
}
