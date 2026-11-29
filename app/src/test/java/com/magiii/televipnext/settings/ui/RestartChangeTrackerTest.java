package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.NativeFeatureTarget;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RestartChangeTrackerTest {

    @After
    public void tearDown() {
        ConfigManager.setAllowNativeClientFeatures(false);
    }

    @Test
    public void detectsRestartRequiredSwitchChangesAndReverts() {
        ConfigItem restartSwitch = new ConfigItem(ConfigItem.SWITCH, "HideOnline", true, false, null);
        ConfigItem liveSwitch = new ConfigItem(ConfigItem.SWITCH, "HideTyping", false, false, null);
        List<ConfigItem> items = Arrays.asList(restartSwitch, liveSwitch);

        RestartChangeTracker tracker = new RestartChangeTracker();
        tracker.captureBaseline(items);

        assertFalse(tracker.hasPendingChanges(items));

        // Toggling a non-restart setting does not trigger restart prompt
        liveSwitch.setEnable(true);
        assertFalse(tracker.hasPendingChanges(items));

        // Toggling a restart-required setting triggers pending change
        restartSwitch.setEnable(true);
        assertTrue(tracker.hasPendingChanges(items));

        // Reverting back to initial state clears pending change
        restartSwitch.setEnable(false);
        assertFalse(tracker.hasPendingChanges(items));
    }

    @Test
    public void tracksExpandableChildChangesAndSurvivesConfigReload() {
        ConfigItem childRestart = new ConfigItem(ConfigItem.SWITCH, "ChildRestart", true, false, null);
        ConfigItem childLive = new ConfigItem(ConfigItem.SWITCH, "ChildLive", false, true, null);
        ConfigItem expandable = new ConfigItem(
                ConfigItem.EXPANDABLE_SWITCH,
                "ParentGroup",
                Arrays.asList(childRestart, childLive));
        List<ConfigItem> initialItems = Collections.singletonList(expandable);

        RestartChangeTracker tracker = new RestartChangeTracker();
        tracker.captureBaseline(initialItems);
        assertFalse(tracker.hasPendingChanges(initialItems));

        childRestart.setEnable(true);
        assertTrue(tracker.hasPendingChanges(initialItems));

        // Fresh ConfigItem instances simulating ConfigManager.load() still match by key
        ConfigItem reloadedChildRestart = new ConfigItem(ConfigItem.SWITCH, "ChildRestart", true, true, null);
        ConfigItem reloadedChildLive = new ConfigItem(ConfigItem.SWITCH, "ChildLive", false, true, null);
        ConfigItem reloadedExpandable = new ConfigItem(
                ConfigItem.EXPANDABLE_SWITCH,
                "ParentGroup",
                Arrays.asList(reloadedChildRestart, reloadedChildLive));
        assertTrue(tracker.hasPendingChanges(Collections.singletonList(reloadedExpandable)));

        reloadedChildRestart.setEnable(false);
        assertFalse(tracker.hasPendingChanges(Collections.singletonList(reloadedExpandable)));
    }

    @Test
    public void ignoresNativeLockedRestartRequiredItems() {
        ConfigManager.setAllowNativeClientFeatures(false);
        NativeFeatureTarget target = NativeFeatureTarget.fragment("com.example.NativeScreen").build();
        ConfigItem nativeRestart = new ConfigItem(ConfigItem.SWITCH, "HidePhone", true, true, null)
                .setNativeTarget(target);
        List<ConfigItem> items = Collections.singletonList(nativeRestart);

        RestartChangeTracker tracker = new RestartChangeTracker();
        tracker.captureBaseline(items);

        // Even though underlying preference was true while locked (isEnable() == false),
        // locked native item must not report pending changes.
        assertFalse(tracker.hasPendingChanges(items));

        // Unlocking experimental mode reveals the underlying true state vs captured false baseline
        ConfigManager.setAllowNativeClientFeatures(true);
        assertTrue(tracker.hasPendingChanges(items));
    }
}
