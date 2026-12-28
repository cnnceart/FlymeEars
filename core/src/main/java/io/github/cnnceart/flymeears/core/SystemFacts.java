package io.github.cnnceart.flymeears.core;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Facts observed from the Android Bluetooth stack, independent of any vendor protocol. */
public final class SystemFacts {
    private final DeviceId deviceId;
    private final boolean bonded;
    private final boolean audioConnected;
    private final boolean connecting;
    private final String name;
    private final Set<String> serviceUuids;

    public SystemFacts(DeviceId deviceId, boolean bonded, boolean audioConnected, boolean connecting,
                       String name, Set<String> serviceUuids) {
        this.deviceId = deviceId;
        this.bonded = bonded;
        this.audioConnected = audioConnected;
        this.connecting = connecting;
        this.name = name;
        this.serviceUuids = serviceUuids == null ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(serviceUuids));
    }

    public static SystemFacts disconnected(DeviceId id, boolean bonded, String name) {
        return new SystemFacts(id, bonded, false, false, name, Collections.emptySet());
    }

    public DeviceId deviceId() {
        return deviceId;
    }

    public boolean bonded() {
        return bonded;
    }

    public boolean audioConnected() {
        return audioConnected;
    }

    public boolean connecting() {
        return connecting;
    }

    public String name() {
        return name;
    }

    public Set<String> serviceUuids() {
        return serviceUuids;
    }
}
