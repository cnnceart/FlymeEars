package io.github.cnnceart.flymeears.host;

import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Translates Meizu UI numeric semantics into canonical commands. No vendor codes live here. */
public final class HostCommandMapper {
    private HostCommandMapper() { }

    public static Command noiseMode(int hostMode) {
        switch (hostMode) {
            case MeizuProjection.ANC_OFF: return new Command.SetNoiseMode(NoiseMode.OFF);
            case MeizuProjection.ANC_ON: return new Command.SetNoiseMode(NoiseMode.ANC);
            case MeizuProjection.ANC_TRANSPARENCY:
                return new Command.SetNoiseMode(NoiseMode.TRANSPARENCY);
            default: throw new IllegalArgumentException("host noise mode " + hostMode);
        }
    }

    public static Command noiseLevel(int hostLevel) {
        switch (hostLevel) {
            case MeizuProjection.LEVEL_SMART: return new Command.SetNoiseLevel(NoiseLevel.SMART);
            case MeizuProjection.LEVEL_DEEP: return new Command.SetNoiseLevel(NoiseLevel.DEEP);
            case MeizuProjection.LEVEL_BALANCED: return new Command.SetNoiseLevel(NoiseLevel.BALANCED);
            case MeizuProjection.LEVEL_LIGHT: return new Command.SetNoiseLevel(NoiseLevel.LIGHT);
            default: throw new IllegalArgumentException("host noise level " + hostLevel);
        }
    }

    public static Command highQuality(int hostQuality) {
        switch (hostQuality) {
            case MeizuProjection.QUALITY_AAC: return new Command.SetCodec(Codec.AAC);
            case MeizuProjection.QUALITY_LHDC: return new Command.SetCodec(Codec.LHDC);
            case MeizuProjection.QUALITY_LDAC: return new Command.SetCodec(Codec.LDAC);
            default: throw new IllegalArgumentException("host high quality " + hostQuality);
        }
    }

    /** LHDC mode 17 is normal, 18 is Hi-Res. The two canonical fields are submitted separately. */
    public static List<Command> lhdcMode(int hostMode) {
        if (hostMode != 17 && hostMode != 18) {
            throw new IllegalArgumentException("host LHDC mode " + hostMode);
        }
        return Collections.unmodifiableList(Arrays.asList(
                new Command.SetCodec(Codec.LHDC),
                new Command.SetHighResolution(hostMode == 18)));
    }

    public static Command eqPreset(int preset) {
        return new Command.SetEqPreset(preset);
    }

    /** Host sliders are tenths of a dB; the canonical command is integer dB. */
    public static Command eqCurve(int[] hostTenthsDb) {
        if (hostTenthsDb == null || hostTenthsDb.length == 0) {
            throw new IllegalArgumentException("empty EQ curve");
        }
        int[] db = new int[hostTenthsDb.length];
        for (int i = 0; i < db.length; i++) db[i] = Math.round(hostTenthsDb[i] / 10.0f);
        return new Command.SetCustomEq(db);
    }
}
