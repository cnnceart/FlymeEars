package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;

/** May be called from device worker threads; clients must marshal to their own dispatcher. */
public interface BrokerListener {
    void onSnapshot(DeviceSnapshot snapshot);
    void onCommandResult(CommandResult result);
}
