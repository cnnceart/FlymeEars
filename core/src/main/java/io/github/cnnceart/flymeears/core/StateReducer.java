package io.github.cnnceart.flymeears.core;

import java.util.EnumSet;
import java.util.Set;

/** Pure reducer that applies observation ordering and epoch rules. */
public final class StateReducer {
    private static final Set<Attribute> PER_SESSION = EnumSet.of(
            Attribute.CONNECTION,
            Attribute.PROTOCOL_READY,
            Attribute.BATTERY,
            Attribute.WEAR,
            Attribute.NOISE_MODE,
            Attribute.NOISE_LEVEL,
            Attribute.CODEC,
            Attribute.HI_RES,
            Attribute.LOW_LATENCY,
            Attribute.DUAL_CONNECTION,
            Attribute.EQ_PRESET,
            Attribute.CUSTOM_EQ,
            Attribute.DUAL_DEVICES);

    private StateReducer() {
    }

    /** Starts a new connection epoch and drops values that cannot survive a reconnect. */
    public static DeviceSnapshot beginEpoch(DeviceSnapshot current, long epoch) {
        if (epoch <= current.sessionEpoch()) {
            return current;
        }
        DeviceSnapshot.Builder builder = current.toBuilder()
                .sessionEpoch(epoch)
                .revision(current.revision() + 1);
        for (Attribute attribute : PER_SESSION) {
            builder.remove(attribute);
        }
        return builder.build();
    }

    public static DeviceSnapshot accept(DeviceSnapshot current, ObservationEvent event) {
        if (!current.id().equals(event.deviceId())) {
            return current;
        }
        if (event.sessionEpoch() != current.sessionEpoch()) {
            // A new epoch must be opened by the supervisor first. This rejects stale or
            // premature adapter events instead of silently adopting them.
            return current;
        }
        Observation existing = current.observation(event.attribute());
        if (existing != null && existing.sessionEpoch() == event.sessionEpoch()) {
            if (event.observedAtMillis() < existing.observedAtMillis()) {
                return current;
            }
            if (event.observedAtMillis() == existing.observedAtMillis()
                    && existing.source() == Source.CONFIRMED
                    && event.source() != Source.CONFIRMED) {
                return current;
            }
        }
        Observation next = new Observation(event.attribute(), event.value(), event.source(),
                event.observedAtMillis(), event.sessionEpoch());
        return current.toBuilder()
                .observation(next)
                .revision(current.revision() + 1)
                .build();
    }

    /** Removes values that are no longer fresh; absent means unknown, never an old value. */
    public static DeviceSnapshot pruneExpired(DeviceSnapshot current, long nowMillis, long ttlMillis) {
        DeviceSnapshot.Builder builder = null;
        for (Observation observation : current.observations().values()) {
            if (!observation.isFresh(nowMillis, ttlMillis)) {
                if (builder == null) {
                    builder = current.toBuilder();
                }
                builder.remove(observation.attribute());
            }
        }
        if (builder == null) {
            return current;
        }
        return builder.revision(current.revision() + 1).build();
    }
}
