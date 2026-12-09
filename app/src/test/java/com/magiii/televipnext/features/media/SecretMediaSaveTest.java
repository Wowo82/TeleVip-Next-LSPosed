package com.magiii.televipnext.features.media;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SecretMediaSaveTest {

    @SuppressWarnings("unused")
    private static class FakeMedia {
        int ttl_seconds;
    }

    @SuppressWarnings("unused")
    private static class FakeMessage {
        int ttl;
        FakeMedia media;
    }

    @SuppressWarnings("unused")
    private static class FakeMessageObjectBoth {
        boolean isSecret() { return false; }
        boolean isSecretMedia() { return true; }
    }

    @SuppressWarnings("unused")
    private static class FakeMessageObjectMerged {
        boolean l4() { return true; }
    }

    @Test
    public void clearsBothLegacyTtlAndModernMediaTtlSecondsWhenSaveEnabled() {
        FakeMessage msg = new FakeMessage();
        msg.ttl = 10;
        msg.media = new FakeMedia();
        msg.media.ttl_seconds = 30;

        assertTrue(SecretMediaSave.clearSecretTtlWithNames(msg, "ttl", "media", "ttl_seconds", true, false));
        assertEquals(0, msg.ttl);
        assertEquals(0, msg.media.ttl_seconds);

        // Modern timed photo: message.ttl == 0, only media.ttl_seconds > 0
        msg.ttl = 0;
        msg.media.ttl_seconds = 15;
        assertTrue(SecretMediaSave.clearSecretTtlWithNames(msg, "ttl", "media", "ttl_seconds", true, false));
        assertEquals(0, msg.media.ttl_seconds);
    }

    @Test
    public void preventOnlyClearsViewOnceTtlWithoutTouchingTimedCountdown() {
        FakeMessage timed = new FakeMessage();
        timed.ttl = 0;
        timed.media = new FakeMedia();
        timed.media.ttl_seconds = 10;

        assertFalse(SecretMediaSave.clearSecretTtlWithNames(timed, "ttl", "media", "ttl_seconds", false, true));
        assertEquals(10, timed.media.ttl_seconds);

        FakeMessage viewOnce = new FakeMessage();
        viewOnce.ttl = 0;
        viewOnce.media = new FakeMedia();
        viewOnce.media.ttl_seconds = SecretMediaSave.VIEW_ONCE_TTL;

        assertTrue(SecretMediaSave.clearSecretTtlWithNames(viewOnce, "ttl", "media", "ttl_seconds", false, true));
        assertEquals(0, viewOnce.media.ttl_seconds);
    }

    @Test
    public void clearSecretTtlHandlesNullAndZeroSafely() {
        assertFalse(SecretMediaSave.clearSecretTtlWithNames(null, "ttl", "media", "ttl_seconds", true, true));

        FakeMessage clean = new FakeMessage();
        clean.ttl = 0;
        clean.media = null;
        assertFalse(SecretMediaSave.clearSecretTtlWithNames(clean, "ttl", "media", "ttl_seconds", true, true));
        assertFalse(SecretMediaSave.clearSecretTtlWithNames(clean, "ttl", "media", "ttl_seconds", false, false));
    }

    @Test
    public void findSecretZeroArgMethodsDeduplicatesSameNameAndFindsDistinctOverloads() {
        List<Method> both = SecretMediaSave.findSecretZeroArgMethods(
                FakeMessageObjectBoth.class, "isSecret", "isSecretMedia");
        assertEquals(2, both.size());

        List<Method> merged = SecretMediaSave.findSecretZeroArgMethods(
                FakeMessageObjectMerged.class, "l4", "l4");
        assertEquals(1, merged.size());
        assertEquals("l4", merged.get(0).getName());

        assertTrue(SecretMediaSave.findSecretZeroArgMethods(null, "isSecret").isEmpty());
    }
}
