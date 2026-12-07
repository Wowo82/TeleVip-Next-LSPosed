package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.features.messages.DeletedBadgeRenderer;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.messages.MessageTimeModifier;
import com.magiii.televipnext.features.messages.ShowDeletedMessages;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.WrapChipGroup;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.UserConfig;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Focused settings bottom sheet for the Show Deleted Messages suite:
 * master &amp; scope switches (Private/Groups/Channels), live bubble preview with composable
 * vector badge components &amp; color swatches, Vault archiving toggles, ignore bots/own,
 * excluded chats picker, and a direct shortcut to the centralized {@link VaultSheet}.
 */
public final class DeletedMessagesSheet {

    private static final int VAULT_BADGE_COLOR = 0xFF7C4DFF;

    private DeletedMessagesSheet() {}

    public static void show(Context ctx, UiDesign.Palette palette, Runnable onChanged) {
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            final UiDesign.Palette p = palette != null ? palette : UiDesign.Palette.of(Theme.isLight());
            final Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            final boolean rtl = Translator.isRtl();
            final int account = UserConfig.getSelectedAccount();
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            final AtomicBoolean dismissed = new AtomicBoolean(false);

            final UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.ShowDeletedMessages), null, 0.90f, 760);
            sheet.enableKeyboardInsets();
            final LinearLayout content = sheet.content;
            final Runnable notifyChanged = () -> {
                if (onChanged != null) onChanged.run();
            };

            // 0. Master & Scope Controls Card (Private Chats / Groups / Channels)
            LinearLayout scopeCard = createCard(activity, p);
            final ConfigItem[] scopeItems = {
                    ConfigManager.showDeletedPrivate,
                    ConfigManager.showDeletedGroups,
                    ConfigManager.showDeletedChannels
            };
            final String[] scopeKeys = {
                    Keys.ShowDeletedPrivate,
                    Keys.ShowDeletedGroups,
                    Keys.ShowDeletedChannels
            };
            final UiDesign.PillSwitchView[] scopeSwitches = new UiDesign.PillSwitchView[3];
            final UiDesign.PillSwitchView[] masterSwitchHolder = new UiDesign.PillSwitchView[1];

            final Runnable syncScopeStates = () -> {
                boolean anyOn = false;
                for (int i = 0; i < scopeItems.length; i++) {
                    boolean enabled = scopeItems[i] != null && scopeItems[i].isEnable();
                    if (enabled) anyOn = true;
                    if (scopeSwitches[i] != null) scopeSwitches[i].setChecked(enabled, true);
                }
                if (masterSwitchHolder[0] != null) masterSwitchHolder[0].setChecked(anyOn, true);
                if (ConfigManager.showDeletedMessages != null) {
                    ConfigManager.showDeletedMessages.setEnable(anyOn);
                }
                if (anyOn) {
                    ShowDeletedMessages.init();
                }
                notifyChanged.run();
            };

            LinearLayout masterRow = new LinearLayout(activity);
            masterRow.setOrientation(LinearLayout.HORIZONTAL);
            masterRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            masterRow.setGravity(Gravity.CENTER_VERTICAL);
            masterRow.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
            masterRow.setBackground(UiDesign.createRowRipple(p.ripple));

            LinearLayout mTextCol = new LinearLayout(activity);
            mTextCol.setOrientation(LinearLayout.VERTICAL);
            TextView mTitle = new TextView(activity);
            mTitle.setText(Translator.get(Keys.ShowDeletedMessages));
            mTitle.setTextColor(p.textPrimary);
            mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            mTitle.setTypeface(mediumTf);
            mTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            mTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            mTextCol.addView(mTitle, matchWrap());

            String mDescStr = Translator.getOrDefault(Keys.ShowDeletedMessages + "Desc", "");
            if (!TextUtils.isEmpty(mDescStr)) {
                TextView mSub = new TextView(activity);
                mSub.setText(mDescStr);
                mSub.setTextColor(p.textSecondary);
                mSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                mSub.setLineSpacing(dp(activity, 1.5f), 1f);
                mSub.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                mSub.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                LinearLayout.LayoutParams msLp = matchWrap();
                msLp.topMargin = dp(activity, 2);
                mTextCol.addView(mSub, msLp);
            }

            UiDesign.PillSwitchView masterSw = new UiDesign.PillSwitchView(
                    activity, ConfigManager.isShowDeletedAnyEnabled(), p);
            masterSwitchHolder[0] = masterSw;
            LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams mSwLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
            if (rtl) {
                mSwLp.rightMargin = dp(activity, 12);
                masterRow.addView(masterSw, mSwLp);
                masterRow.addView(mTextCol, mtLp);
            } else {
                mtLp.rightMargin = dp(activity, 12);
                masterRow.addView(mTextCol, mtLp);
                masterRow.addView(masterSw, mSwLp);
            }
            masterRow.setOnClickListener(v -> {
                boolean next = !ConfigManager.isShowDeletedAnyEnabled();
                for (int i = 0; i < scopeItems.length; i++) {
                    boolean val = next && (i != 2);
                    ConfigPreferences.putBoolean(scopeKeys[i], val);
                    if (scopeItems[i] != null) scopeItems[i].setEnable(val);
                }
                syncScopeStates.run();
            });
            scopeCard.addView(masterRow, matchWrap());

            for (int i = 0; i < scopeKeys.length; i++) {
                scopeCard.addView(CreditsSheet.createDivider(activity, p));
                final int idx = i;
                LinearLayout sRow = new LinearLayout(activity);
                sRow.setOrientation(LinearLayout.HORIZONTAL);
                sRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                sRow.setGravity(Gravity.CENTER_VERTICAL);
                sRow.setPadding(dp(activity, 20), dp(activity, 11), dp(activity, 16), dp(activity, 11));
                sRow.setBackground(UiDesign.createRowRipple(p.ripple));

                TextView sTitle = new TextView(activity);
                sTitle.setText(Translator.get(scopeKeys[idx]));
                sTitle.setTextColor(p.textPrimary);
                sTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                sTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                sTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

                boolean initOn = scopeItems[idx] != null && scopeItems[idx].isEnable();
                UiDesign.PillSwitchView sSw = new UiDesign.PillSwitchView(activity, initOn, p);
                scopeSwitches[idx] = sSw;

                LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams sSwLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
                if (rtl) {
                    sSwLp.rightMargin = dp(activity, 12);
                    sRow.addView(sSw, sSwLp);
                    sRow.addView(sTitle, stLp);
                } else {
                    stLp.rightMargin = dp(activity, 12);
                    sRow.addView(sTitle, stLp);
                    sRow.addView(sSw, sSwLp);
                }
                sRow.setOnClickListener(v -> {
                    boolean cur = scopeItems[idx] != null && scopeItems[idx].isEnable();
                    boolean next = !cur;
                    ConfigPreferences.putBoolean(scopeKeys[idx], next);
                    if (scopeItems[idx] != null) scopeItems[idx].setEnable(next);
                    syncScopeStates.run();
                });
                scopeCard.addView(sRow, matchWrap());
            }
            content.addView(scopeCard, matchWrap());

            // 1. Live Badge Preview + Style + Color Card
            LinearLayout styleCard = createCard(activity, p);
            styleCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
            LinearLayout.LayoutParams scCardLp = matchWrap();
            scCardLp.topMargin = dp(activity, 12);

            styleCard.addView(createSectionCaption(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedBadgePreview)), matchWrap());

            LinearLayout bubble = new LinearLayout(activity);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 8));
            GradientDrawable bubbleBg = new GradientDrawable();
            bubbleBg.setColor(p.light ? Color.argb(26, 28, 128, 232) : Color.argb(38, 88, 178, 255));
            bubbleBg.setCornerRadius(dp(activity, 14));
            bubble.setBackground(bubbleBg);
            LinearLayout.LayoutParams bubLp = matchWrap();
            bubLp.topMargin = dp(activity, 8);

            TextView sampleText = new TextView(activity);
            sampleText.setText(Translator.get(Keys.CopyAttrSampleMessage));
            sampleText.setTextColor(p.textPrimary);
            sampleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            sampleText.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sampleText.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            bubble.addView(sampleText, matchWrap());

            final TextView previewTimeTv = new TextView(activity);
            previewTimeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            previewTimeTv.setTypeface(mediumTf);
            previewTimeTv.setGravity(Gravity.END);
            LinearLayout.LayoutParams ptLp = matchWrap();
            ptLp.topMargin = dp(activity, 4);
            bubble.addView(previewTimeTv, ptLp);
            styleCard.addView(bubble, bubLp);

            TextView partsLbl = createSectionCaption(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedBadgeComponents));
            LinearLayout.LayoutParams slLp = matchWrap();
            slLp.topMargin = dp(activity, 14);
            styleCard.addView(partsLbl, slLp);

            final LinearLayout partsList = new LinearLayout(activity);
            partsList.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable partsBoxBg = new GradientDrawable();
            partsBoxBg.setCornerRadius(dp(activity, 14));
            partsBoxBg.setColor(p.light ? Color.argb(12, 15, 23, 42) : Color.argb(20, 255, 255, 255));
            partsBoxBg.setStroke(Math.max(1, dp(activity, 0.75f)), p.divider);
            partsList.setBackground(partsBoxBg);
            partsList.setClipToOutline(true);
            LinearLayout.LayoutParams sgLp = matchWrap();
            sgLp.topMargin = dp(activity, 8);
            styleCard.addView(partsList, sgLp);

            TextView colorLbl = createSectionCaption(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedBadgeColor));
            LinearLayout.LayoutParams clLp = matchWrap();
            clLp.topMargin = dp(activity, 14);
            styleCard.addView(colorLbl, clLp);

            final LinearLayout colorRow = new LinearLayout(activity);
            colorRow.setOrientation(LinearLayout.HORIZONTAL);
            colorRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            colorRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams crLp = matchWrap();
            crLp.topMargin = dp(activity, 8);
            styleCard.addView(colorRow, crLp);

            final long sampleDeletedAt = System.currentTimeMillis();
            final String sampleTimeHhmm = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(sampleDeletedAt));
            final String deletedWord = Translator.get(Keys.Deleted);

            final int[] partBits = {
                    DeletedMessagesConfig.PART_ICON,
                    DeletedMessagesConfig.PART_TEXT,
                    DeletedMessagesConfig.PART_TIME
            };
            final String[] partLabels = {
                    Translator.get(Keys.DeletedPartIcon),
                    Translator.get(Keys.DeletedPartText),
                    Translator.get(Keys.DeletedPartTime)
            };
            final UiDesign.PillSwitchView[] partSwitches = new UiDesign.PillSwitchView[3];
            final TextView[] partPreviewPills = new TextView[3];
            final Runnable[] renderBadgeControls = new Runnable[1];

            for (int i = 0; i < partBits.length; i++) {
                if (i > 0) partsList.addView(CreditsSheet.createDivider(activity, p));
                final int idx = i;
                final int bit = partBits[i];

                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));
                row.setBackground(UiDesign.createRowRipple(p.ripple));

                TextView miniPill = new TextView(activity);
                miniPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                miniPill.setTypeface(mediumTf);
                miniPill.setSingleLine(true);
                miniPill.setGravity(Gravity.CENTER);
                miniPill.setMinWidth(dp(activity, 58));
                miniPill.setMinHeight(dp(activity, 26));
                miniPill.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4));
                GradientDrawable mpBg = new GradientDrawable();
                mpBg.setCornerRadius(dp(activity, 8));
                mpBg.setColor(p.light ? Color.argb(235, 255, 255, 255) : Color.argb(190, 22, 30, 42));
                miniPill.setBackground(mpBg);
                partPreviewPills[idx] = miniPill;

                TextView titleTv = new TextView(activity);
                titleTv.setText(partLabels[idx]);
                titleTv.setTextColor(p.textPrimary);
                titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                titleTv.setTypeface(mediumTf);
                titleTv.setSingleLine(true);
                titleTv.setEllipsize(TextUtils.TruncateAt.END);
                titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

                UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(
                        activity, DeletedMessagesConfig.isBadgePartEnabled(bit), p);
                partSwitches[idx] = sw;

                LinearLayout.LayoutParams mpLp = wrapWrap();
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
                if (rtl) {
                    swLp.rightMargin = dp(activity, 12);
                    mpLp.leftMargin = dp(activity, 10);
                    row.addView(sw, swLp);
                    row.addView(titleTv, tLp);
                    row.addView(miniPill, mpLp);
                } else {
                    mpLp.rightMargin = dp(activity, 10);
                    tLp.rightMargin = dp(activity, 12);
                    row.addView(miniPill, mpLp);
                    row.addView(titleTv, tLp);
                    row.addView(sw, swLp);
                }

                row.setOnClickListener(v -> {
                    boolean currentlyOn = DeletedMessagesConfig.isBadgePartEnabled(bit);
                    boolean changed = DeletedMessagesConfig.setBadgePartEnabled(bit, !currentlyOn);
                    if (!changed) {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        return;
                    }
                    sw.setChecked(!currentlyOn, true);
                    MessageTimeModifier.refreshAllVisibleDeletedCells();
                    if (renderBadgeControls[0] != null) renderBadgeControls[0].run();
                });
                partsList.addView(row, matchWrap());
            }

            renderBadgeControls[0] = () -> {
                int curParts = DeletedMessagesConfig.getBadgeParts();
                int curColorIdx = DeletedMessagesConfig.getColorPreset();
                int curColor = DeletedMessagesConfig.resolveBadgeColor(curColorIdx);
                boolean highlightOn = DeletedMessagesConfig.isHighlightBubble();

                if (highlightOn) {
                    bubbleBg.setColor((curColor & 0x00FFFFFF) | (p.light ? 0x1A000000 : 0x26000000));
                    bubbleBg.setStroke(Math.max(1, dp(activity, 1.3f)),
                            (curColor & 0x00FFFFFF) | (p.light ? 0x62000000 : 0x7A000000));
                } else {
                    bubbleBg.setColor(p.light ? Color.argb(26, 28, 128, 232) : Color.argb(38, 88, 178, 255));
                    bubbleBg.setStroke(0, Color.TRANSPARENT);
                }

                SpannableStringBuilder previewSsb = DeletedBadgeRenderer.buildBadgeSpannable(
                        deletedWord, curParts, sampleDeletedAt, curColor);
                int timeStart = previewSsb.length();
                previewSsb.append("  14:32");
                previewSsb.setSpan(new ForegroundColorSpan(p.textSecondary),
                        timeStart, previewSsb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                previewTimeTv.setText(previewSsb);

                boolean singleActive = Integer.bitCount(curParts) <= 1;
                for (int i = 0; i < partBits.length; i++) {
                    boolean on = DeletedMessagesConfig.hasBadgePart(curParts, partBits[i]);
                    partSwitches[i].setChecked(on, false);
                    partSwitches[i].setAlpha(on && singleActive ? 0.65f : 1f);

                    int pillColor = on ? curColor : p.textMuted;
                    if (partBits[i] == DeletedMessagesConfig.PART_ICON) {
                        partPreviewPills[i].setText(DeletedBadgeRenderer.buildBadgeSpannable(
                                deletedWord, DeletedMessagesConfig.PART_ICON, sampleDeletedAt, pillColor));
                    } else if (partBits[i] == DeletedMessagesConfig.PART_TEXT) {
                        partPreviewPills[i].setText(deletedWord);
                        partPreviewPills[i].setTextColor(pillColor);
                    } else {
                        partPreviewPills[i].setText(sampleTimeHhmm);
                        partPreviewPills[i].setTextColor(pillColor);
                    }
                }

                colorRow.removeAllViews();
                for (int i = 0; i < DeletedMessagesConfig.COLOR_PRESETS.length; i++) {
                    final int idx = i;
                    int swatchColor = DeletedMessagesConfig.COLOR_PRESETS[i];
                    boolean selected = (idx == curColorIdx);
                    View swatch = createColorSwatch(activity, swatchColor, selected, () -> {
                        DeletedMessagesConfig.setColorPreset(idx);
                        MessageTimeModifier.refreshAllVisibleDeletedCells();
                        renderBadgeControls[0].run();
                    });
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 36));
                    dLp.setMarginEnd(dp(activity, 10));
                    colorRow.addView(swatch, dLp);
                }
            };
            renderBadgeControls[0].run();

            View hlDiv = new View(activity);
            hlDiv.setBackgroundColor(p.divider);
            LinearLayout.LayoutParams hlDivLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 0.75f)));
            hlDivLp.topMargin = dp(activity, 14);
            styleCard.addView(hlDiv, hlDivLp);

            View hlRow = buildSwitchRow(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedHighlightBubble),
                    Translator.get(Keys.DeletedHighlightBubbleDesc),
                    DeletedMessagesConfig.isHighlightBubble(),
                    val -> {
                        DeletedMessagesConfig.setHighlightBubble(val);
                        renderBadgeControls[0].run();
                        MessageTimeModifier.refreshAllVisibleDeletedCells();
                    });
            hlRow.setPadding(0, dp(activity, 12), 0, dp(activity, 2));
            styleCard.addView(hlRow, matchWrap());
            content.addView(styleCard, scCardLp);

            // 2. Behavior Toggles Card
            LinearLayout behaviorCard = createCard(activity, p);
            LinearLayout.LayoutParams behLp = matchWrap();
            behLp.topMargin = dp(activity, 12);

            behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedArchiveToggle),
                    Translator.get(Keys.DeletedArchiveToggleDesc),
                    DeletedMessagesConfig.isArchiveEnabled(),
                    DeletedMessagesConfig::setArchiveEnabled));
            behaviorCard.addView(CreditsSheet.createDivider(activity, p));

            behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedSaveMedia),
                    Translator.get(Keys.DeletedSaveMediaDesc),
                    DeletedMessagesConfig.isSaveMediaFiles(),
                    DeletedMessagesConfig::setSaveMediaFiles));
            behaviorCard.addView(CreditsSheet.createDivider(activity, p));

            behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedIgnoreBots),
                    Translator.get(Keys.DeletedIgnoreBotsDesc),
                    DeletedMessagesConfig.isIgnoreBots(),
                    DeletedMessagesConfig::setIgnoreBots));
            behaviorCard.addView(CreditsSheet.createDivider(activity, p));

            behaviorCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                    Translator.get(Keys.DeletedIgnoreOwn),
                    Translator.get(Keys.DeletedIgnoreOwnDesc),
                    DeletedMessagesConfig.isIgnoreOwnMessages(),
                    DeletedMessagesConfig::setIgnoreOwnMessages));
            content.addView(behaviorCard, behLp);

            // 3. Excluded Chats Card
            LinearLayout excludedCard = createCard(activity, p);
            excludedCard.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
            LinearLayout.LayoutParams exLp = matchWrap();
            exLp.topMargin = dp(activity, 12);

            LinearLayout exHeader = new LinearLayout(activity);
            exHeader.setOrientation(LinearLayout.HORIZONTAL);
            exHeader.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            exHeader.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout exTitles = new LinearLayout(activity);
            exTitles.setOrientation(LinearLayout.VERTICAL);
            TextView exTitle = new TextView(activity);
            exTitle.setText(Translator.get(Keys.DeletedExcludedChats));
            exTitle.setTextColor(p.textPrimary);
            exTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            exTitle.setTypeface(mediumTf);
            exTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            exTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            exTitles.addView(exTitle, matchWrap());

            TextView exDesc = new TextView(activity);
            exDesc.setText(Translator.get(Keys.DeletedExcludedChatsDesc));
            exDesc.setTextColor(p.textSecondary);
            exDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            exDesc.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            exDesc.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            exTitles.addView(exDesc, matchWrap());
            exHeader.addView(exTitles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView addExBtn = createMiniActionPill(activity, p, mediumTf,
                    Translator.get(Keys.DeletedAddExcludedChat), p.accentBlue, p.accentSoft);
            LinearLayout.LayoutParams addExLp = wrapWrap();
            addExLp.setMarginStart(dp(activity, 8));
            exHeader.addView(addExBtn, addExLp);
            excludedCard.addView(exHeader, matchWrap());

            final WrapChipGroup excludedChips = new WrapChipGroup(activity, 8f, 8f, rtl);
            LinearLayout.LayoutParams ecLp = matchWrap();
            ecLp.topMargin = dp(activity, 10);
            excludedCard.addView(excludedChips, ecLp);

            final Runnable[] renderExcluded = new Runnable[1];
            renderExcluded[0] = () -> {
                excludedChips.removeAllViews();
                Map<Long, String> map = DeletedMessagesConfig.getExcludedDialogs();
                if (map.isEmpty()) {
                    TextView none = new TextView(activity);
                    none.setText(Translator.get(Keys.DeletedNoExcludedChats));
                    none.setTextColor(p.textMuted);
                    none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    excludedChips.addView(none, wrapWrap());
                    return;
                }
                for (Map.Entry<Long, String> e : map.entrySet()) {
                    final long did = e.getKey();
                    String lbl = e.getValue() + "  \u00D7";
                    TextView chip = createMiniActionPill(activity, p, mediumTf, lbl, p.textPrimary, p.nativeMutedPillBg);
                    chip.setOnClickListener(v -> {
                        DeletedMessagesConfig.removeExcludedDialog(did);
                        renderExcluded[0].run();
                    });
                    excludedChips.addView(chip, wrapWrap());
                }
            };
            renderExcluded[0].run();

            addExBtn.setOnClickListener(v -> openExcludeChatPicker(
                    activity, sheet, p, mediumTf, rtl, renderExcluded[0]));
            content.addView(excludedCard, exLp);

            // 4. Direct Shortcut Card -> Centralized VaultSheet
            LinearLayout vaultCard = createCard(activity, p);
            vaultCard.setOrientation(LinearLayout.HORIZONTAL);
            vaultCard.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            vaultCard.setGravity(Gravity.CENTER_VERTICAL);
            vaultCard.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
            vaultCard.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, p.cardRadiusDp)));
            LinearLayout.LayoutParams vcLp = matchWrap();
            vcLp.topMargin = dp(activity, 12);

            ImageView vIcon = new ImageView(activity);
            vIcon.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                    p, VAULT_BADGE_COLOR, dp(activity, 9), UiDesign.ICON_VAULT, Color.WHITE));
            LinearLayout.LayoutParams vIconLp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));

            LinearLayout vTextCol = new LinearLayout(activity);
            vTextCol.setOrientation(LinearLayout.VERTICAL);
            TextView vTitle = new TextView(activity);
            vTitle.setText(Translator.get(Keys.VaultTitle));
            vTitle.setTextColor(p.textPrimary);
            vTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            vTitle.setTypeface(mediumTf);
            vTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            vTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            vTextCol.addView(vTitle, matchWrap());

            final TextView vSub = new TextView(activity);
            vSub.setText(Translator.get(Keys.VaultSubtitle));
            vSub.setTextColor(p.textSecondary);
            vSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            vSub.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            vSub.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams vsLp = matchWrap();
            vsLp.topMargin = dp(activity, 2);
            vTextCol.addView(vSub, vsLp);

            TextView openPill = createMiniActionPill(activity, p, mediumTf,
                    Translator.get(Keys.VaultOpenBtn), p.accentBlue, p.accentSoft);
            LinearLayout.LayoutParams vtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams opLp = wrapWrap();
            if (rtl) {
                opLp.rightMargin = dp(activity, 12);
                vIconLp.leftMargin = dp(activity, 12);
                vaultCard.addView(openPill, opLp);
                vaultCard.addView(vTextCol, vtLp);
                vaultCard.addView(vIcon, vIconLp);
            } else {
                vIconLp.rightMargin = dp(activity, 12);
                opLp.leftMargin = dp(activity, 10);
                vaultCard.addView(vIcon, vIconLp);
                vaultCard.addView(vTextCol, vtLp);
                vaultCard.addView(openPill, opLp);
            }

            final Runnable loadVaultSub = () -> MessageStorage.getStorage().post(() -> {
                VaultDatabase db = VaultDatabase.getInstance();
                if (db == null) return;
                final VaultModels.VaultStats st = db.getStats(account);
                mainHandler.post(() -> {
                    if (dismissed.get() || activity.isFinishing()) return;
                    if (st.totalItems() > 0) {
                        vSub.setText(String.format(Locale.getDefault(),
                                Translator.get(Keys.VaultCardSummaryFormat),
                                st.deletedCount, st.editedMessageCount, VaultSheet.formatSize(st.totalBytes())));
                    } else {
                        vSub.setText(Translator.get(Keys.VaultSubtitle));
                    }
                });
            });
            loadVaultSub.run();

            vaultCard.setOnClickListener(v -> VaultSheet.show(activity, p, () -> {
                loadVaultSub.run();
                renderExcluded[0].run();
                notifyChanged.run();
            }));
            content.addView(vaultCard, vcLp);

            sheet.dialog.setOnDismissListener(d -> dismissed.set(true));
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void openExcludeChatPicker(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            Runnable onUpdated) {
        UiChatPickerPage.open(
                activity,
                sheet,
                p,
                mediumTf,
                rtl,
                Translator.get(Keys.DeletedExcludedChats),
                new UiChatPickerPage.SelectionAdapter() {
                    @Override
                    public Map<Long, String> getSelectedSnapshot() {
                        return DeletedMessagesConfig.getExcludedDialogs();
                    }

                    @Override
                    public boolean isSelected(long dialogId) {
                        return DeletedMessagesConfig.isDialogExcluded(dialogId);
                    }

                    @Override
                    public void setSelected(long dialogId, String title, boolean selected) {
                        if (selected) {
                            DeletedMessagesConfig.addExcludedDialog(dialogId, title);
                        } else {
                            DeletedMessagesConfig.removeExcludedDialog(dialogId);
                        }
                    }
                },
                onUpdated);
    }

    private interface BoolConsumer {
        void accept(boolean value);
    }

    private static View buildSwitchRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String title,
            String subtitle,
            boolean initialValue,
            BoolConsumer onToggle) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tTv.setTypeface(mediumTf);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(tTv, matchWrap());

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sTv = new TextView(activity);
            sTv.setText(subtitle);
            sTv.setTextColor(p.textSecondary);
            sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            sTv.setLineSpacing(dp(activity, 1.5f), 1f);
            sTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams sLp = matchWrap();
            sLp.topMargin = dp(activity, 2);
            textCol.addView(sTv, sLp);
        }

        final boolean[] state = {initialValue};
        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, initialValue, p);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
        if (rtl) {
            swLp.rightMargin = dp(activity, 12);
            row.addView(sw, swLp);
            row.addView(textCol, tLp);
        } else {
            tLp.rightMargin = dp(activity, 12);
            row.addView(textCol, tLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            state[0] = !state[0];
            sw.setChecked(state[0], true);
            onToggle.accept(state[0]);
        });
        return row;
    }

    private static View createColorSwatch(
            Activity activity,
            int swatchColor,
            boolean selected,
            Runnable onClick) {
        FrameLayout wrap = new FrameLayout(activity);
        if (selected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(dp(activity, 2f), swatchColor);
            wrap.setBackground(ring);
        }
        View dot = new ColorDotView(activity, swatchColor, selected);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                dp(activity, 28), dp(activity, 28), Gravity.CENTER);
        wrap.addView(dot, dotLp);
        UiDesign.attachPressScale(wrap);
        wrap.setOnClickListener(v -> onClick.run());
        return wrap;
    }

    private static final class ColorDotView extends View {
        private final int fillColor;
        private final boolean checked;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path checkPath = new Path();

        ColorDotView(Context ctx, int fillColor, boolean checked) {
            super(ctx);
            this.fillColor = fillColor;
            this.checked = checked;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(w, h) * 0.5f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(fillColor);
            canvas.drawCircle(w * 0.5f, h * 0.5f, r, paint);
            if (checked) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(Math.max(2f, w * 0.095f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                checkPath.reset();
                checkPath.moveTo(w * 0.28f, h * 0.52f);
                checkPath.lineTo(w * 0.44f, h * 0.67f);
                checkPath.lineTo(w * 0.73f, h * 0.35f);
                canvas.drawPath(checkPath, paint);
            }
        }
    }

    private static TextView createMiniActionPill(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String text,
            int textColor,
            int bgColor) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btn.setTypeface(mediumTf);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(activity, 10), dp(activity, 6), dp(activity, 10), dp(activity, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(activity, 12));
        btn.setBackground(bg);
        btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 12)));
        UiDesign.attachPressScale(btn);
        return btn;
    }

    private static TextView createSectionCaption(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(mediumTf);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        return tv;
    }

    private static LinearLayout createCard(Activity activity, UiDesign.Palette p) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(activity, p.cardRadiusDp)));
        card.setClipToPadding(false);
        return card;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
