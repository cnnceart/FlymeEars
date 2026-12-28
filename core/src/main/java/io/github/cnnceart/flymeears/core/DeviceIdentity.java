package io.github.cnnceart.flymeears.core;

import java.util.Objects;

/** Identity is keyed by {@link DeviceId}; names are display attributes and may change. */
public final class DeviceIdentity {
    private final DeviceId id;
    private final String bluetoothName;
    private final String localAlias;
    private final String adapterId;

    public DeviceIdentity(DeviceId id, String bluetoothName, String localAlias, String adapterId) {
        this.id = Objects.requireNonNull(id, "id");
        this.bluetoothName = emptyToNull(bluetoothName);
        this.localAlias = emptyToNull(localAlias);
        this.adapterId = emptyToNull(adapterId);
    }

    public DeviceId id() {
        return id;
    }

    public String bluetoothName() {
        return bluetoothName;
    }

    public String localAlias() {
        return localAlias;
    }

    public String adapterId() {
        return adapterId;
    }

    public String displayName() {
        if (localAlias != null) {
            return localAlias;
        }
        if (bluetoothName != null) {
            return bluetoothName;
        }
        return id.address();
    }

    public DeviceIdentity withBluetoothName(String name) {
        return new DeviceIdentity(id, name, localAlias, adapterId);
    }

    public DeviceIdentity withLocalAlias(String alias) {
        return new DeviceIdentity(id, bluetoothName, alias, adapterId);
    }

    public DeviceIdentity withAdapterId(String id) {
        return new DeviceIdentity(this.id, bluetoothName, localAlias, id);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
