package io.github.cnnceart.flymeears.runtime;

import io.github.cnnceart.flymeears.core.DeviceId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hand-off from the broker process to a system process that is allowed to touch Bluetooth
 * profiles. The module process never calls profile proxies itself: hidden profile APIs are
 * blocked there and the attempt leaves the audio link untouched while the UI claims otherwise.
 */
public final class AudioActionQueue {
    public static final String CONNECT = "connect";
    public static final String DISCONNECT = "disconnect";

    public static final class Action {
        private final String token;
        private final String address;
        private final String action;

        Action(String token, String address, String action) {
            this.token = token;
            this.address = address;
            this.action = action;
        }

        public String token() { return token; }
        public String address() { return address; }
        public String action() { return action; }
    }

    private final AtomicLong tokens = new AtomicLong();
    private final ConcurrentLinkedQueue<Action> pending = new ConcurrentLinkedQueue<>();
    private final Map<String, Boolean> results = new ConcurrentHashMap<>();
    private volatile Runnable onEnqueue;

    /** Lets the owner wake the executing process instead of making it poll continuously. */
    public void setOnEnqueue(Runnable onEnqueue) {
        this.onEnqueue = onEnqueue;
    }

    public Action enqueue(DeviceId id, String action) {
        Action queued = new Action("audio-" + tokens.incrementAndGet(),
                id == null ? null : id.address(), action);
        pending.add(queued);
        Runnable notify = onEnqueue;
        if (notify != null) {
            try {
                notify.run();
            } catch (Throwable ignored) { }
        }
        return queued;
    }

    public List<Action> drain() {
        List<Action> out = new ArrayList<>();
        Action action;
        while ((action = pending.poll()) != null) out.add(action);
        return out;
    }

    public void report(String token, boolean ok) {
        if (token != null) results.put(token, ok);
    }

    public Boolean takeResult(String token) {
        return token == null ? null : results.remove(token);
    }
}