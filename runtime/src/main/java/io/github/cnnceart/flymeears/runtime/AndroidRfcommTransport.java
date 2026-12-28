package io.github.cnnceart.flymeears.runtime;

import android.bluetooth.BluetoothSocket;
import io.github.cnnceart.flymeears.core.ByteTransport;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/** A transport that owns exactly one BluetoothSocket and its streams. */
public final class AndroidRfcommTransport implements ByteTransport {
    private final BluetoothSocket socket;
    private final InputStream input;
    private final OutputStream output;
    private final AtomicBoolean open = new AtomicBoolean(true);

    public AndroidRfcommTransport(BluetoothSocket socket) throws IOException {
        this.socket = socket;
        this.input = socket.getInputStream();
        this.output = socket.getOutputStream();
    }

    @Override public InputStream input() { return input; }
    @Override public OutputStream output() { return output; }
    @Override public boolean isOpen() { return open.get(); }

    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) return;
        try { socket.close(); } catch (IOException ignored) { }
    }
}
