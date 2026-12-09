package com.magiii.televipnext.Configs;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.NativeFeatureTarget.NativeScrollMode;
import com.magiii.televipnext.language.Keys;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Centralized client matrix mapping (Client, TeleVip featureKey) -> NativeFeatureTarget.
 * Only strictly free, user-facing, full native equivalents are registered here.
 */
public final class NativeFeatureRegistry {

    private static final String EXTERA_CONFIG = "com.exteragram.messenger.ExteraConfig";
    private static final String NEKO_CONFIG = "tw.nekomimi.nekogram.NekoConfig";
    private static final String NA_CONFIG = "xyz.nextalone.nagram.NaConfig";
    private static final String AYU_GHOST_CONFIG = "com.radolyn.ayugram.AyuGhostConfig";
    private static final String MOMO_CONFIG = "moe.hx030.momogram.MomoConfig";
    private static final String INU_CONFIG = "desu.inugram.InuConfig";
    private static final String ENTINY_SETTINGS_ROOT = "desu.inugram.ui.settings.InuSettingsActivity";
    private static final String ACCOUNT_INSTANCE = "org.telegram.messenger.AccountInstance";

    private static final Map<ClientManager.Client, Map<String, NativeFeatureTarget>> REGISTRY =
            new EnumMap<>(ClientManager.Client.class);

    static {
        registerCherrygram();
        registerExteraGram();
        registerNagram();
        registerNagramXF();
        registerNekogram();
        registerMomogram();
        registerForkgramFamily();
        registerTelegraph();
        registerIMeFamily();
        registerMercurygram();
        registerEntinyGram();
        registerPlusMessenger();
        // Official Telegram, Nicegram (legacy HidePhoneNumber toggle does not affect Telegram 13.x SettingsActivity#setInfo),
        // Turrit, XPlus, and unlisted forks have 0 native entries.
        for (Map.Entry<ClientManager.Client, Map<String, NativeFeatureTarget>> entry : REGISTRY.entrySet()) {
            entry.setValue(Collections.unmodifiableMap(entry.getValue()));
        }
    }

    private NativeFeatureRegistry() {}

    /**
     * Returns the NativeFeatureTarget if the given TeleVip feature key is natively built into the client,
     * or null if TeleVip Next should keep the option enabled and hook-active.
     */
    public static NativeFeatureTarget resolve(ClientManager.Client client, String featureKey) {
        if (client == null || featureKey == null) return null;
        Map<String, NativeFeatureTarget> map = REGISTRY.get(client);
        return map != null ? map.get(featureKey) : null;
    }

    public static boolean hasAnyForClient(ClientManager.Client client) {
        if (client == null) return false;
        Map<String, NativeFeatureTarget> map = REGISTRY.get(client);
        return map != null && !map.isEmpty();
    }

    static Map<ClientManager.Client, Map<String, NativeFeatureTarget>> allEntries() {
        return Collections.unmodifiableMap(REGISTRY);
    }

    private static void put(ClientManager.Client client, String key, NativeFeatureTarget target) {
        Map<String, NativeFeatureTarget> map = REGISTRY.get(client);
        if (map == null) {
            map = new HashMap<>();
            REGISTRY.put(client, map);
        }
        map.put(key, target);
    }

    private static void putAll(ClientManager.Client client, NativeFeatureTarget target, String... keys) {
        for (String key : keys) {
            put(client, key, target);
        }
    }

    private static void registerShared(Map<String, NativeFeatureTarget> map, ClientManager.Client... clients) {
        Map<String, NativeFeatureTarget> readOnly = Collections.unmodifiableMap(map);
        for (ClientManager.Client client : clients) {
            REGISTRY.put(client, readOnly);
        }
    }

    // =========================================================================
    // 1. Cherrygram (uz.unnarsx.cherrygram)
    // =========================================================================
    private static void registerCherrygram() {
        final ClientManager.Client c = ClientManager.Client.Cherrygram;
        final String general = "uz.unnarsx.cherrygram.preferences.GeneralPreferencesEntry";
        final String chats = "uz.unnarsx.cherrygram.preferences.ChatsPreferencesEntry";
        final String msgProf = "uz.unnarsx.cherrygram.preferences.MessagesAndProfilesPreferencesEntry";
        final String mainTabs = "uz.unnarsx.cherrygram.preferences.tabs.MainTabsPreferencesEntry";

        put(c, Keys.HidePhone, NativeFeatureTarget.fragment(msgProf)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "hidePhoneNumber")
                .texts("Hide phone numbers")
                .hint("Cherrygram > Messages & Profiles")
                .nativeConfig(NativeConfigBinding.cherrygramDelegate(NativeMappingKeys.CG_HIDE_PHONE))
                .build());

        NativeFeatureTarget cgStories = NativeFeatureTarget.fragment(general)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "hideStories")
                .texts("Hide Stories (locally)", "Hide Stories")
                .hint("Cherrygram > General")
                .nativeConfig(NativeConfigBinding.cherrygramDelegate(NativeMappingKeys.CG_HIDE_STORIES))
                .build();
        putAll(c, cgStories,
                Keys.HideStoriesChatList,
                Keys.HideStoriesRings,
                Keys.HideStoriesProfile,
                Keys.DisableStoriesPosting);

        put(c, Keys.DownloadSpeed, NativeFeatureTarget.fragment(general)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "downloadSpeedBoost")
                .texts("Download speed boost")
                .hint("Cherrygram > General")
                .build());

        put(c, Keys.UploadSpeed, NativeFeatureTarget.fragment(general)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "uploadSpeedBoost")
                .texts("Upload speed boost")
                .hint("Cherrygram > General")
                .nativeConfig(NativeConfigBinding.cherrygramDelegate(NativeMappingKeys.CG_UPLOAD_SPEED))
                .build());

        NativeFeatureTarget cgTabs = NativeFeatureTarget.fragment(mainTabs)
                .texts("Bottom tabs organizer")
                .hint("Cherrygram > Bottom tabs organizer")
                .build();
        putAll(c, cgTabs,
                Keys.HideBottomBarTabs,
                Keys.HideBottomTabContacts,
                Keys.HideBottomTabSettingsCalls,
                Keys.HideBottomTabProfile);

        put(c, Keys.ShowUserID, NativeFeatureTarget.fragment(msgProf)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "showIdDc")
                .texts("Show ID and DC in profile")
                .hint("Cherrygram > Messages & Profiles")
                .nativeConfig(NativeConfigBinding.cherrygramDelegate(NativeMappingKeys.CG_SHOW_ID_DC))
                .build());

        put(c, Keys.ShowTimeSeconds, NativeFeatureTarget.fragment(msgProf)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "showSeconds")
                .texts("Format time with seconds")
                .hint("Cherrygram > Messages & Profiles")
                .nativeConfig(NativeConfigBinding.cherrygramDelegate(NativeMappingKeys.CG_SHOW_SECONDS))
                .build());

        put(c, Keys.DisableNextChannel, NativeFeatureTarget.fragment(chats)
                .nativeScroll(NativeScrollMode.CHERRYGRAM_SLUG, "swipeToNext")
                .texts("Disable transition to the next channel", "Disable swipe to next")
                .hint("Cherrygram > Chats")
                .nativeConfig(NativeConfigBinding.cherrygramDelegate(NativeMappingKeys.CG_DISABLE_SWIPE_TO_NEXT))
                .build());
    }

    // =========================================================================
    // 2. ExteraGram (com.exteragram.messenger)
    // =========================================================================
    private static void registerExteraGram() {
        final ClientManager.Client c = ClientManager.Client.ExteraGram;
        final String general = "com.exteragram.messenger.preferences.GeneralPreferencesActivity";
        final String chats = "com.exteragram.messenger.preferences.chats.ChatsPreferencesActivity";
        final String appearance = "com.exteragram.messenger.preferences.appearance.AppearancePreferencesActivity";

        put(c, Keys.HidePhone, extera("hidePhoneNumber", general,
                "HidePhoneNumber", "Hide Phone Number", "exteraGram > General",
                exteraBool("getHidePhoneNumber", "setHidePhoneNumber")));

        NativeFeatureTarget exteraStories = extera("hideStories", appearance,
                "HideStories", "Hide Stories", "exteraGram > Appearance",
                exteraBool("getHideStories", "setHideStories"));
        putAll(c, exteraStories,
                Keys.HideStoriesChatList,
                Keys.HideStoriesRings,
                Keys.HideStoriesProfile,
                Keys.DisableStoriesPosting);

        put(c, Keys.DownloadSpeed, extera("downloadSpeedBoost", general,
                "DownloadSpeedBoost", "Download Speed Boost", "exteraGram > General"));

        put(c, Keys.UploadSpeed, extera("uploadSpeedBoost", general,
                "UploadSpeedBoost", "Upload Speed Boost", "exteraGram > General",
                exteraBool("getUploadSpeedBoost", "setUploadSpeedBoost")));

        put(c, Keys.HideNewChatButton, extera("hideFloatingButton", appearance,
                "HideFloatingButton", "Hide Floating Button", "exteraGram > Appearance",
                exteraBool("getHideFloatingButton", "setHideFloatingButton")));

        put(c, Keys.ShowUserID, extera("showIdAndDc", general,
                "ShowIdAndDc", "Show ID and DC", "exteraGram > General",
                NativeConfigBinding.staticIntDisable(EXTERA_CONFIG, "getShowIdAndDc", "setShowIdAndDc", 0)));

        put(c, Keys.ShowTimeSeconds, extera("formatTimeWithSeconds", general,
                "FormatTimeWithSeconds", "Format Time with Seconds", "exteraGram > General",
                exteraBool("getFormatTimeWithSeconds", "setFormatTimeWithSeconds")));

        put(c, Keys.DisableNumberRounding, extera("disableNumberRounding", general,
                "DisableNumberRounding", "Disable Number Rounding", "exteraGram > General",
                exteraBool("getDisableNumberRounding", "setDisableNumberRounding")));

        put(c, Keys.DisableNextChannel, extera("quickTransitions", chats,
                "QuickTransitions", "Quick Swipe Transition", "exteraGram > Chats",
                exteraBool("getQuickTransitionForChannels", "setQuickTransitionForChannels").inverted()));
    }

    private static NativeConfigBinding exteraBool(String getter, String setter) {
        return NativeConfigBinding.staticAccessor(EXTERA_CONFIG, getter, setter);
    }

    private static NativeFeatureTarget extera(
            String alias, String fallbackFragment, String resKey, String fallbackText, String hint) {
        return extera(alias, fallbackFragment, resKey, fallbackText, hint, null);
    }

    private static NativeFeatureTarget extera(
            String alias, String fallbackFragment, String resKey, String fallbackText,
            String hint, NativeConfigBinding binding) {
        NativeFeatureTarget directFallback = NativeFeatureTarget.fragment(fallbackFragment)
                .resKeys(resKey)
                .texts(fallbackText)
                .hint(hint)
                .nativeConfig(binding)
                .build();
        return NativeFeatureTarget.exteraRegistry(alias)
                .resKeys(resKey)
                .texts(fallbackText)
                .hint(hint)
                .fallback(directFallback)
                .nativeConfig(binding)
                .build();
    }

    // =========================================================================
    // 3. Nagram (xyz.nextalone.nagram)
    // =========================================================================
    private static NativeFeatureTarget nagramGhost(
            String prefKey, String cacheKey, boolean inverted, String[] resKeys, String... texts) {
        NativeConfigBinding binding = NativeConfigBinding.sharedPrefsBool("nkmrcfg", prefKey, true)
                .withStaticCache(cacheKey);
        if (inverted) {
            binding = binding.inverted();
        }
        return NativeFeatureTarget.fragment("tw.nekomimi.nekogram.settings.GhostModeActivity")
                .fallbackClasses("tw.nekomimi.nekogram.settings.NekoGhostModeActivity")
                .nativeScroll(NativeScrollMode.NEKO_SCROLL_TO_ROW, prefKey)
                .resKeys(resKeys)
                .texts(texts)
                .hint("Nagram > Experimental > Ghost Mode")
                .nativeConfig(binding)
                .build();
    }

    private static NativeFeatureTarget nagramNeko(
            String fragment, String key, String text, String hint) {
        return nekoRow(fragment, key, text, hint, NEKO_CONFIG);
    }

    private static NativeFeatureTarget nagramNa(
            String fragment, String key, String text, String hint) {
        return nekoRow(fragment, key, text, hint, NA_CONFIG);
    }

    private static NativeFeatureTarget nekoRow(
            String fragment, String key, String text, String hint, String configClass) {
        return NativeFeatureTarget.fragment(fragment)
                .nativeScroll(NativeScrollMode.NEKO_SCROLL_TO_ROW, key)
                .resKeys(key)
                .texts(text)
                .hint(hint)
                .nativeConfig(NativeConfigBinding.nekoConfigItem(configClass, key))
                .build();
    }

    private static void registerNagram() {
        final ClientManager.Client c = ClientManager.Client.Nagram;
        final String general = "tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity";
        final String chat = "tw.nekomimi.nekogram.settings.NekoChatSettingsActivity";
        final String experimental = "tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity";

        putAll(c, nagramGhost(
                "sendReadMessagePackets",
                NativeMappingKeys.NAGRAM_SEND_READ_MESSAGE_PACKETS,
                true,
                new String[]{"DontReadMessages", "DontSendReadMessagePackets"},
                "Don't Read Messages", "Do Not Mark Messages as Read", "Don't read messages"),
                Keys.HideSeenPrivateChat, Keys.HideSeenChannel);

        put(c, Keys.MarkReadAfterSend, nagramGhost(
                "markReadAfterSend",
                NativeMappingKeys.NAGRAM_MARK_READ_AFTER_SEND,
                false,
                new String[]{"MarkReadAfterAction", "MarkReadAfterSend"},
                "Mark as read after action", "Mark as Read After Sending", "Read on Interact", "Mark Read After Send"));

        put(c, Keys.HideTyping, nagramGhost(
                "sendUploadProgress",
                NativeMappingKeys.NAGRAM_SEND_UPLOAD_PROGRESS,
                true,
                new String[]{"DontSendUploadProgress"},
                "Disable Typing Indicator", "Don't Send Typing"));

        put(c, Keys.HideStoryView, nagramGhost(
                "sendReadStoryPackets",
                NativeMappingKeys.NAGRAM_SEND_READ_STORY_PACKETS,
                true,
                new String[]{"DontReadStories", "DontReadStoriesPackets"},
                "Do Not Mark Stories as Read", "Don't Read Stories"));

        put(c, Keys.HideOnline, nagramGhost(
                "sendOnlinePackets",
                NativeMappingKeys.NAGRAM_SEND_ONLINE_PACKETS,
                true,
                new String[]{"DontSendOnlinePackets"},
                "Disable Online Status", "Don't Send Online"));

        put(c, Keys.HidePhone, nagramNeko(general, "HidePhone", "Hide my phone number", "Nagram > General"));

        putAll(c, nagramNa(experimental, "DisableStories", "Disable Stories", "Nagram > Experimental"),
                Keys.HideStoriesChatList,
                Keys.HideStoriesRings,
                Keys.HideStoriesProfile,
                Keys.DisableStoriesPosting);

        put(c, Keys.ShowMessageID, nagramNa(chat, "ShowMessageID", "Show message ID", "Nagram > Chats"));

        putAll(c, nagramNeko(experimental, "enhancedFileLoader",
                "Enhance Upload and Download speed", "Nagram > Experimental"),
                Keys.DownloadSpeed, Keys.UploadSpeed);

        put(c, Keys.HideNewChatButton, nagramNa(general, "DisableDialogsFloatingButton",
                "Disable Dialogs Floating Button", "Nagram > General"));

        put(c, Keys.HideProxySponsor, nagramNeko(experimental, "HideProxySponsorChannel",
                "Hide proxy sponsor channel", "Nagram > Experimental"));

        put(c, Keys.ShowUserID, nagramNeko(general, "ShowIdAndDc",
                "Show ID / DC in Profile", "Nagram > General"));

        put(c, Keys.ShowTimeSeconds, nagramNeko(chat, "showSeconds",
                "Show timestamp in seconds", "Nagram > Chats"));

        put(c, Keys.DisableNumberRounding, nagramNeko(general, "DisableNumberRounding",
                "Disable number rounding", "Nagram > General"));

        put(c, Keys.AlwaysShowDownloads, nagramNa(general, "AlwaysShowDownloadIcon",
                "Always Show Download Icon", "Nagram > General"));

        put(c, Keys.DisableNextChannel, nagramNeko(chat, "disableSwipeToNextChannel",
                "Disable swipe to next channel", "Nagram > Chats"));
    }

    // =========================================================================
    // 4. NagramXF (fork.risin42.nagramx)
    // =========================================================================
    private static NativeFeatureTarget nxfGhost(
            String scrollKey, String getter, String setter, boolean inverted,
            String[] resKeys, String... texts) {
        NativeConfigBinding binding = NativeConfigBinding.accountStaticAccessor(
                AYU_GHOST_CONFIG, getter, setter);
        if (inverted) {
            binding = binding.inverted();
        }
        return NativeFeatureTarget.fragment("tw.nekomimi.nekogram.settings.GhostModeActivity")
                .nativeScroll(NativeScrollMode.NEKO_SCROLL_TO_ROW, scrollKey)
                .resKeys(resKeys)
                .texts(texts)
                .hint("Nagram X Fork > Ghost Mode")
                .nativeConfig(binding)
                .build();
    }

    private static void registerNagramXF() {
        final ClientManager.Client c = ClientManager.Client.NagramXF;
        final String general = "tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity";
        final String chat = "tw.nekomimi.nekogram.settings.NekoChatSettingsActivity";
        final String experimental = "tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity";
        final String appearance = "tw.nekomimi.nekogram.settings.NekoAppearanceSettingsActivity";
        final String ayuSpy = "tw.nekomimi.nekogram.settings.NekoAyuSpySettingsActivity";
        final String ayuMoments = "tw.nekomimi.nekogram.settings.NekoAyuMomentsSettingsActivity";
        final String mainTabs = "tw.nekomimi.nekogram.settings.MainTabsCustomizeActivity";

        putAll(c, nxfGhost("inv_sendReadMessagePackets",
                "isSendReadMessagePackets", "setSendReadMessagePackets", true,
                new String[]{"DontSendReadMessagePackets"}, "Don't Read Messages"),
                Keys.HideSeenPrivateChat, Keys.HideSeenChannel);

        put(c, Keys.MarkReadAfterSend, nxfGhost("MarkReadAfterSend",
                "isMarkReadAfterSend", "setMarkReadAfterSend", false,
                new String[]{"MarkReadAfterSend"}, "Read on Interact"));

        put(c, Keys.HideTyping, nxfGhost("inv_sendUploadProgress",
                "isSendUploadProgress", "setSendUploadProgress", true,
                new String[]{"DontSendUploadProgress"}, "Don't Send Typing"));

        put(c, Keys.HideStoryView, nxfGhost("inv_sendReadStoriesPackets",
                "isSendReadStoriesPackets", "setSendReadStoriesPackets", true,
                new String[]{"DontReadStoriesPackets"}, "Don't Read Stories"));

        put(c, Keys.HideOnline, nxfGhost("inv_sendOnlinePackets",
                "isSendOnlinePackets", "setSendOnlinePackets", true,
                new String[]{"DontSendOnlinePackets", "SendOfflinePacketAfterOnline"},
                "Don't Send Online", "Go Offline Automatically"));

        put(c, Keys.HidePhone, nagramNeko(general, "HidePhone",
                "Hide Phone Number", "Nagram X Fork > General"));

        putAll(c, nagramNa(experimental, "DisableStories",
                "Disable Stories", "Nagram X Fork > Experimental"),
                Keys.HideStoriesChatList,
                Keys.HideStoriesRings,
                Keys.HideStoriesProfile,
                Keys.DisableStoriesPosting);

        putAll(c, nagramNa(ayuSpy, "EnableSaveDeletedMessages",
                "Save Deleted Messages", "Nagram X Fork > AyuSpy"),
                Keys.ShowDeletedMessages,
                Keys.ShowDeletedPrivate,
                Keys.ShowDeletedGroups,
                Keys.ShowDeletedChannels);

        put(c, Keys.SaveEditsHistory, nagramNa(ayuSpy, "EnableSaveEditsHistory",
                "Save Edits History", "Nagram X Fork > AyuSpy"));

        put(c, Keys.MessageFilters, NativeFeatureTarget.fragment("tw.nekomimi.nekogram.filters.RegexFiltersSettingActivity")
                .fallbackClasses(ayuMoments)
                .nativeScroll(NativeScrollMode.NEKO_SCROLL_TO_ROW, "RegexFilters")
                .resKeys("RegexFilters", "RegexFiltersEnabled")
                .texts("Regex Filters", "Message Filters")
                .hint("Nagram X Fork > AyuMoments > Regex Filters")
                .nativeConfig(NativeConfigBinding.nekoConfigItem(NA_CONFIG, "RegexFilters"))
                .build());

        put(c, Keys.ShowMessageID, nagramNa(chat, "ShowMessageID",
                "Show Message ID", "Nagram X Fork > Chats"));

        put(c, Keys.DownloadSpeed, nagramNeko(experimental, "enhancedFileLoader",
                "Download Speed Boost", "Nagram X Fork > Experimental"));

        put(c, Keys.UploadSpeed, nagramNeko(experimental, "uploadBoost",
                "Upload Speed Boost", "Nagram X Fork > Experimental"));

        NativeFeatureTarget nxfTabs = NativeFeatureTarget.fragment(mainTabs)
                .nativeScroll(NativeScrollMode.NEKO_SCROLL_TO_ROW, "MainTabsDisplayMode")
                .resKeys("MainTabsDisplayMode", "MainTabsCustomize")
                .texts("Bottom Bar Display Mode", "Customize Bottom Tabs")
                .hint("Nagram X Fork > Customize Bottom Tabs")
                .build();
        putAll(c, nxfTabs,
                Keys.HideBottomBarTabs,
                Keys.HideBottomTabContacts,
                Keys.HideBottomTabSettingsCalls,
                Keys.HideBottomTabProfile);

        put(c, Keys.HideNewChatButton, nagramNa(appearance, "DisableDialogsFloatingButton",
                "Hide Floating Button", "Nagram X Fork > Appearance"));

        put(c, Keys.HideSponsoredAds, nagramNeko(ayuMoments, "DisableAds",
                "Disable ads", "Nagram X Fork > AyuMoments"));

        put(c, Keys.ShowUserID, nagramNeko(general, "ShowIdAndDc",
                "Show ID / DC in Profile", "Nagram X Fork > General"));

        put(c, Keys.ShowTimeSeconds, nagramNeko(chat, "showSeconds",
                "Show Timestamp in Seconds", "Nagram X Fork > Chats"));

        put(c, Keys.DisableNumberRounding, nagramNeko(general, "DisableNumberRounding",
                "Disable Number Rounding", "Nagram X Fork > General"));

        put(c, Keys.AlwaysShowDownloads, nagramNa(appearance, "AlwaysShowDownloadIcon",
                "Always Show Download Icon", "Nagram X Fork > Appearance"));

        put(c, Keys.LocalPremiumStatus, nagramNeko(ayuMoments, "localPremium",
                "Local Premium", "Nagram X Fork > AyuMoments"));

        put(c, Keys.DisableNextChannel, nagramNeko(chat, "disableSwipeToNextChannel",
                "Disable Swipe to Next Channel", "Nagram X Fork > Chats"));
    }

    // =========================================================================
    // 5. Nekogram (tw.nekomimi.nekogram)
    // =========================================================================
    private static void registerNekogram() {
        final ClientManager.Client c = ClientManager.Client.Nekogram;
        final String general = "tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity";
        final String appearance = "tw.nekomimi.nekogram.settings.NekoAppearanceSettingsActivity";
        final String chat = "tw.nekomimi.nekogram.settings.NekoChatSettingsActivity";
        final String experimental = "tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity";

        put(c, Keys.ShowUserID, NativeFeatureTarget.fragment(general)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "idType")
                .resKeys("IdType")
                .texts("ID Type", "Show ID and DC")
                .hint("Nekogram > General")
                .nativeConfig(NativeConfigBinding.sharedPrefsIntDisable("nekoconfig", "idType", 1, 0)
                        .withStaticCache(NativeMappingKeys.NEKO_ID_TYPE))
                .build());

        put(c, Keys.ShowTimeSeconds, NativeFeatureTarget.fragment(appearance)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "formatTimeWithSeconds")
                .resKeys("FormatTimeWithSeconds")
                .texts("Format time with seconds")
                .hint("Nekogram > Appearance")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("nekoconfig", "formatTimeWithSeconds", false)
                        .withStaticCache(NativeMappingKeys.NEKO_FORMAT_TIME_WITH_SECONDS))
                .build());

        put(c, Keys.DisableNumberRounding, NativeFeatureTarget.fragment(appearance)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "disableNumberRounding")
                .resKeys("DisableNumberRounding")
                .texts("Disable number rounding")
                .hint("Nekogram > Appearance")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("nekoconfig", "disableNumberRounding", false)
                        .withStaticCache(NativeMappingKeys.NEKO_DISABLE_NUMBER_ROUNDING))
                .build());

        put(c, Keys.HideStoriesChatList, NativeFeatureTarget.fragment(appearance)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "hideStories")
                .resKeys("HideStories")
                .texts("Hide Stories")
                .hint("Nekogram > Appearance")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("nekoconfig", "hideStories", false)
                        .withStaticCache(NativeMappingKeys.NEKO_HIDE_STORIES))
                .build());

        put(c, Keys.DownloadSpeed, NativeFeatureTarget.fragment(experimental)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "downloadSpeedBoost")
                .resKeys("DownloadSpeedBoost")
                .texts("Download speed boost")
                .hint("Nekogram > Experimental")
                .build());

        put(c, Keys.RemovesContentSaving, NativeFeatureTarget.fragment(experimental)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "contentRestriction")
                .resKeys("IgnoreContentRestriction")
                .texts("Ignore content restriction")
                .hint("Nekogram > Experimental")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("nekoconfig", "ignoreContentRestriction", false)
                        .withStaticCache(NativeMappingKeys.NEKO_IGNORE_CONTENT_RESTRICTION))
                .build());

        put(c, Keys.DisableNextChannel, NativeFeatureTarget.fragment(chat)
                .nativeScroll(NativeScrollMode.NEKOGRAM_SCROLL_TO_ROW, "disableJumpToNext")
                .resKeys("DisableJumpToNextChannel")
                .texts("Disable \"Jump to Next Channel\"", "Disable Jump to Next Channel")
                .hint("Nekogram > Chats")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("nekoconfig", "disableJumpToNextChannel", false)
                        .withStaticCache(NativeMappingKeys.NEKO_DISABLE_JUMP_TO_NEXT_CHANNEL))
                .build());
    }

    // =========================================================================
    // 6. Momogram (momo.gram)
    // =========================================================================
    private static NativeFeatureTarget momoItem(
            String fragment, String scrollKey, String rowField, String text, String hint,
            String configKey) {
        return momoItem(fragment, scrollKey, rowField, text, hint, configKey, false, null);
    }

    private static NativeFeatureTarget momoItem(
            String fragment, String scrollKey, String rowField, String text, String hint,
            String configKey, boolean inverted, String resKey) {
        NativeFeatureTarget.Builder b = NativeFeatureTarget.fragment(fragment)
                .nativeScroll(NativeScrollMode.MOMO_SET_SCROLL_TO, scrollKey)
                .rowFields(rowField)
                .texts(text)
                .hint(hint);
        if (resKey != null) {
            b.resKeys(resKey);
        }
        if (configKey != null) {
            NativeConfigBinding binding = NativeConfigBinding.nekoConfigItem(MOMO_CONFIG, configKey);
            if (inverted) {
                binding = binding.inverted();
            }
            b.nativeConfig(binding);
        }
        return b.build();
    }

    private static void registerMomogram() {
        final ClientManager.Client c = ClientManager.Client.Momogram;
        final String chat = "moe.hx030.momogram.settings.MomoChatSettingsActivity";
        final String appearance = "moe.hx030.momogram.settings.MomoAppearanceSettingsActivity";
        final String general = "moe.hx030.momogram.settings.MomoGeneralSettingsActivity";
        final String experimental = "moe.hx030.momogram.settings.MomoExperimentalSettingsActivity";
        final String nekox = "moe.hx030.momogram.settings.NekoXSettingActivity";

        put(c, Keys.HideTyping, momoItem(chat, "disableChatAction", "disableChatActionRow",
                "Don't send my input status", "Momogram > Chats", "DisableChatAction"));

        put(c, Keys.DisableNextChannel, momoItem(chat, "disableSwipeToNextChannel", "disableSwipeToNextRow",
                "Disable swipe to next channel", "Momogram > Chats", "disableSwipeToNextChannel"));

        put(c, Keys.HideStoryView, momoItem(chat, "disableSendReadStories", "disableSendReadStoriesRow",
                "Disable Send Read Stories", "Momogram > Chats", "DisableSendReadStories"));

        putAll(c, momoItem(chat, "disableStories", "disableStoriesRow",
                "Disable Stories", "Momogram > Chats", "DisableStories"),
                Keys.HideStoriesChatList, Keys.HideStoriesRings);

        put(c, Keys.HidePhone, momoItem(appearance, "hidePhone", "hidePhoneRow",
                "Hide my phone number", "Momogram > Appearance", "HidePhone"));

        put(c, Keys.HideNewChatButton, momoItem(appearance, "hideFAB", "hideFABRow",
                "Hide floating buttons in chat list", "Momogram > Appearance", "hideFAB"));

        put(c, Keys.ShowUserID, momoItem(appearance, "showIdAndDc", "showIdAndDcRow",
                "Show ID / DC in profile", "Momogram > Appearance", "ShowIdAndDc"));

        put(c, Keys.ShowTimeSeconds, momoItem(appearance, "showSeconds", "showSeconds",
                "Show timestamp in seconds", "Momogram > Appearance", "showSeconds"));

        put(c, Keys.DisableNumberRounding, momoItem(appearance, "disableNumberRounding",
                "disableNumberRoundingRow", "Disable number rounding", "Momogram > Appearance", null));

        put(c, Keys.HideProxySponsor, momoItem(general, "hideProxySponsorChannel",
                "hideProxySponsorChannelRow", "Hide proxy sponsor channel", "Momogram > General",
                "HideProxySponsorChannel"));

        put(c, Keys.HideSponsoredAds, momoItem(general, "hideSponsoredMessage",
                "hideSponsoredMessageRow", "Hide sponsored messages", "Momogram > General",
                "hideSponsoredMessage"));

        put(c, Keys.AlwaysShowDownloads, momoItem(general, "alwaysShowDownloads",
                "alwaysShowDownloadsRow", "Always show downloads button", "Momogram > General",
                "AlwaysShowDownloads"));

        put(c, Keys.AlwaysShowProxy, momoItem(general, "hideProxyByDefault",
                "hideProxyByDefaultRow", "Hide proxy settings by default", "Momogram > General",
                "HideProxyByDefault", true, null));

        put(c, Keys.HideUpdateApp, momoItem(general, "checkUpdate", "checkUpdateRow",
                "Check for updates automatically", "Momogram > General",
                "AutoCheckUpdate", true, null));

        put(c, Keys.DownloadSpeed, momoItem(experimental, "enhancedFileLoader",
                "enhancedFileLoaderRow", "Enhance Download speed", "Momogram > Experimental",
                "enhancedFileLoader", false, "enhancedFileLoader"));

        put(c, Keys.HideOnline, NativeFeatureTarget.fragment(nekox)
                .rowFields("disableStatusUpdateRow")
                .texts("Disable Status Update")
                .hint("Momogram > NekoX Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("nekox_cfg", "disable_status_update", false)
                        .withStaticCache("moe.hx030.momogram.NekoXConfig#disableStatusUpdate"))
                .build());
    }

    // =========================================================================
    // 7. Forkgram (org.forkgram.messenger, org.forkclient.messenger.beta, org.forkgram.classic)
    // =========================================================================
    private static void registerForkgramFamily() {
        final String forkSettings = "org.forkgram.messenger.ForkSettingsActivity";
        Map<String, NativeFeatureTarget> map = new HashMap<>();

        map.put(Keys.HidePhone, NativeFeatureTarget.fragment(forkSettings)
                .texts("Hide Phone Number", "Hide Sensitive Data")
                .hint("Forkgram > Fork Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("mainconfig", "hideSensitivePhone", true)
                        .withGate("hideSensitiveData", false))
                .build());

        map.put(Keys.ShowTimeSeconds, NativeFeatureTarget.fragment(forkSettings)
                .texts("Format Message Time with Seconds")
                .hint("Forkgram > Fork Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("mainconfig", "formatWithSeconds", false))
                .build());

        map.put(Keys.HideUpdateApp, NativeFeatureTarget.fragment(forkSettings)
                .texts("Update Check Interval")
                .hint("Forkgram > Fork Settings")
                .build());

        map.put(Keys.DisableNextChannel, NativeFeatureTarget.fragment(forkSettings)
                .texts("Disable slide to next channel")
                .hint("Forkgram > Fork Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("mainconfig", "disableSlideToNextChannel", false))
                .build());

        registerShared(map,
                ClientManager.Client.forkgram,
                ClientManager.Client.forkgramBeta,
                ClientManager.Client.ForkgramClassic);
    }

    // =========================================================================
    // 8. Telegraph (ir.ilmili.telegraph)
    // =========================================================================
    private static NativeFeatureTarget telegraphBool(
            String fragment, String[] rowFields, String[] texts, String hint,
            String prefKey, boolean defaultValue, String cacheKey, boolean inverted) {
        NativeConfigBinding binding = NativeConfigBinding.sharedPrefsBool("telegraph", prefKey, defaultValue)
                .withStaticCache(cacheKey);
        if (inverted) {
            binding = binding.inverted();
        }
        return NativeFeatureTarget.fragment(fragment)
                .rowFields(rowFields)
                .texts(texts)
                .hint(hint)
                .nativeConfig(binding)
                .build();
    }

    private static void registerTelegraph() {
        final ClientManager.Client c = ClientManager.Client.Telegraph;
        final String general = "org.telegram.ui.TelegraphSettingsGeneralActivity";
        final String dialogs = "org.telegram.ui.TelegraphSettingsDialogsActivity";
        final String chat = "org.telegram.ui.TelegraphSettingsChatActivity";

        put(c, Keys.DownloadSpeed, NativeFeatureTarget.fragment(general)
                .rowFields("boostDownloadSpeedSelectorRow", "boostDownloadSpeedHeaderRow")
                .texts("Boost Download Speed")
                .hint("Telegraph > General")
                .build());

        put(c, Keys.UploadSpeed, telegraphBool(general,
                new String[]{"boostUploadSpeedRow"}, new String[]{"Boost Upload Speed"},
                "Telegraph > General", "boost_upload_speed", false,
                NativeMappingKeys.TG_BOOST_UPLOAD_SPEED, false));

        put(c, Keys.ShowTimeSeconds, telegraphBool(general,
                new String[]{"formatTimeWithSecondsRow"}, new String[]{"Format time with seconds"},
                "Telegraph > General", "time_with_seconds", false,
                NativeMappingKeys.TG_TIME_WITH_SECONDS, false));

        put(c, Keys.HidePhone, telegraphBool(general,
                new String[]{"scratchNumberRow"}, new String[]{"Scratch phone number"},
                "Telegraph > General", "scratch_number", false,
                NativeMappingKeys.TG_SCRATCH_NUMBER, false));

        put(c, Keys.AlwaysShowProxy, NativeFeatureTarget.fragment(dialogs)
                .rowFields("mainPageIconsRow")
                .texts("Main page icons")
                .hint("Telegraph > Dialogs")
                .build());

        put(c, Keys.AlwaysShowDownloads, telegraphBool(dialogs,
                new String[]{"activeDownloadsButtonRow", "mainPageIconsRow"},
                new String[]{"Show active downloads button"},
                "Telegraph > Dialogs", "main_page_show_downloads", false,
                NativeMappingKeys.TG_MAIN_PAGE_SHOW_DOWNLOADS, false));

        put(c, Keys.HideStoriesChatList, telegraphBool(dialogs,
                new String[]{"showStoriesRow"},
                new String[]{"Show Stories", "Show stories in the title bar"},
                "Telegraph > Dialogs", "main_page_show_stories", true,
                NativeMappingKeys.TG_MAIN_PAGE_SHOW_STORIES, true));

        put(c, Keys.DisableNumberRounding, telegraphBool(chat,
                new String[]{"showShortMemberRow"}, new String[]{"Rounding members count"},
                "Telegraph > Chats", "show_short_member", false,
                NativeMappingKeys.TG_SHOW_SHORT_MEMBER, true));

        put(c, Keys.DisableNextChannel, telegraphBool(chat,
                new String[]{"jumpToNextChannelRow"}, new String[]{"Jump to next channel"},
                "Telegraph > Chats", "chat_jump_next_channel", true,
                NativeMappingKeys.TG_JUMP_NEXT_CHANNEL, true));
    }

    // =========================================================================
    // 9. iMe (iMe, iMeWeb)
    // =========================================================================
    private static void registerIMeFamily() {
        final String messages = "com.iMe.fork.ui.fragment.MessagesSettingsFragment";
        final String profile = "com.iMe.fork.ui.fragment.ProfileSettingsFragment";
        final String mainTabs = "com.iMe.fork.ui.fragment.MainTabsButtonsSettingsFragment";
        final String threeDots = "com.iMe.fork.ui.fragment.ThreeDotsMenuSettingsFragment";
        Map<String, NativeFeatureTarget> map = new HashMap<>();

        map.put(Keys.ShowUserID, NativeFeatureTarget.fragment(profile)
                .resKeys("settings_tools_chat_profile_id_telegram")
                .texts("ID type")
                .hint("iMe > Tools > Profile")
                .nativeConfig(NativeConfigBinding.imeAccountEnumDisable(
                        ACCOUNT_INSTANCE, "getProfileSettings", "getProfileManager", "DISABLED"))
                .build());

        map.put(Keys.ShowTimeSeconds, NativeFeatureTarget.fragment(messages)
                .resKeys("settings_show_seconds")
                .texts("Seconds in message time")
                .hint("iMe > Tools > Messages")
                .build());

        map.put(Keys.HideBottomBarTabs, NativeFeatureTarget.fragment(mainTabs)
                .resKeys("settings_main_tabs_show", "settings_main_tabs_buttons_header")
                .texts("Show tab bar", "Tab bar buttons")
                .hint("iMe > Tools > Tab bar buttons")
                .build());

        map.put(Keys.HideBottomTabContacts, NativeFeatureTarget.fragment(mainTabs)
                .resKeys("settings_main_tabs_buttons_header")
                .texts("Contacts", "Tab bar buttons")
                .hint("iMe > Tools > Tab bar buttons")
                .build());

        map.put(Keys.HideBottomTabSettingsCalls, NativeFeatureTarget.fragment(mainTabs)
                .resKeys("settings_main_tabs_buttons_header")
                .texts("Calls", "Settings", "Tab bar buttons")
                .hint("iMe > Tools > Tab bar buttons")
                .build());

        map.put(Keys.HideBottomTabProfile, NativeFeatureTarget.fragment(mainTabs)
                .resKeys("settings_main_tabs_show")
                .texts("Show tab bar")
                .hint("iMe > Tools > Tab bar buttons")
                .build());

        map.put(Keys.AlwaysShowProxy, NativeFeatureTarget.fragment(threeDots)
                .resKeys("settings_proxy_button_in_toolbar")
                .texts("Proxy button in 3 dots")
                .hint("iMe > Tools > Three dots menu")
                .build());

        registerShared(map, ClientManager.Client.iMe, ClientManager.Client.iMeWeb);
    }

    // =========================================================================
    // 10. Mercurygram (it.belloworld.mercurygram)
    // =========================================================================
    private static void registerMercurygram() {
        final ClientManager.Client c = ClientManager.Client.Mercurygram;
        final String mgSettings = "it.belloworld.mercurygram.ui.MercurygramSettingsActivity";
        final String debugSettings = "it.belloworld.mercurygram.DebugSettingsActivity";

        put(c, Keys.HideStoriesChatList, NativeFeatureTarget.fragment(mgSettings)
                .rowFields("ID_HIDE_STORIES")
                .texts("Hide stories")
                .hint("Mercurygram > Mercurygram Settings")
                .build());

        NativeFeatureTarget mgSavedHistory = NativeFeatureTarget.fragment(mgSettings)
                .rowFields("ID_SAVED_MESSAGES_HISTORY")
                .texts("Save deleted & edited messages")
                .hint("Mercurygram > Mercurygram Settings")
                .build();
        putAll(c, mgSavedHistory,
                Keys.ShowDeletedMessages,
                Keys.ShowDeletedPrivate,
                Keys.ShowDeletedGroups,
                Keys.ShowDeletedChannels,
                Keys.SaveEditsHistory);

        put(c, Keys.HideUpdateApp, NativeFeatureTarget.fragment(mgSettings)
                .rowFields("ID_DISABLE_AUTO_UPDATE")
                .texts("Disable in-app updater")
                .hint("Mercurygram > Mercurygram Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("userconfing", "mg_disableAutoUpdate", false)
                        .withStaticCache(NativeMappingKeys.MG_DISABLE_AUTO_UPDATE))
                .build());

        NativeFeatureTarget mgRemoveAds = NativeFeatureTarget.fragment(debugSettings)
                .texts("Remove Ads & Proxy Sponsor")
                .hint("Mercurygram > Debug Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("userconfing", "mg_removeAdsAndProxySponsor", false)
                        .withStaticCache(NativeMappingKeys.MG_REMOVE_ADS_AND_PROXY_SPONSOR))
                .build();
        putAll(c, mgRemoveAds, Keys.HideSponsoredAds, Keys.HideProxySponsor);
    }

    // =========================================================================
    // 11. entinyGram (ua.entaytion.entinygram)
    // =========================================================================
    private static NativeConfigBinding inuBool(String prefKey) {
        return NativeConfigBinding.inuConfigItem(INU_CONFIG, prefKey);
    }

    private static NativeFeatureTarget entiny(
            String slug, String hint, NativeConfigBinding binding) {
        return entiny(slug, ENTINY_SETTINGS_ROOT, hint, binding);
    }

    private static NativeFeatureTarget entiny(
            String slug, String fallbackFragment, String hint, NativeConfigBinding binding) {
        NativeFeatureTarget directFallback = NativeFeatureTarget.fragment(fallbackFragment)
                .hint(hint)
                .nativeConfig(binding)
                .build();
        return NativeFeatureTarget.entinyRegistry(slug)
                .hint(hint)
                .fallback(directFallback)
                .nativeConfig(binding)
                .build();
    }

    private static void registerEntinyGram() {
        final ClientManager.Client c = ClientManager.Client.EntinyGram;
        final String ghost = "desu.inugram.ui.settings.GhostModeSettingsActivity";
        final String antiDel = "desu.inugram.ui.settings.AntiDeletionSettingsActivity";
        final String msgDesign = "desu.inugram.ui.settings.MessageDesignSettingsActivity";
        final String about = "desu.inugram.ui.settings.AdditionalSettingsActivity";

        // Ghost Mode
        put(c, Keys.HideSeenPrivateChat, entiny("ghost-hide-read", ghost,
                "entinyGram > Ghost Mode",
                inuBool("ghost_hide_read").withGate("ghost_mode_enabled", false)));
        put(c, Keys.HideSeenChannel, entiny("ghost-hide-post-views", ghost,
                "entinyGram > Ghost Mode",
                inuBool("ghost_hide_post_views").withGate("ghost_mode_enabled", false)));
        put(c, Keys.MarkReadAfterSend, entiny("ghost-read-on-send", ghost,
                "entinyGram > Ghost Mode",
                inuBool("ghost_read_on_send").withGate("ghost_mode_enabled", false)));
        put(c, Keys.HideTyping, entiny("ghost-hide-typing", ghost,
                "entinyGram > Ghost Mode",
                inuBool("ghost_hide_typing").withGate("ghost_mode_enabled", false)));
        put(c, Keys.HideStoryView, entiny("ghost-hide-story-read", ghost,
                "entinyGram > Ghost Mode",
                inuBool("ghost_hide_story_read").withGate("ghost_mode_enabled", false)));
        put(c, Keys.HideOnline, entiny("ghost-presence-mode", ghost,
                "entinyGram > Ghost Mode", null));

        // Privacy
        put(c, Keys.HidePhone, entiny("hide-my-phone-number",
                "entinyGram > Privacy & Freedom",
                inuBool("hide_my_phone_number")));

        // Stories
        put(c, Keys.HideStoriesChatList, entiny("hide-stories",
                "entinyGram > Hide the Clutter",
                inuBool("hide_stories")));
        put(c, Keys.HideStoriesRings, entiny("hide-stories",
                "entinyGram > Hide the Clutter",
                inuBool("hide_story_avatars")));
        put(c, Keys.HideStoriesProfile, entiny("hide-stories",
                "entinyGram > Hide the Clutter",
                inuBool("hide_profile_stories_tab")));
        put(c, Keys.DisableStoriesPosting, entiny("hide-stories",
                "entinyGram > Hide the Clutter",
                inuBool("hide_profile_story_button")));

        // Messages
        putAll(c, entiny("save-deleted-messages", antiDel,
                "entinyGram > Anti-Deletion",
                inuBool("save_deleted_messages")),
                Keys.ShowDeletedMessages,
                Keys.ShowDeletedPrivate,
                Keys.ShowDeletedGroups,
                Keys.ShowDeletedChannels);
        put(c, Keys.ShowForwardedDate, entiny("show-forward-time", msgDesign,
                "entinyGram > Message Design",
                inuBool("show_forward_time")));
        put(c, Keys.SaveEditsHistory, entiny("save-edited-messages", antiDel,
                "entinyGram > Anti-Deletion",
                inuBool("save_edited_messages")));

        // Connections
        put(c, Keys.DownloadSpeed, entiny("faster-downloads",
                "entinyGram > Network & Notifications",
                inuBool("faster_downloads")));
        put(c, Keys.UploadSpeed, entiny("faster-uploads",
                "entinyGram > Network & Notifications",
                inuBool("faster_uploads")));

        // Media
        put(c, Keys.SecretMediaSave, entiny("save-self-destruct-media", antiDel,
                "entinyGram > Anti-Deletion",
                inuBool("save_self_destruct_media")));
        put(c, Keys.PreventMedia, entiny("save-view-once-media", antiDel,
                "entinyGram > Anti-Deletion",
                inuBool("save_view_once_media")));
        put(c, Keys.EnableSavingStories, entiny("save-any-story",
                "entinyGram > Restricted Features",
                inuBool("save_any_story")));

        // UI
        putAll(c, entiny("bottom-tabs",
                "entinyGram > Bottom Tabs", null),
                Keys.HideBottomBarTabs,
                Keys.HideBottomTabContacts,
                Keys.HideBottomTabSettingsCalls,
                Keys.HideBottomTabProfile);
        put(c, Keys.HideNewChatButton, entiny("dialogs-fab-hide",
                "entinyGram > Chat List",
                inuBool("dialogs_fab_hide")));
        put(c, Keys.HidePinnedMessages, entiny("hide-bottom-bar",
                "entinyGram > Hide the Clutter",
                inuBool("hide_bottom_bar_pinned")));
        put(c, Keys.HideProxySponsor, entiny("hide-proxy-sponsor-chat",
                "entinyGram > Restricted Features",
                inuBool("hide_proxy_sponsor_chat")));
        put(c, Keys.HideSponsoredAds, entiny("hide-sponsored-messages",
                "entinyGram > Restricted Features",
                inuBool("hide_sponsored_messages")));
        put(c, Keys.ShowUserID, entiny("profile-id-mode",
                "entinyGram > Profile & Accounts",
                NativeConfigBinding.inuIntDisable(INU_CONFIG, "profile_id_mode", 0)));
        put(c, Keys.ShowTimeSeconds, entiny("show-seconds",
                "entinyGram > Chats & Messages",
                inuBool("show_seconds")));
        put(c, Keys.DisableNumberRounding, entiny("disable-rounding",
                "entinyGram > Chats & Messages",
                inuBool("disable_rounding")));
        put(c, Keys.AlwaysShowDownloads, entiny("always-show-downloads",
                "entinyGram > Chat List",
                inuBool("always_show_downloads")));

        // Premium & Other
        put(c, Keys.LocalPremiumStatus, entiny("local-premium",
                "entinyGram > Restricted Features",
                inuBool("local_premium")));
        put(c, Keys.RemovesContentSaving, entiny("allow-forward-restricted",
                "entinyGram > Restricted Features",
                inuBool("allow_forward_restricted")));
        put(c, Keys.HideUpdateApp, entiny("auto-update-check", about,
                "entinyGram > About",
                inuBool("updates_enabled").inverted()));
    }

    // =========================================================================
    // 12. Plus Messenger (org.telegram.plus)
    // =========================================================================
    private static void registerPlusMessenger() {
        final ClientManager.Client c = ClientManager.Client.TelegramPlus;
        final String plusSettings = "org.telegram.plus.PlusSettingsActivity";

        put(c, Keys.ShowUserID, NativeFeatureTarget.fragment(plusSettings)
                .rowFields("profileShowIdRow")
                .resKeys("ShowIdInProfile")
                .texts("Show id in profile")
                .hint("Plus Messenger > Plus Settings")
                .nativeConfig(NativeConfigBinding.sharedPrefsBool("plusconfig", "showIdInProfile", true)
                        .withStaticCache(NativeMappingKeys.PLUS_SHOW_ID_IN_PROFILE))
                .build());
    }
}
