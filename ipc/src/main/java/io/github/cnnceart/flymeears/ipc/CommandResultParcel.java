package io.github.cnnceart.flymeears.ipc;

import android.os.Parcel;
import android.os.Parcelable;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.DeviceId;

/** Typed wire result of a canonical command. */
public final class CommandResultParcel implements Parcelable {
    private final String deviceId;
    private final int kind;
    private final int status;
    private final String message;
    private final long atMillis;

    private CommandResultParcel(Parcel in) {
        deviceId = in.readString();
        kind = in.readInt();
        status = in.readInt();
        message = in.readString();
        atMillis = in.readLong();
    }

    public CommandResultParcel(CommandResult result) {
        deviceId = result.deviceId().address();
        kind = result.kind().ordinal();
        status = result.status().ordinal();
        message = result.message();
        atMillis = result.atMillis();
    }

    public CommandResult toResult() {
        return new CommandResult(DeviceId.bluetooth(deviceId), Command.Kind.values()[kind],
                CommandStatus.values()[status], message, atMillis);
    }

    @Override public int describeContents() { return 0; }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeString(deviceId);
        out.writeInt(kind);
        out.writeInt(status);
        out.writeString(message);
        out.writeLong(atMillis);
    }

    public static final Creator<CommandResultParcel> CREATOR = new Creator<CommandResultParcel>() {
        @Override public CommandResultParcel createFromParcel(Parcel in) {
            return new CommandResultParcel(in);
        }
        @Override public CommandResultParcel[] newArray(int size) {
            return new CommandResultParcel[size];
        }
    };
}
