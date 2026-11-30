package com.magiii.televipnext.features.media;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class VoiceToMusicHookTest {

    private static final class EqualButDistinctObject {
        private final int id;

        EqualButDistinctObject(int id) {
            this.id = id;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof EqualButDistinctObject && ((EqualButDistinctObject) other).id == id;
        }

        @Override
        public int hashCode() {
            return id;
        }
    }

    @After
    public void tearDown() {
        VoiceToMusicHook.clearSuppressionForTest();
    }

    @Test
    public void outsideGetMessageTypeNeverSuppresses() {
        Object voiceMsg = new Object();
        assertNull(VoiceToMusicHook.currentSuppressionTarget());
        assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), voiceMsg));
        assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, null, null));
    }

    @Test
    public void insideGetMessageTypeSuppressesOnlyExactTargetIdentity() {
        EqualButDistinctObject targetMsg = new EqualButDistinctObject(42);
        EqualButDistinctObject equalOtherMsg = new EqualButDistinctObject(42);

        Object token = VoiceToMusicHook.beginSuppression(true, targetMsg, false);
        try {
            assertSame(targetMsg, VoiceToMusicHook.currentSuppressionTarget());
            assertTrue(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), targetMsg));
            assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), equalOtherMsg));
        } finally {
            VoiceToMusicHook.endSuppression(token);
        }

        assertNull(VoiceToMusicHook.currentSuppressionTarget());
        assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), targetMsg));
    }

    @Test
    public void nestedSuppressionRestoresOuterTargetAndClearsOnExit() {
        Object outerMsg = new Object();
        Object innerMsg = new Object();

        Object outerToken = VoiceToMusicHook.beginSuppression(true, outerMsg, false);
        try {
            assertSame(outerMsg, VoiceToMusicHook.currentSuppressionTarget());
            assertTrue(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), outerMsg));

            Object innerToken = VoiceToMusicHook.beginSuppression(true, innerMsg, false);
            try {
                assertSame(innerMsg, VoiceToMusicHook.currentSuppressionTarget());
                assertTrue(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), innerMsg));
                assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), outerMsg));
            } finally {
                VoiceToMusicHook.endSuppression(innerToken);
            }

            assertSame(outerMsg, VoiceToMusicHook.currentSuppressionTarget());
            assertTrue(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), outerMsg));
            assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), innerMsg));
        } finally {
            VoiceToMusicHook.endSuppression(outerToken);
        }

        assertNull(VoiceToMusicHook.currentSuppressionTarget());
    }

    @Test
    public void viewOnceAndTtlVoiceMessagesAreNeverSuppressed() {
        assertFalse(VoiceToMusicHook.isProtectedTtl(false, 0, 0));
        assertTrue(VoiceToMusicHook.isProtectedTtl(true, 0, 0));
        assertTrue(VoiceToMusicHook.isProtectedTtl(false, 30, 0));
        assertTrue(VoiceToMusicHook.isProtectedTtl(false, Integer.MAX_VALUE, 0));
        assertTrue(VoiceToMusicHook.isProtectedTtl(false, 0, Integer.MAX_VALUE));

        Object secretVoice = new Object();
        Object token = VoiceToMusicHook.beginSuppression(true, secretVoice, true);
        try {
            assertNull(token);
            assertNull(VoiceToMusicHook.currentSuppressionTarget());
            assertFalse(VoiceToMusicHook.shouldSuppressVoice(true, VoiceToMusicHook.currentSuppressionTarget(), secretVoice));
        } finally {
            VoiceToMusicHook.endSuppression(token);
        }
        assertNull(VoiceToMusicHook.currentSuppressionTarget());
    }

    @Test
    public void disabledFeatureNeverSuppresses() {
        Object voiceMsg = new Object();
        Object token = VoiceToMusicHook.beginSuppression(false, voiceMsg, false);
        try {
            assertNull(token);
            assertNull(VoiceToMusicHook.currentSuppressionTarget());
            assertFalse(VoiceToMusicHook.shouldSuppressVoice(false, voiceMsg, voiceMsg));
        } finally {
            VoiceToMusicHook.endSuppression(token);
        }
    }
}
