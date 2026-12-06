package com.magiii.televipnext.Configs;

/**
 * Shared obfuscation mapping keys for client-native config bindings,
 * referenced by both {@link NativeFeatureRegistry} and
 * {@code com.magiii.televipnext.obfuscate.auto.ClientNativeSettingsResolver}.
 */
public final class NativeMappingKeys {

    private NativeMappingKeys() {}

    // NekoConfigItem (Nagram / NagramXF / Momogram)
    public static final String NEKO_CONFIG_ITEM = "NekoConfigItem";

    // Cherrygram Kotlin boolean delegates
    public static final String CG_HIDE_PHONE = "native.cg.CherrygramHidePhone";
    public static final String CG_SHOW_ID_DC = "native.cg.CherrygramShowIdDc";
    public static final String CG_SHOW_SECONDS = "native.cg.CherrygramShowSeconds";
    public static final String CG_HIDE_STORIES = "native.cg.CherrygramHideStories";
    public static final String CG_UPLOAD_SPEED = "native.cg.CherrygramUploadSpeed";
    public static final String CG_DISABLE_SWIPE_TO_NEXT = "native.cg.CherrygramDisableSwipeToNext";

    // Nagram ghost-mode static boolean caches
    public static final String NAGRAM_SEND_READ_MESSAGE_PACKETS = "native.nagram.SendReadMessagePackets";
    public static final String NAGRAM_SEND_ONLINE_PACKETS = "native.nagram.SendOnlinePackets";
    public static final String NAGRAM_SEND_UPLOAD_PROGRESS = "native.nagram.SendUploadProgress";
    public static final String NAGRAM_SEND_READ_STORY_PACKETS = "native.nagram.SendReadStoryPackets";
    public static final String NAGRAM_MARK_READ_AFTER_SEND = "native.nagram.MarkReadAfterSend";

    // Nekogram static boolean / int caches
    public static final String NEKO_ID_TYPE = "native.neko.IdType";
    public static final String NEKO_FORMAT_TIME_WITH_SECONDS = "native.neko.FormatTimeWithSeconds";
    public static final String NEKO_DISABLE_NUMBER_ROUNDING = "native.neko.DisableNumberRounding";
    public static final String NEKO_HIDE_STORIES = "native.neko.HideStories";
    public static final String NEKO_IGNORE_CONTENT_RESTRICTION = "native.neko.IgnoreContentRestriction";
    public static final String NEKO_DISABLE_JUMP_TO_NEXT_CHANNEL = "native.neko.DisableJumpToNextChannel";

    // Telegraph static boolean caches
    public static final String TG_SCRATCH_NUMBER = "native.tg.TelegraphScratchNumber";
    public static final String TG_TIME_WITH_SECONDS = "native.tg.TelegraphTimeWithSeconds";
    public static final String TG_BOOST_UPLOAD_SPEED = "native.tg.TelegraphBoostUploadSpeed";
    public static final String TG_MAIN_PAGE_SHOW_DOWNLOADS = "native.tg.TelegraphMainPageShowDownloads";
    public static final String TG_MAIN_PAGE_SHOW_STORIES = "native.tg.TelegraphMainPageShowStories";
    public static final String TG_SHOW_SHORT_MEMBER = "native.tg.TelegraphShowShortMember";
    public static final String TG_JUMP_NEXT_CHANNEL = "native.tg.TelegraphJumpNextChannel";

    // Mercurygram static boolean caches
    public static final String MG_DISABLE_AUTO_UPDATE = "native.mg.DisableAutoUpdate";
    public static final String MG_REMOVE_ADS_AND_PROXY_SPONSOR = "native.mg.RemoveAdsAndProxySponsor";

    // Plus Messenger static boolean caches
    public static final String PLUS_SHOW_ID_IN_PROFILE = "native.plus.ShowIdInProfile";
}
