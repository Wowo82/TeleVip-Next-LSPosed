package com.magiii.televipnext.Configs;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.language.Keys;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConfigItemNativeOverrideTest {

    @After
    public void tearDown() {
        ConfigManager.setAllowNativeClientFeatures(false);
    }

    @Test
    public void lockedNativeItemSuppressesStateUntilExperimentalUnlocked() {
        ConfigManager.setAllowNativeClientFeatures(false);
        final int[] runCount = {0};
        ConfigItem item = new ConfigItem(ConfigItem.SWITCH, "HidePhone", true, () -> runCount[0]++);
        NativeFeatureTarget target = NativeFeatureTarget.fragment("com.example.NativeScreen").build();
        item.setNativeTarget(target);

        assertFalse(ConfigManager.isAllowNativeClientFeatures());
        assertTrue(item.hasNativeEquivalent());
        assertTrue(item.isNativeBuiltIn());
        assertFalse(item.isEnable());

        item.setEnable(false);
        item.run();
        assertEquals(0, runCount[0]);

        ConfigManager.setAllowNativeClientFeatures(true);
        assertTrue(ConfigManager.isAllowNativeClientFeatures());
        assertTrue(item.hasNativeEquivalent());
        assertFalse(item.isNativeBuiltIn());
        assertTrue(item.isEnable());

        item.run();
        assertEquals(1, runCount[0]);

        item.setEnable(false);
        assertFalse(item.isEnable());
        item.setEnable(true);
        assertTrue(item.isEnable());

        ConfigManager.setAllowNativeClientFeatures(false);
        assertTrue(item.isNativeBuiltIn());
        assertFalse(item.isEnable());
        item.run();
        assertEquals(1, runCount[0]);
    }

    @Test
    public void expandableChildrenRespectExperimentalOverride() {
        ConfigManager.setAllowNativeClientFeatures(false);
        NativeFeatureTarget target = NativeFeatureTarget.fragment("com.example.NativeTabs").build();

        ConfigItem childEnabled = new ConfigItem(ConfigItem.SWITCH, "HideBottomTabContacts", true, null)
                .setNativeTarget(target);
        ConfigItem childDisabled = new ConfigItem(ConfigItem.SWITCH, "HideBottomTabProfile", false, null)
                .setNativeTarget(target);
        ConfigItem parent = new ConfigItem(
                ConfigItem.EXPANDABLE_SWITCH,
                "HideBottomBarTabs",
                Arrays.asList(childEnabled, childDisabled));

        assertTrue(parent.isAllSwitchChildrenNative());
        assertTrue(parent.hasAllSwitchChildrenNativeEquivalent());
        assertNotNull(parent.getUnifiedNativeChildrenTarget());
        assertNotNull(parent.getUnifiedNativeEquivalentChildrenTarget());
        assertEquals(0, parent.getActiveSwitchChildCount());
        assertFalse(parent.isEnable());

        ConfigManager.setAllowNativeClientFeatures(true);
        parent.syncEnableFromChildren();

        assertFalse(parent.isAllSwitchChildrenNative());
        assertTrue(parent.hasAllSwitchChildrenNativeEquivalent());
        assertNull(parent.getUnifiedNativeChildrenTarget());
        assertNotNull(parent.getUnifiedNativeEquivalentChildrenTarget());
        assertEquals(2, parent.getActiveSwitchChildCount());
        assertEquals(1, parent.getEnabledActiveSwitchChildCount());
        assertTrue(parent.isEnable());

        ConfigManager.setAllowNativeClientFeatures(false);
        parent.syncEnableFromChildren();

        assertTrue(parent.isAllSwitchChildrenNative());
        assertTrue(parent.hasAllSwitchChildrenNativeEquivalent());
        assertNotNull(parent.getUnifiedNativeEquivalentChildrenTarget());
        assertNotNull(parent.getUnifiedNativeChildrenTarget());
        assertEquals(0, parent.getActiveSwitchChildCount());
        assertFalse(parent.isEnable());
    }

    @Test
    public void nagramTargetsHaveAccurateDestinationsAndFallbacks() {
        String[] allNagramKeys = {
                Keys.HideSeenPrivateChat, Keys.HideSeenChannel, Keys.MarkReadAfterSend,
                Keys.HideTyping, Keys.HideStoryView, Keys.HideOnline,
                Keys.HidePhone, Keys.HideStoriesChatList, Keys.HideStoriesRings,
                Keys.HideStoriesProfile, Keys.DisableStoriesPosting, Keys.ShowMessageID,
                Keys.DownloadSpeed, Keys.UploadSpeed, Keys.HideNewChatButton,
                Keys.HideProxySponsor, Keys.ShowTimeSeconds, Keys.DisableNumberRounding,
                Keys.AlwaysShowDownloads, Keys.DisableNextChannel
        };
        for (String key : allNagramKeys) {
            assertNotNull("Expected Nagram target for " + key,
                    NativeFeatureRegistry.resolve(ClientManager.Client.Nagram, key));
        }

        NativeFeatureTarget sponsorTarget = NativeFeatureRegistry.resolve(
                ClientManager.Client.Nagram, Keys.HideProxySponsor);
        assertEquals("tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity", sponsorTarget.targetClassName);
        assertEquals("Nagram > Experimental", sponsorTarget.sectionHint);

        NativeFeatureTarget markReadTarget = NativeFeatureRegistry.resolve(
                ClientManager.Client.Nagram, Keys.MarkReadAfterSend);
        assertEquals("MarkReadAfterAction", markReadTarget.rowStringResKeys[0]);
        assertEquals("Nagram > Experimental > Ghost Mode", markReadTarget.sectionHint);
        assertTrue(Arrays.asList(markReadTarget.fallbackClassNames)
                .contains("tw.nekomimi.nekogram.settings.NekoGhostModeActivity"));
    }

    @Test
    public void nagramXfMarksOnlyLocalPremiumAsNative() {
        assertNotNull(NativeFeatureRegistry.resolve(ClientManager.Client.NagramXF, Keys.LocalPremiumStatus));
        assertNull(NativeFeatureRegistry.resolve(ClientManager.Client.NagramXF, Keys.CustomDefaultFolder));
        assertNull(NativeFeatureRegistry.resolve(ClientManager.Client.NagramXF, Keys.TelegramPremium));
    }

    @Test
    public void entinyGramMarksNativeDuplicatesAndKeepsExclusiveFeaturesActive() {
        String[] nativeKeys = {
                Keys.HideSeenPrivateChat, Keys.HideSeenChannel,
                Keys.ShowDeletedPrivate, Keys.HideUpdateApp,
                Keys.LocalPremiumStatus, Keys.RemovesContentSaving,
                Keys.HideBottomBarTabs, Keys.AlwaysShowDownloads
        };
        for (String key : nativeKeys) {
            NativeFeatureTarget target = NativeFeatureRegistry.resolve(ClientManager.Client.EntinyGram, key);
            assertNotNull("Expected entinyGram target for " + key, target);
            assertEquals(NativeFeatureTarget.LaunchMode.ENTINY_REGISTRY, target.launchMode);
            assertNotNull(target.fallbackTarget);
        }

        String[] exclusiveKeys = {
                Keys.ShowMediaFileSize, Keys.ShowMessageID,
                Keys.DisableChannelSwipeBack, Keys.DisableProfileSwipeBack,
                Keys.DisableNextChannel, Keys.AlwaysShowProxy, Keys.Calendar,
                Keys.SayWhereCopyCameFrom, Keys.FixTLError,
                Keys.CustomDefaultFolder
        };
        for (String key : exclusiveKeys) {
            assertNull("Expected TeleVip-exclusive feature active for " + key,
                    NativeFeatureRegistry.resolve(ClientManager.Client.EntinyGram, key));
        }
    }
}
