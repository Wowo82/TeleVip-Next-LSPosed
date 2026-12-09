package com.magiii.televipnext.features.media;

import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShowMediaFileSizeOverlayTest {

    @SuppressWarnings("unused")
    private static class FakeR8ChatMessageCell {
        Object q2; // videoInfoLayout
        Object D3; // loadingProgressLayout
        Object A3; // infoLayout
        boolean K5; // autoPlayingMedia
    }

    @Test
    public void albumVideoDetectsMappedObfuscatedTopLeftOverlayFields() throws Exception {
        Field videoInfo = FakeR8ChatMessageCell.class.getDeclaredField("q2");
        Field loading = FakeR8ChatMessageCell.class.getDeclaredField("D3");
        Field info = FakeR8ChatMessageCell.class.getDeclaredField("A3");
        Field autoPlay = FakeR8ChatMessageCell.class.getDeclaredField("K5");
        videoInfo.setAccessible(true);
        loading.setAccessible(true);
        info.setAccessible(true);
        autoPlay.setAccessible(true);

        FakeR8ChatMessageCell cell = new FakeR8ChatMessageCell();
        assertFalse(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, true, videoInfo, loading, autoPlay, info));

        cell.q2 = new Object();
        assertTrue(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, true, videoInfo, loading, autoPlay, info));

        cell.q2 = null;
        cell.D3 = new Object();
        assertTrue(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, true, videoInfo, loading, autoPlay, info));

        cell.D3 = null;
        cell.K5 = true;
        assertFalse(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, true, videoInfo, loading, autoPlay, info));

        cell.A3 = new Object();
        assertTrue(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, true, videoInfo, loading, autoPlay, info));
    }

    @Test
    public void albumVideoFailsSafeWhenAllOverlayFieldsAreUnmapped() {
        FakeR8ChatMessageCell cell = new FakeR8ChatMessageCell();
        assertTrue(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, true, null, null, null, null));
        assertFalse(MediaFileSizeConfig.hasTopLeftVideoOverlay(null, true, null, null, null, null));
    }

    @Test
    public void singleVideoChecksInfoOrVideoInfoLayouts() throws Exception {
        Field videoInfo = FakeR8ChatMessageCell.class.getDeclaredField("q2");
        Field loading = FakeR8ChatMessageCell.class.getDeclaredField("D3");
        Field info = FakeR8ChatMessageCell.class.getDeclaredField("A3");
        Field autoPlay = FakeR8ChatMessageCell.class.getDeclaredField("K5");
        videoInfo.setAccessible(true);
        loading.setAccessible(true);
        info.setAccessible(true);
        autoPlay.setAccessible(true);

        FakeR8ChatMessageCell cell = new FakeR8ChatMessageCell();
        assertFalse(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, false, videoInfo, loading, autoPlay, info));

        cell.A3 = new Object();
        assertTrue(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, false, videoInfo, loading, autoPlay, info));

        cell.A3 = null;
        cell.q2 = new Object();
        assertTrue(MediaFileSizeConfig.hasTopLeftVideoOverlay(cell, false, videoInfo, loading, autoPlay, info));
    }
}
