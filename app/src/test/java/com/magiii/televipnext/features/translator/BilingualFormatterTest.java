package com.magiii.televipnext.features.translator;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class BilingualFormatterTest {

    @Test
    public void replaceModeReturnsTranslationOnly() {
        assertEquals("你好", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_REPLACE, "你好", "Hello"));
    }

    @Test
    public void bilingualModePutsTranslationFirstThenOriginal() {
        assertEquals("你好\n\nHello", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "你好", "Hello"));
    }

    @Test
    public void bilingualModeTrimsSurroundingWhitespace() {
        assertEquals("你好\n\nHello", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "  你好 \n", "  Hello\n\n"));
    }

    @Test
    public void identicalTextIsNotDuplicated() {
        assertEquals("OK", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "OK", "OK"));
        assertEquals("Hello", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, " Hello ", "Hello"));
    }

    @Test
    public void modelEchoingSourceWithTranslationIsKeptAsIs() {
        assertEquals("Hello 你好", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "Hello 你好", "Hello"));
    }

    @Test
    public void emptyTranslationFallsBackToSource() {
        assertEquals("Hello", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "", "Hello"));
        assertEquals("Hello", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, null, "Hello"));
    }

    @Test
    public void missingSourceKeepsTranslation() {
        assertEquals("你好", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "你好", null));
        assertEquals("你好", BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, "你好", "   "));
    }

    @Test
    public void overlongCombinedTextFallsBackToReplacement() {
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < 2000; i++) source.append('a');
        StringBuilder translated = new StringBuilder();
        for (int i = 0; i < 2000; i++) translated.append('b');

        String out = BilingualFormatter.combine(
                TranslatorConfig.DISPLAY_BILINGUAL, translated.toString(), source.toString());
        assertEquals(translated.toString(), out);
    }

    @Test
    public void unknownModeNormalizesToReplace() {
        assertEquals("你好", BilingualFormatter.combine(7, "你好", "Hello"));
    }

    @Test
    public void batchCombinesElementWiseAndKeepsSize() {
        List<String> translated = Arrays.asList("你好", "世界");
        List<String> sources = Arrays.asList("Hello", "World");
        assertEquals(Arrays.asList("你好\n\nHello", "世界\n\nWorld"),
                BilingualFormatter.combineBatch(TranslatorConfig.DISPLAY_BILINGUAL, translated, sources));

        assertEquals(translated,
                BilingualFormatter.combineBatch(TranslatorConfig.DISPLAY_REPLACE, translated, sources));
        assertNull(BilingualFormatter.combineBatch(TranslatorConfig.DISPLAY_BILINGUAL, null, sources));
    }

    @Test
    public void batchToleratesShorterSourceList() {
        List<String> translated = Arrays.asList("你好", "世界");
        List<String> sources = Arrays.asList("Hello");
        assertEquals(Arrays.asList("你好\n\nHello", "世界"),
                BilingualFormatter.combineBatch(TranslatorConfig.DISPLAY_BILINGUAL, translated, sources));
    }
}
