package com.magiii.televipnext.settings.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;

/**
 * Builds the 3-preset visual Interface Style switcher ("Clean", "Liquid Glass", "Neon Aurora")
 * inside Appearance, complete with miniature live-rendered thumbnails of each skin.
 */
final class UiStyleSectionBuilder {

    private UiStyleSectionBuilder() {}

    static LinearLayout buildCard(
            Context context,
            UiDesign.Palette p,
            boolean isRtl,
            Runnable onStyleSelected) {
        LinearLayout sectionWrap = new LinearLayout(context);
        sectionWrap.setOrientation(LinearLayout.VERTICAL);

        if (!p.usesInsideSectionHeaders) {
            TextView headerTv = new TextView(context);
            headerTv.setText(Translator.get(Keys.UiStyleSettings));
            headerTv.setTextColor(p.accentBlue);
            headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            headerTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            headerTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            headerTv.setPadding(dp(context, 16), dp(context, 2), dp(context, 16), dp(context, 7));
            sectionWrap.addView(headerTv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(context, p.cardRadiusDp)));
        card.setClipToOutline(true);

        if (p.usesInsideSectionHeaders) {
            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity((isRtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            headerRow.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 12));

            int badgeColor = p.style == UiStyle.NEON_AURORA
                    ? Color.rgb(124, 58, 237)
                    : Color.rgb(42, 196, 155);
            ImageView badge = new ImageView(context);
            badge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                    p, badgeColor, dp(context, 8), UiDesign.ICON_UI, Color.WHITE));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(context, 28), dp(context, 28));

            TextView headerTv = new TextView(context);
            headerTv.setText(Translator.get(Keys.UiStyleSettings));
            headerTv.setTextColor(p.accentBlue);
            headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            headerTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            headerTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            if (isRtl) {
                badgeLp.leftMargin = dp(context, 12);
                headerRow.addView(headerTv);
                headerRow.addView(badge, badgeLp);
            } else {
                badgeLp.rightMargin = dp(context, 12);
                headerRow.addView(badge, badgeLp);
                headerRow.addView(headerTv);
            }
            card.addView(headerRow);
            card.addView(createDivider(context, p, isRtl, dp(context, 16)));
        }

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 14));

        TextView descTv = new TextView(context);
        descTv.setText(Translator.get(Keys.UiStyleDesc));
        descTv.setTextColor(p.textSecondary);
        descTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        descTv.setLineSpacing(dp(context, 2f), 1.0f);
        descTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        descTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        body.addView(descTv);

        LinearLayout tilesRow = new LinearLayout(context);
        tilesRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(context, 12);
        body.addView(tilesRow, rowLp);

        UiStyle[] styles = UiStyle.values();
        float scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        int minLabelPx = Math.max(1, Math.round(9.5f * scaledDensity));
        int maxLabelPx = Math.max(minLabelPx + 1, Math.round(12.5f * scaledDensity));
        Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);

        for (int i = 0; i < styles.length; i++) {
            final UiStyle style = styles[i];
            final boolean selected = style == p.style;

            LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 8));
            tile.setBackground(createTileBackground(context, p, selected));
            UiDesign.attachPressScale(tile);

            StylePreviewThumbView thumb = new StylePreviewThumbView(context, p.light, style);
            tile.addView(thumb, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 68)));

            TextView labelTv = new TextView(context);
            labelTv.setText(Translator.get(style.labelKey));
            labelTv.setTextColor(selected ? p.accentBlue : p.textSecondary);
            labelTv.setTypeface(mediumTf);
            labelTv.setGravity(Gravity.CENTER);
            labelTv.setSingleLine(true);
            labelTv.setEllipsize(TextUtils.TruncateAt.END);
            labelTv.setAutoSizeTextTypeUniformWithConfiguration(
                    minLabelPx, maxLabelPx, 1, TypedValue.COMPLEX_UNIT_PX);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = dp(context, 7);
            tile.addView(labelTv, labelLp);

            tile.setOnClickListener(v -> {
                if (style == p.style) return;
                UiStyle.setCurrent(style);
                if (onStyleSelected != null) {
                    onStyleSelected.run();
                }
            });

            LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                if (isRtl) tileLp.rightMargin = dp(context, 8);
                else tileLp.leftMargin = dp(context, 8);
            }
            tilesRow.addView(tile, tileLp);
        }

        card.addView(body);

        // Seasonal Christmas Atmosphere selector row right inside the Interface Style card
        card.addView(createDivider(context, p, isRtl, dp(context, 16)));
        card.addView(buildChristmasModeSection(context, p, isRtl, mediumTf, onStyleSelected));

        sectionWrap.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return sectionWrap;
    }

    private static LinearLayout buildChristmasModeSection(
            Context context,
            UiDesign.Palette p,
            boolean isRtl,
            Typeface mediumTf,
            Runnable onStyleSelected) {
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        int initialMode = ChristmasTheme.getMode();
        String[] modeLabels = new String[]{
                Translator.get(Keys.ChristmasModeAuto),
                Translator.get(Keys.ChristmasModeOn),
                Translator.get(Keys.ChristmasModeOff)
        };

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        ImageView hollyIv = new ImageView(context);
        hollyIv.setImageDrawable(ChristmasDecor.createHollyDrawable());
        LinearLayout.LayoutParams hollyLp = new LinearLayout.LayoutParams(dp(context, 22), dp(context, 22));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(Keys.ChristmasMode));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(mediumTf);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        TextView subTv = new TextView(context);
        subTv.setText(Translator.get(Keys.ChristmasModeDesc));
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subTv.setLineSpacing(dp(context, 1.5f), 1.0f);
        subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(context, 2);
        textCol.addView(subTv, subLp);

        UiDesign.ValuePillBadge pill = UiDesign.createExpandableValuePill(
                context, p, modeLabels[initialMode], isRtl);
        UiDesign.ExpandableOptionTray tray = new UiDesign.ExpandableOptionTray(
                context, modeLabels, initialMode, p, isRtl, pill.chevron);
        tray.setOnOptionSelectListener((idx, commitAndCollapse) -> {
            ChristmasTheme.setMode(idx);
            pill.label.setText(modeLabels[idx]);
            commitAndCollapse.run();
            if (onStyleSelected != null) {
                wrapper.postDelayed(onStyleSelected, 150L);
            }
        });

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);

        if (isRtl) {
            pillLp.rightMargin = dp(context, 10);
            hollyLp.leftMargin = dp(context, 10);
            row.addView(pill.root, pillLp);
            row.addView(textCol, textLp);
            row.addView(hollyIv, hollyLp);
        } else {
            hollyLp.rightMargin = dp(context, 10);
            pillLp.leftMargin = dp(context, 10);
            row.addView(hollyIv, hollyLp);
            row.addView(textCol, textLp);
            row.addView(pill.root, pillLp);
        }

        row.setOnClickListener(v -> tray.toggle());
        wrapper.addView(row);
        wrapper.addView(tray);
        return wrapper;
    }

    private static GradientDrawable createTileBackground(
            Context context, UiDesign.Palette p, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(context, 14));
        if (selected) {
            bg.setColor(p.accentSoft);
            bg.setStroke(Math.max(2, dp(context, 1.8f)), p.accentBlue);
        } else {
            bg.setColor(Color.argb(p.light ? 90 : 70,
                    Color.red(p.pillFillTop), Color.green(p.pillFillTop), Color.blue(p.pillFillTop)));
            bg.setStroke(Math.max(1, dp(context, 0.9f)), p.divider);
        }
        return bg;
    }

    private static View createDivider(Context context, UiDesign.Palette p, boolean isRtl, int startMarginPx) {
        View div = new View(context);
        div.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.7f)));
        lp.leftMargin = isRtl ? dp(context, 16) : startMarginPx;
        lp.rightMargin = isRtl ? startMarginPx : dp(context, 16);
        div.setLayoutParams(lp);
        return div;
    }

    private static int dp(Context context, float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Miniature canvas preview showing a style's real backdrop, header chrome, card surface,
     * badge treatment, and gradient/flat toggle switch.
     */
    private static final class StylePreviewThumbView extends View {
        private final UiDesign.Palette previewPalette;
        private final Drawable canvasBg;
        private final Drawable miniCardBg;
        private final Drawable miniPillBg;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gradSwitchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float cornerPx;
        private int cachedSwitchLeft = -1;
        private int cachedSwitchRight = -1;

        StylePreviewThumbView(Context context, boolean light, UiStyle style) {
            super(context);
            this.previewPalette = UiDesign.Palette.of(light, style);
            this.canvasBg = UiDesign.createAuroraBackground(previewPalette, false);
            this.miniCardBg = UiDesign.createCardDrawable(previewPalette, dp(context, 6));
            this.miniPillBg = UiDesign.createPillDrawable(previewPalette, dp(context, 5));
            this.cornerPx = dp(context, 10);

            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerPx);
                }
            });
            setClipToOutline(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float d = getResources().getDisplayMetrics().density;

            canvasBg.setBounds(0, 0, w, h);
            canvasBg.draw(canvas);

            // Top mini header chrome
            if (!previewPalette.usesFloatingChrome) {
                paint.setColor(previewPalette.scrimTop);
                canvas.drawRect(0, 0, w, h * 0.30f, paint);

                paint.setColor(previewPalette.divider);
                canvas.drawRect(0, h * 0.30f, w, h * 0.30f + Math.max(1f, 0.7f * d), paint);

                // Mini title pill + underline active indicator
                paint.setColor(previewPalette.textPrimary);
                rect.set(w * 0.14f, h * 0.08f, w * 0.48f, h * 0.15f);
                canvas.drawRoundRect(rect, 2f * d, 2f * d, paint);

                paint.setColor(previewPalette.accentBlue);
                rect.set(w * 0.14f, h * 0.24f, w * 0.34f, h * 0.30f);
                canvas.drawRoundRect(rect, 1.5f * d, 1.5f * d, paint);
            } else {
                // Floating glass header pill + segmented thumb pill
                int pL = Math.round(w * 0.24f);
                int pT = Math.round(h * 0.06f);
                int pR = Math.round(w * 0.76f);
                int pB = Math.round(h * 0.19f);
                miniPillBg.setBounds(pL, pT, pR, pB);
                miniPillBg.draw(canvas);

                paint.setColor(previewPalette.accentBlue);
                canvas.drawCircle(pL + 5f * d, (pT + pB) * 0.5f, 2.2f * d, paint);

                int sL = Math.round(w * 0.10f);
                int sT = Math.round(h * 0.23f);
                int sR = Math.round(w * 0.90f);
                int sB = Math.round(h * 0.35f);
                miniPillBg.setBounds(sL, sT, sR, sB);
                miniPillBg.draw(canvas);

                paint.setColor(previewPalette.tabThumbFill);
                rect.set(sL + 2f * d, sT + 1.5f * d, sL + (sR - sL) * 0.42f, sB - 1.5f * d);
                canvas.drawRoundRect(rect, 3f * d, 3f * d, paint);
            }

            // Inner preview card
            int cL = Math.round(w * 0.08f);
            int cT = Math.round(h * 0.42f);
            int cR = Math.round(w * 0.92f);
            int cB = Math.round(h * 0.91f);
            miniCardBg.setBounds(cL, cT, cR, cB);
            miniCardBg.draw(canvas);

            float pad = 5.5f * d;
            float left = cL + pad;
            if (previewPalette.usesSolidBadges) {
                paint.setColor(previewPalette.style == UiStyle.NEON_AURORA
                        ? Color.rgb(139, 92, 246)
                        : Color.rgb(42, 196, 155));
                float badgeSize = 8f * d;
                rect.set(left, cT + pad, left + badgeSize, cT + pad + badgeSize);
                canvas.drawRoundRect(rect, 2.5f * d, 2.5f * d, paint);
                left += badgeSize + 4f * d;
            }

            // Mini text line placeholders
            paint.setColor(previewPalette.textPrimary);
            paint.setAlpha(185);
            rect.set(left, cT + pad + 1f * d, Math.min(cR - 22f * d, left + w * 0.32f), cT + pad + 4.2f * d);
            canvas.drawRoundRect(rect, 2f * d, 2f * d, paint);

            paint.setColor(previewPalette.textSecondary);
            paint.setAlpha(135);
            rect.set(cL + pad, cB - pad - 4f * d, cL + pad + w * 0.40f, cB - pad - 1f * d);
            canvas.drawRoundRect(rect, 1.5f * d, 1.5f * d, paint);
            paint.setAlpha(255);

            // Mini toggle switch in bottom-right of inner card
            float swW = 15f * d;
            float swH = 8.5f * d;
            float swR = cR - pad;
            float swL = swR - swW;
            float swB = cB - pad + 0.5f * d;
            float swT = swB - swH;
            rect.set(swL, swT, swR, swB);

            int swLi = Math.round(swL);
            int swRi = Math.round(swR);
            if (previewPalette.switchOnStart != previewPalette.switchOnEnd) {
                if (swLi != cachedSwitchLeft || swRi != cachedSwitchRight) {
                    cachedSwitchLeft = swLi;
                    cachedSwitchRight = swRi;
                    gradSwitchPaint.setShader(new LinearGradient(
                            swL, 0f, swR, 0f,
                            previewPalette.switchOnStart, previewPalette.switchOnEnd, Shader.TileMode.CLAMP));
                }
                canvas.drawRoundRect(rect, swH * 0.5f, swH * 0.5f, gradSwitchPaint);
            } else {
                paint.setColor(previewPalette.switchOnStart);
                canvas.drawRoundRect(rect, swH * 0.5f, swH * 0.5f, paint);
            }

            paint.setColor(Color.WHITE);
            float thumbR = (swH - 2.4f * d) * 0.5f;
            canvas.drawCircle(swR - 1.2f * d - thumbR, (swT + swB) * 0.5f, thumbR, paint);
        }
    }
}
