package io.github.cnnceart.flymeears.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.NoiseLevel;
import io.github.cnnceart.flymeears.core.NoiseMode;
import java.util.List;
import org.junit.Test;

public final class HostCommandMapperTest {
    @Test
    public void mapsMeizuNumericSemanticsToCanonicalCommands() {
        assertEquals(NoiseMode.ANC, ((Command.SetNoiseMode) HostCommandMapper.noiseMode(2)).mode());
        assertEquals(NoiseLevel.BALANCED, ((Command.SetNoiseLevel) HostCommandMapper.noiseLevel(19)).level());
        assertEquals(Codec.LDAC, ((Command.SetCodec) HostCommandMapper.highQuality(3)).codec());
        int[] db = ((Command.SetCustomEq) HostCommandMapper.eqCurve(
                new int[]{-60, -15, 0, 55})).decibels();
        assertEquals(-6, db[0]);
        assertEquals(-1, db[1]);
        assertEquals(0, db[2]);
        assertEquals(6, db[3]);
    }

    @Test
    public void lhdcMode17And18BecomeSeparateCodecAndHiResCommands() {
        List<Command> normal = HostCommandMapper.lhdcMode(17);
        assertEquals(2, normal.size());
        assertEquals(Codec.LHDC, ((Command.SetCodec) normal.get(0)).codec());
        assertTrue(!((Command.SetHighResolution) normal.get(1)).enabled());
        List<Command> hiRes = HostCommandMapper.lhdcMode(18);
        assertTrue(((Command.SetHighResolution) hiRes.get(1)).enabled());
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidHostCodesAreRejectedInsteadOfGuessed() {
        HostCommandMapper.noiseMode(0);
    }
}
