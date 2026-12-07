package com.magiii.televipnext.features.filters;

import com.magiii.televipnext.features.filters.MessageFilterConfig.FilterRule;
import com.magiii.televipnext.features.filters.MessageFilterConfig.State;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java O(n) keyword &amp; metadata matching engine for TeleVip Next Message Filters.
 * Evaluates whitelist rules, blocked users, shadow-banned peers, per-chat rules,
 * global shared rules, and message-type masks, caching results by
 * {@code (configVersion, dialogId, msgId, contentHash)}.
 */
public final class MessageFilterEngine {

    private static final int MAX_CACHE_ENTRIES = 1024;
    private static final int MAX_COUNTED_HITS = 4096;

    private static final Pattern URL_TOKEN_PATTERN =
            Pattern.compile("(?i)(?:https?://)?([a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/[^\\s<>\"'\\)\\]]*)?)");
    private static final Pattern MENTION_OR_TAG_PATTERN =
            Pattern.compile("([@#][A-Za-z0-9_\\p{L}]{2,40})");

    public enum MatchKind {
        NONE,
        BLOCKED_USER,
        SHADOW_BAN,
        CHAT_RULE,
        GLOBAL_RULE
    }

    public static final class MatchResult {
        public static final MatchResult NOT_MATCHED = new MatchResult(MatchKind.NONE, null, null, 0L);

        public final MatchKind kind;
        public final String ruleId;
        public final String reason;
        public final long elapsedMicros;

        public MatchResult(MatchKind kind, String ruleId, String reason, long elapsedMicros) {
            this.kind = kind;
            this.ruleId = ruleId;
            this.reason = reason;
            this.elapsedMicros = elapsedMicros;
        }

        public boolean isMatched() {
            return kind != MatchKind.NONE;
        }
    }

    public static final class MessageSnapshot {
        public long dialogId;
        public int messageId;
        public long senderId;
        public long forwardPeerId;
        public boolean outgoing;
        public boolean privateChat;
        public boolean broadcastChannel;
        public boolean blockedSender;
        public boolean hasMedia;
        public boolean stickerOrGif;
        public boolean hasInlineButtons;
        public boolean forwarded;
        public boolean fromBot;

        public String text = "";
        public String caption = "";
        public String webpageText = "";
        public String urls = "";
        public String buttonTexts = "";
        public String senderName = "";
        public String forwardSourceName = "";

        public int contentHash() {
            int h = 17;
            h = 31 * h + Long.hashCode(dialogId);
            h = 31 * h + messageId;
            h = 31 * h + Long.hashCode(senderId);
            h = 31 * h + Long.hashCode(forwardPeerId);
            int flags = (outgoing ? 1 : 0)
                    | (privateChat ? 2 : 0)
                    | (broadcastChannel ? 4 : 0)
                    | (blockedSender ? 8 : 0)
                    | (hasMedia ? 16 : 0)
                    | (hasInlineButtons ? 32 : 0)
                    | (forwarded ? 64 : 0)
                    | (stickerOrGif ? 128 : 0)
                    | (fromBot ? 256 : 0);
            h = 31 * h + flags;
            h = 31 * h + (text != null ? text.hashCode() : 0);
            h = 31 * h + (caption != null ? caption.hashCode() : 0);
            h = 31 * h + (webpageText != null ? webpageText.hashCode() : 0);
            h = 31 * h + (urls != null ? urls.hashCode() : 0);
            h = 31 * h + (buttonTexts != null ? buttonTexts.hashCode() : 0);
            h = 31 * h + (senderName != null ? senderName.hashCode() : 0);
            h = 31 * h + (forwardSourceName != null ? forwardSourceName.hashCode() : 0);
            return h;
        }

        public int getChatScopeBit() {
            if (privateChat || dialogId > 0L) {
                return MessageFilterConfig.SCOPE_PRIVATE;
            }
            return broadcastChannel
                    ? MessageFilterConfig.SCOPE_CHANNELS
                    : MessageFilterConfig.SCOPE_GROUPS;
        }

        public String combinedPreviewText() {
            if (text != null && !text.trim().isEmpty()) return text.trim();
            if (caption != null && !caption.trim().isEmpty()) return caption.trim();
            if (webpageText != null && !webpageText.trim().isEmpty()) return webpageText.trim();
            if (buttonTexts != null && !buttonTexts.trim().isEmpty()) return buttonTexts.trim();
            return "";
        }
    }

    private static final class CompiledRule {
        final FilterRule rule;
        final List<String> blockTerms;
        final List<String> whitelistTerms;
        final int effectiveTypeMask;
        final int effectiveChatScopeMask;
        final boolean pureWhitelist;

        CompiledRule(
                FilterRule rule,
                List<String> blockTerms,
                List<String> whitelistTerms,
                int effectiveTypeMask,
                int effectiveChatScopeMask,
                boolean pureWhitelist) {
            this.rule = rule;
            this.blockTerms = blockTerms;
            this.whitelistTerms = whitelistTerms;
            this.effectiveTypeMask = effectiveTypeMask;
            this.effectiveChatScopeMask = effectiveChatScopeMask;
            this.pureWhitelist = pureWhitelist;
        }
    }

    private static final class CompiledState {
        final int version;
        final State state;
        final List<CompiledRule> globalWhitelist = new ArrayList<>();
        final List<CompiledRule> globalBlock = new ArrayList<>();
        final Map<Long, List<CompiledRule>> chatWhitelist = new LinkedHashMap<>();
        final Map<Long, List<CompiledRule>> chatBlock = new LinkedHashMap<>();
        final Set<Long> shadowBanIds = new LinkedHashSet<>();

        CompiledState(int version, State state) {
            this.version = version;
            this.state = state;
            if (state.shadowBans != null) {
                for (MessageFilterConfig.ShadowBanEntry b : state.shadowBans) {
                    if (b != null && b.peerId > 0L) {
                        shadowBanIds.add(MessageFilterConfig.normalizePeerId(b.peerId));
                    }
                }
            }
            if (state.rules != null) {
                for (FilterRule r : state.rules) {
                    if (r == null || !r.enabled) continue;
                    CompiledRule cr = compileRule(r);
                    if (cr == null) continue;
                    for (MessageFilterConfig.ChatRef chat : r.getIncludedChats()) {
                        Map<Long, List<CompiledRule>> targetMap = cr.pureWhitelist ? chatWhitelist : chatBlock;
                        targetMap.computeIfAbsent(chat.id, k -> new ArrayList<>()).add(cr);
                    }
                    if (cr.effectiveChatScopeMask != MessageFilterConfig.SCOPE_NONE) {
                        if (cr.pureWhitelist) globalWhitelist.add(cr);
                        else globalBlock.add(cr);
                    }
                }
            }
        }
    }

    private static volatile CompiledState cachedCompiled;
    private static final Map<String, MatchResult> MATCH_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, MatchResult>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, MatchResult> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });
    private static final Set<String> COUNTED_HITS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final AtomicInteger SESSION_HIT_COUNT = new AtomicInteger(0);

    private MessageFilterEngine() {}

    public static int getSessionHitCount() {
        return SESSION_HIT_COUNT.get();
    }

    public static void clearRuntimeCache() {
        MATCH_CACHE.clear();
    }

    /**
     * Evaluates the live {@link MessageFilterConfig} against {@code snapshot} using the LRU cache.
     * Enforces all rules including direct-chat shadow bans (used for notifications, media
     * auto-download blocking, and Chat List preview masking).
     */
    public static MatchResult evaluateCached(MessageSnapshot snapshot) {
        return evaluateCachedInternal(snapshot, false);
    }

    /**
     * Evaluates the live {@link MessageFilterConfig} for an actively opened {@code ChatMessageCell}.
     * Bypasses direct self-shadow-ban when the user intentionally opens a shadow-banned 1-on-1 DM
     * or broadcast channel, while still filtering that peer in groups and forwarded messages, and
     * still enforcing independent keyword/type rules and forwards from other shadow-banned peers.
     */
    public static MatchResult evaluateCachedForChatView(MessageSnapshot snapshot) {
        return evaluateCachedInternal(snapshot, true);
    }

    private static MatchResult evaluateCachedInternal(
            MessageSnapshot snapshot, boolean bypassDirectSelfShadowBan) {
        if (snapshot == null) return MatchResult.NOT_MATCHED;
        CompiledState cs = getCompiledState();
        if (!cs.state.hasAnyActiveFilterWork()) {
            return MatchResult.NOT_MATCHED;
        }

        String cacheKey = (bypassDirectSelfShadowBan ? "V:" : "G:")
                + cs.version + ":" + snapshot.dialogId + ":" + snapshot.messageId + ":" + snapshot.contentHash();
        MatchResult cached = MATCH_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        MatchResult res = evaluateInternal(cs, snapshot, bypassDirectSelfShadowBan);
        MATCH_CACHE.put(cacheKey, res);
        if (res.isMatched() && snapshot.messageId > 0) {
            String hitKey = snapshot.dialogId + ":" + snapshot.messageId;
            if (COUNTED_HITS.size() < MAX_COUNTED_HITS && COUNTED_HITS.add(hitKey)) {
                SESSION_HIT_COUNT.incrementAndGet();
            }
        }
        return res;
    }

    /**
     * Pure deterministic evaluation against an explicit {@link State} (used by the Live Test Sandbox
     * and JVM unit tests). Does not mutate persistent state or hit counters.
     */
    public static MatchResult evaluate(State state, MessageSnapshot snapshot) {
        return evaluate(state, snapshot, false);
    }

    /**
     * Pure deterministic evaluation for an actively opened chat view (bypassing direct self
     * shadow-ban inside a shadow-banned 1-on-1 DM or broadcast channel).
     */
    public static MatchResult evaluateForChatView(State state, MessageSnapshot snapshot) {
        return evaluate(state, snapshot, true);
    }

    private static MatchResult evaluate(
            State state, MessageSnapshot snapshot, boolean bypassDirectSelfShadowBan) {
        if (state == null || snapshot == null || !state.hasAnyActiveFilterWork()) {
            return MatchResult.NOT_MATCHED;
        }
        CompiledState cs = new CompiledState(0, state);
        return evaluateInternal(cs, snapshot, bypassDirectSelfShadowBan);
    }

    /**
     * Returns {@code true} when {@code snap} is inside a direct 1-on-1 DM or broadcast channel
     * whose own peer is shadow-banned (no other participants share this feed).
     */
    public static boolean isDirectSelfShadowBanChat(State st, MessageSnapshot snap) {
        if (st == null || snap == null) return false;
        boolean isSelfPeerChat = snap.broadcastChannel || snap.privateChat || snap.dialogId > 0L;
        if (!isSelfPeerChat) return false;
        long dialogPid = MessageFilterConfig.normalizePeerId(snap.dialogId);
        return dialogPid > 0L && st.isShadowBanned(dialogPid);
    }

    /**
     * Extracts URL substrings from raw sample text (used by the Live Test Sandbox so plain text
     * without URLs does not falsely trigger {@code Has Link}).
     */
    public static String extractUrlsFromText(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        Matcher m = URL_TOKEN_PATTERN.matcher(raw);
        while (m.find()) {
            String u = m.group();
            if (u == null || u.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(u);
        }
        return sb.toString();
    }

    /**
     * Extracts clickable keyword/domain/mention/hashtag/button suggestions from a message
     * for the in-chat Quick Filter bottom sheet.
     */
    public static List<String> extractSuggestedTokens(MessageSnapshot snapshot) {
        if (snapshot == null) return Collections.emptyList();
        Set<String> out = new LinkedHashSet<>();

        // 1. Mentions (@channel) & hashtags (#ad)
        String fullText = joinNonEmpty(" ", snapshot.text, snapshot.caption, snapshot.webpageText);
        if (!fullText.isEmpty()) {
            Matcher m = MENTION_OR_TAG_PATTERN.matcher(fullText);
            while (m.find() && out.size() < 4) {
                out.add(m.group(1));
            }
        }

        // 2. Domains from URLs
        String allUrls = joinNonEmpty(" ", snapshot.urls, fullText);
        if (!allUrls.isEmpty()) {
            Matcher um = URL_TOKEN_PATTERN.matcher(allUrls);
            while (um.find() && out.size() < 7) {
                String match = um.group(1);
                if (match == null) continue;
                int slash = match.indexOf('/');
                String host = slash > 0 ? match.substring(0, slash) : match;
                if (host.startsWith("www.")) host = host.substring(4);
                if (host.length() >= 4 && host.contains(".")) {
                    out.add(host.toLowerCase(Locale.US));
                }
            }
        }

        // 3. Inline button texts
        if (snapshot.buttonTexts != null && !snapshot.buttonTexts.trim().isEmpty()) {
            for (String line : snapshot.buttonTexts.split("\\r?\\n")) {
                String t = line.trim();
                if (t.length() >= 2 && t.length() <= 32) {
                    out.add(t);
                    if (out.size() >= 9) break;
                }
            }
        }

        // 4. Forward source name
        if (snapshot.forwardSourceName != null && snapshot.forwardSourceName.trim().length() >= 2) {
            out.add(snapshot.forwardSourceName.trim());
        }

        // 5. Notable words from message text if still few chips
        if (out.size() < 8 && !fullText.isEmpty()) {
            for (String word : fullText.split("[\\s,.;:!?()\\[\\]\"'<>]+")) {
                String w = word.trim();
                if (w.length() >= 4 && w.length() <= 24 && !w.startsWith("http")) {
                    out.add(w);
                    if (out.size() >= 10) break;
                }
            }
        }

        return new ArrayList<>(out);
    }

    // -------------------------------------------------------------------------
    // Core evaluation pipeline
    // -------------------------------------------------------------------------

    private static CompiledState getCompiledState() {
        int ver = MessageFilterConfig.getVersion();
        CompiledState cs = cachedCompiled;
        if (cs != null && cs.version == ver) {
            return cs;
        }
        synchronized (MessageFilterEngine.class) {
            ver = MessageFilterConfig.getVersion();
            if (cachedCompiled == null || cachedCompiled.version != ver) {
                cachedCompiled = new CompiledState(ver, MessageFilterConfig.getState());
                MATCH_CACHE.clear();
            }
            return cachedCompiled;
        }
    }

    private static MatchResult evaluateInternal(
            CompiledState cs, MessageSnapshot snap, boolean bypassDirectSelfShadowBan) {
        long start = System.nanoTime();
        State st = cs.state;

        // 1. Never filter user's own outgoing messages if configured
        if (snap.outgoing && st.neverFilterOwnMessages) {
            return MatchResult.NOT_MATCHED;
        }

        long dialogKey = MessageFilterConfig.normalizeDialogId(snap.dialogId);
        if (st.isChatWhitelisted(dialogKey)) {
            return MatchResult.NOT_MATCHED;
        }
        int snapScopeBit = snap.getChatScopeBit();

        // 2. Blocked users (Telegram native block list)
        if (st.hideBlockedUsers && snap.blockedSender) {
            return new MatchResult(MatchKind.BLOCKED_USER, null, "Blocked user",
                    Math.max(1L, (System.nanoTime() - start) / 1_000L));
        }

        // 3. Shadow Ban (sender peer OR forwarded peer)
        if (!cs.shadowBanIds.isEmpty()) {
            long dialogPid = MessageFilterConfig.normalizePeerId(snap.dialogId);
            boolean isDirectSelfChat = bypassDirectSelfShadowBan
                    && dialogPid > 0L
                    && (snap.broadcastChannel || snap.privateChat || snap.dialogId > 0L)
                    && cs.shadowBanIds.contains(dialogPid);
            long senderPid = MessageFilterConfig.normalizePeerId(snap.senderId);
            if (senderPid > 0L && cs.shadowBanIds.contains(senderPid)
                    && !(isDirectSelfChat && senderPid == dialogPid)) {
                String who = snap.senderName != null && !snap.senderName.isEmpty() ? snap.senderName : ("ID " + senderPid);
                return new MatchResult(MatchKind.SHADOW_BAN, null, who,
                        Math.max(1L, (System.nanoTime() - start) / 1_000L));
            }
            if (st.filterForwardSource && snap.forwardPeerId != 0L) {
                long fwdPid = MessageFilterConfig.normalizePeerId(snap.forwardPeerId);
                if (fwdPid > 0L && cs.shadowBanIds.contains(fwdPid)
                        && !(isDirectSelfChat && fwdPid == dialogPid)) {
                    String who = snap.forwardSourceName != null && !snap.forwardSourceName.isEmpty()
                            ? snap.forwardSourceName : ("ID " + fwdPid);
                    return new MatchResult(MatchKind.SHADOW_BAN, null, who,
                            Math.max(1L, (System.nanoTime() - start) / 1_000L));
                }
            }
        }

        // 4. Standalone whitelist-only rules exempt matching messages from keyword block rules
        List<CompiledRule> chatWhite = cs.chatWhitelist.get(dialogKey);
        if (chatWhite != null && matchesAny(chatWhite, snap, dialogKey, snapScopeBit, false, st) != null) {
            return MatchResult.NOT_MATCHED;
        }
        if (!cs.globalWhitelist.isEmpty()) {
            if (matchesAny(cs.globalWhitelist, snap, dialogKey, snapScopeBit, true, st) != null) {
                return MatchResult.NOT_MATCHED;
            }
        }

        // 5. Per-chat block rules (each rule also applies its own whitelist keywords)
        List<CompiledRule> chatRules = cs.chatBlock.get(dialogKey);
        if (chatRules != null) {
            CompiledRule hit = matchesAny(chatRules, snap, dialogKey, snapScopeBit, false, st);
            if (hit != null) {
                return new MatchResult(MatchKind.CHAT_RULE, hit.rule.id, hit.rule.getDisplayLabel(),
                        Math.max(1L, (System.nanoTime() - start) / 1_000L));
            }
        }

        // 6. Global shared block rules (filtered by each rule's chatScopeMask: Channels / Groups / Private)
        if (!cs.globalBlock.isEmpty()) {
            CompiledRule hit = matchesAny(cs.globalBlock, snap, dialogKey, snapScopeBit, true, st);
            if (hit != null) {
                return new MatchResult(MatchKind.GLOBAL_RULE, hit.rule.id, hit.rule.getDisplayLabel(),
                        Math.max(1L, (System.nanoTime() - start) / 1_000L));
            }
        }

        return MatchResult.NOT_MATCHED;
    }

    private static CompiledRule matchesAny(
            List<CompiledRule> list,
            MessageSnapshot snap,
            long dialogKey,
            int snapScopeBit,
            boolean isGlobalList,
            State st) {
        for (CompiledRule cr : list) {
            if (isGlobalList) {
                if ((cr.effectiveChatScopeMask & snapScopeBit) == 0) {
                    continue;
                }
                if (cr.rule.excludesChat(dialogKey)) {
                    continue;
                }
            }
            if (matchesRule(cr, snap)) {
                return cr;
            }
        }
        return null;
    }

    private static boolean matchesRule(CompiledRule cr, MessageSnapshot snap) {
        FilterRule r = cr.rule;

        // Pure whitelist-only rule (no block keywords & no message-type restriction)
        if (cr.pureWhitelist) {
            if (cr.whitelistTerms == null || cr.whitelistTerms.isEmpty()) return false;
            String haystack = buildHaystack(snap);
            if (haystack.isEmpty()) return false;
            String norm = r.caseSensitive ? haystack : haystack.toLowerCase(Locale.US);
            return containsAnyTerm(norm, cr.whitelistTerms);
        }

        // 1. Optional multi-select message-type gate (0 = any message)
        if (!matchesTypeMask(cr.effectiveTypeMask, snap)) {
            return false;
        }

        // 2. Determine whether the rule's block condition matches
        String normHaystack = null;
        boolean matchedBlock;
        if (cr.blockTerms != null && !cr.blockTerms.isEmpty()) {
            String haystack = buildHaystack(snap);
            if (haystack.isEmpty()) return false;
            normHaystack = r.caseSensitive ? haystack : haystack.toLowerCase(Locale.US);
            matchedBlock = containsAnyTerm(normHaystack, cr.blockTerms);
        } else {
            // Type-only rule (empty block keywords + 1 or more selected message types)
            matchedBlock = cr.effectiveTypeMask != MessageFilterConfig.TYPE_MASK_ANY;
        }
        if (!matchedBlock) {
            return false;
        }

        // 3. Per-rule whitelist check: if message ALSO contains any whitelist keyword, DO NOT block!
        if (cr.whitelistTerms != null && !cr.whitelistTerms.isEmpty()) {
            if (normHaystack == null) {
                String haystack = buildHaystack(snap);
                normHaystack = r.caseSensitive ? haystack : haystack.toLowerCase(Locale.US);
            }
            if (!normHaystack.isEmpty() && containsAnyTerm(normHaystack, cr.whitelistTerms)) {
                return false;
            }
        }

        return true;
    }

    private static boolean containsAnyTerm(String normHaystack, List<String> terms) {
        for (String term : terms) {
            if (!term.isEmpty() && normHaystack.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesTypeMask(int typeMask, MessageSnapshot snap) {
        int m = typeMask & MessageFilterConfig.TYPE_MASK_ALL_KNOWN;
        if (m == MessageFilterConfig.TYPE_MASK_ANY) {
            return true;
        }
        if ((m & MessageFilterConfig.TYPE_BIT_LINK) != 0 && hasLink(snap)) return true;
        if ((m & MessageFilterConfig.TYPE_BIT_BUTTON) != 0 && hasButton(snap)) return true;
        if ((m & MessageFilterConfig.TYPE_BIT_MEDIA) != 0 && snap.hasMedia) return true;
        if ((m & MessageFilterConfig.TYPE_BIT_FORWARDED) != 0 && (snap.forwarded || snap.forwardPeerId != 0L)) return true;
        if ((m & MessageFilterConfig.TYPE_BIT_STICKER) != 0 && snap.stickerOrGif) return true;
        if ((m & MessageFilterConfig.TYPE_BIT_BOT) != 0 && snap.fromBot) return true;
        return false;
    }

    private static boolean hasLink(MessageSnapshot snap) {
        return (snap.urls != null && !snap.urls.trim().isEmpty())
                || (snap.webpageText != null && !snap.webpageText.trim().isEmpty())
                || URL_TOKEN_PATTERN.matcher(joinNonEmpty(" ", snap.text, snap.caption)).find();
    }

    private static boolean hasButton(MessageSnapshot snap) {
        return snap.hasInlineButtons || (snap.buttonTexts != null && !snap.buttonTexts.trim().isEmpty());
    }

    private static String buildHaystack(MessageSnapshot snap) {
        StringBuilder sb = new StringBuilder();
        appendPart(sb, snap.text);
        appendPart(sb, snap.caption);
        appendPart(sb, snap.webpageText);
        appendPart(sb, snap.urls);
        appendPart(sb, snap.buttonTexts);
        appendPart(sb, snap.forwardSourceName);
        appendPart(sb, snap.senderName);
        return sb.toString();
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append(part);
    }

    private static String joinNonEmpty(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(p.trim());
        }
        return sb.toString();
    }

    private static CompiledRule compileRule(FilterRule rule) {
        if (rule == null || !rule.isStructurallyValid()) return null;
        int effTypeMask = rule.getEffectiveTypeMask();
        int effScopeMask = rule.getEffectiveChatScopeMask();
        String blkPat = rule.getEffectiveBlockPattern();
        String whtPat = rule.getEffectiveWhitelistPattern();
        List<String> whiteTerms = parseNormalizedTerms(whtPat, rule.caseSensitive);
        boolean pureWhite = rule.isPureWhitelistRule();

        if (pureWhite) {
            if (whiteTerms.isEmpty()) return null;
            return new CompiledRule(rule, Collections.emptyList(), whiteTerms, effTypeMask, effScopeMask, true);
        }

        if (blkPat.isEmpty()) {
            if (effTypeMask == MessageFilterConfig.TYPE_MASK_ANY) return null;
            return new CompiledRule(rule, Collections.emptyList(), whiteTerms, effTypeMask, effScopeMask, false);
        }

        List<String> blockTerms = parseNormalizedTerms(blkPat, rule.caseSensitive);
        if (blockTerms.isEmpty() && effTypeMask == MessageFilterConfig.TYPE_MASK_ANY) return null;
        return new CompiledRule(rule, blockTerms, whiteTerms, effTypeMask, effScopeMask, false);
    }

    private static List<String> parseNormalizedTerms(String rawPattern, boolean caseSensitive) {
        if (rawPattern == null || rawPattern.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> terms = new ArrayList<>();
        for (String raw : rawPattern.split("[|\\r\\n]+")) {
            String t = raw.trim();
            if (!t.isEmpty()) {
                terms.add(caseSensitive ? t : t.toLowerCase(Locale.US));
            }
        }
        return terms;
    }
}
