package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.DeviceId;

/** Bridges user connect/disconnect actions to the platform audio profile. */
public interface AudioController {
    boolean connect(DeviceId deviceId);
    boolean disconnect(DeviceId deviceId);
}
