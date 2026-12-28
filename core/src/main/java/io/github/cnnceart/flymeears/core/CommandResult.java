package io.github.cnnceart.flymeears.core;

import java.util.Objects;

/** Terminal or progress result of a canonical command, always carrying its target. */
public final class CommandResult {
    private final DeviceId deviceId;
    private final Command.Kind kind;
    private final CommandStatus status;
    private final String message;
    private final long atMillis;

    public CommandResult(DeviceId deviceId, Command.Kind kind, CommandStatus status,
                         String message, long atMillis) {
        this.deviceId = Objects.requireNonNull(deviceId);
        this.kind = Objects.requireNonNull(kind);
        this.status = Objects.requireNonNull(status);
        this.message = message == null ? "" : message;
        this.atMillis = atMillis;
    }

    public DeviceId deviceId() { return deviceId; }
    public Command.Kind kind() { return kind; }
    public CommandStatus status() { return status; }
    public String message() { return message; }
    public long atMillis() { return atMillis; }
    public boolean terminal() {
        return status != CommandStatus.PENDING && status != CommandStatus.ACCEPTED;
    }
}
