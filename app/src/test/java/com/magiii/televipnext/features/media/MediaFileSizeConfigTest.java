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

    @Test
    public void singleMediaTimeCollisionMovesNarrowAndOutgoingBadgesUp() {
        float d = 3f;
        float margin = MediaFileSizeConfig.PILL_MARGIN_DP * d;
        float pillW = 44f * d;
        float pillH = 16f * d;

        // Narrow incoming tile (120dp wide) with "ID 6725 01:06:07" (90dp text width)
        float imgX = 10f * d;
        float imgY = 20f * d;
        float narrowW = 120f * d;
        float imgH = 120f * d;
        float badgeLeft = imgX + margin;
        float badgeBottom = imgY + imgH - margin;
        boolean narrowCollides = MediaFileSizeConfig.collidesWithTimePill(
                badgeLeft, badgeBottom - pillH, badgeLeft + pillW, badgeBottom,
                imgX + narrowW, imgY + imgH,
                Math.round(90f * d), false, margin, d);
        assertTrue(narrowCollides);
        assertEquals(imgY + margin,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_PHOTO, imgY, imgH, pillH, margin, d,
                        false, false, true),
                0.01f);
        assertEquals(imgY + MediaFileSizeConfig.VIDEO_DURATION_OFFSET_DP * d,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_VIDEO, imgY, imgH, pillH, margin, d,
                        false, true, true),
                0.01f);
        // Video without a top-left duration pill tucks neatly into the top-left corner
        assertEquals(imgY + margin,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_VIDEO, imgY, imgH, pillH, margin, d,
                        false, false, true),
                0.01f);
        // Short video (< 56dp) with top-left duration pill hides instead of overlapping
        assertTrue(Float.isNaN(MediaFileSizeConfig.resolveBadgeTopPx(
                MediaFileSizeConfig.KIND_VIDEO, imgY, 50f * d, pillH, margin, d,
                false, true, true)));
        // Document thumbnails never move up (timestamp is outside the thumbnail)
        assertEquals(imgY + imgH - margin - pillH,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_DOCUMENT, imgY, imgH, pillH, margin, d,
                        false, false, true),
                0.01f);

        // Album tiles default cleanly to top-left for consistent visual balance across the grid;
        // if an album video has an active top-left overlay, it moves to bottom-left (or stacks
        // below the overlay when bottom-left collides with the album timestamp pill).
        assertEquals(imgY + margin,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_VIDEO, imgY, imgH, pillH, margin, d,
                        true, false, false),
                0.01f);
        assertEquals(imgY + imgH - margin - pillH,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_VIDEO, imgY, imgH, pillH, margin, d,
                        true, true, false),
                0.01f);
        assertEquals(imgY + MediaFileSizeConfig.VIDEO_DURATION_OFFSET_DP * d,
                MediaFileSizeConfig.resolveBadgeTopPx(
                        MediaFileSizeConfig.KIND_VIDEO, imgY, imgH, pillH, margin, d,
                        true, true, true),
                0.01f);

        // Wide photo (280dp) leaves ample space between left size badge and right time pill
        float wideW = 280f * d;
        assertFalse(MediaFileSizeConfig.collidesWithTimePill(
                badgeLeft, badgeBottom - pillH, badgeLeft + pillW, badgeBottom,
                imgX + wideW, imgY + imgH,
                Math.round(90f * d), false, margin, d));

        // Borderline tile (172dp with 5dp margins): incoming fits, outgoing (+20dp checkmarks) collides
        float borderlineW = 172f * d;
        assertFalse(MediaFileSizeConfig.collidesWithTimePill(
                badgeLeft, badgeBottom - pillH, badgeLeft + pillW, badgeBottom,
                imgX + borderlineW, imgY + imgH,
                Math.round(90f * d), false, margin, d));
        assertTrue(MediaFileSizeConfig.collidesWithTimePill(
                badgeLeft, badgeBottom - pillH, badgeLeft + pillW, badgeBottom,
                imgX + borderlineW, imgY + imgH,
                Math.round(90f * d), true, margin, d));
    }

    @Test
    public void albumWideTimePillOverflowMovesAdjacentBottomMiddleTileOnly() {
        float d = 3f;
        float margin = MediaFileSizeConfig.PILL_MARGIN_DP * d;
        float pillW = 44f * d;
        float pillH = 15f * d;
        float tileW = 90f * d;
        float tileH = 110f * d;
        float gap = 2f * d;

        // 3-column bottom row (y: 224..334dp) + upper row right tile (y: 112..222dp)
        float rowBottomTop = 224f * d;
        float rowBottomEnd = rowBottomTop + tileH;
        float col0Left = 10f * d;
        float col1Left = col0Left + tileW + gap;
        float col2Left = col1Left + tileW + gap;
        float ownerRight = col2Left + tileW;
        float ownerBottom = rowBottomEnd;

        // Outgoing wide timestamp pill on bottom-right tile (timeWidth=155dp + 14dp pad + 20dp checks = 189dp)
        int wideTimeW = Math.round(155f * d);
        float badgeBottom = rowBottomEnd - margin;
        float badgeTop = badgeBottom - pillH;

        // Bottom-right tile (col 2) collides
        assertTrue(MediaFileSizeConfig.collidesWithTimePill(
                col2Left + margin, badgeTop, col2Left + margin + pillW, badgeBottom,
                ownerRight, ownerBottom, wideTimeW, true, margin, d));

        // Bottom-middle tile (col 1) ALSO collides because the wide pill overflows left across col 2 into col 1
        assertTrue(MediaFileSizeConfig.collidesWithTimePill(
                col1Left + margin, badgeTop, col1Left + margin + pillW, badgeBottom,
                ownerRight, ownerBottom, wideTimeW, true, margin, d));

        // Bottom-left tile (col 0) does NOT collide (pill ends right of col 0's bottom-left badge)
        assertFalse(MediaFileSizeConfig.collidesWithTimePill(
                col0Left + margin, badgeTop, col0Left + margin + pillW, badgeBottom,
                ownerRight, ownerBottom, wideTimeW, true, margin, d));

        // Upper-row right tile (above col 2) does NOT collide vertically
        float upperBottom = (rowBottomTop - gap) - margin;
        assertFalse(MediaFileSizeConfig.collidesWithTimePill(
                col2Left + margin, upperBottom - pillH, col2Left + margin + pillW, upperBottom,
                ownerRight, ownerBottom, wideTimeW, true, margin, d));

        // Incoming standard ID+seconds pill (105dp text) collides with col 2, misses col 1 normal badge,
        // but catches a wider col 1 badge ("124.5 MB")
        int stdTimeW = Math.round(105f * d);
        assertTrue(MediaFileSizeConfig.collidesWithTimePill(
                col2Left + margin, badgeTop, col2Left + margin + pillW, badgeBottom,
                ownerRight, ownerBottom, stdTimeW, false, margin, d));
        assertFalse(MediaFileSizeConfig.collidesWithTimePill(
                col1Left + margin, badgeTop, col1Left + margin + pillW, badgeBottom,
                ownerRight, ownerBottom, stdTimeW, false, margin, d));
        assertTrue(MediaFileSizeConfig.collidesWithTimePill(
                col1Left + margin, badgeTop, col1Left + margin + 56f * d, badgeBottom,
                ownerRight, ownerBottom, stdTimeW, false, margin, d));
    }

    @Test
    public void albumLastTileScrollDetectionHandlesAscendingAndDescendingLists() {
        // Ascending list [0..9]: bottom-right is index 9
        assertTrue(MediaFileSizeConfig.isTrueAlbumLastIndex(0, 9, 10));
        assertTrue(MediaFileSizeConfig.isTrueAlbumLastIndex(2, 9, 10));  // top scrolled off
        assertTrue(MediaFileSizeConfig.isTrueAlbumLastIndex(7, 9, 10));  // only bottom row visible
        assertFalse(MediaFileSizeConfig.isTrueAlbumLastIndex(0, 6, 10)); // bottom row scrolled off
        assertFalse(MediaFileSizeConfig.isTrueAlbumLastIndex(0, 1, 10)); // only top row visible

        // Descending list [9..0]: bottom-right is index 0
        assertTrue(MediaFileSizeConfig.isTrueAlbumLastIndex(9, 0, 10));
        assertTrue(MediaFileSizeConfig.isTrueAlbumLastIndex(7, 0, 10));  // top scrolled off
        assertTrue(MediaFileSizeConfig.isTrueAlbumLastIndex(2, 0, 10));  // only bottom row visible
        assertFalse(MediaFileSizeConfig.isTrueAlbumLastIndex(9, 3, 10)); // bottom row scrolled off
        assertFalse(MediaFileSizeConfig.isTrueAlbumLastIndex(9, 8, 10)); // only top row visible

        // Message ID ordering (server positive ascending, pending negative descending)
        assertTrue(MediaFileSizeConfig.isNewerMessageId(6725, 6716));
        assertFalse(MediaFileSizeConfig.isNewerMessageId(6716, 6725));
        assertTrue(MediaFileSizeConfig.isNewerMessageId(-2100000002, -2100000001));
        assertFalse(MediaFileSizeConfig.isNewerMessageId(-2100000001, -2100000002));
        assertTrue(MediaFileSizeConfig.isNewerMessageId(-2100000001, 6725));
    }
}
