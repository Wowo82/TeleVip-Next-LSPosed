package com.magiii.televipnext.Configs;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.language.Keys;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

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
    public void nativeEquivalentItemRemainsToggleableInDefaultAndExperimentalModes() {
        ConfigManager.setAllowNativeClientFeatures(false);
        final int[] runCount = {0};
        ConfigItem item = new ConfigItem(ConfigItem.SWITCH, "HidePhone", true, () -> runCount[0]++);
        NativeFeatureTarget target = NativeFeatureTarget.fragment("com.example.NativeScreen").build();
        item.setNativeTarget(target);

        assertFalse(ConfigManager.isAllowNativeClientFeatures());
        assertTrue(item.hasNativeEquivalent());
        assertFalse(item.isNativeBuiltIn());
        assertTrue(item.isEnable());

        item.run();
        assertEquals(1, runCount[0]);

        item.setEnable(false);
        assertFalse(item.isEnable());
        item.setEnable(true);
        assertTrue(item.isEnable());

        ConfigManager.setAllowNativeClientFeatures(true);
        assertTrue(ConfigManager.isAllowNativeClientFeatures());
        assertTrue(item.hasNativeEquivalent());
        assertFalse(item.isNativeBuiltIn());
        assertTrue(item.isEnable());

        item.run();
        assertEquals(2, runCount[0]);
    }

    @Test
    public void expandableChildrenStayActiveWhilePreservingNativeEquivalentMetadata() {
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

        assertFalse(parent.isAllSwitchChildrenNative());
        assertTrue(parent.hasAllSwitchChildrenNativeEquivalent());
        assertNull(parent.getUnifiedNativeChildrenTarget());
        assertNotNull(parent.getUnifiedNativeEquivalentChildrenTarget());
        assertEquals(2, parent.getActiveSwitchChildCount());
        assertEquals(1, parent.getEnabledActiveSwitchChildCount());
        parent.syncEnableFromChildren();
        assertTrue(parent.isEnable());
    }

    @Test
    public void registryHasAnyForClientMatchesClientsWithAndWithoutNativeFeatures() {
        ClientManager.Client[] noNativeClients = {
                ClientManager.Client.Telegram,
                ClientManager.Client.TelegramWeb,
                ClientManager.Client.TelegramBeta,
                ClientManager.Client.Nicegram,
                ClientManager.Client.XPlus,
                ClientManager.Client.Turrit
        };
        for (ClientManager.Client client : noNativeClients) {
            assertFalse("Expected no native features for " + client,
                    NativeFeatureRegistry.hasAnyForClient(client));
        }

        ClientManager.Client[] nativeClients = {
                ClientManager.Client.Nagram,
                ClientManager.Client.NagramXF,
                ClientManager.Client.Nekogram,
                ClientManager.Client.Momogram,
                ClientManager.Client.ExteraGram,
                ClientManager.Client.Cherrygram,
                ClientManager.Client.forkgram,
                ClientManager.Client.forkgramBeta,
                ClientManager.Client.ForkgramClassic,
                ClientManager.Client.TelegramPlus,
                ClientManager.Client.Telegraph,
                ClientManager.Client.iMe,
                ClientManager.Client.iMeWeb,
                ClientManager.Client.Mercurygram,
                ClientManager.Client.EntinyGram
        };
        for (ClientManager.Client client : nativeClients) {
            assertTrue("Expected native features for " + client,
                    NativeFeatureRegistry.hasAnyForClient(client));
        }
    }

    @Test
    public void disableTeleVipItemsForTargetDisablesAllItemsSharingNativeTarget() {
        NativeFeatureTarget sharedStories = NativeFeatureTarget.fragment("com.example.Stories").build();
        NativeFeatureTarget otherTarget = NativeFeatureTarget.fragment("com.example.Other").build();

        ConfigItem storyA = new ConfigItem(ConfigItem.SWITCH, Keys.HideStoriesChatList, true, null)
                .setNativeTarget(sharedStories);
        ConfigItem storyB = new ConfigItem(ConfigItem.SWITCH, Keys.HideStoriesRings, true, null)
                .setNativeTarget(sharedStories);
        ConfigItem unrelated = new ConfigItem(ConfigItem.SWITCH, Keys.HideTyping, true, null)
                .setNativeTarget(otherTarget);

        ConfigItem childA = new ConfigItem(ConfigItem.SWITCH, Keys.HideStoriesProfile, true, null)
                .setNativeTarget(sharedStories);
        ConfigItem childKeep = new ConfigItem(ConfigItem.SWITCH, Keys.HideOnline, true, null)
                .setNativeTarget(otherTarget);
        ConfigItem group = new ConfigItem(
                ConfigItem.EXPANDABLE_SWITCH, "GroupKey", Arrays.asList(childA, childKeep));
        group.syncEnableFromChildren();

        List<ConfigItem> roots = Arrays.asList(storyA, storyB, unrelated, group);
        Set<String> affected = ConfigManager.disableTeleVipItemsForTarget(roots, sharedStories);

        assertFalse(storyA.isEnable());
        assertFalse(storyB.isEnable());
        assertFalse(childA.isEnable());
        assertTrue(unrelated.isEnable());
        assertTrue(childKeep.isEnable());
        assertTrue(group.isEnable());

        assertTrue(affected.contains(Keys.HideStoriesChatList));
        assertTrue(affected.contains(Keys.HideStoriesRings));
        assertTrue(affected.contains(Keys.HideStoriesProfile));
        assertTrue(affected.contains("GroupKey"));
        assertFalse(affected.contains(Keys.HideTyping));
        assertFalse(affected.contains(Keys.HideOnline));
    }

    @Test
    public void reconcileMutualExclusionDisablesTeleVipDuplicateWhenNormalAndAllowsBothInExperimental() {
        NativeFeatureTarget nativeOnTarget = NativeFeatureTarget.fragment("com.example.On").build();
        NativeFeatureTarget nativeOffTarget = NativeFeatureTarget.fragment("com.example.Off").build();
        NativeFeatureTarget nativeUnknownTarget = NativeFeatureTarget.fragment("com.example.Unknown").build();

        ConfigItem conflictSwitch = new ConfigItem(ConfigItem.SWITCH, Keys.HideTyping, true, null)
                .setNativeTarget(nativeOnTarget);
        ConfigItem safeOffSwitch = new ConfigItem(ConfigItem.SWITCH, Keys.HideOnline, true, null)
                .setNativeTarget(nativeOffTarget);
        ConfigItem safeUnknownSwitch = new ConfigItem(ConfigItem.SWITCH, Keys.HideProxySponsor, true, null)
                .setNativeTarget(nativeUnknownTarget);
        final int[] phoneMode = {1};
        ConfigItem inlineConflict = new ConfigItem(ConfigItem.TEXT, Keys.HidePhone) {
            @Override
            public int getIntValue() {
                return phoneMode[0];
            }

            @Override
            public void setIntValue(int value) {
                phoneMode[0] = value;
            }
        }.setNativeTarget(nativeOnTarget);
        ConfigItem childConflict = new ConfigItem(ConfigItem.SWITCH, Keys.HideSeenPrivateChat, true, null)
                .setNativeTarget(nativeOnTarget);
        ConfigItem group = new ConfigItem(
                ConfigItem.EXPANDABLE_SWITCH, Keys.HideSeen, Collections.singletonList(childConflict));
        group.syncEnableFromChildren();

        List<ConfigItem> roots = Arrays.asList(
                conflictSwitch, safeOffSwitch, safeUnknownSwitch, inlineConflict, group);

        // Experimental ON: allow both TeleVip and native simultaneously (no auto-disable)
        ConfigManager.setAllowNativeClientFeatures(true);
        Set<String> experimentalDisabled = ConfigManager.reconcileMutualExclusion(roots, t ->
                t == nativeOnTarget ? Boolean.TRUE : (t == nativeOffTarget ? Boolean.FALSE : null));
        assertTrue(experimentalDisabled.isEmpty());
        assertTrue(conflictSwitch.isEnable());
        assertEquals(1, inlineConflict.getIntValue());
        assertTrue(childConflict.isEnable());
        assertTrue(group.isEnable());

        // Normal mode (Experimental OFF): auto-disable TeleVip duplicates where native is ON
        ConfigManager.setAllowNativeClientFeatures(false);
        Set<String> normalDisabled = ConfigManager.reconcileMutualExclusion(roots, t ->
                t == nativeOnTarget ? Boolean.TRUE : (t == nativeOffTarget ? Boolean.FALSE : null));
        assertFalse(conflictSwitch.isEnable());
        assertEquals(0, inlineConflict.getIntValue());
        assertFalse(childConflict.isEnable());
        assertFalse(group.isEnable());
        assertTrue(safeOffSwitch.isEnable());
        assertTrue(safeUnknownSwitch.isEnable());

        assertTrue(normalDisabled.contains(Keys.HideTyping));
        assertTrue(normalDisabled.contains(Keys.HidePhone));
        assertTrue(normalDisabled.contains(Keys.HideSeenPrivateChat));
        assertTrue(normalDisabled.contains(Keys.HideSeen));
        assertFalse(normalDisabled.contains(Keys.HideOnline));
        assertFalse(normalDisabled.contains(Keys.HideProxySponsor));
    }

    @Test
    public void nagramTargetsHaveAccurateDestinationsAndFallbacks() {
        String[] allNagramKeys = {
                Keys.HideSeenPrivateChat, Keys.HideSeenChannel, Keys.MarkReadAfterSend,
                Keys.HideTyping, Keys.HideStoryView, Keys.HideOnline,
                Keys.HidePhone, Keys.HideStoriesChatList, Keys.HideStoriesRings,
                Keys.HideStoriesProfile, Keys.DisableStoriesPosting, Keys.ShowMessageID,
                Keys.DownloadSpeed, Keys.UploadSpeed, Keys.HideNewChatButton,
                Keys.HideProxySponsor, Keys.ShowUserID, Keys.ShowTimeSeconds,
                Keys.DisableNumberRounding, Keys.AlwaysShowDownloads, Keys.DisableNextChannel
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

    @Test
    public void showUserIdClassifiesToggleableClientsAsNativeAndAutomaticClientsAsActive() {
        ClientManager.Client[] toggleableClients = {
                ClientManager.Client.Cherrygram,
                ClientManager.Client.ExteraGram,
                ClientManager.Client.Nagram,
                ClientManager.Client.NagramXF,
                ClientManager.Client.Nekogram,
                ClientManager.Client.Momogram,
                ClientManager.Client.iMe,
                ClientManager.Client.iMeWeb,
                ClientManager.Client.TelegramPlus,
                ClientManager.Client.EntinyGram
        };
        for (ClientManager.Client client : toggleableClients) {
            NativeFeatureTarget target = NativeFeatureRegistry.resolve(client, Keys.ShowUserID);
            assertNotNull("Expected toggleable ShowUserID registered for " + client, target);
            assertTrue("Expected jumpable ShowUserID target for " + client, target.isJumpable());
        }

        // Boolean-backed toggleable clients expose a full toggle NativeConfigBinding
        for (ClientManager.Client client : new ClientManager.Client[]{
                ClientManager.Client.Cherrygram,
                ClientManager.Client.Nagram,
                ClientManager.Client.NagramXF,
                ClientManager.Client.Momogram,
                ClientManager.Client.TelegramPlus
        }) {
            NativeFeatureTarget target = NativeFeatureRegistry.resolve(client, Keys.ShowUserID);
            assertNotNull("Expected NativeConfigBinding for " + client, target.nativeConfigBinding);
            assertTrue("Expected full toggle binding for " + client, target.nativeConfigBinding.supportsEnable());
        }

        // Multi-mode (int/enum) clients support read + quick-disable (tap-to-open when OFF)
        for (ClientManager.Client client : new ClientManager.Client[]{
                ClientManager.Client.ExteraGram,
                ClientManager.Client.Nekogram,
                ClientManager.Client.iMe,
                ClientManager.Client.iMeWeb,
                ClientManager.Client.EntinyGram
        }) {
            NativeFeatureTarget target = NativeFeatureRegistry.resolve(client, Keys.ShowUserID);
            assertNotNull("Expected NativeConfigBinding for multi-mode " + client, target.nativeConfigBinding);
            assertFalse("Expected quick-enable unsupported for multi-mode " + client, target.nativeConfigBinding.supportsEnable());
        }

        // Automatic / always-on clients and official Telegram stay active in TeleVip Next (not native-locked)
        ClientManager.Client[] activeClients = {
                ClientManager.Client.Telegram,
                ClientManager.Client.TelegramWeb,
                ClientManager.Client.TelegramBeta,
                ClientManager.Client.forkgram,
                ClientManager.Client.Nicegram,
                ClientManager.Client.Turrit,
                ClientManager.Client.Telegraph,
                ClientManager.Client.XPlus,
                ClientManager.Client.Mercurygram
        };
        for (ClientManager.Client client : activeClients) {
            assertNull("Expected ShowUserID active (not native-locked) for " + client,
                    NativeFeatureRegistry.resolve(client, Keys.ShowUserID));
        }
    }
}
