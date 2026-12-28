package io.github.cnnceart.flymeears.runtime;
import io.github.cnnceart.flymeears.core.Clock;
public final class AndroidClock implements Clock {
    @Override public long nowMillis() { return System.currentTimeMillis(); }
}
