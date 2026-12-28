package io.github.cnnceart.flymeears.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Per-device command window. One pending transaction per key; newer targets replace older ones. */
public final class CommandCoordinator {
    public static final class Submission {
        public enum Disposition { NEW, REPLACED, DUPLICATE }
        private final Disposition disposition;
        private final Pending pending;
        private Submission(Disposition disposition, Pending pending) {
            this.disposition = disposition;
            this.pending = pending;
        }
        public Disposition disposition() { return disposition; }
        public Pending pending() { return pending; }
    }

    public static final class Pending {
        private final DeviceId deviceId;
        private final long token;
        private final Command command;
        private final long submittedAtMillis;
        private final long expiresAtMillis;
        private final boolean accepted;

        private Pending(DeviceId deviceId, long token, Command command,
                        long submittedAtMillis, long expiresAtMillis, boolean accepted) {
            this.deviceId = deviceId;
            this.token = token;
            this.command = command;
            this.submittedAtMillis = submittedAtMillis;
            this.expiresAtMillis = expiresAtMillis;
            this.accepted = accepted;
        }

        public DeviceId deviceId() { return deviceId; }
        public long token() { return token; }
        public Command command() { return command; }
        public String key() { return command.key(); }
        public long submittedAtMillis() { return submittedAtMillis; }
        public long expiresAtMillis() { return expiresAtMillis; }
        public boolean accepted() { return accepted; }
    }

    private final Map<DeviceId, EnumMap<Command.Kind, Pending>> pending = new HashMap<>();
    private long nextToken = 1;

    public Submission submit(DeviceId deviceId, Command command, long nowMillis, long timeoutMillis) {
        Objects.requireNonNull(deviceId, "deviceId");
        Objects.requireNonNull(command, "command");
        if (timeoutMillis <= 0) throw new IllegalArgumentException("timeout must be positive");
        EnumMap<Command.Kind, Pending> perDevice = pending.computeIfAbsent(deviceId,
                ignored -> new EnumMap<>(Command.Kind.class));
        // Commands with different kinds may share a coalescing key (both EQ commands use "EQ").
        Pending existing = findByKey(perDevice, command.key());
        if (existing != null && existing.command.equals(command)) {
            return new Submission(Submission.Disposition.DUPLICATE, existing);
        }
        if (existing != null) {
            perDevice.remove(existing.command.kind());
        }
        long token = nextToken++;
        Pending next = new Pending(deviceId, token, command, nowMillis, nowMillis + timeoutMillis, false);
        perDevice.put(command.kind(), next);
        return new Submission(existing == null ? Submission.Disposition.NEW
                : Submission.Disposition.REPLACED, next);
    }

    private static Pending findByKey(EnumMap<Command.Kind, Pending> perDevice, String key) {
        for (Pending item : perDevice.values()) {
            if (item.key().equals(key)) return item;
        }
        return null;
    }

    public Pending current(DeviceId deviceId, String key) {
        EnumMap<Command.Kind, Pending> perDevice = pending.get(deviceId);
        return perDevice == null ? null : findByKey(perDevice, key);
    }

    public List<Pending> pending(DeviceId deviceId) {
        EnumMap<Command.Kind, Pending> perDevice = pending.get(deviceId);
        if (perDevice == null) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(perDevice.values()));
    }

    /** Records a protocol ACK. Confirmation still requires a matching readback. */
    public Pending accepted(DeviceId deviceId, long token) {
        EnumMap<Command.Kind, Pending> perDevice = pending.get(deviceId);
        if (perDevice == null) return null;
        for (Map.Entry<Command.Kind, Pending> entry : perDevice.entrySet()) {
            Pending item = entry.getValue();
            if (item.token() == token && !item.accepted()) {
                Pending next = new Pending(item.deviceId(), item.token(), item.command(),
                        item.submittedAtMillis(), item.expiresAtMillis(), true);
                entry.setValue(next);
                return next;
            }
        }
        return null;
    }

    public CommandResult complete(DeviceId deviceId, long token, CommandStatus status,
                                  String message, long nowMillis) {
        if (status != CommandStatus.CONFIRMED && status != CommandStatus.REJECTED
                && status != CommandStatus.TIMEOUT && status != CommandStatus.FAILED
                && status != CommandStatus.UNAVAILABLE && status != CommandStatus.CANCELLED
                && status != CommandStatus.INVALID) {
            throw new IllegalArgumentException("not a terminal status: " + status);
        }
        EnumMap<Command.Kind, Pending> perDevice = pending.get(deviceId);
        if (perDevice == null) return null;
        for (Command.Kind kind : new ArrayList<>(perDevice.keySet())) {
            Pending item = perDevice.get(kind);
            if (item != null && item.token() == token) {
                perDevice.remove(kind);
                if (perDevice.isEmpty()) pending.remove(deviceId);
                return new CommandResult(deviceId, item.command().kind(), status, message, nowMillis);
            }
        }
        return null;
    }

    public CommandResult confirmed(DeviceId deviceId, long token, long nowMillis) {
        return complete(deviceId, token, CommandStatus.CONFIRMED, "readback confirmed", nowMillis);
    }

    public CommandResult rejected(DeviceId deviceId, long token, String reason, long nowMillis) {
        return complete(deviceId, token, CommandStatus.REJECTED, reason, nowMillis);
    }

    public CommandResult failed(DeviceId deviceId, long token, String reason, long nowMillis) {
        return complete(deviceId, token, CommandStatus.FAILED, reason, nowMillis);
    }

    public List<CommandResult> expire(long nowMillis) {
        List<CommandResult> results = new ArrayList<>();
        for (DeviceId deviceId : new ArrayList<>(pending.keySet())) {
            EnumMap<Command.Kind, Pending> perDevice = pending.get(deviceId);
            Iterator<Map.Entry<Command.Kind, Pending>> iterator = perDevice.entrySet().iterator();
            while (iterator.hasNext()) {
                Pending item = iterator.next().getValue();
                if (item.expiresAtMillis() <= nowMillis) {
                    iterator.remove();
                    results.add(new CommandResult(deviceId, item.command().kind(),
                            CommandStatus.TIMEOUT, "no confirmed readback", nowMillis));
                }
            }
            if (perDevice.isEmpty()) pending.remove(deviceId);
        }
        results.sort(Comparator.comparingLong(CommandResult::atMillis));
        return results;
    }

    public List<CommandResult> cancelDevice(DeviceId deviceId, String reason, long nowMillis) {
        EnumMap<Command.Kind, Pending> perDevice = pending.remove(deviceId);
        if (perDevice == null) return Collections.emptyList();
        List<CommandResult> results = new ArrayList<>();
        for (Pending item : perDevice.values()) {
            results.add(new CommandResult(deviceId, item.command().kind(),
                    CommandStatus.CANCELLED, reason, nowMillis));
        }
        return results;
    }
}
