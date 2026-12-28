package io.github.cnnceart.flymeears.core;

/** How strongly a capability claim is supported by evidence. */
public enum Verification {
    /** Implemented and verified against the device and current adapter profile. */
    VERIFIED,
    /** Implemented but not proven for this model/firmware; must be explicitly opted in. */
    EXPERIMENTAL,
    UNSUPPORTED,
    UNKNOWN
}
