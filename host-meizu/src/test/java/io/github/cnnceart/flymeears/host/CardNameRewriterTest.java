package io.github.cnnceart.flymeears.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public final class CardNameRewriterTest {
    @Test public void expandsShortNameToFullManagedName() {
        assertEquals("{\"name\":\"OPPO Enco X2\"}",
                CardNameRewriter.withFullName("{\"name\":\"Enco X2\"}", "OPPO Enco X2"));
    }

    @Test public void leavesAlreadyFullNameUntouched() {
        String json = "{\"name\":\"OPPO Enco X2\"}";
        assertEquals(json, CardNameRewriter.withFullName(json, "OPPO Enco X2"));
    }

    @Test public void leavesUnrelatedDeviceUntouched() {
        String json = "{\"name\":\"MEIZU TWS 2311\"}";
        assertEquals(json, CardNameRewriter.withFullName(json, "OPPO Enco X2"));
    }

    @Test public void leavesPrefixLessFullNameUntouched() {
        String json = "{\"name\":\"X2\"}";
        assertEquals(json, CardNameRewriter.withFullName(json, "Enco X2"));
    }

    @Test public void toleratesNullAndEmptyInputs() {
        assertNull(CardNameRewriter.withFullName(null, "OPPO Enco X2"));
        assertEquals("{}", CardNameRewriter.withFullName("{}", ""));
    }
}

