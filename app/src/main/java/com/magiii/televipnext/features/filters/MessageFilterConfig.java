package com.magiii.televipnext.features.filters;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.logging.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent configuration, rule models, Anti-AD presets, and JSON Import/Export
 * for TeleVip Next's Message Filters engine.
 */
public final class MessageFilterConfig {

    public static final int SCHEMA_VERSION = 2;
    public static final int MAX_RULES = 500;
    public static final int MAX_SHADOW_BANS = 500;

    // Display modes for matched messages inside ChatActivity
    public static final int MODE_HIDE = 0;
    public static final int MODE_COMPACT = 1;
    public static final int MODE_BLUR = 2;

    // Chat scope bitmask for rules (which chat categories a rule applies to)
    public static final int SCOPE_NONE = 0;
    public static final int SCOPE_CHANNELS = 1;
    public static final int SCOPE_GROUPS = 1 << 1;
    public static final int SCOPE_PRIVATE = 1 << 2;
    public static final int SCOPE_DEFAULT = SCOPE_CHANNELS | SCOPE_GROUPS;
    public static final int SCOPE_ALL = SCOPE_CHANNELS | SCOPE_GROUPS | SCOPE_PRIVATE;

    // Multi-select message-type bitmask (0 = Any / all message types)
    public static final int TYPE_MASK_ANY = 0;
    public static final int TYPE_BIT_LINK = 1;
    public static final int TYPE_BIT_BUTTON = 1 << 1;
    public static final int TYPE_BIT_MEDIA = 1 << 2;
    public static final int TYPE_BIT_FORWARDED = 1 << 3;
    public static final int TYPE_BIT_STICKER = 1 << 4;
    public static final int TYPE_BIT_BOT = 1 << 5;
    public static final int TYPE_MASK_ALL_KNOWN = TYPE_BIT_LINK | TYPE_BIT_BUTTON
            | TYPE_BIT_MEDIA | TYPE_BIT_FORWARDED | TYPE_BIT_STICKER | TYPE_BIT_BOT;

    // Built-in Anti-AD preset pack IDs
    public static final String PRESET_PROMO_AD = "promo_ad";
    public static final String PRESET_GAMBLING_CRYPTO = "gambling_crypto";
    public static final String PRESET_INLINE_BUTTONS = "inline_buttons";
    public static final String PRESET_FORWARDED_LINKS = "forwarded_links";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY_GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final AtomicInteger VERSION = new AtomicInteger(1);
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile State cachedState;

    private MessageFilterConfig() {}

    public static final class ChatRef {
        public long id;
        public String title;

        public ChatRef() {}

        public ChatRef(long id, String title) {
            this.id = normalizeDialogId(id);
            this.title = title != null && !title.trim().isEmpty() ? title.trim() : null;
        }

        public ChatRef copy() {
            return new ChatRef(id, title);
        }
    }

    public static final class FilterRule {
        public String id;
        public String pattern;
        public String whitelistPattern = "";
        public String label;
        public boolean enabled = true;
        public boolean caseSensitive = false;
        public int chatScopeMask = SCOPE_DEFAULT; // 0 = includedChats only, or bitmask of SCOPE_*
        public int typeMask = TYPE_MASK_ANY;
        public List<ChatRef> includedChats = new ArrayList<>();
        public List<ChatRef> excludedChats = new ArrayList<>();

        public FilterRule() {}

        public FilterRule(String pattern) {
            this.id = generateId();
            this.pattern = pattern != null ? pattern.trim() : "";
            this.whitelistPattern = "";
            this.enabled = true;
            this.chatScopeMask = SCOPE_DEFAULT;
            this.typeMask = TYPE_MASK_ANY;
        }

        public FilterRule copy() {
            FilterRule r = new FilterRule();
            r.id = id;
            r.pattern = pattern;
            r.whitelistPattern = whitelistPattern;
            r.label = label;
            r.enabled = enabled;
            r.caseSensitive = caseSensitive;
            r.chatScopeMask = chatScopeMask;
            r.typeMask = typeMask;
            if (includedChats != null) {
                for (ChatRef c : includedChats) {
                    if (c != null) r.includedChats.add(c.copy());
                }
            }
            if (excludedChats != null) {
                for (ChatRef c : excludedChats) {
                    if (c != null) r.excludedChats.add(c.copy());
                }
            }
            return r;
        }

        public List<ChatRef> getIncludedChats() {
            return normalizeChatRefList(includedChats);
        }

        public List<ChatRef> getExcludedChats() {
            return normalizeChatRefList(excludedChats);
        }

        public void addIncludedChat(long did, String title) {
            long norm = normalizeDialogId(did);
            if (norm == 0L) return;
            if (includedChats == null) includedChats = new ArrayList<>();
            upsertChatRef(includedChats, norm, title);
            if (excludedChats != null) {
                excludedChats.removeIf(c -> c != null && normalizeDialogId(c.id) == norm);
            }
        }

        public void addExcludedChat(long did, String title) {
            long norm = normalizeDialogId(did);
            if (norm == 0L) return;
            if (excludedChats == null) excludedChats = new ArrayList<>();
            upsertChatRef(excludedChats, norm, title);
        }

        public void removeExcludedChat(long did) {
            long norm = normalizeDialogId(did);
            if (norm == 0L || excludedChats == null) return;
            excludedChats.removeIf(c -> c != null && normalizeDialogId(c.id) == norm);
        }

        public String getIncludedChatTitle(long did) {
            return findChatRefTitle(includedChats, did);
        }

        public boolean includesChat(long did) {
            return containsChatRef(includedChats, did);
        }

        public boolean excludesChat(long did) {
            return containsChatRef(excludedChats, did);
        }

        public boolean hasIncludedChats() {
            return !getIncludedChats().isEmpty();
        }

        public int getEffectiveChatScopeMask() {
            int m = chatScopeMask & SCOPE_ALL;
            if (m == 0 && !hasIncludedChats()) {
                return SCOPE_DEFAULT;
            }
            return m;
        }

        public boolean hasCategoryScope() {
            return getEffectiveChatScopeMask() != SCOPE_NONE;
        }

        public int getEffectiveTypeMask() {
            return typeMask & TYPE_MASK_ALL_KNOWN;
        }

        public String getEffectiveBlockPattern() {
            return pattern != null ? pattern.trim() : "";
        }

        public String getEffectiveWhitelistPattern() {
            return whitelistPattern != null ? whitelistPattern.trim() : "";
        }

        public boolean isPureWhitelistRule() {
            return getEffectiveBlockPattern().isEmpty()
                    && getEffectiveTypeMask() == TYPE_MASK_ANY
                    && !getEffectiveWhitelistPattern().isEmpty();
        }

        public void ensureDefaults() {
            if (id == null || id.trim().isEmpty()) {
                id = generateId();
            }
            pattern = pattern != null ? pattern.trim() : "";
            whitelistPattern = whitelistPattern != null ? whitelistPattern.trim() : "";
            includedChats = normalizeChatRefList(includedChats);
            excludedChats = normalizeChatRefList(excludedChats);
            if (!includedChats.isEmpty() && !excludedChats.isEmpty()) {
                Set<Long> inclIds = new LinkedHashSet<>();
                for (ChatRef c : includedChats) inclIds.add(c.id);
                excludedChats.removeIf(c -> inclIds.contains(c.id));
            }
            int m = chatScopeMask & SCOPE_ALL;
            chatScopeMask = (m == 0 && includedChats.isEmpty()) ? SCOPE_DEFAULT : m;
            typeMask = getEffectiveTypeMask();
        }

        public String getDisplayLabel() {
            if (label != null && !label.trim().isEmpty()) {
                return label.trim();
            }
            List<String> blockTokens = parseKeywordTokens(getEffectiveBlockPattern());
            if (!blockTokens.isEmpty()) {
                return summarizeTokens(blockTokens);
            }
            List<String> whiteTokens = parseKeywordTokens(getEffectiveWhitelistPattern());
            if (!whiteTokens.isEmpty()) {
                return summarizeTokens(whiteTokens);
            }
            return typeMaskName(getEffectiveTypeMask());
        }

        public boolean isStructurallyValid() {
            return !getEffectiveBlockPattern().isEmpty()
                    || !getEffectiveWhitelistPattern().isEmpty()
                    || getEffectiveTypeMask() != TYPE_MASK_ANY;
        }

        public String dedupKey() {
            String blk = getEffectiveBlockPattern();
            String wht = getEffectiveWhitelistPattern();
            List<Long> sortedTargets = new ArrayList<>();
            for (ChatRef c : getIncludedChats()) {
                sortedTargets.add(c.id);
            }
            Collections.sort(sortedTargets);
            StringBuilder targetKey = new StringBuilder();
            for (int i = 0; i < sortedTargets.size(); i++) {
                if (i > 0) targetKey.append(',');
                targetKey.append(sortedTargets.get(i));
            }
            return targetKey
                    + "|" + getEffectiveChatScopeMask()
                    + "|" + (caseSensitive ? "C" : "I")
                    + "|" + getEffectiveTypeMask()
                    + "|" + (caseSensitive ? blk : blk.toLowerCase(Locale.US))
                    + "|" + (caseSensitive ? wht : wht.toLowerCase(Locale.US));
        }

        private static String summarizeTokens(List<String> tokens) {
            if (tokens.size() == 1) {
                String t = tokens.get(0);
                return t.length() > 36 ? t.substring(0, 35) + "\u2026" : t;
            }
            StringBuilder sb = new StringBuilder();
            int shown = Math.min(2, tokens.size());
            for (int i = 0; i < shown; i++) {
                if (i > 0) sb.append(", ");
                String t = tokens.get(i);
                sb.append(t.length() > 18 ? t.substring(0, 17) + "\u2026" : t);
            }
            if (tokens.size() > shown) {
                sb.append(" (+").append(tokens.size() - shown).append(')');
            }
            return sb.toString();
        }
    }

    public static final class ShadowBanEntry {
        public long peerId;
        public String username;
        public String displayName;

        public ShadowBanEntry() {}

        public ShadowBanEntry(long peerId, String username, String displayName) {
            this.peerId = normalizePeerId(peerId);
            this.username = username != null && !username.trim().isEmpty() ? username.trim() : null;
            this.displayName = displayName != null && !displayName.trim().isEmpty() ? displayName.trim() : null;
        }

        public ShadowBanEntry copy() {
            return new ShadowBanEntry(peerId, username, displayName);
        }

        public String getDisplayLabel() {
            if (displayName != null && !displayName.isEmpty()) {
                return username != null && !username.isEmpty()
                        ? displayName + " (@" + username + ")"
                        : displayName;
            }
            if (username != null && !username.isEmpty()) {
                return "@" + username;
            }
            return "ID " + peerId;
        }
    }

    public static final class State {
        public int schemaVersion = SCHEMA_VERSION;
        public boolean enabled = false;
        public int displayMode = MODE_COMPACT;
        public boolean hideBlockedUsers = true;
        public boolean maskChatListPreview = true;
        public boolean blockMediaAutoDownload = true;
        public boolean suppressNotifications = true;
        public boolean filterForwardSource = true;
        public boolean neverFilterOwnMessages = true;

        public List<FilterRule> rules = new ArrayList<>();
        public List<ShadowBanEntry> shadowBans = new ArrayList<>();
        public List<ChatRef> whitelistedChats = new ArrayList<>();

        public State copy() {
            State s = new State();
            s.schemaVersion = SCHEMA_VERSION;
            s.enabled = enabled;
            s.displayMode = normalizeDisplayMode(displayMode);
            s.hideBlockedUsers = hideBlockedUsers;
            s.maskChatListPreview = maskChatListPreview;
            s.blockMediaAutoDownload = blockMediaAutoDownload;
            s.suppressNotifications = suppressNotifications;
            s.filterForwardSource = filterForwardSource;
            s.neverFilterOwnMessages = neverFilterOwnMessages;
            if (rules != null) {
                for (FilterRule r : rules) {
                    if (r != null) s.rules.add(r.copy());
                }
            }
            if (shadowBans != null) {
                for (ShadowBanEntry b : shadowBans) {
                    if (b != null) s.shadowBans.add(b.copy());
                }
            }
            if (whitelistedChats != null) {
                for (ChatRef c : whitelistedChats) {
                    if (c != null) s.whitelistedChats.add(c.copy());
                }
            }
            return s;
        }

        public void normalize() {
            schemaVersion = SCHEMA_VERSION;
            displayMode = normalizeDisplayMode(displayMode);
            if (rules == null) rules = new ArrayList<>();
            if (shadowBans == null) shadowBans = new ArrayList<>();

            List<FilterRule> cleanRules = new ArrayList<>();
            Set<String> seenIds = new LinkedHashSet<>();
            for (FilterRule r : rules) {
                if (r == null) continue;
                r.ensureDefaults();
                if (!r.isStructurallyValid()) continue;
                while (!seenIds.add(r.id)) {
                    r.id = generateId();
                }
                cleanRules.add(r);
                if (cleanRules.size() >= MAX_RULES) break;
            }
            rules = cleanRules;

            List<ShadowBanEntry> cleanBans = new ArrayList<>();
            Set<Long> seenPeers = new LinkedHashSet<>();
            for (ShadowBanEntry b : shadowBans) {
                if (b == null) continue;
                long pid = normalizePeerId(b.peerId);
                if (pid <= 0L || !seenPeers.add(pid)) continue;
                b.peerId = pid;
                cleanBans.add(b);
                if (cleanBans.size() >= MAX_SHADOW_BANS) break;
            }
            shadowBans = cleanBans;

            whitelistedChats = normalizeChatRefList(whitelistedChats);
        }

        public int getActiveRuleCount() {
            int count = 0;
            if (rules != null) {
                for (FilterRule r : rules) {
                    if (r != null && r.enabled) count++;
                }
            }
            return count;
        }

        public boolean isChatWhitelisted(long dialogId) {
            return containsChatRef(whitelistedChats, dialogId);
        }

        public boolean isShadowBanned(long peerId) {
            long pid = normalizePeerId(peerId);
            if (pid <= 0L || shadowBans == null) return false;
            for (ShadowBanEntry b : shadowBans) {
                if (b != null && b.peerId == pid) return true;
            }
            return false;
        }

        public boolean hasAnyActiveFilterWork() {
            if (!enabled) return false;
            if (hideBlockedUsers) return true;
            if (shadowBans != null && !shadowBans.isEmpty()) return true;
            return getActiveRuleCount() > 0;
        }
    }

    /** Portable TeleVip Next JSON payload exported and imported symmetrically. */
    public static final class ExportPayload {
        public int version = 1;
        public List<ExportRule> rules = new ArrayList<>();
        public List<ShadowBanEntry> shadowBans = new ArrayList<>();
        public List<ChatRef> whitelistedChats = new ArrayList<>();
    }

    public static final class ExportRule {
        public String pattern;
        public String whitelistPattern;
        public String label;
        public boolean enabled;
        public boolean caseSensitive;
        public int chatScopeMask;
        public int typeMask;
        public List<ChatRef> includedChats = new ArrayList<>();
        public List<ChatRef> excludedChats = new ArrayList<>();
    }

    public static final class ImportResult {
        public final int rulesAdded;
        public final int shadowBansAdded;
        public final int exclusionsAdded;
        public final int duplicatesSkipped;
        public final int invalidSkipped;

        public ImportResult(int rulesAdded, int shadowBansAdded, int exclusionsAdded,
                            int duplicatesSkipped, int invalidSkipped) {
            this.rulesAdded = rulesAdded;
            this.shadowBansAdded = shadowBansAdded;
            this.exclusionsAdded = exclusionsAdded;
            this.duplicatesSkipped = duplicatesSkipped;
            this.invalidSkipped = invalidSkipped;
        }

        public int totalAdded() {
            return rulesAdded + shadowBansAdded + exclusionsAdded;
        }
    }

    public static final class PresetPack {
        public final String id;
        public final String labelKey;
        public final String label;
        public final List<FilterRule> rules;

        public PresetPack(String id, String labelKey, String label, List<FilterRule> rules) {
            this.id = id;
            this.labelKey = labelKey;
            this.label = label;
            this.rules = rules;
        }
    }

    // -------------------------------------------------------------------------
    // Public state access & persistence
    // -------------------------------------------------------------------------

    public static int getVersion() {
        return VERSION.get();
    }

    public static void addListener(Runnable listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Runnable listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static boolean isEnabled() {
        return getState().enabled;
    }

    public static State getState() {
        State s = cachedState;
        if (s != null) return s;
        synchronized (MessageFilterConfig.class) {
            if (cachedState == null) {
                cachedState = loadFromPrefs();
            }
            return cachedState;
        }
    }

    public static State getMutableCopy() {
        return getState().copy();
    }

    public static void saveState(State newState) {
        if (newState == null) return;
        State clean = newState.copy();
        clean.normalize();
        synchronized (MessageFilterConfig.class) {
            cachedState = clean;
            VERSION.incrementAndGet();
            try {
                ConfigPreferences.putBoolean(Keys.MessageFilters, clean.enabled);
                ConfigPreferences.putString(Keys.MessageFiltersData, GSON.toJson(clean));
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
        notifyListeners();
    }

    public static void reloadFromPrefs() {
        synchronized (MessageFilterConfig.class) {
            cachedState = loadFromPrefs();
            VERSION.incrementAndGet();
        }
        notifyListeners();
    }

    public static void setEnabled(boolean enabled) {
        State s = getMutableCopy();
        if (s.enabled == enabled) return;
        s.enabled = enabled;
        saveState(s);
    }

    public static boolean addOrUpdateRule(FilterRule rule) {
        if (rule == null) return false;
        FilterRule copy = rule.copy();
        copy.ensureDefaults();
        if (!copy.isStructurallyValid()) return false;

        State s = getMutableCopy();
        int existingIdx = -1;
        for (int i = 0; i < s.rules.size(); i++) {
            if (copy.id.equals(s.rules.get(i).id)) {
                existingIdx = i;
                break;
            }
        }
        String dKey = copy.dedupKey();
        for (int i = 0; i < s.rules.size(); i++) {
            if (i == existingIdx) continue;
            FilterRule existing = s.rules.get(i);
            if (existing != null && dKey.equals(existing.dedupKey())) {
                return false;
            }
        }
        if (existingIdx >= 0) {
            s.rules.set(existingIdx, copy);
        } else {
            if (s.rules.size() >= MAX_RULES) return false;
            s.rules.add(0, copy);
        }
        saveState(s);
        return true;
    }

    public static void removeRule(String ruleId) {
        if (ruleId == null) return;
        State s = getMutableCopy();
        if (s.rules.removeIf(r -> r != null && ruleId.equals(r.id))) {
            saveState(s);
        }
    }

    public static void setRuleEnabled(String ruleId, boolean enabled) {
        if (ruleId == null) return;
        State s = getMutableCopy();
        boolean changed = false;
        for (FilterRule r : s.rules) {
            if (r != null && ruleId.equals(r.id)) {
                r.enabled = enabled;
                changed = true;
                break;
            }
        }
        if (changed) saveState(s);
    }

    public static boolean addShadowBan(long peerId, String username, String displayName) {
        long pid = normalizePeerId(peerId);
        if (pid <= 0L) return false;
        State s = getMutableCopy();
        for (ShadowBanEntry b : s.shadowBans) {
            if (b != null && b.peerId == pid) {
                if (displayName != null && !displayName.trim().isEmpty()) b.displayName = displayName.trim();
                if (username != null && !username.trim().isEmpty()) b.username = username.trim();
                saveState(s);
                return false;
            }
        }
        if (s.shadowBans.size() >= MAX_SHADOW_BANS) return false;
        s.shadowBans.add(0, new ShadowBanEntry(pid, username, displayName));
        saveState(s);
        return true;
    }

    public static void removeShadowBan(long peerId) {
        long pid = normalizePeerId(peerId);
        if (pid <= 0L) return;
        State s = getMutableCopy();
        if (s.shadowBans.removeIf(b -> b != null && b.peerId == pid)) {
            saveState(s);
        }
    }

    public static void setChatWhitelisted(long dialogId, String dialogTitle, boolean whitelisted) {
        long key = normalizeDialogId(dialogId);
        if (key == 0L) return;
        State s = getMutableCopy();
        if (whitelisted) {
            upsertChatRef(s.whitelistedChats, key, dialogTitle);
        } else {
            s.whitelistedChats.removeIf(c -> c != null && normalizeDialogId(c.id) == key);
        }
        saveState(s);
    }

    public static void setRuleExcludedInChat(String ruleId, long dialogId, String dialogTitle, boolean excluded) {
        long key = normalizeDialogId(dialogId);
        if (key == 0L || ruleId == null) return;
        State s = getMutableCopy();
        boolean changed = false;
        for (FilterRule r : s.rules) {
            if (r != null && ruleId.equals(r.id)) {
                if (excluded) {
                    r.addExcludedChat(key, dialogTitle);
                } else {
                    r.removeExcludedChat(key);
                }
                changed = true;
                break;
            }
        }
        if (changed) saveState(s);
    }

    public static void clearAllRulesAndBans() {
        State s = getMutableCopy();
        s.rules.clear();
        s.shadowBans.clear();
        s.whitelistedChats.clear();
        saveState(s);
    }

    // -------------------------------------------------------------------------
    // Presets & Import / Export (pure JVM testable)
    // -------------------------------------------------------------------------

    public static List<PresetPack> getBuiltinPresets() {
        List<PresetPack> packs = new ArrayList<>();

        FilterRule promo = new FilterRule(
                "#ad|#ads|#sponsored|#promo|#广告|广告投放|广告合作|推广合作|接广告|quảng cáo|liên hệ quảng cáo|реклама|erid:");
        packs.add(new PresetPack(PRESET_PROMO_AD, Keys.FilterTplPromo, "Promo & Ads", Collections.singletonList(promo)));

        FilterRule gambling = new FilterRule(
                "1xbet|betting|casino|nhà cái|cá cược|tài xỉu|nổ hũ|投注|彩金|首存|洗米|跑分|日赚|代收|吃肉项目|free usdt|claim airdrop");
        packs.add(new PresetPack(PRESET_GAMBLING_CRYPTO, Keys.FilterTplGambling, "Betting & Crypto", Collections.singletonList(gambling)));

        FilterRule inlineBtn = new FilterRule("");
        inlineBtn.typeMask = TYPE_BIT_BUTTON;
        packs.add(new PresetPack(PRESET_INLINE_BUTTONS, Keys.FilterTplButtons, "Inline Buttons", Collections.singletonList(inlineBtn)));

        FilterRule fwdLink = new FilterRule("http|t.me");
        fwdLink.typeMask = TYPE_BIT_FORWARDED;
        packs.add(new PresetPack(PRESET_FORWARDED_LINKS, Keys.FilterTplForwarded, "Forwarded Links", Collections.singletonList(fwdLink)));

        return packs;
    }

    /**
     * Splits user-entered or pasted keywords by {@code |}, comma, semicolon, or newline into
     * clean, deduplicated tag tokens while keeping multi-word phrases intact.
     */
    public static List<String> parseKeywordTokens(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new ArrayList<>();
        List<String> out = new ArrayList<>();
        Set<String> seenLower = new LinkedHashSet<>();
        for (String part : raw.split("[|,，;；\\r\\n]+")) {
            String t = part.trim();
            if (!t.isEmpty() && seenLower.add(t.toLowerCase(Locale.US))) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * Joins tag tokens back into canonical {@code |}-delimited rule storage format.
     */
    public static String joinKeywordTokens(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        Set<String> seenLower = new LinkedHashSet<>();
        for (String raw : tokens) {
            if (raw == null) continue;
            for (String t : parseKeywordTokens(raw)) {
                if (seenLower.add(t.toLowerCase(Locale.US))) {
                    if (sb.length() > 0) sb.append('|');
                    sb.append(t);
                }
            }
        }
        return sb.toString();
    }

    public static String formatSummaryLabel(
            State state,
            String offLabel,
            String onLabel,
            String rulesFmt,
            String bansFmt,
            String rulesBansFmt) {
        if (state == null || !state.enabled) {
            return offLabel;
        }
        int activeRules = state.getActiveRuleCount();
        int bans = state.shadowBans != null ? state.shadowBans.size() : 0;
        if (activeRules > 0 && bans > 0) {
            return String.format(Locale.getDefault(), rulesBansFmt, activeRules, bans);
        }
        if (activeRules > 0) {
            return String.format(Locale.getDefault(), rulesFmt, activeRules);
        }
        if (bans > 0) {
            return String.format(Locale.getDefault(), bansFmt, bans);
        }
        return onLabel;
    }

    public static String exportJson(State state) {
        State copy = (state != null ? state : getState()).copy();
        copy.normalize();
        ExportPayload payload = new ExportPayload();
        for (FilterRule r : copy.rules) {
            ExportRule er = new ExportRule();
            er.pattern = r.pattern;
            er.whitelistPattern = r.whitelistPattern;
            er.label = r.label;
            er.enabled = r.enabled;
            er.caseSensitive = r.caseSensitive;
            er.chatScopeMask = r.chatScopeMask;
            er.typeMask = r.typeMask;
            er.includedChats = r.getIncludedChats();
            er.excludedChats = r.getExcludedChats();
            payload.rules.add(er);
        }
        payload.shadowBans = copy.shadowBans;
        payload.whitelistedChats = copy.whitelistedChats;
        return PRETTY_GSON.toJson(payload);
    }

    /**
     * Imports TeleVip Next JSON (rules, shadow bans, and chat/rule exclusions) into {@code targetState}.
     * Non-TeleVip, non-JSON, and malformed JSON payloads are rejected cleanly without modifying {@code targetState}.
     */
    public static ImportResult importIntoState(State targetState, String rawJson) {
        if (targetState == null || rawJson == null) {
            return new ImportResult(0, 0, 0, 0, 0);
        }
        String trimmed = rawJson.trim();
        if (trimmed.isEmpty()) {
            return new ImportResult(0, 0, 0, 0, 0);
        }

        // Strip UTF-8 BOM if present
        if (trimmed.startsWith("\uFEFF")) {
            trimmed = trimmed.substring(1).trim();
        }

        if (!trimmed.startsWith("{")) {
            return new ImportResult(0, 0, 0, 0, 1);
        }
        try {
            JsonElement root = JsonParser.parseString(trimmed);
            if (root.isJsonObject()) {
                return importFromJsonObject(targetState, root.getAsJsonObject());
            }
        } catch (Throwable ignored) {}
        return new ImportResult(0, 0, 0, 0, 1);
    }

    public static ImportResult importFromJson(String rawJson) {
        State s = getMutableCopy();
        ImportResult res = importIntoState(s, rawJson);
        if (res.totalAdded() > 0) {
            saveState(s);
        }
        return res;
    }

    // -------------------------------------------------------------------------
    // Utility helpers
    // -------------------------------------------------------------------------

    /**
     * Normalizes user, group, or supergroup/channel IDs into a canonical positive ID
     * so Shadow Ban matches regardless of whether Telegram gives {@code -1001234567890},
     * {@code -1234567890}, or {@code 1234567890}.
     */
    public static long normalizePeerId(long rawId) {
        if (rawId == 0L) return 0L;
        if (rawId <= -1_000_000_000_000L) {
            return -(rawId + 1_000_000_000_000L);
        }
        return Math.abs(rawId);
    }

    /**
     * Normalizes a dialogId while keeping sign distinction between users (+) and chats/channels (-).
     */
    public static long normalizeDialogId(long dialogId) {
        return dialogId;
    }

    public static int normalizeDisplayMode(int mode) {
        if (mode == MODE_HIDE || mode == MODE_COMPACT || mode == MODE_BLUR) {
            return mode;
        }
        return MODE_COMPACT;
    }

    static String typeMaskName(int typeMask) {
        int m = typeMask & TYPE_MASK_ALL_KNOWN;
        if (m == 0) return "Filter";
        StringBuilder sb = new StringBuilder();
        int[] bits = {TYPE_BIT_LINK, TYPE_BIT_BUTTON, TYPE_BIT_MEDIA, TYPE_BIT_FORWARDED, TYPE_BIT_STICKER, TYPE_BIT_BOT};
        String[] names = {"Links", "Inline Buttons", "Media", "Forwarded", "Stickers / GIF", "Bot"};
        int count = 0;
        for (int i = 0; i < bits.length; i++) {
            if ((m & bits[i]) != 0) {
                if (count < 2) {
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(names[i]);
                }
                count++;
            }
        }
        if (count > 2) {
            sb.append(" (+").append(count - 2).append(')');
        }
        return sb.length() > 0 ? sb.toString() : "Filter";
    }

    static String generateId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    // -------------------------------------------------------------------------
    // Internal JSON import & storage helpers
    // -------------------------------------------------------------------------

    private static ImportResult importFromJsonObject(State target, JsonObject obj) {
        boolean hasTeleVipPayload = (obj.has("rules") && obj.get("rules").isJsonArray())
                || (obj.has("shadowBans") && obj.get("shadowBans").isJsonArray())
                || (obj.has("whitelistedChats") && obj.get("whitelistedChats").isJsonArray());
        if (!hasTeleVipPayload) {
            return new ImportResult(0, 0, 0, 0, 1);
        }

        List<FilterRule> candidateRules = new ArrayList<>();
        int invalid = 0;

        if (obj.has("rules") && obj.get("rules").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("rules")) {
                FilterRule r = parseRuleJson(el);
                if (r != null) candidateRules.add(r);
                else invalid++;
            }
        }

        ImportResult rulesRes = mergeRulesIntoState(target, candidateRules);

        int bansAdded = 0;
        int dupes = rulesRes.duplicatesSkipped;
        if (obj.has("shadowBans") && obj.get("shadowBans").isJsonArray()) {
            Set<Long> existingPeers = new LinkedHashSet<>();
            for (ShadowBanEntry b : target.shadowBans) {
                if (b != null) existingPeers.add(normalizePeerId(b.peerId));
            }
            for (JsonElement el : obj.getAsJsonArray("shadowBans")) {
                if (target.shadowBans.size() >= MAX_SHADOW_BANS) break;
                if (!el.isJsonObject()) {
                    invalid++;
                    continue;
                }
                JsonObject bo = el.getAsJsonObject();
                long pid = normalizePeerId(getLong(bo, "peerId", 0L));
                if (pid > 0L && existingPeers.add(pid)) {
                    String un = getStr(bo, "username");
                    String dn = getStr(bo, "displayName");
                    target.shadowBans.add(new ShadowBanEntry(pid, un, dn));
                    bansAdded++;
                } else if (pid > 0L) {
                    dupes++;
                } else {
                    invalid++;
                }
            }
        }

        int exclAdded = 0;
        if (obj.has("whitelistedChats") && obj.get("whitelistedChats").isJsonArray()) {
            Set<Long> existingChats = new LinkedHashSet<>();
            for (ChatRef c : target.whitelistedChats) {
                if (c != null && c.id != 0L) existingChats.add(normalizeDialogId(c.id));
            }
            for (JsonElement el : obj.getAsJsonArray("whitelistedChats")) {
                ChatRef c = parseChatRefJson(el);
                if (c == null) {
                    invalid++;
                    continue;
                }
                if (existingChats.add(c.id)) {
                    target.whitelistedChats.add(c);
                    exclAdded++;
                } else {
                    dupes++;
                }
            }
        }

        return new ImportResult(rulesRes.rulesAdded, bansAdded, exclAdded, dupes, rulesRes.invalidSkipped + invalid);
    }

    private static FilterRule parseRuleJson(JsonElement el) {
        if (el == null || !el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();
        String pat = getStr(o, "pattern");
        String white = getStr(o, "whitelistPattern");
        int typeMask = getInt(o, "typeMask", TYPE_MASK_ANY) & TYPE_MASK_ALL_KNOWN;
        FilterRule r = new FilterRule(pat != null ? pat.trim() : "");
        r.whitelistPattern = white != null ? white.trim() : "";
        r.label = getStr(o, "label");
        r.enabled = getBool(o, "enabled", true);
        r.caseSensitive = getBool(o, "caseSensitive", false);
        if (o.has("chatScopeMask")) {
            r.chatScopeMask = getInt(o, "chatScopeMask", SCOPE_DEFAULT) & SCOPE_ALL;
        }
        r.typeMask = typeMask;
        for (ChatRef c : parseChatRefArray(o, "includedChats")) {
            r.addIncludedChat(c.id, c.title);
        }
        for (ChatRef c : parseChatRefArray(o, "excludedChats")) {
            r.addExcludedChat(c.id, c.title);
        }
        r.ensureDefaults();
        return r.isStructurallyValid() ? r : null;
    }

    private static List<ChatRef> parseChatRefArray(JsonObject parent, String key) {
        List<ChatRef> out = new ArrayList<>();
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonArray()) return out;
        for (JsonElement el : parent.getAsJsonArray(key)) {
            ChatRef c = parseChatRefJson(el);
            if (c != null) out.add(c);
        }
        return out;
    }

    private static ChatRef parseChatRefJson(JsonElement el) {
        if (el == null || !el.isJsonObject()) return null;
        JsonObject co = el.getAsJsonObject();
        long id = normalizeDialogId(getLong(co, "id", 0L));
        if (id == 0L) return null;
        return new ChatRef(id, getStr(co, "title"));
    }

    private static List<ChatRef> normalizeChatRefList(List<ChatRef> src) {
        List<ChatRef> out = new ArrayList<>();
        if (src == null) return out;
        for (ChatRef c : src) {
            if (c == null) continue;
            long id = normalizeDialogId(c.id);
            if (id == 0L) continue;
            upsertChatRef(out, id, c.title);
        }
        return out;
    }

    private static void upsertChatRef(List<ChatRef> list, long id, String title) {
        String cleanTitle = title != null && !title.trim().isEmpty() ? title.trim() : null;
        for (ChatRef existing : list) {
            if (existing != null && normalizeDialogId(existing.id) == id) {
                if (cleanTitle != null) existing.title = cleanTitle;
                return;
            }
        }
        list.add(new ChatRef(id, cleanTitle));
    }

    private static boolean containsChatRef(List<ChatRef> list, long did) {
        long norm = normalizeDialogId(did);
        if (norm == 0L || list == null) return false;
        for (ChatRef c : list) {
            if (c != null && normalizeDialogId(c.id) == norm) return true;
        }
        return false;
    }

    private static String findChatRefTitle(List<ChatRef> list, long did) {
        long norm = normalizeDialogId(did);
        if (norm == 0L || list == null) return null;
        for (ChatRef c : list) {
            if (c != null && normalizeDialogId(c.id) == norm) {
                return c.title != null && !c.title.trim().isEmpty() ? c.title.trim() : null;
            }
        }
        return null;
    }

    private static String getStr(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull() || !o.get(key).isJsonPrimitive()) return null;
        String s = o.get(key).getAsString();
        return s != null && !s.trim().isEmpty() ? s.trim() : null;
    }

    private static int getInt(JsonObject o, String key, int def) {
        if (!o.has(key) || o.get(key).isJsonNull() || !o.get(key).isJsonPrimitive()) return def;
        if (!o.get(key).getAsJsonPrimitive().isNumber()) return def;
        try {
            return o.get(key).getAsInt();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static long getLong(JsonObject o, String key, long def) {
        if (!o.has(key) || o.get(key).isJsonNull() || !o.get(key).isJsonPrimitive()) return def;
        if (!o.get(key).getAsJsonPrimitive().isNumber()) return def;
        try {
            return o.get(key).getAsLong();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static boolean getBool(JsonObject o, String key, boolean def) {
        if (!o.has(key) || o.get(key).isJsonNull() || !o.get(key).isJsonPrimitive()) return def;
        if (!o.get(key).getAsJsonPrimitive().isBoolean()) return def;
        try {
            return o.get(key).getAsBoolean();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static ImportResult mergeRulesIntoState(State target, List<FilterRule> incoming) {
        Set<String> seenKeys = new LinkedHashSet<>();
        for (FilterRule r : target.rules) {
            if (r != null) seenKeys.add(r.dedupKey());
        }
        int added = 0;
        int dupes = 0;
        int invalid = 0;
        for (FilterRule r : incoming) {
            if (r == null) continue;
            r.ensureDefaults();
            if (!r.isStructurallyValid()) {
                invalid++;
                continue;
            }
            if (!seenKeys.add(r.dedupKey())) {
                dupes++;
                continue;
            }
            if (target.rules.size() >= MAX_RULES) break;
            target.rules.add(r);
            added++;
        }
        return new ImportResult(added, 0, 0, dupes, invalid);
    }

    private static State loadFromPrefs() {
        State state = null;
        try {
            String json = ConfigPreferences.getString(Keys.MessageFiltersData);
            if (json != null && !json.trim().isEmpty()) {
                state = GSON.fromJson(json, State.class);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        if (state == null) {
            state = new State();
        }
        if (ConfigPreferences.contains(Keys.MessageFilters)) {
            state.enabled = ConfigPreferences.getBoolean(Keys.MessageFilters);
        }
        state.normalize();
        return state;
    }

    private static void notifyListeners() {
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
    }

    /** Test hook to reset in-memory cached state between unit tests. */
    static void resetForTests(State state) {
        cachedState = state;
        VERSION.incrementAndGet();
    }
}
