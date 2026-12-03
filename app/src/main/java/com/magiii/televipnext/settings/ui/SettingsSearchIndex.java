package com.magiii.televipnext.settings.ui;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java full-text search index for TeleVip Settings entries across all tabs.
 * Supports diacritic-insensitive matching (including Vietnamese 'đ' -> 'd'),
 * multi-word AND queries, and camelCase canonical key matching.
 */
public final class SettingsSearchIndex {

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^\\p{IsAlphabetic}\\p{IsDigit}]+");

    private SettingsSearchIndex() {}

    public static final class Entry {
        public final String key;
        public final int tabIndex;
        public final String title;
        public final String subtitle;
        public final String sectionTitle;
        public final String tabTitle;
        public final String canonicalKey;
        public final String parentKey;
        public final String extraTerms;

        final String normTitle;
        final String normSubtitle;
        final String normSection;
        final String normTab;
        final String normCanonical;
        final String normExtra;
        final String normCombined;

        public Entry(
                String key,
                int tabIndex,
                String title,
                String subtitle,
                String sectionTitle,
                String tabTitle,
                String canonicalKey,
                String parentKey,
                String extraTerms) {
            this.key = key != null ? key : "";
            this.tabIndex = tabIndex;
            this.title = title != null ? title : "";
            this.subtitle = subtitle != null ? subtitle : "";
            this.sectionTitle = sectionTitle != null ? sectionTitle : "";
            this.tabTitle = tabTitle != null ? tabTitle : "";
            this.canonicalKey = canonicalKey != null ? canonicalKey : "";
            this.parentKey = parentKey;
            this.extraTerms = extraTerms != null ? extraTerms : "";

            this.normTitle = normalize(this.title);
            this.normSubtitle = normalize(this.subtitle);
            this.normSection = normalize(this.sectionTitle);
            this.normTab = normalize(this.tabTitle);
            this.normCanonical = normalize(splitCamelCase(this.canonicalKey));
            this.normExtra = normalize(this.extraTerms);
            this.normCombined = (this.normTitle + " " + this.normSubtitle + " "
                    + this.normSection + " " + this.normTab + " "
                    + this.normCanonical + " " + this.normExtra).trim();
        }
    }

    private static final class ScoredEntry {
        final Entry entry;
        final int score;
        final int order;

        ScoredEntry(Entry entry, int score, int order) {
            this.entry = entry;
            this.score = score;
            this.order = order;
        }
    }

    static String splitCamelCase(String key) {
        if (key == null || key.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(key.length() + 8);
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '_' || c == '-') {
                sb.append(' ');
                continue;
            }
            if (i > 0 && Character.isUpperCase(c)) {
                char prev = key.charAt(i - 1);
                boolean prevLowerOrDigit = Character.isLowerCase(prev) || Character.isDigit(prev);
                boolean nextLower = (i + 1 < key.length()) && Character.isLowerCase(key.charAt(i + 1));
                if (prevLowerOrDigit || (Character.isUpperCase(prev) && nextLower)) {
                    sb.append(' ');
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    static String normalize(String input) {
        if (input == null || input.isEmpty()) return "";
        String replaced = input.replace('\u0110', 'd').replace('\u0111', 'd')
                .toLowerCase(Locale.ROOT);
        String nfd = Normalizer.normalize(replaced, Normalizer.Form.NFD);
        String noMarks = COMBINING_MARKS.matcher(nfd).replaceAll("");
        String collapsed = NON_ALNUM.matcher(noMarks).replaceAll(" ").trim();
        return collapsed;
    }

    public static List<Entry> search(List<Entry> entries, String query) {
        if (entries == null || entries.isEmpty() || query == null) {
            return Collections.emptyList();
        }
        String normQuery = normalize(query);
        if (normQuery.isEmpty()) {
            return Collections.emptyList();
        }
        String[] tokens = normQuery.split(" ");
        List<ScoredEntry> matches = new ArrayList<>();

        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e == null) continue;
            int score = scoreEntry(e, normQuery, tokens);
            if (score > 0) {
                matches.add(new ScoredEntry(e, score, i));
            }
        }

        Collections.sort(matches, (a, b) -> {
            int cmp = Integer.compare(b.score, a.score);
            return cmp != 0 ? cmp : Integer.compare(a.order, b.order);
        });

        List<Entry> out = new ArrayList<>(matches.size());
        for (ScoredEntry s : matches) {
            out.add(s.entry);
        }
        return out;
    }

    private static int scoreEntry(Entry e, String normQuery, String[] tokens) {
        for (String tok : tokens) {
            if (!tok.isEmpty() && !e.normCombined.contains(tok)) {
                return 0;
            }
        }

        int score = 1;
        if (e.normTitle.equals(normQuery)) {
            score += 1000;
        } else if (e.normTitle.startsWith(normQuery)) {
            score += 500;
        } else if (e.normTitle.contains(normQuery)) {
            score += 300;
        }

        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (e.normTitle.contains(tok)) {
                score += 80;
                if (e.normTitle.startsWith(tok) || e.normTitle.contains(" " + tok)) {
                    score += 40;
                }
            }
            if (e.normSubtitle.contains(tok)) {
                score += 35;
            }
            if (e.normSection.contains(tok) || e.normTab.contains(tok)) {
                score += 25;
            }
            if (e.normCanonical.contains(tok) || e.normExtra.contains(tok)) {
                score += 20;
            }
        }
        return score;
    }
}
