package io.github.cnnceart.flymeears.broker;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import io.github.cnnceart.flymeears.BuildConfig;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.ipc.BrokerContract;
import io.github.cnnceart.flymeears.ipc.CommandResultParcel;
import io.github.cnnceart.flymeears.ipc.DeviceSnapshotParcel;
import io.github.cnnceart.flymeears.oppo.OppoEncoAdapter;
import io.github.cnnceart.flymeears.runtime.AudioActionQueue;
import io.github.cnnceart.flymeears.runtime.QueuedAudioController;
import io.github.cnnceart.flymeears.runtime.AndroidClock;
import io.github.cnnceart.flymeears.runtime.AndroidFactSource;
import io.github.cnnceart.flymeears.runtime.AndroidStateStore;
import io.github.cnnceart.flymeears.runtime.Broker;
import io.github.cnnceart.flymeears.runtime.BrokerListener;
import io.github.cnnceart.flymeears.runtime.GenericAudioAdapter;
import io.github.cnnceart.flymeears.runtime.RfcommTransportFactory;
import io.github.cnnceart.flymeears.runtime.RuntimeConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Process singleton: one broker, one fact source, one ordered event log for provider clients. */
final class BrokerProcess {
    private static final int MAX_EVENTS = 1024;
    private static final Uri EVENTS_URI = BrokerContract.eventsUri(BuildConfig.APPLICATION_ID);
    private static final Uri AUDIO_ACTIONS_URI =
            BrokerContract.audioActionsUri(BuildConfig.APPLICATION_ID);
    private static BrokerProcess instance;

    private final Context context;
    private final Broker broker;
    private final AudioActionQueue audioActions = new AudioActionQueue();
    private final AndroidFactSource facts;
    private final Object logLock = new Object();
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private long head;
    private long oldest = 1;

    private final BrokerListener fanout = new BrokerListener() {
        @Override public void onSnapshot(DeviceSnapshot snapshot) {
            append(0, DeviceSnapshotParcel.from(snapshot), null);
        }

        @Override public void onCommandResult(CommandResult result) {
            append(1, null, new CommandResultParcel(result));
        }
    };

    private BrokerProcess(Context context) {
        this.context = context.getApplicationContext();
        this.broker = new Broker(Arrays.asList(new OppoEncoAdapter(), new GenericAudioAdapter()),
                new AndroidClock(), RuntimeConfig.defaults(), new RfcommTransportFactory(),
                new QueuedAudioController(audioActions, 4_000L), new AndroidStateStore(this.context));
        this.broker.addListener(fanout);
        this.audioActions.setOnEnqueue(() -> {
            try { context.getContentResolver().notifyChange(AUDIO_ACTIONS_URI, null); }
            catch (Throwable ignored) { }
        });
        this.facts = new AndroidFactSource(this.context, broker);
        this.facts.start();
        BrokerVisibility.grantToHosts(this.context);
        // A provider process can be recreated by a host call after death. Wake all surviving
        // observers so every host resynchronises (BrokerClient snaps its cursor on a log gap).
        new Handler(Looper.getMainLooper()).post(() -> {
            try { this.context.getContentResolver().notifyChange(EVENTS_URI, null); }
            catch (Throwable ignored) { }
        });
    }

    static synchronized BrokerProcess get(Context context) {
        if (instance == null) instance = new BrokerProcess(context);
        return instance;
    }

    Broker broker() {
        return broker;
    }

    AudioActionQueue audioActions() {
        return audioActions;
    }

    void refreshFacts() {
        try { facts.refreshNow(); } catch (Throwable ignored) { }
    }

    long head() {
        synchronized (logLock) { return head; }
    }

    private void append(int kind, DeviceSnapshotParcel snapshot, CommandResultParcel result) {
        synchronized (logLock) {
            head++;
            events.addLast(new Event(head, kind, snapshot, result));
            while (events.size() > MAX_EVENTS) {
                Event dropped = events.removeFirst();
                oldest = dropped.seq + 1;
            }
        }
        try { context.getContentResolver().notifyChange(EVENTS_URI, null); } catch (Throwable ignored) { }
    }

    Batch poll(long since) {
        synchronized (logLock) {
            Batch batch = new Batch();
            long currentHead = head;
            if (since < oldest - 1 || since > currentHead) {
                batch.gap = true;
                batch.head = currentHead;
                for (DeviceSnapshot snapshot : broker.snapshots()) {
                    batch.snapshots.add(DeviceSnapshotParcel.from(snapshot));
                }
                return batch;
            }
            for (Event event : events) {
                if (event.seq <= since) continue;
                if (event.kind == 0) batch.snapshots.add(event.snapshot);
                else batch.results.add(event.result);
            }
            batch.head = currentHead;
            return batch;
        }
    }

    List<DeviceSnapshotParcel> listSnapshots() {
        List<DeviceSnapshotParcel> out = new ArrayList<>();
        for (DeviceSnapshot snapshot : broker.snapshots()) {
            out.add(DeviceSnapshotParcel.from(snapshot));
        }
        return Collections.unmodifiableList(out);
    }

    static final class Batch {
        long head;
        boolean gap;
        final ArrayList<DeviceSnapshotParcel> snapshots = new ArrayList<>();
        final ArrayList<CommandResultParcel> results = new ArrayList<>();
    }

    private static final class Event {
        final long seq;
        final int kind;
        final DeviceSnapshotParcel snapshot;
        final CommandResultParcel result;

        Event(long seq, int kind, DeviceSnapshotParcel snapshot, CommandResultParcel result) {
            this.seq = seq;
            this.kind = kind;
            this.snapshot = snapshot;
            this.result = result;
        }
    }
}
