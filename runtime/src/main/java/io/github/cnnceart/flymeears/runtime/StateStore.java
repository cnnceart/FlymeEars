package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.DeviceId;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Persists only user-owned settings and opt-ins, never live connection truth. */
public interface StateStore {
    DeviceSettings loadSettings(DeviceId deviceId);
    void saveSettings(DeviceId deviceId, DeviceSettings settings);

    final class DeviceSettings {
        private final String localAlias;
        private final Set<Capability> experimentalOptIn;

        public DeviceSettings(String localAlias, Set<Capability> experimentalOptIn) {
            this.localAlias = localAlias == null || localAlias.isEmpty() ? null : localAlias;
            EnumSet<Capability> copy = EnumSet.noneOf(Capability.class);
            if (experimentalOptIn != null) copy.addAll(experimentalOptIn);
            this.experimentalOptIn = Collections.unmodifiableSet(copy);
        }

        public static DeviceSettings empty() {
            return new DeviceSettings(null, Collections.emptySet());
        }

        public String localAlias() { return localAlias; }
        public Set<Capability> experimentalOptIn() { return experimentalOptIn; }
    }
}
