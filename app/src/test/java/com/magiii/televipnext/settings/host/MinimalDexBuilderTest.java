package com.magiii.televipnext.settings.host;

import com.magiii.televipnext.obfuscate.auto.DexScanner;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Adler32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class MinimalDexBuilderTest {

    private static DexScanner scanDexBytes(byte[] dexBytes) throws Exception {
        File tmp = File.createTempFile("televip_host_test_", ".zip");
        tmp.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmp))) {
            zos.putNextEntry(new ZipEntry("classes.dex"));
            zos.write(dexBytes);
            zos.closeEntry();
        }
        return new DexScanner(tmp.getAbsolutePath());
    }

    private static void verifyHeaderAndChecksums(byte[] dex) throws Exception {
        assertTrue(dex.length > 0x70);
        assertEquals("dex\n035\0", new String(dex, 0, 8, "US-ASCII"));

        ByteBuffer buf = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(dex.length, buf.getInt(32));
        assertEquals(0x70, buf.getInt(36));
        assertEquals(0x12345678, buf.getInt(40));

        // Verify map_list offsets are strictly ascending
        int mapOff = buf.getInt(52);
        assertTrue(mapOff > 0 && (mapOff & 3) == 0);
        int mapSize = buf.getInt(mapOff);
        int prevOff = -1;
        for (int i = 0; i < mapSize; i++) {
            int itemOff = buf.getInt(mapOff + 4 + i * 12 + 8);
            assertTrue("Map item " + i + " out of offset order", itemOff > prevOff);
            prevOff = itemOff;
        }

        // Verify SHA-1 over [32..len)
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        sha1.update(dex, 32, dex.length - 32);
        byte[] expectedSha1 = sha1.digest();
        byte[] actualSha1 = new byte[20];
        System.arraycopy(dex, 12, actualSha1, 0, 20);
        assertArrayEquals(expectedSha1, actualSha1);

        // Verify Adler32 over [12..len)
        Adler32 adler = new Adler32();
        adler.update(dex, 12, dex.length - 12);
        assertEquals((int) adler.getValue(), buf.getInt(8));
    }

    @Test
    public void buildsValidDexWithStandardBaseFragmentNames() throws Exception {
        byte[] dex = MinimalDexBuilder.buildHostFragmentDex(new MinimalDexBuilder.HostFragmentSpec(
                "Ltelevip/HostFragment;",
                "Lorg/telegram/ui/ActionBar/BaseFragment;",
                "Lorg/telegram/ui/ActionBar/ActionBar;",
                "createView",
                "createActionBar",
                "onBackPressed",
                "isSwipeBackEnabled",
                "onResume",
                "onFragmentDestroy",
                "isSupportEdgeToEdge",
                "drawEdgeNavigationBar"
        ));
        verifyHeaderAndChecksums(dex);

        DexScanner scanner = scanDexBytes(dex);
        assertEquals("Lorg/telegram/ui/ActionBar/BaseFragment;", scanner.getSuperClass("Ltelevip/HostFragment;"));

        Map<String, String> fields = new HashMap<>();
        for (DexScanner.FieldInfo f : scanner.getFields("Ltelevip/HostFragment;")) {
            fields.put(f.name, f.typeDesc);
        }
        assertEquals("Ljava/util/function/Function;", fields.get(MinimalDexBuilder.FIELD_CREATE_VIEW_FN));
        assertEquals("Ljava/util/function/IntPredicate;", fields.get(MinimalDexBuilder.FIELD_ON_BACK_FN));
        assertEquals("Ljava/util/function/Predicate;", fields.get(MinimalDexBuilder.FIELD_SWIPE_BACK_FN));
        assertEquals("Ljava/lang/Runnable;", fields.get(MinimalDexBuilder.FIELD_ON_RESUME_FN));
        assertEquals("Ljava/lang/Runnable;", fields.get(MinimalDexBuilder.FIELD_ON_DESTROY_FN));

        Map<String, DexScanner.MethodInfo> methods = new HashMap<>();
        for (DexScanner.MethodInfo m : scanner.getMethods("Ltelevip/HostFragment;")) {
            methods.put(m.name, m);
        }
        assertNotNull(methods.get("<init>"));
        assertEquals("V", methods.get("<init>").returnDesc);
        assertArrayEquals(new String[]{"Landroid/os/Bundle;"}, methods.get("<init>").paramDescs);

        assertNotNull(methods.get("createView"));
        assertEquals("Landroid/view/View;", methods.get("createView").returnDesc);
        assertTrue(methods.get("createView").getInsnsSize() > 0);

        assertNotNull(methods.get("createActionBar"));
        assertEquals("Lorg/telegram/ui/ActionBar/ActionBar;", methods.get("createActionBar").returnDesc);

        assertNotNull(methods.get("onBackPressed"));
        assertArrayEquals(new String[]{"Z"}, methods.get("onBackPressed").paramDescs);
        assertEquals("Z", methods.get("onBackPressed").returnDesc);
        List<DexScanner.MethodRef> onBackCalls = scanner.getCalledMethodsInMethod(
                "Ltelevip/HostFragment;", "onBackPressed", new String[]{"Z"}, "Ljava/util/function/IntPredicate;");
        assertEquals(1, onBackCalls.size());
        assertEquals("test", onBackCalls.get(0).name);
        assertArrayEquals(new String[]{"I"}, onBackCalls.get(0).paramDescs);

        assertNotNull(methods.get("isSwipeBackEnabled"));
        assertNotNull(methods.get("onResume"));
        assertNotNull(methods.get("onFragmentDestroy"));
        assertNotNull(methods.get("isSupportEdgeToEdge"));
        assertEquals("Z", methods.get("isSupportEdgeToEdge").returnDesc);
        assertNotNull(methods.get("drawEdgeNavigationBar"));
        assertEquals("Z", methods.get("drawEdgeNavigationBar").returnDesc);
    }

    @Test
    public void buildsValidDexWithObfuscatedAndUnicodeSuperclassNames() throws Exception {
        byte[] dex = MinimalDexBuilder.buildHostFragmentDex(new MinimalDexBuilder.HostFragmentSpec(
                "Ltelevip/HostFragment;",
                "Lorg/telegram/ui/ActionBar/\u092e;", // Cherrygram non-ASCII class name
                null,
                "v0",
                null,
                null,
                "t1",
                null,
                null,
                "s1",
                "z0"
        ));
        verifyHeaderAndChecksums(dex);

        DexScanner scanner = scanDexBytes(dex);
        assertEquals("Lorg/telegram/ui/ActionBar/\u092e;", scanner.getSuperClass("Ltelevip/HostFragment;"));
        List<DexScanner.MethodInfo> ms = scanner.getMethods("Ltelevip/HostFragment;");
        assertEquals(5, ms.size()); // <init>, v0, t1, s1, z0
    }
}
