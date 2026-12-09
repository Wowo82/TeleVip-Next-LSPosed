package com.magiii.televipnext.updater;

import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.features.translator.TranslatorEngine;
import com.magiii.televipnext.language.Translator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates parsed GitHub release notes into the user's active language while preserving
 * section headings, bullet structure, leading bold scope labels, and inline code spans.
 */
public final class ReleaseNotesTranslator {

    private static final int MAX_CACHE_ENTRIES = 16;
    private static final String[] PLACEHOLDER_PREFIXES = {"XKV", "QZX", "ZKP", "VQX"};

    private static final Map<String, ReleaseNotesParser.ParsedNotes> CACHE =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, ReleaseNotesParser.ParsedNotes>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, ReleaseNotesParser.ParsedNotes> eldest) {
                            return size() > MAX_CACHE_ENTRIES;
                        }
                    });

    private static final ExecutorService EXECUTOR = createExecutor();

    @FunctionalInterface
    interface BatchTranslator {
        List<String> translate(List<String> texts, String targetLang) throws Exception;
    }

    private ReleaseNotesTranslator() {}

    private static ExecutorService createExecutor() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                0,
                2,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "TeleVip-ChangelogTranslator");
                    t.setDaemon(true);
                    return t;
                });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    public static void executeAsync(Runnable task) {
        if (task != null) {
            EXECUTOR.execute(task);
        }
    }

    public static void clearCache() {
        CACHE.clear();
    }

    /**
     * Resolves the target language for changelog translation:
     * prefers the explicit override from AI Translator settings when enabled,
     * otherwise falls back to the active TeleVip / Telegram UI language.
     */
    public static String resolveTargetLang() {
        return resolveTargetLang(TranslatorConfig.getState(), Translator.getCurrentLangCode());
    }

    static String resolveTargetLang(TranslatorConfig.State state, String uiLangCode) {
        if (state != null && state.enabled && state.targetLangOverride != null) {
            String override = state.targetLangOverride.trim();
            if (!override.isEmpty()) {
                return override;
            }
        }
        if (uiLangCode != null) {
            String clean = uiLangCode.trim();
            if (!clean.isEmpty() && !Translator.LANG_AUTO.equalsIgnoreCase(clean)) {
                return clean;
            }
        }
        return "en";
    }

    /**
     * Returns {@code true} when offering a Translate toggle is useful for the given notes
     * and target language (always true for non-English targets; for English targets only
     * when the notes themselves appear to contain non-English text).
     */
    public static boolean shouldOfferTranslation(
            ReleaseNotesParser.ParsedNotes parsed, String targetLang) {
        if (parsed == null || parsed.isEmpty()) return false;
        if (targetLang == null || targetLang.trim().isEmpty()) return false;
        if (!isEnglishLang(targetLang)) return true;
        return looksNonEnglish(parsed);
    }

    static boolean isEnglishLang(String lang) {
        if (lang == null) return false;
        String lower = lang.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        int dash = lower.indexOf('-');
        String base = dash > 0 ? lower.substring(0, dash) : lower;
        return "en".equals(base);
    }

    static boolean looksNonEnglish(ReleaseNotesParser.ParsedNotes parsed) {
        if (parsed == null || parsed.isEmpty()) return false;
        int totalLetters = 0;
        int nonAsciiLetters = 0;
        for (ReleaseNotesParser.Section section : parsed.sections) {
            int[] titleCounts = countLetters(section.title);
            totalLetters += titleCounts[0];
            nonAsciiLetters += titleCounts[1];
            for (ReleaseNotesParser.Entry entry : section.entries) {
                for (ReleaseNotesParser.Segment seg : entry.segments) {
                    if (seg.code) continue;
                    int[] segCounts = countLetters(seg.text);
                    totalLetters += segCounts[0];
                    nonAsciiLetters += segCounts[1];
                }
            }
        }
        return nonAsciiLetters >= 12
                || (totalLetters > 0 && nonAsciiLetters * 100 >= totalLetters * 15);
    }

    private static int[] countLetters(String text) {
        int total = 0;
        int nonAscii = 0;
        if (text != null) {
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                if (Character.isLetter(cp)) {
                    total++;
                    if (cp > 127) {
                        nonAscii++;
                    }
                }
                i += Character.charCount(cp);
            }
        }
        return new int[]{total, nonAscii};
    }

    /**
     * Builds the provider state used to translate changelogs.
     * Uses the user's enabled provider with automatic fallback to free providers;
     * when the AI Translator feature is disabled, defaults to Google with free fallbacks.
     */
    static TranslatorConfig.State buildEffectiveState(TranslatorConfig.State configured) {
        TranslatorConfig.State effective;
        if (configured != null && configured.enabled) {
            effective = configured.copy();
        } else {
            effective = new TranslatorConfig.State();
            effective.provider = TranslatorConfig.PROVIDER_GOOGLE;
        }
        effective.autoFallback = true;
        effective.targetLangOverride = "";
        effective.openaiPrompt = "";
        effective.normalize();
        return effective;
    }

    public static ReleaseNotesParser.ParsedNotes getCached(String rawChangelog, String targetLang) {
        if (rawChangelog == null || targetLang == null) return null;
        String key = buildCacheKey(TranslatorConfig.getVersion(), targetLang, rawChangelog);
        return CACHE.get(key);
    }

    public static ReleaseNotesParser.ParsedNotes translate(
            String rawChangelog,
            ReleaseNotesParser.ParsedNotes parsed,
            String targetLang) throws Exception {
        if (parsed == null || parsed.isEmpty()) {
            return parsed;
        }
        int configVersion = TranslatorConfig.getVersion();
        String key = rawChangelog != null
                ? buildCacheKey(configVersion, targetLang, rawChangelog)
                : null;
        if (key != null) {
            ReleaseNotesParser.ParsedNotes cached = CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }

        TranslatorConfig.State effective = buildEffectiveState(TranslatorConfig.getState());
        ReleaseNotesParser.ParsedNotes translated = translate(
                parsed,
                targetLang,
                (texts, lang) -> TranslatorEngine.translateBatch(effective, texts, lang, true).texts);

        if (key != null && translated != null) {
            CACHE.put(key, translated);
        }
        return translated;
    }

    static ReleaseNotesParser.ParsedNotes translate(
            ReleaseNotesParser.ParsedNotes parsed,
            String targetLang,
            BatchTranslator translator) throws Exception {
        if (parsed == null || parsed.isEmpty()) {
            return parsed;
        }
        List<String> batchTexts = new ArrayList<>();
        Map<String, Integer> dedupIndex = new LinkedHashMap<>();

        List<SectionPlan> sectionPlans = new ArrayList<>(parsed.sections.size());
        for (ReleaseNotesParser.Section section : parsed.sections) {
            Integer titleSlot = enqueueIfTranslatable(section.title, batchTexts, dedupIndex);
            List<EntryPlan> entryPlans = new ArrayList<>(section.entries.size());
            for (ReleaseNotesParser.Entry entry : section.entries) {
                entryPlans.add(planEntry(entry, batchTexts, dedupIndex));
            }
            sectionPlans.add(new SectionPlan(section.title, titleSlot, entryPlans));
        }

        if (batchTexts.isEmpty()) {
            return parsed;
        }

        List<String> translatedBatch = translator.translate(batchTexts, targetLang);
        if (translatedBatch == null || translatedBatch.size() != batchTexts.size()) {
            throw new IllegalStateException("Release notes translation count mismatch");
        }

        List<ReleaseNotesParser.Section> outSections = new ArrayList<>(sectionPlans.size());
        for (SectionPlan sp : sectionPlans) {
            String outTitle = sp.titleSlot != null
                    ? nonNullOrFallback(translatedBatch.get(sp.titleSlot), sp.originalTitle)
                    : sp.originalTitle;
            List<ReleaseNotesParser.Entry> outEntries = new ArrayList<>(sp.entries.size());
            for (EntryPlan ep : sp.entries) {
                outEntries.add(ep.materialize(translatedBatch));
            }
            outSections.add(new ReleaseNotesParser.Section(outTitle, outEntries));
        }
        return new ReleaseNotesParser.ParsedNotes(outSections);
    }

    private static EntryPlan planEntry(
            ReleaseNotesParser.Entry entry,
            List<String> batchTexts,
            Map<String, Integer> dedupIndex) {
        List<ReleaseNotesParser.Segment> segs = entry.segments;
        if (segs == null || segs.isEmpty()) {
            return EntryPlan.passthrough(entry);
        }

        // Preserve leading Conventional Commit bold scope label (e.g. "**media:** rest...")
        ScopePrefixPlan scopePlan = null;
        int bodyStartIdx = 0;
        if (segs.size() >= 2) {
            ReleaseNotesParser.Segment first = segs.get(0);
            if (first.bold && !first.code) {
                scopePlan = tryPlanScopePrefix(first.text, batchTexts, dedupIndex);
                if (scopePlan != null) {
                    bodyStartIdx = 1;
                }
            }
        }

        List<ReleaseNotesParser.Segment> bodySegs = bodyStartIdx == 0
                ? segs
                : segs.subList(bodyStartIdx, segs.size());

        boolean hasNonCode = false;
        boolean allBold = true;
        StringBuilder plainForCollision = new StringBuilder();
        for (ReleaseNotesParser.Segment s : bodySegs) {
            plainForCollision.append(s.text);
            if (!s.code && !s.text.trim().isEmpty()) {
                hasNonCode = true;
                if (!s.bold) {
                    allBold = false;
                }
            }
        }
        if (!hasNonCode) {
            allBold = false;
        }

        String prefix = choosePlaceholderPrefix(plainForCollision.toString());
        List<String> codeTexts = new ArrayList<>();
        StringBuilder encoded = new StringBuilder();
        StringBuilder nonCodeOnly = new StringBuilder();
        for (ReleaseNotesParser.Segment s : bodySegs) {
            if (s.code) {
                int idx = codeTexts.size();
                codeTexts.add(s.text);
                encoded.append(prefix).append(idx).append('X');
            } else {
                encoded.append(s.text);
                nonCodeOnly.append(s.text);
            }
        }

        String encodedStr = encoded.toString();
        String[] split = splitWhitespace(encodedStr);
        String leadingWs = split[0];
        String core = split[1];
        String trailingWs = split[2];

        Integer bodySlot = null;
        if (!TranslatorEngine.shouldSkipTranslation(nonCodeOnly.toString()) && !core.isEmpty()) {
            bodySlot = enqueue(core, batchTexts, dedupIndex);
        }

        return new EntryPlan(
                entry,
                scopePlan,
                bodySegs,
                bodySlot,
                leadingWs,
                trailingWs,
                allBold,
                prefix,
                codeTexts);
    }

    private static ScopePrefixPlan tryPlanScopePrefix(
            String rawText,
            List<String> batchTexts,
            Map<String, Integer> dedupIndex) {
        if (rawText == null || rawText.isEmpty()) return null;
        int colonIdx = rawText.lastIndexOf(':');
        if (colonIdx <= 0) return null;
        // Trailing part after ':' must only be whitespace
        for (int i = colonIdx + 1; i < rawText.length(); i++) {
            if (!Character.isWhitespace(rawText.charAt(i))) {
                return null;
            }
        }
        String beforeColon = rawText.substring(0, colonIdx);
        String[] split = splitWhitespace(beforeColon);
        String leadingWs = split[0];
        String core = split[1];
        String suffix = split[2] + rawText.substring(colonIdx);
        if (core.isEmpty()) return null;

        Integer slot = enqueueIfTranslatable(core, batchTexts, dedupIndex);
        return new ScopePrefixPlan(rawText, leadingWs, suffix, slot);
    }

    private static String choosePlaceholderPrefix(String text) {
        String upper = text.toUpperCase(Locale.ROOT);
        for (String candidate : PLACEHOLDER_PREFIXES) {
            if (!upper.contains(candidate)) {
                return candidate;
            }
        }
        int n = 1;
        while (true) {
            String candidate = "XKV" + n + "Q";
            if (!upper.contains(candidate)) {
                return candidate;
            }
            n++;
        }
    }

    private static Integer enqueueIfTranslatable(
            String raw,
            List<String> batchTexts,
            Map<String, Integer> dedupIndex) {
        if (raw == null || TranslatorEngine.shouldSkipTranslation(raw)) {
            return null;
        }
        return enqueue(raw.trim(), batchTexts, dedupIndex);
    }

    private static Integer enqueue(
            String key,
            List<String> batchTexts,
            Map<String, Integer> dedupIndex) {
        Integer existing = dedupIndex.get(key);
        if (existing != null) {
            return existing;
        }
        int idx = batchTexts.size();
        batchTexts.add(key);
        dedupIndex.put(key, idx);
        return idx;
    }

    private static String[] splitWhitespace(String text) {
        if (text == null || text.isEmpty()) {
            return new String[]{"", "", ""};
        }
        int len = text.length();
        int start = 0;
        while (start < len && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        if (start >= len) {
            return new String[]{text, "", ""};
        }
        int end = len;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return new String[]{
                start > 0 ? text.substring(0, start) : "",
                text.substring(start, end),
                end < len ? text.substring(end) : ""
        };
    }

    private static String nonNullOrFallback(String value, String fallback) {
        return (value != null && !value.trim().isEmpty()) ? value : fallback;
    }

    private static String buildCacheKey(int configVersion, String targetLang, String rawChangelog) {
        String lang = targetLang != null ? targetLang.trim().toLowerCase(Locale.ROOT) : "en";
        return configVersion + "|" + lang + "|" + rawChangelog;
    }

    private static void appendSegment(
            List<ReleaseNotesParser.Segment> out, String text, boolean bold, boolean code) {
        if (text == null || text.isEmpty()) return;
        if (!out.isEmpty()) {
            ReleaseNotesParser.Segment prev = out.get(out.size() - 1);
            if (prev.bold == bold && prev.code == code && !code) {
                out.set(out.size() - 1, new ReleaseNotesParser.Segment(prev.text + text, bold, false));
                return;
            }
        }
        out.add(new ReleaseNotesParser.Segment(text, bold, code));
    }

    private static final class SectionPlan {
        final String originalTitle;
        final Integer titleSlot;
        final List<EntryPlan> entries;

        SectionPlan(String originalTitle, Integer titleSlot, List<EntryPlan> entries) {
            this.originalTitle = originalTitle;
            this.titleSlot = titleSlot;
            this.entries = entries;
        }
    }

    private static final class ScopePrefixPlan {
        final String originalRaw;
        final String leadingWs;
        final String suffix;
        final Integer slot;

        ScopePrefixPlan(String originalRaw, String leadingWs, String suffix, Integer slot) {
            this.originalRaw = originalRaw;
            this.leadingWs = leadingWs;
            this.suffix = suffix;
            this.slot = slot;
        }

        String resolve(List<String> translatedBatch) {
            if (slot == null) return originalRaw;
            String t = translatedBatch.get(slot);
            if (t == null || t.trim().isEmpty()) return originalRaw;
            String clean = t.trim();
            while (clean.endsWith(":") || clean.endsWith("\uFF1A")) {
                clean = clean.substring(0, clean.length() - 1).trim();
            }
            if (clean.isEmpty()) return originalRaw;
            return leadingWs + clean + suffix;
        }
    }

    private static final class EntryPlan {
        final ReleaseNotesParser.Entry original;
        final ScopePrefixPlan scopePrefix;
        final List<ReleaseNotesParser.Segment> originalBodySegs;
        final Integer bodySlot;
        final String leadingWs;
        final String trailingWs;
        final boolean allBold;
        final String placeholderPrefix;
        final List<String> codeTexts;

        EntryPlan(
                ReleaseNotesParser.Entry original,
                ScopePrefixPlan scopePrefix,
                List<ReleaseNotesParser.Segment> originalBodySegs,
                Integer bodySlot,
                String leadingWs,
                String trailingWs,
                boolean allBold,
                String placeholderPrefix,
                List<String> codeTexts) {
            this.original = original;
            this.scopePrefix = scopePrefix;
            this.originalBodySegs = originalBodySegs;
            this.bodySlot = bodySlot;
            this.leadingWs = leadingWs;
            this.trailingWs = trailingWs;
            this.allBold = allBold;
            this.placeholderPrefix = placeholderPrefix;
            this.codeTexts = codeTexts;
        }

        static EntryPlan passthrough(ReleaseNotesParser.Entry original) {
            return new EntryPlan(
                    original, null, original.segments, null, "", "", false, "XKV", Collections.emptyList());
        }

        ReleaseNotesParser.Entry materialize(List<String> translatedBatch) {
            if (scopePrefix == null && bodySlot == null) {
                return original;
            }
            List<ReleaseNotesParser.Segment> out = new ArrayList<>();
            if (scopePrefix != null) {
                appendSegment(out, scopePrefix.resolve(translatedBatch), true, false);
            }

            if (bodySlot == null) {
                for (ReleaseNotesParser.Segment seg : originalBodySegs) {
                    appendSegment(out, seg.text, seg.bold, seg.code);
                }
            } else {
                String translated = translatedBatch.get(bodySlot);
                if (translated == null || translated.trim().isEmpty()) {
                    for (ReleaseNotesParser.Segment seg : originalBodySegs) {
                        appendSegment(out, seg.text, seg.bold, seg.code);
                    }
                } else {
                    materializeBody(out, translated.trim());
                }
            }

            return new ReleaseNotesParser.Entry(original.bullet, out);
        }

        private void materializeBody(List<ReleaseNotesParser.Segment> out, String translatedCore) {
            if (codeTexts.isEmpty()) {
                appendSegment(out, leadingWs + translatedCore + trailingWs, allBold, false);
                return;
            }

            Pattern pattern = Pattern.compile(
                    "(?i)" + Pattern.quote(placeholderPrefix) + "\\s*(\\d+)\\s*X");
            Matcher m = pattern.matcher(translatedCore);
            boolean[] restored = new boolean[codeTexts.size()];
            int cursor = 0;
            boolean leadingApplied = false;

            while (m.find()) {
                int idx;
                try {
                    idx = Integer.parseInt(m.group(1));
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (idx < 0 || idx >= codeTexts.size()) {
                    continue;
                }
                String before = translatedCore.substring(cursor, m.start());
                if (!leadingApplied) {
                    before = leadingWs + before;
                    leadingApplied = true;
                }
                appendSegment(out, before, allBold, false);
                appendSegment(out, codeTexts.get(idx), false, true);
                restored[idx] = true;
                cursor = m.end();
            }

            String tail = translatedCore.substring(cursor);
            if (!leadingApplied) {
                tail = leadingWs + tail;
            }
            appendSegment(out, tail + trailingWs, allBold, false);

            // Safety net: ensure no code identifier is lost if an MT engine dropped a placeholder
            for (int i = 0; i < restored.length; i++) {
                if (!restored[i]) {
                    if (!out.isEmpty()) {
                        String prevText = out.get(out.size() - 1).text;
                        if (!prevText.isEmpty() && !Character.isWhitespace(prevText.charAt(prevText.length() - 1))) {
                            appendSegment(out, " ", allBold, false);
                        }
                    }
                    appendSegment(out, codeTexts.get(i), false, true);
                }
            }
        }
    }
}
