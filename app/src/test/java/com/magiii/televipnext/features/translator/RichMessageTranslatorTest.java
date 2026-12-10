package com.magiii.televipnext.features.translator;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class RichMessageTranslatorTest {

    // Mirrors org.telegram.tgnet.tl.TL_iv$* hierarchy (including shadowed fields and parentRichText cycles)
    public static class FakeTLiv {
        public static class RichMessage {
            public int flags;
            public boolean rtl;
            public boolean part;
            public ArrayList<Object> blocks = new ArrayList<>();
            public ArrayList<Object> photos = new ArrayList<>();
            public ArrayList<Object> documents = new ArrayList<>();
        }

        public static class TL_inputRichMessage {
            public int flags;
            public boolean rtl;
            public boolean noautolink;
            public ArrayList<Object> blocks = new ArrayList<>();
            public ArrayList<Object> photos = new ArrayList<>();
            public ArrayList<Object> documents = new ArrayList<>();
            public ArrayList<Object> users = new ArrayList<>();
        }

        public static class PageBlock {
            public RichText text;
            public PageCaption caption;
            public int cachedWidth;
            public int cachedHeight;
        }

        public static class PageCaption {
            public RichText text;
            public RichText credit;
        }

        public static class pageBlockParagraph extends PageBlock {}

        public static class pageBlockBlockquote extends PageBlock {
            // Shadows PageBlock.caption with RichText, matching Telegram's real TL_iv$pageBlockBlockquote
            public RichText caption;
            public boolean collapsed;
        }

        public static class pageBlockPreformatted extends PageBlock {
            public String language;
        }

        public static class pageBlockList extends PageBlock {
            public ArrayList<Object> items = new ArrayList<>();
            public boolean ordered;
        }

        public static class TL_pageListItemText {
            public RichText text;
        }

        public static class RichText {
            public RichText text;
            public ArrayList<RichText> texts = new ArrayList<>();
            public RichText parentRichText;
            public String url;
            public String email;
            public long webpage_id;
        }

        public static class textPlain extends RichText {
            // Shadows RichText.text with String, matching Telegram's real TL_iv$textPlain
            public String text;

            public textPlain() {}

            public textPlain(String text) {
                this.text = text;
            }
        }

        public static class textConcat extends RichText {}
        public static class textBold extends RichText {}
        public static class textUrl extends RichText {}
        public static class textFixed extends RichText {}
        public static class textMention extends RichText {}
        public static class textCustomEmoji extends RichText {
            public String alt;
            public long document_id;
        }

        public static class SyntheticBlockWithoutDefaultCtor extends PageBlock {
            public final int tag;

            public SyntheticBlockWithoutDefaultCtor(int tag) {
                this.tag = tag;
            }
        }
    }

    public static class FakeTranslatedRichMessage {
        public ArrayList<FakeTLiv.RichMessage> result;
    }

    @Test
    public void clonesAndTranslatesRichMessagePreservingFormattingAndOriginalImmutability() {
        FakeTLiv.RichMessage src = new FakeTLiv.RichMessage();
        src.flags = 3;
        src.rtl = true;
        src.part = true;
        Object photoMarker = new Object();
        Object docMarker = new Object();
        src.photos.add(photoMarker);
        src.documents.add(docMarker);

        // Paragraph with mixed inline spans + parentRichText back-references + whitespace boundaries
        FakeTLiv.textConcat concat = new FakeTLiv.textConcat();
        FakeTLiv.textPlain p1 = new FakeTLiv.textPlain("Hello ");
        p1.parentRichText = concat;

        FakeTLiv.textBold bold = new FakeTLiv.textBold();
        bold.parentRichText = concat;
        FakeTLiv.textPlain p2 = new FakeTLiv.textPlain("world");
        p2.parentRichText = bold;
        bold.text = p2;

        FakeTLiv.textUrl link = new FakeTLiv.textUrl();
        link.url = "https://example.com";
        link.parentRichText = concat;
        FakeTLiv.textPlain p3 = new FakeTLiv.textPlain(" click here ");
        p3.parentRichText = link;
        link.text = p3;

        // Non-translatable inline spans must stay untouched
        FakeTLiv.textFixed code = new FakeTLiv.textFixed();
        code.parentRichText = concat;
        code.text = new FakeTLiv.textPlain("sudo rm -rf");

        FakeTLiv.textMention mention = new FakeTLiv.textMention();
        mention.parentRichText = concat;
        mention.text = new FakeTLiv.textPlain("@televipnext");

        FakeTLiv.textCustomEmoji emoji = new FakeTLiv.textCustomEmoji();
        emoji.alt = "🔥";
        emoji.document_id = 42L;
        emoji.text = new FakeTLiv.textPlain("fire");

        concat.texts.addAll(Arrays.asList(p1, bold, link, code, mention, emoji));

        FakeTLiv.pageBlockParagraph para = new FakeTLiv.pageBlockParagraph();
        para.text = concat;
        para.cachedWidth = 480;
        para.cachedHeight = 120;
        src.blocks.add(para);

        // Blockquote with shadowed RichText caption
        FakeTLiv.pageBlockBlockquote quote = new FakeTLiv.pageBlockBlockquote();
        quote.text = new FakeTLiv.textPlain("Quoted body");
        quote.caption = new FakeTLiv.textPlain("Quote author note");
        quote.collapsed = true;
        src.blocks.add(quote);

        // Preformatted code block must NOT be translated
        FakeTLiv.pageBlockPreformatted pre = new FakeTLiv.pageBlockPreformatted();
        pre.language = "java";
        pre.text = new FakeTLiv.textPlain("public class Main {}");
        src.blocks.add(pre);

        // List block
        FakeTLiv.pageBlockList listBlock = new FakeTLiv.pageBlockList();
        FakeTLiv.TL_pageListItemText item = new FakeTLiv.TL_pageListItemText();
        item.text = new FakeTLiv.textPlain("First bullet");
        listBlock.items.add(item);
        src.blocks.add(listBlock);

        RichMessageTranslator.PreparedBatch batch = RichMessageTranslator.prepare(
                Collections.singletonList(src), FakeTLiv.RichMessage.class);
        assertNotNull(batch);
        assertTrue(batch.hasTranslatableTexts());
        assertEquals(
                Arrays.asList("Hello", "world", "click here", "Quoted body", "Quote author note", "First bullet"),
                batch.coreTexts);

        batch.applyTranslations(
                Arrays.asList("Xin chào", "thế giới", "bấm vào đây", "Nội dung trích dẫn", "Ghi chú tác giả", "Mục đầu tiên"),
                TranslatorConfig.DISPLAY_REPLACE);

        Object rawResp = batch.buildResponse(FakeTranslatedRichMessage.class);
        assertNotNull(rawResp);
        assertTrue(rawResp instanceof FakeTranslatedRichMessage);
        FakeTranslatedRichMessage resp = (FakeTranslatedRichMessage) rawResp;
        assertEquals(1, resp.result.size());

        FakeTLiv.RichMessage out = resp.result.get(0);
        assertNotSame(src, out);
        assertEquals(3, out.flags);
        assertTrue(out.rtl);
        assertTrue(out.part);
        assertEquals(Collections.singletonList(photoMarker), out.photos);
        assertEquals(Collections.singletonList(docMarker), out.documents);
        assertNotSame(src.photos, out.photos);

        // Verify translated paragraph + whitespace preservation + cycle integrity + layout cache reset
        FakeTLiv.pageBlockParagraph outPara = (FakeTLiv.pageBlockParagraph) out.blocks.get(0);
        assertNotSame(para, outPara);
        assertEquals(0, outPara.cachedWidth);
        assertEquals(0, outPara.cachedHeight);
        FakeTLiv.textConcat outConcat = (FakeTLiv.textConcat) outPara.text;
        assertNotSame(concat, outConcat);

        FakeTLiv.textPlain outP1 = (FakeTLiv.textPlain) outConcat.texts.get(0);
        assertEquals("Xin chào ", outP1.text);
        assertSame(outConcat, outP1.parentRichText);

        FakeTLiv.textBold outBold = (FakeTLiv.textBold) outConcat.texts.get(1);
        FakeTLiv.textPlain outP2 = (FakeTLiv.textPlain) outBold.text;
        assertEquals("thế giới", outP2.text);
        assertSame(outBold, outP2.parentRichText);
        assertSame(outConcat, outBold.parentRichText);

        FakeTLiv.textUrl outLink = (FakeTLiv.textUrl) outConcat.texts.get(2);
        assertEquals("https://example.com", outLink.url);
        assertEquals(" bấm vào đây ", ((FakeTLiv.textPlain) outLink.text).text);

        // Non-translatable inline elements remain untouched
        assertEquals("sudo rm -rf", ((FakeTLiv.textPlain) ((FakeTLiv.textFixed) outConcat.texts.get(3)).text).text);
        assertEquals("@televipnext", ((FakeTLiv.textPlain) ((FakeTLiv.textMention) outConcat.texts.get(4)).text).text);
        FakeTLiv.textCustomEmoji outEmoji = (FakeTLiv.textCustomEmoji) outConcat.texts.get(5);
        assertEquals("fire", ((FakeTLiv.textPlain) outEmoji.text).text);
        assertEquals(42L, outEmoji.document_id);

        // Shadowed blockquote caption translated cleanly
        FakeTLiv.pageBlockBlockquote outQuote = (FakeTLiv.pageBlockBlockquote) out.blocks.get(1);
        assertEquals("Nội dung trích dẫn", ((FakeTLiv.textPlain) outQuote.text).text);
        assertEquals("Ghi chú tác giả", ((FakeTLiv.textPlain) outQuote.caption).text);
        assertTrue(outQuote.collapsed);

        // Code block untouched
        FakeTLiv.pageBlockPreformatted outPre = (FakeTLiv.pageBlockPreformatted) out.blocks.get(2);
        assertEquals("public class Main {}", ((FakeTLiv.textPlain) outPre.text).text);
        assertEquals("java", outPre.language);

        // List item translated
        FakeTLiv.pageBlockList outList = (FakeTLiv.pageBlockList) out.blocks.get(3);
        FakeTLiv.TL_pageListItemText outItem = (FakeTLiv.TL_pageListItemText) outList.items.get(0);
        assertEquals("Mục đầu tiên", ((FakeTLiv.textPlain) outItem.text).text);

        // Original objects must be completely untouched (so "Show Original" still works!)
        assertEquals("Hello ", p1.text);
        assertEquals("world", p2.text);
        assertEquals(" click here ", p3.text);
        assertEquals("Quoted body", ((FakeTLiv.textPlain) quote.text).text);
        assertEquals("Quote author note", ((FakeTLiv.textPlain) quote.caption).text);
        assertEquals("First bullet", ((FakeTLiv.textPlain) item.text).text);
        assertEquals(480, para.cachedWidth);
        assertEquals(120, para.cachedHeight);
    }

    @Test
    public void convertsInputRichMessageToRichMessageWithCleanFlags() {
        FakeTLiv.TL_inputRichMessage input = new FakeTLiv.TL_inputRichMessage();
        input.flags = 4 | 1; // noautolink + rtl
        input.rtl = true;
        input.noautolink = true;
        FakeTLiv.pageBlockParagraph para = new FakeTLiv.pageBlockParagraph();
        para.text = new FakeTLiv.textPlain("Good morning");
        input.blocks.add(para);

        RichMessageTranslator.PreparedBatch batch = RichMessageTranslator.prepare(
                Collections.singletonList(input), FakeTLiv.RichMessage.class);
        assertNotNull(batch);
        assertEquals(Collections.singletonList("Good morning"), batch.coreTexts);

        batch.applyTranslations(Collections.singletonList("Chào buổi sáng"), TranslatorConfig.DISPLAY_REPLACE);
        FakeTranslatedRichMessage resp =
                (FakeTranslatedRichMessage) batch.buildResponse(FakeTranslatedRichMessage.class);
        assertNotNull(resp);
        assertEquals(1, resp.result.size());

        FakeTLiv.RichMessage out = resp.result.get(0);
        assertTrue(out.rtl);
        assertFalse(out.part);
        assertEquals(1, out.flags); // only rtl bit, not inputRichMessage's noautolink bit
        assertEquals("Chào buổi sáng", ((FakeTLiv.textPlain) ((FakeTLiv.pageBlockParagraph) out.blocks.get(0)).text).text);
        assertEquals("Good morning", ((FakeTLiv.textPlain) para.text).text);
    }

    @Test
    public void bilingualModeKeepsOriginalBelowTranslationAndLeavesSourceUntouched() {
        FakeTLiv.RichMessage src = new FakeTLiv.RichMessage();
        FakeTLiv.pageBlockParagraph para = new FakeTLiv.pageBlockParagraph();
        para.text = new FakeTLiv.textPlain("Good morning");
        src.blocks.add(para);

        RichMessageTranslator.PreparedBatch batch = RichMessageTranslator.prepare(
                Collections.singletonList(src), FakeTLiv.RichMessage.class);
        assertNotNull(batch);
        assertEquals(Collections.singletonList("Good morning"), batch.coreTexts);

        batch.applyTranslations(Collections.singletonList("Chào buổi sáng"),
                TranslatorConfig.DISPLAY_BILINGUAL);

        FakeTranslatedRichMessage resp =
                (FakeTranslatedRichMessage) batch.buildResponse(FakeTranslatedRichMessage.class);
        assertNotNull(resp);
        FakeTLiv.RichMessage out = resp.result.get(0);
        assertEquals("Chào buổi sáng\n\nGood morning",
                ((FakeTLiv.textPlain) ((FakeTLiv.pageBlockParagraph) out.blocks.get(0)).text).text);
        assertEquals("Good morning", ((FakeTLiv.textPlain) para.text).text);
    }

    @Test
    public void handlesZeroTranslatableTextAndSyntheticNodesWithoutMutation() {
        FakeTLiv.RichMessage src = new FakeTLiv.RichMessage();
        FakeTLiv.pageBlockPreformatted pre = new FakeTLiv.pageBlockPreformatted();
        pre.text = new FakeTLiv.textPlain("int x = 1;");
        src.blocks.add(pre);

        FakeTLiv.SyntheticBlockWithoutDefaultCtor synth = new FakeTLiv.SyntheticBlockWithoutDefaultCtor(7);
        synth.text = new FakeTLiv.textPlain("Should stay untouched");
        src.blocks.add(synth);

        RichMessageTranslator.PreparedBatch batch = RichMessageTranslator.prepare(
                Collections.singletonList(src), FakeTLiv.RichMessage.class);
        assertNotNull(batch);
        assertFalse(batch.hasTranslatableTexts());

        FakeTranslatedRichMessage resp =
                (FakeTranslatedRichMessage) batch.buildResponse(FakeTranslatedRichMessage.class);
        assertNotNull(resp);
        assertEquals(1, resp.result.size());
        assertSame(synth, resp.result.get(0).blocks.get(1));
        assertEquals("Should stay untouched", ((FakeTLiv.textPlain) synth.text).text);
    }

    @Test
    public void rejectsNullOrNonRichSourceGracefully() {
        assertNull(RichMessageTranslator.prepare(null, FakeTLiv.RichMessage.class));
        assertNull(RichMessageTranslator.prepare(Collections.emptyList(), FakeTLiv.RichMessage.class));
        assertNull(RichMessageTranslator.prepare(Collections.singletonList("plain string"), FakeTLiv.RichMessage.class));
    }
}
