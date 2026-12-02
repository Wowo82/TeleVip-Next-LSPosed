package com.magiii.televipnext.settings.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.ui.LiquidGlass;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;

import java.util.Locale;

/**
 * Builds the dedicated Liquid Glass customization card under Appearance with mode picker,
 * one-tap style presets, real-time optics/opacity/chromatic sliders, surface expansion toggle,
 * and reset control.
 */
final class LiquidGlassSectionBuilder {

    @FunctionalInterface
    private interface IntSetter {
        void set(int value);
    }

    @FunctionalInterface
    private interface ValueFormatter {
        String format(int value);
    }

    private interface SliderSync {
        void syncFromPrefs();
    }

    private LiquidGlassSectionBuilder() {}

    static LinearLayout buildCard(Context context, UiDesign.Palette p, boolean isRtl) {
        LinearLayout sectionWrap = new LinearLayout(context);
        sectionWrap.setOrientation(LinearLayout.VERTICAL);

        TextView resetBtn = p.usesInsideSectionHeaders
                ? buildGlassResetButton(context, p, Translator.get(Keys.LiquidGlassReset))
                : buildQuietResetAction(context, p, Translator.get(Keys.LiquidGlassReset));
        UiDesign.attachPressScale(resetBtn);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(context, p.cardRadiusDp)));
        card.setClipToOutline(true);

        if (p.usesInsideSectionHeaders) {
            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity((isRtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            headerRow.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 12));

            ImageView badge = new ImageView(context);
            badge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                    p, Color.rgb(14, 165, 233), dp(context, 8), UiDesign.ICON_GLASS, Color.WHITE));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(context, 28), dp(context, 28));

            TextView headerTv = new TextView(context);
            headerTv.setText(Translator.get(Keys.LiquidGlassSettings));
            headerTv.setTextColor(p.accentBlue);
            headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            headerTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            headerTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

            LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (isRtl) {
                badgeLp.leftMargin = dp(context, 10);
                resetLp.rightMargin = dp(context, 8);
                headerRow.addView(resetBtn, resetLp);
                headerRow.addView(headerTv, headerLp);
                headerRow.addView(badge, badgeLp);
            } else {
                badgeLp.rightMargin = dp(context, 10);
                resetLp.leftMargin = dp(context, 8);
                headerRow.addView(badge, badgeLp);
                headerRow.addView(headerTv, headerLp);
                headerRow.addView(resetBtn, resetLp);
            }
            card.addView(headerRow);
            card.addView(createDivider(context, p, isRtl, dp(context, 16)));
        } else {
            // Outside header row: quiet accent title + borderless Reset action
            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            headerRow.setPadding(dp(context, 16), dp(context, 2), dp(context, 16), dp(context, 7));

            TextView headerTv = new TextView(context);
            headerTv.setText(Translator.get(Keys.LiquidGlassSettings));
            headerTv.setTextColor(p.accentBlue);
            headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            headerTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            headerTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

            if (isRtl) {
                LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                resetLp.rightMargin = dp(context, 8);
                headerRow.addView(resetBtn, resetLp);
                headerRow.addView(headerTv, headerLp);
            } else {
                LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                resetLp.leftMargin = dp(context, 8);
                headerRow.addView(headerTv, headerLp);
                headerRow.addView(resetBtn, resetLp);
            }
            sectionWrap.addView(headerRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // Mode selector row (first row -> no top divider)
        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.setPadding(dp(context, 16), dp(context, 13), dp(context, 16), dp(context, 13));
        modeRow.setMinimumHeight(dp(context, 52));
        modeRow.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout modeTextCol = buildTitleDescColumn(
                context, p, isRtl, Translator.get(Keys.LiquidGlass), Translator.get(Keys.LiquidGlass + "Desc"));
        final UiDesign.ValuePillBadge modePill = UiDesign.createExpandableValuePill(
                context, p, getModeLabel(LiquidGlass.getMode()), isRtl);
        LinearLayout.LayoutParams modeTextLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (isRtl) {
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pillLp.rightMargin = dp(context, 12);
            modeRow.addView(modePill.root, pillLp);
            modeRow.addView(modeTextCol, modeTextLp);
        } else {
            modeTextLp.rightMargin = dp(context, 12);
            modeRow.addView(modeTextCol, modeTextLp);
            modeRow.addView(modePill.root);
        }
        card.addView(modeRow);

        final String[] modeOptions = new String[]{
                Translator.get(Keys.LiquidGlassDefault),
                Translator.get(Keys.LiquidGlassOn),
                Translator.get(Keys.LiquidGlassOff),
                Translator.get(Keys.LiquidGlassNoBlur)
        };
        final UiDesign.ExpandableOptionTray modeTray = new UiDesign.ExpandableOptionTray(
                context, modeOptions, LiquidGlass.getMode(), p, isRtl, modePill.chevron);
        card.addView(modeTray, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Collapsible tuning container (visible when MODE_DEFAULT or MODE_ON)
        LinearLayout tuningBox = new LinearLayout(context);
        tuningBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(tuningBox);

        // Presets row
        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        LinearLayout presetRow = new LinearLayout(context);
        presetRow.setOrientation(LinearLayout.VERTICAL);
        presetRow.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 14));

        TextView presetTitle = new TextView(context);
        presetTitle.setText(Translator.get(Keys.LiquidGlassPreset));
        presetTitle.setTextColor(p.textPrimary);
        presetTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        presetTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        presetTitle.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        presetTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        presetRow.addView(presetTitle);

        LinearLayout chipsRow = new LinearLayout(context);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = dp(context, 10);
        presetRow.addView(chipsRow, chipsLp);

        final int[] presetIds = new int[]{
                LiquidGlass.PRESET_DEFAULT,
                LiquidGlass.PRESET_IOS26,
                LiquidGlass.PRESET_CRYSTAL,
                LiquidGlass.PRESET_SUBTLE
        };
        final String[] presetLabels = new String[]{
                Translator.get(Keys.LiquidGlassPresetDefault),
                Translator.get(Keys.LiquidGlassPresetIos),
                Translator.get(Keys.LiquidGlassPresetCrystal),
                Translator.get(Keys.LiquidGlassPresetSubtle)
        };
        final TextView[] presetChips = new TextView[presetIds.length];
        for (int i = 0; i < presetIds.length; i++) {
            TextView chip = new TextView(context);
            chip.setText(presetLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8));
            UiDesign.attachPressScale(chip);
            presetChips[i] = chip;

            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                if (isRtl) chipLp.rightMargin = dp(context, 8);
                else chipLp.leftMargin = dp(context, 8);
            }
            chipsRow.addView(chip, chipLp);
        }
        tuningBox.addView(presetRow);

        // Expand-to-all switch + 6 sliders
        final SliderSync[] sliderSyncs = new SliderSync[6];
        final Runnable[] refreshUiState = new Runnable[1];

        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        sliderSyncs[0] = addSliderRow(
                tuningBox, context, p, isRtl,
                Keys.LiquidGlassOpacity,
                LiquidGlass.OPACITY_MIN, LiquidGlass.OPACITY_MAX, 5,
                LiquidGlass::getOpacity, LiquidGlass::setOpacity,
                v -> v + "%", () -> refreshUiState[0].run());

        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        sliderSyncs[1] = addSliderRow(
                tuningBox, context, p, isRtl,
                Keys.LiquidGlassBubbleOpacity,
                LiquidGlass.BUBBLE_OPACITY_MIN, LiquidGlass.BUBBLE_OPACITY_MAX, 5,
                LiquidGlass::getBubbleOpacity, LiquidGlass::setBubbleOpacity,
                v -> v + "%", () -> refreshUiState[0].run());

        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        sliderSyncs[2] = addSliderRow(
                tuningBox, context, p, isRtl,
                Keys.LiquidGlassIntensity,
                LiquidGlass.INTENSITY_MIN, LiquidGlass.INTENSITY_MAX, 5,
                LiquidGlass::getIntensity, LiquidGlass::setIntensity,
                v -> v + "%", () -> refreshUiState[0].run());

        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        sliderSyncs[3] = addSliderRow(
                tuningBox, context, p, isRtl,
                Keys.LiquidGlassThickness,
                LiquidGlass.THICKNESS_MIN, LiquidGlass.THICKNESS_MAX, 5,
                LiquidGlass::getThickness, LiquidGlass::setThickness,
                v -> v + "%", () -> refreshUiState[0].run());

        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        sliderSyncs[4] = addSliderRow(
                tuningBox, context, p, isRtl,
                Keys.LiquidGlassRefractIndex,
                LiquidGlass.REFRACT_INDEX_MIN, LiquidGlass.REFRACT_INDEX_MAX, 5,
                LiquidGlass::getRefractIndex, LiquidGlass::setRefractIndex,
                v -> String.format(Locale.US, "%.2fx", v / 100f), () -> refreshUiState[0].run());

        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        sliderSyncs[5] = addSliderRow(
                tuningBox, context, p, isRtl,
                Keys.LiquidGlassChromatic,
                LiquidGlass.CHROMATIC_MIN, LiquidGlass.CHROMATIC_MAX, 5,
                LiquidGlass::getChromatic, LiquidGlass::setChromatic,
                v -> v + "%", () -> refreshUiState[0].run());

        // Expand to all surfaces switch row
        tuningBox.addView(createDivider(context, p, isRtl, dp(context, 16)));
        LinearLayout expandRow = new LinearLayout(context);
        expandRow.setOrientation(LinearLayout.HORIZONTAL);
        expandRow.setGravity(Gravity.CENTER_VERTICAL);
        expandRow.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14));
        expandRow.setMinimumHeight(dp(context, 56));
        expandRow.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout expandTextCol = buildTitleDescColumn(
                context, p, isRtl,
                Translator.get(Keys.LiquidGlassExpandAll),
                Translator.get(Keys.LiquidGlassExpandAllDesc));
        UiDesign.PillSwitchView expandSw = new UiDesign.PillSwitchView(context, LiquidGlass.isExpandAll(), p);
        LinearLayout.LayoutParams exTextLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams exSwLp = new LinearLayout.LayoutParams(dp(context, 48), dp(context, 28));
        if (isRtl) {
            exSwLp.rightMargin = dp(context, 14);
            expandRow.addView(expandSw, exSwLp);
            expandRow.addView(expandTextCol, exTextLp);
        } else {
            exTextLp.rightMargin = dp(context, 14);
            expandRow.addView(expandTextCol, exTextLp);
            expandRow.addView(expandSw, exSwLp);
        }
        tuningBox.addView(expandRow);

        refreshUiState[0] = () -> {
            int mode = LiquidGlass.getMode();
            modePill.label.setText(getModeLabel(mode));
            modeTray.setSelectedIndex(mode);
            boolean showTuning = mode == LiquidGlass.MODE_DEFAULT || mode == LiquidGlass.MODE_ON;
            tuningBox.setVisibility(showTuning ? View.VISIBLE : View.GONE);

            int activePreset = LiquidGlass.detectActivePreset();
            for (int i = 0; i < presetIds.length; i++) {
                stylePresetChip(context, p, presetChips[i], presetIds[i] == activePreset);
            }

            boolean isDefault = LiquidGlass.isDefaultTuning();
            resetBtn.setVisibility(isDefault ? View.GONE : View.VISIBLE);
        };

        for (int i = 0; i < presetIds.length; i++) {
            final int pid = presetIds[i];
            presetChips[i].setOnClickListener(v -> {
                LiquidGlass.applyPreset(pid);
                for (SliderSync s : sliderSyncs) s.syncFromPrefs();
                refreshUiState[0].run();
            });
        }

        expandRow.setOnClickListener(v -> {
            boolean next = !expandSw.isChecked();
            expandSw.setChecked(next, true);
            LiquidGlass.setExpandAll(next);
            refreshUiState[0].run();
        });

        resetBtn.setOnClickListener(v -> {
            LiquidGlass.resetTuning();
            for (SliderSync s : sliderSyncs) s.syncFromPrefs();
            expandSw.setChecked(false, true);
            refreshUiState[0].run();
        });

        modeRow.setOnClickListener(v -> modeTray.toggle());
        modeTray.setOnOptionSelectListener((which, commitAndCollapse) -> {
            LiquidGlass.setMode(which);
            refreshUiState[0].run();
            commitAndCollapse.run();
        });

        refreshUiState[0].run();
        sectionWrap.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return sectionWrap;
    }

    private static SliderSync addSliderRow(
            LinearLayout parent,
            Context context,
            UiDesign.Palette p,
            boolean isRtl,
            String key,
            int min,
            int max,
            int step,
            java.util.function.IntSupplier getter,
            IntSetter setter,
            ValueFormatter formatter,
            Runnable onPresetOrResetStateChanged) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 10));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout textCol = buildTitleDescColumn(
                context, p, isRtl, Translator.get(key), Translator.getOrDefault(key + "Desc", null));
        int current = getter.getAsInt();
        TextView valPill = buildAccentPill(context, p, formatter.format(current));

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (isRtl) {
            LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            valLp.rightMargin = dp(context, 12);
            topRow.addView(valPill, valLp);
            topRow.addView(textCol, textLp);
        } else {
            textLp.rightMargin = dp(context, 12);
            topRow.addView(textCol, textLp);
            topRow.addView(valPill);
        }
        row.addView(topRow);

        UiDesign.UiSliderView slider = new UiDesign.UiSliderView(
                context, p, min, max, step, current, isRtl);
        LinearLayout.LayoutParams sliderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 34));
        sliderLp.topMargin = dp(context, 4);
        row.addView(slider, sliderLp);

        final long[] lastCommitMs = {0L};
        slider.setOnValueChangeListener((value, fromUser, finished) -> {
            valPill.setText(formatter.format(value));
            long now = SystemClock.uptimeMillis();
            if (finished || (now - lastCommitMs[0]) >= 36L) {
                lastCommitMs[0] = now;
                setter.set(value);
                if (finished) {
                    onPresetOrResetStateChanged.run();
                }
            }
        });

        parent.addView(row);
        return () -> {
            int val = getter.getAsInt();
            slider.setValue(val);
            valPill.setText(formatter.format(val));
        };
    }

    private static void stylePresetChip(Context context, UiDesign.Palette p, TextView chip, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(context, 10));
        if (selected) {
            bg.setColor(p.accentSoft);
            bg.setStroke(Math.max(1, dp(context, 1.2f)), p.accentBlue);
            chip.setTextColor(p.accentBlue);
        } else {
            bg.setColor(p.pillFillTop);
            bg.setStroke(Math.max(1, dp(context, 0.7f)), p.divider);
            chip.setTextColor(p.textSecondary);
        }
        chip.setBackground(bg);
    }

    private static LinearLayout buildTitleDescColumn(
            Context context, UiDesign.Palette p, boolean isRtl, String title, String desc) {
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(title);
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        col.addView(titleTv);

        if (desc != null && !desc.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(desc);
            subTv.setTextColor(p.textSecondary);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            subTv.setLineSpacing(dp(context, 2f), 1.0f);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(context, 2f);
            col.addView(subTv, subLp);
        }
        return col;
    }

    private static TextView buildAccentPill(Context context, UiDesign.Palette p, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(p.accentBlue);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(p.accentSoft);
        pill.setCornerRadius(dp(context, 10));
        tv.setBackground(pill);
        tv.setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4));
        return tv;
    }

    private static TextView buildQuietResetAction(Context context, UiDesign.Palette p, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(context, 8)));
        tv.setPadding(dp(context, 8), dp(context, 2), dp(context, 8), dp(context, 2));
        return tv;
    }

    private static TextView buildGlassResetButton(Context context, UiDesign.Palette p, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setBackground(UiDesign.createPillDrawable(p, dp(context, 12)));
        tv.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(context, 12)));
        tv.setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4));
        return tv;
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

    private static String getModeLabel(int mode) {
        if (mode == LiquidGlass.MODE_ON) return Translator.get(Keys.LiquidGlassOn);
        if (mode == LiquidGlass.MODE_OFF) return Translator.get(Keys.LiquidGlassOff);
        if (mode == LiquidGlass.MODE_NO_BLUR) return Translator.get(Keys.LiquidGlassNoBlur);
        return Translator.get(Keys.LiquidGlassDefault);
    }

    private static int dp(Context context, float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
