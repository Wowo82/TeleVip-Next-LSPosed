package com.magiii.televipnext.features.other;

import org.junit.Test;

import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CopyAttributionFormatterTest {

    // 2026-11-30 11:42:00 UTC -> epoch 1796038920L
    private static final long SAMPLE_EPOCH = 1796038920L;
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private static CopyAttributionFormatter.SourceMeta sampleMeta() {
        return new CopyAttributionFormatter.SourceMeta(
                "\ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f",
                "https://t.me/linjiajia",
                true,
                "Kitty Network",
                "https://t.me/kittynetwork/1017577",
                1017577,
                SAMPLE_EPOCH,
                UTC);
    }

    private static CopyAttributionFormatter.Config cfg(
            boolean showSender, boolean showChat, boolean showMsgId,
            boolean showDate, boolean showTime, boolean clickableLinks,
            int prefixStyle, int textStyle, int position, int spacing) {
        return new CopyAttributionFormatter.Config(
                true,
                showSender, showChat, showMsgId, showDate, showTime, clickableLinks,
                prefixStyle, textStyle, position, spacing);
    }

    @Test
    public void formatSupportsAllContentSubsetsCleanly() {
        CopyAttributionFormatter.SourceMeta meta = sampleMeta();

        // 1. All fields enabled (full format matching user request screenshot)
        CopyAttributionFormatter.FormattedHeader full = CopyAttributionFormatter.format(
                cfg(true, true, true, true, true, true,
                        CopyAttributionFormatter.PREFIX_FORWARDED,
                        CopyAttributionFormatter.STYLE_ITALIC,
                        CopyAttributionFormatter.POS_TOP,
                        CopyAttributionFormatter.SPACING_BLANK_LINE),
                meta);
        assertNotNull(full);
        assertEquals(
                "Forwarded from \ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f in Kitty Network (#1017577) [2026-11-30 11:42]",
                full.headerText);

        // 2. Date only, no Time
        CopyAttributionFormatter.FormattedHeader dateOnly = CopyAttributionFormatter.format(
                cfg(true, true, true, true, false, true, 0, 0, 0, 0), meta);
        assertNotNull(dateOnly);
        assertEquals(
                "Forwarded from \ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f in Kitty Network (#1017577) [2026-11-30]",
                dateOnly.headerText);

        // 3. Time only, no Date
        CopyAttributionFormatter.FormattedHeader timeOnly = CopyAttributionFormatter.format(
                cfg(true, true, true, false, true, true, 0, 0, 0, 0), meta);
        assertNotNull(timeOnly);
        assertEquals(
                "Forwarded from \ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f in Kitty Network (#1017577) [11:42]",
                timeOnly.headerText);

        // 4. Chat + ID only (sender hidden)
        CopyAttributionFormatter.FormattedHeader chatAndId = CopyAttributionFormatter.format(
                cfg(false, true, true, false, false, true, 0, 0, 0, 0), meta);
        assertNotNull(chatAndId);
        assertEquals("Forwarded from Kitty Network (#1017577)", chatAndId.headerText);

        // 5. Sender + ID only (chat hidden)
        CopyAttributionFormatter.FormattedHeader senderAndId = CopyAttributionFormatter.format(
                cfg(true, false, true, false, false, true, 0, 0, 0, 0), meta);
        assertNotNull(senderAndId);
        assertEquals("Forwarded from \ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f (#1017577)", senderAndId.headerText);

        // 6. ID only
        CopyAttributionFormatter.FormattedHeader idOnly = CopyAttributionFormatter.format(
                cfg(false, false, true, false, false, true, 0, 0, 0, 0), meta);
        assertNotNull(idOnly);
        assertEquals("Forwarded from #1017577", idOnly.headerText);

        // 7. Timestamp only (must NOT produce dangling "Forwarded from ")
        CopyAttributionFormatter.FormattedHeader tsOnly = CopyAttributionFormatter.format(
                cfg(false, false, false, true, true, true, 0, 0, 0, 0), meta);
        assertNotNull(tsOnly);
        assertEquals("[2026-11-30 11:42]", tsOnly.headerText);

        // 8. Arrow prefix on timestamp-only IS kept
        CopyAttributionFormatter.FormattedHeader arrowTs = CopyAttributionFormatter.format(
                cfg(false, false, false, false, true, true,
                        CopyAttributionFormatter.PREFIX_ARROW, 0, 0, 0), meta);
        assertNotNull(arrowTs);
        assertEquals("\u21aa [11:42]", arrowTs.headerText);

        // 9. All content flags off -> null
        assertNull(CopyAttributionFormatter.format(
                cfg(false, false, false, false, false, true, 0, 0, 0, 0), meta));
    }

    @Test
    public void entitySpansTrackEmojiUtf16OffsetsStylesAndLinkToggle() {
        CopyAttributionFormatter.SourceMeta meta = sampleMeta();

        CopyAttributionFormatter.FormattedHeader quoteHeader = CopyAttributionFormatter.format(
                cfg(true, true, true, false, false, true,
                        CopyAttributionFormatter.PREFIX_FROM,
                        CopyAttributionFormatter.STYLE_QUOTE,
                        CopyAttributionFormatter.POS_TOP,
                        CopyAttributionFormatter.SPACING_NEWLINE),
                meta);
        assertNotNull(quoteHeader);
        assertEquals(
                "From \ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f in Kitty Network (#1017577)",
                quoteHeader.headerText);
        assertEquals(3, quoteHeader.entities.size());
        assertEquals(CopyAttributionFormatter.EntityKind.BLOCKQUOTE, quoteHeader.entities.get(0).kind);
        assertEquals(0, quoteHeader.entities.get(0).offset);
        assertEquals(quoteHeader.headerText.length(), quoteHeader.entities.get(0).length);

        CopyAttributionFormatter.EntitySpec senderLink = quoteHeader.entities.get(1);
        assertEquals(CopyAttributionFormatter.EntityKind.TEXT_URL, senderLink.kind);
        assertEquals("https://t.me/linjiajia", senderLink.url);
        assertEquals(
                "\ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f",
                quoteHeader.headerText.substring(senderLink.offset, senderLink.offset + senderLink.length));

        CopyAttributionFormatter.EntitySpec chatLink = quoteHeader.entities.get(2);
        assertEquals(CopyAttributionFormatter.EntityKind.TEXT_URL, chatLink.kind);
        assertEquals("https://t.me/kittynetwork/1017577", chatLink.url);
        assertEquals(
                "Kitty Network (#1017577)",
                quoteHeader.headerText.substring(chatLink.offset, chatLink.offset + chatLink.length));

        // Plain style + links disabled -> zero entities and clean plainFallback
        CopyAttributionFormatter.FormattedHeader plainNoLinks = CopyAttributionFormatter.format(
                cfg(true, true, true, false, false, false,
                        CopyAttributionFormatter.PREFIX_NONE,
                        CopyAttributionFormatter.STYLE_PLAIN,
                        CopyAttributionFormatter.POS_TOP,
                        CopyAttributionFormatter.SPACING_BLANK_LINE),
                meta);
        assertNotNull(plainNoLinks);
        assertTrue(plainNoLinks.entities.isEmpty());
        assertEquals(plainNoLinks.headerText, plainNoLinks.plainFallback);
    }

    @Test
    public void composeHandlesTopBottomSpacingAndSafeCaptionTruncation() {
        CopyAttributionFormatter.SourceMeta meta = sampleMeta();
        CopyAttributionFormatter.Config bottomCompact = cfg(
                true, true, true, true, true, true,
                CopyAttributionFormatter.PREFIX_ARROW,
                CopyAttributionFormatter.STYLE_BOLD,
                CopyAttributionFormatter.POS_BOTTOM,
                CopyAttributionFormatter.SPACING_NEWLINE);
        CopyAttributionFormatter.FormattedHeader header = CopyAttributionFormatter.format(bottomCompact, meta);
        assertNotNull(header);

        CopyAttributionFormatter.ComposedText bottom = CopyAttributionFormatter.compose(
                header, bottomCompact, "Hello world", CopyAttributionFormatter.MAX_CAPTION_LENGTH, true);
        assertEquals("Hello world\n" + header.headerText, bottom.text);
        assertEquals(0, bottom.bodyShift);
        assertEquals("Hello world".length(), bottom.bodyLimit);
        assertEquals("Hello world\n".length(), bottom.headerShift);

        // Long caption exceeding MAX_CAPTION_LENGTH (1024) with trailing surrogate pair right on boundary
        StringBuilder longBody = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            longBody.append("\ud83d\ude00"); // 2 UTF-16 code units each -> 1200 total
        }
        CopyAttributionFormatter.ComposedText capped = CopyAttributionFormatter.compose(
                header, bottomCompact, longBody.toString(), CopyAttributionFormatter.MAX_CAPTION_LENGTH, true);
        assertTrue(capped.text.length() <= CopyAttributionFormatter.MAX_CAPTION_LENGTH);
        assertTrue(capped.text.endsWith(header.headerText));
        // Ensure no dangling high surrogate before ellipsis/separator
        for (int i = 0; i < capped.bodyLimit; i++) {
            char ch = capped.text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                assertTrue(i + 1 < capped.bodyLimit && Character.isLowSurrogate(capped.text.charAt(i + 1)));
                i++;
            }
        }
    }

    @Test
    public void localizedPrefixesFormatCleanlyAndShiftEntityOffsets() {
        CopyAttributionFormatter.SourceMeta meta = sampleMeta();

        // Chinese localized "Forwarded from"
        CopyAttributionFormatter.Config zhForwarded = new CopyAttributionFormatter.Config(
                true, true, true, true, false, false, true,
                CopyAttributionFormatter.PREFIX_FORWARDED,
                CopyAttributionFormatter.STYLE_ITALIC,
                CopyAttributionFormatter.POS_TOP,
                CopyAttributionFormatter.SPACING_BLANK_LINE,
                "\u8f6c\u53d1\u81ea",
                "\u6765\u81ea");
        CopyAttributionFormatter.FormattedHeader zhFwdHeader = CopyAttributionFormatter.format(zhForwarded, meta);
        assertNotNull(zhFwdHeader);
        assertEquals(
                "\u8f6c\u53d1\u81ea \ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f in Kitty Network (#1017577)",
                zhFwdHeader.headerText);
        CopyAttributionFormatter.EntitySpec senderLink = zhFwdHeader.entities.get(1);
        assertEquals(
                "\ud83c\udf3f\u6797\u4f73\u5609\ud83c\uddfb\ud83c\udf3f",
                zhFwdHeader.headerText.substring(senderLink.offset, senderLink.offset + senderLink.length));
        CopyAttributionFormatter.EntitySpec chatLink = zhFwdHeader.entities.get(2);
        assertEquals(
                "Kitty Network (#1017577)",
                zhFwdHeader.headerText.substring(chatLink.offset, chatLink.offset + chatLink.length));

        // Vietnamese localized "From"
        CopyAttributionFormatter.Config viFrom = new CopyAttributionFormatter.Config(
                true, false, true, false, false, false, true,
                CopyAttributionFormatter.PREFIX_FROM,
                CopyAttributionFormatter.STYLE_PLAIN,
                CopyAttributionFormatter.POS_TOP,
                CopyAttributionFormatter.SPACING_BLANK_LINE,
                "Chuy\u1ec3n ti\u1ebfp t\u1eeb",
                "T\u1eeb");
        CopyAttributionFormatter.FormattedHeader viFromHeader = CopyAttributionFormatter.format(viFrom, meta);
        assertNotNull(viFromHeader);
        assertEquals("T\u1eeb Kitty Network", viFromHeader.headerText);

        // Timestamp-only must not emit dangling localized prefix
        CopyAttributionFormatter.Config tsOnly = new CopyAttributionFormatter.Config(
                true, false, false, false, true, false, true,
                CopyAttributionFormatter.PREFIX_FORWARDED,
                CopyAttributionFormatter.STYLE_PLAIN,
                CopyAttributionFormatter.POS_TOP,
                CopyAttributionFormatter.SPACING_BLANK_LINE,
                "\u8f6c\u53d1\u81ea",
                "\u6765\u81ea");
        CopyAttributionFormatter.FormattedHeader tsHeader = CopyAttributionFormatter.format(tsOnly, meta);
        assertNotNull(tsHeader);
        assertEquals("[2026-11-30]", tsHeader.headerText);

        // Blank/null localized prefix falls back to English defaults cleanly
        CopyAttributionFormatter.Config blankFallback = new CopyAttributionFormatter.Config(
                true, false, true, false, false, false, false,
                CopyAttributionFormatter.PREFIX_FROM,
                CopyAttributionFormatter.STYLE_PLAIN,
                CopyAttributionFormatter.POS_TOP,
                CopyAttributionFormatter.SPACING_BLANK_LINE,
                null,
                "   ");
        assertEquals("Forwarded from", blankFallback.forwardedPrefix);
        assertEquals("From", blankFallback.fromPrefix);
        assertEquals("From Kitty Network", CopyAttributionFormatter.format(blankFallback, meta).headerText);

        // Uninitialized Translator must fall back safely to human-readable defaults, never key names
        assertEquals("Forwarded from", CopyAttributionConfig.getForwardedPrefixLabel());
        assertEquals("From", CopyAttributionConfig.getFromPrefixLabel());
    }

    @Test
    public void shouldShowForwardPickerMatchesEnabledAndSenderFlag() {
        assertFalse(CopyAttributionFormatter.shouldShowForwardPicker(false, false));
        assertFalse(CopyAttributionFormatter.shouldShowForwardPicker(false, true));
        assertTrue(CopyAttributionFormatter.shouldShowForwardPicker(true, false));
        assertFalse(CopyAttributionFormatter.shouldShowForwardPicker(true, true));
    }

    @Test
    public void hiddenAccountForwardedSenderOmitsMentionEntityWhilePreservingChatLink() {
        CopyAttributionFormatter.SourceMeta hiddenMeta = new CopyAttributionFormatter.SourceMeta(
                "Hidden Sender",
                null,
                false,
                "Private Group",
                "https://t.me/c/12345/99",
                99,
                SAMPLE_EPOCH,
                UTC);
        CopyAttributionFormatter.FormattedHeader header = CopyAttributionFormatter.format(
                cfg(true, true, true, true, true, true,
                        CopyAttributionFormatter.PREFIX_FORWARDED,
                        CopyAttributionFormatter.STYLE_ITALIC,
                        CopyAttributionFormatter.POS_TOP,
                        CopyAttributionFormatter.SPACING_BLANK_LINE),
                hiddenMeta);
        assertNotNull(header);
        assertEquals(
                "Forwarded from Hidden Sender in Private Group (#99) [2026-11-30 11:42]",
                header.headerText);
        assertEquals(2, header.entities.size());
        assertEquals(CopyAttributionFormatter.EntityKind.ITALIC, header.entities.get(0).kind);
        assertEquals(CopyAttributionFormatter.EntityKind.TEXT_URL, header.entities.get(1).kind);
        assertEquals("https://t.me/c/12345/99", header.entities.get(1).url);
        assertEquals(
                "Private Group (#99)",
                header.headerText.substring(
                        header.entities.get(1).offset,
                        header.entities.get(1).offset + header.entities.get(1).length));
    }
}
