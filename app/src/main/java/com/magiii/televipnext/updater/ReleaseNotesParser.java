package com.magiii.televipnext.updater;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses GitHub Release Markdown bodies (including Conventional Commit changelogs)
 * into structured sections, list items, and inline text segments for native rendering.
 */
public final class ReleaseNotesParser {

    private static final Pattern HEADING_PATTERN =
            Pattern.compile("^\\s{0,3}#{1,6}\\s+(.+?)(?:\\s+#+)?\\s*$");
    private static final Pattern BOLD_HEADING_PATTERN =
            Pattern.compile("^\\s*\\*\\*([^*\n]{1,64}?)\\*\\*\\s*:?\\s*$");
    private static final Pattern BULLET_PATTERN =
            Pattern.compile("^\\s*[-*+\u2022]\\s+(.+)$");
    private static final Pattern HR_PATTERN =
            Pattern.compile("^\\s*(?:[-*_]\\s*){3,}$");
    private static final Pattern FULL_CHANGELOG_PATTERN =
            Pattern.compile("^\\s*\\*{0,2}Full\\s+Changelog\\*{0,2}\\s*:\\s*https?://\\S+\\s*$",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_SHA_PATTERN =
            Pattern.compile("\\s+\\(`?[0-9a-fA-F]{7,40}`?\\)\\s*$");
    private static final Pattern MARKDOWN_LINK_PATTERN =
            Pattern.compile("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)");

    private ReleaseNotesParser() {}

    public static final class Segment {
        public final String text;
        public final boolean bold;
        public final boolean code;

        public Segment(String text, boolean bold, boolean code) {
            this.text = text;
            this.bold = bold;
            this.code = code;
        }
    }

    public static final class Entry {
        public final boolean bullet;
        public final List<Segment> segments;

        public Entry(boolean bullet, List<Segment> segments) {
            this.bullet = bullet;
            this.segments = Collections.unmodifiableList(segments);
        }

        public String plainText() {
            StringBuilder sb = new StringBuilder();
            for (Segment seg : segments) {
                sb.append(seg.text);
            }
            return sb.toString();
        }
    }

    public static final class Section {
        public final String title;
        public final List<Entry> entries;

        public Section(String title, List<Entry> entries) {
            this.title = title;
            this.entries = Collections.unmodifiableList(entries);
        }
    }

    public static final class ParsedNotes {
        public final List<Section> sections;

        public ParsedNotes(List<Section> sections) {
            this.sections = Collections.unmodifiableList(sections);
        }

        public boolean isEmpty() {
            return sections.isEmpty();
        }
    }

    public static ParsedNotes parse(String rawMarkdown) {
        if (rawMarkdown == null) {
            return new ParsedNotes(Collections.emptyList());
        }
        String normalized = rawMarkdown.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.isEmpty()) {
            return new ParsedNotes(Collections.emptyList());
        }

        List<Section> sections = new ArrayList<>();
        List<String> orphanHeadings = new ArrayList<>();
        String currentTitle = "";
        List<Entry> currentEntries = new ArrayList<>();

        String[] lines = normalized.split("\n");
        for (String rawLine : lines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || HR_PATTERN.matcher(trimmed).matches()
                    || FULL_CHANGELOG_PATTERN.matcher(trimmed).matches()) {
                continue;
            }

            String sectionTitle = extractSectionTitle(trimmed);
            if (sectionTitle != null) {
                if (!sectionTitle.isEmpty()) {
                    flushSection(sections, orphanHeadings, currentTitle, currentEntries);
                    currentTitle = sectionTitle;
                    currentEntries = new ArrayList<>();
                }
                continue;
            }

            Matcher bulletMatcher = BULLET_PATTERN.matcher(rawLine);
            if (bulletMatcher.matches()) {
                String itemText = stripTrailingCommitSha(bulletMatcher.group(1).trim());
                List<Segment> segments = parseInline(itemText);
                if (!segments.isEmpty()) {
                    currentEntries.add(new Entry(true, segments));
                }
                continue;
            }

            String lineText = stripTrailingCommitSha(trimmed);
            List<Segment> segments = parseInline(lineText);
            if (!segments.isEmpty()) {
                currentEntries.add(new Entry(false, segments));
            }
        }

        flushSection(sections, orphanHeadings, currentTitle, currentEntries);

        if (sections.isEmpty() && !orphanHeadings.isEmpty()) {
            List<Entry> fallbackEntries = new ArrayList<>();
            for (String h : orphanHeadings) {
                fallbackEntries.add(new Entry(false, Collections.singletonList(new Segment(h, false, false))));
            }
            sections.add(new Section("", fallbackEntries));
        }

        return new ParsedNotes(sections);
    }

    private static String extractSectionTitle(String trimmedLine) {
        Matcher headingMatcher = HEADING_PATTERN.matcher(trimmedLine);
        if (headingMatcher.matches()) {
            return stripInlineSyntax(headingMatcher.group(1)).trim();
        }
        Matcher boldHeadingMatcher = BOLD_HEADING_PATTERN.matcher(trimmedLine);
        if (boldHeadingMatcher.matches()) {
            return stripTrailingColon(boldHeadingMatcher.group(1)).trim();
        }
        return null;
    }

    private static void flushSection(
            List<Section> sections,
            List<String> orphanHeadings,
            String title,
            List<Entry> entries) {
        if (!entries.isEmpty()) {
            sections.add(new Section(title == null ? "" : title, entries));
        } else if (title != null && !title.isEmpty()) {
            orphanHeadings.add(title);
        }
    }

    static List<Segment> parseInline(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        String text = MARKDOWN_LINK_PATTERN.matcher(raw).replaceAll("$1");
        List<Segment> out = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int i = 0;
        int len = text.length();

        while (i < len) {
            if (i + 1 < len && text.charAt(i) == '*' && text.charAt(i + 1) == '*') {
                int close = text.indexOf("**", i + 2);
                if (close > i + 2) {
                    flushPlain(out, plain);
                    String inner = stripCodeBackticks(text.substring(i + 2, close));
                    if (!inner.isEmpty()) {
                        out.add(new Segment(inner, true, false));
                    }
                    i = close + 2;
                    continue;
                }
            }
            if (text.charAt(i) == '`') {
                int close = text.indexOf('`', i + 1);
                if (close > i + 1) {
                    flushPlain(out, plain);
                    String inner = text.substring(i + 1, close);
                    if (!inner.isEmpty()) {
                        out.add(new Segment(inner, false, true));
                    }
                    i = close + 1;
                    continue;
                }
            }
            plain.append(text.charAt(i));
            i++;
        }
        flushPlain(out, plain);
        return out;
    }

    private static void flushPlain(List<Segment> out, StringBuilder plain) {
        if (plain.length() > 0) {
            out.add(new Segment(plain.toString(), false, false));
            plain.setLength(0);
        }
    }

    private static String stripTrailingCommitSha(String line) {
        String stripped = TRAILING_SHA_PATTERN.matcher(line).replaceFirst("").trim();
        return stripped.isEmpty() ? line : stripped;
    }

    private static String stripInlineSyntax(String text) {
        StringBuilder sb = new StringBuilder();
        for (Segment seg : parseInline(text)) {
            sb.append(seg.text);
        }
        return sb.toString();
    }

    private static String stripCodeBackticks(String text) {
        return text.replace("`", "");
    }

    private static String stripTrailingColon(String text) {
        return text.endsWith(":") ? text.substring(0, text.length() - 1) : text;
    }
}
