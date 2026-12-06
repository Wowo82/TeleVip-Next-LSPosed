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
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.filters.MessageFilterConfig.FilterRule;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.WrapChipGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unified "Apply to" scope selector used by {@link MessageFilterSheet} across Global Settings,
 * in-chat rule management, and direct message-context filtering. Lets every rule target any combination
 * of chat categories ({@code Channels}, {@code Groups}, {@code Private Chats}) and/or one or more
 * specific chats chosen via an in-sheet searchable Telegram dialog picker.
 */
final class FilterScopePicker {

    private static final int[] CATEGORY_BITS = {
            MessageFilterConfig.SCOPE_CHANNELS,
            MessageFilterConfig.SCOPE_GROUPS,
            MessageFilterConfig.SCOPE_PRIVATE
    };

    final LinearLayout root;

    private final Activity activity;
    private final UiBottomSheet sheet;
    private final UiDesign.Palette p;
    private final Typeface mediumTf;
    private final boolean rtl;
    private final Runnable beforeOpenPicker;
    private final Runnable onChanged;

    private final TextView summaryTv;
    private final TextView[] categoryChips = new TextView[CATEGORY_BITS.length];
    private final WrapChipGroup chatsChipGroup;

    private int chatScopeMask;
    private final LinkedHashMap<Long, String> selectedChats = new LinkedHashMap<>();

    FilterScopePicker(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            int initialScopeMask,
            Map<Long, String> initialTargetChats,
            Runnable beforeOpenPicker,
            Runnable onChanged) {
        this.activity = activity;
        this.sheet = sheet;
        this.p = p;
        this.mediumTf = mediumTf;
        this.rtl = rtl;
        this.beforeOpenPicker = beforeOpenPicker;
        this.onChanged = onChanged;
        this.chatScopeMask = initialScopeMask & MessageFilterConfig.SCOPE_ALL;
        if (initialTargetChats != null) {
            for (Map.Entry<Long, String> e : initialTargetChats.entrySet()) {
                if (e.getKey() != null && e.getKey() != 0L) {
                    selectedChats.put(e.getKey(), resolveChatDisplayName(e.getKey(), e.getValue()));
                }
            }
        }

        this.root = new LinearLayout(activity);
        this.root.setOrientation(LinearLayout.VERTICAL);

        // Header row: "Apply to" + concise live summary
        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleTv = new TextView(activity);
        titleTv.setText(Translator.get(Keys.FilterScopeTitle));
        titleTv.setTextColor(p.textMuted);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        titleTv.setTypeface(mediumTf);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        this.summaryTv = new TextView(activity);
        this.summaryTv.setTextColor(p.accentBlue);
        this.summaryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        this.summaryTv.setTypeface(mediumTf);
        this.summaryTv.setSingleLine(true);
        this.summaryTv.setEllipsize(TextUtils.TruncateAt.END);
        this.summaryTv.setMaxWidth(dp(activity, 180));

        headerRow.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(summaryTv, wrapWrap());
        this.root.addView(headerRow, matchWrap());

        // Row 1: Chat category toggle chips (Channels / Groups / Private Chats)
        String[] catLabels = {
                Translator.get(Keys.FilterScopeChannels),
                Translator.get(Keys.FilterScopeGroups),
                Translator.get(Keys.FilterScopePrivate)
        };
        WrapChipGroup categoryGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
        for (int i = 0; i < CATEGORY_BITS.length; i++) {
            final int bit = CATEGORY_BITS[i];
            TextView chip = UiChatPickerPage.buildToggleChip(activity, p, mediumTf, catLabels[i]);
            chip.setOnClickListener(v -> {
                chatScopeMask ^= bit;
                render();
                if (this.onChanged != null) this.onChanged.run();
            });
            categoryChips[i] = chip;
            categoryGroup.addView(chip);
        }
        LinearLayout.LayoutParams catLp = matchWrap();
        catLp.topMargin = dp(activity, 8);
        this.root.addView(categoryGroup, catLp);

        // Row 2: Specific target chat chips + "+ Add chats…" button
        this.chatsChipGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
        LinearLayout.LayoutParams chatsLp = matchWrap();
        chatsLp.topMargin = dp(activity, 8);
        this.root.addView(this.chatsChipGroup, chatsLp);

        render();
    }

    boolean hasAnyTarget() {
        return (chatScopeMask & MessageFilterConfig.SCOPE_ALL) != 0 || !selectedChats.isEmpty();
    }

    void applyToRule(FilterRule rule) {
        if (rule == null) return;
        rule.includedChats = new ArrayList<>();
        for (Map.Entry<Long, String> e : selectedChats.entrySet()) {
            rule.addIncludedChat(e.getKey(), e.getValue());
        }
        rule.chatScopeMask = chatScopeMask & MessageFilterConfig.SCOPE_ALL;
    }

    private void render() {
        for (int i = 0; i < CATEGORY_BITS.length; i++) {
            UiChatPickerPage.styleToggleChip(activity, p, categoryChips[i], (chatScopeMask & CATEGORY_BITS[i]) != 0);
        }

        chatsChipGroup.removeAllViews();
        for (Map.Entry<Long, String> e : selectedChats.entrySet()) {
            final long did = e.getKey();
            final String title = e.getValue();
            chatsChipGroup.addView(buildRemovableChatChip(did, title));
        }
        chatsChipGroup.addView(buildAddChatChip());

        String summary = formatScopeSummary(chatScopeMask, selectedChats);
        if (summary.isEmpty()) {
            summaryTv.setVisibility(View.GONE);
        } else {
            summaryTv.setText(summary);
            summaryTv.setVisibility(View.VISIBLE);
        }
    }

    private View buildRemovableChatChip(long dialogId, String title) {
        LinearLayout chip = new LinearLayout(activity);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 8), dp(activity, 5));

        int r = Color.red(p.accentBlue);
        int g = Color.green(p.accentBlue);
        int b = Color.blue(p.accentBlue);
        float radius = dp(activity, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(radius);
        bg.setColor(Color.argb(p.light ? 24 : 40, r, g, b));
        bg.setStroke(dp(activity, 1), Color.argb(p.light ? 88 : 115, r, g, b));
        chip.setBackground(bg);
        chip.setForeground(UiDesign.createPillRippleOverlay(p.ripple, radius));
        UiDesign.attachPressScale(chip);

        TextView labelTv = new TextView(activity);
        labelTv.setText(truncate(title, 22));
        labelTv.setTextColor(p.accentBlue);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        labelTv.setTypeface(mediumTf);
        labelTv.setSingleLine(true);

        TextView removeTv = new TextView(activity);
        removeTv.setText("\u00D7");
        removeTv.setTextColor(Color.argb(p.light ? 190 : 210, r, g, b));
        removeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        removeTv.setTypeface(mediumTf);
        LinearLayout.LayoutParams xLp = wrapWrap();
        xLp.setMarginStart(dp(activity, 5));

        chip.addView(labelTv, wrapWrap());
        chip.addView(removeTv, xLp);
        chip.setOnClickListener(v -> {
            selectedChats.remove(dialogId);
            render();
            if (onChanged != null) onChanged.run();
        });
        return chip;
    }

    private View buildAddChatChip() {
        TextView btn = new TextView(activity);
        btn.setText("+ " + Translator.get(Keys.FilterAddChats));
        btn.setTextColor(p.accentBlue);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btn.setTypeface(mediumTf);
        btn.setSingleLine(true);
        btn.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));

        int r = Color.red(p.accentBlue);
        int g = Color.green(p.accentBlue);
        int b = Color.blue(p.accentBlue);
        float radius = dp(activity, 16);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(radius);
        bg.setColor(Color.argb(p.light ? 10 : 20, r, g, b));
        bg.setStroke(dp(activity, 1), Color.argb(p.light ? 105 : 130, r, g, b));
        btn.setBackground(bg);
        btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, radius));
        UiDesign.attachPressScale(btn);
        btn.setOnClickListener(v -> openChatPickerPage());
        return btn;
    }

    // -------------------------------------------------------------------------
    // In-Sheet Searchable Chat Picker Sub-Page
    // -------------------------------------------------------------------------

    private void openChatPickerPage() {
        if (beforeOpenPicker != null) beforeOpenPicker.run();
        UiChatPickerPage.open(
                activity,
                sheet,
                p,
                mediumTf,
                rtl,
                null,
                UiChatPickerPage.forMap(selectedChats),
                () -> {
                    render();
                    if (onChanged != null) onChanged.run();
                });
    }

    // -------------------------------------------------------------------------
    // Shared Scope Summary Formatting (used by FilterScopePicker & Rule List)
    // -------------------------------------------------------------------------

    static String formatScopeSummary(FilterRule rule) {
        if (rule == null) return "";
        int mask = rule.getEffectiveChatScopeMask();
        LinkedHashMap<Long, String> chats = new LinkedHashMap<>();
        for (MessageFilterConfig.ChatRef c : rule.getIncludedChats()) {
            chats.put(c.id, resolveChatDisplayName(c.id, c.title));
        }
        return formatScopeSummary(mask, chats);
    }

    static String formatScopeSummary(int mask, Map<Long, String> targetChats) {
        int m = mask & MessageFilterConfig.SCOPE_ALL;
        String catSummary = "";
        if (m == MessageFilterConfig.SCOPE_ALL) {
            catSummary = Translator.get(Keys.FilterScopeAllChats);
        } else if (m != 0) {
            List<String> parts = new ArrayList<>();
            if ((m & MessageFilterConfig.SCOPE_CHANNELS) != 0) parts.add(Translator.get(Keys.FilterScopeChannels));
            if ((m & MessageFilterConfig.SCOPE_GROUPS) != 0) parts.add(Translator.get(Keys.FilterScopeGroups));
            if ((m & MessageFilterConfig.SCOPE_PRIVATE) != 0) parts.add(Translator.get(Keys.FilterScopePrivate));
            catSummary = TextUtils.join(", ", parts);
        }

        int chatCount = targetChats != null ? targetChats.size() : 0;
        if (chatCount == 0) {
            return catSummary;
        }
        if (!catSummary.isEmpty()) {
            if (chatCount == 1) {
                String first = targetChats.values().iterator().next();
                return catSummary + " + " + truncate(first, 18);
            }
            return catSummary + " +" + chatCount;
        }
        List<String> names = new ArrayList<>();
        for (String name : targetChats.values()) {
            names.add(truncate(name, 20));
            if (names.size() >= 2) break;
        }
        String joined = TextUtils.join(", ", names);
        if (chatCount > 2) {
            return joined + " (+" + (chatCount - 2) + ")";
        }
        return joined;
    }

    static String resolveChatDisplayName(long dialogId, String fallbackTitle) {
        return UiChatPickerPage.resolveChatDisplayName(dialogId, fallbackTitle);
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen - 1) + "\u2026" : t;
    }

    private static int dp(Context ctx, float dp) {
        return CreditsSheet.dp(ctx, dp);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
