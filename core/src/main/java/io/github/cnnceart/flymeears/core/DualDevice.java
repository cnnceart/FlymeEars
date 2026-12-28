package io.github.cnnceart.flymeears.core;

import java.util.Objects;

/** A peer device known to the earphone's multipoint table. */
public final class DualDevice {
    private final String address;
    private final String name;
    private final boolean current;

    public DualDevice(String address, String name, boolean current) {
        this.address = Objects.requireNonNull(address, "address");
        this.name = name == null ? "" : name;
        this.current = current;
    }

    public String address() { return address; }
    public String name() { return name; }
    public boolean current() { return current; }
}
