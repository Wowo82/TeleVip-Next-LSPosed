package com.magiii.televipnext.features.messages;

import com.magiii.televipnext.Configs.ConfigPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Configuration, badge formatting, TTL expiration, and per-chat exclusion helpers
 * for the upgraded {@link ShowDeletedMessages} suite.
 */
public final class DeletedMessagesConfig {

    public static final int PART_ICON = 1 << 0;       // Vector trash icon
    public static final int PART_TEXT = 1 << 1;       // Localized "deleted" text
    public static final int PART_TIME = 1 << 2;       // Deletion timestamp (HH:mm)
    public static final int ALL_BADGE_PARTS = PART_ICON | PART_TEXT | PART_TIME;
    public static final int DEFAULT_BADGE_PARTS = PART_TEXT;

    public static final int COLOR_RED = 0;
    public static final int COLOR_AMBER = 1;
    public static final int COLOR_PURPLE = 2;
    public static final int COLOR_BLUE = 3;
    public static final int COLOR_GRAY = 4;

    public static final int[] COLOR_PRESETS = {
            0xFFFF453A, // Classic Red
            0xFFFF9F0A, // Amber
            0xFFBF5AF2, // Purple
            0xFF2AABEE, // Telegram Blue
            0xFF8E8E93  // Neutral Gray
    };

    public static final int[] TTL_PRESET_DAYS = {0, 7, 30, 90};

    private static final String PREF_IGNORE_BOTS = "showDeletedIgnoreBots";
    private static final String PREF_IGNORE_OWN = "showDeletedIgnoreOwn";
    private static final String PREF_ARCHIVE_ENABLED = "showDeletedArchiveEnabled";
    private static final String PREF_SAVE_MEDIA = "showDeletedSaveMedia";
    private static final String PREF_HIGHLIGHT_BUBBLE = "showDeletedHighlightBubble";
    private static final String PREF_BADGE_PARTS = "showDeletedBadgePartsMask";
    private static final String PREF_COLOR_PRESET = "showDeletedColorPresetInt";
    private static final String PREF_TTL_DAYS = "showDeletedTtlDaysInt";
    private static final String PREF_EXCLUDED_CHATS = "showDeletedExcludedChats";

    private static volatile Snapshot cached;

    private DeletedMessagesConfig() {}

    public static final class Snapshot {
        public final boolean ignoreBots;
        public final boolean ignoreOwnMessages;
        public final boolean archiveEnabled;
        public final boolean saveMediaFiles;
        public final boolean highlightBubble;
        public final int badgeParts;
        public final int colorPreset;
        public final int ttlDays;
        public final Map<Long, String> excludedDialogs;

        public Snapshot(
                boolean ignoreBots,
                boolean ignoreOwnMessages,
                boolean archiveEnabled,
                boolean saveMediaFiles,
                boolean highlightBubble,
                int badgeParts,
                int colorPreset,
                int ttlDays,
                Map<Long, String> excludedDialogs) {
            this.ignoreBots = ignoreBots;
            this.ignoreOwnMessages = ignoreOwnMessages;
            this.archiveEnabled = archiveEnabled;
            this.saveMediaFiles = saveMediaFiles;
            this.highlightBubble = highlightBubble;
            this.badgeParts = normalizeBadgeParts(badgeParts);
            this.colorPreset = clampColorPreset(colorPreset);
            this.ttlDays = normalizeTtlDays(ttlDays);
            this.excludedDialogs = excludedDialogs != null
                    ? new LinkedHashMap<>(excludedDialogs)
                    : new LinkedHashMap<>();
        }

        public boolean isDialogExcluded(long dialogId) {
            return DeletedMessagesConfig.isDialogExcluded(excludedDialogs, dialogId);
        }
    }

    public static Snapshot load() {
        Snapshot snap = cached;
        if (snap != null) return snap;
        snap = readFromPrefs();
        cached = snap;
        return snap;
    }

    public static void invalidateCache() {
        cached = null;
    }

    private static Snapshot readFromPrefs() {
        boolean ignoreBots = ConfigPreferences.contains(PREF_IGNORE_BOTS)
                && ConfigPreferences.getBoolean(PREF_IGNORE_BOTS);
        boolean ignoreOwn = ConfigPreferences.contains(PREF_IGNORE_OWN)
                && ConfigPreferences.getBoolean(PREF_IGNORE_OWN);
        boolean archiveEnabled = !ConfigPreferences.contains(PREF_ARCHIVE_ENABLED)
                || ConfigPreferences.getBoolean(PREF_ARCHIVE_ENABLED);
        boolean saveMedia = !ConfigPreferences.contains(PREF_SAVE_MEDIA)
                || ConfigPreferences.getBoolean(PREF_SAVE_MEDIA);
        boolean highlightBubble = ConfigPreferences.contains(PREF_HIGHLIGHT_BUBBLE)
                && ConfigPreferences.getBoolean(PREF_HIGHLIGHT_BUBBLE);
        int badgeParts = ConfigPreferences.contains(PREF_BADGE_PARTS)
                ? normalizeBadgeParts(ConfigPreferences.getInt(PREF_BADGE_PARTS))
                : DEFAULT_BADGE_PARTS;
        int color = ConfigPreferences.contains(PREF_COLOR_PRESET)
                ? ConfigPreferences.getInt(PREF_COLOR_PRESET) : COLOR_RED;
        int ttl = ConfigPreferences.contains(PREF_TTL_DAYS)
                ? ConfigPreferences.getInt(PREF_TTL_DAYS) : 0;
        String rawExcluded = ConfigPreferences.contains(PREF_EXCLUDED_CHATS)
                ? ConfigPreferences.getString(PREF_EXCLUDED_CHATS) : "";
        return new Snapshot(ignoreBots, ignoreOwn, archiveEnabled, saveMedia, highlightBubble,
                badgeParts, color, ttl, parseExcludedDialogs(rawExcluded));
    }

    public static boolean isIgnoreBots() {
        return load().ignoreBots;
    }

    public static void setIgnoreBots(boolean value) {
        ConfigPreferences.putBoolean(PREF_IGNORE_BOTS, value);
        invalidateCache();
    }

    public static boolean isIgnoreOwnMessages() {
        return load().ignoreOwnMessages;
    }

    public static void setIgnoreOwnMessages(boolean value) {
        ConfigPreferences.putBoolean(PREF_IGNORE_OWN, value);
        invalidateCache();
    }

    public static boolean isArchiveEnabled() {
        return load().archiveEnabled;
    }

    public static void setArchiveEnabled(boolean value) {
        ConfigPreferences.putBoolean(PREF_ARCHIVE_ENABLED, value);
        invalidateCache();
    }

    public static boolean isSaveMediaFiles() {
        return load().saveMediaFiles;
    }

    public static void setSaveMediaFiles(boolean value) {
        ConfigPreferences.putBoolean(PREF_SAVE_MEDIA, value);
        invalidateCache();
    }

    public static boolean isHighlightBubble() {
        return load().highlightBubble;
    }

    public static void setHighlightBubble(boolean value) {
        ConfigPreferences.putBoolean(PREF_HIGHLIGHT_BUBBLE, value);
        invalidateCache();
    }

    public static int getBadgeParts() {
        return load().badgeParts;
    }

    public static void setBadgeParts(int partsMask) {
        ConfigPreferences.putInt(PREF_BADGE_PARTS, normalizeBadgeParts(partsMask));
        invalidateCache();
    }

    /**
     * Enables or disables a single badge component ({@link #PART_ICON}, {@link #PART_TEXT},
     * or {@link #PART_TIME}). Refuses to disable the last remaining enabled component so
     * deleted messages always remain visually distinguishable.
     *
     * @return {@code true} if the mask changed, {@code false} if blocked because it was the last part.
     */
    public static boolean setBadgePartEnabled(int partBit, boolean enabled) {
        int cur = getBadgeParts();
        int next = togglePartBit(cur, partBit, enabled);
        if (next == cur) return false;
        setBadgeParts(next);
        return true;
    }

    public static boolean isBadgePartEnabled(int partBit) {
        return hasBadgePart(getBadgeParts(), partBit);
    }

    public static int getColorPreset() {
        return load().colorPreset;
    }

    public static void setColorPreset(int preset) {
        ConfigPreferences.putInt(PREF_COLOR_PRESET, clampColorPreset(preset));
        invalidateCache();
    }

    public static int getTtlDays() {
        return load().ttlDays;
    }

    public static void setTtlDays(int days) {
        ConfigPreferences.putInt(PREF_TTL_DAYS, normalizeTtlDays(days));
        invalidateCache();
    }

    public static Map<Long, String> getExcludedDialogs() {
        return new LinkedHashMap<>(load().excludedDialogs);
    }

    public static boolean isDialogExcluded(long dialogId) {
        return load().isDialogExcluded(dialogId);
    }

    public static void addExcludedDialog(long dialogId, String title) {
        if (dialogId == 0L) return;
        Map<Long, String> map = getExcludedDialogs();
        String safeTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : String.valueOf(dialogId);
        map.put(dialogId, safeTitle);
        saveExcludedDialogs(map);
    }

    public static void removeExcludedDialog(long dialogId) {
        Map<Long, String> map = getExcludedDialogs();
        if (map.remove(dialogId) != null) {
            saveExcludedDialogs(map);
        }
    }

    public static void saveExcludedDialogs(Map<Long, String> dialogs) {
        ConfigPreferences.putString(PREF_EXCLUDED_CHATS, encodeExcludedDialogs(dialogs));
        invalidateCache();
    }

    public static int normalizeBadgeParts(int mask) {
        int clean = mask & ALL_BADGE_PARTS;
        return clean != 0 ? clean : DEFAULT_BADGE_PARTS;
    }

    public static boolean hasBadgePart(int mask, int partBit) {
        return (normalizeBadgeParts(mask) & partBit) != 0;
    }

    public static int togglePartBit(int currentMask, int partBit, boolean enabled) {
        int cur = normalizeBadgeParts(currentMask);
        int bit = partBit & ALL_BADGE_PARTS;
        if (bit == 0) return cur;
        int candidate = enabled ? (cur | bit) : (cur & ~bit);
        return candidate != 0 ? candidate : cur;
    }

    public static int clampColorPreset(int preset) {
        return (preset >= 0 && preset < COLOR_PRESETS.length) ? preset : COLOR_RED;
    }

    public static int resolveBadgeColor(int preset) {
        return COLOR_PRESETS[clampColorPreset(preset)];
    }

    public static int resolveActiveBadgeColor() {
        return resolveBadgeColor(getColorPreset());
    }

    public static int normalizeTtlDays(int days) {
        return Math.max(0, days);
    }

    public static boolean isDialogExcluded(Map<Long, String> excluded, long dialogId) {
        if (excluded == null || excluded.isEmpty() || dialogId == 0L) return false;
        return excluded.containsKey(dialogId);
    }

    public static boolean includesIcon(int badgeParts) {
        return hasBadgePart(badgeParts, PART_ICON);
    }

    /**
     * Formats the text portion of the badge from composable {@code badgeParts} flags
     * ({@link #PART_ICON}, {@link #PART_TEXT}, {@link #PART_TIME}).
     * If only {@link #PART_TIME} is enabled and {@code deletedAtMs <= 0}, falls back to the
     * localized deleted text so historical messages still display an unmistakable badge.
     */
    public static String formatBadgeText(String localizedDeleted, int badgeParts, long deletedAtMs) {
        int mask = normalizeBadgeParts(badgeParts);
        boolean showIcon = (mask & PART_ICON) != 0;
        boolean showText = (mask & PART_TEXT) != 0;
        boolean showTime = (mask & PART_TIME) != 0;

        String base = (localizedDeleted != null && !localizedDeleted.trim().isEmpty())
                ? localizedDeleted.trim() : "deleted";
        String timeStr = (showTime && deletedAtMs > 0L)
                ? new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(deletedAtMs))
                : "";

        if (showText && !timeStr.isEmpty()) {
            return base + " \u00B7 " + timeStr;
        }
        if (showText) {
            return base;
        }
        if (!timeStr.isEmpty()) {
            return timeStr;
        }
        return showIcon ? "" : base;
    }

    /**
     * Formats elapsed time between original message send time (seconds) and deletion time (ms).
     */
    public static String formatDeletionDelta(long sentAtSec, long deletedAtMs) {
        if (sentAtSec <= 0L || deletedAtMs <= 0L) return "";
        long deltaSec = (deletedAtMs / 1000L) - sentAtSec;
        if (deltaSec < 0L) deltaSec = 0L;
        if (deltaSec < 60L) {
            return deltaSec + "s";
        }
        long mins = deltaSec / 60L;
        long remSec = deltaSec % 60L;
        if (mins < 60L) {
            return remSec > 0 ? (mins + "m " + remSec + "s") : (mins + "m");
        }
        long hours = mins / 60L;
        long remMin = mins % 60L;
        if (hours < 24L) {
            return remMin > 0 ? (hours + "h " + remMin + "m") : (hours + "h");
        }
        long days = hours / 24L;
        long remHours = hours % 24L;
        return remHours > 0 ? (days + "d " + remHours + "h") : (days + "d");
    }

    public static String encodeExcludedDialogs(Map<Long, String> dialogs) {
        if (dialogs == null || dialogs.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<Long, String> e : dialogs.entrySet()) {
            if (e.getKey() == null || e.getKey() == 0L) continue;
            if (!first) sb.append('\n');
            first = false;
            String title = e.getValue() != null ? e.getValue() : "";
            title = title.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
            sb.append(e.getKey()).append('\t').append(title);
        }
        return sb.toString();
    }

    public static LinkedHashMap<Long, String> parseExcludedDialogs(String raw) {
        LinkedHashMap<Long, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        String[] lines = raw.split("\n");
        for (String line : lines) {
            if (line == null || line.trim().isEmpty()) continue;
            int tab = line.indexOf('\t');
            String idPart = tab >= 0 ? line.substring(0, tab).trim() : line.trim();
            String titlePart = tab >= 0 ? line.substring(tab + 1).trim() : "";
            try {
                long id = Long.parseLong(idPart);
                if (id != 0L) {
                    out.put(id, titlePart.isEmpty() ? String.valueOf(id) : titlePart);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }
}
