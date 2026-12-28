package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.DeviceId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Test/default store. The Android service supplies a persistent implementation. */
public final class InMemoryStateStore implements StateStore {
    private final Map<DeviceId, DeviceSettings> settings = new ConcurrentHashMap<>();

    @Override
    public DeviceSettings loadSettings(DeviceId deviceId) {
        return settings.getOrDefault(deviceId, DeviceSettings.empty());
    }

    @Override
    public void saveSettings(DeviceId deviceId, DeviceSettings value) {
        settings.put(deviceId, value == null ? DeviceSettings.empty() : value);
    }
}
