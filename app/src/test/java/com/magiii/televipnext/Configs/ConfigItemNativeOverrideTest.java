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
