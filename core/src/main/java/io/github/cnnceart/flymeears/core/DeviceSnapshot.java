package io.github.cnnceart.flymeears.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** Immutable per-device canonical state. */
public final class DeviceSnapshot {
    private final DeviceIdentity identity;
    private final CapabilitySet capabilities;
    private final long sessionEpoch;
    private final long revision;
    private final Map<Attribute, Observation> observations;

    private DeviceSnapshot(Builder builder) {
        identity = Objects.requireNonNull(builder.identity, "identity");
        capabilities = Objects.requireNonNull(builder.capabilities, "capabilities");
        sessionEpoch = builder.sessionEpoch;
        revision = builder.revision;
        EnumMap<Attribute, Observation> copy = new EnumMap<>(Attribute.class);
        copy.putAll(builder.observations);
        observations = Collections.unmodifiableMap(copy);
    }

    public static DeviceSnapshot empty(DeviceIdentity identity, CapabilitySet capabilities) {
        return new Builder(identity, capabilities).build();
    }

    public DeviceIdentity identity() { return identity; }
    public DeviceId id() { return identity.id(); }
    public CapabilitySet capabilities() { return capabilities; }
    public long sessionEpoch() { return sessionEpoch; }
    public long revision() { return revision; }
    public Map<Attribute, Observation> observations() { return observations; }

    public Observation observation(Attribute attribute) {
        return observations.get(attribute);
    }

    public <T> T value(Attribute attribute, Class<T> type) {
        Observation observation = observations.get(attribute);
        return observation == null ? null : observation.value(type);
    }

    public boolean hasFresh(Attribute attribute, long nowMillis, long ttlMillis) {
        Observation observation = observations.get(attribute);
        return observation != null && observation.isFresh(nowMillis, ttlMillis);
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private DeviceIdentity identity;
        private CapabilitySet capabilities;
        private long sessionEpoch;
        private long revision;
        private final EnumMap<Attribute, Observation> observations = new EnumMap<>(Attribute.class);

        private Builder(DeviceIdentity identity, CapabilitySet capabilities) {
            this.identity = identity;
            this.capabilities = capabilities;
        }

        private Builder(DeviceSnapshot source) {
            identity = source.identity;
            capabilities = source.capabilities;
            sessionEpoch = source.sessionEpoch;
            revision = source.revision;
            observations.putAll(source.observations);
        }

        public Builder identity(DeviceIdentity value) {
            identity = value;
            return this;
        }

        public Builder capabilities(CapabilitySet value) {
            capabilities = value;
            return this;
        }

        public Builder sessionEpoch(long value) {
            sessionEpoch = value;
            return this;
        }

        public Builder revision(long value) {
            revision = value;
            return this;
        }

        public Builder observation(Observation value) {
            if (value != null) {
                observations.put(value.attribute(), value);
            }
            return this;
        }

        public Builder remove(Attribute attribute) {
            observations.remove(attribute);
            return this;
        }

        public DeviceSnapshot build() {
            return new DeviceSnapshot(this);
        }
    }
}
