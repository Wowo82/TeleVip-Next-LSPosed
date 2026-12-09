package com.magiii.televipnext.features.media;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EnableSavingStoriesTest {

    static class FakeStoryItem {
        Object media;
    }

    static class FakeTL_storyItemDeleted extends FakeStoryItem {
    }

    static class FakeTL_storyItemSkipped extends FakeStoryItem {
    }

    @Test
    public void isSaveableStoryItemRejectsNullDeletedSkippedAndMissingMedia() {
        assertFalse(EnableSavingStories.isSaveableStoryItem(null, "media"));

        FakeTL_storyItemDeleted deleted = new FakeTL_storyItemDeleted();
        deleted.media = new Object();
        assertFalse(EnableSavingStories.isSaveableStoryItem(deleted, "media"));

        FakeTL_storyItemSkipped skipped = new FakeTL_storyItemSkipped();
        skipped.media = new Object();
        assertFalse(EnableSavingStories.isSaveableStoryItem(skipped, "media"));

        FakeStoryItem noMedia = new FakeStoryItem();
        assertFalse(EnableSavingStories.isSaveableStoryItem(noMedia, "media"));

        FakeStoryItem withMedia = new FakeStoryItem();
        withMedia.media = new Object();
        assertTrue(EnableSavingStories.isSaveableStoryItem(withMedia, "media"));

        // Falls open when media field name is absent on custom/unmapped story subtype
        assertTrue(EnableSavingStories.isSaveableStoryItem(noMedia, "nonexistentField"));
    }

    @Test
    public void menuScopeIsActiveDuringMenuAndPausedDuringStealthItem() {
        assertFalse(EnableSavingStories.isScopeActiveForTesting());

        EnableSavingStories.enterSaveMenuScope();
        assertTrue(EnableSavingStories.isScopeActiveForTesting());

        EnableSavingStories.enterStealthItemScope();
        assertFalse(EnableSavingStories.isScopeActiveForTesting());

        EnableSavingStories.exitStealthItemScope();
        assertTrue(EnableSavingStories.isScopeActiveForTesting());

        EnableSavingStories.exitSaveMenuScope();
        assertFalse(EnableSavingStories.isScopeActiveForTesting());

        // Extra exits never underflow
        EnableSavingStories.exitSaveMenuScope();
        EnableSavingStories.exitStealthItemScope();
        assertFalse(EnableSavingStories.isScopeActiveForTesting());
    }
}
