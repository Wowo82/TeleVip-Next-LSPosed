package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.language.Keys;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UiStyleTest {

    @Test
    public void fromIdResolvesKnownStylesAndDefaultsToClean() {
        assertEquals(UiStyle.CLEAN, UiStyle.fromId(0));
        assertEquals(UiStyle.LIQUID_GLASS, UiStyle.fromId(1));
        assertEquals(UiStyle.NEON_AURORA, UiStyle.fromId(2));
        assertEquals(UiStyle.CLEAN, UiStyle.fromId(-1));
        assertEquals(UiStyle.CLEAN, UiStyle.fromId(99));
    }

    @Test
    public void currentDefaultsToCleanWhenPreferencesUninitialized() {
        assertEquals(UiStyle.CLEAN, UiStyle.current());
    }

    @Test
    public void eachStyleExposesExpectedChromeBehaviorAndGeometryTokens() {
        assertEquals(Keys.UiStyleClean, UiStyle.CLEAN.labelKey);
        assertFalse(UiStyle.CLEAN.usesFloatingChrome());
        assertFalse(UiStyle.CLEAN.usesInsideSectionHeaders());
        assertFalse(UiStyle.CLEAN.usesSolidBadges());
        assertEquals(16f, UiStyle.CLEAN.cardRadiusDp(), 0.01f);
        assertEquals(18f, UiStyle.CLEAN.dialogRadiusDp(), 0.01f);
        assertEquals(24f, UiStyle.CLEAN.sheetTopRadiusDp(), 0.01f);
        assertEquals(10f, UiStyle.CLEAN.pillRadiusDp(), 0.01f);

        for (UiStyle expressive : new UiStyle[]{UiStyle.LIQUID_GLASS, UiStyle.NEON_AURORA}) {
            assertTrue(expressive.usesFloatingChrome());
            assertTrue(expressive.usesInsideSectionHeaders());
            assertTrue(expressive.usesSolidBadges());
            assertEquals(22f, expressive.cardRadiusDp(), 0.01f);
            assertEquals(24f, expressive.dialogRadiusDp(), 0.01f);
            assertEquals(28f, expressive.sheetTopRadiusDp(), 0.01f);
            assertEquals(16f, expressive.pillRadiusDp(), 0.01f);
        }
        assertEquals(Keys.UiStyleLiquidGlass, UiStyle.LIQUID_GLASS.labelKey);
        assertEquals(Keys.UiStyleNeonAurora, UiStyle.NEON_AURORA.labelKey);
    }
}
