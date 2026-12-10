package com.magiii.televipnext.features.translator;

/**
 * Builds the text handed back to Telegram for a translated message.
 *
 * <p>Telegram's translation pipeline only accepts a single string per message, so "bilingual"
 * display is expressed by concatenating both halves: the translation first (so chat-list previews
 * and the first visible line are already in the target language), a blank line, then the original.
 * Everything stays plain text — no entities are attached — so copying, searching and long-pressing
 * "Show original" keep working exactly as before.
 */
final class BilingualFormatter {

    /** Separator between the translation and the original text. */
    private static final String SEPARATOR = "\n\n";

    /**
     * Telegram rejects text bodies above 4096 UTF-16 units. Long posts would exceed that once both
     * halves are concatenated, so they silently fall back to a plain replacement instead of failing
     * the whole translation request.
     */
    private static final int MAX_COMBINED_LENGTH = 3900;

    private BilingualFormatter() {}

    /**
     * @param displayMode {@link TranslatorConfig#DISPLAY_REPLACE} or
     *                    {@link TranslatorConfig#DISPLAY_BILINGUAL}
     * @param translated  provider output, may be {@code null}
     * @param source      original message text, may be {@code null}
     */
    static String combine(int displayMode, String translated, String source) {
        if (translated == null || translated.trim().isEmpty()) {
            return source != null ? source : "";
        }
        if (TranslatorConfig.normalizeDisplayMode(displayMode) != TranslatorConfig.DISPLAY_BILINGUAL) {
            return translated;
        }
        if (source == null) return translated;

        String original = source.trim();
        String result = translated.trim();
        if (original.isEmpty() || result.isEmpty()) {
            return result.isEmpty() ? source : translated;
        }
        // Model echoed the source verbatim (very short strings, proper nouns, already-correct
        // language): do not print the same text twice.
        if (original.equals(result)) {
            return result;
        }
        // Model returned the source with the translation appended/prepended anyway.
        if (result.contains(original) && result.length() > original.length()) {
            return result;
        }
        // Original and translation both present but in a single block -> keep as-is.
        if (result.contains("\n" + original) || result.contains(original + "\n")) {
            return result;
        }
        if (result.length() + SEPARATOR.length() + original.length() > MAX_COMBINED_LENGTH) {
            return result;
        }
        return result + SEPARATOR + original;
    }

    /** Applies {@link #combine(int, String, String)} element-wise, preserving list size. */
    static java.util.List<String> combineBatch(int displayMode, java.util.List<String> translated,
                                               java.util.List<String> sources) {
        if (translated == null) return null;
        if (TranslatorConfig.normalizeDisplayMode(displayMode) != TranslatorConfig.DISPLAY_BILINGUAL
                || sources == null) {
            return translated;
        }
        java.util.List<String> out = new java.util.ArrayList<>(translated.size());
        for (int i = 0; i < translated.size(); i++) {
            String src = i < sources.size() ? sources.get(i) : null;
            out.add(combine(displayMode, translated.get(i), src));
        }
        return out;
    }
}
