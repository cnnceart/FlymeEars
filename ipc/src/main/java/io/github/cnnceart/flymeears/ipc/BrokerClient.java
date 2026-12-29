package io.github.cnnceart.flymeears.ipc;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client for the module broker provider. ContentResolver.call plus ContentObserver works across
 * package-visibility boundaries and starts the provider process on demand; call methods are
 * guarded by the provider's caller-UID allowlist.
 */
public final class BrokerClient {
    private static final String TAG = "FlymeEars";
    private static final long RETRY_DELAY_MS = 1200L;
    private static final long RETRY_MAX_DELAY_MS = 30_000L;
    private static final long LIVENESS_POLL_MS = 30_000L;

    public interface EventListener {
        void onSnapshot(DeviceSnapshot snapshot);
        void onCommandResult(CommandResult result);
        default void onConnectionChanged(boolean connected) { }
    }

    private final Context context;
    private final ContentResolver resolver;
    private final Uri baseUri;
    private final Uri eventsUri;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "FlymeEars-broker-client");
        thread.setDaemon(true);
        return thread;
    });
    private final CoalescingDrain drains = new CoalescingDrain(io, this::drainEvents);
    private final BrokerEventCursor cursor = new BrokerEventCursor();
    private final Runnable liveness = new Runnable() {
        @Override public void run() {
            if (!registered.get()) return;
            main.postDelayed(this, LIVENESS_POLL_MS);
            if (connected.get() && observerAttached.get()) drains.request();
        }
    };
    private final CopyOnWriteArrayList<EventListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean registered = new AtomicBoolean();
    private final AtomicBoolean observerAttached = new AtomicBoolean();
    private final AtomicBoolean connected = new AtomicBoolean();
    private final AtomicBoolean retryPending = new AtomicBoolean();
    private volatile long retryDelayMs = RETRY_DELAY_MS;
    private volatile EventListener connectionListener;

    private final ContentObserver observer = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) { scheduleDrain(); }
        @Override public void onChange(boolean selfChange, Uri uri) { scheduleDrain(); }
    };

    public BrokerClient(Context context, String brokerPackage, String ignoredServiceClass) {
        this(context, brokerPackage + ".broker");
    }

    public BrokerClient(Context context, String authority) {
        this.context = context.getApplicationContext();
        this.resolver = this.context.getContentResolver();
        this.baseUri = Uri.parse("content://" + authority);
        this.eventsUri = Uri.parse("content://" + authority + "/events");
    }

    public void addListener(EventListener listener) {
        if (listener != null) listeners.addIfAbsent(listener);
    }

    public void removeListener(EventListener listener) {
        listeners.remove(listener);
    }

    public void setConnectionListener(EventListener listener) {
        connectionListener = listener;
    }

    public boolean connect() {
        registered.set(true);
        ensureObserver();
        io.execute(this::refreshInitial);
        main.removeCallbacks(liveness);
        main.postDelayed(liveness, LIVENESS_POLL_MS);
        return true;
    }

    public void disconnect() {
        registered.set(false);
        drains.cancel();
        main.removeCallbacks(liveness);
        if (observerAttached.compareAndSet(true, false)) {
            try { resolver.unregisterContentObserver(observer); } catch (Throwable ignored) { }
        }
        setConnected(false);
    }

    private boolean ensureObserver() {
        if (!registered.get()) return false;
        if (observerAttached.get()) return true;
        try {
            resolver.registerContentObserver(eventsUri, true, observer);
            observerAttached.set(true);
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "broker client: 注册观察者失败", error);
            return false;
        }
    }

    public boolean isConnected() {
        return connected.get();
    }

    private void refreshInitial() {
        try {
            Bundle out = call("listSnapshots", null, null);
            long head = out.getLong("head", 0L);
            ensureObserver();
            cursor.reset(head);
            retryDelayMs = RETRY_DELAY_MS;
            setConnected(true);
            if (!observerAttached.get()) retryLater();
        } catch (Throwable error) {
            Log.w(TAG, "broker client: 连接 provider 失败", error);
            setConnected(false);
            retryLater();
        }
    }

    private void retryLater() {
        if (!registered.get() || !retryPending.compareAndSet(false, true)) return;
        long delay = retryDelayMs;
        retryDelayMs = Math.min(RETRY_MAX_DELAY_MS, delay * 2L);
        main.postDelayed(() -> {
            retryPending.set(false);
            if (registered.get() && (!connected.get() || !observerAttached.get())) {
                io.execute(this::refreshInitial);
            }
        }, delay);
    }

    private void scheduleDrain() {
        if (!registered.get() || !observerAttached.get()) return;
        drains.request();
    }

    private void drainEvents() {
        if (!registered.get()) return;
        try {
            boolean morePending = false;
            for (int rounds = 0; rounds < 16; rounds++) {
                long previousSince = cursor.position();
                Bundle out = call("poll", null, sinceExtras());
                boolean gap = out.getBoolean("gap", false);
                long nextHead = out.getLong("head", cursor.position());
                ArrayList<DeviceSnapshotParcel> snapshots = parcelSnapshots(out);
                ArrayList<CommandResultParcel> results = parcelResults(out);
                setConnected(true);
                for (DeviceSnapshotParcel parcel : snapshots) {
                    if (parcel == null) continue;
                    DeviceSnapshot snapshot = parcel.toSnapshot();
                    main.post(() -> {
                        for (EventListener listener : listeners) listener.onSnapshot(snapshot);
                    });
                }
                for (CommandResultParcel parcel : results) {
                    if (parcel == null) continue;
                    CommandResult result = parcel.toResult();
                    main.post(() -> {
                        for (EventListener listener : listeners) listener.onCommandResult(result);
                    });
                }
                cursor.advance(nextHead, gap);
                morePending = nextHead > previousSince;
                if (!morePending) return;
                // Loop once more to cover events appended while this batch was being processed.
            }
            if (morePending) drains.request();
        } catch (Throwable error) {
            Log.w(TAG, "broker client: 拉取事件失败", error);
            setConnected(false);
            retryLater();
        }
    }

    private Bundle sinceExtras() {
        Bundle extras = new Bundle();
        extras.putLong("since", cursor.position());
        return extras;
    }

    @SuppressWarnings("deprecation")
    private ArrayList<DeviceSnapshotParcel> parcelSnapshots(Bundle bundle) {
        ArrayList<DeviceSnapshotParcel> raw = bundle.getParcelableArrayList("snapshots");
        return raw == null ? new ArrayList<>() : raw;
    }

    @SuppressWarnings("deprecation")
    private ArrayList<CommandResultParcel> parcelResults(Bundle bundle) {
        ArrayList<CommandResultParcel> raw = bundle.getParcelableArrayList("results");
        return raw == null ? new ArrayList<>() : raw;
    }

    private Bundle call(String method, String arg, Bundle extras) {
        Bundle out = resolver.call(baseUri, method, arg, extras);
        if (out == null) throw new IllegalStateException("provider returned null for " + method);
        // Host processes run injected module code in a non-default ClassLoader; tell Bundle
        // which loader owns our Parcelables before any lazy value is unwrapped.
        out.setClassLoader(BrokerClient.class.getClassLoader());
        return out;
    }

    private void setConnected(boolean now) {
        if (connected.getAndSet(now) == now) return;
        EventListener listener = connectionListener;
        if (listener != null) main.post(() -> listener.onConnectionChanged(now));
    }

    @SuppressWarnings("deprecation")
    public List<DeviceSnapshot> listSnapshots() {
        try {
            Bundle out = call("listSnapshots", null, null);
            ArrayList<DeviceSnapshotParcel> raw = out.getParcelableArrayList("snapshots");
            if (raw == null) return Collections.emptyList();
            List<DeviceSnapshot> result = new ArrayList<>(raw.size());
            for (DeviceSnapshotParcel parcel : raw) {
                if (parcel != null) result.add(parcel.toSnapshot());
            }
            return result;
        } catch (Throwable error) {
            Log.w(TAG, "broker client: listSnapshots 失败", error);
            setConnected(false);
            retryLater();
            return Collections.emptyList();
        }
    }

    @SuppressWarnings("deprecation")
    public DeviceSnapshot getSnapshot(DeviceId id) {
        try {
            Bundle out = call("getSnapshot", id.address(), null);
            DeviceSnapshotParcel parcel = out.getParcelable("snapshot");
            return parcel == null ? null : parcel.toSnapshot();
        } catch (Throwable error) {
            return null;
        }
    }

    public boolean submit(DeviceId id, Command command) {
        try {
            Bundle extras = new Bundle();
            extras.putParcelable("request", CommandRequestParcel.from(id.address(), command));
            call("submit", null, extras);
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "broker client: submit 失败", error);
            return false;
        }
    }

    public Set<Capability> getOptIn(DeviceId id) {
        try {
            Bundle out = call("getOptIn", id.address(), null);
            return parseCapabilities(out.getStringArrayList("optIn"));
        } catch (Throwable error) {
            Log.w(TAG, "broker client: getOptIn 失败", error);
            return Collections.emptySet();
        }
    }

    public Set<Capability> setOptIn(DeviceId id, Set<Capability> optIn) {
        try {
            Bundle extras = new Bundle();
            ArrayList<String> names = new ArrayList<>();
            if (optIn != null) {
                for (Capability capability : optIn) {
                    if (capability != null) names.add(capability.name());
                }
            }
            extras.putStringArrayList("optIn", names);
            Bundle out = call("setOptIn", id.address(), extras);
            return parseCapabilities(out.getStringArrayList("optIn"));
        } catch (Throwable error) {
            Log.w(TAG, "broker client: setOptIn 失败", error);
            return Collections.emptySet();
        }
    }

    /** Asks the broker to re-read system facts; never invoked implicitly by read methods. */
    public boolean refreshFacts() {
        try {
            call("refresh", null, null);
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "broker client: refresh 失败", error);
            return false;
        }
    }

    /** Milliseconds since each allowlisted host last called the broker, or -1 when never seen. */
    public Map<String, Long> getHostSeenAges() {
        Map<String, Long> result = new LinkedHashMap<>();
        try {
            Bundle out = call("getHostStatus", null, null);
            for (String host : BrokerContract.ALLOWED_HOST_PACKAGES) {
                result.put(host, out.getLong(host, -1L));
            }
        } catch (Throwable error) {
            Log.w(TAG, "broker client: getHostStatus 失败", error);
        }
        return result;
    }

    /** Pending Bluetooth profile actions for a system process that may touch profiles. */
    public List<String[]> pollAudioActions() {
        try {
            Bundle out = call("pollAudioActions", null, null);
            String[] tokens = out.getStringArray("tokens");
            String[] addresses = out.getStringArray("addresses");
            String[] actions = out.getStringArray("actions");
            if (tokens == null || addresses == null || actions == null) {
                return Collections.emptyList();
            }
            int count = Math.min(tokens.length, Math.min(addresses.length, actions.length));
            List<String[]> list = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                list.add(new String[]{tokens[index], addresses[index], actions[index]});
            }
            return list;
        } catch (Throwable error) {
            Log.w(TAG, "broker client: pollAudioActions 失败", error);
            return Collections.emptyList();
        }
    }

    public void reportAudioAction(String token, boolean ok) {
        try {
            Bundle extras = new Bundle();
            extras.putString("token", token);
            extras.putBoolean("ok", ok);
            call("reportAudioAction", null, extras);
        } catch (Throwable error) {
            Log.w(TAG, "broker client: reportAudioAction 失败", error);
        }
    }

    private static Set<Capability> parseCapabilities(ArrayList<String> names) {
        if (names == null || names.isEmpty()) return Collections.emptySet();
        EnumSet<Capability> set = EnumSet.noneOf(Capability.class);
        for (String name : names) {
            try {
                set.add(Capability.valueOf(name));
            } catch (Throwable ignored) { }
        }
        return set.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(set);
    }
}
