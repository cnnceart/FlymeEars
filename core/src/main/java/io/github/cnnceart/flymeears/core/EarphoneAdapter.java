package io.github.cnnceart.flymeears.core;

/** Vendor protocol integration point. Implementations must not know about the Meizu host. */
public interface EarphoneAdapter {
    /** Stable adapter id stored with user settings and host diagnostics. */
    String id();

    /** Eligibility, not capability proof. Generic adapters may match every bonded audio device. */
    boolean matches(DeviceIdentity identity, SystemFacts systemFacts);

    /** The private transport this adapter needs, or {@link TransportSpec#none()}. */
    TransportSpec transportSpec(DeviceIdentity identity, SystemFacts systemFacts);

    /** Current claims for this exact device. Profiles may refine these after identification. */
    CapabilitySet capabilities(DeviceIdentity identity, SystemFacts systemFacts,
                               DeviceSnapshot knownState);

    /** Opens a conversation. Never called when the transport spec is NONE. */
    EarphoneSession open(DeviceIdentity identity, SessionContext context);
}
