package io.github.cnnceart.flymeears.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class MeizuHostProfileTest {
    @Test
    public void verifiedVersionProvidesSemanticCoreSymbols() {
        MeizuHostProfile profile = MeizuHostProfile.resolve("com.meizu.earphone", "100.12.23");
        assertTrue(profile.supported());
        assertEquals("com.meizu.earphone@100.12.23", profile.profileId());
        assertEquals("isConnected", profile.require(HostSymbol.WRAPPER_IS_CONNECTED));
        assertEquals("setAncSwitch", profile.require(HostSymbol.WRAPPER_SET_ANC_SWITCH));
        assertEquals("c", profile.require(HostSymbol.STATUS_FIELD_ANC_SWITCH));
        assertEquals("g", profile.require(HostSymbol.FEATURE_FIELD_EQ));
        assertEquals("h5.b", profile.require(HostSymbol.STORE_CLASS));
    }

    @Test
    public void unknownVersionsNeverInheritThePreviousObfuscationMap() {
        for (String version : new String[]{"100.12.24", "100.13.0", "101.0.0", ""}) {
            MeizuHostProfile profile = MeizuHostProfile.resolve("com.meizu.earphone", version);
            assertFalse(profile.supported());
            assertTrue(profile.symbols().isEmpty());
        }
        assertFalse(MeizuHostProfile.resolve("other.package", "100.12.23").supported());
    }
}
