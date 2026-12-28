package io.github.cnnceart.flymeears.core;

import java.util.Objects;

/** An observation produced by an adapter within a specific session epoch. */
public final class ObservationEvent {
    private final DeviceId deviceId;
    private final long sessionEpoch;
    private final Attribute attribute;
    private final Object value;
    private final Source source;
    private final long observedAtMillis;

    public ObservationEvent(DeviceId deviceId, long sessionEpoch, Attribute attribute,
                            Object value, Source source, long observedAtMillis) {
        this.deviceId = Objects.requireNonNull(deviceId, "deviceId");
        this.sessionEpoch = sessionEpoch;
        this.attribute = Objects.requireNonNull(attribute, "attribute");
        this.value = attribute.normalize(value);
        this.source = Objects.requireNonNull(source, "source");
        this.observedAtMillis = observedAtMillis;
    }

    public DeviceId deviceId() { return deviceId; }
    public long sessionEpoch() { return sessionEpoch; }
    public Attribute attribute() { return attribute; }
    public Object value() { return value; }
    public Source source() { return source; }
    public long observedAtMillis() { return observedAtMillis; }
}
