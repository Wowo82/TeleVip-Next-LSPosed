package com.magiii.televipnext.features.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MutualContactBadgeTest {

    private static final class DummyUser {
        long id;
        boolean mutual_contact;
        boolean self;
        boolean bot;
        boolean deleted;
        boolean support;
    }

    @Test
    public void isMutualContactRequiresMutualTrueAndExcludesSpecialAccounts() {
        assertFalse(MutualContactBadge.isMutualContact(null));

        DummyUser user = new DummyUser();
        assertFalse(MutualContactBadge.isMutualContact(user));

        user.mutual_contact = true;
        assertTrue(MutualContactBadge.isMutualContact(user));

        user.self = true;
        assertFalse(MutualContactBadge.isMutualContact(user));
        user.self = false;

        user.bot = true;
        assertFalse(MutualContactBadge.isMutualContact(user));
        user.bot = false;

        user.deleted = true;
        assertFalse(MutualContactBadge.isMutualContact(user));
        user.deleted = false;

        user.support = true;
        assertFalse(MutualContactBadge.isMutualContact(user));
        user.support = false;

        assertTrue(MutualContactBadge.isMutualContact(user));
    }

    @Test
    public void resolveIntervalMsMapsPickerValuesAndClampsInvalidIndexes() {
        assertEquals(0L, MutualContactBadge.resolveIntervalMs(0));
        assertEquals(Long.MAX_VALUE, MutualContactBadge.resolveIntervalMs(1));
        assertEquals(0L, MutualContactBadge.resolveIntervalMs(-1));
        assertEquals(0L, MutualContactBadge.resolveIntervalMs(2));
    }

    @Test
    public void cachedMutualContactHoldsResultUntilIntervalExpires() {
        MutualContactBadge.clearCache();
        DummyUser user = new DummyUser();
        user.mutual_contact = true;

        assertTrue(MutualContactBadge.isMutualContactCached(user, 5_000L, 1_000L));
        user.mutual_contact = false;
        assertTrue(MutualContactBadge.isMutualContactCached(user, 5_000L, 2_000L));
        assertFalse(MutualContactBadge.isMutualContactCached(user, 5_000L, 6_000L));
        assertFalse(MutualContactBadge.isMutualContactCached(user, 5_000L, 7_000L));

        MutualContactBadge.clearCache();
        user.mutual_contact = true;
        assertTrue(MutualContactBadge.isMutualContactCached(user, Long.MAX_VALUE, 8_000L));
        user.mutual_contact = false;
        assertTrue(MutualContactBadge.isMutualContactCached(user, Long.MAX_VALUE, 9_000L));

        user.mutual_contact = true;
        assertTrue(MutualContactBadge.isMutualContactCached(user, 0L, 10_000L));
        user.mutual_contact = false;
        assertFalse(MutualContactBadge.isMutualContactCached(user, 0L, 11_000L));
    }

    @Test
    public void cachedMutualContactUsesUserIdAcrossDifferentUserObjects() {
        MutualContactBadge.clearCache();
        DummyUser first = new DummyUser();
        first.id = 42L;
        first.mutual_contact = true;
        DummyUser replacement = new DummyUser();
        replacement.id = 42L;
        replacement.mutual_contact = false;

        assertTrue(MutualContactBadge.isMutualContactCached(first, Long.MAX_VALUE, 1_000L));
        assertTrue(MutualContactBadge.isMutualContactCached(replacement, Long.MAX_VALUE, 2_000L));

        MutualContactBadge.clearCache();
        assertFalse(MutualContactBadge.isMutualContactCached(replacement, Long.MAX_VALUE, 3_000L));
    }

    @Test
    public void cachedMutualContactSeparatesAccounts() {
        MutualContactBadge.clearCache();
        DummyUser user = new DummyUser();
        user.id = 7L;
        user.mutual_contact = true;

        assertTrue(MutualContactBadge.isMutualContactCached(user, Long.MAX_VALUE, 1_000L, 0));
        user.mutual_contact = false;
        assertTrue(MutualContactBadge.isMutualContactCached(user, Long.MAX_VALUE, 2_000L, 0));
        assertFalse(MutualContactBadge.isMutualContactCached(user, Long.MAX_VALUE, 3_000L, 1));
    }

    @Test
    public void isEligibleAvatarSizeAcceptsStandardSquareAvatarsOnly() {
        assertFalse(MutualContactBadge.isEligibleAvatarSize(150f, 150f, 0f));
        assertFalse(MutualContactBadge.isEligibleAvatarSize(150f, 150f, -1f));

        // 36dp boundary (chat header compact avatar) and 50dp/64dp list avatars within [36..72]
        assertTrue(MutualContactBadge.isEligibleAvatarSize(108f, 108f, 3f));
        assertTrue(MutualContactBadge.isEligibleAvatarSize(150f, 150f, 3f));
        assertTrue(MutualContactBadge.isEligibleAvatarSize(120f, 120f, 3f));
        assertTrue(MutualContactBadge.isEligibleAvatarSize(192f, 192f, 3f));

        // Too small (24dp icon / reaction / inline avatar)
        assertFalse(MutualContactBadge.isEligibleAvatarSize(72f, 72f, 3f));
        // Too large (80dp)
        assertFalse(MutualContactBadge.isEligibleAvatarSize(240f, 240f, 3f));
        // Non-square container
        assertFalse(MutualContactBadge.isEligibleAvatarSize(200f, 150f, 3f));
    }

    @Test
    public void computeBadgeDiameterDpScalesCompactHeaderVsListAvatars() {
        assertEquals(14.5f, MutualContactBadge.computeBadgeDiameterDp(42f), 0.01f);
        assertEquals(14.5f, MutualContactBadge.computeBadgeDiameterDp(44f), 0.01f);
        assertEquals(16f, MutualContactBadge.computeBadgeDiameterDp(46f), 0.01f);
        assertEquals(16f, MutualContactBadge.computeBadgeDiameterDp(54f), 0.01f);
    }

    @Test
    public void computeBadgeCenterClampsAndMirrorsForRtl() {
        float r = 24f;
        // LTR: badge sits fully inside the right edge of the avatar
        float ltrX = MutualContactBadge.computeBadgeCenterX(30f, 150f, r, 1080f, false);
        assertEquals(30f + 150f - r, ltrX, 0.01f);

        // RTL: avatar near right edge -> badge sits fully inside the left edge
        float rtlX = MutualContactBadge.computeBadgeCenterX(900f, 150f, r, 1080f, true);
        assertEquals(900f + r, rtlX, 0.01f);

        // Clamped within canvas edges
        assertEquals(r + 1f, MutualContactBadge.computeBadgeCenterX(0f, 10f, r, 1080f, true), 0.01f);
        assertEquals(1080f - r - 1f, MutualContactBadge.computeBadgeCenterX(1000f, 200f, r, 1080f, false), 0.01f);

        // Top corner Y and clamping
        assertEquals(20f + r, MutualContactBadge.computeBadgeCenterY(20f, r, 200f), 0.01f);
        assertEquals(r + 1f, MutualContactBadge.computeBadgeCenterY(-30f, r, 200f), 0.01f);
    }
}
