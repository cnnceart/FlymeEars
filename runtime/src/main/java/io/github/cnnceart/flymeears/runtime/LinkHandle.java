package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.EarphoneSession;
import io.github.cnnceart.flymeears.core.TransportSpec;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns exactly one connection attempt. Closing it can never touch another attempt's resources. */
final class LinkHandle {
    final long epoch;
    final TransportSpec spec;
    final Object resourceLock = new Object();
    final AtomicBoolean closed = new AtomicBoolean();
    volatile ByteTransport transport;
    volatile EarphoneSession session;

    LinkHandle(long epoch, TransportSpec spec) {
        this.epoch = epoch;
        this.spec = spec;
    }

    void markClosed() {
        synchronized (resourceLock) {
            closed.set(true);
        }
    }

    void close() {
        EarphoneSession ownedSession;
        ByteTransport ownedTransport;
        synchronized (resourceLock) {
            closed.set(true);
            ownedSession = session;
            ownedTransport = transport;
            session = null;
            transport = null;
        }
        if (ownedSession != null) {
            try {
                ownedSession.close();
            } catch (Throwable ignored) {
                // Resource teardown must never be able to suppress the other close.
            }
        }
        if (ownedTransport != null) {
            try {
                ownedTransport.close();
            } catch (Throwable ignored) {
                // Best effort. Ownership of this transport ends here.
            }
        }
    }
}
