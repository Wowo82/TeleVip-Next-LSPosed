package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.language.Keys;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChristmasThemeTest {

    @Test
    public void isChristmasSeason_matchesDec1ThroughJan5() {
        assertFalse(ChristmasTheme.isChristmasSeason(11, 30));
        assertTrue(ChristmasTheme.isChristmasSeason(12, 1));
        assertTrue(ChristmasTheme.isChristmasSeason(12, 5));
        assertTrue(ChristmasTheme.isChristmasSeason(12, 25));
        assertTrue(ChristmasTheme.isChristmasSeason(12, 31));
        assertTrue(ChristmasTheme.isChristmasSeason(1, 1));
        assertTrue(ChristmasTheme.isChristmasSeason(1, 5));
        assertFalse(ChristmasTheme.isChristmasSeason(1, 6));
        assertFalse(ChristmasTheme.isChristmasSeason(7, 15));
    }

    @Test
    public void isActive_respectsModeOverridesAndAutoWindow() {
        assertTrue(ChristmasTheme.isActive(ChristmasTheme.MODE_AUTO, 12, 24));
        assertFalse(ChristmasTheme.isActive(ChristmasTheme.MODE_AUTO, 6, 15));

        assertTrue(ChristmasTheme.isActive(ChristmasTheme.MODE_ON, 6, 15));
        assertTrue(ChristmasTheme.isActive(ChristmasTheme.MODE_ON, 12, 25));

        assertFalse(ChristmasTheme.isActive(ChristmasTheme.MODE_OFF, 12, 25));
        assertFalse(ChristmasTheme.isActive(ChristmasTheme.MODE_OFF, 1, 1));
    }

    @Test
    public void clampModeAndLabels_fallBackSafelyToAuto() {
        assertEquals(ChristmasTheme.MODE_AUTO, ChristmasTheme.clampMode(-1));
        assertEquals(ChristmasTheme.MODE_AUTO, ChristmasTheme.clampMode(99));
        assertEquals(Keys.ChristmasModeAuto, ChristmasTheme.getModeLabelKey(ChristmasTheme.MODE_AUTO));
        assertEquals(Keys.ChristmasModeOn, ChristmasTheme.getModeLabelKey(ChristmasTheme.MODE_ON));
        assertEquals(Keys.ChristmasModeOff, ChristmasTheme.getModeLabelKey(ChristmasTheme.MODE_OFF));
    }
}
