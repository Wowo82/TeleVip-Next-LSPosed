package com.magiii.televipnext.features.media;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MediaFileSizeConfigTest {

    @Test
    public void masterOffDisablesEveryKind() {
        MediaFileSizeConfig.Config cfg = new MediaFileSizeConfig.Config(
                false, true, true, true, true, true, true, true, true);
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_PHOTO));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_VIDEO));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_GIF));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_DOCUMENT));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_ROUND_VIDEO));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_VOICE));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_MUSIC));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_STICKER));
        assertEquals("Off", MediaFileSizeConfig.formatSummaryLabel(cfg, "On", "Off"));
    }

    @Test
    public void perTypeTogglesFilterIndependently() {
        MediaFileSizeConfig.Config cfg = new MediaFileSizeConfig.Config(
                true, true, false, true, false, true, false, true, false);
        assertTrue(cfg.isKindEnabled(MediaFileSizeConfig.KIND_PHOTO));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_VIDEO));
        assertTrue(cfg.isKindEnabled(MediaFileSizeConfig.KIND_ROUND_VIDEO));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_GIF));
        assertTrue(cfg.isKindEnabled(MediaFileSizeConfig.KIND_DOCUMENT));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_MUSIC));
        assertTrue(cfg.isKindEnabled(MediaFileSizeConfig.KIND_VOICE));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_STICKER));
        assertFalse(cfg.isKindEnabled(MediaFileSizeConfig.KIND_NONE));
        assertEquals(4, cfg.enabledTypeCount());
        assertEquals("4/8", MediaFileSizeConfig.formatSummaryLabel(cfg, "On", "Off"));

        MediaFileSizeConfig.Config stickerOnly = new MediaFileSizeConfig.Config(
                true, false, false, false, false, false, false, false, true);
        assertTrue(stickerOnly.isKindEnabled(MediaFileSizeConfig.KIND_STICKER));
        assertEquals("1/8", MediaFileSizeConfig.formatSummaryLabel(stickerOnly, "On", "Off"));
    }

    @Test
    public void summaryLabelReflectsAllEnabledOrAllSubTogglesDisabled() {
        MediaFileSizeConfig.Config allOn = new MediaFileSizeConfig.Config(
                true, true, true, true, true, true, true, true, true);
        assertEquals("On", MediaFileSizeConfig.formatSummaryLabel(allOn, "On", "Off"));

        MediaFileSizeConfig.Config defaultLike = new MediaFileSizeConfig.Config(
                true, true, true, true, true, true, true, true, false);
        assertEquals("7/8", MediaFileSizeConfig.formatSummaryLabel(defaultLike, "On", "Off"));

        MediaFileSizeConfig.Config allSubOff = new MediaFileSizeConfig.Config(
                true, false, false, false, false, false, false, false, false);
        assertEquals("Off", MediaFileSizeConfig.formatSummaryLabel(allSubOff, "On", "Off"));
    }

    @Test
    public void documentClassifierDistinguishesVoiceMusicRoundVideoAndVisualMedia() {
        assertEquals(MediaFileSizeConfig.KIND_STICKER,
                MediaFileSizeConfig.classifyDocumentKind(true, false, false, false, false, false, false, false, false));
        assertEquals(MediaFileSizeConfig.KIND_ROUND_VIDEO,
                MediaFileSizeConfig.classifyDocumentKind(false, true, false, false, false, false, false, false, false));
        assertEquals(MediaFileSizeConfig.KIND_VOICE,
                MediaFileSizeConfig.classifyDocumentKind(false, false, true, true, false, false, true, false, false));
        assertEquals(MediaFileSizeConfig.KIND_VOICE,
                MediaFileSizeConfig.classifyDocumentKind(false, false, false, false, false, false, true, true, false));
        assertEquals(MediaFileSizeConfig.KIND_MUSIC,
                MediaFileSizeConfig.classifyDocumentKind(false, false, true, false, false, false, true, false, true));
        assertEquals(MediaFileSizeConfig.KIND_GIF,
                MediaFileSizeConfig.classifyDocumentKind(false, false, false, false, true, true, false, false, false));
        assertEquals(MediaFileSizeConfig.KIND_VIDEO,
                MediaFileSizeConfig.classifyDocumentKind(false, false, false, false, false, true, false, false, false));
        assertEquals(MediaFileSizeConfig.KIND_DOCUMENT,
                MediaFileSizeConfig.classifyDocumentKind(false, false, false, false, false, false, false, false, false));

        assertTrue(MediaFileSizeConfig.isInlineDurationKind(MediaFileSizeConfig.KIND_VOICE));
        assertTrue(MediaFileSizeConfig.isInlineDurationKind(MediaFileSizeConfig.KIND_MUSIC));
        assertTrue(MediaFileSizeConfig.isInlineDurationKind(MediaFileSizeConfig.KIND_ROUND_VIDEO));
        assertFalse(MediaFileSizeConfig.isInlineDurationKind(MediaFileSizeConfig.KIND_VIDEO));
        assertFalse(MediaFileSizeConfig.isInlineDurationKind(MediaFileSizeConfig.KIND_STICKER));

        assertTrue(MediaFileSizeConfig.isOverlayBadgeKind(MediaFileSizeConfig.KIND_PHOTO));
        assertTrue(MediaFileSizeConfig.isOverlayBadgeKind(MediaFileSizeConfig.KIND_VIDEO));
        assertTrue(MediaFileSizeConfig.isOverlayBadgeKind(MediaFileSizeConfig.KIND_GIF));
        assertTrue(MediaFileSizeConfig.isOverlayBadgeKind(MediaFileSizeConfig.KIND_DOCUMENT));
        assertTrue(MediaFileSizeConfig.isOverlayBadgeKind(MediaFileSizeConfig.KIND_STICKER));
        assertFalse(MediaFileSizeConfig.isOverlayBadgeKind(MediaFileSizeConfig.KIND_ROUND_VIDEO));
    }

    @Test
    public void formatFileSizeFormatsAllUnitsConsistently() {
        assertNull(MediaFileSizeConfig.formatFileSize(0L));
        assertNull(MediaFileSizeConfig.formatFileSize(-12L));
        assertEquals("512 B", MediaFileSizeConfig.formatFileSize(512L));
        assertEquals("142.3 KB", MediaFileSizeConfig.formatFileSize(Math.round(142.3 * 1024)));
        assertEquals("8.4 MB", MediaFileSizeConfig.formatFileSize(Math.round(8.4 * 1024 * 1024)));
        assertEquals("1.25 GB", MediaFileSizeConfig.formatFileSize(Math.round(1.25 * 1024 * 1024 * 1024)));
    }

    @Test
    public void formatDurationWithSizeAppendsWithoutDuplication() {
        assertEquals("00:23 \u00B7 142.3 KB",
                MediaFileSizeConfig.formatDurationWithSize("00:23", "142.3 KB"));
        assertEquals("0:00 / 3:42 \u00B7 8.4 MB",
                MediaFileSizeConfig.formatDurationWithSize("0:00 / 3:42", "8.4 MB"));
        assertEquals("00:12 \u00B7 1.2 MB",
                MediaFileSizeConfig.formatDurationWithSize("00:12", "1.2 MB"));

        // Avoid duplicating when already formatted or natively suffixed by client forks
        assertEquals("00:23 \u00B7 142.3 KB",
                MediaFileSizeConfig.formatDurationWithSize("00:23 \u00B7 142.3 KB", "142.3 KB"));
        assertEquals("0:00 / 3:42 \u00B7 8.4 MB",
                MediaFileSizeConfig.formatDurationWithSize("0:00 / 3:42 \u00B7 8.4 MB", "9.0 MB"));
        assertTrue(MediaFileSizeConfig.alreadyHasSizeSuffix("00:23 142.3 KB"));
        assertFalse(MediaFileSizeConfig.alreadyHasSizeSuffix("00:23"));
        assertFalse(MediaFileSizeConfig.alreadyHasSizeSuffix("0:00 / 3:42"));

        assertNull(MediaFileSizeConfig.formatDurationWithSize(null, "1.0 MB"));
        assertEquals("00:23", MediaFileSizeConfig.formatDurationWithSize("00:23", null));
    }
}
