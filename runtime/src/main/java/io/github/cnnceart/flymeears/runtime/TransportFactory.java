package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.TransportSpec;

/** Opens a blocking, connection-scoped transport on a runtime worker thread. */
public interface TransportFactory {
    ByteTransport connect(DeviceId deviceId, TransportSpec spec) throws Exception;
}
