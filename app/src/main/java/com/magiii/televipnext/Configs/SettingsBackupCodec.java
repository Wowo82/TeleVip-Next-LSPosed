package com.magiii.televipnext.Configs;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.language.Keys;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java portable export/import codec for TeleVip Next app-wide Settings configurations.
 * <p>
 * Strict architectural boundary:
 * <ul>
 *     <li><b>Included (strict allowlist)</b>: App-wide portable preferences (Privacy, Stories, Messages/Anti-Delete style,
 *         Media, Connections/Proxy Scraper, UI/Appearance/Liquid Glass/Bottom Bar/Theme/Language, Premium/Other/Updates,
 *         generic Message Filter rules, and Translator provider settings).</li>
 *     <li><b>Excluded unconditionally</b>: Account-scoped personal state (belongs in Vault:
 *         {@code LocalPinnedDialogIds_*}, {@code LocalAllChatsIndex_*}, {@code showDeletedExcludedChats},
 *         Message Filter {@code shadowBans}, {@code whitelistedChats}, and per-rule chat bindings),
 *         as well as runtime/HTTP caches ({@code ProxyScraperPeerCache}, ETag caches, {@code WelcomeGate}).</li>
 *     <li><b>Sensitive secrets</b>: Translator API keys ({@code deeplApiKey}, {@code openaiApiKey}) are stripped
 *         by default unless explicitly opted in via {@code includeApiKeys = true}.</li>
 * </ul>
 */
public final class SettingsBackupCodec {

    public static final String FORMAT_ID = "televip_settings";
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_JSON_BYTES = 2 * 1024 * 1024;

    public static final String CAT_PRIVACY = "privacy";
    public static final String CAT_STORIES = "stories";
    public static final String CAT_MESSAGES = "messages";
    public static final String CAT_MEDIA = "media";
    public static final String CAT_CONNECTIONS = "connections";
    public static final String CAT_APPEARANCE = "appearance";
    public static final String CAT_OTHER = "other";
    public static final String CAT_FILTERS = "filters";
    public static final String CAT_TRANSLATOR = "translator";

    private enum ValueType {
        BOOLEAN, INT, STRING
    }

    private static final class PrefSpec {
        final String key;
        final ValueType type;
        final String category;

        PrefSpec(String key, ValueType type, String category) {
            this.key = key;
            this.type = type;
            this.category = category;
        }
    }

    private static final Map<String, PrefSpec> ALLOWLIST = new LinkedHashMap<>();
    private static final Set<String> LEGACY_MIGRATION_KEYS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            Keys.HidePhone,
            Keys.DisableStories,
            Keys.ShowDeletedMessages,
            Keys.DownloadSpeed,
            Keys.AlwaysShowProxy,
            Keys.TelegramPremium,
            Keys.SayWhereCopyCameFrom + "Int"
    )));

    private static final Gson COMPACT_GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static {
        // Privacy / Ghost Mode
        allow(Keys.HideSeenPrivateChat, ValueType.BOOLEAN, CAT_PRIVACY);
        allow(Keys.HideSeenChannel, ValueType.BOOLEAN, CAT_PRIVACY);
        allow(Keys.MarkReadAfterSend, ValueType.BOOLEAN, CAT_PRIVACY);
        allow(Keys.HideTyping, ValueType.BOOLEAN, CAT_PRIVACY);
        allow(Keys.HideStoryView, ValueType.BOOLEAN, CAT_PRIVACY);
        allow(Keys.HidePhone + "Int", ValueType.INT, CAT_PRIVACY);
        allow(Keys.HideOnline, ValueType.BOOLEAN, CAT_PRIVACY);

        // Stories
        allow(Keys.HideStoriesChatList, ValueType.BOOLEAN, CAT_STORIES);
        allow(Keys.HideStoriesRings, ValueType.BOOLEAN, CAT_STORIES);
        allow(Keys.HideStoriesProfile, ValueType.BOOLEAN, CAT_STORIES);
        allow(Keys.DisableStoriesPosting, ValueType.BOOLEAN, CAT_STORIES);

        // Messages & Anti-Delete behavior/style (showDeletedExcludedChats is strictly excluded -> Vault)
        allow(Keys.ShowDeletedPrivate, ValueType.BOOLEAN, CAT_MESSAGES);
        allow(Keys.ShowDeletedGroups, ValueType.BOOLEAN, CAT_MESSAGES);
        allow(Keys.ShowDeletedChannels, ValueType.BOOLEAN, CAT_MESSAGES);
        allow(Keys.ShowMessageID, ValueType.BOOLEAN, CAT_MESSAGES);
        allow(Keys.ShowForwardedDate, ValueType.BOOLEAN, CAT_MESSAGES);
        allow(Keys.SaveEditsHistory, ValueType.BOOLEAN, CAT_MESSAGES);
        allow(Keys.RevealSpoilers, ValueType.BOOLEAN, CAT_MESSAGES);
        allow("showDeletedIgnoreBots", ValueType.BOOLEAN, CAT_MESSAGES);
        allow("showDeletedIgnoreOwn", ValueType.BOOLEAN, CAT_MESSAGES);
        allow("showDeletedArchiveEnabled", ValueType.BOOLEAN, CAT_MESSAGES);
        allow("showDeletedSaveMedia", ValueType.BOOLEAN, CAT_MESSAGES);
        allow("showDeletedHighlightBubble", ValueType.BOOLEAN, CAT_MESSAGES);
        allow("showDeletedBadgePartsMask", ValueType.INT, CAT_MESSAGES);
        allow("showDeletedColorPresetInt", ValueType.INT, CAT_MESSAGES);
        allow("showDeletedTtlDaysInt", ValueType.INT, CAT_MESSAGES);

        // Media & File Size
        allow(Keys.SecretMediaSave, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.PreventMedia, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.EnableSavingStories, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.EnableVoiceMessageSaving, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.ShowMediaFileSize, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizePhoto, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeVideo, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeRoundVideo, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeGif, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeDocument, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeMusic, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeVoice, ValueType.BOOLEAN, CAT_MEDIA);
        allow(Keys.MediaFileSizeSticker, ValueType.BOOLEAN, CAT_MEDIA);

        // Connections & Proxy Scraper (ProxyScraperPeerCache is strictly excluded)
        allow(Keys.DownloadSpeed + "Int", ValueType.INT, CAT_CONNECTIONS);
        allow(Keys.UploadSpeed, ValueType.BOOLEAN, CAT_CONNECTIONS);
        allow(Keys.ProxyScraper, ValueType.BOOLEAN, CAT_CONNECTIONS);
        allow(Keys.ProxyScraperMaxCount, ValueType.INT, CAT_CONNECTIONS);
        allow(Keys.ProxyScraperFetchMode, ValueType.INT, CAT_CONNECTIONS);
        allow(Keys.ProxyScraperChannels, ValueType.STRING, CAT_CONNECTIONS);

        // UI & Appearance
        allow(Keys.UiStyle, ValueType.INT, CAT_APPEARANCE);
        allow(Keys.ChristmasMode, ValueType.INT, CAT_APPEARANCE);
        allow(Keys.Language, ValueType.STRING, CAT_APPEARANCE);
        allow(Keys.BottomTabSlot2Mode, ValueType.INT, CAT_APPEARANCE);
        allow(Keys.BottomTabSlot3Mode, ValueType.INT, CAT_APPEARANCE);
        allow(Keys.HideBottomTabContacts, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.EnableNewsFeed, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.HideBottomTabSettingsCalls, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.HideBottomTabProfile, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.HideNewChatButton, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.HidePinnedMessages, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.DisableChannelSwipeBack, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.DisableProfileSwipeBack, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.DisableNextChannel, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.HideProxySponsor, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.HideSponsoredAds, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.ShowUserID, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.ShowMutualContactBadge, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.ShowTimeSeconds, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.DisableNumberRounding, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.AlwaysShowProxy + "Int", ValueType.INT, CAT_APPEARANCE);
        allow(Keys.AlwaysShowDownloads, ValueType.BOOLEAN, CAT_APPEARANCE);
        allow(Keys.Calendar + "Int", ValueType.INT, CAT_APPEARANCE);
        allow(Keys.LiquidGlass + "Int", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassOpacityInt", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassBubbleOpacityInt", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassIntensityInt", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassThicknessInt", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassRefractIndexInt", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassChromaticInt", ValueType.INT, CAT_APPEARANCE);
        allow("LiquidGlassExpandAll", ValueType.BOOLEAN, CAT_APPEARANCE);

        // Premium toggles, Copy Attribution, Updates & Experimental
        // (LocalPinnedDialogIds_* and LocalAllChatsIndex_* are strictly excluded -> Vault)
        allow(Keys.LocalPremiumStatus, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CustomDefaultFolder, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.UnlimitedPinnedChats, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.RemovesContentSaving, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.SayWhereCopyCameFrom, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrSender, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrChat, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrMessageId, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrDate, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrTime, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrLinks, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.CopyAttrPrefix, ValueType.INT, CAT_OTHER);
        allow(Keys.CopyAttrStyle, ValueType.INT, CAT_OTHER);
        allow(Keys.CopyAttrPosition, ValueType.INT, CAT_OTHER);
        allow(Keys.CopyAttrSpacing, ValueType.INT, CAT_OTHER);
        allow(Keys.HideUpdateApp, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.FixTLError, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.DisableAppLogging, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.AutoUpdateCheck, ValueType.BOOLEAN, CAT_OTHER);
        allow(Keys.AllowNativeClientFeatures, ValueType.BOOLEAN, CAT_OTHER);
    }

    private static void allow(String key, ValueType type, String category) {
        ALLOWLIST.put(key, new PrefSpec(key, type, category));
    }

    private SettingsBackupCodec() {}

    public static final class ExportOutcome {
        public final String json;
        public final int settingCount;
        public final int filterRuleCount;
        public final boolean includesApiKeys;

        public ExportOutcome(String json, int settingCount, int filterRuleCount, boolean includesApiKeys) {
            this.json = json;
            this.settingCount = settingCount;
            this.filterRuleCount = filterRuleCount;
            this.includesApiKeys = includesApiKeys;
        }
    }

    public static final class PortableFilterConfig {
        public final boolean enabled;
        public final int displayMode;
        public final boolean hideBlockedUsers;
        public final boolean maskChatListPreview;
        public final boolean blockMediaAutoDownload;
        public final boolean suppressNotifications;
        public final boolean filterForwardSource;
        public final boolean neverFilterOwnMessages;
        public final List<MessageFilterConfig.FilterRule> rules;

        public PortableFilterConfig(
                boolean enabled,
                int displayMode,
                boolean hideBlockedUsers,
                boolean maskChatListPreview,
                boolean blockMediaAutoDownload,
                boolean suppressNotifications,
                boolean filterForwardSource,
                boolean neverFilterOwnMessages,
                List<MessageFilterConfig.FilterRule> rules) {
            this.enabled = enabled;
            this.displayMode = MessageFilterConfig.normalizeDisplayMode(displayMode);
            this.hideBlockedUsers = hideBlockedUsers;
            this.maskChatListPreview = maskChatListPreview;
            this.blockMediaAutoDownload = blockMediaAutoDownload;
            this.suppressNotifications = suppressNotifications;
            this.filterForwardSource = filterForwardSource;
            this.neverFilterOwnMessages = neverFilterOwnMessages;
            this.rules = rules != null ? Collections.unmodifiableList(new ArrayList<>(rules)) : Collections.emptyList();
        }
    }

    public static final class ParseResult {
        public final boolean validFormat;
        public final boolean isVaultBackup;
        public final boolean unsupportedVersion;
        public final int schemaVersion;
        public final long exportedAtMs;
        public final String appVersion;
        public final boolean hasApiKeys;
        public final Map<String, Object> flatSettings;
        public final Map<String, Integer> categoryCounts;
        public final PortableFilterConfig messageFilters;
        public final TranslatorConfig.State translator;

        public ParseResult(
                boolean validFormat,
                boolean isVaultBackup,
                boolean unsupportedVersion,
                int schemaVersion,
                long exportedAtMs,
                String appVersion,
                boolean hasApiKeys,
                Map<String, Object> flatSettings,
                Map<String, Integer> categoryCounts,
                PortableFilterConfig messageFilters,
                TranslatorConfig.State translator) {
            this.validFormat = validFormat;
            this.isVaultBackup = isVaultBackup;
            this.unsupportedVersion = unsupportedVersion;
            this.schemaVersion = schemaVersion;
            this.exportedAtMs = Math.max(0L, exportedAtMs);
            this.appVersion = appVersion != null ? appVersion : "";
            this.hasApiKeys = hasApiKeys;
            this.flatSettings = flatSettings != null
                    ? Collections.unmodifiableMap(new LinkedHashMap<>(flatSettings))
                    : Collections.emptyMap();
            this.categoryCounts = categoryCounts != null
                    ? Collections.unmodifiableMap(new LinkedHashMap<>(categoryCounts))
                    : Collections.emptyMap();
            this.messageFilters = messageFilters;
            this.translator = translator;
        }

        public static ParseResult invalid(boolean isVaultBackup, boolean unsupportedVersion) {
            return new ParseResult(
                    false, isVaultBackup, unsupportedVersion, 0, 0L, "", false,
                    Collections.emptyMap(), Collections.emptyMap(), null, null);
        }

        public int totalSettingItems() {
            int total = flatSettings.size();
            if (messageFilters != null) total++;
            if (translator != null) total++;
            return total;
        }

        public int filterRuleCount() {
            return messageFilters != null ? messageFilters.rules.size() : 0;
        }
    }

    public static final class ApplyPlan {
        public final Map<String, Object> valuesToWrite;
        public final Set<String> keysToRemove;
        public final int appliedSettingCount;

        public ApplyPlan(Map<String, Object> valuesToWrite, Set<String> keysToRemove, int appliedSettingCount) {
            this.valuesToWrite = Collections.unmodifiableMap(new LinkedHashMap<>(valuesToWrite));
            this.keysToRemove = Collections.unmodifiableSet(new LinkedHashSet<>(keysToRemove));
            this.appliedSettingCount = appliedSettingCount;
        }
    }

    // =========================================================================
    // EXPORT
    // =========================================================================

    /**
     * Exports all allowlisted portable app-wide settings from {@code prefsSnapshot} to canonical JSON.
     * Account-scoped state and runtime caches are strictly excluded; Translator API keys are stripped
     * unless {@code includeApiKeys} is {@code true}.
     */
    public static ExportOutcome exportToJson(
            Map<String, Object> prefsSnapshot,
            String appVersion,
            boolean includeApiKeys) {
        Map<String, Object> snap = prefsSnapshot != null ? prefsSnapshot : Collections.emptyMap();

        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT_ID);
        root.addProperty("version", SCHEMA_VERSION);
        root.addProperty("exported_at", System.currentTimeMillis());
        if (appVersion != null && !appVersion.trim().isEmpty()) {
            root.addProperty("app_version", appVersion.trim());
        }

        JsonObject settingsObj = new JsonObject();
        int flatCount = 0;
        for (PrefSpec spec : ALLOWLIST.values()) {
            Object raw = snap.get(spec.key);
            if (raw == null) continue;
            if (spec.type == ValueType.BOOLEAN && raw instanceof Boolean) {
                settingsObj.addProperty(spec.key, (Boolean) raw);
                flatCount++;
            } else if (spec.type == ValueType.INT && raw instanceof Number) {
                settingsObj.addProperty(spec.key, ((Number) raw).intValue());
                flatCount++;
            } else if (spec.type == ValueType.STRING && raw instanceof String) {
                settingsObj.addProperty(spec.key, (String) raw);
                flatCount++;
            }
        }

        // Message Filters (sanitized: no shadowBans, no whitelistedChats, no per-rule chat bindings)
        JsonObject filtersObj = null;
        int exportedFilterRules = 0;
        if (snap.containsKey(Keys.MessageFilters) || snap.containsKey(Keys.MessageFiltersData)) {
            MessageFilterConfig.State filterState = parseFilterStateFromSnapshot(snap);
            filtersObj = serializePortableFilters(filterState);
            exportedFilterRules = filtersObj.getAsJsonArray("rules").size();
        }

        // Translator Provider (API keys stripped unless includeApiKeys == true)
        JsonObject translatorObj = null;
        boolean actuallyIncludedApiKeys = false;
        if (snap.containsKey(Keys.TranslatorProvider) || snap.containsKey(Keys.TranslatorProviderData)) {
            TranslatorConfig.State trState = parseTranslatorStateFromSnapshot(snap);
            boolean hasKeys = !trState.deeplApiKey.isEmpty() || !trState.openaiApiKey.isEmpty();
            actuallyIncludedApiKeys = includeApiKeys && hasKeys;
            translatorObj = serializePortableTranslator(trState, includeApiKeys);
        }

        root.addProperty("includes_api_keys", actuallyIncludedApiKeys);
        root.add("settings", settingsObj);
        if (filtersObj != null) {
            root.add("message_filters", filtersObj);
        }
        if (translatorObj != null) {
            root.add("translator", translatorObj);
        }

        int totalCount = flatCount + (filtersObj != null ? 1 : 0) + (translatorObj != null ? 1 : 0);
        return new ExportOutcome(PRETTY_GSON.toJson(root) + "\n", totalCount, exportedFilterRules, actuallyIncludedApiKeys);
    }

    /**
     * Checks whether {@code prefsSnapshot} currently contains any non-empty Translator API keys.
     */
    public static boolean hasStoredApiKeys(Map<String, Object> prefsSnapshot) {
        if (prefsSnapshot == null) return false;
        if (!prefsSnapshot.containsKey(Keys.TranslatorProviderData)) return false;
        TranslatorConfig.State st = parseTranslatorStateFromSnapshot(prefsSnapshot);
        return !st.deeplApiKey.isEmpty() || !st.openaiApiKey.isEmpty();
    }

    // =========================================================================
    // PARSE & INSPECT
    // =========================================================================

    public static ParseResult parseFromJson(String rawJson) {
        if (rawJson == null || rawJson.length() > MAX_JSON_BYTES || rawJson.trim().isEmpty()) {
            return ParseResult.invalid(false, false);
        }
        String trimmed = stripUtf8Bom(rawJson).trim();
        if (!trimmed.startsWith("{")) {
            return ParseResult.invalid(false, false);
        }

        final JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(trimmed);
            if (!el.isJsonObject()) return ParseResult.invalid(false, false);
            root = el.getAsJsonObject();
        } catch (Throwable ignored) {
            return ParseResult.invalid(false, false);
        }

        String format = getString(root, "format", "");
        if ("televip_vault".equals(format)) {
            return ParseResult.invalid(true, false);
        }
        if (!FORMAT_ID.equals(format)) {
            return ParseResult.invalid(false, false);
        }

        int version = getInt(root, "version", 0);
        if (version <= 0 || version > SCHEMA_VERSION) {
            return ParseResult.invalid(false, version > SCHEMA_VERSION);
        }

        long exportedAt = getLong(root, "exported_at", 0L);
        String appVersion = getString(root, "app_version", "");

        Map<String, Object> flat = new LinkedHashMap<>();
        Map<String, Integer> catCounts = new LinkedHashMap<>();

        JsonElement settingsEl = root.get("settings");
        if (settingsEl != null && settingsEl.isJsonObject()) {
            JsonObject settingsObj = settingsEl.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : settingsObj.entrySet()) {
                PrefSpec spec = ALLOWLIST.get(entry.getKey());
                if (spec == null) continue;
                JsonElement valEl = entry.getValue();
                if (valEl == null || !valEl.isJsonPrimitive()) continue;
                JsonPrimitive prim = valEl.getAsJsonPrimitive();
                Object typed = null;
                if (spec.type == ValueType.BOOLEAN && prim.isBoolean()) {
                    typed = prim.getAsBoolean();
                } else if (spec.type == ValueType.INT && prim.isNumber()) {
                    try {
                        typed = prim.getAsInt();
                    } catch (Throwable ignored) {}
                } else if (spec.type == ValueType.STRING && prim.isString()) {
                    typed = prim.getAsString();
                }
                if (typed != null) {
                    flat.put(spec.key, typed);
                    incrementCount(catCounts, spec.category);
                }
            }
        }

        PortableFilterConfig filterCfg = null;
        JsonElement filtersEl = root.get("message_filters");
        if (filtersEl != null && filtersEl.isJsonObject()) {
            filterCfg = parsePortableFilters(filtersEl.getAsJsonObject());
            incrementCount(catCounts, CAT_FILTERS);
        }

        TranslatorConfig.State trState = null;
        boolean hasApiKeys = false;
        JsonElement trEl = root.get("translator");
        if (trEl != null && trEl.isJsonObject()) {
            trState = parsePortableTranslator(trEl.getAsJsonObject());
            hasApiKeys = !trState.deeplApiKey.isEmpty() || !trState.openaiApiKey.isEmpty();
            incrementCount(catCounts, CAT_TRANSLATOR);
        }

        return new ParseResult(
                true,
                false,
                false,
                version,
                exportedAt,
                appVersion,
                hasApiKeys,
                flat,
                catCounts,
                filterCfg,
                trState);
    }

    // =========================================================================
    // APPLY PLAN (MERGE vs RESET & APPLY — NEVER TOUCHES ACCOUNT STATE)
    // =========================================================================

    /**
     * Computes an atomic preference write/remove plan from {@code parsed} against {@code currentPrefs}.
     * <ul>
     *     <li><b>{@code resetFirst == false} (Merge)</b>: writes imported allowlisted keys, merges generic
     *         Message Filter rules while preserving existing rules/shadow-bans/whitelisted chats, and
     *         preserves existing Translator API keys when the imported backup omits them.</li>
     *     <li><b>{@code resetFirst == true} (Reset &amp; Apply)</b>: clears all allowlisted app-wide keys
     *         and legacy migration keys before applying imported values, while strictly preserving all
     *         account-scoped state ({@code LocalPinnedDialogIds_*}, {@code LocalAllChatsIndex_*},
     *         {@code showDeletedExcludedChats}, {@code shadowBans}, {@code whitelistedChats}) and
     *         runtime caches.</li>
     * </ul>
     */
    public static ApplyPlan buildApplyPlan(
            ParseResult parsed,
            Map<String, Object> currentPrefs,
            boolean resetFirst) {
        Map<String, Object> cur = currentPrefs != null ? currentPrefs : Collections.emptyMap();
        Map<String, Object> writes = new LinkedHashMap<>();
        Set<String> removals = new LinkedHashSet<>();

        if (parsed == null || !parsed.validFormat) {
            return new ApplyPlan(writes, removals, 0);
        }

        if (resetFirst) {
            removals.addAll(ALLOWLIST.keySet());
            removals.addAll(LEGACY_MIGRATION_KEYS);
            removals.add(Keys.TranslatorProvider);
            removals.add(Keys.TranslatorProviderData);
        }

        int applied = 0;
        for (Map.Entry<String, Object> e : parsed.flatSettings.entrySet()) {
            writes.put(e.getKey(), e.getValue());
            removals.remove(e.getKey());
            applied++;
        }

        // Message Filters: ALWAYS preserve account-scoped shadowBans & whitelistedChats!
        MessageFilterConfig.State existingFilters = parseFilterStateFromSnapshot(cur);
        if (parsed.messageFilters != null) {
            MessageFilterConfig.State nextFilters = buildMergedFilterState(
                    existingFilters, parsed.messageFilters, resetFirst);
            writes.put(Keys.MessageFilters, nextFilters.enabled);
            writes.put(Keys.MessageFiltersData, COMPACT_GSON.toJson(nextFilters));
            applied++;
        } else if (resetFirst) {
            // Reset app-wide filter options & global rules, while keeping account-scoped
            // shadowBans, whitelistedChats, and chat-only rules intact!
            MessageFilterConfig.State resetFilters = new MessageFilterConfig.State();
            resetFilters.shadowBans = copyShadowBans(existingFilters.shadowBans);
            resetFilters.whitelistedChats = copyChatRefs(existingFilters.whitelistedChats);
            if (existingFilters.rules != null) {
                for (MessageFilterConfig.FilterRule r : existingFilters.rules) {
                    if (r != null && isChatOnlyRule(r)) {
                        resetFilters.rules.add(r.copy());
                    }
                }
            }
            resetFilters.normalize();
            writes.put(Keys.MessageFilters, false);
            if (!resetFilters.shadowBans.isEmpty()
                    || !resetFilters.whitelistedChats.isEmpty()
                    || !resetFilters.rules.isEmpty()) {
                writes.put(Keys.MessageFiltersData, COMPACT_GSON.toJson(resetFilters));
            } else {
                removals.add(Keys.MessageFiltersData);
            }
        }

        // Translator Provider: in Merge mode, preserve existing device API keys when imported backup has none
        if (parsed.translator != null) {
            TranslatorConfig.State nextTr = parsed.translator.copy();
            if (!resetFirst) {
                TranslatorConfig.State curTr = parseTranslatorStateFromSnapshot(cur);
                if (nextTr.deeplApiKey.isEmpty() && !curTr.deeplApiKey.isEmpty()) {
                    nextTr.deeplApiKey = curTr.deeplApiKey;
                }
                if (nextTr.openaiApiKey.isEmpty() && !curTr.openaiApiKey.isEmpty()) {
                    nextTr.openaiApiKey = curTr.openaiApiKey;
                }
            }
            nextTr.normalize();
            writes.put(Keys.TranslatorProvider, nextTr.enabled);
            writes.put(Keys.TranslatorProviderData, COMPACT_GSON.toJson(nextTr));
            removals.remove(Keys.TranslatorProvider);
            removals.remove(Keys.TranslatorProviderData);
            applied++;
        }

        return new ApplyPlan(writes, removals, applied);
    }

    public static Set<String> getAllowlistedFlatKeys() {
        return Collections.unmodifiableSet(ALLOWLIST.keySet());
    }

    // =========================================================================
    // INTERNAL HELPERS
    // =========================================================================

    private static MessageFilterConfig.State parseFilterStateFromSnapshot(Map<String, Object> snap) {
        MessageFilterConfig.State state = null;
        Object rawData = snap.get(Keys.MessageFiltersData);
        if (rawData instanceof String && !((String) rawData).trim().isEmpty()) {
            try {
                state = COMPACT_GSON.fromJson((String) rawData, MessageFilterConfig.State.class);
            } catch (Throwable ignored) {}
        }
        if (state == null) {
            state = new MessageFilterConfig.State();
        }
        Object rawEnabled = snap.get(Keys.MessageFilters);
        if (rawEnabled instanceof Boolean) {
            state.enabled = (Boolean) rawEnabled;
        }
        state.normalize();
        return state;
    }

    private static TranslatorConfig.State parseTranslatorStateFromSnapshot(Map<String, Object> snap) {
        TranslatorConfig.State state = null;
        Object rawData = snap.get(Keys.TranslatorProviderData);
        if (rawData instanceof String && !((String) rawData).trim().isEmpty()) {
            try {
                state = COMPACT_GSON.fromJson((String) rawData, TranslatorConfig.State.class);
            } catch (Throwable ignored) {}
        }
        if (state == null) {
            state = new TranslatorConfig.State();
        }
        Object rawEnabled = snap.get(Keys.TranslatorProvider);
        if (rawEnabled instanceof Boolean) {
            state.enabled = (Boolean) rawEnabled;
        }
        state.normalize();
        return state;
    }

    private static JsonObject serializePortableFilters(MessageFilterConfig.State state) {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", state.enabled);
        obj.addProperty("display_mode", state.displayMode);
        obj.addProperty("hide_blocked_users", state.hideBlockedUsers);
        obj.addProperty("mask_chat_list_preview", state.maskChatListPreview);
        obj.addProperty("block_media_auto_download", state.blockMediaAutoDownload);
        obj.addProperty("suppress_notifications", state.suppressNotifications);
        obj.addProperty("filter_forward_source", state.filterForwardSource);
        obj.addProperty("never_filter_own_messages", state.neverFilterOwnMessages);

        JsonArray rulesArr = new JsonArray();
        if (state.rules != null) {
            for (MessageFilterConfig.FilterRule r : state.rules) {
                if (r == null || !r.isStructurallyValid()) continue;
                int catMask = r.chatScopeMask & MessageFilterConfig.SCOPE_ALL;
                // Skip chat-only rules tied strictly to personal dialog_ids so we neither leak nor broaden them
                if (catMask == MessageFilterConfig.SCOPE_NONE && r.hasIncludedChats()) {
                    continue;
                }
                JsonObject ro = new JsonObject();
                ro.addProperty("pattern", r.getEffectiveBlockPattern());
                ro.addProperty("whitelist_pattern", r.getEffectiveWhitelistPattern());
                if (r.label != null && !r.label.trim().isEmpty()) {
                    ro.addProperty("label", r.label.trim());
                }
                ro.addProperty("enabled", r.enabled);
                ro.addProperty("case_sensitive", r.caseSensitive);
                ro.addProperty("chat_scope_mask", catMask != 0 ? catMask : MessageFilterConfig.SCOPE_DEFAULT);
                ro.addProperty("type_mask", r.getEffectiveTypeMask());
                rulesArr.add(ro);
            }
        }
        obj.add("rules", rulesArr);
        return obj;
    }

    private static PortableFilterConfig parsePortableFilters(JsonObject obj) {
        boolean enabled = getBoolean(obj, "enabled", false);
        int displayMode = getInt(obj, "display_mode", MessageFilterConfig.MODE_COMPACT);
        boolean hideBlocked = getBoolean(obj, "hide_blocked_users", true);
        boolean maskChatList = getBoolean(obj, "mask_chat_list_preview", true);
        boolean blockMedia = getBoolean(obj, "block_media_auto_download", true);
        boolean suppressNotif = getBoolean(obj, "suppress_notifications", true);
        boolean filterFwd = getBoolean(obj, "filter_forward_source", true);
        boolean neverOwn = getBoolean(obj, "never_filter_own_messages", true);

        List<MessageFilterConfig.FilterRule> rules = new ArrayList<>();
        JsonElement rulesEl = obj.get("rules");
        if (rulesEl != null && rulesEl.isJsonArray()) {
            Set<String> seenKeys = new LinkedHashSet<>();
            for (JsonElement item : rulesEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) continue;
                JsonObject ro = item.getAsJsonObject();
                MessageFilterConfig.FilterRule r = new MessageFilterConfig.FilterRule(getString(ro, "pattern", ""));
                r.whitelistPattern = getString(ro, "whitelist_pattern", "");
                String lbl = getString(ro, "label", "");
                r.label = lbl.isEmpty() ? null : lbl;
                r.enabled = getBoolean(ro, "enabled", true);
                r.caseSensitive = getBoolean(ro, "case_sensitive", false);
                int catMask = getInt(ro, "chat_scope_mask", MessageFilterConfig.SCOPE_DEFAULT) & MessageFilterConfig.SCOPE_ALL;
                r.chatScopeMask = catMask != 0 ? catMask : MessageFilterConfig.SCOPE_DEFAULT;
                r.typeMask = getInt(ro, "type_mask", MessageFilterConfig.TYPE_MASK_ANY);
                r.includedChats = new ArrayList<>();
                r.excludedChats = new ArrayList<>();
                r.ensureDefaults();
                if (!r.isStructurallyValid()) continue;
                if (!seenKeys.add(r.dedupKey())) continue;
                rules.add(r);
                if (rules.size() >= MessageFilterConfig.MAX_RULES) break;
            }
        }
        return new PortableFilterConfig(
                enabled, displayMode, hideBlocked, maskChatList,
                blockMedia, suppressNotif, filterFwd, neverOwn, rules);
    }

    private static MessageFilterConfig.State buildMergedFilterState(
            MessageFilterConfig.State existing,
            PortableFilterConfig incoming,
            boolean resetFirst) {
        MessageFilterConfig.State next = new MessageFilterConfig.State();
        next.enabled = incoming.enabled;
        next.displayMode = incoming.displayMode;
        next.hideBlockedUsers = incoming.hideBlockedUsers;
        next.maskChatListPreview = incoming.maskChatListPreview;
        next.blockMediaAutoDownload = incoming.blockMediaAutoDownload;
        next.suppressNotifications = incoming.suppressNotifications;
        next.filterForwardSource = incoming.filterForwardSource;
        next.neverFilterOwnMessages = incoming.neverFilterOwnMessages;

        // Strictly preserve account-scoped personal lists in BOTH Merge and Reset & Apply
        next.shadowBans = copyShadowBans(existing.shadowBans);
        next.whitelistedChats = copyChatRefs(existing.whitelistedChats);

        Set<String> seenRuleKeys = new LinkedHashSet<>();
        if (existing.rules != null) {
            for (MessageFilterConfig.FilterRule r : existing.rules) {
                if (r == null) continue;
                // In Reset & Apply mode, preserve account-scoped chat-only rules untouched
                if (resetFirst && !isChatOnlyRule(r)) continue;
                MessageFilterConfig.FilterRule c = r.copy();
                c.ensureDefaults();
                if (!c.isStructurallyValid()) continue;
                if (seenRuleKeys.add(c.dedupKey())) {
                    next.rules.add(c);
                }
            }
        }
        for (MessageFilterConfig.FilterRule r : incoming.rules) {
            if (r == null) continue;
            MessageFilterConfig.FilterRule c = r.copy();
            c.ensureDefaults();
            if (!c.isStructurallyValid()) continue;
            if (seenRuleKeys.add(c.dedupKey()) && next.rules.size() < MessageFilterConfig.MAX_RULES) {
                next.rules.add(c);
            }
        }
        next.normalize();
        return next;
    }

    private static JsonObject serializePortableTranslator(TranslatorConfig.State state, boolean includeApiKeys) {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", state.enabled);
        obj.addProperty("provider", state.provider);
        obj.addProperty("unlock_chat_translate", state.unlockChatTranslate);
        obj.addProperty("auto_fallback", state.autoFallback);
        obj.addProperty("target_lang_override", state.targetLangOverride);
        obj.addProperty("deepl_custom_url", state.deeplCustomUrl);
        obj.addProperty("openai_base_url", state.openaiBaseUrl);
        obj.addProperty("openai_model", state.openaiModel);
        obj.addProperty("openai_prompt", state.openaiPrompt);
        if (includeApiKeys) {
            if (!state.deeplApiKey.isEmpty()) {
                obj.addProperty("deepl_api_key", state.deeplApiKey);
            }
            if (!state.openaiApiKey.isEmpty()) {
                obj.addProperty("openai_api_key", state.openaiApiKey);
            }
        }
        return obj;
    }

    private static TranslatorConfig.State parsePortableTranslator(JsonObject obj) {
        TranslatorConfig.State s = new TranslatorConfig.State();
        s.enabled = getBoolean(obj, "enabled", false);
        s.provider = getString(obj, "provider", TranslatorConfig.PROVIDER_GOOGLE);
        s.unlockChatTranslate = getBoolean(obj, "unlock_chat_translate", true);
        s.autoFallback = getBoolean(obj, "auto_fallback", true);
        s.targetLangOverride = getString(obj, "target_lang_override", "");
        s.deeplCustomUrl = getString(obj, "deepl_custom_url", "");
        s.openaiBaseUrl = getString(obj, "openai_base_url", TranslatorConfig.DEFAULT_OPENAI_BASE_URL);
        s.openaiModel = getString(obj, "openai_model", TranslatorConfig.DEFAULT_OPENAI_MODEL);
        s.openaiPrompt = getString(obj, "openai_prompt", "");
        s.deeplApiKey = getString(obj, "deepl_api_key", "");
        s.openaiApiKey = getString(obj, "openai_api_key", "");
        s.normalize();
        return s;
    }

    private static boolean isChatOnlyRule(MessageFilterConfig.FilterRule r) {
        return r != null
                && (r.chatScopeMask & MessageFilterConfig.SCOPE_ALL) == MessageFilterConfig.SCOPE_NONE
                && r.hasIncludedChats();
    }

    private static List<MessageFilterConfig.ShadowBanEntry> copyShadowBans(
            List<MessageFilterConfig.ShadowBanEntry> src) {
        List<MessageFilterConfig.ShadowBanEntry> out = new ArrayList<>();
        if (src != null) {
            for (MessageFilterConfig.ShadowBanEntry b : src) {
                if (b != null) out.add(b.copy());
            }
        }
        return out;
    }

    private static List<MessageFilterConfig.ChatRef> copyChatRefs(
            List<MessageFilterConfig.ChatRef> src) {
        List<MessageFilterConfig.ChatRef> out = new ArrayList<>();
        if (src != null) {
            for (MessageFilterConfig.ChatRef c : src) {
                if (c != null) out.add(c.copy());
            }
        }
        return out;
    }

    private static void incrementCount(Map<String, Integer> map, String key) {
        Integer prev = map.get(key);
        map.put(key, prev == null ? 1 : prev + 1);
    }

    private static String stripUtf8Bom(String s) {
        return (!s.isEmpty() && s.charAt(0) == '\uFEFF') ? s.substring(1) : s;
    }

    private static String getString(JsonObject obj, String key, String def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return def;
        try {
            return el.getAsString();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static int getInt(JsonObject obj, String key, int def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return def;
        try {
            return el.getAsInt();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static long getLong(JsonObject obj, String key, long def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return def;
        try {
            return el.getAsLong();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) return def;
        try {
            return el.getAsBoolean();
        } catch (Throwable ignored) {
            return def;
        }
    }
}
