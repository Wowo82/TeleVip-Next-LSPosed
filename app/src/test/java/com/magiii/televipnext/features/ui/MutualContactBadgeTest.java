package com.magiii.televipnext.features.ui;

import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MutualContactBadgeTest {

    private static final class DummyUser {
        boolean mutual_contact;
        boolean self;
        boolean bot;
        boolean deleted;
        boolean support;
    }

    private static class NamedAndExtra {
        String originalAvatarRect;
        String anotherString;
    }

    private static class ObfuscatedSingle {
        static String IGNORED_STATIC;
        String F;
        int other;
    }

    private static class ObfuscatedSingleSubclass extends ObfuscatedSingle {
        boolean flag;
    }

    private static class ObfuscatedAmbiguous {
        String a;
        String b;
    }

    private static class CustomContainerBase extends FrameLayout {
        CustomContainerBase() {
            super(null);
        }

        @Override
        protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
            return super.drawChild(canvas, child, drawingTime);
        }
    }

    private static class CustomContainerAnonSubclass extends CustomContainerBase {
    }

    private static class BareFrameLayoutSubclass extends FrameLayout {
        BareFrameLayoutSubclass() {
            super(null);
        }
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
        // LTR: badge sits near right edge of avatar, within bounds
        float ltrX = MutualContactBadge.computeBadgeCenterX(30f, 150f, r, 1080f, false);
        assertEquals(30f + 150f - r * 0.85f, ltrX, 0.01f);

        // RTL: avatar near right edge -> badge sits near left edge of avatar
        float rtlX = MutualContactBadge.computeBadgeCenterX(900f, 150f, r, 1080f, true);
        assertEquals(900f + r * 0.85f, rtlX, 0.01f);

        // Clamped within canvas edges
        assertEquals(r + 1f, MutualContactBadge.computeBadgeCenterX(0f, 10f, r, 1080f, true), 0.01f);
        assertEquals(1080f - r - 1f, MutualContactBadge.computeBadgeCenterX(1000f, 200f, r, 1080f, false), 0.01f);

        // Top corner Y and clamping
        assertEquals(20f + r * 0.85f, MutualContactBadge.computeBadgeCenterY(20f, r, 200f), 0.01f);
        assertEquals(r + 1f, MutualContactBadge.computeBadgeCenterY(-30f, r, 200f), 0.01f);
    }

    @Test
    public void computeVisualAvatarBoundsAccountsForTranslationScaleAndPivot() {
        // Identity transform
        float[] id = MutualContactBadge.computeVisualAvatarBounds(
                24f, 18f, 126f, 126f, 0f, 0f, 1f, 1f, 63f, 63f);
        assertEquals(24f, id[0], 0.01f);
        assertEquals(18f, id[1], 0.01f);
        assertEquals(126f, id[2], 0.01f);
        assertEquals(126f, id[3], 0.01f);

        // Translation + center-pivot scale
        float[] scaled = MutualContactBadge.computeVisualAvatarBounds(
                20f, 10f, 100f, 100f, 12f, -4f, 0.5f, 0.5f, 50f, 50f);
        assertEquals(20f + 12f + 25f, scaled[0], 0.01f);
        assertEquals(10f - 4f + 25f, scaled[1], 0.01f);
        assertEquals(50f, scaled[2], 0.01f);
        assertEquals(50f, scaled[3], 0.01f);

        // Collapsed view (scale = 0) yields zero dimensions -> fails avatar size eligibility
        float[] collapsed = MutualContactBadge.computeVisualAvatarBounds(
                20f, 10f, 126f, 126f, 0f, 0f, 0f, 0f, 63f, 63f);
        assertEquals(0f, collapsed[2], 0.01f);
        assertEquals(0f, collapsed[3], 0.01f);
        assertFalse(MutualContactBadge.isEligibleAvatarSize(collapsed[2], collapsed[3], 3f));

        // Non-finite inputs safely default to identity
        float[] nanSafe = MutualContactBadge.computeVisualAvatarBounds(
                10f, 20f, 120f, 120f, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN);
        assertEquals(10f, nanSafe[0], 0.01f);
        assertEquals(20f, nanSafe[1], 0.01f);
        assertEquals(120f, nanSafe[2], 0.01f);
        assertEquals(120f, nanSafe[3], 0.01f);
    }

    @Test
    public void resolveAvatarOnRightHandlesFullRowAndTightChildViews() {
        // Full-row cell (e.g. DialogCell): determined by avatar horizontal placement
        assertFalse(MutualContactBadge.resolveAvatarOnRight(30f, 150f, 1080f, false));
        assertTrue(MutualContactBadge.resolveAvatarOnRight(900f, 150f, 1080f, true));

        // Tight child BackupImageView (boundsW ~= avatarW): uses parent layout direction
        assertFalse(MutualContactBadge.resolveAvatarOnRight(0f, 138f, 138f, false));
        assertTrue(MutualContactBadge.resolveAvatarOnRight(0f, 138f, 138f, true));

        // Unknown/zero bounds width falls back to parent RTL
        assertFalse(MutualContactBadge.resolveAvatarOnRight(0f, 138f, 0f, false));
        assertTrue(MutualContactBadge.resolveAvatarOnRight(0f, 138f, 0f, true));
    }

    @Test
    public void resolveOriginalDialogIdPreservesIdAcrossDisableStoriesHookOrder() {
        // Direct positive arg0 wins
        assertEquals(12345L, MutualContactBadge.resolveOriginalDialogId(12345L, 999L, 888L));
        // DisableStories zeroed arg0 and already cleared its ThreadLocal -> beforeHookId recovers it
        assertEquals(12345L, MutualContactBadge.resolveOriginalDialogId(0L, 12345L, null));
        // DisableStories ran before our beforeMethod -> fallback to DisableStories ThreadLocal
        assertEquals(12345L, MutualContactBadge.resolveOriginalDialogId(0L, null, 12345L));
        // Negative channel/group IDs are preserved as negative so caller skips non-users
        assertEquals(-100123L, MutualContactBadge.resolveOriginalDialogId(-100123L, null, null));
        assertEquals(-100123L, MutualContactBadge.resolveOriginalDialogId(0L, -100123L, null));
        // Missing everywhere -> 0
        assertEquals(0L, MutualContactBadge.resolveOriginalDialogId(0L, null, null));
    }

    @Test
    public void alphaHelpersCombineClampAndFilterInvisible() {
        assertEquals(1f, MutualContactBadge.combineAlpha(1f, 1f), 0.001f);
        assertEquals(0.25f, MutualContactBadge.combineAlpha(0.5f, 0.5f), 0.001f);
        assertEquals(0f, MutualContactBadge.combineAlpha(-0.5f, 1f), 0.001f);
        assertEquals(1f, MutualContactBadge.combineAlpha(2f, 3f), 0.001f);
        assertEquals(0f, MutualContactBadge.combineAlpha(Float.NaN, 1f), 0.001f);

        assertFalse(MutualContactBadge.isAlphaVisible(0f));
        assertFalse(MutualContactBadge.isAlphaVisible(0.01f));
        assertFalse(MutualContactBadge.isAlphaVisible(Float.NaN));
        assertTrue(MutualContactBadge.isAlphaVisible(0.05f));
        assertTrue(MutualContactBadge.isAlphaVisible(1f));

        assertEquals(0, MutualContactBadge.toPaintAlpha(0f));
        assertEquals(0, MutualContactBadge.toPaintAlpha(-1f));
        assertEquals(128, MutualContactBadge.toPaintAlpha(0.5f));
        assertEquals(255, MutualContactBadge.toPaintAlpha(1f));
        assertEquals(255, MutualContactBadge.toPaintAlpha(2f));
    }

    @Test
    public void findUniqueFieldOfTypeResolvesNamedOrSingleObfuscatedAndRejectsAmbiguous() {
        Field named = MutualContactBadge.findUniqueFieldOfType(
                NamedAndExtra.class, "originalAvatarRect", String.class);
        assertNotNull(named);
        assertEquals("originalAvatarRect", named.getName());

        Field single = MutualContactBadge.findUniqueFieldOfType(
                ObfuscatedSingle.class, "originalAvatarRect", String.class);
        assertNotNull(single);
        assertEquals("F", single.getName());

        Field inherited = MutualContactBadge.findUniqueFieldOfType(
                ObfuscatedSingleSubclass.class, "originalAvatarRect", String.class);
        assertNotNull(inherited);
        assertEquals("F", inherited.getName());

        Field ambiguous = MutualContactBadge.findUniqueFieldOfType(
                ObfuscatedAmbiguous.class, "originalAvatarRect", String.class);
        assertNull(ambiguous);
    }

    @Test
    public void findNonFrameworkMethodFindsDeclaredOrInheritedAndSkipsAndroidViewGroup() {
        Method direct = MutualContactBadge.findNonFrameworkMethod(
                CustomContainerBase.class, "drawChild", Canvas.class, View.class, long.class);
        assertNotNull(direct);
        assertEquals(CustomContainerBase.class, direct.getDeclaringClass());

        // Anonymous/named subclasses of ChatAvatarContainer must still find ChatAvatarContainer.drawChild
        Method viaSub = MutualContactBadge.findNonFrameworkMethod(
                CustomContainerAnonSubclass.class, "drawChild", Canvas.class, View.class, long.class);
        assertNotNull(viaSub);
        assertEquals(CustomContainerBase.class, viaSub.getDeclaringClass());

        // Must NEVER walk up and return android.view.ViewGroup.dispatchDraw or ViewGroup.drawChild
        assertNull(MutualContactBadge.findNonFrameworkMethod(
                BareFrameLayoutSubclass.class, "dispatchDraw", Canvas.class));
        assertNull(MutualContactBadge.findNonFrameworkMethod(
                BareFrameLayoutSubclass.class, "drawChild", Canvas.class, View.class, long.class));
        assertNull(MutualContactBadge.findNonFrameworkMethod(
                ViewGroup.class, "dispatchDraw", Canvas.class));
    }
}
