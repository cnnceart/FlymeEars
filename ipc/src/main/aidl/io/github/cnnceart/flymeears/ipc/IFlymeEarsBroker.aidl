package io.github.cnnceart.flymeears.ipc;

import io.github.cnnceart.flymeears.ipc.CommandRequestParcel;
import io.github.cnnceart.flymeears.ipc.DeviceSnapshotParcel;
import io.github.cnnceart.flymeears.ipc.IFlymeEarsListener;

interface IFlymeEarsBroker {
    List<DeviceSnapshotParcel> listSnapshots();
    DeviceSnapshotParcel getSnapshot(String deviceId);
    void submit(in CommandRequestParcel request);
    void subscribe(in IFlymeEarsListener listener);
    void unsubscribe(in IFlymeEarsListener listener);
}
