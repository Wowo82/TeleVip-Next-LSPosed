package com.magiii.televipnext.updater;

import com.magiii.televipnext.features.translator.TranslatorConfig;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ReleaseNotesTranslatorTest {

    @Before
    public void setUp() {
        ReleaseNotesTranslator.clearCache();
    }

    @Test
    public void resolveTargetLangPrefersEnabledOverrideThenUiLangThenEnglish() {
        TranslatorConfig.State enabledWithOverride = new TranslatorConfig.State();
        enabledWithOverride.enabled = true;
        enabledWithOverride.targetLangOverride = "vi";
        assertEquals("vi", ReleaseNotesTranslator.resolveTargetLang(enabledWithOverride, "en"));

        TranslatorConfig.State disabledWithOverride = new TranslatorConfig.State();
        disabledWithOverride.enabled = false;
        disabledWithOverride.targetLangOverride = "vi";
        assertEquals("ru", ReleaseNotesTranslator.resolveTargetLang(disabledWithOverride, "ru"));

        TranslatorConfig.State enabledAuto = new TranslatorConfig.State();
        enabledAuto.enabled = true;
        enabledAuto.targetLangOverride = "";
        assertEquals("ja", ReleaseNotesTranslator.resolveTargetLang(enabledAuto, "ja"));

        assertEquals("en", ReleaseNotesTranslator.resolveTargetLang(null, "auto"));
        assertEquals("en", ReleaseNotesTranslator.resolveTargetLang(null, null));
    }

    @Test
    public void shouldOfferTranslationHandlesEnglishNonEnglishAndEmptyNotes() {
        ReleaseNotesParser.ParsedNotes empty = ReleaseNotesParser.parse("");
        assertFalse(ReleaseNotesTranslator.shouldOfferTranslation(empty, "vi"));

        ReleaseNotesParser.ParsedNotes english = ReleaseNotesParser.parse(
                "### Features\n- Add changelog translation support\n- Fix copy-forward media upload");
        assertTrue(ReleaseNotesTranslator.shouldOfferTranslation(english, "vi"));
        assertTrue(ReleaseNotesTranslator.shouldOfferTranslation(english, "zh-CN"));
        assertFalse(ReleaseNotesTranslator.shouldOfferTranslation(english, "en"));
        assertFalse(ReleaseNotesTranslator.shouldOfferTranslation(english, "en-US"));

        ReleaseNotesParser.ParsedNotes englishWithContributor = ReleaseNotesParser.parse(
                "### Credits\n- Thanks to \u5c0f\u56e1\u56e1 for ideas and feedback on the new updater dialog");
        assertFalse(ReleaseNotesTranslator.shouldOfferTranslation(englishWithContributor, "en"));

        ReleaseNotesParser.ParsedNotes vietnamese = ReleaseNotesParser.parse(
                "### T\u00ednh n\u0103ng\n- Th\u00eam ch\u1ee9c n\u0103ng d\u1ecbch ghi ch\u00fa ph\u00e1t h\u00e0nh");
        assertTrue(ReleaseNotesTranslator.shouldOfferTranslation(vietnamese, "en"));
    }

    @Test
    public void buildEffectiveStateDefaultsToGoogleAndEnablesFallback() {
        TranslatorConfig.State disabled = new TranslatorConfig.State();
        disabled.enabled = false;
        disabled.provider = TranslatorConfig.PROVIDER_OPENAI;
        TranslatorConfig.State effDisabled = ReleaseNotesTranslator.buildEffectiveState(disabled);
        assertEquals(TranslatorConfig.PROVIDER_GOOGLE, effDisabled.provider);
        assertTrue(effDisabled.autoFallback);
        assertEquals("", effDisabled.targetLangOverride);

        TranslatorConfig.State configured = new TranslatorConfig.State();
        configured.enabled = true;
        configured.provider = TranslatorConfig.PROVIDER_OPENAI;
        configured.autoFallback = false;
        configured.targetLangOverride = "vi";
        configured.openaiApiKey = "sk-test";
        configured.openaiModel = "gpt-4o-mini";
        configured.openaiPrompt = "Reply as a pirate";
        TranslatorConfig.State effConfigured = ReleaseNotesTranslator.buildEffectiveState(configured);
        assertEquals(TranslatorConfig.PROVIDER_OPENAI, effConfigured.provider);
        assertEquals("sk-test", effConfigured.openaiApiKey);
        assertTrue(effConfigured.autoFallback);
        assertEquals("", effConfigured.targetLangOverride);
        assertEquals("", effConfigured.openaiPrompt);
    }

    @Test
    public void translatesStructureDeduplicatesAndPreservesBoldScopeAndCodeSpans() throws Exception {
        String md = """
                ### Features
                - **updater:** detect modified `TeleVip` builds and show `DEV` badge
                - **updater:** **All cached releases are verified automatically**

                ### Bug Fixes
                - Fix `FLAG_SECURE` bypass on `MessagesController`
                Note: restart Telegram after updating.
                """;
        ReleaseNotesParser.ParsedNotes parsed = ReleaseNotesParser.parse(md);

        List<String> capturedBatch = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        ReleaseNotesParser.ParsedNotes translated = ReleaseNotesTranslator.translate(
                parsed,
                "vi",
                (texts, lang) -> {
                    calls.incrementAndGet();
                    capturedBatch.addAll(texts);
                    List<String> out = new ArrayList<>(texts.size());
                    for (String t : texts) {
                        if ("Features".equals(t)) {
                            out.add("T\u00ednh n\u0103ng");
                        } else if ("Bug Fixes".equals(t)) {
                            out.add("S\u1eeda l\u1ed7i");
                        } else if ("updater".equals(t)) {
                            out.add("tr\u00ecnh c\u1eadp nh\u1eadt:");
                        } else if (t.contains("detect modified")) {
                            // Simulate MT changing placeholder casing & inserting spaces
                            out.add("ph\u00e1t hi\u1ec7n b\u1ea3n d\u1ef1ng xkv 0 x \u0111\u00e3 s\u1eeda v\u00e0 hi\u1ec3n th\u1ecb Xkv1x");
                        } else if (t.contains("All cached releases")) {
                            out.add("M\u1ecdi b\u1ea3n ph\u00e1t h\u00e0nh \u0111\u1ec1u \u0111\u01b0\u1ee3c x\u00e1c minh t\u1ef1 \u0111\u1ed9ng");
                        } else if (t.contains("bypass on")) {
                            out.add("Kh\u1eafc ph\u1ee5c b\u1ecf qua XKV0X tr\u00ean XKV1X");
                        } else {
                            out.add("L\u01b0u \u00fd: kh\u1edfi \u0111\u1ed9ng l\u1ea1i Telegram sau khi c\u1eadp nh\u1eadt.");
                        }
                    }
                    return out;
                });

        assertEquals(1, calls.get());
        // "updater" appears twice in markdown but must only be sent once in the batch
        long updaterOccurrences = capturedBatch.stream().filter("updater"::equals).count();
        assertEquals(1, updaterOccurrences);

        assertEquals(2, translated.sections.size());
        ReleaseNotesParser.Section feat = translated.sections.get(0);
        assertEquals("T\u00ednh n\u0103ng", feat.title);
        assertEquals(2, feat.entries.size());

        ReleaseNotesParser.Entry e0 = feat.entries.get(0);
        assertTrue(e0.bullet);
        assertEquals("tr\u00ecnh c\u1eadp nh\u1eadt:", e0.segments.get(0).text);
        assertTrue(e0.segments.get(0).bold);
        assertEquals(" ph\u00e1t hi\u1ec7n b\u1ea3n d\u1ef1ng ", e0.segments.get(1).text);
        assertFalse(e0.segments.get(1).bold);
        assertEquals("TeleVip", e0.segments.get(2).text);
        assertTrue(e0.segments.get(2).code);
        assertEquals(" \u0111\u00e3 s\u1eeda v\u00e0 hi\u1ec3n th\u1ecb ", e0.segments.get(3).text);
        assertEquals("DEV", e0.segments.get(4).text);
        assertTrue(e0.segments.get(4).code);

        ReleaseNotesParser.Entry e1 = feat.entries.get(1);
        assertTrue(e1.bullet);
        assertEquals(1, e1.segments.size());
        assertTrue(e1.segments.get(0).bold);
        assertEquals(
                "tr\u00ecnh c\u1eadp nh\u1eadt: M\u1ecdi b\u1ea3n ph\u00e1t h\u00e0nh \u0111\u1ec1u \u0111\u01b0\u1ee3c x\u00e1c minh t\u1ef1 \u0111\u1ed9ng",
                e1.plainText());

        ReleaseNotesParser.Section fixes = translated.sections.get(1);
        assertEquals("S\u1eeda l\u1ed7i", fixes.title);
        assertEquals(2, fixes.entries.size());
        ReleaseNotesParser.Entry fix0 = fixes.entries.get(0);
        assertTrue(fix0.bullet);
        assertEquals("Kh\u1eafc ph\u1ee5c b\u1ecf qua FLAG_SECURE tr\u00ean MessagesController", fix0.plainText());
        assertTrue(fix0.segments.get(1).code);
        assertEquals("FLAG_SECURE", fix0.segments.get(1).text);
        assertTrue(fix0.segments.get(3).code);
        assertEquals("MessagesController", fix0.segments.get(3).text);

        ReleaseNotesParser.Entry note = fixes.entries.get(1);
        assertFalse(note.bullet);
        assertEquals("L\u01b0u \u00fd: kh\u1edfi \u0111\u1ed9ng l\u1ea1i Telegram sau khi c\u1eadp nh\u1eadt.", note.plainText());
    }

    @Test
    public void restoresDroppedCodePlaceholderWithoutLosingIdentifier() throws Exception {
        ReleaseNotesParser.ParsedNotes parsed = ReleaseNotesParser.parse(
                "- Bypass `FLAG_SECURE` when saving media");
        ReleaseNotesParser.ParsedNotes translated = ReleaseNotesTranslator.translate(
                parsed,
                "vi",
                (texts, lang) -> List.of("B\u1ecf qua b\u1ea3o v\u1ec7 khi l\u01b0u ph\u01b0\u01a1ng ti\u1ec7n"));

        ReleaseNotesParser.Entry entry = translated.sections.get(0).entries.get(0);
        assertEquals("B\u1ecf qua b\u1ea3o v\u1ec7 khi l\u01b0u ph\u01b0\u01a1ng ti\u1ec7n FLAG_SECURE", entry.plainText());
        ReleaseNotesParser.Segment last = entry.segments.get(entry.segments.size() - 1);
        assertTrue(last.code);
        assertEquals("FLAG_SECURE", last.text);
    }

    @Test
    public void avoidsPlaceholderCollisionWhenSourceTextContainsDefaultPrefix() throws Exception {
        ReleaseNotesParser.ParsedNotes parsed = ReleaseNotesParser.parse(
                "- Keep token XKV0X and update `UpdateBanner`");
        List<String> sent = new ArrayList<>();
        ReleaseNotesParser.ParsedNotes translated = ReleaseNotesTranslator.translate(
                parsed,
                "vi",
                (texts, lang) -> {
                    sent.addAll(texts);
                    return List.of(texts.get(0).replace("Keep token", "Gi\u1eef m\u00e3"));
                });

        assertTrue("Expected alternate placeholder prefix QZX0X", sent.get(0).contains("QZX0X"));
        ReleaseNotesParser.Entry entry = translated.sections.get(0).entries.get(0);
        assertEquals("Gi\u1eef m\u00e3 XKV0X and update UpdateBanner", entry.plainText());
        ReleaseNotesParser.Segment last = entry.segments.get(entry.segments.size() - 1);
        assertTrue(last.code);
        assertEquals("UpdateBanner", last.text);
    }

    @Test
    public void skipsTranslatingCodeOnlyEntries() throws Exception {
        ReleaseNotesParser.ParsedNotes parsed = ReleaseNotesParser.parse("- `FLAG_SECURE`");
        AtomicInteger calls = new AtomicInteger();
        ReleaseNotesParser.ParsedNotes translated = ReleaseNotesTranslator.translate(
                parsed,
                "vi",
                (texts, lang) -> {
                    calls.incrementAndGet();
                    return texts;
                });

        assertEquals(0, calls.get());
        ReleaseNotesParser.Entry entry = translated.sections.get(0).entries.get(0);
        assertEquals(1, entry.segments.size());
        assertTrue(entry.segments.get(0).code);
        assertEquals("FLAG_SECURE", entry.segments.get(0).text);
    }
}
