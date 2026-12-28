package io.github.cnnceart.flymeears.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Canonical state attributes. Values have explicit Java types; no numeric sentinels. */
public enum Attribute {
    CONNECTION,
    PROTOCOL_READY,
    BATTERY,
    WEAR,
    NOISE_MODE,
    NOISE_LEVEL,
    CODEC,
    HI_RES,
    LOW_LATENCY,
    DUAL_CONNECTION,
    EQ_PRESET,
    CUSTOM_EQ,
    DUAL_DEVICES,
    FIRMWARE,
    MODEL,
    DEVICE_NAME;

    public boolean accepts(Object value) {
        try {
            normalize(value);
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    public Object normalize(Object value) {
        switch (this) {
            case CONNECTION:
                return require(value, ConnectionState.class);
            case PROTOCOL_READY:
            case HI_RES:
            case LOW_LATENCY:
            case DUAL_CONNECTION:
                return require(value, Boolean.class);
            case BATTERY:
                return require(value, BatteryState.class);
            case WEAR:
                return require(value, WearState.class);
            case NOISE_MODE:
                return require(value, NoiseMode.class);
            case NOISE_LEVEL:
                return require(value, NoiseLevel.class);
            case CODEC:
                return require(value, Codec.class);
            case EQ_PRESET: {
                Integer preset = require(value, Integer.class);
                if (preset < 0 || preset > 255) {
                    throw new IllegalArgumentException("EQ preset out of range: " + preset);
                }
                return preset;
            }
            case CUSTOM_EQ: {
                int[] bands = require(value, int[].class);
                if (bands.length == 0 || bands.length > 32) {
                    throw new IllegalArgumentException("custom EQ band count: " + bands.length);
                }
                int[] copy = bands.clone();
                for (int band : copy) {
                    if (band < -60 || band > 60) {
                        throw new IllegalArgumentException("custom EQ gain out of range: " + band);
                    }
                }
                return copy;
            }
            case DUAL_DEVICES: {
                Iterable<?> source = require(value, Iterable.class);
                List<DualDevice> copy = new ArrayList<>();
                for (Object item : source) {
                    copy.add(require(item, DualDevice.class));
                }
                return Collections.unmodifiableList(copy);
            }
            case FIRMWARE:
            case MODEL:
            case DEVICE_NAME: {
                String text = require(value, String.class);
                if (text.isEmpty()) {
                    throw new IllegalArgumentException("empty " + name());
                }
                return text;
            }
            default:
                throw new IllegalArgumentException("unsupported attribute " + this);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T require(Object value, Class<T> type) {
        if (type == Iterable.class) {
            if (!(value instanceof Iterable<?>)) {
                throw new IllegalArgumentException("expected Iterable");
            }
            return (T) value;
        }
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("expected " + type.getSimpleName() + ", got "
                    + (value == null ? "null" : value.getClass().getSimpleName()));
        }
        return type.cast(value);
    }
}
