package io.github.cnnceart.flymeears.core;

import java.util.Locale;

/** Stable transport identity of an earphone. Current transports are classic Bluetooth MACs. */
public final class DeviceId {
    private final String address;

    private DeviceId(String address) {
        this.address = address;
    }

    public static DeviceId bluetooth(String address) {
        if (address == null) {
            throw new IllegalArgumentException("address is null");
        }
        String normalized = address.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[0-9A-F]{2}(:[0-9A-F]{2}){5}")) {
            throw new IllegalArgumentException("not a Bluetooth MAC address: " + address);
        }
        return new DeviceId(normalized);
    }

    public String address() {
        return address;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DeviceId && address.equals(((DeviceId) other).address);
    }

    @Override
    public int hashCode() {
        return address.hashCode();
    }

    @Override
    public String toString() {
        return address;
    }
}
