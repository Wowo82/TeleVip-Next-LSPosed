package com.magiii.televipnext.obfuscate;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.obfuscate.struct.ClientObfuscationData;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TgnetR8MergedMappingTest {

    private static final class MockByteMergedTl {
        final byte a;

        MockByteMergedTl(byte a) {
            this.a = a;
        }
    }

    private static final class MockIntMergedTl {
        final int $r8$classId;

        MockIntMergedTl(int classId) {
            this.$r8$classId = classId;
        }
    }

    private static final class MockZeroArgMutableTl {
        byte a;

        MockZeroArgMutableTl() {}
    }

    private static final class MockUnrelatedIntCtorTl {
        final byte a = 0;

        MockUnrelatedIntCtorTl(int maxId) {}
    }

    @Test
    public void clientObfuscationDataParsesDiscriminatorsWithAndWithoutArray() {
        String withDisc = "{"
                + "\"classes\":[{\"o\":\"org.telegram.tgnet.TLRPC$TL_channels_readMessageContents\",\"r\":\"sab\"}],"
                + "\"fields\":[{\"c\":\"TLRPC$Chat\",\"o\":\"broadcast\",\"r\":\"o\"}],"
                + "\"methods\":[],"
                + "\"tlDiscriminators\":[{\"o\":\"org.telegram.tgnet.TLRPC$TL_channels_readMessageContents\",\"d\":\"a:1\"}]"
                + "}";
        ClientObfuscationData parsed = ClientObfuscationData.parse(withDisc, "{}");
        assertNotNull(parsed);
        assertEquals("sab", parsed.resolveClass("org.telegram.tgnet.TLRPC$TL_channels_readMessageContents"));
        assertEquals("o", parsed.resolveField("TLRPC$Chat", "broadcast"));
        assertEquals("a:1", parsed.resolveTlDiscriminator("org.telegram.tgnet.TLRPC$TL_channels_readMessageContents"));

        String legacyWithoutDisc = "{"
                + "\"classes\":[{\"o\":\"org.telegram.tgnet.TLRPC$Chat\",\"r\":\"hza\"}],"
                + "\"fields\":[],"
                + "\"methods\":[]"
                + "}";
        ClientObfuscationData legacy = ClientObfuscationData.parse(legacyWithoutDisc, "{}");
        assertNotNull(legacy);
        assertEquals("hza", legacy.resolveClass("org.telegram.tgnet.TLRPC$Chat"));
        assertNull(legacy.resolveTlDiscriminator("org.telegram.tgnet.TLRPC$Chat"));
    }

    @Test
    public void matchesTlDiscriminatorChecksExactDiscriminatorAndFailsClosed() {
        MockByteMergedTl readContents = new MockByteMergedTl((byte) 1);
        MockByteMergedTl getMessages = new MockByteMergedTl((byte) 0);
        assertTrue(ClassLoad.matchesTlDiscriminator(readContents, MockByteMergedTl.class, "a:1"));
        assertFalse(ClassLoad.matchesTlDiscriminator(getMessages, MockByteMergedTl.class, "a:1"));
        assertTrue(ClassLoad.matchesTlDiscriminator(getMessages, MockByteMergedTl.class, "a:0"));
        assertFalse(ClassLoad.matchesTlDiscriminator(readContents, MockByteMergedTl.class, "missing:1"));
        assertFalse(ClassLoad.matchesTlDiscriminator(readContents, MockByteMergedTl.class, "badformat"));
        assertFalse(ClassLoad.matchesTlDiscriminator(readContents, MockByteMergedTl.class, "a:notanint"));
        assertFalse(ClassLoad.matchesTlDiscriminator(null, MockByteMergedTl.class, "a:1"));

        MockIntMergedTl intMerged = new MockIntMergedTl(9);
        assertTrue(ClassLoad.matchesTlDiscriminator(intMerged, MockIntMergedTl.class, "$r8$classId:9"));
        assertFalse(ClassLoad.matchesTlDiscriminator(intMerged, MockIntMergedTl.class, "$r8$classId:2"));
    }

    @Test
    public void instantiateTlClassConstructsWithDiscriminatorAndFailsClosedOnInvalid() {
        Object byteInst = ClassLoad.instantiateTlClass(MockByteMergedTl.class, "a:2");
        assertTrue(byteInst instanceof MockByteMergedTl);
        assertEquals((byte) 2, ((MockByteMergedTl) byteInst).a);

        Object intInst = ClassLoad.instantiateTlClass(MockIntMergedTl.class, "$r8$classId:7");
        assertTrue(intInst instanceof MockIntMergedTl);
        assertEquals(7, ((MockIntMergedTl) intInst).$r8$classId);

        Object zeroArgNullDisc = ClassLoad.instantiateTlClass(MockZeroArgMutableTl.class, null);
        assertTrue(zeroArgNullDisc instanceof MockZeroArgMutableTl);
        assertEquals((byte) 0, ((MockZeroArgMutableTl) zeroArgNullDisc).a);

        Object zeroArgWithDisc = ClassLoad.instantiateTlClass(MockZeroArgMutableTl.class, "a:5");
        assertTrue(zeroArgWithDisc instanceof MockZeroArgMutableTl);
        assertEquals((byte) 5, ((MockZeroArgMutableTl) zeroArgWithDisc).a);

        assertNull(ClassLoad.instantiateTlClass(MockUnrelatedIntCtorTl.class, "a:5"));
        assertNull(ClassLoad.instantiateTlClass(MockZeroArgMutableTl.class, "missing:5"));
        assertNull(ClassLoad.instantiateTlClass(MockZeroArgMutableTl.class, "badformat"));
        assertNull(ClassLoad.instantiateTlClass(null, "a:1"));
    }
}
