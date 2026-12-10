package com.magiii.televipnext.features.translator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magiii.televipnext.features.translator.TranslatorConfig.State;
import com.magiii.televipnext.logging.Logger;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Pure-JVM multi-provider translation engine supporting:
 * <ol>
 *   <li>Google Translate (native batch via clients5 + gtx mirror fallback)</li>
 *   <li>Microsoft Bing Translator (cached web session + LLM-backed ttranslatev3)</li>
 *   <li>Yandex Translate (native multi-text Android endpoint)</li>
 *   <li>DeepL API (Free / Pro v2) &amp; custom DeepLX endpoints</li>
 *   <li>OpenAI-compatible LLM chat completions (GPT, Gemini, DeepSeek, OpenRouter, Ollama...)</li>
 * </ol>
 */
public final class TranslatorEngine {

    private static final int MAX_CACHE_ENTRIES = 1200;
    private static final long BING_SESSION_TTL_MS = 20L * 60L * 1000L;
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private static final Pattern BING_IG_RE = Pattern.compile("IG:\"([^\"]+)\"");
    private static final Pattern BING_IID_RE = Pattern.compile("data-iid=\"([^\"]+)\"");
    private static final Pattern BING_TOKEN_RE = Pattern.compile("params_AbusePreventionHelper\\s*=\\s*\\[(\\d+),\"([^\"]+)\"");
    private static final Pattern PURE_URL_RE = Pattern.compile("^https?://\\S+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE_FENCE_RE = Pattern.compile("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$");

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private static final Map<String, String> TRANSLATION_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });
    private static volatile int cacheConfigVersion = -1;

    /**
     * How long a provider is skipped after a transport-level failure (DNS failure, refused or
     * aborted connection, TLS handshake failure, timeout). Every fallback attempt costs a full
     * connect timeout, so retrying an unreachable endpoint on each message is worse than skipping
     * it for a while and retrying later.
     */
    private static final long PROVIDER_COOLDOWN_MS = 10L * 60L * 1000L;

    /** provider id -> SystemClock-free epoch millis until which the provider stays parked. */
    private static final Map<String, Long> PROVIDER_PARKED_UNTIL = new ConcurrentHashMap<>();

    private static final class BingSession {
        final String ig;
        final String iid;
        final String key;
        final String token;
        final String cookieHeader;
        final long fetchedAtMs;
        final AtomicInteger counter = new AtomicInteger(1);

        BingSession(String ig, String iid, String key, String token, String cookieHeader, long fetchedAtMs) {
            this.ig = ig;
            this.iid = iid;
            this.key = key;
            this.token = token;
            this.cookieHeader = cookieHeader;
            this.fetchedAtMs = fetchedAtMs;
        }

        boolean isExpired() {
            return (System.currentTimeMillis() - fetchedAtMs) >= BING_SESSION_TTL_MS;
        }
    }

    private static final Object BING_LOCK = new Object();
    private static volatile BingSession bingSession;

    public static final class TranslationResponse {
        public final List<String> texts;
        public final String usedProvider;
        public final long latencyMs;
        public final boolean fromCache;

        public TranslationResponse(List<String> texts, String usedProvider, long latencyMs, boolean fromCache) {
            this.texts = texts;
            this.usedProvider = usedProvider;
            this.latencyMs = latencyMs;
            this.fromCache = fromCache;
        }
    }

    private TranslatorEngine() {}

    public static void clearCache() {
        TRANSLATION_CACHE.clear();
    }

    /**
     * Formats a translation for display according to the configured display mode.
     * Used by the settings Live Test so the preview matches what a chat bubble will show.
     */
    public static String formatForDisplay(int displayMode, String translated, String source) {
        return BilingualFormatter.combine(displayMode, translated, source);
    }

    /**
     * Translates a single text string (used by the Settings Live Test sandbox).
     */
    public static TranslationResponse translateSingle(State state, String text, String requestedToLang) throws Exception {
        return translateBatch(state, Collections.singletonList(text != null ? text : ""), requestedToLang, false);
    }

    /**
     * Translates a batch of texts using the configured provider, with LRU caching and optional
     * automatic fallback to free backup providers if the primary provider fails.
     */
    public static TranslationResponse translateBatch(State state, List<String> texts, String requestedToLang) throws Exception {
        return translateBatch(state, texts, requestedToLang, true);
    }

    public static TranslationResponse translateBatch(
            State state,
            List<String> texts,
            String requestedToLang,
            boolean useCache) throws Exception {
        long startNs = System.nanoTime();
        if (texts == null || texts.isEmpty()) {
            return new TranslationResponse(Collections.emptyList(),
                    state != null ? TranslatorConfig.normalizeProvider(state.provider) : TranslatorConfig.PROVIDER_GOOGLE,
                    0L, true);
        }

        State st = state != null ? state.copy() : TranslatorConfig.getMutableCopy();
        st.normalize();

        int curVer = TranslatorConfig.getVersion();
        if (cacheConfigVersion != curVer) {
            TRANSLATION_CACHE.clear();
            // A new endpoint / key / provider may well be reachable again: retry immediately.
            PROVIDER_PARKED_UNTIL.clear();
            cacheConfigVersion = curVer;
        }

        String rawTarget = !st.targetLangOverride.isEmpty()
                ? st.targetLangOverride
                : (requestedToLang != null && !requestedToLang.trim().isEmpty() ? requestedToLang.trim() : "en");

        List<String> out = new ArrayList<>(Collections.nCopies(texts.size(), ""));
        List<Integer> missingIndices = new ArrayList<>();
        List<String> missingTexts = new ArrayList<>();

        for (int i = 0; i < texts.size(); i++) {
            String src = texts.get(i) != null ? texts.get(i) : "";
            if (shouldSkipTranslation(src)) {
                out.set(i, src);
                continue;
            }
            if (useCache) {
                String cKey = cacheKey(st.provider, rawTarget, src);
                String cached = TRANSLATION_CACHE.get(cKey);
                if (cached != null) {
                    out.set(i, cached);
                    continue;
                }
            }
            missingIndices.add(i);
            missingTexts.add(src);
        }

        if (missingTexts.isEmpty()) {
            long elapsed = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
            return new TranslationResponse(out, st.provider, elapsed, true);
        }

        List<String> providerChain = buildProviderChain(st);
        Exception lastErr = null;
        String usedProvider = st.provider;
        List<String> translated = null;
        List<String> echoed = null;
        String echoedProvider = null;

        if (providerChain.isEmpty()) {
            // Everything is parked after recent transport failures: fail immediately instead of
            // making the user wait through another round of connect timeouts.
            throw new IOException("All translation providers are temporarily unreachable");
        }

        for (String provider : providerChain) {
            try {
                translated = dispatchProvider(provider, st, missingTexts, rawTarget);
                if (translated != null && translated.size() == missingTexts.size()) {
                    if (echoesSource(translated, missingTexts)
                            && !alreadyInTarget(missingTexts, rawTarget)) {
                        // A model that answers a translation request with its input is useless
                        // here (small local models and relays do this constantly). Ask the next
                        // provider instead of quietly handing the same text back.
                        lastErr = new IOException("provider echoed the source");
                        Logger.w("Translator: " + provider
                                + " echoed the source, trying the next provider");
                        if (echoed == null) {
                            echoed = translated;
                            echoedProvider = provider;
                        }
                        translated = null;
                        continue;
                    }
                    usedProvider = provider;
                    break;
                }
                lastErr = new IOException("Empty translation response from " + provider);
            } catch (Exception e) {
                lastErr = e;
                if (isTransportFailure(e)) {
                    if (isLocalEndpoint(st, provider)) {
                        // A self-hosted endpoint (Ollama / LM Studio / LAN gateway) being down says
                        // nothing about the public providers, so only that one is parked.
                        parkProvider(provider);
                        Logger.w("Translator: local provider " + provider + " unreachable ("
                                + shortReason(e) + "), trying fallbacks");
                    } else {
                        // DNS / connect / TLS / timeout failures are not provider-specific: if the
                        // device cannot open a socket to a public endpoint it usually cannot reach
                        // the free fallbacks either, and each attempt burns a full connect timeout.
                        // Park the remaining chain and fail fast instead of stalling for tens of
                        // seconds on every translated message.
                        parkProviders(providerChain);
                        Logger.w("Translator: " + provider + " unreachable (" + shortReason(e)
                                + "), skipping remaining fallbacks for "
                                + (PROVIDER_COOLDOWN_MS / 60000L) + "m");
                        break;
                    }
                } else {
                    Logger.w("Translator: provider " + provider + " failed: " + shortReason(e));
                }
            }
        }

        if (translated == null && echoed != null) {
            // Every provider just repeated the input: hand the echo back so the caller can tell the
            // user why nothing changed instead of failing the whole request.
            translated = echoed;
            usedProvider = echoedProvider != null ? echoedProvider : usedProvider;
        }
        if (translated == null || translated.size() != missingTexts.size()) {
            throw (lastErr != null ? lastErr : new IOException("Translation failed"));
        }

        for (int i = 0; i < missingIndices.size(); i++) {
            int origIdx = missingIndices.get(i);
            String src = missingTexts.get(i);
            String res = translated.get(i) != null ? translated.get(i) : src;
            out.set(origIdx, res);
            // An echoed source is not a translation: caching it would lock in "nothing happens"
            // for this text until the config changes.
            if (useCache && !res.trim().equals(src.trim())) {
                TRANSLATION_CACHE.put(cacheKey(st.provider, rawTarget, src), res);
            }
        }

        long elapsed = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
        return new TranslationResponse(out, usedProvider, elapsed, false);
    }

    static List<String> buildProviderChain(State st) {
        Set<String> configured = new LinkedHashSet<>();
        configured.add(TranslatorConfig.normalizeProvider(st.provider));
        if (st.autoFallback) {
            configured.add(TranslatorConfig.PROVIDER_GOOGLE);
            configured.add(TranslatorConfig.PROVIDER_YANDEX);
            configured.add(TranslatorConfig.PROVIDER_BING);
        }
        List<String> chain = new ArrayList<>(configured.size());
        for (String provider : configured) {
            if (!isParked(provider)) {
                chain.add(provider);
            }
        }
        return chain;
    }

    /** A provider that recently failed at the transport layer is skipped until its cooldown ends. */
    private static boolean isParked(String provider) {
        Long until = PROVIDER_PARKED_UNTIL.get(provider);
        if (until == null) {
            return false;
        }
        if (until > System.currentTimeMillis()) {
            return true;
        }
        PROVIDER_PARKED_UNTIL.remove(provider);
        return false;
    }

    private static void parkProviders(List<String> chain) {
        long until = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
        for (String provider : chain) {
            PROVIDER_PARKED_UNTIL.put(provider, until);
        }
    }

    private static void parkProvider(String provider) {
        PROVIDER_PARKED_UNTIL.put(provider, System.currentTimeMillis() + PROVIDER_COOLDOWN_MS);
    }

    /** Self-hosted OpenAI-compatible endpoints behave differently from the public providers. */
    private static boolean isLocalEndpoint(State st, String provider) {
        if (!TranslatorConfig.PROVIDER_OPENAI.equals(provider)) {
            return false;
        }
        String base = st.openaiBaseUrl != null && !st.openaiBaseUrl.trim().isEmpty()
                ? st.openaiBaseUrl
                : TranslatorConfig.DEFAULT_OPENAI_BASE_URL;
        String lower = base.toLowerCase(Locale.US);
        return lower.contains("127.0.0.1")
                || lower.contains("localhost")
                || lower.contains("[::1]")
                || lower.contains("0.0.0.0")
                || lower.contains("192.168.")
                || lower.contains("10.0.")
                || lower.contains("172.16.");
    }

    /**
     * Distinguishes "this endpoint could not be reached" from "the endpoint answered with an error".
     * Only the former justifies skipping the rest of the fallback chain.
     */
    private static boolean isTransportFailure(Throwable error) {
        Throwable cur = error;
        for (int depth = 0; cur != null && depth < 8; depth++) {
            if (cur instanceof UnknownHostException
                    || cur instanceof ConnectException
                    || cur instanceof NoRouteToHostException
                    || cur instanceof SocketTimeoutException
                    || cur instanceof InterruptedIOException
                    || cur instanceof SSLException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String shortReason(Throwable error) {
        String msg = error.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            msg = error.getClass().getSimpleName();
        }
        msg = msg.trim();
        return msg.length() > 120 ? msg.substring(0, 120) + "…" : msg;
    }

    /**
     * Returns {@code true} for text that does not benefit from translation (blank, pure URL,
     * pure numbers/punctuation, or pure emoji without any letters/ideographs).
     */
    public static boolean shouldSkipTranslation(String text) {
        if (text == null) return true;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return true;
        if (PURE_URL_RE.matcher(trimmed).matches()) return true;
        for (int i = 0; i < trimmed.length(); ) {
            int cp = trimmed.codePointAt(i);
            if (Character.isLetter(cp)) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    /** True when every result is identical to its source: a translation that is not one. */
    private static boolean echoesSource(List<String> results, List<String> sources) {
        for (int i = 0; i < results.size() && i < sources.size(); i++) {
            String r = results.get(i);
            String s = sources.get(i);
            if (r == null || s == null) return false;
            if (!r.trim().equals(s.trim())) return false;
        }
        return !results.isEmpty();
    }

    /**
     * True when every source is already written in the requested script, i.e. an unchanged result
     * is the correct answer and retrying another provider would only add latency.
     */
    private static boolean alreadyInTarget(List<String> sources, String targetLang) {
        String lang = targetLang != null ? targetLang.toLowerCase(Locale.US) : "";
        if (lang.isEmpty()) return false;
        for (String src : sources) {
            if (src == null || src.trim().isEmpty()) continue;
            boolean han = false, kana = false, hangul = false, cyrillic = false;
            for (int i = 0; i < src.length(); ) {
                int cp = src.codePointAt(i);
                Character.UnicodeScript script = Character.UnicodeScript.of(cp);
                if (script == Character.UnicodeScript.HAN) {
                    han = true;
                } else if (script == Character.UnicodeScript.HIRAGANA
                        || script == Character.UnicodeScript.KATAKANA) {
                    kana = true;
                } else if (script == Character.UnicodeScript.HANGUL) {
                    hangul = true;
                } else if (script == Character.UnicodeScript.CYRILLIC) {
                    cyrillic = true;
                }
                i += Character.charCount(cp);
            }
            boolean matches = (lang.startsWith("zh") && han)
                    || (lang.startsWith("ja") && (kana || han))
                    || (lang.startsWith("ko") && hangul)
                    || ((lang.startsWith("ru") || lang.startsWith("uk")) && cyrillic);
            if (!matches) return false;
        }
        return true;
    }

    /**
     * Normalizes Telegram ISO language codes into the exact code expected by each provider.
     */
    public static String normalizeLangCode(String provider, String rawLang) {
        String p = TranslatorConfig.normalizeProvider(provider);
        String code = rawLang != null ? rawLang.trim().replace('_', '-') : "";
        if (code.isEmpty()) code = "en";
        String lower = code.toLowerCase(Locale.US);

        switch (p) {
            case TranslatorConfig.PROVIDER_GOOGLE: {
                if ("zh".equals(lower) || "zh-hans".equals(lower) || "zh-sg".equals(lower)) return "zh-CN";
                if ("zh-hant".equals(lower) || "zh-hk".equals(lower) || "zh-tw".equals(lower)) return "zh-TW";
                if ("nb".equals(lower)) return "no";
                if ("fil".equals(lower)) return "tl";
                return code;
            }
            case TranslatorConfig.PROVIDER_BING: {
                if ("zh".equals(lower) || "zh-cn".equals(lower) || "zh-hans".equals(lower) || "zh-sg".equals(lower)) return "zh-Hans";
                if ("zh-tw".equals(lower) || "zh-hant".equals(lower) || "zh-hk".equals(lower)) return "zh-Hant";
                if ("iw".equals(lower)) return "he";
                if ("no".equals(lower)) return "nb";
                if ("pt-br".equals(lower)) return "pt";
                return lower;
            }
            case TranslatorConfig.PROVIDER_YANDEX: {
                if (lower.startsWith("zh")) return "zh";
                if (lower.startsWith("pt")) return "pt";
                if ("iw".equals(lower)) return "he";
                if ("nb".equals(lower)) return "no";
                if ("fil".equals(lower)) return "tl";
                int dash = lower.indexOf('-');
                return dash > 0 ? lower.substring(0, dash) : lower;
            }
            case TranslatorConfig.PROVIDER_DEEPL: {
                if ("zh".equals(lower) || "zh-cn".equals(lower) || "zh-hans".equals(lower)) return "ZH-HANS";
                if ("zh-tw".equals(lower) || "zh-hant".equals(lower) || "zh-hk".equals(lower)) return "ZH-HANT";
                if ("pt".equals(lower) || "pt-br".equals(lower)) return "PT-BR";
                if ("pt-pt".equals(lower)) return "PT-PT";
                if ("en-us".equals(lower)) return "EN-US";
                if ("en-gb".equals(lower)) return "EN-GB";
                if ("iw".equals(lower)) return "HE";
                if ("no".equals(lower)) return "NB";
                int dash = lower.indexOf('-');
                return (dash > 0 ? lower.substring(0, dash) : lower).toUpperCase(Locale.US);
            }
            case TranslatorConfig.PROVIDER_OPENAI: {
                if ("zh".equals(lower) || "zh-cn".equals(lower) || "zh-hans".equals(lower)) return "Simplified Chinese (zh-CN)";
                if ("zh-tw".equals(lower) || "zh-hant".equals(lower)) return "Traditional Chinese (zh-TW)";
                if ("vi".equals(lower)) return "Vietnamese";
                if ("en".equals(lower)) return "English";
                if ("ru".equals(lower)) return "Russian";
                if ("uk".equals(lower)) return "Ukrainian";
                if ("ja".equals(lower)) return "Japanese";
                if ("ko".equals(lower)) return "Korean";
                if ("es".equals(lower)) return "Spanish";
                if ("fr".equals(lower)) return "French";
                if ("de".equals(lower)) return "German";
                if ("ar".equals(lower)) return "Arabic";
                if ("fa".equals(lower)) return "Persian";
                if ("id".equals(lower)) return "Indonesian";
                if ("tr".equals(lower)) return "Turkish";
                if ("pt".equals(lower) || "pt-br".equals(lower)) return "Portuguese";
                if ("it".equals(lower)) return "Italian";
                if ("th".equals(lower)) return "Thai";
                if ("hi".equals(lower)) return "Hindi";
                return code;
            }
            default:
                return code;
        }
    }

    private static String cacheKey(String provider, String targetLang, String text) {
        return provider + "|" + targetLang.toLowerCase(Locale.US) + "|" + text;
    }

    private static List<String> dispatchProvider(
            String provider, State st, List<String> texts, String rawTarget) throws Exception {
        String lang = normalizeLangCode(provider, rawTarget);
        switch (provider) {
            case TranslatorConfig.PROVIDER_BING:
                return translateBing(texts, lang);
            case TranslatorConfig.PROVIDER_YANDEX:
                return translateYandex(texts, lang);
            case TranslatorConfig.PROVIDER_DEEPL:
                return translateDeepL(st, texts, lang);
            case TranslatorConfig.PROVIDER_OPENAI:
                return translateOpenAI(st, texts, lang);
            case TranslatorConfig.PROVIDER_GOOGLE:
            default:
                return translateGoogle(texts, lang);
        }
    }

    // -------------------------------------------------------------------------
    // 1. Google Translate (native batch clients5 + gtx single mirror)
    // -------------------------------------------------------------------------

    private static List<String> translateGoogle(List<String> texts, String toLang) throws Exception {
        int totalLen = 0;
        for (String t : texts) totalLen += t.length();
        if (texts.size() > 1 && totalLen <= 4500) {
            try {
                List<String> batchRes = translateGoogleClients5Batch(texts, toLang);
                if (batchRes.size() == texts.size()) {
                    return batchRes;
                }
            } catch (Exception ignored) {
                // Fall through to gtx per-item translation
            }
        }
        List<String> results = new ArrayList<>(texts.size());
        for (String t : texts) {
            try {
                results.add(translateGoogleGtxSingle(t, toLang));
            } catch (Exception firstErr) {
                // Mirror fallback to clients5 single
                List<String> fallback = translateGoogleClients5Batch(Collections.singletonList(t), toLang);
                if (fallback.size() == 1) {
                    results.add(fallback.get(0));
                } else {
                    throw firstErr;
                }
            }
        }
        return results;
    }

    private static List<String> translateGoogleClients5Batch(List<String> texts, String toLang) throws Exception {
        String url = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl="
                + urlEncode(toLang);
        FormBody.Builder form = new FormBody.Builder(StandardCharsets.UTF_8);
        for (String t : texts) {
            form.add("q", t);
        }
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .post(form.build())
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("Google clients5 HTTP " + resp.code());
            }
            return parseGoogleClients5BatchResponse(resp.body().string(), texts.size());
        }
    }

    private static String translateGoogleGtxSingle(String text, String toLang) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="
                + urlEncode(toLang) + "&dt=t";
        FormBody form = new FormBody.Builder(StandardCharsets.UTF_8)
                .add("q", text)
                .build();
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .post(form)
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("Google gtx HTTP " + resp.code());
            }
            return parseGoogleGtxResponse(resp.body().string());
        }
    }

    static List<String> parseGoogleClients5BatchResponse(String json, int expectedCount) throws IOException {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonArray()) {
            throw new IOException("Invalid Google batch JSON");
        }
        JsonArray arr = root.getAsJsonArray();
        List<String> out = new ArrayList<>(expectedCount);
        if (expectedCount == 1 && arr.size() > 0 && arr.get(0).isJsonPrimitive()) {
            out.add(arr.get(0).getAsString());
            return out;
        }
        for (JsonElement el : arr) {
            if (el.isJsonArray()) {
                JsonArray pair = el.getAsJsonArray();
                out.add(pair.size() > 0 && !pair.get(0).isJsonNull() ? pair.get(0).getAsString() : "");
            } else if (el.isJsonPrimitive()) {
                out.add(el.getAsString());
            }
        }
        if (out.size() != expectedCount) {
            throw new IOException("Google batch count mismatch: " + out.size() + " != " + expectedCount);
        }
        return out;
    }

    static String parseGoogleGtxResponse(String json) throws IOException {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonArray() || root.getAsJsonArray().size() == 0) {
            throw new IOException("Invalid Google gtx JSON");
        }
        JsonElement first = root.getAsJsonArray().get(0);
        if (!first.isJsonArray()) {
            throw new IOException("Invalid Google gtx segments");
        }
        StringBuilder sb = new StringBuilder();
        for (JsonElement seg : first.getAsJsonArray()) {
            if (seg.isJsonArray() && seg.getAsJsonArray().size() > 0) {
                JsonElement part = seg.getAsJsonArray().get(0);
                if (!part.isJsonNull() && part.isJsonPrimitive()) {
                    sb.append(part.getAsString());
                }
            }
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // 2. Microsoft Bing Translator (cached web session + ttranslatev3)
    // -------------------------------------------------------------------------

    private static List<String> translateBing(List<String> texts, String toLang) throws Exception {
        BingSession session = acquireBingSession(false);
        List<String> out = new ArrayList<>(texts.size());
        for (String t : texts) {
            try {
                out.add(callBingSingle(session, t, toLang));
            } catch (Exception firstErr) {
                // Token may have expired early; refresh once and retry
                session = acquireBingSession(true);
                out.add(callBingSingle(session, t, toLang));
            }
        }
        return out;
    }

    private static BingSession acquireBingSession(boolean forceRefresh) throws Exception {
        BingSession cur = bingSession;
        if (!forceRefresh && cur != null && !cur.isExpired()) {
            return cur;
        }
        synchronized (BING_LOCK) {
            cur = bingSession;
            if (!forceRefresh && cur != null && !cur.isExpired()) {
                return cur;
            }
            Request req = new Request.Builder()
                    .url("https://www.bing.com/translator")
                    .header("User-Agent", MOBILE_UA)
                    .get()
                    .build();
            try (Response resp = HTTP.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    throw new IOException("Bing session HTTP " + resp.code());
                }
                String html = resp.body().string();
                Matcher mIg = BING_IG_RE.matcher(html);
                Matcher mTok = BING_TOKEN_RE.matcher(html);
                if (!mIg.find() || !mTok.find()) {
                    throw new IOException("Bing session tokens unavailable");
                }
                Matcher mIid = BING_IID_RE.matcher(html);
                String iid = mIid.find() ? mIid.group(1) : "translator.5028";
                StringBuilder cookieSb = new StringBuilder();
                for (String sc : resp.headers("Set-Cookie")) {
                    int semi = sc.indexOf(';');
                    String kv = semi > 0 ? sc.substring(0, semi).trim() : sc.trim();
                    if (!kv.isEmpty()) {
                        if (cookieSb.length() > 0) cookieSb.append("; ");
                        cookieSb.append(kv);
                    }
                }
                BingSession fresh = new BingSession(
                        mIg.group(1), iid, mTok.group(1), mTok.group(2),
                        cookieSb.toString(), System.currentTimeMillis());
                bingSession = fresh;
                return fresh;
            }
        }
    }

    private static String callBingSingle(BingSession s, String text, String toLang) throws Exception {
        int seq = s.counter.getAndIncrement();
        String url = "https://www.bing.com/ttranslatev3?isVertical=1&IG="
                + urlEncode(s.ig) + "&IID=" + urlEncode(s.iid) + "." + seq;
        FormBody form = new FormBody.Builder(StandardCharsets.UTF_8)
                .add("fromLang", "auto-detect")
                .add("text", text)
                .add("to", toLang)
                .add("token", s.token)
                .add("key", s.key)
                .add("tryFetchingGenderDebiasedTranslations", "true")
                .build();
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .header("Referer", "https://www.bing.com/translator")
                .header("Origin", "https://www.bing.com")
                .post(form);
        if (!s.cookieHeader.isEmpty()) {
            rb.header("Cookie", s.cookieHeader);
        }
        try (Response resp = HTTP.newCall(rb.build()).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("Bing HTTP " + resp.code());
            }
            return parseBingResponse(resp.body().string());
        }
    }

    static String parseBingResponse(String json) throws IOException {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonArray() || root.getAsJsonArray().size() == 0) {
            throw new IOException("Invalid Bing response");
        }
        JsonObject first = root.getAsJsonArray().get(0).getAsJsonObject();
        if (!first.has("translations") || !first.get("translations").isJsonArray()) {
            throw new IOException("Missing Bing translations array");
        }
        JsonArray translations = first.getAsJsonArray("translations");
        if (translations.size() == 0) {
            throw new IOException("Empty Bing translations");
        }
        return translations.get(0).getAsJsonObject().get("text").getAsString();
    }

    // -------------------------------------------------------------------------
    // 3. Yandex Translate (native multi-text Android endpoint)
    // -------------------------------------------------------------------------

    private static List<String> translateYandex(List<String> texts, String toLang) throws Exception {
        String uid = UUID.randomUUID().toString().replace("-", "");
        String url = "https://translate.yandex.net/api/v1/tr.json/translate?id="
                + uid + "-0-0&srv=android&lang=" + urlEncode(toLang);
        FormBody.Builder form = new FormBody.Builder(StandardCharsets.UTF_8);
        for (String t : texts) {
            form.add("text", t);
        }
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", "ru.yandex.translate/21.15.4.21402814")
                .post(form.build())
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("Yandex HTTP " + resp.code());
            }
            return parseYandexResponse(resp.body().string(), texts.size());
        }
    }

    static List<String> parseYandexResponse(String json, int expectedCount) throws IOException {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        if (obj.has("code") && obj.get("code").getAsInt() != 200) {
            throw new IOException("Yandex error " + obj.get("code").getAsInt());
        }
        if (!obj.has("text") || !obj.get("text").isJsonArray()) {
            throw new IOException("Invalid Yandex response");
        }
        JsonArray arr = obj.getAsJsonArray("text");
        List<String> out = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            out.add(!el.isJsonNull() ? el.getAsString() : "");
        }
        if (out.size() != expectedCount) {
            throw new IOException("Yandex batch mismatch: " + out.size() + " != " + expectedCount);
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // 4. DeepL (Official API v2) & Custom DeepLX Endpoint
    // -------------------------------------------------------------------------

    private static List<String> translateDeepL(State st, List<String> texts, String toLang) throws Exception {
        String customUrl = st.deeplCustomUrl != null ? st.deeplCustomUrl.trim() : "";
        String apiKey = st.deeplApiKey != null ? st.deeplApiKey.trim() : "";

        boolean useDeepLX = !customUrl.isEmpty() && !customUrl.toLowerCase(Locale.US).contains("/v2/translate");
        if (useDeepLX) {
            List<String> out = new ArrayList<>(texts.size());
            for (String t : texts) {
                JsonObject bodyObj = new JsonObject();
                bodyObj.addProperty("text", t);
                bodyObj.addProperty("source_lang", "AUTO");
                bodyObj.addProperty("target_lang", toLang);
                Request.Builder rb = new Request.Builder()
                        .url(customUrl)
                        .header("User-Agent", MOBILE_UA)
                        .post(RequestBody.create(GSON.toJson(bodyObj), JSON_MEDIA));
                if (!apiKey.isEmpty()) {
                    rb.header("Authorization", "Bearer " + apiKey);
                }
                try (Response resp = HTTP.newCall(rb.build()).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        throw new IOException("DeepLX HTTP " + resp.code());
                    }
                    out.add(parseDeepLXResponse(resp.body().string()));
                }
            }
            return out;
        }

        if (apiKey.isEmpty()) {
            throw new IOException("DeepL API key or DeepLX URL is required");
        }
        String endpoint = !customUrl.isEmpty()
                ? customUrl
                : (apiKey.endsWith(":fx")
                ? "https://api-free.deepl.com/v2/translate"
                : "https://api.deepl.com/v2/translate");

        JsonObject payload = new JsonObject();
        JsonArray arr = new JsonArray();
        for (String t : texts) arr.add(t);
        payload.add("text", arr);
        payload.addProperty("target_lang", toLang);

        Request req = new Request.Builder()
                .url(endpoint)
                .header("Authorization", "DeepL-Auth-Key " + apiKey)
                .header("User-Agent", MOBILE_UA)
                .post(RequestBody.create(GSON.toJson(payload), JSON_MEDIA))
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("DeepL API HTTP " + resp.code());
            }
            return parseDeepLV2Response(resp.body().string(), texts.size());
        }
    }

    static List<String> parseDeepLV2Response(String json, int expectedCount) throws IOException {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        if (!obj.has("translations") || !obj.get("translations").isJsonArray()) {
            throw new IOException("Invalid DeepL v2 response");
        }
        JsonArray arr = obj.getAsJsonArray("translations");
        List<String> out = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            out.add(el.getAsJsonObject().get("text").getAsString());
        }
        if (out.size() != expectedCount) {
            throw new IOException("DeepL count mismatch: " + out.size() + " != " + expectedCount);
        }
        return out;
    }

    static String parseDeepLXResponse(String json) throws IOException {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        if (obj.has("data") && obj.get("data").isJsonPrimitive()) {
            return obj.get("data").getAsString();
        }
        if (obj.has("translations") && obj.get("translations").isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray("translations");
            if (arr.size() > 0) return arr.get(0).getAsJsonObject().get("text").getAsString();
        }
        throw new IOException("Invalid DeepLX response");
    }

    // -------------------------------------------------------------------------
    // 5. OpenAI-Compatible LLM Chat Completions
    // -------------------------------------------------------------------------

    private static List<String> translateOpenAI(State st, List<String> texts, String targetName) throws Exception {
        String base = st.openaiBaseUrl != null ? st.openaiBaseUrl.trim() : TranslatorConfig.DEFAULT_OPENAI_BASE_URL;
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String url = base.endsWith("/chat/completions") ? base : (base + "/chat/completions");

        String apiKey = st.openaiApiKey != null ? st.openaiApiKey.trim() : "";
        boolean isLocal = base.contains("127.0.0.1") || base.contains("localhost") || base.contains("192.168.");
        if (apiKey.isEmpty() && !isLocal) {
            throw new IOException("OpenAI API key is required");
        }

        String customSys = st.openaiPrompt != null ? st.openaiPrompt.trim() : "";

        if (texts.size() == 1) {
            String singleSys = composeSystemPrompt(customSys,
                    "You are a precise translator. Translate the user's message naturally into "
                            + targetName
                            + ". Preserve line breaks, @mentions, #hashtags, URLs, code, and emojis. "
                            + "Output ONLY the translated text with no explanations or quotes.");
            String content = callOpenAIChat(url, apiKey, st.openaiModel, singleSys, texts.get(0));
            return Collections.singletonList(content.trim());
        }

        String batchSys = composeSystemPrompt(customSys,
                "You are a precise translator. You will receive a JSON array of "
                        + texts.size()
                        + " strings. Translate every string naturally into " + targetName
                        + ", preserving line breaks, @mentions, #hashtags, URLs, and emojis. "
                        + "Return ONLY a valid JSON array of exactly " + texts.size()
                        + " translated strings in the same order, with no markdown or extra text.");
        String raw = callOpenAIChat(url, apiKey, st.openaiModel, batchSys, GSON.toJson(texts));
        try {
            return parseOpenAIBatchArray(raw, texts.size());
        } catch (Exception batchParseErr) {
            // Graceful fallback to individual calls if model didn't return a clean JSON array
            List<String> fallback = new ArrayList<>(texts.size());
            String singleSys = composeSystemPrompt(customSys,
                    "Translate naturally into " + targetName
                            + ". Output ONLY the translated text.");
            for (String t : texts) {
                fallback.add(callOpenAIChat(url, apiKey, st.openaiModel, singleSys, t).trim());
            }
            return fallback;
        }
    }

    /**
     * Combines the user supplied system prompt with the mandatory translation contract.
     *
     * <p>The custom prompt used to replace the whole system message, so anything that was not a
     * complete translator prompt (a model tag such as {@code 9B}, a persona, a style hint) silently
     * turned the request into a normal chat and the "translation" came back in the source language.
     * The custom text now acts as a prefix and can only refine behaviour, never remove the target
     * language or the output-only-the-translation rule.
     */
    private static String composeSystemPrompt(String custom, String base) {
        if (custom == null || custom.isEmpty()) {
            return base;
        }
        return custom + "\n\n" + base;
    }

    private static String callOpenAIChat(
            String url, String apiKey, String model, String systemPrompt, String userContent) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("temperature", 0.2);

        JsonArray msgs = new JsonArray();
        JsonObject sys = new JsonObject();
        sys.addProperty("role", "system");
        sys.addProperty("content", systemPrompt);
        msgs.add(sys);

        JsonObject usr = new JsonObject();
        usr.addProperty("role", "user");
        usr.addProperty("content", userContent);
        msgs.add(usr);
        body.add("messages", msgs);

        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .post(RequestBody.create(GSON.toJson(body), JSON_MEDIA));
        if (!apiKey.isEmpty()) {
            rb.header("Authorization", "Bearer " + apiKey);
        }
        try (Response resp = HTTP.newCall(rb.build()).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("OpenAI HTTP " + resp.code());
            }
            return parseOpenAIChatResponse(resp.body().string());
        }
    }

    static String parseOpenAIChatResponse(String json) throws IOException {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        if (!obj.has("choices") || !obj.get("choices").isJsonArray()) {
            throw new IOException("Invalid OpenAI response");
        }
        JsonArray choices = obj.getAsJsonArray("choices");
        if (choices.size() == 0) {
            throw new IOException("Empty OpenAI choices");
        }
        JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
        if (msg == null || !msg.has("content") || msg.get("content").isJsonNull()) {
            throw new IOException("Missing OpenAI message content");
        }
        return msg.get("content").getAsString();
    }

    static List<String> parseOpenAIBatchArray(String rawContent, int expectedCount) throws IOException {
        String cleaned = rawContent != null ? rawContent.trim() : "";
        Matcher m = CODE_FENCE_RE.matcher(cleaned);
        if (m.matches()) {
            cleaned = m.group(1).trim();
        }
        JsonElement el = JsonParser.parseString(cleaned);
        if (!el.isJsonArray()) {
            throw new IOException("OpenAI batch output is not a JSON array");
        }
        JsonArray arr = el.getAsJsonArray();
        if (arr.size() != expectedCount) {
            throw new IOException("OpenAI batch size mismatch: " + arr.size() + " != " + expectedCount);
        }
        List<String> out = new ArrayList<>(expectedCount);
        for (JsonElement item : arr) {
            out.add(!item.isJsonNull() ? item.getAsString() : "");
        }
        return out;
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s != null ? s : "", "UTF-8");
        } catch (Exception e) {
            return s != null ? s : "";
        }
    }
}
