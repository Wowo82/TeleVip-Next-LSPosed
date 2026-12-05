package com.magiii.televipnext.features.translator;

import com.magiii.televipnext.features.translator.TranslatorConfig.State;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TranslatorEngineTest {

    @Before
    public void setUp() {
        TranslatorEngine.clearCache();
        TranslatorConfig.resetForTests(new State());
    }

    @After
    public void tearDown() {
        TranslatorEngine.clearCache();
        TranslatorConfig.resetForTests(null);
    }

    @Test
    public void configNormalizeAndSummary() {
        State st = new State();
        st.provider = "  DEEPL  ";
        st.openaiBaseUrl = "   ";
        st.openaiModel = "";
        st.targetLangOverride = " vi ";
        st.normalize();

        assertEquals(TranslatorConfig.PROVIDER_DEEPL, st.provider);
        assertEquals(TranslatorConfig.DEFAULT_OPENAI_BASE_URL, st.openaiBaseUrl);
        assertEquals(TranslatorConfig.DEFAULT_OPENAI_MODEL, st.openaiModel);
        assertEquals("vi", st.targetLangOverride);
        assertEquals("Off", TranslatorConfig.formatSummaryLabel(st, "Off"));

        st.enabled = true;
        assertEquals("DeepL \u00B7 VI", TranslatorConfig.formatSummaryLabel(st, "Off"));

        st.provider = "unknown_provider";
        st.targetLangOverride = "";
        st.normalize();
        assertEquals(TranslatorConfig.PROVIDER_GOOGLE, st.provider);
        assertEquals("Google", TranslatorConfig.formatSummaryLabel(st, "Off"));
    }

    @Test
    public void languageNormalizationPerProvider() {
        assertEquals("zh-CN", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_GOOGLE, "zh"));
        assertEquals("zh-TW", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_GOOGLE, "zh-Hant"));
        assertEquals("no", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_GOOGLE, "nb"));

        assertEquals("zh-Hans", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_BING, "zh"));
        assertEquals("zh-Hant", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_BING, "zh-TW"));
        assertEquals("he", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_BING, "iw"));
        assertEquals("nb", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_BING, "no"));

        assertEquals("zh", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_YANDEX, "zh-CN"));
        assertEquals("pt", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_YANDEX, "pt-BR"));
        assertEquals("ru", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_YANDEX, "ru"));

        assertEquals("ZH-HANS", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_DEEPL, "zh"));
        assertEquals("ZH-HANT", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_DEEPL, "zh-TW"));
        assertEquals("PT-BR", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_DEEPL, "pt"));
        assertEquals("VI", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_DEEPL, "vi"));

        assertEquals("Vietnamese", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_OPENAI, "vi"));
        assertEquals("Simplified Chinese (zh-CN)", TranslatorEngine.normalizeLangCode(TranslatorConfig.PROVIDER_OPENAI, "zh"));
    }

    @Test
    public void skipTranslationForUrlsEmojiAndNumbers() {
        assertTrue(TranslatorEngine.shouldSkipTranslation(""));
        assertTrue(TranslatorEngine.shouldSkipTranslation("   "));
        assertTrue(TranslatorEngine.shouldSkipTranslation("123456"));
        assertTrue(TranslatorEngine.shouldSkipTranslation("😂🔥❤️"));
        assertTrue(TranslatorEngine.shouldSkipTranslation("https://t.me/televipnext"));

        assertFalse(TranslatorEngine.shouldSkipTranslation("Hello world"));
        assertFalse(TranslatorEngine.shouldSkipTranslation("Xin chào"));
        assertFalse(TranslatorEngine.shouldSkipTranslation("你好世界"));
        assertFalse(TranslatorEngine.shouldSkipTranslation("Привет"));
    }

    @Test
    public void fallbackChainRespectsAutoFallbackFlag() {
        State st = new State();
        st.provider = TranslatorConfig.PROVIDER_DEEPL;
        st.autoFallback = false;
        assertEquals(List.of("deepl"), TranslatorEngine.buildProviderChain(st));

        st.autoFallback = true;
        assertEquals(Arrays.asList("deepl", "google", "yandex", "bing"), TranslatorEngine.buildProviderChain(st));

        st.provider = TranslatorConfig.PROVIDER_GOOGLE;
        assertEquals(Arrays.asList("google", "yandex", "bing"), TranslatorEngine.buildProviderChain(st));
    }

    @Test
    public void parseGoogleResponses() throws Exception {
        String gtx = "[[[\"Xin chào \",\"Hello \",null,null,10],[\"thế giới!\",\"world!\",null,null,10]],null,\"en\"]";
        assertEquals("Xin chào thế giới!", TranslatorEngine.parseGoogleGtxResponse(gtx));

        String clients5Batch = "[[\"Xin chào\",\"en\"],[\"Chào buổi sáng\",\"en\"]]";
        assertEquals(
                Arrays.asList("Xin chào", "Chào buổi sáng"),
                TranslatorEngine.parseGoogleClients5BatchResponse(clients5Batch, 2));

        String clients5Single = "[\"Xin chào\"]";
        assertEquals(
                List.of("Xin chào"),
                TranslatorEngine.parseGoogleClients5BatchResponse(clients5Single, 1));
    }

    @Test
    public void parseBingYandexDeepLAndOpenAIResponses() throws Exception {
        String bing = "[{\"translations\":[{\"text\":\"Xin chào thế giới!\",\"to\":\"vi\"}],\"usedLLM\":true}]";
        assertEquals("Xin chào thế giới!", TranslatorEngine.parseBingResponse(bing));

        String yandex = "{\"code\":200,\"lang\":\"en-vi\",\"text\":[\"Xin chào\",\"Tạm biệt\"]}";
        assertEquals(Arrays.asList("Xin chào", "Tạm biệt"), TranslatorEngine.parseYandexResponse(yandex, 2));

        String deeplV2 = "{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"Bonjour\"},{\"text\":\"Salut\"}]}";
        assertEquals(Arrays.asList("Bonjour", "Salut"), TranslatorEngine.parseDeepLV2Response(deeplV2, 2));

        String deeplx = "{\"code\":200,\"data\":\"こんにちは\"}";
        assertEquals("こんにちは", TranslatorEngine.parseDeepLXResponse(deeplx));

        String openai = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"```json\\n[\\\"Một\\\", \\\"Hai\\\"]\\n```\"}}]}";
        String rawContent = TranslatorEngine.parseOpenAIChatResponse(openai);
        assertEquals(Arrays.asList("Một", "Hai"), TranslatorEngine.parseOpenAIBatchArray(rawContent, 2));
    }

    @Test
    public void skipOnlyBatchReturnsWithoutNetwork() throws Exception {
        State st = new State();
        st.provider = TranslatorConfig.PROVIDER_OPENAI;
        st.openaiApiKey = ""; // Would throw if it actually attempted network call
        st.autoFallback = false;

        TranslatorEngine.TranslationResponse res = TranslatorEngine.translateBatch(
                st, Arrays.asList("😂😂", "https://t.me/televipnext", "2026"), "vi");
        assertTrue(res.fromCache);
        assertEquals(Arrays.asList("😂😂", "https://t.me/televipnext", "2026"), res.texts);
    }
}
