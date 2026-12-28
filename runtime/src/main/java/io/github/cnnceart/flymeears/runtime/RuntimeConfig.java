package io.github.cnnceart.flymeears.runtime;

public final class RuntimeConfig {
    public final long commandTimeoutMillis;
    public final long observationTtlMillis;
    public final long reconnectBaseMillis;
    public final long reconnectMaxMillis;

    public RuntimeConfig(long commandTimeoutMillis, long observationTtlMillis,
                         long reconnectBaseMillis, long reconnectMaxMillis) {
        if (commandTimeoutMillis <= 0 || observationTtlMillis <= 0
                || reconnectBaseMillis <= 0 || reconnectMaxMillis < reconnectBaseMillis) {
            throw new IllegalArgumentException("invalid runtime timings");
        }
        this.commandTimeoutMillis = commandTimeoutMillis;
        this.observationTtlMillis = observationTtlMillis;
        this.reconnectBaseMillis = reconnectBaseMillis;
        this.reconnectMaxMillis = reconnectMaxMillis;
    }

    public static RuntimeConfig defaults() {
        return new RuntimeConfig(6_000L, 15 * 60_000L, 2_000L, 30_000L);
    }
}
