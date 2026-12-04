package com.magiii.televipnext.features.connections;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java configuration, channel parsing, clipboard extraction, pruning,
 * persisted MTProto peer cache, and summary formatting helpers for {@link ProxyScraper}.
 */
public final class ProxyScraperConfig {

    public static final String DEFAULT_CHANNEL_USERNAME = "ProxyMTProto";
    public static final int MAX_SOURCE_CHANNELS = 10;

    public static final int[] MAX_COUNT_OPTIONS = {10, 20, 30, 50};
    public static final int DEFAULT_MAX_COUNT = 30;

    public static final int MODE_ROUND_ROBIN = 0;
    public static final int MODE_SEQUENTIAL = 1;

    private static final int MAX_CACHED_PEERS = 32;

    private static final Pattern CHANNEL_USERNAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{3,31}$");
    private static final Pattern EMBEDDED_CHANNEL_PATTERN = Pattern.compile(
            "(?:https?://)?(?:t|telegram)\\.me/(?:s/)?([A-Za-z][A-Za-z0-9_]{3,31})"
                    + "|(?:^|[\\s,;(\\[])@([A-Za-z][A-Za-z0-9_]{3,31})",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> RESERVED_TME_PATHS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "proxy", "socks", "joinchat", "addlist", "addstickers", "addemoji", "addtheme",
            "setlanguage", "share", "bg", "iv", "login", "contact", "confirmphone",
            "invoice", "boost", "giftcode", "c", "s"
    )));

    private ProxyScraperConfig() {}

    /**
     * Outcome of merging user-entered channel tokens into an existing configured channel list.
     */
    public static final class MergeResult {
        public final List<String> channels;
        public final int addedCount;
        public final int duplicateCount;
        public final int invalidCount;
        public final boolean limitReached;

        public MergeResult(
                List<String> channels,
                int addedCount,
                int duplicateCount,
                int invalidCount,
                boolean limitReached) {
            this.channels = channels;
            this.addedCount = addedCount;
            this.duplicateCount = duplicateCount;
            this.invalidCount = invalidCount;
            this.limitReached = limitReached;
        }
    }

    /**
     * Outcome of pruning dead or non-proxy channels from a configured list.
     */
    public static final class PruneResult {
        public final List<String> channels;
        public final int removedCount;

        public PruneResult(List<String> channels, int removedCount) {
            this.channels = channels;
            this.removedCount = removedCount;
        }
    }

    /**
     * Persisted MTProto channel peer identity ({@code channelId} + {@code accessHash})
     * scoped to a Telegram user ID so restarts avoid redundant {@code contacts.resolveUsername} calls.
     */
    public static final class CachedPeer {
        public final long channelId;
        public final long accessHash;
        public final String canonicalUsername;

        public CachedPeer(long channelId, long accessHash, String canonicalUsername) {
            this.channelId = channelId;
            this.accessHash = accessHash;
            this.canonicalUsername = canonicalUsername;
        }
    }

    public static boolean isEnabled() {
        if (!ConfigPreferences.isInitialized() || !ConfigPreferences.contains(Keys.ProxyScraper)) {
            return true;
        }
        return ConfigPreferences.getBoolean(Keys.ProxyScraper);
    }

    public static void setEnabled(boolean enabled) {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.putBoolean(Keys.ProxyScraper, enabled);
    }

    public static int getMaxCount() {
        if (!ConfigPreferences.isInitialized() || !ConfigPreferences.contains(Keys.ProxyScraperMaxCount)) {
            return DEFAULT_MAX_COUNT;
        }
        return sanitizeMaxCount(ConfigPreferences.getInt(Keys.ProxyScraperMaxCount));
    }

    public static void setMaxCount(int count) {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.putInt(Keys.ProxyScraperMaxCount, sanitizeMaxCount(count));
    }

    public static int sanitizeMaxCount(int count) {
        for (int opt : MAX_COUNT_OPTIONS) {
            if (opt == count) return opt;
        }
        return DEFAULT_MAX_COUNT;
    }

    public static int getFetchMode() {
        if (!ConfigPreferences.isInitialized() || !ConfigPreferences.contains(Keys.ProxyScraperFetchMode)) {
            return MODE_ROUND_ROBIN;
        }
        return sanitizeFetchMode(ConfigPreferences.getInt(Keys.ProxyScraperFetchMode));
    }

    public static void setFetchMode(int mode) {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.putInt(Keys.ProxyScraperFetchMode, sanitizeFetchMode(mode));
    }

    public static int sanitizeFetchMode(int mode) {
        return mode == MODE_SEQUENTIAL ? MODE_SEQUENTIAL : MODE_ROUND_ROBIN;
    }

    public static List<String> getChannels() {
        if (!ConfigPreferences.isInitialized()) {
            return Collections.singletonList(DEFAULT_CHANNEL_USERNAME);
        }
        return parseChannelUsernames(ConfigPreferences.getString(Keys.ProxyScraperChannels));
    }

    public static void setChannels(List<String> channels) {
        if (!ConfigPreferences.isInitialized()) return;
        List<String> sanitized = sanitizeChannelList(channels);
        ConfigPreferences.putString(Keys.ProxyScraperChannels, String.join(",", sanitized));
    }

    public static MergeResult addChannels(String rawInput) {
        List<String> existing = getChannels();
        MergeResult result = mergeChannels(existing, rawInput);
        if (result.addedCount > 0) {
            setChannels(result.channels);
        }
        return result;
    }

    public static MergeResult addVerifiedChannels(Collection<String> verifiedUsernames) {
        if (verifiedUsernames == null || verifiedUsernames.isEmpty()) {
            return new MergeResult(getChannels(), 0, 0, 0, false);
        }
        return addChannels(String.join(",", verifiedUsernames));
    }

    public static List<String> removeChannel(String username) {
        List<String> updated = removeChannelFromList(getChannels(), username);
        setChannels(updated);
        return updated;
    }

    public static PruneResult pruneChannels(Collection<String> deadChannels) {
        PruneResult res = pruneChannelList(getChannels(), deadChannels);
        if (res.removedCount > 0) {
            setChannels(res.channels);
        }
        return res;
    }

    public static void resetToDefault() {
        setChannels(Collections.singletonList(DEFAULT_CHANNEL_USERNAME));
    }

    public static boolean isCustomized() {
        return isCustomized(getChannels());
    }

    public static boolean isCustomized(List<String> channels) {
        if (channels == null || channels.size() != 1) {
            return channels != null && !channels.isEmpty();
        }
        return !DEFAULT_CHANNEL_USERNAME.equalsIgnoreCase(channels.get(0));
    }

    public static boolean canRemoveChannel(List<String> channels, String username) {
        if (channels == null || channels.isEmpty() || username == null) return false;
        if (channels.size() > 1) return true;
        return !DEFAULT_CHANNEL_USERNAME.equalsIgnoreCase(channels.get(0));
    }

    // -------------------------------------------------------------------------
    // Persisted MTProto peer cache (userId:username -> channelId:accessHash)
    // -------------------------------------------------------------------------

    public static synchronized CachedPeer getCachedPeer(long userId, String username) {
        if (!ConfigPreferences.isInitialized() || username == null) return null;
        String key = buildPeerCacheKey(userId, username);
        if (key == null) return null;
        Map<String, CachedPeer> cache = parsePeerCache(ConfigPreferences.getString(Keys.ProxyScraperPeerCache));
        return cache.get(key);
    }

    public static synchronized void putCachedPeer(
            long userId, String username, long channelId, long accessHash, String canonicalUsername) {
        if (!ConfigPreferences.isInitialized() || channelId == 0L || username == null) return;
        String key = buildPeerCacheKey(userId, username);
        if (key == null) return;
        LinkedHashMap<String, CachedPeer> cache = parsePeerCache(ConfigPreferences.getString(Keys.ProxyScraperPeerCache));
        cache.remove(key);
        String cleanCanon = normalizeChannelToken(canonicalUsername);
        cache.put(key, new CachedPeer(channelId, accessHash, cleanCanon));
        while (cache.size() > MAX_CACHED_PEERS) {
            String oldestKey = cache.keySet().iterator().next();
            cache.remove(oldestKey);
        }
        ConfigPreferences.putString(Keys.ProxyScraperPeerCache, serializePeerCache(cache));
    }

    public static synchronized void removeCachedPeer(long userId, String username) {
        if (!ConfigPreferences.isInitialized() || username == null) return;
        String key = buildPeerCacheKey(userId, username);
        if (key == null) return;
        LinkedHashMap<String, CachedPeer> cache = parsePeerCache(ConfigPreferences.getString(Keys.ProxyScraperPeerCache));
        if (cache.remove(key) != null) {
            ConfigPreferences.putString(Keys.ProxyScraperPeerCache, serializePeerCache(cache));
        }
    }

    public static synchronized void clearCachedPeers() {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.remove(Keys.ProxyScraperPeerCache);
    }

    public static String buildPeerCacheKey(long userId, String username) {
        String cleaned = normalizeChannelToken(username);
        if (cleaned == null) return null;
        return userId + ":" + cleaned.toLowerCase(Locale.US);
    }

    static LinkedHashMap<String, CachedPeer> parsePeerCache(String raw) {
        LinkedHashMap<String, CachedPeer> map = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        String[] entries = raw.split(";");
        for (String entry : entries) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq + 1 >= entry.length()) continue;
            String key = entry.substring(0, eq).trim();
            String val = entry.substring(eq + 1).trim();
            String[] parts = val.split(":", -1);
            if (parts.length < 2) continue;
            try {
                long channelId = Long.parseLong(parts[0]);
                long accessHash = Long.parseLong(parts[1]);
                if (channelId == 0L) continue;
                String canonical = parts.length >= 3 ? normalizeChannelToken(parts[2]) : null;
                map.put(key, new CachedPeer(channelId, accessHash, canonical));
            } catch (NumberFormatException ignored) {}
        }
        return map;
    }

    static String serializePeerCache(Map<String, CachedPeer> cache) {
        if (cache == null || cache.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, CachedPeer> e : cache.entrySet()) {
            CachedPeer peer = e.getValue();
            if (peer == null || peer.channelId == 0L) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey())
                    .append('=')
                    .append(peer.channelId)
                    .append(':')
                    .append(peer.accessHash);
            if (peer.canonicalUsername != null && !peer.canonicalUsername.isEmpty()) {
                sb.append(':').append(peer.canonicalUsername);
            }
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Channel parsing, clipboard extraction, merging & pruning
    // -------------------------------------------------------------------------

    /**
     * Parses a persisted channel list string (comma/whitespace/semicolon separated),
     * always falling back to {@link #DEFAULT_CHANNEL_USERNAME} if empty or invalid.
     */
    public static List<String> parseChannelUsernames(String raw) {
        List<String> valid = parseValidTokens(raw);
        if (valid.isEmpty()) {
            return Collections.singletonList(DEFAULT_CHANNEL_USERNAME);
        }
        return valid;
    }

    /**
     * Extracts unique valid public Telegram channel usernames from free-form input
     * (supports {@code @name}, {@code name}, {@code https://t.me/name}, {@code t.me/s/name/123},
     * and {@code tg://resolve?domain=name}), without falling back to the default channel.
     */
    public static List<String> parseValidTokens(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.emptyList();
        }
        LinkedHashMap<String, String> unique = new LinkedHashMap<>();
        String[] tokens = raw.split("[\\s,;]+");
        for (String token : tokens) {
            String cleaned = normalizeChannelToken(token);
            if (cleaned != null) {
                String lower = cleaned.toLowerCase(Locale.US);
                if (!unique.containsKey(lower)) {
                    unique.put(lower, cleaned);
                    if (unique.size() >= MAX_SOURCE_CHANNELS) break;
                }
            }
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * Extracts channel handles from arbitrary clipboard text — handles direct usernames,
     * {@code t.me/channel} links, comma/newline lists, and copied Telegram messages containing
     * {@code @channel} or {@code https://t.me/channel} references.
     */
    public static String extractChannelsForPaste(String clipboardText) {
        if (clipboardText == null) return "";
        String trimmed = clipboardText.trim();
        if (trimmed.isEmpty()) return "";

        LinkedHashMap<String, String> extracted = new LinkedHashMap<>();
        Matcher m = EMBEDDED_CHANNEL_PATTERN.matcher(trimmed);
        while (m.find()) {
            String candidate = m.group(1) != null ? m.group(1) : m.group(2);
            if (candidate == null) continue;
            String lower = candidate.toLowerCase(Locale.US);
            if (m.group(1) != null && RESERVED_TME_PATHS.contains(lower)) continue;
            if (CHANNEL_USERNAME_PATTERN.matcher(candidate).matches()) {
                extracted.putIfAbsent(lower, candidate);
                if (extracted.size() >= MAX_SOURCE_CHANNELS) break;
            }
        }

        if (extracted.isEmpty()) {
            List<String> direct = parseValidTokens(trimmed);
            for (String ch : direct) {
                extracted.putIfAbsent(ch.toLowerCase(Locale.US), ch);
            }
        }

        if (!extracted.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String ch : extracted.values()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append('@').append(ch);
            }
            return sb.toString();
        }

        String oneLine = trimmed.replaceAll("\\s+", " ");
        return oneLine.length() > 120 ? oneLine.substring(0, 120) : oneLine;
    }

    public static MergeResult mergeChannels(List<String> existing, String rawInput) {
        LinkedHashMap<String, String> merged = new LinkedHashMap<>();
        if (existing != null) {
            for (String ch : existing) {
                String cleaned = normalizeChannelToken(ch);
                if (cleaned != null) {
                    merged.putIfAbsent(cleaned.toLowerCase(Locale.US), cleaned);
                    if (merged.size() >= MAX_SOURCE_CHANNELS) break;
                }
            }
        }
        if (merged.isEmpty()) {
            merged.put(DEFAULT_CHANNEL_USERNAME.toLowerCase(Locale.US), DEFAULT_CHANNEL_USERNAME);
        }

        if (rawInput == null || rawInput.trim().isEmpty()) {
            return new MergeResult(new ArrayList<>(merged.values()), 0, 0, 1, false);
        }

        int added = 0;
        int duplicates = 0;
        int invalid = 0;
        boolean limitReached = false;

        String[] tokens = rawInput.split("[\\s,;]+");
        for (String token : tokens) {
            if (token == null || token.trim().isEmpty()) continue;
            String cleaned = normalizeChannelToken(token);
            if (cleaned == null) {
                invalid++;
                continue;
            }
            String lower = cleaned.toLowerCase(Locale.US);
            if (merged.containsKey(lower)) {
                duplicates++;
                continue;
            }
            if (merged.size() >= MAX_SOURCE_CHANNELS) {
                limitReached = true;
                continue;
            }
            merged.put(lower, cleaned);
            added++;
        }

        return new MergeResult(new ArrayList<>(merged.values()), added, duplicates, invalid, limitReached);
    }

    public static List<String> removeChannelFromList(List<String> existing, String target) {
        if (existing == null || existing.isEmpty()) {
            return Collections.singletonList(DEFAULT_CHANNEL_USERNAME);
        }
        String normTarget = normalizeChannelToken(target);
        List<String> remaining = new ArrayList<>(existing.size());
        for (String ch : existing) {
            String cleaned = normalizeChannelToken(ch);
            if (cleaned == null) continue;
            if (normTarget != null && cleaned.equalsIgnoreCase(normTarget)) continue;
            remaining.add(cleaned);
        }
        if (remaining.isEmpty()) {
            return Collections.singletonList(DEFAULT_CHANNEL_USERNAME);
        }
        return remaining;
    }

    /**
     * Removes dead or non-proxy channels from {@code existing}. Never leaves the list empty
     * (falls back to {@link #DEFAULT_CHANNEL_USERNAME}); if the list already contains only
     * {@link #DEFAULT_CHANNEL_USERNAME}, keeps it unchanged with {@code removedCount == 0}.
     */
    public static PruneResult pruneChannelList(List<String> existing, Collection<String> deadChannels) {
        List<String> current = sanitizeChannelList(existing);
        if (deadChannels == null || deadChannels.isEmpty()) {
            return new PruneResult(current, 0);
        }

        Set<String> deadLower = new HashSet<>();
        for (String d : deadChannels) {
            String cleaned = normalizeChannelToken(d);
            if (cleaned != null) {
                deadLower.add(cleaned.toLowerCase(Locale.US));
            }
        }
        if (deadLower.isEmpty()) {
            return new PruneResult(current, 0);
        }

        List<String> kept = new ArrayList<>(current.size());
        int removed = 0;
        for (String ch : current) {
            if (deadLower.contains(ch.toLowerCase(Locale.US))) {
                removed++;
            } else {
                kept.add(ch);
            }
        }
        if (removed == 0) {
            return new PruneResult(current, 0);
        }
        if (kept.isEmpty()) {
            if (current.size() == 1 && DEFAULT_CHANNEL_USERNAME.equalsIgnoreCase(current.get(0))) {
                return new PruneResult(current, 0);
            }
            return new PruneResult(Collections.singletonList(DEFAULT_CHANNEL_USERNAME), removed);
        }
        return new PruneResult(kept, removed);
    }

    public static String normalizeChannelToken(String token) {
        if (token == null) return null;
        String s = token.trim();
        if (s.isEmpty()) return null;

        boolean fromTmeLink = false;
        String lower = s.toLowerCase(Locale.US);
        if (lower.startsWith("https://")) s = s.substring(8);
        else if (lower.startsWith("http://")) s = s.substring(7);
        else if (lower.startsWith("tg://resolve?domain=")) s = s.substring(20);

        lower = s.toLowerCase(Locale.US);
        if (lower.startsWith("t.me/s/")) {
            s = s.substring(7);
            fromTmeLink = true;
        } else if (lower.startsWith("t.me/")) {
            s = s.substring(5);
            fromTmeLink = true;
        } else if (lower.startsWith("telegram.me/s/")) {
            s = s.substring(14);
            fromTmeLink = true;
        } else if (lower.startsWith("telegram.me/")) {
            s = s.substring(12);
            fromTmeLink = true;
        }

        while (s.startsWith("@")) s = s.substring(1);

        int cut = s.length();
        for (char sep : new char[]{'/', '?', '&', '#'}) {
            int idx = s.indexOf(sep);
            if (idx >= 0 && idx < cut) cut = idx;
        }
        s = s.substring(0, cut).trim();
        if (fromTmeLink && RESERVED_TME_PATHS.contains(s.toLowerCase(Locale.US))) {
            return null;
        }
        return CHANNEL_USERNAME_PATTERN.matcher(s).matches() ? s : null;
    }

    public static String formatChannelsBadge(List<String> channels) {
        if (channels == null || channels.isEmpty()) {
            return "@" + DEFAULT_CHANNEL_USERNAME;
        }
        if (channels.size() == 1) {
            return "@" + channels.get(0);
        }
        return "@" + channels.get(0) + " +" + (channels.size() - 1);
    }

    public static String formatSummaryLabel(boolean enabled, List<String> channels, String offLabel) {
        if (!enabled) {
            return offLabel;
        }
        return formatChannelsBadge(channels);
    }

    private static List<String> sanitizeChannelList(List<String> channels) {
        if (channels == null || channels.isEmpty()) {
            return Collections.singletonList(DEFAULT_CHANNEL_USERNAME);
        }
        LinkedHashMap<String, String> unique = new LinkedHashMap<>();
        for (String ch : channels) {
            String cleaned = normalizeChannelToken(ch);
            if (cleaned != null) {
                unique.putIfAbsent(cleaned.toLowerCase(Locale.US), cleaned);
                if (unique.size() >= MAX_SOURCE_CHANNELS) break;
            }
        }
        if (unique.isEmpty()) {
            return Collections.singletonList(DEFAULT_CHANNEL_USERNAME);
        }
        return new ArrayList<>(unique.values());
    }
}
