package com.magiii.televipnext.features.media;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;

import java.lang.reflect.Field;
import java.util.Locale;

/**
 * Configuration and pure formatting helpers for {@link ShowMediaFileSize}.
 * Stores master and per-type visibility toggles in {@link ConfigPreferences},
 * defaulting individual media types to {@code true} so existing users retain
 * full coverage until they customize specific types.
 */
public final class MediaFileSizeConfig {

    public static final int KIND_NONE = 0;
    public static final int KIND_PHOTO = 1;
    public static final int KIND_VIDEO = 2;
    public static final int KIND_GIF = 3;
    public static final int KIND_DOCUMENT = 4;
    public static final int KIND_ROUND_VIDEO = 5;
    public static final int KIND_VOICE = 6;
    public static final int KIND_MUSIC = 7;
    public static final int KIND_STICKER = 8;
    public static final int TOTAL_TYPES = 8;

    public static final float PILL_MARGIN_DP = 5f;
    public static final float TIME_PILL_GAP_DP = 4f;
    public static final float TIME_PILL_PADDING_DP = 14f;
    public static final float TIME_PILL_HEIGHT_DP = 18f;
    public static final float OUTGOING_CHECKMARK_DP = 20f;
    public static final float VIDEO_DURATION_OFFSET_DP = 23f;
    public static final float VIDEO_MIN_STACK_HEIGHT_DP = 56f;

    private static final String DURATION_SEPARATOR = " \u00B7 ";

    private MediaFileSizeConfig() {}

    /**
     * Immutable snapshot of master and per-type media file size settings.
     */
    public static final class Config {
        public final boolean enabled;
        public final boolean photo;
        public final boolean video;
        public final boolean roundVideo;
        public final boolean gif;
        public final boolean document;
        public final boolean music;
        public final boolean voice;
        public final boolean sticker;

        public Config(
                boolean enabled,
                boolean photo,
                boolean video,
                boolean roundVideo,
                boolean gif,
                boolean document,
                boolean music,
                boolean voice,
                boolean sticker) {
            this.enabled = enabled;
            this.photo = photo;
            this.video = video;
            this.roundVideo = roundVideo;
            this.gif = gif;
            this.document = document;
            this.music = music;
            this.voice = voice;
            this.sticker = sticker;
        }

        public boolean isKindEnabled(int kind) {
            if (!enabled) return false;
            switch (kind) {
                case KIND_PHOTO:
                    return photo;
                case KIND_VIDEO:
                    return video;
                case KIND_GIF:
                    return gif;
                case KIND_DOCUMENT:
                    return document;
                case KIND_ROUND_VIDEO:
                    return roundVideo;
                case KIND_VOICE:
                    return voice;
                case KIND_MUSIC:
                    return music;
                case KIND_STICKER:
                    return sticker;
                default:
                    return false;
            }
        }

        public int enabledTypeCount() {
            int count = 0;
            if (photo) count++;
            if (video) count++;
            if (roundVideo) count++;
            if (gif) count++;
            if (document) count++;
            if (music) count++;
            if (voice) count++;
            if (sticker) count++;
            return count;
        }
    }

    public static Config load() {
        return new Config(
                isEnabled(),
                getPhotoEnabled(),
                getVideoEnabled(),
                getRoundVideoEnabled(),
                getGifEnabled(),
                getDocumentEnabled(),
                getMusicEnabled(),
                getVoiceEnabled(),
                getStickerEnabled()
        );
    }

    public static boolean isEnabled() {
        return ConfigPreferences.isInitialized() && ConfigPreferences.getBoolean(Keys.ShowMediaFileSize);
    }

    public static void setEnabled(boolean v) {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.putBoolean(Keys.ShowMediaFileSize, v);
    }

    public static boolean getPhotoEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizePhoto); }
    public static void setPhotoEnabled(boolean v) { putBool(Keys.MediaFileSizePhoto, v); }

    public static boolean getVideoEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizeVideo); }
    public static void setVideoEnabled(boolean v) { putBool(Keys.MediaFileSizeVideo, v); }

    public static boolean getRoundVideoEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizeRoundVideo); }
    public static void setRoundVideoEnabled(boolean v) { putBool(Keys.MediaFileSizeRoundVideo, v); }

    public static boolean getGifEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizeGif); }
    public static void setGifEnabled(boolean v) { putBool(Keys.MediaFileSizeGif, v); }

    public static boolean getDocumentEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizeDocument); }
    public static void setDocumentEnabled(boolean v) { putBool(Keys.MediaFileSizeDocument, v); }

    public static boolean getMusicEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizeMusic); }
    public static void setMusicEnabled(boolean v) { putBool(Keys.MediaFileSizeMusic, v); }

    public static boolean getVoiceEnabled() { return getBoolDefaultTrue(Keys.MediaFileSizeVoice); }
    public static void setVoiceEnabled(boolean v) { putBool(Keys.MediaFileSizeVoice, v); }

    public static boolean getStickerEnabled() { return getBoolDefaultFalse(Keys.MediaFileSizeSticker); }
    public static void setStickerEnabled(boolean v) { putBool(Keys.MediaFileSizeSticker, v); }

    private static boolean getBoolDefaultTrue(String key) {
        if (!ConfigPreferences.isInitialized() || !ConfigPreferences.contains(key)) {
            return true;
        }
        return ConfigPreferences.getBoolean(key);
    }

    private static boolean getBoolDefaultFalse(String key) {
        return ConfigPreferences.isInitialized() && ConfigPreferences.getBoolean(key);
    }

    private static void putBool(String key, boolean v) {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.putBoolean(key, v);
    }

    public static int classifyDocumentKind(
            boolean isSticker,
            boolean isRoundVideo,
            boolean isAudioAttr,
            boolean isVoiceAttr,
            boolean isGif,
            boolean isVideo,
            boolean isAudioMime,
            boolean msgIsVoice,
            boolean msgIsMusic) {
        if (isSticker) return KIND_STICKER;
        if (isRoundVideo) return KIND_ROUND_VIDEO;
        if (isVoiceAttr || msgIsVoice) return KIND_VOICE;
        if (isAudioAttr || isAudioMime || msgIsMusic) return KIND_MUSIC;
        if (isGif) return KIND_GIF;
        if (isVideo) return KIND_VIDEO;
        return KIND_DOCUMENT;
    }

    public static boolean isInlineDurationKind(int kind) {
        return kind == KIND_ROUND_VIDEO || kind == KIND_VOICE || kind == KIND_MUSIC;
    }

    public static boolean isOverlayBadgeKind(int kind) {
        return kind == KIND_PHOTO || kind == KIND_VIDEO || kind == KIND_GIF
                || kind == KIND_DOCUMENT || kind == KIND_STICKER;
    }

    public static String formatFileSize(long bytes) {
        if (bytes <= 0L) return null;
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static String formatDurationWithSize(String baseDuration, String sizeLabel) {
        if (baseDuration == null || baseDuration.isEmpty()) return baseDuration;
        if (sizeLabel == null || sizeLabel.isEmpty()) return baseDuration;
        if (alreadyHasSizeSuffix(baseDuration)) return baseDuration;
        return baseDuration + DURATION_SEPARATOR + sizeLabel;
    }

    public static boolean alreadyHasSizeSuffix(String text) {
        if (text == null) return false;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return false;
        String[] units = {" GB", " MB", " KB", " B"};
        for (String unit : units) {
            if (trimmed.endsWith(unit)) {
                int digitIdx = trimmed.length() - unit.length() - 1;
                if (digitIdx >= 0 && Character.isDigit(trimmed.charAt(digitIdx))) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String formatSummaryLabel(Config cfg, String onLabel, String offLabel) {
        if (cfg == null || !cfg.enabled || cfg.enabledTypeCount() == 0) {
            return offLabel;
        }
        int count = cfg.enabledTypeCount();
        if (count >= TOTAL_TYPES) {
            return onLabel;
        }
        return count + "/" + TOTAL_TYPES;
    }

    /**
     * Checks whether a bottom-left file-size pill collides with a media timestamp pill
     * expressed in the same coordinate space (cell-local for single media, or parent
     * RecyclerListView space for multi-tile albums where the bottom-right tile's wide
     * timestamp pill can overflow left into adjacent bottom-row tiles).
     */
    public static boolean collidesWithTimePill(
            float badgeLeft, float badgeTop, float badgeRight, float badgeBottom,
            float timeOwnerRight, float timeOwnerBottom,
            int timeWidthPx, boolean isOutOwner,
            float marginPx, float density) {
        if (timeWidthPx <= 0 || density <= 0f) {
            return false;
        }
        float timePillW = timeWidthPx
                + TIME_PILL_PADDING_DP * density
                + (isOutOwner ? OUTGOING_CHECKMARK_DP * density : 0f);
        float timeRight = timeOwnerRight - marginPx;
        float timeLeft = timeRight - timePillW;
        float timeBottom = timeOwnerBottom - marginPx;
        float timeTop = timeBottom - TIME_PILL_HEIGHT_DP * density;
        float gapPx = TIME_PILL_GAP_DP * density;
        return (badgeRight + gapPx) > timeLeft
                && badgeLeft < timeRight
                && badgeBottom > timeTop
                && badgeTop < timeBottom;
    }

    /**
     * Resolves the cell-local top Y coordinate for a media file-size pill.
     * Album tiles default to a uniform top-left corner so every tile aligns symmetrically
     * and leaves the bottom edge clear for Telegram's timestamp pill; single media defaults
     * to bottom-left and moves up only when colliding with a media timestamp pill.
     */
    public static float resolveBadgeTopPx(
            int kind,
            float imageY, float imageH,
            float pillH, float marginPx, float density,
            boolean inAlbum,
            boolean hasTopLeftOverlay,
            boolean collidesWithTime) {
        float bottomTop = imageY + imageH - marginPx - pillH;
        if (kind == KIND_DOCUMENT) {
            return bottomTop;
        }
        if (inAlbum) {
            if (!hasTopLeftOverlay) {
                return imageY + marginPx;
            }
            if (!collidesWithTime) {
                return bottomTop;
            }
            return imageH >= VIDEO_MIN_STACK_HEIGHT_DP * density
                    ? imageY + VIDEO_DURATION_OFFSET_DP * density
                    : Float.NaN;
        }
        if (!collidesWithTime) {
            return bottomTop;
        }
        if (hasTopLeftOverlay) {
            return imageH >= VIDEO_MIN_STACK_HEIGHT_DP * density
                    ? imageY + VIDEO_DURATION_OFFSET_DP * density
                    : Float.NaN;
        }
        return imageY + marginPx;
    }

    /**
     * Checks whether a video cell currently draws Telegram's top-left video overlay badge
     * (duration/mute/loading progress). Works with both raw and R8-mapped fields, and fails
     * safe ({@code true}) for album tiles if all four overlay fields failed to resolve.
     */
    public static boolean hasTopLeftVideoOverlay(
            Object cell, boolean inAlbum,
            Field videoInfoField, Field loadingProgressField,
            Field autoPlayingField, Field infoField) {
        if (cell == null) return false;
        try {
            if (inAlbum) {
                if (videoInfoField == null && loadingProgressField == null
                        && autoPlayingField == null && infoField == null) {
                    return true;
                }
                if (videoInfoField != null && videoInfoField.get(cell) != null) {
                    return true;
                }
                if (loadingProgressField != null && loadingProgressField.get(cell) != null) {
                    return true;
                }
                if (autoPlayingField != null && autoPlayingField.getBoolean(cell)) {
                    return infoField == null || infoField.get(cell) != null;
                }
                return false;
            }
            if (infoField != null && videoInfoField != null) {
                return infoField.get(cell) != null || videoInfoField.get(cell) != null;
            }
        } catch (Throwable ignored) {
        }
        return !inAlbum;
    }

    /**
     * Verifies whether the bottom-rightmost visible album tile (at index {@code idxBottom}
     * inside {@code GroupedMessages.messages}) is the album's true final tile rather than an
     * upper row whose real bottom row is currently scrolled offscreen. Supports both ascending
     * and descending message lists.
     */
    public static boolean isTrueAlbumLastIndex(int idxTopLeft, int idxBottomRight, int totalCount) {
        if (totalCount <= 1) {
            return true;
        }
        if (idxTopLeft < 0 || idxBottomRight < 0 || idxTopLeft >= totalCount || idxBottomRight >= totalCount) {
            return false;
        }
        if (idxBottomRight > idxTopLeft) {
            return idxBottomRight == totalCount - 1;
        }
        if (idxBottomRight < idxTopLeft) {
            return idxBottomRight == 0;
        }
        return false;
    }

    /**
     * Compares two Telegram message IDs to decide whether {@code candidateId} is newer than
     * {@code otherId}. Server IDs grow positively (1, 2, 3...) while local pending IDs grow
     * negatively (-2100000001, -2100000002...).
     */
    public static boolean isNewerMessageId(int candidateId, int otherId) {
        if (candidateId == otherId) return false;
        if (candidateId > 0 && otherId > 0) {
            return candidateId > otherId;
        }
        if (candidateId < 0 && otherId < 0) {
            return candidateId < otherId;
        }
        // Negative local pending messages are newer than positive synced messages
        return candidateId < 0;
    }
}
