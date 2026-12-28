package io.github.cnnceart.flymeears.core;

import java.util.Objects;

/** A single observed value with provenance, time and the session epoch that produced it. */
public final class Observation {
    private final Attribute attribute;
    private final Object value;
    private final Source source;
    private final long observedAtMillis;
    private final long sessionEpoch;

    public Observation(Attribute attribute, Object value, Source source,
                       long observedAtMillis, long sessionEpoch) {
        this.attribute = Objects.requireNonNull(attribute, "attribute");
        this.value = attribute.normalize(value);
        this.source = Objects.requireNonNull(source, "source");
        this.observedAtMillis = observedAtMillis;
        this.sessionEpoch = sessionEpoch;
    }

    public Attribute attribute() { return attribute; }
    public Object value() { return value; }
    public Source source() { return source; }
    public long observedAtMillis() { return observedAtMillis; }
    public long sessionEpoch() { return sessionEpoch; }

    public boolean isFresh(long nowMillis, long ttlMillis) {
        return ttlMillis > 0 && nowMillis >= observedAtMillis
                && nowMillis - observedAtMillis <= ttlMillis;
    }

    @SuppressWarnings("unchecked")
    public <T> T value(Class<T> type) {
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException(attribute + " is not a " + type.getSimpleName());
        }
        return (T) value;
    }
}
