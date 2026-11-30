package com.magiii.televipnext.updater;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ReleaseNotesParserTest {

    @Test
    public void parsesConventionalCommitReleaseNotesCleanly() {
        String md = """
                ### Features
                - **media:** extend ShowMediaFileSize to audio & round videos (`a627d4d`)
                - Add What's New dialog before install (`1234567`)

                ### Bug Fixes
                - **ghost:** prevent dialog loop on startup (`deadbeef`)

                **Full Changelog**: https://github.com/doandat943/TeleVip-Next-LSPosed/compare/v1.3.2...v1.3.3
                """;

        ReleaseNotesParser.ParsedNotes notes = ReleaseNotesParser.parse(md);
        assertFalse(notes.isEmpty());
        assertEquals(2, notes.sections.size());

        ReleaseNotesParser.Section features = notes.sections.get(0);
        assertEquals("Features", features.title);
        assertEquals(2, features.entries.size());
        assertTrue(features.entries.get(0).bullet);
        assertEquals("media: extend ShowMediaFileSize to audio & round videos",
                features.entries.get(0).plainText());
        assertEquals("media:", features.entries.get(0).segments.get(0).text);
        assertTrue(features.entries.get(0).segments.get(0).bold);
        assertEquals("Add What's New dialog before install",
                features.entries.get(1).plainText());

        ReleaseNotesParser.Section fixes = notes.sections.get(1);
        assertEquals("Bug Fixes", fixes.title);
        assertEquals(1, fixes.entries.size());
        assertEquals("ghost: prevent dialog loop on startup",
                fixes.entries.get(0).plainText());
    }

    @Test
    public void handlesEmptyAndBlankInput() {
        assertTrue(ReleaseNotesParser.parse(null).isEmpty());
        assertTrue(ReleaseNotesParser.parse("").isEmpty());
        assertTrue(ReleaseNotesParser.parse("   \r\n  ").isEmpty());
        assertTrue(ReleaseNotesParser.parse(
                "**Full Changelog**: https://github.com/org/repo/compare/v1...v2").isEmpty());
    }

    @Test
    public void handlesBoldHeadersLinksCodeAndUnmatchedMarkdown() {
        String md = """
                **What's New:**
                * Added support for `UpdateBanner` changelog [PR #42](https://github.com/org/repo/pull/42)
                Keep issue (issue #15) intact without losing 2*3 text
                """;

        ReleaseNotesParser.ParsedNotes notes = ReleaseNotesParser.parse(md);
        assertEquals(1, notes.sections.size());
        ReleaseNotesParser.Section section = notes.sections.get(0);
        assertEquals("What's New", section.title);
        assertEquals(2, section.entries.size());

        ReleaseNotesParser.Entry bullet = section.entries.get(0);
        assertTrue(bullet.bullet);
        assertEquals("Added support for UpdateBanner changelog PR #42", bullet.plainText());
        List<ReleaseNotesParser.Segment> segs = bullet.segments;
        assertEquals("UpdateBanner", segs.get(1).text);
        assertTrue(segs.get(1).code);

        ReleaseNotesParser.Entry para = section.entries.get(1);
        assertFalse(para.bullet);
        assertEquals("Keep issue (issue #15) intact without losing 2*3 text", para.plainText());
    }

    @Test
    public void preservesOrphanHeadingIfReleaseOnlyContainsSummaryHeader() {
        ReleaseNotesParser.ParsedNotes notes = ReleaseNotesParser.parse("### Hotfix for Telegram 13.4");
        assertFalse(notes.isEmpty());
        assertEquals(1, notes.sections.size());
        assertEquals("Hotfix for Telegram 13.4", notes.sections.get(0).entries.get(0).plainText());
    }
}
