package io.github.cnnceart.flymeears.core;

import java.util.Objects;

/** Immutable context for one protocol session. */
public final class SessionContext {
    private final DeviceIdentity identity;
    private final long sessionEpoch;
    private final Clock clock;
    private final SessionListener listener;

    public SessionContext(DeviceIdentity identity, long sessionEpoch, Clock clock,
                          SessionListener listener) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.sessionEpoch = sessionEpoch;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    public DeviceIdentity identity() { return identity; }
    public DeviceId deviceId() { return identity.id(); }
    public long sessionEpoch() { return sessionEpoch; }
    public Clock clock() { return clock; }
    public SessionListener listener() { return listener; }
}
