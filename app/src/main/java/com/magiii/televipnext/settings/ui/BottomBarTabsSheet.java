package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.ui.BottomBarTabsConfig;
import com.magiii.televipnext.features.ui.EnableNewsFeed;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.util.ArrayList;
import java.util.List;

/**
 * Bottom sheet for managing each bottom navigation bar slot (Contacts/News, Settings/Calls,
 * Profile) with a live visual bar preview and instant updates on Telegram 13.4+.
 */
final class BottomBarTabsSheet {

    @FunctionalInterface
    private interface IntGetter {
        int get();
    }

    @FunctionalInterface
    private interface IntSetter {
        void set(int value);
    }

    private BottomBarTabsSheet() {}

    static void show(Context ctx, UiDesign.Palette p, Runnable onChanged) {
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            boolean newsSupported = EnableNewsFeed.isSupported();
            boolean callsTabSupported = EnableNewsFeed.isCallsTabSupported();

            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.HideBottomBarTabs), 0.88f, 680);
            LinearLayout content = sheet.content;

            // 1. Live Preview Card
            LinearLayout previewCard = new LinearLayout(activity);
            previewCard.setOrientation(LinearLayout.VERTICAL);
            previewCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            previewCard.setClipToOutline(true);
            previewCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.BottomTabsPreview),
                    Color.rgb(42, 196, 155), UiDesign.ICON_UI));

            LinearLayout previewShell = new LinearLayout(activity);
            previewShell.setOrientation(LinearLayout.VERTICAL);
            previewShell.setGravity(Gravity.CENTER);
            previewShell.setPadding(CreditsSheet.dp(activity, 12), CreditsSheet.dp(activity, 12),
                    CreditsSheet.dp(activity, 12), CreditsSheet.dp(activity, 12));
            GradientDrawable shellBg = new GradientDrawable();
            shellBg.setCornerRadius(CreditsSheet.dp(activity, 16));
            shellBg.setColor(p.light ? Color.argb(22, 20, 40, 80) : Color.argb(54, 0, 0, 0));
            previewShell.setBackground(shellBg);

            LinearLayout barPill = new LinearLayout(activity);
            barPill.setOrientation(LinearLayout.HORIZONTAL);
            barPill.setGravity(Gravity.CENTER);
            barPill.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            barPill.setPadding(CreditsSheet.dp(activity, 6), CreditsSheet.dp(activity, 6),
                    CreditsSheet.dp(activity, 6), CreditsSheet.dp(activity, 6));
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(CreditsSheet.dp(activity, 22));
            pillBg.setColor(p.light ? Color.argb(235, 255, 255, 255) : Color.argb(235, 30, 34, 44));
            pillBg.setStroke(Math.max(1, CreditsSheet.dp(activity, 0.8f)),
                    Color.argb(p.light ? 30 : 48,
                            Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)));
            barPill.setBackground(pillBg);

            previewShell.addView(barPill, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView hiddenBannerTv = new TextView(activity);
            hiddenBannerTv.setText(Translator.get(Keys.BottomTabsBarHiddenHint));
            hiddenBannerTv.setTextColor(p.textSecondary);
            hiddenBannerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            hiddenBannerTv.setTypeface(mediumTf);
            hiddenBannerTv.setGravity(Gravity.CENTER);
            hiddenBannerTv.setPadding(CreditsSheet.dp(activity, 8), CreditsSheet.dp(activity, 8),
                    CreditsSheet.dp(activity, 8), CreditsSheet.dp(activity, 8));
            previewShell.addView(hiddenBannerTv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams shellLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            shellLp.setMargins(CreditsSheet.dp(activity, 14), 0,
                    CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 10));
            previewCard.addView(previewShell, shellLp);

            TextView hintTv = new TextView(activity);
            hintTv.setText(Translator.get(
                    (newsSupported || callsTabSupported) ? Keys.BottomTabsHint : (Keys.HideBottomBarTabs + "Desc")));
            hintTv.setTextColor(p.textSecondary);
            hintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            hintTv.setLineSpacing(CreditsSheet.dp(activity, 2f), 1.0f);
            hintTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            hintTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hintLp.setMargins(CreditsSheet.dp(activity, 16), 0,
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 12));
            previewCard.addView(hintTv, hintLp);
            content.addView(previewCard);

            // 2. Per-Slot Configuration Card
            LinearLayout slotsCard = new LinearLayout(activity);
            slotsCard.setOrientation(LinearLayout.VERTICAL);
            slotsCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            slotsCard.setClipToOutline(true);
            slotsCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.BottomTabsSlots),
                    Color.rgb(42, 133, 255), UiDesign.ICON_UI));

            final List<Runnable> syncTasks = new ArrayList<>();
            final TextView resetTv = new TextView(activity);
            final LinearLayout resetRow = new LinearLayout(activity);

            Runnable renderUi = () -> {
                for (Runnable r : syncTasks) {
                    r.run();
                }
                BottomBarTabsConfig.Config cfg = BottomBarTabsConfig.load();
                renderPreview(activity, p, mediumTf, barPill, hiddenBannerTv,
                        cfg, newsSupported, callsTabSupported);
                boolean customized = cfg.isCustomized();
                resetTv.setTextColor(customized ? p.accentBlue : p.textMuted);
                resetRow.setEnabled(customized);
                resetRow.setClickable(customized);
                resetRow.setAlpha(customized ? 1.0f : 0.55f);
            };

            Runnable refreshAll = () -> {
                renderUi.run();
                if (onChanged != null) {
                    onChanged.run();
                }
            };

            slotsCard.addView(CreditsSheet.createDivider(activity, p));
            if (newsSupported) {
                syncTasks.add(buildChipRow(
                        activity, p, mediumTf, rtl, slotsCard,
                        Translator.get(Keys.BottomTabsSlot2),
                        new String[]{
                                Translator.get(Keys.BottomTabsAuto),
                                Translator.get(Keys.HideBottomTabContacts),
                                Translator.get(Keys.BottomTabsNews),
                                Translator.get(Keys.BottomTabsHide)
                        },
                        new int[]{
                                BottomBarTabsConfig.SLOT2_AUTO,
                                BottomBarTabsConfig.SLOT2_CONTACTS,
                                BottomBarTabsConfig.SLOT2_NEWS,
                                BottomBarTabsConfig.SLOT2_HIDE
                        },
                        BottomBarTabsConfig::getSlot2Mode,
                        BottomBarTabsConfig::setSlot2Mode,
                        refreshAll));
            } else {
                syncTasks.add(buildChipRow(
                        activity, p, mediumTf, rtl, slotsCard,
                        Translator.get(Keys.BottomTabsSlot2),
                        new String[]{
                                Translator.get(Keys.BottomTabsShow),
                                Translator.get(Keys.BottomTabsHide)
                        },
                        new int[]{
                                BottomBarTabsConfig.SLOT2_AUTO,
                                BottomBarTabsConfig.SLOT2_HIDE
                        },
                        () -> BottomBarTabsConfig.isSlot2Hidden()
                                ? BottomBarTabsConfig.SLOT2_HIDE
                                : BottomBarTabsConfig.SLOT2_AUTO,
                        BottomBarTabsConfig::setSlot2Mode,
                        refreshAll));
            }

            slotsCard.addView(CreditsSheet.createDivider(activity, p));
            if (callsTabSupported) {
                syncTasks.add(buildChipRow(
                        activity, p, mediumTf, rtl, slotsCard,
                        Translator.get(Keys.BottomTabsSlot3),
                        new String[]{
                                Translator.get(Keys.BottomTabsAuto),
                                Translator.get(Keys.BottomTabsSettings),
                                Translator.get(Keys.BottomTabsCalls),
                                Translator.get(Keys.BottomTabsHide)
                        },
                        new int[]{
                                BottomBarTabsConfig.SLOT3_AUTO,
                                BottomBarTabsConfig.SLOT3_SETTINGS,
                                BottomBarTabsConfig.SLOT3_CALLS,
                                BottomBarTabsConfig.SLOT3_HIDE
                        },
                        BottomBarTabsConfig::getSlot3Mode,
                        BottomBarTabsConfig::setSlot3Mode,
                        refreshAll));
            } else {
                syncTasks.add(buildChipRow(
                        activity, p, mediumTf, rtl, slotsCard,
                        Translator.get(Keys.BottomTabsSlot3),
                        new String[]{
                                Translator.get(Keys.BottomTabsShow),
                                Translator.get(Keys.BottomTabsHide)
                        },
                        new int[]{
                                BottomBarTabsConfig.SLOT3_AUTO,
                                BottomBarTabsConfig.SLOT3_HIDE
                        },
                        () -> BottomBarTabsConfig.isSlot3Hidden()
                                ? BottomBarTabsConfig.SLOT3_HIDE
                                : BottomBarTabsConfig.SLOT3_AUTO,
                        BottomBarTabsConfig::setSlot3Mode,
                        refreshAll));
            }

            slotsCard.addView(CreditsSheet.createDivider(activity, p));
            syncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, slotsCard,
                    Translator.get(Keys.BottomTabsSlot4),
                    new String[]{
                            Translator.get(Keys.BottomTabsShow),
                            Translator.get(Keys.BottomTabsHide)
                    },
                    new int[]{0, 1},
                    () -> BottomBarTabsConfig.isProfileHidden() ? 1 : 0,
                    v -> BottomBarTabsConfig.setProfileHidden(v == 1),
                    refreshAll));

            slotsCard.addView(CreditsSheet.createDivider(activity, p));
            resetRow.setOrientation(LinearLayout.HORIZONTAL);
            resetRow.setGravity(Gravity.CENTER);
            resetRow.setMinimumHeight(CreditsSheet.dp(activity, 46));
            resetRow.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 10),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 10));
            resetRow.setBackground(UiDesign.createRowRipple(p.ripple));
            resetTv.setText(Translator.get(Keys.BottomTabsReset));
            resetTv.setTypeface(mediumTf);
            resetTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            resetRow.addView(resetTv);
            resetRow.setOnClickListener(v -> {
                if (!BottomBarTabsConfig.isCustomized()) return;
                BottomBarTabsConfig.resetToDefaults();
                refreshAll.run();
            });
            slotsCard.addView(resetRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams slotsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slotsLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(slotsCard, slotsLp);

            renderUi.run();
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void renderPreview(
            Context ctx,
            UiDesign.Palette p,
            Typeface mediumTf,
            LinearLayout barPill,
            TextView hiddenBannerTv,
            BottomBarTabsConfig.Config cfg,
            boolean newsSupported,
            boolean callsTabSupported) {
        if (cfg.isHideEntireBar()) {
            barPill.setVisibility(View.GONE);
            hiddenBannerTv.setVisibility(View.VISIBLE);
            return;
        }
        barPill.setVisibility(View.VISIBLE);
        hiddenBannerTv.setVisibility(View.GONE);
        barPill.removeAllViews();

        List<PreviewTab> tabs = new ArrayList<>(4);
        PreviewTab chatsTab = new PreviewTab(Translator.get(Keys.BottomTabsChats), true);
        PreviewTab slot2Tab = resolveSlot2Preview(cfg.slot2Mode, newsSupported);
        PreviewTab slot3Tab = resolveSlot3Preview(cfg.slot3Mode, callsTabSupported);
        PreviewTab profileTab = cfg.isSlot4Hidden()
                ? null : new PreviewTab(Translator.get(Keys.HideBottomTabProfile), false);

        if (newsSupported && cfg.slot2Mode == BottomBarTabsConfig.SLOT2_NEWS) {
            if (slot2Tab != null) tabs.add(slot2Tab);
            tabs.add(chatsTab);
        } else {
            tabs.add(chatsTab);
            if (slot2Tab != null) tabs.add(slot2Tab);
        }
        if (slot3Tab != null) tabs.add(slot3Tab);
        if (profileTab != null) tabs.add(profileTab);

        for (PreviewTab tab : tabs) {
            TextView itemTv = new TextView(ctx);
            itemTv.setText(tab.label);
            itemTv.setTypeface(mediumTf);
            itemTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            itemTv.setSingleLine(true);
            itemTv.setEllipsize(TextUtils.TruncateAt.END);
            itemTv.setGravity(Gravity.CENTER);
            itemTv.setPadding(CreditsSheet.dp(ctx, 6), CreditsSheet.dp(ctx, 7),
                    CreditsSheet.dp(ctx, 6), CreditsSheet.dp(ctx, 7));

            if (tab.selected) {
                GradientDrawable activeBg = new GradientDrawable();
                activeBg.setCornerRadius(CreditsSheet.dp(ctx, 16));
                activeBg.setColor(p.accentSoft);
                itemTv.setBackground(activeBg);
                itemTv.setTextColor(p.accentBlue);
            } else {
                itemTv.setTextColor(p.textPrimary);
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            barPill.addView(itemTv, lp);
        }
    }

    private static PreviewTab resolveSlot2Preview(int slot2Mode, boolean newsSupported) {
        if (slot2Mode == BottomBarTabsConfig.SLOT2_HIDE) return null;
        if (newsSupported && slot2Mode == BottomBarTabsConfig.SLOT2_NEWS) {
            return new PreviewTab(Translator.get(Keys.BottomTabsNews), false);
        }
        if (newsSupported && slot2Mode == BottomBarTabsConfig.SLOT2_AUTO) {
            return new PreviewTab(Translator.get(Keys.HideBottomTabContacts) + "*", false);
        }
        return new PreviewTab(Translator.get(Keys.HideBottomTabContacts), false);
    }

    private static PreviewTab resolveSlot3Preview(int slot3Mode, boolean callsTabSupported) {
        if (slot3Mode == BottomBarTabsConfig.SLOT3_HIDE) return null;
        if (callsTabSupported && slot3Mode == BottomBarTabsConfig.SLOT3_CALLS) {
            return new PreviewTab(Translator.get(Keys.BottomTabsCalls), false);
        }
        if (callsTabSupported && slot3Mode == BottomBarTabsConfig.SLOT3_AUTO) {
            return new PreviewTab(Translator.get(Keys.BottomTabsSettings) + "*", false);
        }
        return new PreviewTab(Translator.get(Keys.BottomTabsSettings), false);
    }

    private static final class PreviewTab {
        final String label;
        final boolean selected;

        PreviewTab(String label, boolean selected) {
            this.label = label;
            this.selected = selected;
        }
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
