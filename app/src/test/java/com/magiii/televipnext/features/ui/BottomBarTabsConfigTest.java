package com.magiii.televipnext.features.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BottomBarTabsConfigTest {

    @Test
    public void migrateLegacySlot2PrioritizesHideOverNews() {
        assertEquals(BottomBarTabsConfig.SLOT2_AUTO,
                BottomBarTabsConfig.migrateLegacySlot2(false, false));
        assertEquals(BottomBarTabsConfig.SLOT2_NEWS,
                BottomBarTabsConfig.migrateLegacySlot2(false, true));
        assertEquals(BottomBarTabsConfig.SLOT2_HIDE,
                BottomBarTabsConfig.migrateLegacySlot2(true, false));
        assertEquals(BottomBarTabsConfig.SLOT2_HIDE,
                BottomBarTabsConfig.migrateLegacySlot2(true, true));
    }

    @Test
    public void migrateLegacySlot3MapsBooleanToAutoOrHide() {
        assertEquals(BottomBarTabsConfig.SLOT3_AUTO,
                BottomBarTabsConfig.migrateLegacySlot3(false));
        assertEquals(BottomBarTabsConfig.SLOT3_HIDE,
                BottomBarTabsConfig.migrateLegacySlot3(true));
    }

    @Test
    public void sanitizeClampsOutOfRangeValuesToAuto() {
        assertEquals(BottomBarTabsConfig.SLOT2_AUTO, BottomBarTabsConfig.sanitizeSlot2Mode(-1));
        assertEquals(BottomBarTabsConfig.SLOT2_CONTACTS, BottomBarTabsConfig.sanitizeSlot2Mode(1));
        assertEquals(BottomBarTabsConfig.SLOT2_NEWS, BottomBarTabsConfig.sanitizeSlot2Mode(2));
        assertEquals(BottomBarTabsConfig.SLOT2_HIDE, BottomBarTabsConfig.sanitizeSlot2Mode(3));
        assertEquals(BottomBarTabsConfig.SLOT2_AUTO, BottomBarTabsConfig.sanitizeSlot2Mode(99));

        assertEquals(BottomBarTabsConfig.SLOT3_AUTO, BottomBarTabsConfig.sanitizeSlot3Mode(-5));
        assertEquals(BottomBarTabsConfig.SLOT3_SETTINGS, BottomBarTabsConfig.sanitizeSlot3Mode(1));
        assertEquals(BottomBarTabsConfig.SLOT3_CALLS, BottomBarTabsConfig.sanitizeSlot3Mode(2));
        assertEquals(BottomBarTabsConfig.SLOT3_HIDE, BottomBarTabsConfig.sanitizeSlot3Mode(3));
        assertEquals(BottomBarTabsConfig.SLOT3_AUTO, BottomBarTabsConfig.sanitizeSlot3Mode(4));
    }

    @Test
    public void configFlagsAndOverflowSafetyNetReflectSlotStates() {
        BottomBarTabsConfig.Config def = new BottomBarTabsConfig.Config(
                BottomBarTabsConfig.SLOT2_AUTO, BottomBarTabsConfig.SLOT3_AUTO, false);
        assertFalse(def.isCustomized());
        assertFalse(def.isAnyTabHidden());
        assertFalse(def.isHideEntireBar());
        assertFalse(def.shouldEnsureSettingsInOverflow());

        BottomBarTabsConfig.Config newsAndCalls = new BottomBarTabsConfig.Config(
                BottomBarTabsConfig.SLOT2_NEWS, BottomBarTabsConfig.SLOT3_CALLS, false);
        assertTrue(newsAndCalls.isCustomized());
        assertFalse(newsAndCalls.isAnyTabHidden());
        assertFalse(newsAndCalls.isHideEntireBar());
        assertTrue(newsAndCalls.shouldEnsureSettingsInOverflow());

        BottomBarTabsConfig.Config settingsOnly = new BottomBarTabsConfig.Config(
                BottomBarTabsConfig.SLOT2_CONTACTS, BottomBarTabsConfig.SLOT3_SETTINGS, false);
        assertTrue(settingsOnly.isCustomized());
        assertFalse(settingsOnly.shouldEnsureSettingsInOverflow());

        BottomBarTabsConfig.Config partialHidden = new BottomBarTabsConfig.Config(
                BottomBarTabsConfig.SLOT2_HIDE, BottomBarTabsConfig.SLOT3_HIDE, false);
        assertTrue(partialHidden.isAnyTabHidden());
        assertFalse(partialHidden.isHideEntireBar());
        assertTrue(partialHidden.shouldEnsureSettingsInOverflow());

        BottomBarTabsConfig.Config allHidden = new BottomBarTabsConfig.Config(
                BottomBarTabsConfig.SLOT2_HIDE, BottomBarTabsConfig.SLOT3_HIDE, true);
        assertTrue(allHidden.isAnyTabHidden());
        assertTrue(allHidden.isHideEntireBar());
        assertTrue(allHidden.shouldEnsureSettingsInOverflow());
    }

    @Test
    public void formatSummaryLabelMatchesDefaultCustomAndHiddenStates() {
        assertEquals("Default", BottomBarTabsConfig.formatSummaryLabel(
                new BottomBarTabsConfig.Config(0, 0, false), "Default", "Custom", "Hidden"));
        assertEquals("Custom", BottomBarTabsConfig.formatSummaryLabel(
                new BottomBarTabsConfig.Config(BottomBarTabsConfig.SLOT2_NEWS, 0, false), "Default", "Custom", "Hidden"));
        assertEquals("Custom", BottomBarTabsConfig.formatSummaryLabel(
                new BottomBarTabsConfig.Config(BottomBarTabsConfig.SLOT2_HIDE, 0, false), "Default", "Custom", "Hidden"));
        assertEquals("Hidden", BottomBarTabsConfig.formatSummaryLabel(
                new BottomBarTabsConfig.Config(BottomBarTabsConfig.SLOT2_HIDE, BottomBarTabsConfig.SLOT3_HIDE, true),
                "Default", "Custom", "Hidden"));
    }
}
