package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.QuoteSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.other.CopyAttributionConfig;
import com.magiii.televipnext.features.other.CopyAttributionFormatter;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * Customization bottom sheet for "Say where a copy came from"
 * featuring a live message-bubble preview, a master enable switch, per-field
 * content switches, and style/layout chips.
 */
final class CopyAttributionSheet {

    @FunctionalInterface
    private interface BoolGetter {
        boolean get();
    }

    @FunctionalInterface
    private interface BoolSetter {
        void set(boolean value);
    }

    @FunctionalInterface
    private interface IntGetter {
        int get();
    }

    @FunctionalInterface
    private interface IntSetter {
        void set(int value);
    }

    private CopyAttributionSheet() {}

    static void show(Context ctx, UiDesign.Palette p, Runnable onChanged) {
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null) return;

        try {
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.SayWhereCopyCameFrom), 0.88f, 740);

            LinearLayout content = sheet.content;

            // 1. Live Preview Card
            TextView previewText = new TextView(activity);
            previewText.setTextColor(p.textPrimary);
            previewText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            previewText.setLineSpacing(CreditsSheet.dp(activity, 3), 1.0f);
            previewText.setGravity(Gravity.LEFT);
            previewText.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);

            LinearLayout previewCard = new LinearLayout(activity);
            previewCard.setOrientation(LinearLayout.VERTICAL);
            previewCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            previewCard.setClipToOutline(true);
            previewCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.CopyAttrPreview),
                    Color.rgb(52, 199, 89), UiDesign.ICON_MESSAGES));
            previewCard.addView(CreditsSheet.createDivider(activity, p));

            LinearLayout bubble = new LinearLayout(activity);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12),
                    CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12));
            GradientDrawable bubbleBg = new GradientDrawable();
            bubbleBg.setCornerRadius(CreditsSheet.dp(activity, p.usesFloatingChrome ? 18 : 14));
            bubbleBg.setColor(Color.argb(p.light ? 24 : 38,
                    Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)));
            bubbleBg.setStroke(Math.max(1, CreditsSheet.dp(activity, 0.8f)),
                    Color.argb(p.light ? 44 : 62,
                            Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)));
            bubble.setBackground(bubbleBg);
            bubble.addView(previewText, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams bubbleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bubbleLp.setMargins(CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12),
                    CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 14));
            previewCard.addView(bubble, bubbleLp);
            content.addView(previewCard, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            final LinearLayout contentCard = new LinearLayout(activity);
            final LinearLayout styleCard = new LinearLayout(activity);
            final List<Runnable> syncTasks = new ArrayList<>();

            Runnable refreshAll = () -> {
                for (Runnable r : syncTasks) {
                    r.run();
                }
                CopyAttributionFormatter.Config cfg = CopyAttributionConfig.load();
                float detailAlpha = cfg.enabled ? 1f : 0.55f;
                contentCard.setAlpha(detailAlpha);
                styleCard.setAlpha(detailAlpha);
                renderPreview(activity, p, previewText, cfg);
                if (onChanged != null) {
                    onChanged.run();
                }
            };

            // 2. Master Toggle Card (Off / On)
            LinearLayout toggleCard = new LinearLayout(activity);
            toggleCard.setOrientation(LinearLayout.VERTICAL);
            toggleCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            toggleCard.setClipToOutline(true);

            addToggleRow(activity, p, rtl, toggleCard, Keys.SayWhereCopyCameFrom,
                    CopyAttributionConfig::isEnabled, CopyAttributionConfig::setEnabled, refreshAll, false);

            TextView hintTv = new TextView(activity);
            hintTv.setText(Translator.get(Keys.CopyAttrScopeHint));
            hintTv.setTextColor(p.textSecondary);
            hintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            hintTv.setLineSpacing(CreditsSheet.dp(activity, 2), 1.0f);
            hintTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            hintTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            hintTv.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 2),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 13));
            toggleCard.addView(hintTv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(toggleCard, toggleLp);

            // 3. Included Information Card (6 switches)
            contentCard.setOrientation(LinearLayout.VERTICAL);
            contentCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            contentCard.setClipToOutline(true);
            contentCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.CopyAttrContent),
                    Color.rgb(42, 133, 255), UiDesign.ICON_MESSAGES));

            addToggleRow(activity, p, rtl, contentCard, Keys.CopyAttrSender,
                    CopyAttributionConfig::getShowSender, CopyAttributionConfig::setShowSender, refreshAll);
            addToggleRow(activity, p, rtl, contentCard, Keys.CopyAttrChat,
                    CopyAttributionConfig::getShowChat, CopyAttributionConfig::setShowChat, refreshAll);
            addToggleRow(activity, p, rtl, contentCard, Keys.CopyAttrMessageId,
                    CopyAttributionConfig::getShowMsgId, CopyAttributionConfig::setShowMsgId, refreshAll);
            addToggleRow(activity, p, rtl, contentCard, Keys.CopyAttrDate,
                    CopyAttributionConfig::getShowDate, CopyAttributionConfig::setShowDate, refreshAll);
            addToggleRow(activity, p, rtl, contentCard, Keys.CopyAttrTime,
                    CopyAttributionConfig::getShowTime, CopyAttributionConfig::setShowTime, refreshAll);
            addToggleRow(activity, p, rtl, contentCard, Keys.CopyAttrLinks,
                    CopyAttributionConfig::getClickableLinks, CopyAttributionConfig::setClickableLinks, refreshAll);

            LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            contentLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(contentCard, contentLp);

            // 4. Style & Layout Card (Prefix / Text Style / Position / Spacing)
            styleCard.setOrientation(LinearLayout.VERTICAL);
            styleCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            styleCard.setClipToOutline(true);
            styleCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.CopyAttrStyleLayout),
                    Color.rgb(175, 82, 222), UiDesign.ICON_UI));

            styleCard.addView(CreditsSheet.createDivider(activity, p));
            syncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, styleCard, Translator.get(Keys.CopyAttrPrefix),
                    new String[]{
                            CopyAttributionConfig.getForwardedPrefixLabel(),
                            CopyAttributionConfig.getFromPrefixLabel(),
                            "\u21aa",
                            Translator.get(Keys.CopyAttrPrefixNone)
                    },
                    new int[]{
                            CopyAttributionFormatter.PREFIX_FORWARDED,
                            CopyAttributionFormatter.PREFIX_FROM,
                            CopyAttributionFormatter.PREFIX_ARROW,
                            CopyAttributionFormatter.PREFIX_NONE
                    },
                    CopyAttributionConfig::getPrefixStyle,
                    CopyAttributionConfig::setPrefixStyle,
                    refreshAll));

            styleCard.addView(CreditsSheet.createDivider(activity, p));
            syncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, styleCard, Translator.get(Keys.CopyAttrStyle),
                    new String[]{
                            Translator.get(Keys.CopyAttrStyleItalic),
                            Translator.get(Keys.CopyAttrStyleBold),
                            Translator.get(Keys.CopyAttrStyleQuote),
                            Translator.get(Keys.CopyAttrStylePlain)
                    },
                    new int[]{
                            CopyAttributionFormatter.STYLE_ITALIC,
                            CopyAttributionFormatter.STYLE_BOLD,
                            CopyAttributionFormatter.STYLE_QUOTE,
                            CopyAttributionFormatter.STYLE_PLAIN
                    },
                    CopyAttributionConfig::getTextStyle,
                    CopyAttributionConfig::setTextStyle,
                    refreshAll));

            styleCard.addView(CreditsSheet.createDivider(activity, p));
            syncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, styleCard, Translator.get(Keys.CopyAttrPosition),
                    new String[]{
                            Translator.get(Keys.CopyAttrPosTop),
                            Translator.get(Keys.CopyAttrPosBottom)
                    },
                    new int[]{
                            CopyAttributionFormatter.POS_TOP,
                            CopyAttributionFormatter.POS_BOTTOM
                    },
                    CopyAttributionConfig::getPosition,
                    CopyAttributionConfig::setPosition,
                    refreshAll));

            styleCard.addView(CreditsSheet.createDivider(activity, p));
            syncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, styleCard, Translator.get(Keys.CopyAttrSpacing),
                    new String[]{
                            Translator.get(Keys.CopyAttrSpacingBlank),
                            Translator.get(Keys.CopyAttrSpacingCompact)
                    },
                    new int[]{
                            CopyAttributionFormatter.SPACING_BLANK_LINE,
                            CopyAttributionFormatter.SPACING_NEWLINE
                    },
                    CopyAttributionConfig::getSpacing,
                    CopyAttributionConfig::setSpacing,
                    refreshAll));

            LinearLayout.LayoutParams styleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            styleLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(styleCard, styleLp);

            refreshAll.run();
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void renderPreview(
            Context ctx,
            UiDesign.Palette p,
            TextView tv,
            CopyAttributionFormatter.Config cfg) {
        CopyAttributionFormatter.SourceMeta meta = new CopyAttributionFormatter.SourceMeta(
                "Alice",
                "https://t.me/alice",
                true,
                "TeleVip Chat",
                "https://t.me/televipnext/1017577",
                1017577,
                System.currentTimeMillis() / 1000L,
                TimeZone.getDefault());
        CopyAttributionFormatter.FormattedHeader header = CopyAttributionFormatter.format(cfg, meta);
        String sampleBody = Translator.get(Keys.CopyAttrSampleMessage);
        CopyAttributionFormatter.ComposedText composed = CopyAttributionFormatter.compose(
                header, cfg, sampleBody, CopyAttributionFormatter.MAX_TEXT_LENGTH, false);

        SpannableStringBuilder ssb = new SpannableStringBuilder(composed.text);
        if (header != null) {
            int totalLen = ssb.length();
            for (CopyAttributionFormatter.EntitySpec spec : header.entities) {
                int start = spec.offset + composed.headerShift;
                int end = Math.min(totalLen, start + spec.length);
                if (start < 0 || end <= start) continue;

                switch (spec.kind) {
                    case ITALIC:
                        ssb.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        break;
                    case BOLD:
                        ssb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        break;
                    case BLOCKQUOTE:
                        Object qSpan = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                                ? new QuoteSpan(p.accentBlue, CreditsSheet.dp(ctx, 3), CreditsSheet.dp(ctx, 8))
                                : new QuoteSpan(p.accentBlue);
                        ssb.setSpan(qSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        int quoteBg = Color.argb(p.light ? 20 : 34,
                                Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue));
                        ssb.setSpan(new BackgroundColorSpan(quoteBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        break;
                    case TEXT_URL:
                    case MENTION_NAME:
                        ssb.setSpan(new ForegroundColorSpan(p.accentBlue), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        ssb.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        break;
                }
            }
        }
        tv.setText(ssb);
    }

    private static void addToggleRow(
            Activity activity,
            UiDesign.Palette p,
            boolean rtl,
            LinearLayout card,
            String titleKey,
            BoolGetter getter,
            BoolSetter setter,
            Runnable onUpdate) {
        addToggleRow(activity, p, rtl, card, titleKey, getter, setter, onUpdate, true);
    }

    private static void addToggleRow(
            Activity activity,
            UiDesign.Palette p,
            boolean rtl,
            LinearLayout card,
            String titleKey,
            BoolGetter getter,
            BoolSetter setter,
            Runnable onUpdate,
            boolean withDivider) {
        if (withDivider) {
            card.addView(CreditsSheet.createDivider(activity, p));
        }
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11),
                CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11));
        row.setMinimumHeight(CreditsSheet.dp(activity, 48));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        TextView titleTv = new TextView(activity);
        titleTv.setText(Translator.get(titleKey));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, getter.get(), p);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                CreditsSheet.dp(activity, 48), CreditsSheet.dp(activity, 28));
        if (rtl) {
            swLp.rightMargin = CreditsSheet.dp(activity, 14);
            row.addView(sw, swLp);
            row.addView(titleTv, textLp);
        } else {
            textLp.rightMargin = CreditsSheet.dp(activity, 14);
            row.addView(titleTv, textLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next, true);
            setter.set(next);
            onUpdate.run();
        });
        card.addView(row);
    }

    private static Runnable buildChipRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            LinearLayout parent,
            String label,
            String[] titles,
            int[] values,
            IntGetter getter,
            IntSetter setter,
            Runnable onUpdate) {
        LinearLayout section = new LinearLayout(activity);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11),
                CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 12));

        if (!TextUtils.isEmpty(label)) {
            TextView lblTv = new TextView(activity);
            lblTv.setText(label);
            lblTv.setTextColor(p.textSecondary);
            lblTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            lblTv.setTypeface(mediumTf);
            lblTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            lblTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lblLp.bottomMargin = CreditsSheet.dp(activity, 8);
            section.addView(lblTv, lblLp);
        }

        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(activity);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

        final TextView[] chipViews = new TextView[titles.length];
        final GradientDrawable[] chipBgs = new GradientDrawable[titles.length];

        for (int i = 0; i < titles.length; i++) {
            final int val = values[i];
            TextView chip = new TextView(activity);
            chip.setText(titles[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            chip.setTypeface(mediumTf);
            chip.setSingleLine(true);
            chip.setPadding(CreditsSheet.dp(activity, 13), CreditsSheet.dp(activity, 7),
                    CreditsSheet.dp(activity, 13), CreditsSheet.dp(activity, 7));

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(CreditsSheet.dp(activity, 14));
            chip.setBackground(bg);
            chip.setForeground(UiDesign.createPillRippleOverlay(p.ripple, CreditsSheet.dp(activity, 14)));
            chip.setClipToOutline(true);
            UiDesign.attachPressScale(chip);

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) cLp.setMarginStart(CreditsSheet.dp(activity, 8));
            chipRow.addView(chip, cLp);

            chipViews[i] = chip;
            chipBgs[i] = bg;
            chip.setOnClickListener(v -> {
                if (getter.get() == val) return;
                setter.set(val);
                onUpdate.run();
            });
        }

        scroll.addView(chipRow);
        section.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(section, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return () -> {
            int cur = getter.get();
            for (int i = 0; i < chipViews.length; i++) {
                boolean selected = (values[i] == cur);
                chipViews[i].setTextColor(selected ? p.accentBlue : p.textSecondary);
                chipBgs[i].setColor(selected ? p.accentSoft : p.divider);
                chipBgs[i].setStroke(
                        selected ? Math.max(1, CreditsSheet.dp(activity, 0.8f)) : 0,
                        selected ? Color.argb(90, Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)) : Color.TRANSPARENT);
            }
        };
    }
}
