package com.magiii.televipnext.Configs;

import android.content.Context;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Clients.Telegraph;
import com.magiii.televipnext.features.ui.AlwaysShowDownloads;
import com.magiii.televipnext.features.ui.AlwaysShowProxy;
import com.magiii.televipnext.features.ui.BottomBarTabsConfig;
import com.magiii.televipnext.features.ui.DisableChannelSwipeBack;
import com.magiii.televipnext.features.ui.DisableNextChannel;
import com.magiii.televipnext.features.ui.DisableNumberRounding;
import com.magiii.televipnext.features.ui.DisableProfileSwipeBack;
import com.magiii.televipnext.features.ui.EnableNewsFeed;
import com.magiii.televipnext.features.stories.DisableStories;
import com.magiii.televipnext.features.connections.DownloadSpeed;
import com.magiii.televipnext.features.connections.ProxyScraper;
import com.magiii.televipnext.features.connections.ProxyScraperConfig;
import com.magiii.televipnext.features.connections.UploadSpeed;
import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.filters.MessageFilterHooks;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.features.translator.TranslatorHooks;
import com.magiii.televipnext.features.media.EnableSavingStories;
import com.magiii.televipnext.features.other.CopyAttributionConfig;
import com.magiii.televipnext.features.other.FixTLError;
import com.magiii.televipnext.features.other.ForwardAsCopyHelper;
import com.magiii.televipnext.features.ghostMode.GhostMode;
import com.magiii.televipnext.features.ghostMode.HidePhone;
import com.magiii.televipnext.features.ui.HidePinnedMessages;
import com.magiii.televipnext.features.ui.HideProxySponsor;
import com.magiii.televipnext.features.ui.HideSponsoredAds;
import com.magiii.televipnext.features.ui.HideBottomBarTabs;
import com.magiii.televipnext.features.other.DisableAppLogging;
import com.magiii.televipnext.features.ui.HideNewChatButton;
import com.magiii.televipnext.features.other.HideUpdateApp;
import com.magiii.televipnext.features.other.LocalFolderOrder;
import com.magiii.televipnext.features.other.LocalPinnedChats;
import com.magiii.televipnext.features.ui.HijriDate;
import com.magiii.televipnext.features.ui.LiquidGlass;
import com.magiii.televipnext.features.ui.MutualContactBadge;
import com.magiii.televipnext.features.media.PreventMedia;
import com.magiii.televipnext.features.other.RemovesContentSaving;
import com.magiii.televipnext.features.messages.RevealSpoilers;
import com.magiii.televipnext.features.messages.SaveEditsHistory;
import com.magiii.televipnext.features.media.MediaFileSizeConfig;
import com.magiii.televipnext.features.media.SecretMediaSave;
import com.magiii.televipnext.features.media.ShowMediaFileSize;
import com.magiii.televipnext.features.other.TelePremium;
import com.magiii.televipnext.features.media.VoiceToMusicHook;
import com.magiii.televipnext.features.messages.ForwardedMessageDate;
import com.magiii.televipnext.features.messages.MessageTimeModifier;
import com.magiii.televipnext.features.messages.ShowDeletedMessages;
import com.magiii.televipnext.features.otherFeatures.AlwaysSaveMedia;
import com.magiii.televipnext.features.otherFeatures.CopyNameHook;
import com.magiii.televipnext.features.otherFeatures.EditOnlineTextView;
import com.magiii.televipnext.features.otherFeatures.ChatHook;
import com.magiii.televipnext.features.otherFeatures.ShowProfileIdDc;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;


public class ConfigManager {
    

    private static final List<ConfigItem> items = new ArrayList<>();
    private static volatile boolean allowNativeClientFeatures = false;
    private static boolean baseHooksInstalled = false;


    // GhostMode
    public static ConfigItem ghostModeSettings;
    public static ConfigItem hideSeenPrivateChat;
    public static ConfigItem hideSeenChannel;
    public static ConfigItem hideSeen;
    public static ConfigItem markReadAfterSend;
    public static ConfigItem hideTyping;
    public static ConfigItem hideStoryView;
    public static ConfigItem hidePhone;
    public static ConfigItem hideOnline;
    public static ConfigItem onlineInfo;

    public static ConfigItem shadows;

    // Stories
    public static ConfigItem stories;
    public static ConfigItem hideStoriesChatList;
    public static ConfigItem hideStoriesRings;
    public static ConfigItem hideStoriesProfile;
    public static ConfigItem disableStoriesPosting;

    // Messages
    public static ConfigItem messages;
    public static ConfigItem showDeletedPrivate;
    public static ConfigItem showDeletedGroups;
    public static ConfigItem showDeletedChannels;
    public static ConfigItem showDeletedMessages;
    public static ConfigItem showMessageId;
    public static ConfigItem showForwardedDate;
    public static ConfigItem saveEditsHistory;
    public static ConfigItem revealSpoilers;
    public static ConfigItem messageFilters;
    public static ConfigItem translatorProvider;

    // Connections
    public static ConfigItem connections;
    public static ConfigItem downloadSpeed;
    public static ConfigItem uploadSpeed;
    public static ConfigItem proxyScraper;

    // Media
    public static ConfigItem media;
    public static ConfigItem secretMediaSave;
    public static ConfigItem preventMedia;
    public static ConfigItem enableSavingStories;
    public static ConfigItem enableVoiceMessageSaving;
    public static ConfigItem showMediaFileSize;

    //UI
    public static ConfigItem ui;
    public static ConfigItem hideBottomBarTabs;
    public static ConfigItem hideNewChatButton;
    public static ConfigItem hidePinnedMessages;
    public static ConfigItem disableChannelSwipeBack;
    public static ConfigItem disableProfileSwipeBack;
    public static ConfigItem disableNextChannel;
    public static ConfigItem hideProxySponsor;
    public static ConfigItem hideSponsoredAds;
    public static ConfigItem showUserID;
    public static ConfigItem showMutualContactBadge;
    public static ConfigItem customCalendar;
    public static ConfigItem showTimeSeconds;
    public static ConfigItem alwaysShowProxy;
    public static ConfigItem alwaysShowDownloads;

    // Liquid Glass
    public static ConfigItem liquidGlassSettings;
    public static ConfigItem liquidGlass;

    // Telegram Premium
    public static ConfigItem premiumSettings;
    public static ConfigItem localPremiumStatus;
    public static ConfigItem customDefaultFolder;
    public static ConfigItem unlimitedPinnedChats;

    // Other Features
    public static ConfigItem otherFeatures;
    public static ConfigItem removesContentSaving;
    public static ConfigItem sayWhereCopyCameFrom;
    public static ConfigItem disableNumberRounding;
    public static ConfigItem hideUpdateApp;
    public static ConfigItem fixTLError;
    public static ConfigItem disableAppLogging;

    // Button
    public static ConfigItem btnChannel;
    public static ConfigItem btnRestartApp;

    public static void loadAndRead(){
        ConfigPreferences.init();
        load();
    }

    public static void load() {
        items.clear();
        allowNativeClientFeatures = ConfigPreferences.isInitialized()
                && ConfigPreferences.getBoolean(Keys.AllowNativeClientFeatures);

        // GhostMode
        ghostModeSettings = new ConfigItem(ConfigItem.HEADER, Keys.GhostModeSettings);
        items.add(ghostModeSettings);

        List<ConfigItem> childrenHideSeen = new ArrayList<>();

        hideSeenPrivateChat = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideSeenPrivateChat, ConfigPreferences.getBoolean(Keys.HideSeenPrivateChat), GhostMode::init));
        childrenHideSeen.add(hideSeenPrivateChat);

        hideSeenChannel = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideSeenChannel, ConfigPreferences.getBoolean(Keys.HideSeenChannel), GhostMode::init));
        childrenHideSeen.add(hideSeenChannel);

        hideSeen = bindNative(new ConfigItem(ConfigItem.EXPANDABLE_SWITCH, Keys.HideSeen, childrenHideSeen));
        items.add(hideSeen);

        markReadAfterSend = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.MarkReadAfterSend, ConfigPreferences.getBoolean(Keys.MarkReadAfterSend), GhostMode::init));
        items.add(markReadAfterSend);

        hideTyping = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideTyping, ConfigPreferences.getBoolean(Keys.HideTyping), GhostMode::init));
        items.add(hideTyping);

        hideStoryView = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideStoryView, ConfigPreferences.getBoolean(Keys.HideStoryView), GhostMode::init));
        items.add(hideStoryView);

        if (!ConfigPreferences.contains(Keys.HidePhone + "Int")
                && ConfigPreferences.getBoolean(Keys.HidePhone)) {
            ConfigPreferences.putInt(Keys.HidePhone + "Int", HidePhone.MODE_HIDE);
        }
        hidePhone = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.HidePhone, false, HidePhone::init));
        items.add(hidePhone);

        hideOnline = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideOnline, true, ConfigPreferences.getBoolean(Keys.HideOnline), GhostMode::init));
        items.add(hideOnline);

        onlineInfo = new ConfigItem(ConfigItem.INFO, Keys.OfflineVisibilityInfo);
        items.add(onlineInfo);

        shadows = new ConfigItem(ConfigItem.DIVIDER);
        items.add(shadows);

        // Stories
        stories = new ConfigItem(ConfigItem.HEADER, Keys.StoriesSettings);
        items.add(stories);

        if (!ConfigPreferences.contains(Keys.HideStoriesChatList)
                && ConfigPreferences.getBoolean(Keys.DisableStories)) {
            ConfigPreferences.putBoolean(Keys.HideStoriesChatList, true);
            ConfigPreferences.putBoolean(Keys.HideStoriesRings, true);
            ConfigPreferences.putBoolean(Keys.HideStoriesProfile, true);
            ConfigPreferences.putBoolean(Keys.DisableStoriesPosting, true);
        } else if (!ConfigPreferences.contains(Keys.HideStoriesRings)
                && ConfigPreferences.getBoolean(Keys.HideStoriesProfile)) {
            ConfigPreferences.putBoolean(Keys.HideStoriesRings, true);
        }

        hideStoriesChatList = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideStoriesChatList, ConfigPreferences.getBoolean(Keys.HideStoriesChatList), DisableStories::init));
        items.add(hideStoriesChatList);

        hideStoriesRings = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideStoriesRings, ConfigPreferences.getBoolean(Keys.HideStoriesRings), DisableStories::init));
        items.add(hideStoriesRings);

        hideStoriesProfile = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideStoriesProfile, ConfigPreferences.getBoolean(Keys.HideStoriesProfile), DisableStories::init));
        items.add(hideStoriesProfile);

        disableStoriesPosting = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.DisableStoriesPosting, ConfigPreferences.getBoolean(Keys.DisableStoriesPosting), DisableStories::init));
        items.add(disableStoriesPosting);

        items.add(shadows);

        // Messages
        messages = new ConfigItem(ConfigItem.HEADER, Keys.MessagesSettings);
        items.add(messages);

        if (!ConfigPreferences.contains(Keys.ShowDeletedPrivate)
                && ConfigPreferences.getBoolean(Keys.ShowDeletedMessages)) {
            ConfigPreferences.putBoolean(Keys.ShowDeletedPrivate, true);
            ConfigPreferences.putBoolean(Keys.ShowDeletedGroups, true);
            ConfigPreferences.putBoolean(Keys.ShowDeletedChannels, false);
        }

        showDeletedPrivate = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowDeletedPrivate, ConfigPreferences.getBoolean(Keys.ShowDeletedPrivate), ShowDeletedMessages::init));
        showDeletedGroups = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowDeletedGroups, ConfigPreferences.getBoolean(Keys.ShowDeletedGroups), ShowDeletedMessages::init));
        showDeletedChannels = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowDeletedChannels, ConfigPreferences.getBoolean(Keys.ShowDeletedChannels), ShowDeletedMessages::init));

        showDeletedMessages = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.ShowDeletedMessages, isShowDeletedAnyEnabled(), ShowDeletedMessages::init));
        items.add(showDeletedMessages);

        showMessageId = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowMessageID, ConfigPreferences.getBoolean(Keys.ShowMessageID), MessageTimeModifier::init));
        items.add(showMessageId);

        showForwardedDate = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowForwardedDate, ConfigPreferences.getBoolean(Keys.ShowForwardedDate), ForwardedMessageDate::init));
        items.add(showForwardedDate);

        saveEditsHistory = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.SaveEditsHistory, ConfigPreferences.getBoolean(Keys.SaveEditsHistory), SaveEditsHistory::init));
        items.add(saveEditsHistory);

        revealSpoilers = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.RevealSpoilers, ConfigPreferences.getBoolean(Keys.RevealSpoilers), RevealSpoilers::init));
        items.add(revealSpoilers);

        messageFilters = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.MessageFilters, MessageFilterConfig.isEnabled(), MessageFilterHooks::init));
        items.add(messageFilters);

        translatorProvider = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.TranslatorProvider, TranslatorConfig.isEnabled(), TranslatorHooks::init));
        items.add(translatorProvider);

        items.add(shadows);

        // Connections
        if (!ConfigPreferences.contains(Keys.DownloadSpeed + "Int")
                && ConfigPreferences.getBoolean(Keys.DownloadSpeed)) {
            ConfigPreferences.putInt(Keys.DownloadSpeed + "Int", DownloadSpeed.MODE_FAST);
        }

        connections = new ConfigItem(ConfigItem.HEADER, Keys.ConnectionsSettings);
        items.add(connections);

        downloadSpeed = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.DownloadSpeed, false, DownloadSpeed::init));
        items.add(downloadSpeed);

        uploadSpeed = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.UploadSpeed, ConfigPreferences.getBoolean(Keys.UploadSpeed), UploadSpeed::init));
        items.add(uploadSpeed);

        if (!ConfigPreferences.contains(Keys.ProxyScraper)) {
            ConfigPreferences.putBoolean(Keys.ProxyScraper, true);
        }
        proxyScraper = new ConfigItem(
                ConfigItem.TEXT,
                Keys.ProxyScraper,
                ProxyScraperConfig.isEnabled(),
                ProxyScraper::init);
        items.add(proxyScraper);

        items.add(shadows);

        // Media
        media = new ConfigItem(ConfigItem.HEADER, Keys.MediaSettings);
        items.add(media);

        secretMediaSave = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.SecretMediaSave, ConfigPreferences.getBoolean(Keys.SecretMediaSave), SecretMediaSave::init));
        items.add(secretMediaSave);

        preventMedia = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.PreventMedia, ConfigPreferences.getBoolean(Keys.PreventMedia), PreventMedia::init));
        items.add(preventMedia);

        enableSavingStories = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.EnableSavingStories, ConfigPreferences.getBoolean(Keys.EnableSavingStories), EnableSavingStories::init));
        items.add(enableSavingStories);

        enableVoiceMessageSaving = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.EnableVoiceMessageSaving, ConfigPreferences.getBoolean(Keys.EnableVoiceMessageSaving), VoiceToMusicHook::init));
        items.add(enableVoiceMessageSaving);

        showMediaFileSize = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.ShowMediaFileSize, MediaFileSizeConfig.isEnabled(), ShowMediaFileSize::init));
        items.add(showMediaFileSize);

        items.add(shadows);

        // UI
        ui = new ConfigItem(ConfigItem.HEADER, Keys.UiSettings);
        items.add(ui);

        hideBottomBarTabs = null;
        if (HideBottomBarTabs.isSupported()) {
            hideBottomBarTabs = bindNative(new ConfigItem(
                    ConfigItem.TEXT,
                    Keys.HideBottomBarTabs,
                    BottomBarTabsConfig.isCustomized(),
                    HideBottomBarTabs::init));
            items.add(hideBottomBarTabs);
        }

        hideNewChatButton = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideNewChatButton,
                ConfigPreferences.getBoolean(Keys.HideNewChatButton), HideNewChatButton::init));
        items.add(hideNewChatButton);

        hidePinnedMessages = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HidePinnedMessages, ConfigPreferences.getBoolean(Keys.HidePinnedMessages), HidePinnedMessages::init));
        items.add(hidePinnedMessages);

        disableChannelSwipeBack = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.DisableChannelSwipeBack, ConfigPreferences.getBoolean(Keys.DisableChannelSwipeBack), DisableChannelSwipeBack::init));
        items.add(disableChannelSwipeBack);

        disableProfileSwipeBack = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.DisableProfileSwipeBack, ConfigPreferences.getBoolean(Keys.DisableProfileSwipeBack), DisableProfileSwipeBack::init));
        items.add(disableProfileSwipeBack);

        disableNextChannel = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.DisableNextChannel, ConfigPreferences.getBoolean(Keys.DisableNextChannel), DisableNextChannel::init));
        items.add(disableNextChannel);

        hideProxySponsor = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideProxySponsor, true, ConfigPreferences.getBoolean(Keys.HideProxySponsor), HideProxySponsor::init));
        items.add(hideProxySponsor);

        hideSponsoredAds = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideSponsoredAds,
                ConfigPreferences.getBoolean(Keys.HideSponsoredAds), HideSponsoredAds::init));
        items.add(hideSponsoredAds);

        showUserID = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowUserID, ConfigPreferences.getBoolean(Keys.ShowUserID), ShowProfileIdDc::init));
        items.add(showUserID);

        showMutualContactBadge = new ConfigItem(ConfigItem.SWITCH, Keys.ShowMutualContactBadge, ConfigPreferences.getBoolean(Keys.ShowMutualContactBadge), MutualContactBadge::init);
        items.add(showMutualContactBadge);

        showTimeSeconds = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.ShowTimeSeconds, ConfigPreferences.getBoolean(Keys.ShowTimeSeconds), MessageTimeModifier::init));
        items.add(showTimeSeconds);

        disableNumberRounding = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.DisableNumberRounding, "5.3K -> 5300", ConfigPreferences.getBoolean(Keys.DisableNumberRounding), DisableNumberRounding::init));
        items.add(disableNumberRounding);

        if (!ConfigPreferences.contains(Keys.AlwaysShowProxy + "Int")
                && ConfigPreferences.getBoolean(Keys.AlwaysShowProxy)) {
            ConfigPreferences.putInt(Keys.AlwaysShowProxy + "Int", AlwaysShowProxy.MODE_TOP_BAR);
        }
        alwaysShowProxy = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.AlwaysShowProxy, false, AlwaysShowProxy::init));
        items.add(alwaysShowProxy);

        alwaysShowDownloads = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.AlwaysShowDownloads,
                ConfigPreferences.getBoolean(Keys.AlwaysShowDownloads), AlwaysShowDownloads::init));
        items.add(alwaysShowDownloads);

        customCalendar = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.Calendar, true, HijriDate::init));
        items.add(customCalendar);

        items.add(shadows);

        // Liquid Glass
        liquidGlassSettings = null;
        liquidGlass = null;
        if (LiquidGlass.isSupported()) {
            liquidGlassSettings = new ConfigItem(ConfigItem.HEADER, Keys.LiquidGlassSettings);
            items.add(liquidGlassSettings);

            liquidGlass = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.LiquidGlass, false, LiquidGlass::init));
            items.add(liquidGlass);

            items.add(shadows);
        }

        // Telegram Premium
        premiumSettings = new ConfigItem(ConfigItem.HEADER, Keys.PremiumSettings);
        items.add(premiumSettings);

        // One-time migration from legacy Keys.TelegramPremium preference
        if (!ConfigPreferences.contains(Keys.LocalPremiumStatus)
                && ConfigPreferences.getBoolean(Keys.TelegramPremium)) {
            ConfigPreferences.putBoolean(Keys.LocalPremiumStatus, true);
        }

        localPremiumStatus = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.LocalPremiumStatus,
                ConfigPreferences.getBoolean(Keys.LocalPremiumStatus), TelePremium::init));
        items.add(localPremiumStatus);

        customDefaultFolder = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.CustomDefaultFolder,
                ConfigPreferences.getBoolean(Keys.CustomDefaultFolder), LocalFolderOrder::init));
        items.add(customDefaultFolder);

        unlimitedPinnedChats = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.UnlimitedPinnedChats,
                ConfigPreferences.getBoolean(Keys.UnlimitedPinnedChats), LocalPinnedChats::init));
        items.add(unlimitedPinnedChats);

        items.add(shadows);

        // Other Features
        otherFeatures = new ConfigItem(ConfigItem.HEADER, Keys.OtherFeaturesSettings);
        items.add(otherFeatures);

        removesContentSaving = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.RemovesContentSaving, ConfigPreferences.getBoolean(Keys.RemovesContentSaving), RemovesContentSaving::init));
        items.add(removesContentSaving);

        CopyAttributionConfig.migrateIfNeeded();
        sayWhereCopyCameFrom = bindNative(new ConfigItem(ConfigItem.TEXT, Keys.SayWhereCopyCameFrom, CopyAttributionConfig.isEnabled(), ForwardAsCopyHelper::init));
        items.add(sayWhereCopyCameFrom);

        hideUpdateApp = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.HideUpdateApp, true, ConfigPreferences.getBoolean(Keys.HideUpdateApp), HideUpdateApp::init));
        fixTLError = bindNative(new ConfigItem(ConfigItem.SWITCH, Keys.FixTLError, ConfigPreferences.getBoolean(Keys.FixTLError), FixTLError::init));
        disableAppLogging = new ConfigItem(ConfigItem.SWITCH, Keys.DisableAppLogging, true, ConfigPreferences.getBoolean(Keys.DisableAppLogging), DisableAppLogging::init);
        items.add(hideUpdateApp);
        items.add(fixTLError);
        items.add(disableAppLogging);

        items.add(shadows);

        // Ensure auto-update check defaults to enabled (controlled in Credits sheet)
        if (!ConfigPreferences.contains(Keys.AutoUpdateCheck)) {
            ConfigPreferences.putBoolean(Keys.AutoUpdateCheck, true);
        }

        btnChannel = new ConfigItem(ConfigItem.TEXT, Keys.DeveloperChannel);
        items.add(btnChannel);

        items.add(shadows);

        btnRestartApp = new ConfigItem(ConfigItem.TEXT, Keys.RestartApp);
        items.add(btnRestartApp);

        items.add(shadows);

        if (!allowNativeClientFeatures) {
            try {
                Context ctx = Utils.getCurrentActivity();
                if (ctx != null) {
                    reconcileMutualExclusion(ctx);
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
        }

        readFeature();

    }

    private static ConfigItem bindNative(ConfigItem item) {
        if (item == null || item.getKey() == null) return item;
        NativeFeatureTarget target = NativeFeatureRegistry.resolve(ClientManager.getCurrent(), item.getKey());
        if (target != null) {
            item.setNativeTarget(target);
        }
        return item;
    }

    public static boolean isAllowNativeClientFeatures() {
        return allowNativeClientFeatures;
    }

    public static void setAllowNativeClientFeatures(boolean allow) {
        setAllowNativeClientFeatures(Utils.getCurrentActivity(), allow);
    }

    public static void setAllowNativeClientFeatures(Context context, boolean allow) {
        allowNativeClientFeatures = allow;
        if (ConfigPreferences.isInitialized()) {
            ConfigPreferences.putBoolean(Keys.AllowNativeClientFeatures, allow);
        }
        if (!allow && context != null) {
            reconcileMutualExclusion(context);
        }
        syncExpandableParents();
        if (!items.isEmpty()) {
            if (allow) {
                syncToggleableFeatures();
            } else {
                refreshLiveUiFeatures();
            }
        }
    }

    public static boolean isItemActive(ConfigItem item) {
        if (item == null) return false;
        int type = item.getType();
        if (type == ConfigItem.SWITCH) {
            return item.isEnable();
        }
        if (type == ConfigItem.EXPANDABLE_SWITCH) {
            return item.getEnabledActiveSwitchChildCount() > 0;
        }
        if (type == ConfigItem.TEXT) {
            String key = item.getKey();
            if (Keys.ShowDeletedMessages.equals(key)) {
                return isShowDeletedAnyEnabled();
            }
            if (Keys.HideBottomBarTabs.equals(key)) {
                return BottomBarTabsConfig.isCustomized();
            }
            if (Keys.MessageFilters.equals(key)) {
                return MessageFilterConfig.isEnabled();
            }
            if (Keys.TranslatorProvider.equals(key)) {
                return TranslatorConfig.isEnabled();
            }
            if (Keys.HidePhone.equals(key)
                    || Keys.DownloadSpeed.equals(key)
                    || Keys.AlwaysShowProxy.equals(key)
                    || Keys.Calendar.equals(key)) {
                return item.getIntValue() > 0;
            }
            return item.isEnable() || item.getIntValue() > 0;
        }
        return false;
    }

    public static boolean sameNativeTarget(NativeFeatureTarget a, NativeFeatureTarget b) {
        if (a == null || b == null) return false;
        if (a == b) return true;
        return a.hasSameDestination(b)
                && Objects.equals(a.nativeConfigBinding, b.nativeConfigBinding);
    }

    public static List<NativeFeatureTarget> collectNativeTargets(ConfigItem item) {
        List<NativeFeatureTarget> out = new ArrayList<>();
        if (item == null) return out;
        addUniqueTarget(out, item.getNativeTarget());
        List<ConfigItem> children = item.getChildren();
        if (children != null) {
            for (ConfigItem c : children) {
                if (c != null && c.getType() == ConfigItem.SWITCH) {
                    addUniqueTarget(out, c.getNativeTarget());
                }
            }
        }
        if (Keys.ShowDeletedMessages.equals(item.getKey())) {
            if (showDeletedPrivate != null && showDeletedPrivate.isEnable()) {
                addUniqueTarget(out, showDeletedPrivate.getNativeTarget());
            }
            if (showDeletedGroups != null && showDeletedGroups.isEnable()) {
                addUniqueTarget(out, showDeletedGroups.getNativeTarget());
            }
            if (showDeletedChannels != null && showDeletedChannels.isEnable()) {
                addUniqueTarget(out, showDeletedChannels.getNativeTarget());
            }
        }
        return out;
    }

    private static void addUniqueTarget(List<NativeFeatureTarget> out, NativeFeatureTarget target) {
        if (target == null) return;
        for (NativeFeatureTarget existing : out) {
            if (sameNativeTarget(existing, target)) {
                return;
            }
        }
        out.add(target);
    }

    public static boolean disableTeleVipItem(ConfigItem item) {
        if (item == null) return false;
        int type = item.getType();
        if (type == ConfigItem.SWITCH) {
            if (!item.isEnable()) return false;
            item.setEnable(false);
            item.run();
            syncExpandableParents();
            syncShowDeletedMaster();
            refreshLiveUiForKey(item.getKey());
            return true;
        }
        if (type == ConfigItem.EXPANDABLE_SWITCH) {
            boolean changed = false;
            List<ConfigItem> children = item.getChildren();
            if (children != null) {
                for (ConfigItem c : children) {
                    if (c != null && c.getType() == ConfigItem.SWITCH && c.isEnable()) {
                        c.setEnable(false);
                        c.run();
                        refreshLiveUiForKey(c.getKey());
                        changed = true;
                    }
                }
            }
            if (item.isEnable()) {
                item.setEnable(false);
                changed = true;
            }
            item.syncEnableFromChildren();
            return changed;
        }
        if (type == ConfigItem.TEXT) {
            String key = item.getKey();
            if (Keys.ShowDeletedMessages.equals(key)) {
                boolean changed = false;
                for (ConfigItem scope : new ConfigItem[]{showDeletedPrivate, showDeletedGroups, showDeletedChannels}) {
                    if (scope != null && scope.isEnable()) {
                        scope.setEnable(false);
                        changed = true;
                    }
                }
                if (item.isEnable()) {
                    item.setEnable(false);
                    changed = true;
                }
                return changed;
            }
            if (Keys.HideBottomBarTabs.equals(key)) {
                if (!BottomBarTabsConfig.isCustomized() && !item.isEnable()) return false;
                BottomBarTabsConfig.resetToDefaults();
                item.setEnable(false);
                refreshLiveUiForKey(key);
                return true;
            }
            if (Keys.MessageFilters.equals(key)) {
                if (!MessageFilterConfig.isEnabled() && !item.isEnable()) return false;
                MessageFilterConfig.setEnabled(false);
                item.setEnable(false);
                refreshLiveUiForKey(key);
                return true;
            }
            if (Keys.TranslatorProvider.equals(key)) {
                if (!TranslatorConfig.isEnabled() && !item.isEnable()) return false;
                TranslatorConfig.State st = TranslatorConfig.getMutableCopy();
                st.enabled = false;
                TranslatorConfig.saveState(st);
                item.setEnable(false);
                return true;
            }
            if (Keys.HidePhone.equals(key)
                    || Keys.DownloadSpeed.equals(key)
                    || Keys.AlwaysShowProxy.equals(key)
                    || Keys.Calendar.equals(key)) {
                if (item.getIntValue() <= 0) return false;
                item.setIntValue(0);
                item.run();
                refreshLiveUiForKey(key);
                return true;
            }
            if (item.isEnable()) {
                item.setEnable(false);
                item.run();
                refreshLiveUiForKey(key);
                return true;
            }
        }
        return false;
    }

    /**
     * Disables all active TeleVip items that share the given native target (e.g. multiple
     * story switches backed by one client toggle) and returns the affected item keys for UI sync.
     */
    public static Set<String> disableTeleVipItemsForTarget(NativeFeatureTarget target) {
        return disableTeleVipItemsForTarget(items, target);
    }

    static Set<String> disableTeleVipItemsForTarget(List<ConfigItem> rootItems, NativeFeatureTarget target) {
        Set<String> affectedKeys = new LinkedHashSet<>();
        if (target == null || rootItems == null) return affectedKeys;

        for (ConfigItem item : rootItems) {
            if (item == null) continue;
            if (item.getType() == ConfigItem.EXPANDABLE_SWITCH) {
                boolean childChanged = false;
                List<ConfigItem> children = item.getChildren();
                if (children != null) {
                    for (ConfigItem child : children) {
                        if (child != null && sameNativeTarget(child.getNativeTarget(), target)
                                && disableTeleVipItem(child)) {
                            if (child.getKey() != null) affectedKeys.add(child.getKey());
                            childChanged = true;
                        }
                    }
                }
                if (sameNativeTarget(item.getNativeTarget(), target) && disableTeleVipItem(item)) {
                    childChanged = true;
                    if (children != null) {
                        for (ConfigItem child : children) {
                            if (child != null && child.getKey() != null) {
                                affectedKeys.add(child.getKey());
                            }
                        }
                    }
                }
                if (childChanged) {
                    item.syncEnableFromChildren();
                    if (item.getKey() != null) affectedKeys.add(item.getKey());
                }
            } else if (sameNativeTarget(item.getNativeTarget(), target)) {
                if (disableTeleVipItem(item) && item.getKey() != null) {
                    affectedKeys.add(item.getKey());
                }
            }
        }

        // Also handle ShowDeletedMessages scopes (not direct children in items list)
        boolean deletedScopeChanged = false;
        for (ConfigItem scope : new ConfigItem[]{showDeletedPrivate, showDeletedGroups, showDeletedChannels}) {
            if (scope != null && sameNativeTarget(scope.getNativeTarget(), target)
                    && disableTeleVipItem(scope)) {
                deletedScopeChanged = true;
            }
        }
        if (deletedScopeChanged) {
            syncShowDeletedMaster();
            affectedKeys.add(Keys.ShowDeletedMessages);
        }
        return affectedKeys;
    }

    /**
     * Enforces 1-of-2 mutual exclusion when Experimental coexistence mode is OFF:
     * if both TeleVip and the client's native option are currently ON, turns OFF TeleVip's duplicate
     * and returns the affected item keys for UI sync.
     */
    public static Set<String> reconcileMutualExclusion(Context context) {
        if (allowNativeClientFeatures || context == null) return new LinkedHashSet<>();
        Set<String> affectedKeys = reconcileMutualExclusion(
                items, target -> NativeConfigController.getNativeEnabled(context, target));
        if (!affectedKeys.isEmpty()) {
            refreshLiveUiFeatures();
        }
        return affectedKeys;
    }

    static Set<String> reconcileMutualExclusion(
            List<ConfigItem> rootItems, Function<NativeFeatureTarget, Boolean> nativeReader) {
        Set<String> affectedKeys = new LinkedHashSet<>();
        if (allowNativeClientFeatures || rootItems == null || nativeReader == null) {
            return affectedKeys;
        }
        for (ConfigItem item : rootItems) {
            if (item == null) continue;
            if (item.getType() == ConfigItem.EXPANDABLE_SWITCH) {
                List<ConfigItem> children = item.getChildren();
                boolean childDisabled = false;
                if (children != null) {
                    for (ConfigItem child : children) {
                        if (child != null && child.hasNativeEquivalent() && isItemActive(child)
                                && Boolean.TRUE.equals(nativeReader.apply(child.getNativeTarget()))) {
                            if (disableTeleVipItem(child)) {
                                if (child.getKey() != null) affectedKeys.add(child.getKey());
                                childDisabled = true;
                            }
                        }
                    }
                }
                if (childDisabled) {
                    item.syncEnableFromChildren();
                    if (item.getKey() != null) affectedKeys.add(item.getKey());
                }
            } else if (item.hasNativeEquivalent() && isItemActive(item)
                    && Boolean.TRUE.equals(nativeReader.apply(item.getNativeTarget()))) {
                if (disableTeleVipItem(item) && item.getKey() != null) {
                    affectedKeys.add(item.getKey());
                }
            }
        }
        boolean deletedChanged = false;
        for (ConfigItem scope : new ConfigItem[]{showDeletedPrivate, showDeletedGroups, showDeletedChannels}) {
            if (scope != null && scope.hasNativeEquivalent() && isItemActive(scope)
                    && Boolean.TRUE.equals(nativeReader.apply(scope.getNativeTarget()))) {
                if (disableTeleVipItem(scope)) {
                    deletedChanged = true;
                }
            }
        }
        if (deletedChanged) {
            syncShowDeletedMaster();
            affectedKeys.add(Keys.ShowDeletedMessages);
        }
        return affectedKeys;
    }

    private static void syncShowDeletedMaster() {
        if (showDeletedMessages != null) {
            showDeletedMessages.setEnable(isShowDeletedAnyEnabled());
        }
    }

    private static void syncExpandableParents() {
        for (ConfigItem item : items) {
            if (item != null && item.getType() == ConfigItem.EXPANDABLE_SWITCH) {
                item.syncEnableFromChildren();
            }
        }
    }

    public static List<ConfigItem> getItems() {
        return items;
    }

    public static void readFeature() {
        syncToggleableFeatures();
        if (baseHooksInstalled) return;
        baseHooksInstalled = true;
        try {
            if (!ClientManager.is(ClientManager.Client.Telegraph)
                    && !ClientManager.is(ClientManager.Client.Nekogram)
                    && !ClientManager.is(ClientManager.Client.Cherrygram)) {
                ChatHook.init();
                CopyNameHook.init();
                EditOnlineTextView.init();
            }
            AlwaysSaveMedia.init();
            if (ClientManager.is(ClientManager.Client.Telegraph)) {
                Telegraph.removeAd();
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private static void syncToggleableFeatures() {
        try {
            boolean hidePhoneInited = false;
            for (ConfigItem item : items) {
                if (item == null || item.isNativeBuiltIn()) continue;
                if (item.getType() == ConfigItem.EXPANDABLE_SWITCH) {
                    if (item.getChildren() != null) {
                        for (ConfigItem child : item.getChildren()) {
                            if (child != null && !child.isNativeBuiltIn()
                                    && child.getType() == ConfigItem.SWITCH && child.isEnable()) {
                                child.run();
                            }
                        }
                    }
                    continue;
                }
                if (item.getType() != ConfigItem.SWITCH && item.getIntValue() == 0) continue;
                if (item.isEnable() || (item.getType() == ConfigItem.TEXT && item.getIntValue() > 0)) {
                    item.run();
                    if (item == hidePhone) {
                        hidePhoneInited = true;
                    }
                }
            }

            if (alwaysShowProxy != null && !alwaysShowProxy.isNativeBuiltIn()) {
                AlwaysShowProxy.init();
            }
            if (proxyScraper != null && !proxyScraper.isNativeBuiltIn()) {
                ProxyScraper.init();
            }
            if (alwaysShowDownloads != null && !alwaysShowDownloads.isNativeBuiltIn()) {
                AlwaysShowDownloads.init();
            }
            if (unlimitedPinnedChats != null && !unlimitedPinnedChats.isNativeBuiltIn()) {
                LocalPinnedChats.init();
            }
            // Register HidePhone hooks unconditionally (no-op in MODE_OFF) so Experimental mode toggles work without restart.
            if (hidePhone != null && !hidePhoneInited) {
                HidePhone.init();
            }
            if (liquidGlass != null && !liquidGlass.isNativeBuiltIn() && LiquidGlass.isSupported()) {
                LiquidGlass.init();
            }
            if (showUserID != null && !showUserID.isNativeBuiltIn()) {
                ShowProfileIdDc.init();
            }
            if (EnableNewsFeed.isSupported()) {
                EnableNewsFeed.init();
            }
            if (hideBottomBarTabs != null && !hideBottomBarTabs.isNativeBuiltIn()
                    && HideBottomBarTabs.isSupported()) {
                HideBottomBarTabs.init();
            }
            if (hideNewChatButton != null && !hideNewChatButton.isNativeBuiltIn()) {
                HideNewChatButton.init();
            }
            if (hideSponsoredAds != null && !hideSponsoredAds.isNativeBuiltIn()) {
                HideSponsoredAds.init();
            }
            if (showDeletedMessages != null && !showDeletedMessages.isNativeBuiltIn()) {
                if (isShowDeletedAnyEnabled()) {
                    ShowDeletedMessages.init();
                } else {
                    ShowDeletedMessages.initMenuHooks();
                }
            }
            if (messageFilters != null && !messageFilters.isNativeBuiltIn()) {
                MessageFilterHooks.init();
            }
            if (translatorProvider != null && !translatorProvider.isNativeBuiltIn()) {
                TranslatorHooks.init();
            }
            if (MediaFileSizeConfig.isEnabled()) {
                ShowMediaFileSize.init();
            }
            ForwardAsCopyHelper.init();
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    public static void refreshLiveUiForKey(String key) {
        if (key == null) return;
        try {
            if (Keys.HidePhone.equals(key)) {
                HidePhone.refreshAll();
            } else if (Keys.AlwaysShowProxy.equals(key)) {
                AlwaysShowProxy.refreshAll();
            } else if (Keys.AlwaysShowDownloads.equals(key)) {
                AlwaysShowDownloads.refreshAll();
            } else if (Keys.HideBottomBarTabs.equals(key) && HideBottomBarTabs.isSupported()) {
                HideBottomBarTabs.refreshAll();
            } else if (Keys.HideNewChatButton.equals(key)) {
                HideNewChatButton.refreshAll();
            } else if (Keys.LiquidGlass.equals(key) && LiquidGlass.isSupported()) {
                LiquidGlass.refreshAll();
            } else if (Keys.MessageFilters.equals(key)) {
                MessageFilterHooks.refreshVisibleViews();
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private static void refreshLiveUiFeatures() {
        try {
            if (alwaysShowProxy != null && alwaysShowProxy.hasNativeEquivalent()) {
                AlwaysShowProxy.refreshAll();
            }
            if (alwaysShowDownloads != null && alwaysShowDownloads.hasNativeEquivalent()) {
                AlwaysShowDownloads.refreshAll();
            }
            if (hideBottomBarTabs != null && HideBottomBarTabs.isSupported()) {
                HideBottomBarTabs.refreshAll();
            }
            if (hideNewChatButton != null && hideNewChatButton.hasNativeEquivalent()) {
                HideNewChatButton.refreshAll();
            }
            if (liquidGlass != null && liquidGlass.hasNativeEquivalent() && LiquidGlass.isSupported()) {
                LiquidGlass.refreshAll();
            }
            if (hidePhone != null && hidePhone.hasNativeEquivalent()) {
                HidePhone.refreshAll();
            }
            if (messageFilters != null && messageFilters.hasNativeEquivalent()) {
                MessageFilterHooks.refreshVisibleViews();
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    public static boolean isShowDeletedAnyEnabled() {
        return (showDeletedPrivate != null && showDeletedPrivate.isEnable()) ||
                (showDeletedGroups != null && showDeletedGroups.isEnable()) ||
                (showDeletedChannels != null && showDeletedChannels.isEnable());
    }

    public static boolean isGhostMode() {
        return (hideSeen != null && hideSeen.isEnable()) ||
                (hideSeenPrivateChat != null && hideSeenPrivateChat.isEnable()) ||
                (hideSeenChannel != null && hideSeenChannel.isEnable()) ||
                (hideStoryView != null && hideStoryView.isEnable()) ||
                (hideTyping != null && hideTyping.isEnable()) ||
                (hideOnline != null && hideOnline.isEnable()) ||
                (markReadAfterSend != null && markReadAfterSend.isEnable());
    }

}
