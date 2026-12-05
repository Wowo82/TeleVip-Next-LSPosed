package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.filters.MessageFilterConfig.FilterRule;
import com.magiii.televipnext.features.filters.MessageFilterConfig.ImportResult;
import com.magiii.televipnext.features.filters.MessageFilterConfig.PresetPack;
import com.magiii.televipnext.features.filters.MessageFilterConfig.ShadowBanEntry;
import com.magiii.televipnext.features.filters.MessageFilterConfig.State;
import com.magiii.televipnext.features.filters.MessageFilterEngine;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MatchResult;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MessageSnapshot;
import com.magiii.televipnext.features.filters.MessageFilterHooks;
import com.magiii.televipnext.features.filters.MessageSnapshotExtractor;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.KeywordTagEditor;
import com.magiii.televipnext.settings.ui.FilterKeywordChips.WrapChipGroup;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Unified configuration bottom sheet for Message Filters, providing three entry points:
 * {@link #show} (Global Settings), {@link #showForChat} (in-chat manager), and
 * {@link #showForMessage} (direct message-context rule composer with keyword suggestions
 * and 1-tap Shadow Ban). All rule creation/editing shares one unified composer form.
 */
public final class MessageFilterSheet {

    private static final int ERROR_COLOR_LIGHT = 0xFFD93025;
    private static final int ERROR_COLOR_DARK = 0xFFFF6B6B;
    private static final int DANGER_BG_LIGHT = 0x1AD93025;
    private static final int DANGER_BG_DARK = 0x29FF6B6B;
    private static final int SUCCESS_COLOR_LIGHT = 0xFF188038;
    private static final int SUCCESS_COLOR_DARK = 0xFF4ADE80;
    private static final int WARN_COLOR_LIGHT = 0xFFB45309;
    private static final int WARN_COLOR_DARK = 0xFFFBBF24;

    @FunctionalInterface
    private interface BoolGetter {
        boolean get(State s);
    }

    @FunctionalInterface
    private interface BoolSetter {
        void set(State s, boolean value);
    }

    @FunctionalInterface
    private interface RuleEditorOpener {
        void open(FilterRule existingRule, PresetPack template);
    }

    private MessageFilterSheet() {}

    public static void show(Context ctx, UiDesign.Palette p, Runnable onChanged) {
        showInternal(ctx, p != null ? p : UiDesign.Palette.of(Theme.isLight()), 0L, null, onChanged);
    }

    public static void showForChat(Context ctx, long dialogId, String chatTitle, Runnable onChanged) {
        showInternal(ctx, UiDesign.Palette.of(Theme.isLight()), dialogId, chatTitle, onChanged);
    }

    /**
     * Opens the unified rule composer directly for a tapped message (in-chat context menu "Filter..."),
     * attaching a message preview, auto-extracted keyword suggestions, 1-tap Shadow Ban actions,
     * and a shortcut to the full 3-tab filter manager.
     */
    public static void showForMessage(Context ctx, MessageSnapshot snapshot, String chatTitle, Runnable onChanged) {
        if (snapshot == null) return;
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            UiDesign.Palette p = UiDesign.Palette.of(Theme.isLight());
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            int errorColor = p.light ? ERROR_COLOR_LIGHT : ERROR_COLOR_DARK;
            int successColor = p.light ? SUCCESS_COLOR_LIGHT : SUCCESS_COLOR_DARK;
            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToastHolder = new Runnable[1];
            EditText[] activeInputHolder = new EditText[1];

            long dialogId = MessageFilterConfig.normalizeDialogId(snapshot.dialogId);
            String resolvedTitle = !TextUtils.isEmpty(chatTitle)
                    ? chatTitle.trim()
                    : (dialogId != 0L ? MessageSnapshotExtractor.resolveLocalPeerTitle(dialogId) : null);

            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.FilterQuickTitle), resolvedTitle, 0.88f, 680);
            sheet.enableKeyboardInsets();
            TextView toastView = sheet.attachToastOverlay();
            LinearLayout content = sheet.content;

            final Runnable autoDismiss = sheet::dismiss;
            populateRuleEditorContent(
                    activity, sheet, content, p, mediumTf, rtl, errorColor, successColor,
                    dialogId, resolvedTitle, null, null, snapshot,
                    activeInputHolder, toastView, mainHandler, hideToastHolder,
                    onChanged, () -> mainHandler.postDelayed(autoDismiss, 450));

            // One-Tap Shadow Ban Card (Sender + Forward Source)
            long normSender = MessageFilterConfig.normalizePeerId(snapshot.senderId);
            long normForward = MessageFilterConfig.normalizePeerId(snapshot.forwardPeerId);
            boolean showSenderBan = normSender > 0L && !snapshot.outgoing;
            boolean showForwardBan = normForward > 0L && normForward != normSender;
            if (showSenderBan || showForwardBan) {
                LinearLayout banCard = createCard(activity, p);
                if (showSenderBan) {
                    String sName = !TextUtils.isEmpty(snapshot.senderName)
                            ? snapshot.senderName
                            : ("ID " + normSender);
                    String sUn = MessageSnapshotExtractor.resolveLocalPeerUsername(snapshot.senderId);
                    banCard.addView(buildQuickShadowBanRow(
                            activity, p, mediumTf, rtl, normSender, sUn, sName, false,
                            toastView, mainHandler, hideToastHolder, onChanged));
                }
                if (showSenderBan && showForwardBan) {
                    banCard.addView(CreditsSheet.createDivider(activity, p));
                }
                if (showForwardBan) {
                    String fName = !TextUtils.isEmpty(snapshot.forwardSourceName)
                            ? snapshot.forwardSourceName
                            : ("ID " + normForward);
                    String fUn = MessageSnapshotExtractor.resolveLocalPeerUsername(snapshot.forwardPeerId);
                    banCard.addView(buildQuickShadowBanRow(
                            activity, p, mediumTf, rtl, normForward, fUn, fName, true,
                            toastView, mainHandler, hideToastHolder, onChanged));
                }
                LinearLayout.LayoutParams banLp = matchWrap();
                banLp.topMargin = dp(activity, 10);
                content.addView(banCard, banLp);
            }

            // Shortcut to Full Filter Manager
            LinearLayout openAllCard = createCard(activity, p);
            LinearLayout openAllRow = new LinearLayout(activity);
            openAllRow.setOrientation(LinearLayout.HORIZONTAL);
            openAllRow.setGravity(Gravity.CENTER);
            openAllRow.setMinimumHeight(dp(activity, 46));
            openAllRow.setBackground(UiDesign.createRowRipple(p.ripple));
            TextView openAllTv = new TextView(activity);
            openAllTv.setText(Translator.get(Keys.FilterQuickOpenAll));
            openAllTv.setTextColor(p.accentBlue);
            openAllTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            openAllTv.setTypeface(mediumTf);
            openAllRow.addView(openAllTv);
            openAllRow.setOnClickListener(v -> {
                hideKeyboard(activity, activeInputHolder[0]);
                sheet.dismiss();
                mainHandler.postDelayed(() -> showForChat(activity, dialogId, resolvedTitle, onChanged), 180);
            });
            openAllCard.addView(openAllRow, matchWrap());
            LinearLayout.LayoutParams openLp = matchWrap();
            openLp.topMargin = dp(activity, 10);
            content.addView(openAllCard, openLp);

            sheet.dialog.setOnDismissListener(d -> {
                mainHandler.removeCallbacks(autoDismiss);
                View focused = sheet.dialog.getCurrentFocus();
                hideKeyboard(activity, focused != null ? focused : activeInputHolder[0]);
                if (hideToastHolder[0] != null) {
                    mainHandler.removeCallbacks(hideToastHolder[0]);
                    hideToastHolder[0] = null;
                }
            });

            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void showInternal(
            Context ctx,
            UiDesign.Palette p,
            long contextDialogId,
            String contextChatTitle,
            Runnable onChanged) {
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            final long chatDialogId = MessageFilterConfig.normalizeDialogId(contextDialogId);
            final String chatTitle = !TextUtils.isEmpty(contextChatTitle)
                    ? contextChatTitle.trim()
                    : (chatDialogId != 0L ? MessageSnapshotExtractor.resolveLocalPeerTitle(chatDialogId) : null);
            final Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            final boolean rtl = Translator.isRtl();
            final int errorColor = p.light ? ERROR_COLOR_LIGHT : ERROR_COLOR_DARK;
            final int successColor = p.light ? SUCCESS_COLOR_LIGHT : SUCCESS_COLOR_DARK;
            final int warnColor = p.light ? WARN_COLOR_LIGHT : WARN_COLOR_DARK;
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            final Runnable[] hideToastHolder = new Runnable[1];
            final AtomicBoolean dismissed = new AtomicBoolean(false);
            final TelegramChannelClient.Handle[] activeResolve = new TelegramChannelClient.Handle[1];

            String subtitle = chatDialogId != 0L
                    ? (!TextUtils.isEmpty(chatTitle) ? chatTitle : ("Chat " + chatDialogId))
                    : null;
            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.MessageFilters), subtitle, 0.92f, 760);
            sheet.enableKeyboardInsets();
            TextView toastView = sheet.attachToastOverlay();
            LinearLayout content = sheet.content;

            final Runnable[] renderAllHolder = new Runnable[1];
            final Runnable notifyChanged = () -> {
                if (renderAllHolder[0] != null) renderAllHolder[0].run();
                if (onChanged != null) onChanged.run();
            };

            // =================================================================
            // 1. Master Toggle Card (with session hit count + Re-hide pill)
            // =================================================================
            LinearLayout masterCard = createCard(activity, p);
            LinearLayout masterRow = new LinearLayout(activity);
            masterRow.setOrientation(LinearLayout.HORIZONTAL);
            masterRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            masterRow.setGravity(Gravity.CENTER_VERTICAL);
            masterRow.setMinimumHeight(dp(activity, 50));
            masterRow.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10));
            masterRow.setBackground(UiDesign.createRowRipple(p.ripple));

            TextView masterTitle = new TextView(activity);
            masterTitle.setText(Translator.get(Keys.MessageFilters));
            masterTitle.setTextColor(p.textPrimary);
            masterTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            masterTitle.setTypeface(mediumTf);
            masterTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            masterTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            UiDesign.PillSwitchView masterSwitch = new UiDesign.PillSwitchView(
                    activity, MessageFilterConfig.isEnabled(), p);
            LinearLayout.LayoutParams mTitleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams mSwLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
            if (rtl) {
                mSwLp.rightMargin = dp(activity, 12);
                masterRow.addView(masterSwitch, mSwLp);
                masterRow.addView(masterTitle, mTitleLp);
            } else {
                mTitleLp.rightMargin = dp(activity, 12);
                masterRow.addView(masterTitle, mTitleLp);
                masterRow.addView(masterSwitch, mSwLp);
            }
            masterRow.setOnClickListener(v -> {
                boolean next = !MessageFilterConfig.isEnabled();
                MessageFilterConfig.setEnabled(next);
                if (next) MessageFilterHooks.init();
                masterSwitch.setChecked(next, true);
                notifyChanged.run();
            });
            masterCard.addView(masterRow, matchWrap());

            LinearLayout statsRow = new LinearLayout(activity);
            statsRow.setOrientation(LinearLayout.HORIZONTAL);
            statsRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            statsRow.setGravity(Gravity.CENTER_VERTICAL);
            statsRow.setPadding(dp(activity, 16), 0, dp(activity, 16), dp(activity, 12));

            TextView descTv = new TextView(activity);
            descTv.setText(Translator.get(Keys.MessageFilters + "Desc"));
            descTv.setTextColor(p.textSecondary);
            descTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            descTv.setLineSpacing(dp(activity, 1.5f), 1f);
            descTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            descTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            statsRow.addView(descTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView hitsPill = new TextView(activity);
            hitsPill.setTextColor(p.accentBlue);
            hitsPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            hitsPill.setTypeface(mediumTf);
            hitsPill.setPadding(dp(activity, 8), dp(activity, 3), dp(activity, 8), dp(activity, 3));
            GradientDrawable hitsBg = new GradientDrawable();
            hitsBg.setColor(p.accentSoft);
            hitsBg.setCornerRadius(dp(activity, 9));
            hitsPill.setBackground(hitsBg);
            LinearLayout.LayoutParams hitsLp = wrapWrap();
            hitsLp.setMarginStart(dp(activity, 8));
            statsRow.addView(hitsPill, hitsLp);

            TextView rehideBtn = new TextView(activity);
            rehideBtn.setText(Translator.get(Keys.FilterRehideAll));
            rehideBtn.setTextColor(p.textPrimary);
            rehideBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            rehideBtn.setTypeface(mediumTf);
            rehideBtn.setPadding(dp(activity, 9), dp(activity, 4), dp(activity, 9), dp(activity, 4));
            rehideBtn.setBackground(UiDesign.createPillDrawable(p, dp(activity, 9)));
            rehideBtn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 9)));
            UiDesign.attachPressScale(rehideBtn);
            rehideBtn.setOnClickListener(v -> {
                MessageFilterHooks.clearRevealedMessages();
                notifyChanged.run();
            });
            LinearLayout.LayoutParams rehideLp = wrapWrap();
            rehideLp.setMarginStart(dp(activity, 6));
            statsRow.addView(rehideBtn, rehideLp);

            masterCard.addView(statsRow, matchWrap());
            content.addView(masterCard, matchWrap());

            // =================================================================
            // 2. Chat-Context Whitelist Banner (when opened from a Chat)
            // =================================================================
            final UiDesign.PillSwitchView[] chatWhitelistSwitchHolder = new UiDesign.PillSwitchView[1];
            if (chatDialogId != 0L) {
                LinearLayout chatBanner = createCard(activity, p);
                LinearLayout chatRow = new LinearLayout(activity);
                chatRow.setOrientation(LinearLayout.HORIZONTAL);
                chatRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                chatRow.setGravity(Gravity.CENTER_VERTICAL);
                chatRow.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10));
                chatRow.setBackground(UiDesign.createRowRipple(p.ripple));

                LinearLayout cTextCol = new LinearLayout(activity);
                cTextCol.setOrientation(LinearLayout.VERTICAL);
                cTextCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

                TextView cTitle = new TextView(activity);
                cTitle.setText(Translator.get(Keys.FilterChatWhitelist));
                cTitle.setTextColor(p.textPrimary);
                cTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                cTitle.setTypeface(mediumTf);
                cTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                cTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

                TextView cSub = new TextView(activity);
                cSub.setText(Translator.get(Keys.FilterChatWhitelistDesc));
                cSub.setTextColor(p.textSecondary);
                cSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                cSub.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                cSub.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                cTextCol.addView(cTitle);
                cTextCol.addView(cSub);

                UiDesign.PillSwitchView cwSwitch = new UiDesign.PillSwitchView(
                        activity, MessageFilterConfig.getState().isChatWhitelisted(chatDialogId), p);
                chatWhitelistSwitchHolder[0] = cwSwitch;

                LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams cwLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
                if (rtl) {
                    cwLp.rightMargin = dp(activity, 12);
                    chatRow.addView(cwSwitch, cwLp);
                    chatRow.addView(cTextCol, ctLp);
                } else {
                    ctLp.rightMargin = dp(activity, 12);
                    chatRow.addView(cTextCol, ctLp);
                    chatRow.addView(cwSwitch, cwLp);
                }
                chatRow.setOnClickListener(v -> {
                    boolean next = !MessageFilterConfig.getState().isChatWhitelisted(chatDialogId);
                    MessageFilterConfig.setChatWhitelisted(chatDialogId, chatTitle, next);
                    cwSwitch.setChecked(next, true);
                    notifyChanged.run();
                });
                chatBanner.addView(chatRow, matchWrap());
                LinearLayout.LayoutParams bannerLp = matchWrap();
                bannerLp.topMargin = dp(activity, 10);
                content.addView(chatBanner, bannerLp);
            }

            // =================================================================
            // 3. Segmented Tab Bar: [Rules] [Shadow Ban] [Options]
            // =================================================================
            UiDesign.SegmentedTabBar tabBar = new UiDesign.SegmentedTabBar(
                    activity,
                    new String[]{
                            Translator.get(Keys.FilterTabRules),
                            Translator.get(Keys.FilterTabShadowBan),
                            Translator.get(Keys.FilterTabOptions)
                    },
                    p,
                    0);
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38));
            tabLp.topMargin = dp(activity, 12);
            tabLp.bottomMargin = dp(activity, 12);
            content.addView(tabBar, tabLp);

            LinearLayout rulesTab = new LinearLayout(activity);
            rulesTab.setOrientation(LinearLayout.VERTICAL);

            LinearLayout shadowTab = new LinearLayout(activity);
            shadowTab.setOrientation(LinearLayout.VERTICAL);
            shadowTab.setVisibility(View.GONE);

            LinearLayout optionsTab = new LinearLayout(activity);
            optionsTab.setOrientation(LinearLayout.VERTICAL);
            optionsTab.setVisibility(View.GONE);

            content.addView(rulesTab, matchWrap());
            content.addView(shadowTab, matchWrap());
            content.addView(optionsTab, matchWrap());

            tabBar.setOnTabSelectedListener(idx -> {
                rulesTab.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
                shadowTab.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
                optionsTab.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
            });

            float btnRadius = dp(activity, p.usesFloatingChrome ? 12f : 9f);

            // Sub-page Rule Editor launcher
            final RuleEditorOpener openRuleEditor = (existingRule, templatePack) -> openRuleEditorPage(
                    activity, sheet, p, mediumTf, rtl, errorColor, successColor,
                    chatDialogId, chatTitle, existingRule, templatePack,
                    toastView, mainHandler, hideToastHolder, notifyChanged);

            // =================================================================
            // TAB 0: RULES (List-first: [+ Add Rule] [Test] + Collapsible Test + Rules List)
            // =================================================================
            LinearLayout topActionsRow = new LinearLayout(activity);
            topActionsRow.setOrientation(LinearLayout.HORIZONTAL);
            topActionsRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            topActionsRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView addRuleBtn = new TextView(activity);
            addRuleBtn.setText("+ " + Translator.get(Keys.FilterAddRuleBtn));
            addRuleBtn.setTextColor(Color.WHITE);
            addRuleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            addRuleBtn.setTypeface(mediumTf);
            addRuleBtn.setGravity(Gravity.CENTER);
            addRuleBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, btnRadius));
            addRuleBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), btnRadius));
            UiDesign.attachPressScale(addRuleBtn);
            addRuleBtn.setOnClickListener(v -> openRuleEditor.open(null, null));

            TextView testToggleBtn = new TextView(activity);
            testToggleBtn.setText(Translator.get(Keys.FilterTestToggle));
            testToggleBtn.setTextColor(p.textPrimary);
            testToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            testToggleBtn.setTypeface(mediumTf);
            testToggleBtn.setGravity(Gravity.CENTER);
            testToggleBtn.setPadding(dp(activity, 16), 0, dp(activity, 16), 0);
            testToggleBtn.setBackground(UiDesign.createPillDrawable(p, btnRadius));
            testToggleBtn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, btnRadius));
            UiDesign.attachPressScale(testToggleBtn);

            int topBtnH = dp(activity, 42);
            LinearLayout.LayoutParams addBtnLp = new LinearLayout.LayoutParams(0, topBtnH, 1f);
            LinearLayout.LayoutParams testBtnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, topBtnH);
            if (rtl) {
                testBtnLp.rightMargin = dp(activity, 8);
                topActionsRow.addView(testToggleBtn, testBtnLp);
                topActionsRow.addView(addRuleBtn, addBtnLp);
            } else {
                addBtnLp.rightMargin = dp(activity, 8);
                topActionsRow.addView(addRuleBtn, addBtnLp);
                topActionsRow.addView(testToggleBtn, testBtnLp);
            }
            rulesTab.addView(topActionsRow, matchWrap());

            // Collapsible Live Test Sandbox Card (hidden by default to keep tab clean)
            LinearLayout sandboxCard = createCard(activity, p);
            sandboxCard.setVisibility(View.GONE);
            sandboxCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.FilterTestTitle),
                    Color.rgb(16, 185, 129), UiDesign.ICON_SPARKLES));
            sandboxCard.addView(CreditsSheet.createDivider(activity, p));

            LinearLayout sandboxBody = new LinearLayout(activity);
            sandboxBody.setOrientation(LinearLayout.VERTICAL);
            sandboxBody.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 12));

            EditText testEt = buildInputField(activity, p, rtl, Translator.get(Keys.FilterTestHint));
            testEt.setSingleLine(false);
            testEt.setMaxLines(3);
            LinearLayout testPill = wrapInputWithClear(activity, p, rtl, testEt);
            sandboxBody.addView(testPill, matchWrap());

            TextView verdictTv = new TextView(activity);
            verdictTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            verdictTv.setTypeface(mediumTf);
            verdictTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            verdictTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            verdictTv.setVisibility(View.GONE);
            LinearLayout.LayoutParams vLp = matchWrap();
            vLp.topMargin = dp(activity, 8);
            sandboxBody.addView(verdictTv, vLp);

            Runnable runSandboxTest = () -> {
                String sample = testEt.getText() != null ? testEt.getText().toString() : "";
                if (sample.trim().isEmpty()) {
                    verdictTv.setVisibility(View.GONE);
                    return;
                }
                State testState = MessageFilterConfig.getMutableCopy();
                testState.enabled = true;
                String urls = MessageFilterEngine.extractUrlsFromText(sample);
                MatchResult res;
                if (chatDialogId != 0L) {
                    MessageSnapshot snap = new MessageSnapshot();
                    snap.dialogId = chatDialogId;
                    snap.privateChat = chatDialogId > 0L;
                    snap.broadcastChannel = chatDialogId < 0L
                            && MessageSnapshotExtractor.isLocalBroadcastChannel(chatDialogId);
                    snap.text = sample;
                    snap.urls = urls;
                    res = MessageFilterEngine.evaluate(testState, snap);
                } else {
                    // Global sandbox: probe Channel -> Group -> Private, then any rule-specific target chats
                    res = MatchResult.NOT_MATCHED;
                    long[] probeIds = {-1001L, -1001L, 1001L};
                    boolean[] probeBroadcast = {true, false, false};
                    for (int i = 0; i < probeIds.length && !res.isMatched(); i++) {
                        MessageSnapshot snap = new MessageSnapshot();
                        snap.dialogId = probeIds[i];
                        snap.privateChat = probeIds[i] > 0L;
                        snap.broadcastChannel = probeBroadcast[i];
                        snap.text = sample;
                        snap.urls = urls;
                        res = MessageFilterEngine.evaluate(testState, snap);
                    }
                    if (!res.isMatched() && testState.rules != null) {
                        java.util.Set<Long> probedTargets = new java.util.LinkedHashSet<>();
                        for (FilterRule r : testState.rules) {
                            if (r == null || !r.enabled) continue;
                            for (MessageFilterConfig.ChatRef chat : r.getIncludedChats()) {
                                long tid = chat.id;
                                if (tid == 0L || !probedTargets.add(tid)) continue;
                                MessageSnapshot snap = new MessageSnapshot();
                                snap.dialogId = tid;
                                snap.privateChat = tid > 0L;
                                snap.broadcastChannel = tid < 0L
                                        && MessageSnapshotExtractor.isLocalBroadcastChannel(tid);
                                snap.text = sample;
                                snap.urls = urls;
                                res = MessageFilterEngine.evaluate(testState, snap);
                                if (res.isMatched()) break;
                            }
                            if (res.isMatched()) break;
                        }
                    }
                }
                verdictTv.setVisibility(View.VISIBLE);
                if (res.isMatched()) {
                    String ms = String.format(Locale.US, "%.2f", res.elapsedMicros / 1000.0);
                    String reason = !TextUtils.isEmpty(res.reason) ? res.reason : Translator.get(Keys.FilterBannerLabel);
                    verdictTv.setTextColor(errorColor);
                    verdictTv.setText(String.format(Locale.getDefault(),
                            Translator.get(Keys.FilterTestMatched), reason, ms));
                } else {
                    verdictTv.setTextColor(successColor);
                    verdictTv.setText(Translator.get(Keys.FilterTestAllowed));
                }
            };
            testEt.addTextChangedListener(new SimpleTextWatcher(runSandboxTest));

            testToggleBtn.setOnClickListener(v -> {
                boolean show = sandboxCard.getVisibility() != View.VISIBLE;
                sandboxCard.setVisibility(show ? View.VISIBLE : View.GONE);
                testToggleBtn.setTextColor(show ? p.accentBlue : p.textPrimary);
                if (!show) hideKeyboard(activity, testEt);
            });

            sandboxCard.addView(sandboxBody, matchWrap());
            LinearLayout.LayoutParams sbCardLp = matchWrap();
            sbCardLp.topMargin = dp(activity, 10);
            rulesTab.addView(sandboxCard, sbCardLp);

            // Dynamic Rules List Container (immediately visible right under action row!)
            LinearLayout rulesListContainer = new LinearLayout(activity);
            rulesListContainer.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rlLp = matchWrap();
            rlLp.topMargin = dp(activity, 12);
            rulesTab.addView(rulesListContainer, rlLp);

            // =================================================================
            // TAB 1: SHADOW BAN & BLOCKED USERS
            // =================================================================
            LinearLayout blockedCard = createCard(activity, p);
            UiDesign.PillSwitchView hideBlockedSwitch = addToggleRow(
                    activity, p, mediumTf, rtl, blockedCard,
                    Translator.get(Keys.FilterHideBlockedTitle),
                    Translator.get(Keys.FilterHideBlockedDesc),
                    s -> s.hideBlockedUsers,
                    (s, val) -> s.hideBlockedUsers = val,
                    notifyChanged);
            blockedCard.addView(CreditsSheet.createDivider(activity, p));
            UiDesign.PillSwitchView swForward = addToggleRow(
                    activity, p, mediumTf, rtl, blockedCard,
                    Translator.get(Keys.FilterOptFilterForward),
                    Translator.get(Keys.FilterOptFilterForwardDesc),
                    s -> s.filterForwardSource,
                    (s, val) -> s.filterForwardSource = val,
                    notifyChanged);
            shadowTab.addView(blockedCard, matchWrap());

            LinearLayout banCard = createCard(activity, p);
            banCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.FilterTabShadowBan),
                    Color.rgb(229, 72, 77), UiDesign.ICON_GHOST));
            banCard.addView(CreditsSheet.createDivider(activity, p));

            LinearLayout banComposer = new LinearLayout(activity);
            banComposer.setOrientation(LinearLayout.VERTICAL);
            banComposer.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));

            EditText banInputEt = buildInputField(activity, p, rtl, Translator.get(Keys.FilterShadowBanHint));
            LinearLayout banInputPill = wrapInputWithClear(activity, p, rtl, banInputEt);

            TextView banAddBtn = new TextView(activity);
            banAddBtn.setText(Translator.get(Keys.FilterShadowBanAdd));
            banAddBtn.setTextColor(Color.WHITE);
            banAddBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            banAddBtn.setTypeface(mediumTf);
            banAddBtn.setGravity(Gravity.CENTER);
            banAddBtn.setPadding(dp(activity, 18), 0, dp(activity, 18), 0);
            banAddBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, btnRadius));
            banAddBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), btnRadius));
            UiDesign.attachPressScale(banAddBtn);

            LinearLayout banRow = new LinearLayout(activity);
            banRow.setOrientation(LinearLayout.HORIZONTAL);
            banRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            banRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams baLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 44));
            if (rtl) {
                baLp.rightMargin = dp(activity, 8);
                banRow.addView(banAddBtn, baLp);
                banRow.addView(banInputPill, biLp);
            } else {
                biLp.rightMargin = dp(activity, 8);
                banRow.addView(banInputPill, biLp);
                banRow.addView(banAddBtn, baLp);
            }
            banComposer.addView(banRow, matchWrap());

            TextView banStatusTv = new TextView(activity);
            banStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            banStatusTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            banStatusTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            banStatusTv.setVisibility(View.GONE);
            LinearLayout.LayoutParams bsLp = matchWrap();
            bsLp.topMargin = dp(activity, 6);
            banComposer.addView(banStatusTv, bsLp);

            Runnable submitBan = () -> {
                String raw = banInputEt.getText() != null ? banInputEt.getText().toString().trim() : "";
                if (raw.isEmpty()) return;
                hideKeyboard(activity, banInputEt);

                String stripped = raw.startsWith("#") ? raw.substring(1).trim() : raw;
                try {
                    long parsedId = Long.parseLong(stripped);
                    long norm = MessageFilterConfig.normalizePeerId(parsedId);
                    if (norm > 0L) {
                        String title = MessageSnapshotExtractor.resolveLocalPeerTitle(parsedId);
                        String un = MessageSnapshotExtractor.resolveLocalPeerUsername(parsedId);
                        if (!MessageFilterConfig.isEnabled()) {
                            MessageFilterConfig.setEnabled(true);
                            MessageFilterHooks.init();
                        }
                        MessageFilterConfig.addShadowBan(norm, un, title);
                        banInputEt.setText("");
                        banStatusTv.setVisibility(View.GONE);
                        notifyChanged.run();
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                Translator.get(Keys.FilterShadowBanAdded));
                        return;
                    }
                } catch (NumberFormatException ignored) {}

                String normUn = TelegramChannelClient.normalizeUsername(raw);
                if (normUn == null) {
                    banStatusTv.setTextColor(errorColor);
                    banStatusTv.setText(Translator.get(Keys.FilterShadowBanNotFound));
                    banStatusTv.setVisibility(View.VISIBLE);
                    return;
                }
                MessageSnapshotExtractor.LocalPeerInfo local =
                        MessageSnapshotExtractor.resolveLocalPeerByUsername(normUn);
                if (local != null && local.peerId > 0L) {
                    if (!MessageFilterConfig.isEnabled()) {
                        MessageFilterConfig.setEnabled(true);
                        MessageFilterHooks.init();
                    }
                    MessageFilterConfig.addShadowBan(local.peerId, local.username, local.displayName);
                    banInputEt.setText("");
                    banStatusTv.setVisibility(View.GONE);
                    notifyChanged.run();
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                            Translator.get(Keys.FilterShadowBanAdded));
                    return;
                }

                banStatusTv.setTextColor(p.accentBlue);
                banStatusTv.setText(Translator.get(Keys.FilterShadowBanResolving));
                banStatusTv.setVisibility(View.VISIBLE);
                banAddBtn.setEnabled(false);
                if (activeResolve[0] != null) activeResolve[0].cancel();
                activeResolve[0] = TelegramChannelClient.resolveChannel(normUn, false, info -> {
                    activeResolve[0] = null;
                    if (dismissed.get()) return;
                    banAddBtn.setEnabled(true);
                    if (info != null && info.channelId > 0L) {
                        if (!MessageFilterConfig.isEnabled()) {
                            MessageFilterConfig.setEnabled(true);
                            MessageFilterHooks.init();
                        }
                        String localName = MessageSnapshotExtractor.resolveLocalPeerTitle(-info.channelId);
                        MessageFilterConfig.addShadowBan(info.channelId, info.username, localName);
                        banInputEt.setText("");
                        banStatusTv.setVisibility(View.GONE);
                        notifyChanged.run();
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                Translator.get(Keys.FilterShadowBanAdded));
                    } else {
                        banStatusTv.setTextColor(errorColor);
                        banStatusTv.setText(Translator.get(Keys.FilterShadowBanNotFound));
                        banStatusTv.setVisibility(View.VISIBLE);
                    }
                });
            };
            banAddBtn.setOnClickListener(v -> submitBan.run());
            banInputEt.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    submitBan.run();
                    return true;
                }
                return false;
            });

            banCard.addView(banComposer, matchWrap());
            LinearLayout banListContainer = new LinearLayout(activity);
            banListContainer.setOrientation(LinearLayout.VERTICAL);
            banCard.addView(banListContainer, matchWrap());

            LinearLayout.LayoutParams banCardLp = matchWrap();
            banCardLp.topMargin = dp(activity, 12);
            shadowTab.addView(banCard, banCardLp);

            // =================================================================
            // TAB 2: OPTIONS, WHITELISTED CHATS & IMPORT/EXPORT
            // =================================================================
            LinearLayout displayCard = createCard(activity, p);
            displayCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.FilterDisplayModeTitle),
                    Color.rgb(175, 82, 222), UiDesign.ICON_UI));
            displayCard.addView(CreditsSheet.createDivider(activity, p));

            final int[] displayModeVals = {
                    MessageFilterConfig.MODE_HIDE,
                    MessageFilterConfig.MODE_COMPACT,
                    MessageFilterConfig.MODE_BLUR
            };
            final String[] displayModeLabels = {
                    Translator.get(Keys.FilterDisplayHide),
                    Translator.get(Keys.FilterDisplayCompact),
                    Translator.get(Keys.FilterDisplayBlur)
            };
            LinearLayout dmWrap = new LinearLayout(activity);
            dmWrap.setOrientation(LinearLayout.HORIZONTAL);
            dmWrap.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            dmWrap.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
            final TextView[] dmChips = new TextView[displayModeVals.length];
            for (int i = 0; i < displayModeVals.length; i++) {
                final int mode = displayModeVals[i];
                TextView ch = makeChip(activity, p, mediumTf, displayModeLabels[i]);
                ch.setGravity(Gravity.CENTER);
                ch.setOnClickListener(v -> {
                    State s = MessageFilterConfig.getMutableCopy();
                    if (s.displayMode == mode) return;
                    s.displayMode = mode;
                    MessageFilterConfig.saveState(s);
                    notifyChanged.run();
                });
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) dlp.setMarginStart(dp(activity, 8));
                dmWrap.addView(ch, dlp);
                dmChips[i] = ch;
            }
            displayCard.addView(dmWrap, matchWrap());
            optionsTab.addView(displayCard, matchWrap());

            LinearLayout behaviorCard = createCard(activity, p);
            UiDesign.PillSwitchView swMaskList = addToggleRow(activity, p, mediumTf, rtl, behaviorCard,
                    Translator.get(Keys.FilterOptMaskChatList), null,
                    s -> s.maskChatListPreview, (s, val) -> s.maskChatListPreview = val, notifyChanged);
            behaviorCard.addView(CreditsSheet.createDivider(activity, p));
            UiDesign.PillSwitchView swBlockMedia = addToggleRow(activity, p, mediumTf, rtl, behaviorCard,
                    Translator.get(Keys.FilterOptBlockMedia), null,
                    s -> s.blockMediaAutoDownload, (s, val) -> s.blockMediaAutoDownload = val, notifyChanged);
            behaviorCard.addView(CreditsSheet.createDivider(activity, p));
            UiDesign.PillSwitchView swNotif = addToggleRow(activity, p, mediumTf, rtl, behaviorCard,
                    Translator.get(Keys.FilterOptSuppressNotif), null,
                    s -> s.suppressNotifications, (s, val) -> s.suppressNotifications = val, notifyChanged);
            behaviorCard.addView(CreditsSheet.createDivider(activity, p));
            UiDesign.PillSwitchView swOwn = addToggleRow(activity, p, mediumTf, rtl, behaviorCard,
                    Translator.get(Keys.FilterOptNeverOwn), null,
                    s -> s.neverFilterOwnMessages, (s, val) -> s.neverFilterOwnMessages = val, notifyChanged);

            LinearLayout.LayoutParams behLp = matchWrap();
            behLp.topMargin = dp(activity, 12);
            optionsTab.addView(behaviorCard, behLp);

            LinearLayout whitelistChatsCard = createCard(activity, p);
            whitelistChatsCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.FilterWhitelistedChatsTitle),
                    Color.rgb(16, 185, 129), UiDesign.ICON_MESSAGES));
            LinearLayout whitelistChatsList = new LinearLayout(activity);
            whitelistChatsList.setOrientation(LinearLayout.VERTICAL);
            whitelistChatsCard.addView(whitelistChatsList, matchWrap());
            LinearLayout.LayoutParams wcLp = matchWrap();
            wcLp.topMargin = dp(activity, 12);
            optionsTab.addView(whitelistChatsCard, wcLp);

            LinearLayout ioCard = createCard(activity, p);
            ioCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.FilterImportExportTitle),
                    Color.rgb(14, 165, 233), UiDesign.ICON_CONNECTIONS));
            ioCard.addView(CreditsSheet.createDivider(activity, p));

            LinearLayout ioBody = new LinearLayout(activity);
            ioBody.setOrientation(LinearLayout.VERTICAL);
            ioBody.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));

            LinearLayout ioBtnRow = new LinearLayout(activity);
            ioBtnRow.setOrientation(LinearLayout.HORIZONTAL);
            ioBtnRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

            TextView impClipBtn = makeActionPill(activity, p, mediumTf, Translator.get(Keys.FilterImportClipboard), true);
            TextView expJsonBtn = makeActionPill(activity, p, mediumTf, Translator.get(Keys.FilterExportJson), false);

            impClipBtn.setOnClickListener(v -> {
                String clip = readClipboard(activity);
                if (TextUtils.isEmpty(clip)) {
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                            Translator.get(Keys.FilterImportNone));
                    return;
                }
                ImportResult res = MessageFilterConfig.importFromJson(clip);
                if (res.totalAdded() > 0 && !MessageFilterConfig.isEnabled()) {
                    MessageFilterConfig.setEnabled(true);
                    MessageFilterHooks.init();
                }
                notifyChanged.run();
                String msg = res.totalAdded() > 0
                        ? String.format(Locale.getDefault(), Translator.get(Keys.FilterImportResult), res.totalAdded())
                        : Translator.get(Keys.FilterImportNone);
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
            });

            expJsonBtn.setOnClickListener(v -> {
                copyClipboard(activity, "TeleVip Filters JSON", MessageFilterConfig.exportJson(MessageFilterConfig.getState()));
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                        Translator.get(Keys.FilterCopiedToClipboard));
            });

            LinearLayout.LayoutParams ioBtnLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams ioBtnLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ioBtnLp2.setMarginStart(dp(activity, 8));
            ioBtnRow.addView(impClipBtn, ioBtnLp1);
            ioBtnRow.addView(expJsonBtn, ioBtnLp2);
            ioBody.addView(ioBtnRow, matchWrap());

            ioCard.addView(ioBody, matchWrap());

            ioCard.addView(CreditsSheet.createDivider(activity, p));
            LinearLayout clearAllRow = new LinearLayout(activity);
            clearAllRow.setOrientation(LinearLayout.HORIZONTAL);
            clearAllRow.setGravity(Gravity.CENTER);
            clearAllRow.setMinimumHeight(dp(activity, 46));
            clearAllRow.setBackground(UiDesign.createRowRipple(p.ripple));
            TextView clearAllTv = new TextView(activity);
            clearAllTv.setText(Translator.get(Keys.FilterClearAll));
            clearAllTv.setTextColor(errorColor);
            clearAllTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            clearAllTv.setTypeface(mediumTf);
            clearAllRow.addView(clearAllTv);
            clearAllRow.setOnClickListener(v -> new UiDialog.Builder(activity)
                    .setTitle(Translator.get(Keys.FilterClearAll))
                    .setMessage(Translator.get(Keys.FilterClearAllConfirm))
                    .setPositiveButton(Translator.get(Keys.ClearAction), () -> {
                        MessageFilterConfig.clearAllRulesAndBans();
                        notifyChanged.run();
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                Translator.get(Keys.FilterClearAllDone));
                    })
                    .setNegativeButton(Translator.get(Keys.Cancel), null)
                    .show());
            ioCard.addView(clearAllRow, matchWrap());

            LinearLayout.LayoutParams ioLp = matchWrap();
            ioLp.topMargin = dp(activity, 12);
            optionsTab.addView(ioCard, ioLp);

            // =================================================================
            // MASTER RE-RENDER CALLBACK
            // =================================================================
            renderAllHolder[0] = () -> {
                State st = MessageFilterConfig.getState();
                masterSwitch.setChecked(st.enabled, false);
                if (chatWhitelistSwitchHolder[0] != null) {
                    chatWhitelistSwitchHolder[0].setChecked(st.isChatWhitelisted(chatDialogId), false);
                }

                int hits = MessageFilterEngine.getSessionHitCount();
                if (hits > 0) {
                    hitsPill.setVisibility(View.VISIBLE);
                    hitsPill.setText(String.format(Locale.getDefault(), Translator.get(Keys.FilterSessionHits), hits));
                } else {
                    hitsPill.setVisibility(View.GONE);
                }
                rehideBtn.setVisibility(MessageFilterHooks.hasRevealedMessages() ? View.VISIBLE : View.GONE);

                for (int i = 0; i < displayModeVals.length; i++) {
                    styleChip(activity, p, dmChips[i], st.displayMode == displayModeVals[i]);
                }

                hideBlockedSwitch.setChecked(st.hideBlockedUsers, false);
                swMaskList.setChecked(st.maskChatListPreview, false);
                swBlockMedia.setChecked(st.blockMediaAutoDownload, false);
                swNotif.setChecked(st.suppressNotifications, false);
                swForward.setChecked(st.filterForwardSource, false);
                swOwn.setChecked(st.neverFilterOwnMessages, false);

                // Rebuild Rules List (clean empty state with Quick Templates, or clean scannable rule cards)
                rulesListContainer.removeAllViews();
                List<FilterRule> chatRules = new ArrayList<>();
                List<FilterRule> globalRules = new ArrayList<>();
                for (FilterRule r : st.rules) {
                    if (r == null) continue;
                    if (chatDialogId != 0L) {
                        if (r.includesChat(chatDialogId)) chatRules.add(r);
                        else if (r.hasCategoryScope()) globalRules.add(r);
                    } else {
                        globalRules.add(r);
                    }
                }

                if (chatRules.isEmpty() && globalRules.isEmpty()) {
                    LinearLayout emptyCard = createCard(activity, p);
                    emptyCard.setPadding(dp(activity, 16), dp(activity, 18), dp(activity, 16), dp(activity, 16));

                    TextView emptyTv = new TextView(activity);
                    emptyTv.setText(Translator.get(Keys.FilterNoRules));
                    emptyTv.setTextColor(p.textSecondary);
                    emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    emptyTv.setLineSpacing(dp(activity, 2), 1f);
                    emptyTv.setGravity(Gravity.CENTER);
                    emptyCard.addView(emptyTv, matchWrap());

                    TextView tplLabel = new TextView(activity);
                    tplLabel.setText(Translator.get(Keys.FilterPresetsTitle));
                    tplLabel.setTextColor(p.textMuted);
                    tplLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    tplLabel.setTypeface(mediumTf);
                    tplLabel.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                    tplLabel.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    LinearLayout.LayoutParams tlLp = matchWrap();
                    tlLp.topMargin = dp(activity, 14);
                    tlLp.bottomMargin = dp(activity, 8);
                    emptyCard.addView(tplLabel, tlLp);

                    WrapChipGroup tplGroup = new WrapChipGroup(activity, 7f, 7f, rtl);
                    for (PresetPack pack : MessageFilterConfig.getBuiltinPresets()) {
                        TextView tChip = makeChip(activity, p, mediumTf, "+ " + templateDisplayLabel(pack));
                        styleChip(activity, p, tChip, true);
                        tChip.setOnClickListener(v -> openRuleEditor.open(null, pack));
                        tplGroup.addView(tChip);
                    }
                    emptyCard.addView(tplGroup, matchWrap());
                    rulesListContainer.addView(emptyCard, matchWrap());
                } else {
                    if (chatDialogId != 0L && !chatRules.isEmpty()) {
                        LinearLayout chatCard = createCard(activity, p);
                        chatCard.addView(CreditsSheet.createSectionHeaderRow(
                                activity, p, mediumTf,
                                Translator.get(Keys.FilterSectionChatRules) + " (" + chatRules.size() + ")",
                                Color.rgb(59, 130, 246), UiDesign.ICON_MESSAGES));
                        for (FilterRule r : chatRules) {
                            chatCard.addView(CreditsSheet.createDivider(activity, p));
                            chatCard.addView(buildRuleRow(
                                    activity, p, mediumTf, rtl, errorColor, warnColor, successColor, r, chatDialogId, chatTitle,
                                    false, () -> openRuleEditor.open(r, null), notifyChanged));
                        }
                        rulesListContainer.addView(chatCard, matchWrap());
                    }

                    if (!globalRules.isEmpty()) {
                        LinearLayout gCard = createCard(activity, p);
                        String rulesHdrKey = chatDialogId != 0L
                                ? Keys.FilterSectionGlobalRules
                                : Keys.FilterTabRules;
                        gCard.addView(CreditsSheet.createSectionHeaderRow(
                                activity, p, mediumTf,
                                Translator.get(rulesHdrKey) + " (" + globalRules.size() + ")",
                                Color.rgb(139, 92, 246), UiDesign.ICON_MESSAGES));
                        for (FilterRule r : globalRules) {
                            gCard.addView(CreditsSheet.createDivider(activity, p));
                            boolean allowPerChatMute = chatDialogId != 0L
                                    && r.hasCategoryScope() && !r.includesChat(chatDialogId);
                            gCard.addView(buildRuleRow(
                                    activity, p, mediumTf, rtl, errorColor, warnColor, successColor, r, chatDialogId, chatTitle,
                                    allowPerChatMute, () -> openRuleEditor.open(r, null), notifyChanged));
                        }
                        LinearLayout.LayoutParams gcLp = matchWrap();
                        if (rulesListContainer.getChildCount() > 0) gcLp.topMargin = dp(activity, 12);
                        rulesListContainer.addView(gCard, gcLp);
                    }
                }

                // Rebuild Shadow Ban List
                banListContainer.removeAllViews();
                if (st.shadowBans.isEmpty()) {
                    banListContainer.addView(CreditsSheet.createDivider(activity, p));
                    TextView emptyBan = new TextView(activity);
                    emptyBan.setText(Translator.get(Keys.FilterShadowBanEmpty));
                    emptyBan.setTextColor(p.textSecondary);
                    emptyBan.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                    emptyBan.setGravity(Gravity.CENTER);
                    emptyBan.setPadding(dp(activity, 16), dp(activity, 16), dp(activity, 16), dp(activity, 16));
                    banListContainer.addView(emptyBan, matchWrap());
                } else {
                    for (ShadowBanEntry b : st.shadowBans) {
                        banListContainer.addView(CreditsSheet.createDivider(activity, p));
                        banListContainer.addView(buildRemovableItemRow(
                                activity, p, rtl,
                                b.getDisplayLabel(),
                                "ID " + b.peerId,
                                () -> {
                                    MessageFilterConfig.removeShadowBan(b.peerId);
                                    notifyChanged.run();
                                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                            Translator.get(Keys.FilterShadowBanRemoved));
                                }));
                    }
                }

                // Rebuild Whitelisted Chats Card
                whitelistChatsList.removeAllViews();
                if (st.whitelistedChats.isEmpty()) {
                    whitelistChatsCard.setVisibility(View.GONE);
                } else {
                    whitelistChatsCard.setVisibility(View.VISIBLE);
                    for (MessageFilterConfig.ChatRef chat : st.whitelistedChats) {
                        if (chat == null || chat.id == 0L) continue;
                        long did = chat.id;
                        String title = chat.title;
                        if (TextUtils.isEmpty(title)) {
                            title = MessageSnapshotExtractor.resolveLocalPeerTitle(did);
                        }
                        if (TextUtils.isEmpty(title)) {
                            title = "Chat " + did;
                        }
                        whitelistChatsList.addView(CreditsSheet.createDivider(activity, p));
                        whitelistChatsList.addView(buildRemovableItemRow(
                                activity, p, rtl, title, "ID " + did,
                                () -> {
                                    MessageFilterConfig.setChatWhitelisted(did, null, false);
                                    notifyChanged.run();
                                }));
                    }
                }

                runSandboxTest.run();
            };

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                View focused = sheet.dialog.getCurrentFocus();
                hideKeyboard(activity, focused != null ? focused : testEt);
                if (activeResolve[0] != null) {
                    activeResolve[0].cancel();
                    activeResolve[0] = null;
                }
                if (hideToastHolder[0] != null) {
                    mainHandler.removeCallbacks(hideToastHolder[0]);
                    hideToastHolder[0] = null;
                }
            });

            renderAllHolder[0].run();
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // =========================================================================
    // Unified Rule Editor Form (shared by Add/Edit Sub-Page & Message Context)
    // =========================================================================

    private static void openRuleEditorPage(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            int errorColor,
            int successColor,
            long chatDialogId,
            String chatTitle,
            FilterRule existingRule,
            PresetPack initialTemplate,
            TextView toastView,
            Handler mainHandler,
            Runnable[] hideToastHolder,
            Runnable onChanged) {
        final boolean isEditing = existingRule != null;
        final EditText[] activeInputHolder = new EditText[1];
        LinearLayout page = sheet.pushPage(
                Translator.get(isEditing ? Keys.FilterEditTitle : Keys.FilterAddTitle),
                () -> hideKeyboard(activity, activeInputHolder[0]));
        if (page == null) return;

        populateRuleEditorContent(
                activity, sheet, page, p, mediumTf, rtl, errorColor, successColor,
                chatDialogId, chatTitle, existingRule, initialTemplate, null,
                activeInputHolder, toastView, mainHandler, hideToastHolder,
                onChanged, sheet::popPage);
    }

    private static void populateRuleEditorContent(
            Activity activity,
            UiBottomSheet sheet,
            LinearLayout page,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            int errorColor,
            int successColor,
            long chatDialogId,
            String chatTitle,
            FilterRule existingRule,
            PresetPack initialTemplate,
            MessageSnapshot sourceSnapshot,
            EditText[] activeInputHolder,
            TextView toastView,
            Handler mainHandler,
            Runnable[] hideToastHolder,
            Runnable onChanged,
            Runnable onAfterSave) {
        final boolean isEditing = existingRule != null;

        // ---------------------------------------------------------------------
        // Card 0 (optional — only when opened from a specific message): Message Preview
        // ---------------------------------------------------------------------
        if (sourceSnapshot != null) {
            String preview = sourceSnapshot.combinedPreviewText();
            if (preview.length() > 160) {
                preview = preview.substring(0, 159) + "\u2026";
            }
            if (!TextUtils.isEmpty(preview) || !TextUtils.isEmpty(sourceSnapshot.senderName)) {
                LinearLayout previewCard = createCard(activity, p);
                previewCard.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 11));

                StringBuilder meta = new StringBuilder();
                if (!TextUtils.isEmpty(sourceSnapshot.senderName)) {
                    meta.append(sourceSnapshot.senderName);
                } else if (sourceSnapshot.senderId != 0L) {
                    meta.append("ID ").append(MessageFilterConfig.normalizePeerId(sourceSnapshot.senderId));
                }
                if (sourceSnapshot.forwarded && !TextUtils.isEmpty(sourceSnapshot.forwardSourceName)) {
                    if (meta.length() > 0) meta.append("  \u2192  ");
                    meta.append(sourceSnapshot.forwardSourceName);
                }
                if (meta.length() > 0) {
                    TextView metaTv = new TextView(activity);
                    metaTv.setText(meta.toString());
                    metaTv.setTextColor(p.accentBlue);
                    metaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    metaTv.setTypeface(mediumTf);
                    metaTv.setSingleLine(true);
                    metaTv.setEllipsize(TextUtils.TruncateAt.END);
                    metaTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                    metaTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    previewCard.addView(metaTv);
                }
                if (!TextUtils.isEmpty(preview)) {
                    TextView snippetTv = new TextView(activity);
                    snippetTv.setText(preview);
                    snippetTv.setTextColor(p.textSecondary);
                    snippetTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                    snippetTv.setMaxLines(3);
                    snippetTv.setEllipsize(TextUtils.TruncateAt.END);
                    snippetTv.setLineSpacing(dp(activity, 2), 1f);
                    snippetTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                    snippetTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    LinearLayout.LayoutParams sLp = matchWrap();
                    if (meta.length() > 0) sLp.topMargin = dp(activity, 4);
                    previewCard.addView(snippetTv, sLp);
                }
                page.addView(previewCard, matchWrap());
            }
        }

        // Initial form state (unified across Global Settings, In-Chat, and Message Context)
        int initialScopeMask = chatDialogId != 0L
                ? MessageFilterConfig.SCOPE_NONE
                : MessageFilterConfig.SCOPE_DEFAULT;
        java.util.Map<Long, String> initialTargetChats = new java.util.LinkedHashMap<>();
        if (chatDialogId != 0L) {
            initialTargetChats.put(
                    chatDialogId,
                    FilterScopePicker.resolveChatDisplayName(chatDialogId, chatTitle));
        }
        final boolean[] caseSensitive = {false};
        final int[] typeMask = {MessageFilterConfig.TYPE_MASK_ANY};
        String initialBlockPattern = "";
        String initialWhitePattern = "";
        String initialLabel = "";

        if (existingRule != null) {
            initialScopeMask = existingRule.getEffectiveChatScopeMask();
            initialTargetChats.clear();
            for (MessageFilterConfig.ChatRef c : existingRule.getIncludedChats()) {
                initialTargetChats.put(
                        c.id,
                        FilterScopePicker.resolveChatDisplayName(c.id, c.title));
            }
            caseSensitive[0] = existingRule.caseSensitive;
            typeMask[0] = existingRule.getEffectiveTypeMask();
            initialBlockPattern = existingRule.getEffectiveBlockPattern();
            initialWhitePattern = existingRule.getEffectiveWhitelistPattern();
            initialLabel = existingRule.label != null ? existingRule.label : "";
        } else if (initialTemplate != null && initialTemplate.rules != null && !initialTemplate.rules.isEmpty()) {
            FilterRule tpl = initialTemplate.rules.get(0);
            if (chatDialogId == 0L) {
                initialScopeMask = tpl.getEffectiveChatScopeMask();
            }
            caseSensitive[0] = tpl.caseSensitive;
            typeMask[0] = tpl.getEffectiveTypeMask();
            initialBlockPattern = tpl.getEffectiveBlockPattern();
            initialWhitePattern = tpl.getEffectiveWhitelistPattern();
            initialLabel = templateDisplayLabel(initialTemplate);
        }

        // ---------------------------------------------------------------------
        // Card 1: Unified Apply to (Channels / Groups / Private + Specific Chats Picker)
        // ---------------------------------------------------------------------
        final TextView[] editorErrorHolder = new TextView[1];
        FilterScopePicker scopePicker = new FilterScopePicker(
                activity, sheet, p, mediumTf, rtl, initialScopeMask, initialTargetChats,
                () -> hideKeyboard(activity, activeInputHolder[0]),
                () -> {
                    if (editorErrorHolder[0] != null) editorErrorHolder[0].setVisibility(View.GONE);
                });
        LinearLayout scopeCard = createCard(activity, p);
        scopeCard.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 14));
        scopeCard.addView(scopePicker.root, matchWrap());
        LinearLayout.LayoutParams scopeCardLp = matchWrap();
        if (page.getChildCount() > 0) scopeCardLp.topMargin = dp(activity, 10);
        page.addView(scopeCard, scopeCardLp);

        // ---------------------------------------------------------------------
        // Card 2: Keywords (Dual-Color Tag Editor + Message Suggestions or Presets)
        // ---------------------------------------------------------------------
        LinearLayout kwCard = createCard(activity, p);
        kwCard.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 14));

        LinearLayout kwHeaderRow = new LinearLayout(activity);
        kwHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        kwHeaderRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        kwHeaderRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView kwTitle = makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.FilterKeywordsTitle));
        TextView kwCountTv = new TextView(activity);
        kwCountTv.setTextColor(p.textMuted);
        kwCountTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        kwCountTv.setTypeface(mediumTf);
        kwHeaderRow.addView(kwTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        kwHeaderRow.addView(kwCountTv, wrapWrap());
        kwCard.addView(kwHeaderRow, matchWrap());

        TextView editorErrorTv = new TextView(activity);
        editorErrorHolder[0] = editorErrorTv;
        editorErrorTv.setTextColor(errorColor);
        editorErrorTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        editorErrorTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        editorErrorTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        editorErrorTv.setVisibility(View.GONE);

        final List<String> suggestions = sourceSnapshot != null
                ? MessageFilterEngine.extractSuggestedTokens(sourceSnapshot)
                : java.util.Collections.emptyList();
        final List<TextView> suggestionChips = new ArrayList<>();
        final LinearLayout[] sugSectionHolder = new LinearLayout[1];
        final KeywordTagEditor[] tagEditorHolder = new KeywordTagEditor[1];

        Runnable syncKeywordCount = () -> {
            if (tagEditorHolder[0] == null) return;
            int blkCnt = tagEditorHolder[0].getBlockCountIncludingPending();
            int whtCnt = tagEditorHolder[0].getWhitelistCount();
            if (blkCnt > 0 || whtCnt > 0) {
                SpannableStringBuilder sb = new SpannableStringBuilder();
                if (blkCnt > 0) {
                    appendColoredSegment(sb, String.format(Locale.getDefault(),
                            Translator.get(Keys.FilterRuleBlockCount), blkCnt), errorColor, p.textMuted);
                }
                if (whtCnt > 0) {
                    appendColoredSegment(sb, String.format(Locale.getDefault(),
                            Translator.get(Keys.FilterRuleWhitelistCount), whtCnt), successColor, p.textMuted);
                }
                kwCountTv.setText(sb);
                kwCountTv.setVisibility(View.VISIBLE);
            } else {
                kwCountTv.setVisibility(View.GONE);
            }
            if (!suggestionChips.isEmpty()) {
                int visibleCount = 0;
                for (int i = 0; i < suggestionChips.size() && i < suggestions.size(); i++) {
                    String tok = suggestions.get(i);
                    boolean picked = tagEditorHolder[0].hasBlockToken(tok)
                            || tagEditorHolder[0].hasWhitelistToken(tok);
                    suggestionChips.get(i).setVisibility(picked ? View.GONE : View.VISIBLE);
                    if (!picked) visibleCount++;
                }
                if (sugSectionHolder[0] != null) {
                    sugSectionHolder[0].setVisibility(visibleCount > 0 ? View.VISIBLE : View.GONE);
                }
            }
            editorErrorTv.setVisibility(View.GONE);
        };

        KeywordTagEditor tagEditor = new KeywordTagEditor(
                activity, p, mediumTf, rtl, syncKeywordCount,
                () -> UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                        Translator.get(Keys.FilterHoldPlusHint)));
        tagEditorHolder[0] = tagEditor;
        activeInputHolder[0] = tagEditor.inputEt;
        if (!initialBlockPattern.isEmpty() || !initialWhitePattern.isEmpty()) {
            tagEditor.setPatterns(initialBlockPattern, initialWhitePattern);
        }

        LinearLayout.LayoutParams teLp = matchWrap();
        teLp.topMargin = dp(activity, 8);
        kwCard.addView(tagEditor.root, teLp);

        LinearLayout.LayoutParams eeLp = matchWrap();
        eeLp.topMargin = dp(activity, 6);
        kwCard.addView(editorErrorTv, eeLp);

        // Quick Templates (normal add) OR Auto-Extracted Suggestions (message context)
        final EditText labelEt = buildInputField(activity, p, rtl, Translator.get(Keys.FilterLabelHint));
        if (!initialLabel.isEmpty()) {
            labelEt.setText(initialLabel);
        }

        boolean hasNonDefaultAdvanced = typeMask[0] != MessageFilterConfig.TYPE_MASK_ANY
                || caseSensitive[0]
                || !initialLabel.isEmpty();
        final boolean[] advExpanded = {hasNonDefaultAdvanced};

        final Runnable[] syncEditorUiHolder = new Runnable[1];
        if (sourceSnapshot != null && !suggestions.isEmpty()) {
            LinearLayout sugSection = new LinearLayout(activity);
            sugSection.setOrientation(LinearLayout.VERTICAL);
            sugSectionHolder[0] = sugSection;

            TextView sugTitle = makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.FilterQuickSuggestions));
            LinearLayout.LayoutParams stLp = matchWrap();
            stLp.bottomMargin = dp(activity, 6);
            sugSection.addView(sugTitle, stLp);

            WrapChipGroup sugGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
            for (String tok : suggestions) {
                TextView chip = makeChip(activity, p, mediumTf, tok);
                chip.setMaxWidth(dp(activity, 180));
                chip.setEllipsize(TextUtils.TruncateAt.END);
                styleChip(activity, p, chip, false);
                chip.setOnClickListener(v -> tagEditor.toggleBlockToken(tok));
                chip.setOnLongClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    tagEditor.toggleWhitelistToken(tok);
                    return true;
                });
                suggestionChips.add(chip);
                sugGroup.addView(chip);
            }
            sugSection.addView(sugGroup, matchWrap());

            LinearLayout.LayoutParams secLp = matchWrap();
            secLp.topMargin = dp(activity, 10);
            kwCard.addView(sugSection, secLp);
        } else if (sourceSnapshot == null && !isEditing) {
            TextView tplHdr = makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.FilterPresetsTitle));
            LinearLayout.LayoutParams thLp = matchWrap();
            thLp.topMargin = dp(activity, 12);
            thLp.bottomMargin = dp(activity, 6);
            kwCard.addView(tplHdr, thLp);

            HorizontalScrollView tplScroll = new HorizontalScrollView(activity);
            tplScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout tplRow = new LinearLayout(activity);
            tplRow.setOrientation(LinearLayout.HORIZONTAL);
            tplRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

            List<PresetPack> packs = MessageFilterConfig.getBuiltinPresets();
            for (int i = 0; i < packs.size(); i++) {
                PresetPack pack = packs.get(i);
                TextView tChip = makeChip(activity, p, mediumTf, templateDisplayLabel(pack));
                tChip.setOnClickListener(v -> {
                    if (pack.rules == null || pack.rules.isEmpty()) return;
                    FilterRule tpl = pack.rules.get(0);
                    caseSensitive[0] = tpl.caseSensitive;
                    typeMask[0] = tpl.getEffectiveTypeMask();
                    if (typeMask[0] != MessageFilterConfig.TYPE_MASK_ANY) {
                        advExpanded[0] = true;
                    }
                    tagEditor.setPatterns(tpl.getEffectiveBlockPattern(), tpl.getEffectiveWhitelistPattern());
                    labelEt.setText(templateDisplayLabel(pack));
                    if (syncEditorUiHolder[0] != null) syncEditorUiHolder[0].run();
                });
                tplRow.addView(tChip, i == 0 ? wrapWrap() : startMarginLp(activity, 6));
            }
            tplScroll.addView(tplRow);
            kwCard.addView(tplScroll, matchWrap());
        }

        LinearLayout.LayoutParams kwCardLp = matchWrap();
        if (page.getChildCount() > 0) kwCardLp.topMargin = dp(activity, 10);
        page.addView(kwCard, kwCardLp);

        // ---------------------------------------------------------------------
        // Card 3: Collapsible Advanced Options (Message Types, Case-sensitive, Optional Label)
        // ---------------------------------------------------------------------
        LinearLayout advCard = createCard(activity, p);

        LinearLayout advHeader = new LinearLayout(activity);
        advHeader.setOrientation(LinearLayout.HORIZONTAL);
        advHeader.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        advHeader.setGravity(Gravity.CENTER_VERTICAL);
        advHeader.setMinimumHeight(dp(activity, 48));
        advHeader.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        advHeader.setBackground(UiDesign.createRowRipple(p.ripple));

        TextView advTitleTv = new TextView(activity);
        advTitleTv.setText(Translator.get(Keys.FilterAdvancedTitle));
        advTitleTv.setTextColor(p.textPrimary);
        advTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        advTitleTv.setTypeface(mediumTf);
        advTitleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        advTitleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        TextView advSummaryTv = new TextView(activity);
        advSummaryTv.setTextColor(p.textMuted);
        advSummaryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        advSummaryTv.setSingleLine(true);
        advSummaryTv.setEllipsize(TextUtils.TruncateAt.END);
        advSummaryTv.setMaxWidth(dp(activity, 145));

        ImageView advChevron = new ImageView(activity);
        advChevron.setImageDrawable(UiDesign.UiIcons.chevronDown(p.textSecondary));
        advChevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);

        LinearLayout.LayoutParams atLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams asLp = wrapWrap();
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));
        if (rtl) {
            acLp.rightMargin = dp(activity, 6);
            asLp.rightMargin = dp(activity, 10);
            advHeader.addView(advChevron, acLp);
            advHeader.addView(advSummaryTv, asLp);
            advHeader.addView(advTitleTv, atLp);
        } else {
            atLp.rightMargin = dp(activity, 10);
            asLp.rightMargin = dp(activity, 6);
            advHeader.addView(advTitleTv, atLp);
            advHeader.addView(advSummaryTv, asLp);
            advHeader.addView(advChevron, acLp);
        }
        advCard.addView(advHeader, matchWrap());

        LinearLayout advBody = new LinearLayout(activity);
        advBody.setOrientation(LinearLayout.VERTICAL);

        // 3a. Multi-select Message Types
        advBody.addView(CreditsSheet.createDivider(activity, p));
        LinearLayout typeBox = new LinearLayout(activity);
        typeBox.setOrientation(LinearLayout.VERTICAL);
        typeBox.setPadding(dp(activity, 14), dp(activity, 11), dp(activity, 14), dp(activity, 12));

        LinearLayout typeHdrRow = new LinearLayout(activity);
        typeHdrRow.setOrientation(LinearLayout.HORIZONTAL);
        typeHdrRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        typeHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView typeTitleTv = makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.FilterTypeConditionTitle));
        TextView typeStatusTv = new TextView(activity);
        typeStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        typeStatusTv.setTypeface(mediumTf);
        typeStatusTv.setOnClickListener(v -> {
            if (typeMask[0] != MessageFilterConfig.TYPE_MASK_ANY) {
                typeMask[0] = MessageFilterConfig.TYPE_MASK_ANY;
                if (syncEditorUiHolder[0] != null) syncEditorUiHolder[0].run();
            }
        });
        typeHdrRow.addView(typeTitleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        typeHdrRow.addView(typeStatusTv, wrapWrap());
        typeBox.addView(typeHdrRow, matchWrap());

        TextView typeDescTv = makeFieldHint(activity, p, rtl, Translator.get(Keys.FilterTypeConditionDesc));
        LinearLayout.LayoutParams tdLp = matchWrap();
        tdLp.topMargin = dp(activity, 2);
        typeBox.addView(typeDescTv, tdLp);

        final int[] typeBits = {
                MessageFilterConfig.TYPE_BIT_LINK,
                MessageFilterConfig.TYPE_BIT_BUTTON,
                MessageFilterConfig.TYPE_BIT_MEDIA,
                MessageFilterConfig.TYPE_BIT_FORWARDED,
                MessageFilterConfig.TYPE_BIT_STICKER,
                MessageFilterConfig.TYPE_BIT_BOT
        };
        final String[] typeLabels = {
                Translator.get(Keys.FilterTypeLink),
                Translator.get(Keys.FilterTypeButton),
                Translator.get(Keys.FilterTypeMedia),
                Translator.get(Keys.FilterTypeForwarded),
                Translator.get(Keys.FilterTypeSticker),
                Translator.get(Keys.FilterTypeBot)
        };
        WrapChipGroup typeGroup = new WrapChipGroup(activity, 6f, 6f, rtl);
        final TextView[] typeChips = new TextView[typeBits.length];
        for (int i = 0; i < typeBits.length; i++) {
            final int bit = typeBits[i];
            typeChips[i] = makeChip(activity, p, mediumTf, typeLabels[i]);
            typeChips[i].setOnClickListener(v -> {
                typeMask[0] ^= bit;
                if (syncEditorUiHolder[0] != null) syncEditorUiHolder[0].run();
            });
            typeGroup.addView(typeChips[i]);
        }
        LinearLayout.LayoutParams tgLp = matchWrap();
        tgLp.topMargin = dp(activity, 8);
        typeBox.addView(typeGroup, tgLp);
        advBody.addView(typeBox, matchWrap());

        // 3b. Case-sensitive toggle row
        advBody.addView(CreditsSheet.createDivider(activity, p));
        LinearLayout caseRow = new LinearLayout(activity);
        caseRow.setOrientation(LinearLayout.HORIZONTAL);
        caseRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        caseRow.setGravity(Gravity.CENTER_VERTICAL);
        caseRow.setMinimumHeight(dp(activity, 48));
        caseRow.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        caseRow.setBackground(UiDesign.createRowRipple(p.ripple));

        TextView caseTv = new TextView(activity);
        caseTv.setText(Translator.get(Keys.FilterCaseSensitiveTitle));
        caseTv.setTextColor(p.textPrimary);
        caseTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        caseTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        caseTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        UiDesign.PillSwitchView caseSw = new UiDesign.PillSwitchView(activity, caseSensitive[0], p);
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams csSwLp = new LinearLayout.LayoutParams(dp(activity, 46), dp(activity, 27));
        if (rtl) {
            csSwLp.rightMargin = dp(activity, 12);
            caseRow.addView(caseSw, csSwLp);
            caseRow.addView(caseTv, ctLp);
        } else {
            ctLp.rightMargin = dp(activity, 12);
            caseRow.addView(caseTv, ctLp);
            caseRow.addView(caseSw, csSwLp);
        }
        caseRow.setOnClickListener(v -> {
            caseSensitive[0] = !caseSensitive[0];
            caseSw.setChecked(caseSensitive[0], true);
            if (syncEditorUiHolder[0] != null) syncEditorUiHolder[0].run();
        });
        advBody.addView(caseRow, matchWrap());

        // 3d. Optional label input
        advBody.addView(CreditsSheet.createDivider(activity, p));
        LinearLayout lblBox = new LinearLayout(activity);
        lblBox.setOrientation(LinearLayout.VERTICAL);
        lblBox.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 12));
        lblBox.addView(wrapInputWithClear(activity, p, rtl, labelEt), matchWrap());
        advBody.addView(lblBox, matchWrap());

        advCard.addView(advBody, matchWrap());
        advHeader.setOnClickListener(v -> {
            advExpanded[0] = !advExpanded[0];
            if (syncEditorUiHolder[0] != null) syncEditorUiHolder[0].run();
        });

        LinearLayout.LayoutParams advCardLp = matchWrap();
        advCardLp.topMargin = dp(activity, 10);
        page.addView(advCard, advCardLp);

        // ---------------------------------------------------------------------
        // Primary Save Button (+ Delete button when editing)
        // ---------------------------------------------------------------------
        float btnRadius = dp(activity, p.usesFloatingChrome ? 13f : 10f);
        TextView saveBtn = new TextView(activity);
        saveBtn.setText(Translator.get(Keys.FilterSaveRule));
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        saveBtn.setTypeface(mediumTf);
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, btnRadius));
        saveBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), btnRadius));
        UiDesign.attachPressScale(saveBtn);
        saveBtn.setOnClickListener(v -> {
            if (!scopePicker.hasAnyTarget()) {
                editorErrorTv.setText(Translator.get(Keys.FilterScopeEmpty));
                editorErrorTv.setVisibility(View.VISIBLE);
                return;
            }
            String blockPattern = tagEditor.getBlockPatternIncludingPending();
            String whitePattern = tagEditor.getWhitelistPattern();
            String rawLbl = labelEt.getText() != null ? labelEt.getText().toString().trim() : "";
            if (blockPattern.isEmpty() && whitePattern.isEmpty() && typeMask[0] == MessageFilterConfig.TYPE_MASK_ANY) {
                editorErrorTv.setText(Translator.get(Keys.FilterEmptyPattern));
                editorErrorTv.setVisibility(View.VISIBLE);
                return;
            }
            FilterRule rule = isEditing ? existingRule.copy() : new FilterRule(blockPattern);
            rule.pattern = blockPattern;
            rule.whitelistPattern = whitePattern;
            rule.label = rawLbl.isEmpty() ? null : rawLbl;
            rule.caseSensitive = caseSensitive[0];
            rule.typeMask = typeMask[0] & MessageFilterConfig.TYPE_MASK_ALL_KNOWN;
            rule.enabled = true;
            scopePicker.applyToRule(rule);
            if (!MessageFilterConfig.isEnabled()) {
                MessageFilterConfig.setEnabled(true);
                MessageFilterHooks.init();
            }
            boolean saved = MessageFilterConfig.addOrUpdateRule(rule);
            if (!saved) {
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                        Translator.get(Keys.FilterRuleDuplicate));
                return;
            }
            saveBtn.setEnabled(false);
            hideKeyboard(activity, tagEditor.inputEt);
            if (onChanged != null) onChanged.run();
            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                    Translator.get(Keys.FilterRuleSaved));
            if (onAfterSave != null) onAfterSave.run();
        });

        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
        saveLp.topMargin = dp(activity, 14);
        page.addView(saveBtn, saveLp);

        if (isEditing) {
            TextView delRuleBtn = new TextView(activity);
            delRuleBtn.setText(Translator.get(Keys.FilterDeleteRule));
            delRuleBtn.setTextColor(errorColor);
            delRuleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            delRuleBtn.setTypeface(mediumTf);
            delRuleBtn.setGravity(Gravity.CENTER);
            delRuleBtn.setBackground(UiDesign.createPillDrawable(p, btnRadius));
            delRuleBtn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, btnRadius));
            UiDesign.attachPressScale(delRuleBtn);
            delRuleBtn.setOnClickListener(v -> {
                hideKeyboard(activity, tagEditor.inputEt);
                MessageFilterConfig.removeRule(existingRule.id);
                if (onChanged != null) onChanged.run();
                if (onAfterSave != null) onAfterSave.run();
            });
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42));
            delLp.topMargin = dp(activity, 8);
            page.addView(delRuleBtn, delLp);
        }

        // Sync editor UI state
        syncEditorUiHolder[0] = () -> {
            int selectedTypeCount = 0;
            for (int i = 0; i < typeBits.length; i++) {
                boolean on = (typeMask[0] & typeBits[i]) != 0;
                if (on) selectedTypeCount++;
                styleChip(activity, p, typeChips[i], on);
            }
            if (selectedTypeCount == 0) {
                typeStatusTv.setVisibility(View.GONE);
            } else {
                typeStatusTv.setText(String.format(Locale.getDefault(),
                        Translator.get(Keys.FilterTypesSelected), selectedTypeCount));
                typeStatusTv.setTextColor(p.accentBlue);
                typeStatusTv.setVisibility(View.VISIBLE);
            }
            caseSw.setChecked(caseSensitive[0], false);

            advBody.setVisibility(advExpanded[0] ? View.VISIBLE : View.GONE);
            advChevron.setRotation(advExpanded[0] ? 180f : 0f);

            StringBuilder sum = new StringBuilder();
            if (typeMask[0] != MessageFilterConfig.TYPE_MASK_ANY) appendMeta(sum, formatTypeMaskShort(typeMask[0]));
            if (caseSensitive[0]) appendMeta(sum, Translator.get(Keys.FilterModeCase));
            advSummaryTv.setText(sum.length() > 0 ? sum.toString() : Translator.get(Keys.FilterAdvancedDefault));
            syncKeywordCount.run();
        };

        syncEditorUiHolder[0].run();
    }

    private static View buildQuickShadowBanRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            long peerId,
            String username,
            String displayName,
            boolean isForwardSource,
            TextView toastView,
            Handler mainHandler,
            Runnable[] hideToastHolder,
            Runnable onChanged) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 52));
        row.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(activity);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleTv.setTypeface(mediumTf);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        TextView subTv = new TextView(activity);
        subTv.setText(displayName + (username != null ? " (@" + username + ")" : ""));
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);
        textCol.addView(subTv);

        TextView badgeTv = new TextView(activity);
        badgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        badgeTv.setTypeface(mediumTf);
        badgeTv.setPadding(dp(activity, 11), dp(activity, 5), dp(activity, 11), dp(activity, 5));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(activity, 11));
        badgeTv.setBackground(badgeBg);

        Runnable syncBanUi = () -> {
            State st = MessageFilterConfig.getState();
            boolean banned = st.isShadowBanned(peerId);
            if (isForwardSource) {
                titleTv.setText(Translator.get(banned ? Keys.FilterUnbanForward : Keys.FilterShadowBanForward));
            } else {
                titleTv.setText(Translator.get(banned ? Keys.FilterUnbanSender : Keys.FilterShadowBanSender));
            }
            int dangerText = p.light ? ERROR_COLOR_LIGHT : ERROR_COLOR_DARK;
            titleTv.setTextColor(banned ? p.textPrimary : dangerText);
            badgeTv.setText(banned ? Translator.get(Keys.FilterReasonShadowBan) : Translator.get(Keys.FilterShadowBanAdd));
            badgeTv.setTextColor(banned ? p.accentBlue : dangerText);
            badgeBg.setColor(banned ? p.accentSoft : (p.light ? DANGER_BG_LIGHT : DANGER_BG_DARK));
        };
        syncBanUi.run();

        row.setOnClickListener(v -> {
            State st = MessageFilterConfig.getState();
            if (st.isShadowBanned(peerId)) {
                MessageFilterConfig.removeShadowBan(peerId);
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                        Translator.get(Keys.FilterShadowBanRemoved));
            } else {
                if (!MessageFilterConfig.isEnabled()) {
                    MessageFilterConfig.setEnabled(true);
                    MessageFilterHooks.init();
                }
                MessageFilterConfig.addShadowBan(peerId, username, displayName);
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                        Translator.get(Keys.FilterShadowBanAdded));
            }
            syncBanUi.run();
            if (onChanged != null) onChanged.run();
        });

        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams bLp = wrapWrap();
        if (rtl) {
            bLp.rightMargin = dp(activity, 10);
            row.addView(badgeTv, bLp);
            row.addView(textCol, tLp);
        } else {
            tLp.rightMargin = dp(activity, 10);
            row.addView(textCol, tLp);
            row.addView(badgeTv, bLp);
        }
        return row;
    }

    // =========================================================================
    // Rule List Row & Helpers
    // =========================================================================

    private static View buildRuleRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            int errorColor,
            int warnColor,
            int successColor,
            FilterRule rule,
            long contextDialogId,
            String contextChatTitle,
            boolean allowPerChatMute,
            Runnable onEdit,
            Runnable onChanged) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 56));
        row.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, allowPerChatMute ? 14 : 10), dp(activity, 10));
        row.setBackground(UiDesign.createRowRipple(p.ripple));
        row.setOnClickListener(v -> onEdit.run());

        boolean mutedInChat = allowPerChatMute && rule.excludesChat(contextDialogId);
        boolean dimmed = !rule.enabled || mutedInChat;

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(activity);
        titleTv.setText(rule.getDisplayLabel());
        titleTv.setTextColor(dimmed ? p.textMuted : p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleTv.setTypeface(mediumTf);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        // Color-coded natural-language summary line (red Block count + green Whitelist count + types)
        SpannableStringBuilder meta = new SpannableStringBuilder();
        int blkCount = MessageFilterConfig.parseKeywordTokens(rule.getEffectiveBlockPattern()).size();
        int whtCount = MessageFilterConfig.parseKeywordTokens(rule.getEffectiveWhitelistPattern()).size();
        int effTypeMask = rule.getEffectiveTypeMask();
        int mutedMetaColor = dimmed ? p.textMuted : p.textSecondary;

        if (blkCount > 0) {
            appendColoredSegment(meta,
                    String.format(Locale.getDefault(), Translator.get(Keys.FilterRuleBlockCount), blkCount),
                    dimmed ? p.textMuted : errorColor, mutedMetaColor);
        }
        if (whtCount > 0) {
            appendColoredSegment(meta,
                    String.format(Locale.getDefault(), Translator.get(Keys.FilterRuleWhitelistCount), whtCount),
                    dimmed ? p.textMuted : successColor, mutedMetaColor);
        }
        if (effTypeMask != MessageFilterConfig.TYPE_MASK_ANY) {
            appendColoredSegment(meta, formatTypeMaskShort(effTypeMask), mutedMetaColor, mutedMetaColor);
        }
        if (rule.caseSensitive) {
            appendColoredSegment(meta, Translator.get(Keys.FilterModeCase), mutedMetaColor, mutedMetaColor);
        }
        String scopeSum = FilterScopePicker.formatScopeSummary(rule);
        if (!scopeSum.isEmpty()) {
            appendColoredSegment(meta, scopeSum, mutedMetaColor, mutedMetaColor);
        }
        if (mutedInChat) {
            appendColoredSegment(meta, Translator.get(Keys.FilterExcludedInChat), warnColor, mutedMetaColor);
        }

        if (meta.length() > 0) {
            TextView subTv = new TextView(activity);
            subTv.setText(meta);
            subTv.setTextColor(mutedMetaColor);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            subTv.setSingleLine(true);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            textCol.addView(subTv);
        }

        boolean switchChecked = allowPerChatMute ? (rule.enabled && !mutedInChat) : rule.enabled;
        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, switchChecked, p);
        sw.setOnClickListener(v -> {
            if (allowPerChatMute) {
                if (!rule.enabled) {
                    MessageFilterConfig.setRuleEnabled(rule.id, true);
                    MessageFilterConfig.setRuleExcludedInChat(rule.id, contextDialogId, contextChatTitle, false);
                } else {
                    MessageFilterConfig.setRuleExcludedInChat(rule.id, contextDialogId, contextChatTitle, !mutedInChat);
                }
            } else {
                MessageFilterConfig.setRuleEnabled(rule.id, !rule.enabled);
            }
            onChanged.run();
        });

        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 26));

        if (allowPerChatMute) {
            if (rtl) {
                swLp.rightMargin = dp(activity, 10);
                row.addView(sw, swLp);
                row.addView(textCol, tLp);
            } else {
                tLp.rightMargin = dp(activity, 10);
                row.addView(textCol, tLp);
                row.addView(sw, swLp);
            }
        } else {
            ImageView delBtn = new ImageView(activity);
            delBtn.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
            delBtn.setScaleType(ImageView.ScaleType.CENTER);
            delBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 15)));
            delBtn.setOnClickListener(v -> {
                MessageFilterConfig.removeRule(rule.id);
                onChanged.run();
            });
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(dp(activity, 30), dp(activity, 30));
            if (rtl) {
                delLp.rightMargin = dp(activity, 6);
                swLp.rightMargin = dp(activity, 10);
                row.addView(delBtn, delLp);
                row.addView(sw, swLp);
                row.addView(textCol, tLp);
            } else {
                tLp.rightMargin = dp(activity, 10);
                swLp.rightMargin = dp(activity, 6);
                row.addView(textCol, tLp);
                row.addView(sw, swLp);
                row.addView(delBtn, delLp);
            }
        }
        return row;
    }

    private static View buildRemovableItemRow(
            Activity activity,
            UiDesign.Palette p,
            boolean rtl,
            String title,
            String subtitle,
            Runnable onRemove) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 48));
        row.setPadding(dp(activity, 14), dp(activity, 8), dp(activity, 10), dp(activity, 8));

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tTv.setSingleLine(true);
        tTv.setEllipsize(TextUtils.TruncateAt.END);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        col.addView(tTv);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sTv = new TextView(activity);
            sTv.setText(subtitle);
            sTv.setTextColor(p.textSecondary);
            sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            sTv.setSingleLine(true);
            sTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            col.addView(sTv);
        }

        ImageView remBtn = new ImageView(activity);
        remBtn.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
        remBtn.setScaleType(ImageView.ScaleType.CENTER);
        remBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 15)));
        remBtn.setOnClickListener(v -> onRemove.run());

        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(activity, 30), dp(activity, 30));
        if (rtl) {
            bLp.rightMargin = dp(activity, 10);
            row.addView(remBtn, bLp);
            row.addView(col, cLp);
        } else {
            cLp.rightMargin = dp(activity, 10);
            row.addView(col, cLp);
            row.addView(remBtn, bLp);
        }
        return row;
    }

    private static UiDesign.PillSwitchView addToggleRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            LinearLayout parent,
            String title,
            String subtitle,
            BoolGetter getter,
            BoolSetter setter,
            Runnable onChanged) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 48));
        row.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        col.addView(tTv);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sTv = new TextView(activity);
            sTv.setText(subtitle);
            sTv.setTextColor(p.textSecondary);
            sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            sTv.setLineSpacing(dp(activity, 1.5f), 1f);
            sTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            col.addView(sTv);
        }

        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(
                activity, getter.get(MessageFilterConfig.getState()), p);

        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 46), dp(activity, 27));
        if (rtl) {
            swLp.rightMargin = dp(activity, 12);
            row.addView(sw, swLp);
            row.addView(col, cLp);
        } else {
            cLp.rightMargin = dp(activity, 12);
            row.addView(col, cLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            State s = MessageFilterConfig.getMutableCopy();
            boolean next = !getter.get(s);
            setter.set(s, next);
            MessageFilterConfig.saveState(s);
            sw.setChecked(next, true);
            onChanged.run();
        });

        parent.addView(row, matchWrap());
        return sw;
    }

    // -------------------------------------------------------------------------
    // UI & IO helpers
    // -------------------------------------------------------------------------

    private static TextView makeFieldLabel(Context ctx, UiDesign.Palette p, Typeface tf, boolean rtl, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(tf);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        return tv;
    }

    private static TextView makeFieldHint(Context ctx, UiDesign.Palette p, boolean rtl, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(p.textMuted);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setLineSpacing(dp(ctx, 1.5f), 1f);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        return tv;
    }

    private static EditText buildInputField(Context ctx, UiDesign.Palette p, boolean rtl, String hint) {
        EditText et = new EditText(ctx);
        et.setBackground(null);
        et.setHint(hint);
        et.setTextColor(p.textPrimary);
        et.setHintTextColor(p.textMuted);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        et.setSingleLine(true);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        et.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        et.setPadding(dp(ctx, 2), dp(ctx, 8), dp(ctx, 2), dp(ctx, 8));
        return et;
    }

    private static LinearLayout wrapInputWithClear(Context ctx, UiDesign.Palette p, boolean rtl, EditText et) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setMinimumHeight(dp(ctx, 44));
        pill.setPadding(dp(ctx, 12), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2));
        pill.setBackground(UiDesign.createInsetSurfaceDrawable(
                p, dp(ctx, p.usesFloatingChrome ? 14f : 10f)));

        ImageView clear = new ImageView(ctx);
        clear.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
        clear.setScaleType(ImageView.ScaleType.CENTER);
        clear.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(ctx, 14)));
        clear.setVisibility(et.getText() != null && et.getText().length() > 0 ? View.VISIBLE : View.GONE);
        clear.setOnClickListener(v -> et.setText(""));
        et.addTextChangedListener(new SimpleTextWatcher(() ->
                clear.setVisibility(et.getText() != null && et.getText().length() > 0 ? View.VISIBLE : View.GONE)));

        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28));
        if (rtl) {
            clLp.rightMargin = dp(ctx, 6);
            pill.addView(clear, clLp);
            pill.addView(et, etLp);
        } else {
            etLp.rightMargin = dp(ctx, 6);
            pill.addView(et, etLp);
            pill.addView(clear, clLp);
        }
        return pill;
    }

    private static TextView makeChip(Context ctx, UiDesign.Palette p, Typeface tf, String text) {
        TextView chip = new TextView(ctx);
        chip.setText(text);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        chip.setTypeface(tf);
        chip.setSingleLine(true);
        chip.setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6));
        chip.setBackground(new GradientDrawable());
        chip.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(ctx, 13)));
        chip.setClipToOutline(true);
        UiDesign.attachPressScale(chip);
        styleChip(ctx, p, chip, false);
        return chip;
    }

    private static TextView makeActionPill(Context ctx, UiDesign.Palette p, Typeface tf, String text, boolean primary) {
        float r = dp(ctx, p.usesFloatingChrome ? 12f : 9f);
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(primary ? Color.WHITE : p.textPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(tf);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9));
        tv.setBackground(primary ? UiDesign.createPrimaryButtonDrawable(p, r) : UiDesign.createPillDrawable(p, r));
        tv.setForeground(UiDesign.createPillRippleOverlay(
                primary ? Color.argb(46, 255, 255, 255) : p.ripple, r));
        UiDesign.attachPressScale(tv);
        return tv;
    }

    private static void styleChip(Context ctx, UiDesign.Palette p, TextView chip, boolean selected) {
        GradientDrawable bg = (GradientDrawable) chip.getBackground();
        bg.setCornerRadius(dp(ctx, 13));
        bg.setColor(selected ? p.accentSoft : p.divider);
        bg.setStroke(
                selected ? Math.max(1, dp(ctx, 0.8f)) : 0,
                selected ? Color.argb(95, Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)) : Color.TRANSPARENT);
        chip.setTextColor(selected ? p.accentBlue : p.textSecondary);
    }

    private static String templateDisplayLabel(PresetPack pack) {
        if (pack == null) return "";
        if (!TextUtils.isEmpty(pack.labelKey)) {
            String t = Translator.get(pack.labelKey);
            if (!TextUtils.isEmpty(t) && !pack.labelKey.equals(t)) return t;
        }
        return pack.label != null ? pack.label : "";
    }

    private static void appendMeta(StringBuilder sb, String part) {
        if (TextUtils.isEmpty(part)) return;
        if (sb.length() > 0) sb.append(" \u00B7 ");
        sb.append(part);
    }

    private static void appendColoredSegment(
            SpannableStringBuilder sb, String text, int textColor, int sepColor) {
        if (TextUtils.isEmpty(text)) return;
        if (sb.length() > 0) {
            int sepStart = sb.length();
            sb.append(" \u00B7 ");
            sb.setSpan(new ForegroundColorSpan(sepColor), sepStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int start = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(textColor), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static String formatTypeMaskShort(int typeMask) {
        int m = typeMask & MessageFilterConfig.TYPE_MASK_ALL_KNOWN;
        if (m == 0) return "";
        int[] bits = {
                MessageFilterConfig.TYPE_BIT_LINK,
                MessageFilterConfig.TYPE_BIT_BUTTON,
                MessageFilterConfig.TYPE_BIT_MEDIA,
                MessageFilterConfig.TYPE_BIT_FORWARDED,
                MessageFilterConfig.TYPE_BIT_STICKER,
                MessageFilterConfig.TYPE_BIT_BOT
        };
        String[] labels = {
                Translator.get(Keys.FilterTypeLink),
                Translator.get(Keys.FilterTypeButton),
                Translator.get(Keys.FilterTypeMedia),
                Translator.get(Keys.FilterTypeForwarded),
                Translator.get(Keys.FilterTypeSticker),
                Translator.get(Keys.FilterTypeBot)
        };
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = 0; i < bits.length; i++) {
            if ((m & bits[i]) != 0) {
                if (count < 2) {
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(labels[i]);
                }
                count++;
            }
        }
        if (count > 2) {
            sb.append(" +").append(count - 2);
        }
        return sb.toString();
    }

    private static String readClipboard(Context ctx) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;
            CharSequence cs = clip.getItemAt(0).coerceToText(ctx);
            return cs != null ? cs.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void copyClipboard(Context ctx, String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && text != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
            }
        } catch (Throwable ignored) {}
    }

    private static void hideKeyboard(Context ctx, View v) {
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && v != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    private static LinearLayout createCard(Context ctx, UiDesign.Palette p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(ctx, p.cardRadiusDp)));
        card.setClipToOutline(true);
        return card;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams startMarginLp(Context ctx, float dpVal) {
        LinearLayout.LayoutParams lp = wrapWrap();
        lp.setMarginStart(dp(ctx, dpVal));
        return lp;
    }

    private static int dp(Context ctx, float v) {
        return CreditsSheet.dp(ctx, v);
    }

    private static final class SimpleTextWatcher implements TextWatcher {
        private final Runnable onAfter;

        SimpleTextWatcher(Runnable onAfter) {
            this.onAfter = onAfter;
        }

        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) { onAfter.run(); }
    }
}
