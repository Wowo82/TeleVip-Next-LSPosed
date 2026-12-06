package com.magiii.televipnext.features.messages;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;

/**
 * Renders the deleted-message badge as a crisp {@link SpannableStringBuilder} using a custom
 * anti-aliased vector trash-can {@link ReplacementSpan} (never platform color emoji) tinted
 * dynamically to the chosen badge color and optically aligned with Telegram's timestamp font.
 */
public final class DeletedBadgeRenderer {

    private static final String ICON_PLACEHOLDER = "\uFFFC";

    private DeletedBadgeRenderer() {}

    /**
     * Builds the formatted badge spannable from composable {@code badgeParts} flags
     * (vector trash icon, localized label text, and/or deletion timestamp) colored with {@code badgeColor}.
     */
    public static SpannableStringBuilder buildBadgeSpannable(
            String localizedDeleted,
            int badgeParts,
            long deletedAtMs,
            int badgeColor) {
        int mask = DeletedMessagesConfig.normalizeBadgeParts(badgeParts);
        boolean includeIcon = DeletedMessagesConfig.includesIcon(mask);
        String textPart = DeletedMessagesConfig.formatBadgeText(localizedDeleted, mask, deletedAtMs);

        SpannableStringBuilder ssb = new SpannableStringBuilder();
        if (includeIcon) {
            int iconStart = ssb.length();
            ssb.append(ICON_PLACEHOLDER);
            boolean hasFollowingText = !textPart.isEmpty();
            ssb.setSpan(new TrashIconSpan(badgeColor, hasFollowingText),
                    iconStart, iconStart + ICON_PLACEHOLDER.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!textPart.isEmpty()) {
            int textStart = ssb.length();
            ssb.append(textPart);
            if (badgeColor != 0) {
                ssb.setSpan(new ForegroundColorSpan(badgeColor),
                        textStart, ssb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ssb;
    }

    /**
     * Measures exact pixel width of a spannable that may include {@link TrashIconSpan}.
     */
    public static float measureWidth(CharSequence seq, TextPaint paint) {
        if (seq == null || seq.length() == 0 || paint == null) return 0f;
        try {
            return Layout.getDesiredWidth(seq, paint);
        } catch (Throwable ignored) {
            return paint.measureText(seq, 0, seq.length());
        }
    }

    /**
     * Minimalist vector trash-can icon drawn directly onto Canvas in a 24x24 virtual viewport,
     * scaled proportionally to the active {@link Paint#getTextSize()} and vertically centered
     * on the font's ascent/descent box.
     */
    public static final class TrashIconSpan extends ReplacementSpan {

        private final int tintColor;
        private final boolean trailingGap;
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path binPath = new Path();
        private final Path handlePath = new Path();

        public TrashIconSpan(int tintColor, boolean trailingGap) {
            this.tintColor = tintColor;
            this.trailingGap = trailingGap;

            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);

            // Clean minimalist handle arch on top of the lid (24x24 viewport)
            handlePath.moveTo(9.2f, 6.2f);
            handlePath.lineTo(9.2f, 4.5f);
            handlePath.quadTo(9.2f, 3.3f, 10.4f, 3.3f);
            handlePath.lineTo(13.6f, 3.3f);
            handlePath.quadTo(14.8f, 3.3f, 14.8f, 4.5f);
            handlePath.lineTo(14.8f, 6.2f);

            // Tapered rounded bin body (24x24 viewport)
            binPath.moveTo(6.3f, 6.2f);
            binPath.lineTo(7.25f, 18.9f);
            binPath.quadTo(7.4f, 20.6f, 9.1f, 20.6f);
            binPath.lineTo(14.9f, 20.6f);
            binPath.quadTo(16.6f, 20.6f, 16.75f, 18.9f);
            binPath.lineTo(17.7f, 6.2f);
        }

        private float iconSizePx(Paint paint) {
            return paint != null ? Math.max(8f, paint.getTextSize() * 1.02f) : 12f;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null && paint != null) {
                Paint.FontMetricsInt pfm = paint.getFontMetricsInt();
                fm.ascent = pfm.ascent;
                fm.descent = pfm.descent;
                fm.top = pfm.top;
                fm.bottom = pfm.bottom;
            }
            float size = iconSizePx(paint);
            float gap = trailingGap ? size * 0.24f : 0f;
            return Math.round(size + gap);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, Paint paint) {
            if (canvas == null || paint == null) return;
            float size = iconSizePx(paint);
            Paint.FontMetrics metrics = paint.getFontMetrics();
            float textCenterY = y + (metrics.ascent + metrics.descent) * 0.5f;
            float iconTop = textCenterY - size * 0.5f + size * 0.03f;

            int baseColor = tintColor != 0 ? tintColor : paint.getColor();
            int alpha = paint.getAlpha();
            int finalAlpha = Math.round(((baseColor >>> 24) & 0xFF) * (alpha / 255f));
            strokePaint.setColor((baseColor & 0x00FFFFFF) | (finalAlpha << 24));
            strokePaint.setStrokeWidth(2.15f); // in 24x24 viewport (~1.1-1.3px at 12sp)

            canvas.save();
            canvas.translate(x, iconTop);
            float scale = size / 24f;
            canvas.scale(scale, scale);

            // Handle + lid line
            canvas.drawPath(handlePath, strokePaint);
            canvas.drawLine(4.2f, 6.2f, 19.8f, 6.2f, strokePaint);

            // Tapered body
            canvas.drawPath(binPath, strokePaint);

            // Two subtle interior ribs
            canvas.drawLine(10.3f, 10.2f, 10.6f, 16.8f, strokePaint);
            canvas.drawLine(13.7f, 10.2f, 13.4f, 16.8f, strokePaint);

            canvas.restore();
        }
    }
}
