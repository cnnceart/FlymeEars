package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.EarphoneAdapter;
import io.github.cnnceart.flymeears.core.EarphoneSession;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.SystemFacts;
import io.github.cnnceart.flymeears.core.TransportSpec;

/** Baseline third-party support: real name, local alias and system connection state only. */
public final class GenericAudioAdapter implements EarphoneAdapter {
    private static final CapabilitySet CAPABILITIES = CapabilitySet.builder()
            .verified(Capability.RENAME_LOCAL)
            .build();

    @Override public String id() { return "generic-audio"; }

    @Override public boolean matches(DeviceIdentity identity, SystemFacts facts) {
        return facts.bonded() || facts.audioConnected();
    }

    @Override public TransportSpec transportSpec(DeviceIdentity identity, SystemFacts facts) {
        return TransportSpec.none();
    }

    @Override public CapabilitySet capabilities(DeviceIdentity identity, SystemFacts facts,
                                                DeviceSnapshot knownState) {
        return CAPABILITIES;
    }

    @Override public EarphoneSession open(DeviceIdentity identity, SessionContext context) {
        throw new UnsupportedOperationException("generic adapter has no private protocol session");
    }
}
