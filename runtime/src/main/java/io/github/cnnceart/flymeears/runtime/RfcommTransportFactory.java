package io.github.cnnceart.flymeears.runtime;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import io.github.cnnceart.flymeears.core.ByteTransport;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.TransportSpec;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.UUID;

/** Opens one fresh RFCOMM socket per attempt. It never shares socket state across attempts. */
public final class RfcommTransportFactory implements TransportFactory {
    @Override
    public ByteTransport connect(DeviceId deviceId, TransportSpec spec) throws Exception {
        if (spec.kind() != TransportSpec.Kind.RFCOMM) {
            throw new IOException("not an RFCOMM transport");
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) throw new IOException("Bluetooth unavailable");
        BluetoothDevice device = adapter.getRemoteDevice(deviceId.address());
        IOException last = null;
        if (spec.uuid() != null) {
            BluetoothSocket candidate = null;
            try {
                candidate = device.createRfcommSocketToServiceRecord(UUID.fromString(spec.uuid()));
                candidate.connect();
                return new AndroidRfcommTransport(candidate);
            } catch (IOException error) {
                last = error;
                close(candidate);
            } catch (SecurityException error) {
                throw error;
            } catch (IllegalArgumentException error) {
                last = new IOException("invalid UUID", error);
            }
        }
        for (int channel : spec.fallbackChannels()) {
            BluetoothSocket candidate = null;
            try {
                Method create = device.getClass().getMethod("createRfcommSocket", int.class);
                create.setAccessible(true);
                candidate = (BluetoothSocket) create.invoke(device, channel);
                candidate.connect();
                return new AndroidRfcommTransport(candidate);
            } catch (SecurityException error) {
                throw error;
            } catch (Throwable error) {
                close(candidate);
                last = error instanceof IOException io ? io : new IOException(error);
            }
        }
        throw last != null ? last : new IOException("RFCOMM connection failed");
    }

    private static void close(BluetoothSocket socket) {
        if (socket == null) return;
        try { socket.close(); } catch (IOException ignored) { }
    }
}
