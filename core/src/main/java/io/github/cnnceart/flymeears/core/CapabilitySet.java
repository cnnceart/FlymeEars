package io.github.cnnceart.flymeears.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Immutable capability claims for one device profile. */
public final class CapabilitySet {
    private final Map<Capability, Verification> values;

    private CapabilitySet(Map<Capability, Verification> source) {
        EnumMap<Capability, Verification> copy = new EnumMap<>(Capability.class);
        for (Capability capability : Capability.values()) {
            copy.put(capability, source.getOrDefault(capability, Verification.UNKNOWN));
        }
        values = Collections.unmodifiableMap(copy);
    }

    public static CapabilitySet empty() {
        return new CapabilitySet(Collections.emptyMap());
    }

    public static Builder builder() {
        return new Builder();
    }

    public Verification verification(Capability capability) {
        return values.get(capability);
    }

    public boolean isAvailable(Capability capability, Set<Capability> optedInExperimental) {
        Verification verification = verification(capability);
        if (verification == Verification.VERIFIED) {
            return true;
        }
        return verification == Verification.EXPERIMENTAL
                && optedInExperimental != null
                && optedInExperimental.contains(capability);
    }

    public Map<Capability, Verification> asMap() {
        return values;
    }

    public CapabilitySet with(Capability capability, Verification verification) {
        EnumMap<Capability, Verification> copy = new EnumMap<>(values);
        copy.put(capability, verification);
        return new CapabilitySet(copy);
    }

    public static final class Builder {
        private final EnumMap<Capability, Verification> values = new EnumMap<>(Capability.class);

        public Builder set(Capability capability, Verification verification) {
            values.put(capability, verification);
            return this;
        }

        public Builder verified(Capability... capabilities) {
            for (Capability capability : capabilities) {
                values.put(capability, Verification.VERIFIED);
            }
            return this;
        }

        public Builder experimental(Capability... capabilities) {
            for (Capability capability : capabilities) {
                values.put(capability, Verification.EXPERIMENTAL);
            }
            return this;
        }

        public CapabilitySet build() {
            return new CapabilitySet(values);
        }
    }
}
