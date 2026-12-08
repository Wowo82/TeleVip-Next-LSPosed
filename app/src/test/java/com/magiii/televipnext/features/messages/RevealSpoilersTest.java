package com.magiii.televipnext.features.messages;

import android.text.Layout;
import android.text.Spanned;
import android.view.View;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Stack;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RevealSpoilersTest {

    @SuppressWarnings("unused")
    private static class FakeUnobfuscatedSpoilerEffect {
        public static void addSpoilers(View v, Layout l, Stack<?> pool, List<?> out) {}
        public static void addSpoilers(View v, Layout l, int w, int h, Spanned s, Stack<?> pool, List<?> out, ArrayList<?> quotes) {}
    }

    @SuppressWarnings("unused")
    private static class FakeObfuscatedSpoilerEffect {
        public static void b(View v, Layout l, int w, int h, Stack<?> pool, ArrayList<?> out) {}
        public static void a(View v, Layout l, int w, int h, Spanned s, Stack<?> pool, ArrayList<?> out, ArrayList<?> quotes) {}
    }

    @Test
    public void suppressesOnlyGenuineUserMediaSpoilersOutsideProtectedAndBypassStates() {
        // Genuine user media spoiler (not View-Once/Stars, not 18+ sensitive, not editing/retrying) -> reveal!
        assertTrue(RevealSpoilers.shouldSuppressMediaSpoiler(true, false, false, false));

        // Never suppress when raw media.spoiler is false (e.g., View-Once, Paid Stars, 18+ sensitive only)
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(false, false, false, false));
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(false, true, false, false));
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(false, false, true, false));

        // Never suppress when needDrawBluredPreview() is true (View-Once secret media or Paid Stars media)
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(true, true, false, false));

        // Never suppress when isHiddenSensitive() is true (18+ sensitive media filter)
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(true, false, true, false));

        // Never suppress during outgoing edit/retry bypass so server preserves spoiler flag
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(true, false, false, true));
        assertFalse(RevealSpoilers.shouldSuppressMediaSpoiler(true, true, true, true));
    }

    @Test
    public void mediaSpoilerBypassDepthIsReentrantAndSafeOnUnderflow() {
        assertFalse(RevealSpoilers.isMediaSpoilerBypassActive());
        RevealSpoilers.enterMediaSpoilerBypass();
        assertTrue(RevealSpoilers.isMediaSpoilerBypassActive());
        RevealSpoilers.enterMediaSpoilerBypass();
        assertTrue(RevealSpoilers.isMediaSpoilerBypassActive());

        RevealSpoilers.exitMediaSpoilerBypass();
        assertTrue("Still inside outer bypass scope", RevealSpoilers.isMediaSpoilerBypassActive());
        RevealSpoilers.exitMediaSpoilerBypass();
        assertFalse(RevealSpoilers.isMediaSpoilerBypassActive());

        // Extra exit must not break subsequent enters
        RevealSpoilers.exitMediaSpoilerBypass();
        assertFalse(RevealSpoilers.isMediaSpoilerBypassActive());
        RevealSpoilers.enterMediaSpoilerBypass();
        assertTrue(RevealSpoilers.isMediaSpoilerBypassActive());
        RevealSpoilers.exitMediaSpoilerBypass();
        assertFalse(RevealSpoilers.isMediaSpoilerBypassActive());
    }

    @Test
    public void findMasterAddSpoilersMethodMatchesBothUnobfuscatedAndR8NarrowedSignatures() {
        Method unobf = RevealSpoilers.findMasterAddSpoilersMethod(FakeUnobfuscatedSpoilerEffect.class, "addSpoilers");
        assertNotNull(unobf);
        assertEquals("addSpoilers", unobf.getName());
        assertEquals(8, unobf.getParameterCount());

        Method obf = RevealSpoilers.findMasterAddSpoilersMethod(FakeObfuscatedSpoilerEffect.class, "a");
        assertNotNull(obf);
        assertEquals("a", obf.getName());
        assertEquals(8, obf.getParameterCount());

        // Fallback works even if preferred name doesn't match
        Method obfFallback = RevealSpoilers.findMasterAddSpoilersMethod(FakeObfuscatedSpoilerEffect.class, "wrongName");
        assertNotNull(obfFallback);
        assertEquals("a", obfFallback.getName());

        assertNull(RevealSpoilers.findMasterAddSpoilersMethod(Object.class, "addSpoilers"));
        assertNull(RevealSpoilers.findMasterAddSpoilersMethod(null, "addSpoilers"));
    }

    @SuppressWarnings("unused")
    private static class FakeMessageObject {}

    @SuppressWarnings("unused")
    private static class FakeStaticOnlySendMessagesHelper {
        public static boolean j0(long a, FakeMessageObject m, boolean b) { return false; }
    }

    @SuppressWarnings("unused")
    private static class FakeUnobfuscatedSendMessagesHelper {
        public boolean retrySendMessage(FakeMessageObject msgObj, boolean force, long delay) { return true; }
    }

    @SuppressWarnings("unused")
    private static class FakeObfuscatedSendMessagesHelper {
        public void j0(int unrelated) {}
        public boolean j0(long delay, FakeMessageObject msgObj, boolean force) { return true; }
        public void j0(String other) {}
    }

    @Test
    public void findRetrySendMessageMethodAvoidsR8OverloadCollisions() {
        Method unobf = RevealSpoilers.findRetrySendMessageMethod(
                FakeUnobfuscatedSendMessagesHelper.class, "retrySendMessage", FakeMessageObject.class);
        assertNotNull(unobf);
        assertEquals("retrySendMessage", unobf.getName());

        Method target = RevealSpoilers.findRetrySendMessageMethod(
                FakeObfuscatedSendMessagesHelper.class, "j0", FakeMessageObject.class);
        assertNotNull(target);
        assertEquals("j0", target.getName());
        assertEquals(3, target.getParameterCount());
        assertEquals(long.class, target.getParameterTypes()[0]);
        assertEquals(FakeMessageObject.class, target.getParameterTypes()[1]);
        assertEquals(boolean.class, target.getParameterTypes()[2]);
        assertFalse(java.lang.reflect.Modifier.isStatic(target.getModifiers()));

        assertNull(RevealSpoilers.findRetrySendMessageMethod(
                FakeStaticOnlySendMessagesHelper.class, "j0", FakeMessageObject.class));
        assertNull(RevealSpoilers.findRetrySendMessageMethod(
                FakeObfuscatedSendMessagesHelper.class, "missing", FakeMessageObject.class));
    }

    @Test
    public void preservesNullNonTextViewsCleanly() {
        // Null view (e.g., MessageObject$TextLayoutBlocks) should NOT be preserved -> reveals text spoilers
        assertFalse(RevealSpoilers.shouldPreserveTextSpoiler(null));
        assertFalse(RevealSpoilers.shouldPreserveTextSpoiler("not-a-view"));
    }
}
