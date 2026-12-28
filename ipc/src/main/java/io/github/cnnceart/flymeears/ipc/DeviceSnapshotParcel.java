package io.github.cnnceart.flymeears.ipc;

import android.os.Parcel;
import android.os.Parcelable;
import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.BatteryState;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.DualDevice;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import io.github.cnnceart.flymeears.core.Observation;
import io.github.cnnceart.flymeears.core.Source;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.core.WearState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Typed Parcelable wire form of one canonical device snapshot. */
public final class DeviceSnapshotParcel implements Parcelable {
    private final String deviceId;
    private final String bluetoothName;
    private final String localAlias;
    private final String adapterId;
    private final long sessionEpoch;
    private final long revision;
    private final EnumMap<Capability, Verification> capabilities;
    private final List<Observation> observations;

    private DeviceSnapshotParcel(Parcel in) {
        deviceId = in.readString();
        bluetoothName = in.readString();
        localAlias = in.readString();
        adapterId = in.readString();
        sessionEpoch = in.readLong();
        revision = in.readLong();
        capabilities = new EnumMap<>(Capability.class);
        int capabilityCount = in.readInt();
        for (int i = 0; i < capabilityCount; i++) {
            int cap = in.readInt();
            int verification = in.readInt();
            capabilities.put(Capability.values()[cap], Verification.values()[verification]);
        }
        int observationCount = in.readInt();
        List<Observation> list = new ArrayList<>(observationCount);
        for (int i = 0; i < observationCount; i++) {
            list.add(readObservation(in));
        }
        observations = Collections.unmodifiableList(list);
    }

    private DeviceSnapshotParcel(DeviceSnapshot snapshot) {
        deviceId = snapshot.id().address();
        bluetoothName = snapshot.identity().bluetoothName();
        localAlias = snapshot.identity().localAlias();
        adapterId = snapshot.identity().adapterId();
        sessionEpoch = snapshot.sessionEpoch();
        revision = snapshot.revision();
        capabilities = new EnumMap<>(snapshot.capabilities().asMap());
        observations = new ArrayList<>(snapshot.observations().values());
    }

    public static DeviceSnapshotParcel from(DeviceSnapshot snapshot) {
        if (snapshot == null) return null;
        return new DeviceSnapshotParcel(snapshot);
    }

    public DeviceSnapshot toSnapshot() {
        DeviceId id = DeviceId.bluetooth(deviceId);
        DeviceIdentity identity = new DeviceIdentity(id, bluetoothName, localAlias, adapterId);
        CapabilitySet.Builder capBuilder = CapabilitySet.builder();
        for (Map.Entry<Capability, Verification> entry : capabilities.entrySet()) {
            capBuilder.set(entry.getKey(), entry.getValue());
        }
        DeviceSnapshot.Builder builder = DeviceSnapshot.empty(identity, capBuilder.build()).toBuilder()
                .sessionEpoch(sessionEpoch)
                .revision(revision);
        for (Observation observation : observations) {
            builder.observation(observation);
        }
        return builder.build();
    }

    public String deviceId() { return deviceId; }

    @Override
    public int describeContents() { return 0; }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeString(deviceId);
        out.writeString(bluetoothName);
        out.writeString(localAlias);
        out.writeString(adapterId);
        out.writeLong(sessionEpoch);
        out.writeLong(revision);
        out.writeInt(capabilities.size());
        for (Map.Entry<Capability, Verification> entry : capabilities.entrySet()) {
            out.writeInt(entry.getKey().ordinal());
            out.writeInt(entry.getValue().ordinal());
        }
        out.writeInt(observations.size());
        for (Observation observation : observations) {
            writeObservation(out, observation);
        }
    }

    private static void writeObservation(Parcel out, Observation observation) {
        out.writeInt(observation.attribute().ordinal());
        out.writeInt(observation.source().ordinal());
        out.writeLong(observation.observedAtMillis());
        out.writeLong(observation.sessionEpoch());
        Attribute attribute = observation.attribute();
        Object value = observation.value();
        switch (attribute) {
            case CONNECTION:
                out.writeInt(((ConnectionState) value).ordinal());
                break;
            case NOISE_MODE:
                out.writeInt(((NoiseMode) value).ordinal());
                break;
            case NOISE_LEVEL:
                out.writeInt(((NoiseLevel) value).ordinal());
                break;
            case CODEC:
                out.writeInt(((Codec) value).ordinal());
                break;
            case PROTOCOL_READY:
            case HI_RES:
            case LOW_LATENCY:
            case DUAL_CONNECTION:
                out.writeInt(Boolean.TRUE.equals(value) ? 1 : 0);
                break;
            case EQ_PRESET:
                out.writeInt((Integer) value);
                break;
            case CUSTOM_EQ:
                int[] bands = (int[]) value;
                out.writeInt(bands.length);
                out.writeIntArray(bands);
                break;
            case BATTERY:
                BatteryState battery = (BatteryState) value;
                writeNullableInt(out, battery.leftPercent());
                writeNullableInt(out, battery.rightPercent());
                writeNullableInt(out, battery.casePercent());
                writeNullableBool(out, battery.leftCharging());
                writeNullableBool(out, battery.rightCharging());
                writeNullableBool(out, battery.caseCharging());
                break;
            case WEAR:
                WearState wear = (WearState) value;
                writeNullableBool(out, wear.leftWearing());
                writeNullableBool(out, wear.rightWearing());
                writeNullableBool(out, wear.leftInCase());
                writeNullableBool(out, wear.rightInCase());
                break;
            case DUAL_DEVICES:
                @SuppressWarnings("unchecked")
                List<DualDevice> devices = (List<DualDevice>) value;
                out.writeInt(devices.size());
                for (DualDevice device : devices) {
                    out.writeString(device.address());
                    out.writeString(device.name());
                    out.writeInt(device.current() ? 1 : 0);
                }
                break;
            case FIRMWARE:
            case MODEL:
            case DEVICE_NAME:
                out.writeString((String) value);
                break;
            default:
                throw new IllegalArgumentException("unsupported attribute " + attribute);
        }
    }

    private static Observation readObservation(Parcel in) {
        Attribute attribute = Attribute.values()[in.readInt()];
        Source source = Source.values()[in.readInt()];
        long at = in.readLong();
        long epoch = in.readLong();
        Object value;
        switch (attribute) {
            case CONNECTION: value = ConnectionState.values()[in.readInt()]; break;
            case NOISE_MODE: value = NoiseMode.values()[in.readInt()]; break;
            case NOISE_LEVEL: value = NoiseLevel.values()[in.readInt()]; break;
            case CODEC: value = Codec.values()[in.readInt()]; break;
            case PROTOCOL_READY:
            case HI_RES:
            case LOW_LATENCY:
            case DUAL_CONNECTION:
                value = in.readInt() != 0; break;
            case EQ_PRESET: value = in.readInt(); break;
            case CUSTOM_EQ: {
                int length = in.readInt();
                int[] bands = in.createIntArray();
                if (bands == null) bands = new int[Math.min(length, 32)];
                value = bands; break;
            }
            case BATTERY:
                value = new BatteryState(readNullableInt(in), readNullableInt(in),
                        readNullableInt(in), readNullableBool(in), readNullableBool(in),
                        readNullableBool(in));
                break;
            case WEAR:
                value = new WearState(readNullableBool(in), readNullableBool(in),
                        readNullableBool(in), readNullableBool(in));
                break;
            case DUAL_DEVICES: {
                int count = in.readInt();
                List<DualDevice> devices = new ArrayList<>(Math.min(count, 64));
                for (int i = 0; i < count; i++) {
                    devices.add(new DualDevice(in.readString(), in.readString(), in.readInt() != 0));
                }
                value = devices; break;
            }
            case FIRMWARE:
            case MODEL:
            case DEVICE_NAME:
                value = in.readString(); break;
            default:
                throw new IllegalArgumentException("unsupported attribute " + attribute);
        }
        return new Observation(attribute, value, source, at, epoch);
    }

    private static void writeNullableInt(Parcel out, Integer value) {
        out.writeInt(value == null ? -1 : value);
    }

    private static Integer readNullableInt(Parcel in) {
        int value = in.readInt();
        return value < 0 ? null : value;
    }

    private static void writeNullableBool(Parcel out, Boolean value) {
        out.writeInt(value == null ? -1 : (value ? 1 : 0));
    }

    private static Boolean readNullableBool(Parcel in) {
        int value = in.readInt();
        return value < 0 ? null : value != 0;
    }

    public static final Creator<DeviceSnapshotParcel> CREATOR =
            new Creator<DeviceSnapshotParcel>() {
                @Override public DeviceSnapshotParcel createFromParcel(Parcel in) {
                    return new DeviceSnapshotParcel(in);
                }
                @Override public DeviceSnapshotParcel[] newArray(int size) {
                    return new DeviceSnapshotParcel[size];
                }
            };
}
