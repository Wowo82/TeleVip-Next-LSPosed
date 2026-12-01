package com.magiii.televipnext.settings.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GlassBottomSheetTest {

    @Test
    public void computeScrimAlphaFollowsSheetTranslation() {
        assertEquals(122, GlassBottomSheet.computeScrimAlpha(122, 0f, 1000f));
        assertEquals(122, GlassBottomSheet.computeScrimAlpha(122, -40f, 1000f));
        assertEquals(61, GlassBottomSheet.computeScrimAlpha(122, 500f, 1000f));
        assertEquals(0, GlassBottomSheet.computeScrimAlpha(122, 1000f, 1000f));
        assertEquals(0, GlassBottomSheet.computeScrimAlpha(122, 1200f, 1000f));
        assertEquals(0, GlassBottomSheet.computeScrimAlpha(122, 100f, 0f));
        assertEquals(0, GlassBottomSheet.computeScrimAlpha(0, 0f, 1000f));
    }

    @Test
    public void shouldDismissOnReleaseRespectsDistanceAndVelocityThresholds() {
        float density = 3.0f; // 12dp = 36px, 140dp = 420px, 650dp/s = 1950px/s

        // Tall sheet (1600px): 28% = 448px -> capped at 140dp (420px)
        assertTrue(GlassBottomSheet.shouldDismissOnRelease(420f, 0f, 1600f, density));
        assertFalse(GlassBottomSheet.shouldDismissOnRelease(419f, 0f, 1600f, density));

        // Short sheet (600px): 28% = 168px (< 420px)
        assertTrue(GlassBottomSheet.shouldDismissOnRelease(168f, 0f, 600f, density));
        assertFalse(GlassBottomSheet.shouldDismissOnRelease(167f, 0f, 600f, density));

        // Fast downward fling requires >= 12dp downward travel first
        assertTrue(GlassBottomSheet.shouldDismissOnRelease(36f, 1950f, 1600f, density));
        assertFalse(GlassBottomSheet.shouldDismissOnRelease(35f, 2500f, 1600f, density));

        // Upward or slow small drag should snap back
        assertFalse(GlassBottomSheet.shouldDismissOnRelease(120f, -2500f, 1600f, density));
        assertFalse(GlassBottomSheet.shouldDismissOnRelease(0f, 3000f, 1600f, density));
    }

    @Test
    public void computeDismissDurationClampsCleanly() {
        // Very fast fling on small remaining distance clamps to 120ms
        assertEquals(120L, GlassBottomSheet.computeDismissDurationMs(200f, 4000f));
        // Slower fling on large remaining distance clamps to 220ms
        assertEquals(220L, GlassBottomSheet.computeDismissDurationMs(900f, 1500f));
        // Mid-range stays proportional
        assertEquals(160L, GlassBottomSheet.computeDismissDurationMs(320f, 2000f));
        // Non-positive remaining distance or non-positive velocity returns deterministic defaults
        assertEquals(120L, GlassBottomSheet.computeDismissDurationMs(0f, 1000f));
        assertEquals(180L, GlassBottomSheet.computeDismissDurationMs(300f, 0f));
    }
}
