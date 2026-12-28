package io.github.cnnceart.flymeears.core;

/** Time source for observations and command deadlines; injectable for deterministic tests. */
public interface Clock {
    long nowMillis();
}
