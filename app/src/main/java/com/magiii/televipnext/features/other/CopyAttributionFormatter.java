package com.magiii.televipnext.features.other;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure-Java formatter and composer for customizable "Say where a copy came from" headers.
 * Produces clean attribution strings and UTF-16 entity spans from any subset of fields.
 */
public final class CopyAttributionFormatter {

    public static final int PREFIX_FORWARDED = 0;
    public static final int PREFIX_FROM = 1;
    public static final int PREFIX_ARROW = 2;
    public static final int PREFIX_NONE = 3;

    public static final String DEFAULT_PREFIX_FORWARDED = "Forwarded from";
    public static final String DEFAULT_PREFIX_FROM = "From";

    public static final int STYLE_ITALIC = 0;
    public static final int STYLE_BOLD = 1;
    public static final int STYLE_QUOTE = 2;
    public static final int STYLE_PLAIN = 3;

    public static final int POS_TOP = 0;
    public static final int POS_BOTTOM = 1;

    public static final int SPACING_BLANK_LINE = 0;
    public static final int SPACING_NEWLINE = 1;

    public static final int MAX_TEXT_LENGTH = 4096;
    public static final int MAX_CAPTION_LENGTH = 1024;

    public enum EntityKind {
        ITALIC,
        BOLD,
        BLOCKQUOTE,
        TEXT_URL,
        MENTION_NAME
    }

    public static final class Config {
        public final boolean enabled;
        public final boolean showSender;
        public final boolean showChat;
        public final boolean showMsgId;
        public final boolean showDate;
        public final boolean showTime;
        public final boolean clickableLinks;
        public final int prefixStyle;
        public final int textStyle;
        public final int position;
        public final int spacing;
        public final String forwardedPrefix;
        public final String fromPrefix;

        public Config(
                boolean enabled,
                boolean showSender,
                boolean showChat,
                boolean showMsgId,
                boolean showDate,
                boolean showTime,
                boolean clickableLinks,
                int prefixStyle,
                int textStyle,
                int position,
                int spacing) {
            this(enabled, showSender, showChat, showMsgId, showDate, showTime, clickableLinks,
                    prefixStyle, textStyle, position, spacing,
                    DEFAULT_PREFIX_FORWARDED, DEFAULT_PREFIX_FROM);
        }

        public Config(
                boolean enabled,
                boolean showSender,
                boolean showChat,
                boolean showMsgId,
                boolean showDate,
                boolean showTime,
                boolean clickableLinks,
                int prefixStyle,
                int textStyle,
                int position,
                int spacing,
                String forwardedPrefix,
                String fromPrefix) {
            this.enabled = enabled;
            this.showSender = showSender;
            this.showChat = showChat;
            this.showMsgId = showMsgId;
            this.showDate = showDate;
            this.showTime = showTime;
            this.clickableLinks = clickableLinks;
            this.prefixStyle = clampRange(prefixStyle, PREFIX_FORWARDED, PREFIX_NONE);
            this.textStyle = clampRange(textStyle, STYLE_ITALIC, STYLE_PLAIN);
            this.position = clampRange(position, POS_TOP, POS_BOTTOM);
            this.spacing = clampRange(spacing, SPACING_BLANK_LINE, SPACING_NEWLINE);
            String resolvedForwarded = trimToNull(forwardedPrefix);
            String resolvedFrom = trimToNull(fromPrefix);
            this.forwardedPrefix = resolvedForwarded != null ? resolvedForwarded : DEFAULT_PREFIX_FORWARDED;
            this.fromPrefix = resolvedFrom != null ? resolvedFrom : DEFAULT_PREFIX_FROM;
        }

        public String separator() {
            return spacing == SPACING_NEWLINE ? "\n" : "\n\n";
        }
    }

    public static final class SourceMeta {
        public final String senderName;
        public final String senderUrl;
        public final boolean hasSenderUser;
        public final String chatTitle;
        public final String messageUrl;
        public final int msgId;
        public final long dateEpochSec;
        public final TimeZone timeZone;

        public SourceMeta(
                String senderName,
                String senderUrl,
                boolean hasSenderUser,
                String chatTitle,
                String messageUrl,
                int msgId,
                long dateEpochSec,
                TimeZone timeZone) {
            this.senderName = senderName;
            this.senderUrl = senderUrl;
            this.hasSenderUser = hasSenderUser;
            this.chatTitle = chatTitle;
            this.messageUrl = messageUrl;
            this.msgId = msgId;
            this.dateEpochSec = dateEpochSec;
            this.timeZone = timeZone != null ? timeZone : TimeZone.getDefault();
        }
    }

    public static final class EntitySpec {
        public final EntityKind kind;
        public final int offset;
        public final int length;
        public final String url;

        public EntitySpec(EntityKind kind, int offset, int length, String url) {
            this.kind = kind;
            this.offset = offset;
            this.length = length;
            this.url = url;
        }
    }

    public static final class FormattedHeader {
        public final String headerText;
        public final String plainFallback;
        public final List<EntitySpec> entities;

        public FormattedHeader(String headerText, String plainFallback, List<EntitySpec> entities) {
            this.headerText = headerText;
            this.plainFallback = plainFallback;
            this.entities = Collections.unmodifiableList(entities);
        }
    }

    public static final class ComposedText {
        public final String text;
        public final int headerShift;
        public final int bodyShift;
        public final int bodyLimit;

        public ComposedText(String text, int headerShift, int bodyShift, int bodyLimit) {
            this.text = text;
            this.headerShift = headerShift;
            this.bodyShift = bodyShift;
            this.bodyLimit = bodyLimit;
        }
    }

    private CopyAttributionFormatter() {}

    public static boolean shouldShowForwardPicker(boolean enabled, boolean forwardFromMyName) {
        return enabled && !forwardFromMyName;
    }

    private static int clampRange(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static FormattedHeader format(Config cfg, SourceMeta meta) {
        if (cfg == null || meta == null) return null;

        String sender = cfg.showSender ? trimToNull(meta.senderName) : null;
        String chat = cfg.showChat ? trimToNull(meta.chatTitle) : null;
        String idStr = (cfg.showMsgId && meta.msgId > 0) ? ("#" + meta.msgId) : null;
        String timestamp = formatTimestamp(cfg.showDate, cfg.showTime, meta.dateEpochSec, meta.timeZone);

        if (sender == null && chat == null && idStr == null && timestamp == null) {
            return null;
        }

        boolean hasSourcePart = (sender != null || chat != null || idStr != null);
        String prefix = resolvePrefix(cfg, hasSourcePart);

        StringBuilder sb = new StringBuilder(prefix);
        int senderStart = -1;
        int senderLen = 0;
        int msgLinkStart = -1;
        int msgLinkLen = 0;

        if (sender != null && chat != null) {
            senderStart = sb.length();
            sb.append(sender);
            senderLen = sender.length();
            sb.append(" in ");
            msgLinkStart = sb.length();
            sb.append(chat);
            if (idStr != null) {
                sb.append(" (").append(idStr).append(')');
            }
            msgLinkLen = sb.length() - msgLinkStart;
        } else if (sender != null) {
            senderStart = sb.length();
            sb.append(sender);
            senderLen = sender.length();
            if (idStr != null) {
                sb.append(" (");
                msgLinkStart = sb.length();
                sb.append(idStr);
                msgLinkLen = idStr.length();
                sb.append(')');
            }
        } else if (chat != null) {
            msgLinkStart = sb.length();
            sb.append(chat);
            if (idStr != null) {
                sb.append(" (").append(idStr).append(')');
            }
            msgLinkLen = sb.length() - msgLinkStart;
        } else if (idStr != null) {
            msgLinkStart = sb.length();
            sb.append(idStr);
            msgLinkLen = idStr.length();
        }

        if (timestamp != null) {
            if (hasSourcePart) {
                sb.append(' ');
            }
            sb.append(timestamp);
        }

        String headerText = sb.toString();
        if (headerText.isEmpty()) return null;

        List<EntitySpec> entities = new ArrayList<>();
        EntityKind styleKind = resolveStyleEntityKind(cfg.textStyle);
        if (styleKind != null) {
            entities.add(new EntitySpec(styleKind, 0, headerText.length(), null));
        }

        String senderUrl = trimToNull(meta.senderUrl);
        String messageUrl = trimToNull(meta.messageUrl);
        if (cfg.clickableLinks) {
            if (senderStart >= 0 && senderLen > 0) {
                if (senderUrl != null) {
                    entities.add(new EntitySpec(EntityKind.TEXT_URL, senderStart, senderLen, senderUrl));
                } else if (meta.hasSenderUser) {
                    entities.add(new EntitySpec(EntityKind.MENTION_NAME, senderStart, senderLen, null));
                }
            }
            if (msgLinkStart >= 0 && msgLinkLen > 0 && messageUrl != null) {
                entities.add(new EntitySpec(EntityKind.TEXT_URL, msgLinkStart, msgLinkLen, messageUrl));
            }
        }

        String plainFallback = (cfg.clickableLinks && messageUrl != null)
                ? (headerText + "\n" + messageUrl)
                : headerText;
        return new FormattedHeader(headerText, plainFallback, entities);
    }

    public static ComposedText compose(
            FormattedHeader header,
            Config cfg,
            String rawBody,
            int maxLength,
            boolean trimEmptyBody) {
        String body = rawBody != null ? rawBody : "";
        if (header == null) {
            String clamped = body.length() > maxLength ? safeTruncateUtf16(body, maxLength) : body;
            return new ComposedText(clamped, 0, 0, clamped.length());
        }

        String headerText = header.headerText;
        if (body.isEmpty() && trimEmptyBody) {
            if (headerText.length() > maxLength) {
                String cut = safeTruncateUtf16(headerText, maxLength);
                return new ComposedText(cut, 0, 0, 0);
            }
            return new ComposedText(headerText, 0, 0, 0);
        }

        String sep = cfg != null ? cfg.separator() : "\n\n";
        int position = cfg != null ? cfg.position : POS_TOP;
        int sepLen = sep.length();

        if (headerText.length() > maxLength) {
            String cut = safeTruncateUtf16(headerText, maxLength);
            return new ComposedText(cut, 0, 0, 0);
        }

        int allowedBodyLen = maxLength - headerText.length() - sepLen;
        if (body.isEmpty()) {
            // Non-trimmed empty body (e.g. plain text fallback with trailing separator only if fits)
            if (allowedBodyLen >= 0 && position == POS_BOTTOM) {
                return new ComposedText(headerText, 0, 0, 0);
            }
            if (allowedBodyLen >= 0) {
                return new ComposedText(headerText + sep, 0, headerText.length() + sepLen, 0);
            }
            return new ComposedText(headerText, 0, 0, 0);
        }

        if (allowedBodyLen <= 0) {
            return new ComposedText(headerText, 0, 0, 0);
        }

        String finalBody = body.length() > allowedBodyLen
                ? safeTruncateUtf16(body, allowedBodyLen)
                : body;

        if (position == POS_BOTTOM) {
            String combined = finalBody + sep + headerText;
            int headerShift = finalBody.length() + sepLen;
            return new ComposedText(combined, headerShift, 0, finalBody.length());
        }

        String combined = headerText + sep + finalBody;
        int bodyShift = headerText.length() + sepLen;
        return new ComposedText(combined, 0, bodyShift, finalBody.length());
    }

    static String formatTimestamp(boolean showDate, boolean showTime, long dateEpochSec, TimeZone tz) {
        if ((!showDate && !showTime) || dateEpochSec <= 0L) {
            return null;
        }
        String pattern;
        if (showDate && showTime) {
            pattern = "yyyy-MM-dd HH:mm";
        } else if (showDate) {
            pattern = "yyyy-MM-dd";
        } else {
            pattern = "HH:mm";
        }
        SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.US);
        fmt.setTimeZone(tz != null ? tz : TimeZone.getDefault());
        return "[" + fmt.format(new Date(dateEpochSec * 1000L)) + "]";
    }

    static String safeTruncateUtf16(String s, int maxUnits) {
        if (s == null || maxUnits <= 0) return "";
        if (s.length() <= maxUnits) return s;

        boolean addEllipsis = maxUnits >= 2;
        int cut = addEllipsis ? (maxUnits - 1) : maxUnits;
        if (cut > 0 && cut < s.length()
                && Character.isHighSurrogate(s.charAt(cut - 1))
                && Character.isLowSurrogate(s.charAt(cut))) {
            cut--;
        }
        if (cut <= 0) return addEllipsis ? "\u2026" : "";
        return addEllipsis ? (s.substring(0, cut) + "\u2026") : s.substring(0, cut);
    }

    private static String resolvePrefix(Config cfg, boolean hasSourcePart) {
        if (cfg.prefixStyle == PREFIX_ARROW) return "\u21aa ";
        if (cfg.prefixStyle == PREFIX_NONE) return "";
        if (!hasSourcePart) return "";
        String label = cfg.prefixStyle == PREFIX_FROM ? cfg.fromPrefix : cfg.forwardedPrefix;
        if (label == null || label.isEmpty()) return "";
        return Character.isWhitespace(label.charAt(label.length() - 1)) ? label : (label + " ");
    }

    private static EntityKind resolveStyleEntityKind(int textStyle) {
        switch (textStyle) {
            case STYLE_ITALIC:
                return EntityKind.ITALIC;
            case STYLE_BOLD:
                return EntityKind.BOLD;
            case STYLE_QUOTE:
                return EntityKind.BLOCKQUOTE;
            default:
                return null;
        }
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
