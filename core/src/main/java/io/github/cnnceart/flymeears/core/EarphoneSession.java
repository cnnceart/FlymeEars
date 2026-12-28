package io.github.cnnceart.flymeears.core;

/** One protocol conversation. It never owns the socket or thread lifecycle; the runtime does. */
public interface EarphoneSession {
    /** Starts protocol reads/writes; may block on the runtime's per-device executor. */
    void start(ByteTransport transport);
    /** Thread-safe; called by the runtime's command coordinator. */
    void submit(Command command);
    /** Idempotent; releases protocol resources and interrupts its read loop. */
    void close();
}
