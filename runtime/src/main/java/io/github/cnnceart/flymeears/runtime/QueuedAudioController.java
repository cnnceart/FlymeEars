package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.DeviceId;

/**
 * Dispatches connect/disconnect to a system process through {@link AudioActionQueue} and waits
 * for that process to report whether the profile call was accepted. It never touches Bluetooth
 * profile proxies in the module process.
 */
public final class QueuedAudioController implements AudioController {
    private final AudioActionQueue queue;
    private final long timeoutMillis;

    public QueuedAudioController(AudioActionQueue queue, long timeoutMillis) {
        this.queue = queue;
        this.timeoutMillis = timeoutMillis;
    }

    @Override public boolean connect(DeviceId deviceId) {
        return request(deviceId, AudioActionQueue.CONNECT);
    }

    @Override public boolean disconnect(DeviceId deviceId) {
        return request(deviceId, AudioActionQueue.DISCONNECT);
    }

    private boolean request(DeviceId deviceId, String action) {
        if (deviceId == null || queue == null) return false;
        AudioActionQueue.Action queued = queue.enqueue(deviceId, action);
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMillis);
        while (System.currentTimeMillis() < deadline) {
            Boolean ok = queue.takeResult(queued.token());
            if (ok != null) return ok;
            try {
                Thread.sleep(40L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}