package io.github.cnnceart.flymeears.core;

import java.util.Arrays;

/** How an adapter wants the runtime to reach the device. */
public final class TransportSpec {
    public enum Kind { NONE, RFCOMM }

    private final Kind kind;
    private final String uuid;
    private final int[] fallbackChannels;

    private TransportSpec(Kind kind, String uuid, int[] fallbackChannels) {
        this.kind = kind;
        this.uuid = uuid;
        this.fallbackChannels = fallbackChannels == null ? new int[0] : fallbackChannels.clone();
    }

    public static TransportSpec none() {
        return new TransportSpec(Kind.NONE, null, null);
    }

    public static TransportSpec rfcomm(String uuid, int... fallbackChannels) {
        if (uuid == null || uuid.isEmpty()) throw new IllegalArgumentException("uuid");
        return new TransportSpec(Kind.RFCOMM, uuid, fallbackChannels);
    }

    public Kind kind() { return kind; }
    public String uuid() { return uuid; }
    public int[] fallbackChannels() { return fallbackChannels.clone(); }

    @Override
    public String toString() {
        return "TransportSpec{" + kind + ", " + uuid + ", " + Arrays.toString(fallbackChannels) + '}';
    }
}
