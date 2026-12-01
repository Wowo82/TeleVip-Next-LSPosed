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
}
