package io.github.cnnceart.flymeears.broker;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.ipc.BrokerContract;
import io.github.cnnceart.flymeears.ipc.CommandRequestParcel;
import io.github.cnnceart.flymeears.ipc.DeviceSnapshotParcel;
import io.github.cnnceart.flymeears.runtime.AudioActionQueue;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Typed cross-process broker API for allowlisted host UIDs that hold broker URI visibility grants. */
public final class BrokerProvider extends ContentProvider {
    private final ConcurrentHashMap<String, Long> lastHostSeen = new ConcurrentHashMap<>();
    @Override public boolean onCreate() { return true; }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        String caller = allowedCallerPackage();
        if (caller != null) lastHostSeen.put(caller, SystemClock.elapsedRealtime());
        BrokerProcess process = BrokerProcess.get(getContext());
        switch (method) {
            case "getHostStatus": {
                Bundle out = new Bundle();
                long now = SystemClock.elapsedRealtime();
                for (String host : BrokerContract.ALLOWED_HOST_PACKAGES) {
                    Long seen = lastHostSeen.get(host);
                    out.putLong(host, seen == null ? -1L : Math.max(0L, now - seen));
                }
                return out;
            }
            case "refresh": {
                process.refreshFacts();
                Bundle out = new Bundle();
                out.putLong("head", process.head());
                return out;
            }
            case "listSnapshots": {
                Bundle out = new Bundle();
                out.putParcelableArrayList("snapshots",
                        new ArrayList<>(process.listSnapshots()));
                out.putLong("head", process.head());
                return out;
            }
            case "poll": {
                long since = extras == null ? 0 : extras.getLong("since", 0);
                BrokerProcess.Batch batch = process.poll(since);
                Bundle out = new Bundle();
                out.putLong("head", batch.head);
                out.putBoolean("gap", batch.gap);
                out.putParcelableArrayList("snapshots", batch.snapshots);
                out.putParcelableArrayList("results", batch.results);
                return out;
            }
            case "getSnapshot": {
                Bundle out = new Bundle();
                try {
                    DeviceSnapshot snapshot = process.broker().snapshot(DeviceId.bluetooth(arg));
                    out.putParcelable("snapshot", snapshot == null ? null
                            : DeviceSnapshotParcel.from(snapshot));
                } catch (IllegalArgumentException ignored) { }
                return out;
            }
            case "submit": {
                if (extras == null) throw new IllegalArgumentException("missing extras");
                extras.setClassLoader(CommandRequestParcel.class.getClassLoader());
                CommandRequestParcel request = extras.getParcelable("request");
                if (request == null) throw new IllegalArgumentException("missing request");
                DeviceId target = request.target();
                Command command = request.toCommand();
                process.broker().submit(target, command);
                return new Bundle();
            }
            case "getOptIn": {
                Bundle out = new Bundle();
                out.putStringArrayList("optIn", capabilityNames(readOptIn(process, arg)));
                return out;
            }
            case "setOptIn": {
                ArrayList<String> names = extras == null
                        ? null : extras.getStringArrayList("optIn");
                Set<Capability> requested = parseCapabilities(names);
                DeviceId target = DeviceId.bluetooth(arg);
                process.broker().setExperimentalOptIn(target, requested);
                Bundle out = new Bundle();
                out.putStringArrayList("optIn",
                        capabilityNames(process.broker().experimentalOptIn(target)));
                return out;
            }
            case "pollAudioActions": {
                List<AudioActionQueue.Action> actions = process.audioActions().drain();
                String[] tokens = new String[actions.size()];
                String[] addresses = new String[actions.size()];
                String[] kinds = new String[actions.size()];
                for (int index = 0; index < actions.size(); index++) {
                    AudioActionQueue.Action action = actions.get(index);
                    tokens[index] = action.token();
                    addresses[index] = action.address();
                    kinds[index] = action.action();
                }
                Bundle out = new Bundle();
                out.putStringArray("tokens", tokens);
                out.putStringArray("addresses", addresses);
                out.putStringArray("actions", kinds);
                return out;
            }
            case "reportAudioAction": {
                if (extras != null) {
                    process.audioActions().report(extras.getString("token"),
                            extras.getBoolean("ok", false));
                }
                return new Bundle();
            }
            default:
                throw new IllegalArgumentException("unknown method " + method);
        }
    }

    private static Set<Capability> readOptIn(BrokerProcess process, String address) {
        try {
            return process.broker().experimentalOptIn(DeviceId.bluetooth(address));
        } catch (RuntimeException error) {
            return Collections.emptySet();
        }
    }

    private static ArrayList<String> capabilityNames(Set<Capability> set) {
        ArrayList<String> names = new ArrayList<>();
        if (set != null) {
            for (Capability capability : Capability.values()) {
                if (set.contains(capability)) names.add(capability.name());
            }
        }
        return names;
    }

    private static Set<Capability> parseCapabilities(ArrayList<String> names) {
        if (names == null || names.isEmpty()) return Collections.emptySet();
        EnumSet<Capability> set = EnumSet.noneOf(Capability.class);
        for (String name : names) {
            try {
                set.add(Capability.valueOf(name));
            } catch (RuntimeException ignored) { }
        }
        return set;
    }

    /** Returns the allowlisted caller package, or null for the module's own UID. */
    private String allowedCallerPackage() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) return null;
        String[] packages;
        try {
            Context context = getContext();
            packages = context == null ? null : context.getPackageManager().getPackagesForUid(uid);
        } catch (Throwable error) {
            throw new SecurityException("cannot resolve caller", error);
        }
        if (packages != null) {
            for (String pkg : packages) {
                if (BrokerContract.isAllowedHost(pkg)) return pkg;
            }
        }
        throw new SecurityException("caller uid " + uid + " is not an allowlisted host");
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) { return 0; }
}
