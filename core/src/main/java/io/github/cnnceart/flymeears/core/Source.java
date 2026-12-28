package io.github.cnnceart.flymeears.core;

/** Provenance of a canonical observation. */
public enum Source {
    /** Reported by the device itself. */
    REPORTED,
    /** Obtained from an explicit readback after a command and matched to it. */
    CONFIRMED,
    /** Observed from Android Bluetooth/Audio services. */
    SYSTEM
}
