package io.github.cnnceart.flymeears.ipc;

import android.os.Parcel;
import android.os.Parcelable;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;

/** Typed wire command. Raw frames and protocol feature ids are deliberately not representable. */
public final class CommandRequestParcel implements Parcelable {
    private final String deviceId;
    private final int kind;
    private final int intValue;
    private final boolean boolValue;
    private final int[] arrayValue;
    private final String textValue;

    public CommandRequestParcel(String deviceId, int kind, int intValue, boolean boolValue,
                                int[] arrayValue, String textValue) {
        this.deviceId = deviceId;
        this.kind = kind;
        this.intValue = intValue;
        this.boolValue = boolValue;
        this.arrayValue = arrayValue == null ? null : arrayValue.clone();
        this.textValue = textValue;
    }

    private CommandRequestParcel(Parcel in) {
        deviceId = in.readString();
        kind = in.readInt();
        intValue = in.readInt();
        boolValue = in.readInt() != 0;
        arrayValue = in.createIntArray();
        textValue = in.readString();
    }

    public static CommandRequestParcel from(String deviceId, Command command) {
        int kind = command.kind().ordinal();
        int intValue = -1;
        boolean boolValue = false;
        int[] array = null;
        String text = null;
        if (command instanceof Command.SetNoiseMode) {
            intValue = ((Command.SetNoiseMode) command).mode().ordinal();
        } else if (command instanceof Command.SetNoiseLevel) {
            intValue = ((Command.SetNoiseLevel) command).level().ordinal();
        } else if (command instanceof Command.SetCodec) {
            intValue = ((Command.SetCodec) command).codec().ordinal();
        } else if (command instanceof Command.SetEqPreset) {
            intValue = ((Command.SetEqPreset) command).preset();
        } else if (command instanceof Command.SetHighResolution) {
            boolValue = ((Command.SetHighResolution) command).enabled();
        } else if (command instanceof Command.SetCustomEq) {
            array = ((Command.SetCustomEq) command).decibels();
        } else if (command instanceof Command.SetLowLatency) {
            boolValue = ((Command.SetLowLatency) command).enabled();
        } else if (command instanceof Command.SetDualConnection) {
            boolValue = ((Command.SetDualConnection) command).enabled();
        } else if (command instanceof Command.FindEarphone) {
            boolValue = ((Command.FindEarphone) command).ring();
        } else if (command instanceof Command.RenameLocal) {
            text = ((Command.RenameLocal) command).alias();
        }
        return new CommandRequestParcel(deviceId, kind, intValue, boolValue, array, text);
    }

    public DeviceId target() {
        return DeviceId.bluetooth(deviceId);
    }

    public Command toCommand() {
        Command.Kind k = Command.Kind.values()[kind];
        switch (k) {
            case CONNECT: return new Command.Connect();
            case DISCONNECT: return new Command.Disconnect();
            case REFRESH: return new Command.Refresh();
            case SET_NOISE_MODE: return new Command.SetNoiseMode(NoiseMode.values()[intValue]);
            case SET_NOISE_LEVEL: return new Command.SetNoiseLevel(NoiseLevel.values()[intValue]);
            case SET_CODEC: return new Command.SetCodec(Codec.values()[intValue]);
            case SET_HIGH_RESOLUTION: return new Command.SetHighResolution(boolValue);
            case SET_EQ_PRESET: return new Command.SetEqPreset(intValue);
            case SET_CUSTOM_EQ: return new Command.SetCustomEq(arrayValue);
            case SET_LOW_LATENCY: return new Command.SetLowLatency(boolValue);
            case SET_DUAL_CONNECTION: return new Command.SetDualConnection(boolValue);
            case FIND_EARPHONE: return new Command.FindEarphone(boolValue);
            case RENAME_LOCAL: return new Command.RenameLocal(textValue);
            default: throw new IllegalArgumentException("unknown command kind " + k);
        }
    }

    @Override public int describeContents() { return 0; }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeString(deviceId);
        out.writeInt(kind);
        out.writeInt(intValue);
        out.writeInt(boolValue ? 1 : 0);
        out.writeIntArray(arrayValue);
        out.writeString(textValue);
    }

    public static final Creator<CommandRequestParcel> CREATOR = new Creator<CommandRequestParcel>() {
        @Override public CommandRequestParcel createFromParcel(Parcel in) {
            return new CommandRequestParcel(in);
        }
        @Override public CommandRequestParcel[] newArray(int size) {
            return new CommandRequestParcel[size];
        }
    };
}
