package io.github.cnnceart.flymeears.ipc;

import io.github.cnnceart.flymeears.ipc.CommandResultParcel;
import io.github.cnnceart.flymeears.ipc.DeviceSnapshotParcel;

interface IFlymeEarsListener {
    void onSnapshot(in DeviceSnapshotParcel snapshot);
    void onCommandResult(in CommandResultParcel result);
}
