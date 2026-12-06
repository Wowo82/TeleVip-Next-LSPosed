package com.magiii.televipnext.features.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HideBottomBarTabsTest {

    @Test
    public void resolveTabLayout_usesStandardIndicesWhenNoSettingsSlideOrFeedFirst() {
        HideBottomBarTabs.TabLayout layout = HideBottomBarTabs.resolveTabLayout(5, false, false, 4, 2, 3);

        assertEquals(-1, layout.idxSettingsSlide);
        assertEquals(0, layout.idxChats);
        assertEquals(1, layout.idxContacts);
        assertEquals(2, layout.idxSettings);
        assertEquals(3, layout.idxCalls);
        assertEquals(4, layout.idxProfile);
        assertEquals(5, layout.idxFeed);
        assertEquals(0, layout.posChats);
        assertEquals(1, layout.posContacts);
        assertEquals(2, layout.posCallsOrSettings);
        assertEquals(3, layout.posProfile);
        assertEquals(4, layout.tabsCount);
        assertFalse(layout.feedFirstLayout);
        assertFalse(layout.nagramSettingsSlide);
    }

    @Test
    public void resolveTabLayout_usesFeedFirstLayoutWhenFeedFlagPresent() {
        HideBottomBarTabs.TabLayout layout = HideBottomBarTabs.resolveTabLayout(6, true, false, 4, 2, 3);

        assertEquals(-1, layout.idxSettingsSlide);
        assertEquals(0, layout.idxChats);
        assertEquals(1, layout.idxFeed);
        assertEquals(2, layout.idxContacts);
        assertEquals(3, layout.idxSettings);
        assertEquals(4, layout.idxCalls);
        assertEquals(5, layout.idxProfile);
        assertEquals(0, layout.posChats);
        assertEquals(1, layout.posContacts);
        assertEquals(2, layout.posCallsOrSettings);
        assertEquals(3, layout.posProfile);
        assertEquals(4, layout.tabsCount);
        assertTrue(layout.feedFirstLayout);
        assertFalse(layout.nagramSettingsSlide);
    }

    @Test
    public void resolveTabLayout_keepsStandardIndicesForNagramWithoutSidebarSettings() {
        HideBottomBarTabs.TabLayout layout = HideBottomBarTabs.resolveTabLayout(5, false, true, 4, 2, 3);

        assertEquals(-1, layout.idxSettingsSlide);
        assertEquals(0, layout.idxChats);
        assertEquals(1, layout.idxContacts);
        assertEquals(2, layout.idxSettings);
        assertEquals(3, layout.idxCalls);
        assertEquals(4, layout.idxProfile);
        assertEquals(5, layout.idxFeed);
        assertEquals(0, layout.posChats);
        assertEquals(1, layout.posContacts);
        assertEquals(2, layout.posCallsOrSettings);
        assertEquals(3, layout.posProfile);
        assertEquals(4, layout.tabsCount);
        assertFalse(layout.feedFirstLayout);
        assertFalse(layout.nagramSettingsSlide);
    }

    @Test
    public void resolveTabLayout_shiftsIndicesForNagramSidebarSettingsLayout() {
        HideBottomBarTabs.TabLayout layout = HideBottomBarTabs.resolveTabLayout(6, false, true, 4, 2, 3);

        assertEquals(0, layout.idxSettingsSlide);
        assertEquals(1, layout.idxChats);
        assertEquals(2, layout.idxContacts);
        assertEquals(3, layout.idxSettings);
        assertEquals(4, layout.idxCalls);
        assertEquals(5, layout.idxProfile);
        assertEquals(-1, layout.idxFeed);
        assertEquals(1, layout.posChats);
        assertEquals(2, layout.posContacts);
        assertEquals(3, layout.posCallsOrSettings);
        assertEquals(4, layout.posProfile);
        assertEquals(5, layout.tabsCount);
        assertFalse(layout.feedFirstLayout);
        assertTrue(layout.nagramSettingsSlide);
    }

    @Test
    public void resolveDynamicPositions_placesNewsOnLeftAndChatsAtOneOnTelegram1341() {
        HideBottomBarTabs.TabLayout base = HideBottomBarTabs.resolveTabLayout(6, true, false, 4, 2, 3);
        HideBottomBarTabs.TabLayout updated = HideBottomBarTabs.resolveDynamicPositions(base, 1, 0, 2, 3);

        assertEquals(1, updated.posChats);
        assertEquals(0, updated.posContacts);
        assertEquals(2, updated.posCallsOrSettings);
        assertEquals(3, updated.posProfile);
        assertEquals(4, updated.tabsCount);
    }

    @Test
    public void resolveDynamicPositions_keepsChatsAtZeroWhenNewsDisabled() {
        HideBottomBarTabs.TabLayout base = HideBottomBarTabs.resolveTabLayout(6, true, false, 4, 2, 3);
        HideBottomBarTabs.TabLayout updated = HideBottomBarTabs.resolveDynamicPositions(base, 0, 1, 2, 3);

        assertEquals(0, updated.posChats);
        assertEquals(1, updated.posContacts);
        assertEquals(2, updated.posCallsOrSettings);
        assertEquals(3, updated.posProfile);
    }

    @Test
    public void resolveDynamicPositions_rejectsConflictingOrOutOfBoundsPositions() {
        HideBottomBarTabs.TabLayout base = HideBottomBarTabs.resolveTabLayout(6, true, false, 4, 2, 3);

        HideBottomBarTabs.TabLayout conflict = HideBottomBarTabs.resolveDynamicPositions(base, 1, 1, 2, 3);
        assertEquals(base.posChats, conflict.posChats);
        assertEquals(base.posContacts, conflict.posContacts);

        HideBottomBarTabs.TabLayout conflictSettings = HideBottomBarTabs.resolveDynamicPositions(base, 2, 0, 2, 3);
        assertEquals(base.posChats, conflictSettings.posChats);
        assertEquals(base.posCallsOrSettings, conflictSettings.posCallsOrSettings);

        HideBottomBarTabs.TabLayout conflictProfile = HideBottomBarTabs.resolveDynamicPositions(base, 3, 0, 2, 3);
        assertEquals(base.posChats, conflictProfile.posChats);
        assertEquals(base.posProfile, conflictProfile.posProfile);

        HideBottomBarTabs.TabLayout oob = HideBottomBarTabs.resolveDynamicPositions(base, -1, 0, 2, 4);
        assertEquals(base.posChats, oob.posChats);
        assertEquals(base.posProfile, oob.posProfile);
    }

    @Test
    public void fallbackSettingsLabel_usesLocalizedLabelOrDefaultsToSettings() {
        assertEquals("Налаштування", HideBottomBarTabs.fallbackSettingsLabel("Налаштування"));
        assertEquals("Cài đặt", HideBottomBarTabs.fallbackSettingsLabel("  Cài đặt  "));
        assertEquals("Settings", HideBottomBarTabs.fallbackSettingsLabel(null));
        assertEquals("Settings", HideBottomBarTabs.fallbackSettingsLabel(""));
        assertEquals("Settings", HideBottomBarTabs.fallbackSettingsLabel("   "));
    }

    @Test
    public void isSettingsMenuLabel_matchesLocalizedSettingsLabelCaseInsensitively() {
        assertTrue(HideBottomBarTabs.isSettingsMenuLabel("Налаштування", "Налаштування"));
        assertTrue(HideBottomBarTabs.isSettingsMenuLabel("Налаштування", "  налаштування "));
        assertFalse(HideBottomBarTabs.isSettingsMenuLabel("Налаштування", "Settings"));
        assertFalse(HideBottomBarTabs.isSettingsMenuLabel("Налаштування", "Контактики"));
        assertTrue(HideBottomBarTabs.isSettingsMenuLabel(null, "Settings"));
        assertFalse(HideBottomBarTabs.isSettingsMenuLabel("Settings", null));
        assertFalse(HideBottomBarTabs.isSettingsMenuLabel("Settings", "   "));
    }
}
