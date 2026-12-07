package com.magiii.televipnext.Configs;

import com.google.gson.Gson;
import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.language.Keys;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SettingsBackupCodecTest {

    private static final Gson GSON = new Gson();

    @Test
    public void exportRoundTripPreservesAllPortableTypesAndExcludesAccountStateAndCaches() {
        Map<String, Object> prefs = new LinkedHashMap<>();

        // Portable app-wide settings across all types (boolean, int, String)
        prefs.put(Keys.HideSeenPrivateChat, true);
        prefs.put(Keys.HidePhone + "Int", 2);
        prefs.put(Keys.ShowDeletedPrivate, true);
        prefs.put("showDeletedBadgePartsMask", 7);
        prefs.put("showDeletedColorPresetInt", 2);
        prefs.put(Keys.ProxyScraper, true);
        prefs.put(Keys.ProxyScraperMaxCount, 50);
        prefs.put(Keys.ProxyScraperChannels, "ProxyMTProto,FastProxies");
        prefs.put(Keys.UiStyle, 1);
        prefs.put(Keys.Language, "vi");
        prefs.put("LiquidGlassOpacityInt", 55);
        prefs.put("LiquidGlassExpandAll", true);
        prefs.put(Keys.UnlimitedPinnedChats, true);
        prefs.put(Keys.CustomDefaultFolder, true);
        prefs.put(Keys.CopyAttrPrefix, 1);

        // Account-scoped state (MUST BE EXCLUDED -> belongs in Vault)
        prefs.put("LocalPinnedDialogIds_0", "-100111,-100222");
        prefs.put("LocalPinnedDialogIds_1", "999888");
        prefs.put("LocalAllChatsIndex_0", 2);
        prefs.put("showDeletedExcludedChats", "-100333\tPrivate Group");

        // Runtime / HTTP caches & one-time gates (MUST BE EXCLUDED)
        prefs.put(Keys.ProxyScraperPeerCache, "123:proxymtproto=999:888");
        prefs.put("ContributorsEtag", "\"abc\"");
        prefs.put("UpdateCacheJson", "{}");
        prefs.put("WelcomeJoinDismissed", true);
        prefs.put("UnknownRandomPref", "should_not_export");

        // Message Filters with BOTH generic rule AND personal data (shadowBans, whitelistedChats, chat-only rule)
        MessageFilterConfig.State fState = new MessageFilterConfig.State();
        fState.enabled = true;
        fState.displayMode = MessageFilterConfig.MODE_BLUR;

        MessageFilterConfig.FilterRule globalRule = new MessageFilterConfig.FilterRule("#ad|#promo");
        globalRule.label = "Ads";
        globalRule.chatScopeMask = MessageFilterConfig.SCOPE_CHANNELS | MessageFilterConfig.SCOPE_GROUPS;
        globalRule.addExcludedChat(-100999L, "My Secret Group");
        fState.rules.add(globalRule);

        MessageFilterConfig.FilterRule chatOnlyRule = new MessageFilterConfig.FilterRule("secret_keyword");
        chatOnlyRule.chatScopeMask = MessageFilterConfig.SCOPE_NONE;
        chatOnlyRule.addIncludedChat(-100888L, "Personal Chat");
        fState.rules.add(chatOnlyRule);

        fState.shadowBans.add(new MessageFilterConfig.ShadowBanEntry(555111L, "troll_user", "Troll"));
        fState.whitelistedChats.add(new MessageFilterConfig.ChatRef(-100777L, "Family Chat"));

        prefs.put(Keys.MessageFilters, true);
        prefs.put(Keys.MessageFiltersData, GSON.toJson(fState));

        // Translator with sensitive API keys
        TranslatorConfig.State tr = new TranslatorConfig.State();
        tr.enabled = true;
        tr.provider = TranslatorConfig.PROVIDER_OPENAI;
        tr.targetLangOverride = "vi";
        tr.openaiModel = "gpt-4.1-mini";
        tr.openaiApiKey = "sk-super-secret-openai-key";
        tr.deeplApiKey = "deepl-super-secret-key:fx";
        prefs.put(Keys.TranslatorProvider, true);
        prefs.put(Keys.TranslatorProviderData, GSON.toJson(tr));

        assertTrue(SettingsBackupCodec.hasStoredApiKeys(prefs));

        // Export with default includeApiKeys = false
        SettingsBackupCodec.ExportOutcome safeExport =
                SettingsBackupCodec.exportToJson(prefs, "1.2.3", false);

        assertFalse(safeExport.includesApiKeys);
        assertEquals(1, safeExport.filterRuleCount);

        // Verify zero leakage of account state, caches, private chat names, or API keys in raw JSON
        assertFalse(safeExport.json.contains("LocalPinnedDialogIds"));
        assertFalse(safeExport.json.contains("LocalAllChatsIndex"));
        assertFalse(safeExport.json.contains("showDeletedExcludedChats"));
        assertFalse(safeExport.json.contains("Private Group"));
        assertFalse(safeExport.json.contains("ProxyScraperPeerCache"));
        assertFalse(safeExport.json.contains("WelcomeJoinDismissed"));
        assertFalse(safeExport.json.contains("UnknownRandomPref"));
        assertFalse(safeExport.json.contains("troll_user"));
        assertFalse(safeExport.json.contains("Family Chat"));
        assertFalse(safeExport.json.contains("My Secret Group"));
        assertFalse(safeExport.json.contains("Personal Chat"));
        assertFalse(safeExport.json.contains("secret_keyword"));
        assertFalse(safeExport.json.contains("sk-super-secret-openai-key"));
        assertFalse(safeExport.json.contains("deepl-super-secret-key:fx"));

        // Parse back and verify all portable values intact
        SettingsBackupCodec.ParseResult parsed = SettingsBackupCodec.parseFromJson(safeExport.json);
        assertTrue(parsed.validFormat);
        assertFalse(parsed.isVaultBackup);
        assertFalse(parsed.unsupportedVersion);
        assertFalse(parsed.hasApiKeys);
        assertEquals("1.2.3", parsed.appVersion);
        assertEquals(Boolean.TRUE, parsed.flatSettings.get(Keys.HideSeenPrivateChat));
        assertEquals(2, parsed.flatSettings.get(Keys.HidePhone + "Int"));
        assertEquals("ProxyMTProto,FastProxies", parsed.flatSettings.get(Keys.ProxyScraperChannels));
        assertEquals("vi", parsed.flatSettings.get(Keys.Language));
        assertEquals(55, parsed.flatSettings.get("LiquidGlassOpacityInt"));
        assertEquals(Boolean.TRUE, parsed.flatSettings.get("LiquidGlassExpandAll"));

        assertNotNull(parsed.messageFilters);
        assertTrue(parsed.messageFilters.enabled);
        assertEquals(MessageFilterConfig.MODE_BLUR, parsed.messageFilters.displayMode);
        assertEquals(1, parsed.messageFilters.rules.size());
        assertEquals("#ad|#promo", parsed.messageFilters.rules.get(0).pattern);
        assertTrue(parsed.messageFilters.rules.get(0).excludedChats.isEmpty());

        assertNotNull(parsed.translator);
        assertTrue(parsed.translator.enabled);
        assertEquals(TranslatorConfig.PROVIDER_OPENAI, parsed.translator.provider);
        assertEquals("gpt-4.1-mini", parsed.translator.openaiModel);
        assertEquals("", parsed.translator.openaiApiKey);
        assertEquals("", parsed.translator.deeplApiKey);

        // Export with includeApiKeys = true preserves keys & marks hasApiKeys
        SettingsBackupCodec.ExportOutcome withKeys =
                SettingsBackupCodec.exportToJson(prefs, "1.2.3", true);
        assertTrue(withKeys.includesApiKeys);
        SettingsBackupCodec.ParseResult parsedWithKeys = SettingsBackupCodec.parseFromJson(withKeys.json);
        assertTrue(parsedWithKeys.validFormat);
        assertTrue(parsedWithKeys.hasApiKeys);
        assertEquals("sk-super-secret-openai-key", parsedWithKeys.translator.openaiApiKey);
        assertEquals("deepl-super-secret-key:fx", parsedWithKeys.translator.deeplApiKey);
    }

    @Test
    public void mergeModePreservesExistingApiKeysAndAccountScopedFilterLists() {
        // Existing device state has personal API key + shadowBan + whitelistedChat + existing rule
        Map<String, Object> existingPrefs = new LinkedHashMap<>();
        existingPrefs.put(Keys.HideTyping, true);
        existingPrefs.put("LocalPinnedDialogIds_0", "-100111");

        MessageFilterConfig.State curFilter = new MessageFilterConfig.State();
        curFilter.enabled = true;
        curFilter.rules.add(new MessageFilterConfig.FilterRule("existing_spam"));
        curFilter.shadowBans.add(new MessageFilterConfig.ShadowBanEntry(777L, "badguy", "Bad Guy"));
        curFilter.whitelistedChats.add(new MessageFilterConfig.ChatRef(-100500L, "Home"));
        existingPrefs.put(Keys.MessageFilters, true);
        existingPrefs.put(Keys.MessageFiltersData, GSON.toJson(curFilter));

        TranslatorConfig.State curTr = new TranslatorConfig.State();
        curTr.enabled = true;
        curTr.provider = TranslatorConfig.PROVIDER_OPENAI;
        curTr.openaiApiKey = "sk-my-existing-key";
        existingPrefs.put(Keys.TranslatorProvider, true);
        existingPrefs.put(Keys.TranslatorProviderData, GSON.toJson(curTr));

        // Incoming sanitized shareable config (no API keys, adds new filter rule, changes language)
        Map<String, Object> src = new LinkedHashMap<>();
        src.put(Keys.Language, "en");
        MessageFilterConfig.State incFilter = new MessageFilterConfig.State();
        incFilter.enabled = true;
        incFilter.rules.add(new MessageFilterConfig.FilterRule("new_promo"));
        src.put(Keys.MessageFilters, true);
        src.put(Keys.MessageFiltersData, GSON.toJson(incFilter));

        TranslatorConfig.State incTr = new TranslatorConfig.State();
        incTr.enabled = true;
        incTr.provider = TranslatorConfig.PROVIDER_GOOGLE;
        incTr.targetLangOverride = "en";
        src.put(Keys.TranslatorProvider, true);
        src.put(Keys.TranslatorProviderData, GSON.toJson(incTr));

        String json = SettingsBackupCodec.exportToJson(src, "1.0", false).json;
        SettingsBackupCodec.ParseResult parsed = SettingsBackupCodec.parseFromJson(json);

        SettingsBackupCodec.ApplyPlan mergePlan =
                SettingsBackupCodec.buildApplyPlan(parsed, existingPrefs, false);

        // Merge does not remove unspecified keys or account state
        assertTrue(mergePlan.keysToRemove.isEmpty());
        assertEquals("en", mergePlan.valuesToWrite.get(Keys.Language));

        // Existing API key preserved because imported JSON had empty API key
        TranslatorConfig.State mergedTr = GSON.fromJson(
                (String) mergePlan.valuesToWrite.get(Keys.TranslatorProviderData),
                TranslatorConfig.State.class);
        assertEquals(TranslatorConfig.PROVIDER_GOOGLE, mergedTr.provider);
        assertEquals("sk-my-existing-key", mergedTr.openaiApiKey);

        // Existing rule + incoming rule merged, AND shadowBans + whitelistedChats preserved
        MessageFilterConfig.State mergedFilter = GSON.fromJson(
                (String) mergePlan.valuesToWrite.get(Keys.MessageFiltersData),
                MessageFilterConfig.State.class);
        assertEquals(2, mergedFilter.rules.size());
        assertEquals(1, mergedFilter.shadowBans.size());
        assertEquals(777L, mergedFilter.shadowBans.get(0).peerId);
        assertEquals(1, mergedFilter.whitelistedChats.size());
        assertEquals(-100500L, mergedFilter.whitelistedChats.get(0).id);
    }

    @Test
    public void resetAndApplyClearsAppSettingsAndLegacyKeysWithoutTouchingVaultAccountState() {
        Map<String, Object> existingPrefs = new LinkedHashMap<>();
        existingPrefs.put(Keys.HideTyping, true);
        existingPrefs.put(Keys.HidePhone, true); // legacy migration key
        existingPrefs.put("LocalPinnedDialogIds_0", "-100111");
        existingPrefs.put("LocalAllChatsIndex_0", 2);
        existingPrefs.put("showDeletedExcludedChats", "-100222\tVIP");
        existingPrefs.put("WelcomeJoinDismissed", true);

        MessageFilterConfig.State curFilter = new MessageFilterConfig.State();
        curFilter.enabled = true;
        curFilter.rules.add(new MessageFilterConfig.FilterRule("old_rule"));
        curFilter.shadowBans.add(new MessageFilterConfig.ShadowBanEntry(321L, "spammer", "Spam"));
        curFilter.whitelistedChats.add(new MessageFilterConfig.ChatRef(-100999L, "Keep Me"));
        existingPrefs.put(Keys.MessageFilters, true);
        existingPrefs.put(Keys.MessageFiltersData, GSON.toJson(curFilter));

        // Minimal incoming backup (only sets UiStyle = 2, no filters section, no translator section)
        String minimalJson = SettingsBackupCodec.exportToJson(
                Collections.singletonMap(Keys.UiStyle, 2), "1.0", false).json;
        SettingsBackupCodec.ParseResult parsed = SettingsBackupCodec.parseFromJson(minimalJson);

        SettingsBackupCodec.ApplyPlan resetPlan =
                SettingsBackupCodec.buildApplyPlan(parsed, existingPrefs, true);

        // Clears allowlisted keys + legacy keys not present in backup
        assertTrue(resetPlan.keysToRemove.contains(Keys.HideTyping));
        assertTrue(resetPlan.keysToRemove.contains(Keys.HidePhone));
        assertTrue(resetPlan.keysToRemove.contains(Keys.DisableStories));
        assertTrue(resetPlan.keysToRemove.contains(Keys.TranslatorProviderData));
        // Imported key is written, NOT removed
        assertFalse(resetPlan.keysToRemove.contains(Keys.UiStyle));
        assertEquals(2, resetPlan.valuesToWrite.get(Keys.UiStyle));

        // NEVER touches account-scoped keys or runtime gates
        assertFalse(resetPlan.keysToRemove.contains("LocalPinnedDialogIds_0"));
        assertFalse(resetPlan.keysToRemove.contains("LocalAllChatsIndex_0"));
        assertFalse(resetPlan.keysToRemove.contains("showDeletedExcludedChats"));
        assertFalse(resetPlan.keysToRemove.contains("WelcomeJoinDismissed"));

        // Resets filter enabled/rules to defaults while STILL preserving shadowBans & whitelistedChats!
        assertEquals(Boolean.FALSE, resetPlan.valuesToWrite.get(Keys.MessageFilters));
        MessageFilterConfig.State afterResetFilter = GSON.fromJson(
                (String) resetPlan.valuesToWrite.get(Keys.MessageFiltersData),
                MessageFilterConfig.State.class);
        assertTrue(afterResetFilter.rules.isEmpty());
        assertEquals(1, afterResetFilter.shadowBans.size());
        assertEquals(321L, afterResetFilter.shadowBans.get(0).peerId);
        assertEquals(1, afterResetFilter.whitelistedChats.size());
        assertEquals(-100999L, afterResetFilter.whitelistedChats.get(0).id);
    }

    @Test
    public void rejectsVaultBackupsUnsupportedVersionsAndMalformedInput() {
        String vaultJson = "{\"format\":\"televip_vault\",\"version\":1,\"modules\":{}}";
        SettingsBackupCodec.ParseResult vaultRes = SettingsBackupCodec.parseFromJson(vaultJson);
        assertFalse(vaultRes.validFormat);
        assertTrue(vaultRes.isVaultBackup);
        assertFalse(vaultRes.unsupportedVersion);

        String futureJson = "{\"format\":\"televip_settings\",\"version\":99,\"settings\":{}}";
        SettingsBackupCodec.ParseResult futureRes = SettingsBackupCodec.parseFromJson(futureJson);
        assertFalse(futureRes.validFormat);
        assertFalse(futureRes.isVaultBackup);
        assertTrue(futureRes.unsupportedVersion);

        assertFalse(SettingsBackupCodec.parseFromJson(null).validFormat);
        assertFalse(SettingsBackupCodec.parseFromJson("").validFormat);
        assertFalse(SettingsBackupCodec.parseFromJson("not json").validFormat);
        assertFalse(SettingsBackupCodec.parseFromJson("[]").validFormat);
        assertFalse(SettingsBackupCodec.parseFromJson("{\"format\":\"other\",\"version\":1}").validFormat);

        // UTF-8 BOM handled cleanly + wrong value types skipped gracefully without failing parse
        String withBom = "\uFEFF{\"format\":\"televip_settings\",\"version\":1,"
                + "\"settings\":{\"HideTyping\":true,\"UiStyle\":\"not_an_int\",\"UnknownKey\":123}}";
        SettingsBackupCodec.ParseResult bomRes = SettingsBackupCodec.parseFromJson(withBom);
        assertTrue(bomRes.validFormat);
        assertEquals(1, bomRes.flatSettings.size());
        assertEquals(Boolean.TRUE, bomRes.flatSettings.get(Keys.HideTyping));
        assertNull(bomRes.flatSettings.get(Keys.UiStyle));
    }

    @Test
    public void resetAndApplyPreservesAccountScopedChatOnlyFilterRules() {
        MessageFilterConfig.State curFilters = new MessageFilterConfig.State();
        curFilters.enabled = true;

        MessageFilterConfig.FilterRule globalRule = new MessageFilterConfig.FilterRule("global_spam");
        globalRule.chatScopeMask = MessageFilterConfig.SCOPE_GROUPS;
        curFilters.rules.add(globalRule);

        MessageFilterConfig.FilterRule chatOnlyRule = new MessageFilterConfig.FilterRule("personal_rule");
        chatOnlyRule.chatScopeMask = MessageFilterConfig.SCOPE_NONE;
        chatOnlyRule.includedChats.add(new MessageFilterConfig.ChatRef(-100555L, "My Chat"));
        curFilters.rules.add(chatOnlyRule);

        Map<String, Object> curPrefs = new LinkedHashMap<>();
        curPrefs.put(Keys.MessageFilters, true);
        curPrefs.put(Keys.MessageFiltersData, GSON.toJson(curFilters));

        SettingsBackupCodec.ParseResult incoming = SettingsBackupCodec.parseFromJson(
                "{\"format\":\"televip_settings\",\"version\":1,\"settings\":{\"HideTyping\":true}}");
        assertTrue(incoming.validFormat);

        SettingsBackupCodec.ApplyPlan plan = SettingsBackupCodec.buildApplyPlan(incoming, curPrefs, true);
        MessageFilterConfig.State after = GSON.fromJson(
                (String) plan.valuesToWrite.get(Keys.MessageFiltersData),
                MessageFilterConfig.State.class);
        assertEquals(1, after.rules.size());
        assertEquals("personal_rule", after.rules.get(0).pattern);
        assertEquals(1, after.rules.get(0).includedChats.size());
        assertEquals(-100555L, after.rules.get(0).includedChats.get(0).id);
    }
}
