package io.github.cnnceart.flymeears.core;

import java.util.Arrays;
import java.util.Objects;

/** Vendor-neutral control command. Commands are coalesced per {@link #key()}. */
public abstract class Command {
    public enum Kind {
        CONNECT, DISCONNECT, REFRESH,
        SET_NOISE_MODE, SET_NOISE_LEVEL, SET_CODEC, SET_HIGH_RESOLUTION,
        SET_EQ_PRESET, SET_CUSTOM_EQ, SET_LOW_LATENCY, SET_DUAL_CONNECTION,
        FIND_EARPHONE, RENAME_LOCAL
    }

    private final Kind kind;

    protected Command(Kind kind) {
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    public Kind kind() {
        return kind;
    }

    public String key() {
        return kind.name();
    }

    /** True when the command can change earphone state and must not be blindly retried. */
    public boolean sideEffecting() {
        return kind != Kind.REFRESH;
    }

    public static final class Connect extends Command {
        public Connect() { super(Kind.CONNECT); }
    }

    public static final class Disconnect extends Command {
        public Disconnect() { super(Kind.DISCONNECT); }
    }

    public static final class Refresh extends Command {
        public Refresh() { super(Kind.REFRESH); }
    }

    public static final class SetNoiseMode extends Command {
        private final NoiseMode mode;
        public SetNoiseMode(NoiseMode mode) { super(Kind.SET_NOISE_MODE); this.mode = Objects.requireNonNull(mode); }
        public NoiseMode mode() { return mode; }
        @Override public boolean equals(Object o) { return o instanceof SetNoiseMode && mode == ((SetNoiseMode) o).mode; }
        @Override public int hashCode() { return Objects.hash(kind(), mode); }
    }

    public static final class SetNoiseLevel extends Command {
        private final NoiseLevel level;
        public SetNoiseLevel(NoiseLevel level) { super(Kind.SET_NOISE_LEVEL); this.level = Objects.requireNonNull(level); }
        public NoiseLevel level() { return level; }
        @Override public boolean equals(Object o) { return o instanceof SetNoiseLevel && level == ((SetNoiseLevel) o).level; }
        @Override public int hashCode() { return Objects.hash(kind(), level); }
    }

    public static final class SetCodec extends Command {
        private final Codec codec;
        public SetCodec(Codec codec) { super(Kind.SET_CODEC); this.codec = Objects.requireNonNull(codec); }
        public Codec codec() { return codec; }
        @Override public boolean equals(Object o) { return o instanceof SetCodec && codec == ((SetCodec) o).codec; }
        @Override public int hashCode() { return Objects.hash(kind(), codec); }
    }

    public static final class SetHighResolution extends Command {
        private final boolean enabled;
        public SetHighResolution(boolean enabled) { super(Kind.SET_HIGH_RESOLUTION); this.enabled = enabled; }
        public boolean enabled() { return enabled; }
        @Override public boolean equals(Object o) { return o instanceof SetHighResolution && enabled == ((SetHighResolution) o).enabled; }
        @Override public int hashCode() { return Objects.hash(kind(), enabled); }
    }

    public static final class SetEqPreset extends Command {
        private final int preset;
        public SetEqPreset(int preset) { super(Kind.SET_EQ_PRESET); if (preset < 0 || preset > 255) throw new IllegalArgumentException("preset"); this.preset = preset; }
        @Override public String key() { return "EQ"; }
        public int preset() { return preset; }
        @Override public boolean equals(Object o) { return o instanceof SetEqPreset && preset == ((SetEqPreset) o).preset; }
        @Override public int hashCode() { return Objects.hash(key(), preset); }
    }

    public static final class SetCustomEq extends Command {
        private final int[] decibels;
        public SetCustomEq(int[] decibels) {
            super(Kind.SET_CUSTOM_EQ);
            if (decibels == null || decibels.length == 0) throw new IllegalArgumentException("empty curve");
            for (int value : decibels) if (value < -60 || value > 60) throw new IllegalArgumentException("band gain");
            this.decibels = decibels.clone();
        }
        @Override public String key() { return "EQ"; }
        public int[] decibels() { return decibels.clone(); }
        @Override public boolean equals(Object o) { return o instanceof SetCustomEq && Arrays.equals(decibels, ((SetCustomEq) o).decibels); }
        @Override public int hashCode() { return Objects.hash(key(), Arrays.hashCode(decibels)); }
    }

    public static final class SetLowLatency extends Command {
        private final boolean enabled;
        public SetLowLatency(boolean enabled) { super(Kind.SET_LOW_LATENCY); this.enabled = enabled; }
        public boolean enabled() { return enabled; }
        @Override public boolean equals(Object o) { return o instanceof SetLowLatency && enabled == ((SetLowLatency) o).enabled; }
        @Override public int hashCode() { return Objects.hash(kind(), enabled); }
    }

    public static final class SetDualConnection extends Command {
        private final boolean enabled;
        public SetDualConnection(boolean enabled) { super(Kind.SET_DUAL_CONNECTION); this.enabled = enabled; }
        public boolean enabled() { return enabled; }
        @Override public boolean equals(Object o) { return o instanceof SetDualConnection && enabled == ((SetDualConnection) o).enabled; }
        @Override public int hashCode() { return Objects.hash(kind(), enabled); }
    }

    public static final class FindEarphone extends Command {
        private final boolean ring;
        public FindEarphone(boolean ring) { super(Kind.FIND_EARPHONE); this.ring = ring; }
        public boolean ring() { return ring; }
        @Override public boolean equals(Object o) { return o instanceof FindEarphone && ring == ((FindEarphone) o).ring; }
        @Override public int hashCode() { return Objects.hash(kind(), ring); }
    }

    public static final class RenameLocal extends Command {
        private final String alias;
        public RenameLocal(String alias) { super(Kind.RENAME_LOCAL); if (alias == null || alias.isEmpty()) throw new IllegalArgumentException("alias"); this.alias = alias; }
        public String alias() { return alias; }
        @Override public boolean equals(Object o) { return o instanceof RenameLocal && alias.equals(((RenameLocal) o).alias); }
        @Override public int hashCode() { return Objects.hash(kind(), alias); }
    }
}
