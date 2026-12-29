package io.github.cnnceart.flymeears.ipc;

/** Tracks the last consumed broker event sequence; runs on the client's single IO thread. */
final class BrokerEventCursor {
    private long position;

    long position() {
        return position;
    }

    void reset(long head) {
        position = Math.max(0L, head);
    }

    /** Advances to the provider's head, or snaps back after a provider restart/log gap. */
    boolean advance(long head, boolean gap) {
        long previous = position;
        position = gap ? head : Math.max(position, head);
        return position > previous;
    }
}
