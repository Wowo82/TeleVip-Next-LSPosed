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
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.connections.ProxyScraper;
import com.magiii.televipnext.features.connections.ProxyScraperConfig;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Configuration bottom sheet for Proxy Scraper: toggles the feature live and provides
 * an inline channel composer with one-tap clipboard paste, live MTProto channel/proxy
 * verification before saving, and one-tap pruning of dead or non-proxy channels.
 */
public final class ProxyScraperSheet {

    @FunctionalInterface
    private interface IntGetter {
        int get();
    }

    @FunctionalInterface
    private interface IntSetter {
        void set(int value);
    }

    private static final int ERROR_COLOR_LIGHT = 0xFFD93025;
    private static final int ERROR_COLOR_DARK = 0xFFFF6B6B;

    private ProxyScraperSheet() {}

    public static void show(Context ctx, Runnable onChanged) {
        show(ctx, UiDesign.Palette.of(Theme.isLight()), onChanged);
    }

    public static void show(Context ctx, UiDesign.Palette p, Runnable onChanged) {
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            int errorColor = p.light ? ERROR_COLOR_LIGHT : ERROR_COLOR_DARK;
            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToastHolder = new Runnable[1];
            AtomicBoolean dismissed = new AtomicBoolean(false);
            AtomicBoolean busy = new AtomicBoolean(false);
            ProxyScraper.VerifyHandle[] activeHandle = new ProxyScraper.VerifyHandle[1];

            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.ProxyScraper), 0.90f, 720);
            sheet.enableKeyboardInsets();
            TextView toastView = sheet.attachToastOverlay();

            LinearLayout content = sheet.content;

            // 1. Master Toggle Card
            LinearLayout toggleCard = new LinearLayout(activity);
            toggleCard.setOrientation(LinearLayout.VERTICAL);
            toggleCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            toggleCard.setClipToOutline(true);

            // 2. Scrape Options Card (Max New Proxies + Multi-Channel Mode)
            LinearLayout optionsCard = new LinearLayout(activity);
            optionsCard.setOrientation(LinearLayout.VERTICAL);
            optionsCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            optionsCard.setClipToOutline(true);
            optionsCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.ProxyScraperOptionsTitle),
                    Color.rgb(175, 82, 222), UiDesign.ICON_SPARKLES));

            // 3. Source Channels Card
            LinearLayout sourcesCard = new LinearLayout(activity);
            sourcesCard.setOrientation(LinearLayout.VERTICAL);
            sourcesCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            sourcesCard.setClipToOutline(true);

            // Section header with live count indicator (e.g. 1/10)
            LinearLayout headerRow = CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.ProxyScraperSourcesTitle),
                    Color.rgb(14, 165, 233), UiDesign.ICON_CONNECTIONS);
            TextView countTv = new TextView(activity);
            countTv.setTextColor(p.textMuted);
            countTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            countTv.setTypeface(mediumTf);
            View spacer = new View(activity);
            LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(0, 1, 1f);
            if (rtl) {
                headerRow.addView(spacer, 0, spacerLp);
                headerRow.addView(countTv, 0);
            } else {
                headerRow.addView(spacer, spacerLp);
                headerRow.addView(countTv);
            }
            sourcesCard.addView(headerRow);
            sourcesCard.addView(CreditsSheet.createDivider(activity, p));

            // Inline Add-Channel Composer (no stacked modal dialog)
            LinearLayout composerBox = new LinearLayout(activity);
            composerBox.setOrientation(LinearLayout.VERTICAL);
            composerBox.setPadding(CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12),
                    CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12));

            LinearLayout inputPill = new LinearLayout(activity);
            inputPill.setOrientation(LinearLayout.HORIZONTAL);
            inputPill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            inputPill.setGravity(Gravity.CENTER_VERTICAL);
            inputPill.setMinimumHeight(CreditsSheet.dp(activity, 44));
            inputPill.setPadding(CreditsSheet.dp(activity, 12), CreditsSheet.dp(activity, 2),
                    CreditsSheet.dp(activity, 8), CreditsSheet.dp(activity, 2));
            inputPill.setBackground(UiDesign.createInsetSurfaceDrawable(
                    p, CreditsSheet.dp(activity, p.usesFloatingChrome ? 14f : 10f)));

            EditText inputEt = new EditText(activity);
            inputEt.setBackground(null);
            inputEt.setHint("@" + ProxyScraperConfig.DEFAULT_CHANNEL_USERNAME);
            inputEt.setTextColor(p.textPrimary);
            inputEt.setHintTextColor(p.textMuted);
            inputEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            inputEt.setSingleLine(true);
            inputEt.setImeOptions(EditorInfo.IME_ACTION_DONE);
            inputEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            inputEt.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            inputEt.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            inputEt.setPadding(CreditsSheet.dp(activity, 2), CreditsSheet.dp(activity, 8),
                    CreditsSheet.dp(activity, 2), CreditsSheet.dp(activity, 8));

            ImageView clearBtn = new ImageView(activity);
            clearBtn.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
            clearBtn.setScaleType(ImageView.ScaleType.CENTER);
            clearBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, CreditsSheet.dp(activity, 14)));
            clearBtn.setVisibility(View.GONE);

            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                    CreditsSheet.dp(activity, 28), CreditsSheet.dp(activity, 28));
            if (rtl) {
                clearLp.rightMargin = CreditsSheet.dp(activity, 6);
                inputPill.addView(clearBtn, clearLp);
                inputPill.addView(inputEt, etLp);
            } else {
                etLp.rightMargin = CreditsSheet.dp(activity, 6);
                inputPill.addView(inputEt, etLp);
                inputPill.addView(clearBtn, clearLp);
            }
            composerBox.addView(inputPill, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Action buttons row: [Quick Paste] [Verify & Add]
            float btnRadius = CreditsSheet.dp(activity, p.usesFloatingChrome ? 12f : 9f);
            LinearLayout actionRow = new LinearLayout(activity);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            actionRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView pasteBtn = new TextView(activity);
            pasteBtn.setText(Translator.get(Keys.ProxyScraperPaste));
            pasteBtn.setTextColor(p.textPrimary);
            pasteBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            pasteBtn.setTypeface(mediumTf);
            pasteBtn.setGravity(Gravity.CENTER);
            pasteBtn.setSingleLine(true);
            pasteBtn.setEllipsize(TextUtils.TruncateAt.END);
            pasteBtn.setPadding(CreditsSheet.dp(activity, 16), 0, CreditsSheet.dp(activity, 16), 0);
            pasteBtn.setBackground(UiDesign.createPillDrawable(p, btnRadius));
            pasteBtn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, btnRadius));
            UiDesign.attachPressScale(pasteBtn);

            TextView addBtn = new TextView(activity);
            addBtn.setText(Translator.get(Keys.ProxyScraperAddChannel));
            addBtn.setTextColor(Color.WHITE);
            addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            addBtn.setTypeface(mediumTf);
            addBtn.setGravity(Gravity.CENTER);
            addBtn.setSingleLine(true);
            addBtn.setEllipsize(TextUtils.TruncateAt.END);
            addBtn.setPadding(CreditsSheet.dp(activity, 14), 0, CreditsSheet.dp(activity, 14), 0);
            addBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, btnRadius));
            addBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), btnRadius));
            UiDesign.attachPressScale(addBtn);

            int btnH = CreditsSheet.dp(activity, 38);
            LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, btnH);
            LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(0, btnH, 1f);
            if (rtl) {
                addLp.rightMargin = CreditsSheet.dp(activity, 8);
                actionRow.addView(addBtn, addLp);
                actionRow.addView(pasteBtn, pasteLp);
            } else {
                pasteLp.rightMargin = CreditsSheet.dp(activity, 8);
                actionRow.addView(pasteBtn, pasteLp);
                actionRow.addView(addBtn, addLp);
            }
            LinearLayout.LayoutParams actionRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actionRowLp.topMargin = CreditsSheet.dp(activity, 8);
            composerBox.addView(actionRow, actionRowLp);

            TextView statusTv = new TextView(activity);
            statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            statusTv.setLineSpacing(CreditsSheet.dp(activity, 2), 1.0f);
            statusTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            statusTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            statusTv.setVisibility(View.GONE);
            LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            statusLp.topMargin = CreditsSheet.dp(activity, 7);
            composerBox.addView(statusTv, statusLp);

            sourcesCard.addView(composerBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Dynamic list of saved verified channels
            LinearLayout channelsContainer = new LinearLayout(activity);
            channelsContainer.setOrientation(LinearLayout.VERTICAL);
            sourcesCard.addView(channelsContainer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Check & prune non-proxy channels row
            sourcesCard.addView(CreditsSheet.createDivider(activity, p));
            LinearLayout verifyAllRow = new LinearLayout(activity);
            verifyAllRow.setOrientation(LinearLayout.HORIZONTAL);
            verifyAllRow.setGravity(Gravity.CENTER);
            verifyAllRow.setMinimumHeight(CreditsSheet.dp(activity, 46));
            verifyAllRow.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 10),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 10));
            verifyAllRow.setBackground(UiDesign.createRowRipple(p.ripple));

            TextView verifyAllTv = new TextView(activity);
            verifyAllTv.setText(Translator.get(Keys.ProxyScraperVerifyAll));
            verifyAllTv.setTypeface(mediumTf);
            verifyAllTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            verifyAllRow.addView(verifyAllTv);
            sourcesCard.addView(verifyAllRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Reset to Default row
            sourcesCard.addView(CreditsSheet.createDivider(activity, p));
            LinearLayout resetRow = new LinearLayout(activity);
            resetRow.setOrientation(LinearLayout.HORIZONTAL);
            resetRow.setGravity(Gravity.CENTER);
            resetRow.setMinimumHeight(CreditsSheet.dp(activity, 46));
            resetRow.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 10),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 10));
            resetRow.setBackground(UiDesign.createRowRipple(p.ripple));

            TextView resetTv = new TextView(activity);
            resetTv.setText(Translator.get(Keys.ProxyScraperSourcesReset));
            resetTv.setTypeface(mediumTf);
            resetTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            resetRow.addView(resetTv);
            sourcesCard.addView(resetRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            final List<Runnable> chipSyncTasks = new ArrayList<>();
            final Runnable[] renderUiHolder = new Runnable[1];
            final Runnable notifyChanged = () -> {
                renderUiHolder[0].run();
                if (onChanged != null) {
                    onChanged.run();
                }
            };

            final Runnable clearStatus = () -> {
                statusTv.setText("");
                statusTv.setVisibility(View.GONE);
            };

            optionsCard.addView(CreditsSheet.createDivider(activity, p));
            String[] countTitles = new String[ProxyScraperConfig.MAX_COUNT_OPTIONS.length];
            for (int i = 0; i < ProxyScraperConfig.MAX_COUNT_OPTIONS.length; i++) {
                countTitles[i] = String.valueOf(ProxyScraperConfig.MAX_COUNT_OPTIONS[i]);
            }
            chipSyncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, optionsCard,
                    Translator.get(Keys.ProxyScraperMaxCountTitle),
                    countTitles,
                    ProxyScraperConfig.MAX_COUNT_OPTIONS,
                    ProxyScraperConfig::getMaxCount,
                    ProxyScraperConfig::setMaxCount,
                    notifyChanged));

            optionsCard.addView(CreditsSheet.createDivider(activity, p));
            chipSyncTasks.add(buildChipRow(
                    activity, p, mediumTf, rtl, optionsCard,
                    Translator.get(Keys.ProxyScraperFetchModeTitle),
                    new String[]{
                            Translator.get(Keys.ProxyScraperModeRoundRobin),
                            Translator.get(Keys.ProxyScraperModeSequential)
                    },
                    new int[]{
                            ProxyScraperConfig.MODE_ROUND_ROBIN,
                            ProxyScraperConfig.MODE_SEQUENTIAL
                    },
                    ProxyScraperConfig::getFetchMode,
                    ProxyScraperConfig::setFetchMode,
                    notifyChanged));

            renderUiHolder[0] = () -> {
                for (Runnable sync : chipSyncTasks) {
                    sync.run();
                }
                boolean enabled = ProxyScraperConfig.isEnabled();
                boolean isBusy = busy.get();
                List<String> channels = ProxyScraperConfig.getChannels();
                float detailAlpha = enabled ? 1.0f : 0.55f;
                optionsCard.setAlpha(detailAlpha);
                sourcesCard.setAlpha(detailAlpha);
                countTv.setText(channels.size() + "/" + ProxyScraperConfig.MAX_SOURCE_CHANNELS);

                boolean canAdd = !isBusy && channels.size() < ProxyScraperConfig.MAX_SOURCE_CHANNELS;
                inputEt.setEnabled(!isBusy);
                pasteBtn.setEnabled(!isBusy);
                pasteBtn.setAlpha(isBusy ? 0.55f : 1.0f);
                addBtn.setEnabled(canAdd);
                addBtn.setAlpha(canAdd ? 1.0f : 0.55f);
                if (!isBusy) {
                    addBtn.setText(Translator.get(Keys.ProxyScraperAddChannel));
                    verifyAllTv.setText(Translator.get(Keys.ProxyScraperVerifyAll));
                }

                channelsContainer.removeAllViews();
                for (String ch : channels) {
                    channelsContainer.addView(CreditsSheet.createDivider(activity, p));
                    boolean removable = !isBusy && ProxyScraperConfig.canRemoveChannel(channels, ch);
                    channelsContainer.addView(buildChannelRow(
                            activity, p, rtl, ch, removable, () -> {
                                if (busy.get()) return;
                                ProxyScraperConfig.removeChannel(ch);
                                ProxyScraper.refreshActiveInstances();
                                clearStatus.run();
                                notifyChanged.run();
                            }));
                }

                verifyAllTv.setTextColor(!isBusy ? p.accentBlue : p.textMuted);
                verifyAllRow.setEnabled(!isBusy);
                verifyAllRow.setClickable(!isBusy);
                verifyAllRow.setAlpha(!isBusy ? 1.0f : 0.55f);

                boolean customized = !isBusy && ProxyScraperConfig.isCustomized(channels);
                resetTv.setTextColor(customized ? p.accentBlue : p.textMuted);
                resetRow.setEnabled(customized);
                resetRow.setClickable(customized);
                resetRow.setAlpha(customized ? 1.0f : 0.55f);
            };

            clearBtn.setOnClickListener(v -> {
                if (busy.get()) return;
                inputEt.setText("");
                clearStatus.run();
            });

            inputEt.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override
                public void afterTextChanged(Editable s) {
                    boolean hasText = s != null && s.length() > 0;
                    clearBtn.setVisibility(hasText ? View.VISIBLE : View.GONE);
                    if (!busy.get() && statusTv.getVisibility() == View.VISIBLE) {
                        clearStatus.run();
                    }
                }
            });

            // One-tap clipboard paste with smart @channel / t.me extraction
            pasteBtn.setOnClickListener(v -> {
                if (busy.get()) return;
                String clip = readClipboardText(activity);
                if (TextUtils.isEmpty(clip)) {
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                            Translator.get(Keys.ProxyScraperClipboardEmpty));
                    return;
                }
                String extracted = ProxyScraperConfig.extractChannelsForPaste(clip);
                if (TextUtils.isEmpty(extracted)) {
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                            Translator.get(Keys.ProxyScraperClipboardEmpty));
                    return;
                }
                inputEt.setText(extracted);
                inputEt.setSelection(extracted.length());
                clearStatus.run();
            });

            // Verify via native MTProto before adding
            Runnable submitAdd = () -> {
                if (busy.get()) return;
                hideKeyboard(activity, inputEt);
                String raw = inputEt.getText() != null ? inputEt.getText().toString() : "";
                List<String> parsed = ProxyScraperConfig.parseValidTokens(raw);
                if (parsed.isEmpty()) {
                    showInlineStatus(statusTv, errorColor, Translator.get(Keys.ProxyScraperInvalidChannel));
                    return;
                }

                List<String> existing = ProxyScraperConfig.getChannels();
                int remainingSlots = ProxyScraperConfig.MAX_SOURCE_CHANNELS - existing.size();
                if (remainingSlots <= 0) {
                    String msg = String.format(
                            Locale.getDefault(),
                            Translator.get(Keys.ProxyScraperSourcesLimit),
                            ProxyScraperConfig.MAX_SOURCE_CHANNELS);
                    showInlineStatus(statusTv, errorColor, msg);
                    return;
                }

                Set<String> existingLower = new HashSet<>();
                for (String ch : existing) {
                    existingLower.add(ch.toLowerCase(Locale.US));
                }
                List<String> toVerify = new ArrayList<>();
                int duplicates = 0;
                for (String cand : parsed) {
                    if (existingLower.contains(cand.toLowerCase(Locale.US))) {
                        duplicates++;
                    } else if (toVerify.size() < remainingSlots) {
                        toVerify.add(cand);
                    }
                }
                if (toVerify.isEmpty()) {
                    String msg = duplicates > 0
                            ? Translator.get(Keys.ProxyScraperChannelExists)
                            : String.format(Locale.getDefault(),
                                    Translator.get(Keys.ProxyScraperSourcesLimit),
                                    ProxyScraperConfig.MAX_SOURCE_CHANNELS);
                    showInlineStatus(statusTv, errorColor, msg);
                    return;
                }

                busy.set(true);
                addBtn.setText(Translator.get(Keys.ProxyScraperVerifying));
                renderUiHolder[0].run();

                List<String> verifiedNames = new ArrayList<>();
                int[] lastProxyCount = {0};
                List<ProxyScraper.ChannelVerifyResult> failures = new ArrayList<>();

                verifyCandidatesSequentially(
                        toVerify, 0, verifiedNames, lastProxyCount, failures,
                        dismissed, activeHandle,
                        (idx, total, chName) -> {
                            String prog = total > 1
                                    ? Translator.get(Keys.ProxyScraperVerifying)
                                            + " (" + (idx + 1) + "/" + total + ") @" + chName
                                    : Translator.get(Keys.ProxyScraperVerifying) + " @" + chName;
                            showInlineStatus(statusTv, p.accentBlue, prog);
                        },
                        () -> {
                            activeHandle[0] = null;
                            if (dismissed.get()) return;
                            busy.set(false);

                            if (!verifiedNames.isEmpty()) {
                                ProxyScraperConfig.MergeResult merged = ProxyScraperConfig.addVerifiedChannels(verifiedNames);
                                ProxyScraper.refreshActiveInstances();
                                inputEt.setText("");
                                if (failures.isEmpty()) {
                                    clearStatus.run();
                                } else {
                                    showInlineStatus(statusTv, errorColor, formatFailureMessage(failures.get(0)));
                                }
                                notifyChanged.run();

                                String toast;
                                if (verifiedNames.size() == 1 && merged.addedCount == 1) {
                                    toast = String.format(
                                            Locale.getDefault(),
                                            Translator.get(Keys.ProxyScraperChannelAdded),
                                            verifiedNames.get(0),
                                            lastProxyCount[0]);
                                } else {
                                    toast = String.format(
                                            Locale.getDefault(),
                                            Translator.get(Keys.ProxyScraperSourcesSaved),
                                            merged.channels.size());
                                }
                                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, toast);
                            } else {
                                renderUiHolder[0].run();
                                if (!failures.isEmpty()) {
                                    showInlineStatus(statusTv, errorColor, formatFailureMessage(failures.get(0)));
                                } else {
                                    showInlineStatus(statusTv, errorColor, Translator.get(Keys.ProxyScraperVerifyFailed));
                                }
                            }
                        });
            };

            addBtn.setOnClickListener(v -> submitAdd.run());
            inputEt.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    submitAdd.run();
                    return true;
                }
                return false;
            });

            // One-tap check all configured channels and remove any dead / non-proxy ones
            verifyAllRow.setOnClickListener(v -> {
                if (busy.get()) return;
                hideKeyboard(activity, inputEt);
                List<String> current = ProxyScraperConfig.getChannels();
                if (current.isEmpty()) return;

                busy.set(true);
                renderUiHolder[0].run();

                List<String> deadList = new ArrayList<>();
                int[] netErrors = {0};
                verifyAllSequentially(
                        current, 0, deadList, netErrors, dismissed, activeHandle,
                        (idx, total, chName) -> {
                            String prog = Translator.get(Keys.ProxyScraperVerifying)
                                    + " (" + (idx + 1) + "/" + total + ") @" + chName;
                            verifyAllTv.setText(prog);
                            showInlineStatus(statusTv, p.accentBlue, prog);
                        },
                        () -> {
                            activeHandle[0] = null;
                            if (dismissed.get()) return;
                            busy.set(false);
                            clearStatus.run();

                            int pruned = 0;
                            if (!deadList.isEmpty()) {
                                ProxyScraperConfig.PruneResult pr = ProxyScraperConfig.pruneChannels(deadList);
                                pruned = pr.removedCount;
                                ProxyScraper.clearChannelCache();
                                ProxyScraper.refreshActiveInstances();
                            }
                            notifyChanged.run();

                            String msg;
                            if (pruned > 0) {
                                msg = String.format(
                                        Locale.getDefault(),
                                        Translator.get(Keys.ProxyScraperChannelsPruned),
                                        pruned);
                            } else if (netErrors[0] > 0) {
                                msg = Translator.get(Keys.ProxyScraperVerifyFailed);
                            } else {
                                msg = String.format(
                                        Locale.getDefault(),
                                        Translator.get(Keys.ProxyScraperAllValid),
                                        ProxyScraperConfig.getChannels().size());
                            }
                            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                        });
            });

            resetRow.setOnClickListener(v -> {
                if (busy.get() || !ProxyScraperConfig.isCustomized()) return;
                ProxyScraperConfig.resetToDefault();
                ProxyScraper.clearChannelCache();
                ProxyScraper.refreshActiveInstances();
                clearStatus.run();
                notifyChanged.run();
                String msg = String.format(
                        Locale.getDefault(), Translator.get(Keys.ProxyScraperSourcesSaved), 1);
                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
            });

            // Build master toggle row & scope hint
            LinearLayout toggleRow = new LinearLayout(activity);
            toggleRow.setOrientation(LinearLayout.HORIZONTAL);
            toggleRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            toggleRow.setGravity(Gravity.CENTER_VERTICAL);
            toggleRow.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11));
            toggleRow.setMinimumHeight(CreditsSheet.dp(activity, 48));
            toggleRow.setBackground(UiDesign.createRowRipple(p.ripple));

            TextView titleTv = new TextView(activity);
            titleTv.setText(Translator.get(Keys.ProxyScraper));
            titleTv.setTextColor(p.textPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, ProxyScraperConfig.isEnabled(), p);
            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                    CreditsSheet.dp(activity, 48), CreditsSheet.dp(activity, 28));
            if (rtl) {
                swLp.rightMargin = CreditsSheet.dp(activity, 14);
                toggleRow.addView(sw, swLp);
                toggleRow.addView(titleTv, textLp);
            } else {
                textLp.rightMargin = CreditsSheet.dp(activity, 14);
                toggleRow.addView(titleTv, textLp);
                toggleRow.addView(sw, swLp);
            }
            toggleRow.setOnClickListener(v -> {
                boolean next = !sw.isChecked();
                sw.setChecked(next, true);
                ProxyScraperConfig.setEnabled(next);
                notifyChanged.run();
            });
            toggleCard.addView(toggleRow);

            TextView hintTv = new TextView(activity);
            hintTv.setText(Translator.get(Keys.ProxyScraper + "Desc"));
            hintTv.setTextColor(p.textSecondary);
            hintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            hintTv.setLineSpacing(CreditsSheet.dp(activity, 2), 1.0f);
            hintTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            hintTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            hintTv.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 2),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 13));
            toggleCard.addView(hintTv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            content.addView(toggleCard, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams optionsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            optionsLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(optionsCard, optionsLp);

            LinearLayout.LayoutParams sourcesLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sourcesLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(sourcesCard, sourcesLp);

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                hideKeyboard(activity, inputEt);
                if (activeHandle[0] != null) {
                    activeHandle[0].cancel();
                    activeHandle[0] = null;
                }
                if (hideToastHolder[0] != null) {
                    mainHandler.removeCallbacks(hideToastHolder[0]);
                    hideToastHolder[0] = null;
                }
            });

            renderUiHolder[0].run();
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    @FunctionalInterface
    private interface ProgressCallback {
        void onStep(int index, int total, String channelName);
    }

    private static void verifyCandidatesSequentially(
            List<String> candidates,
            int index,
            List<String> verifiedNames,
            int[] lastProxyCount,
            List<ProxyScraper.ChannelVerifyResult> failures,
            AtomicBoolean dismissed,
            ProxyScraper.VerifyHandle[] activeHandle,
            ProgressCallback progress,
            Runnable onComplete) {
        if (dismissed.get() || index >= candidates.size()) {
            onComplete.run();
            return;
        }
        String cand = candidates.get(index);
        progress.onStep(index, candidates.size(), cand);
        activeHandle[0] = ProxyScraper.verifyChannel(cand, result -> {
            if (dismissed.get()) return;
            if (result.status == ProxyScraper.VerifyStatus.OK) {
                verifiedNames.add(result.username);
                lastProxyCount[0] = result.proxyCount;
            } else {
                failures.add(result);
            }
            verifyCandidatesSequentially(
                    candidates, index + 1, verifiedNames, lastProxyCount, failures,
                    dismissed, activeHandle, progress, onComplete);
        });
    }

    private static void verifyAllSequentially(
            List<String> channels,
            int index,
            List<String> deadList,
            int[] netErrors,
            AtomicBoolean dismissed,
            ProxyScraper.VerifyHandle[] activeHandle,
            ProgressCallback progress,
            Runnable onComplete) {
        if (dismissed.get() || index >= channels.size()) {
            onComplete.run();
            return;
        }
        String ch = channels.get(index);
        progress.onStep(index, channels.size(), ch);
        activeHandle[0] = ProxyScraper.verifyChannel(ch, result -> {
            if (dismissed.get()) return;
            if (result.status == ProxyScraper.VerifyStatus.NOT_FOUND
                    || result.status == ProxyScraper.VerifyStatus.NO_PROXIES) {
                deadList.add(ch);
            } else if (result.status == ProxyScraper.VerifyStatus.NETWORK_ERROR) {
                netErrors[0]++;
            }
            verifyAllSequentially(channels, index + 1, deadList, netErrors, dismissed, activeHandle, progress, onComplete);
        });
    }

    private static String formatFailureMessage(ProxyScraper.ChannelVerifyResult res) {
        if (res == null) return Translator.get(Keys.ProxyScraperVerifyFailed);
        switch (res.status) {
            case NOT_FOUND:
                return String.format(Locale.getDefault(),
                        Translator.get(Keys.ProxyScraperChannelNotFound), res.username);
            case NO_PROXIES:
                return String.format(Locale.getDefault(),
                        Translator.get(Keys.ProxyScraperChannelNoProxies), res.username);
            default:
                return Translator.get(Keys.ProxyScraperVerifyFailed);
        }
    }

    private static void showInlineStatus(TextView tv, int color, String text) {
        tv.setTextColor(color);
        tv.setText(text);
        tv.setVisibility(View.VISIBLE);
    }

    private static String readClipboardText(Context ctx) {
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

    private static void hideKeyboard(Context ctx, View focusView) {
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && focusView != null) {
                imm.hideSoftInputFromWindow(focusView.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {}
    }

    private static View buildChannelRow(
            Activity activity,
            UiDesign.Palette p,
            boolean rtl,
            String username,
            boolean removable,
            Runnable onRemove) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(CreditsSheet.dp(activity, 48));
        row.setPadding(CreditsSheet.dp(activity, rtl ? 12 : 16), CreditsSheet.dp(activity, 8),
                CreditsSheet.dp(activity, rtl ? 16 : 12), CreditsSheet.dp(activity, 8));

        TextView nameTv = new TextView(activity);
        nameTv.setText("@" + username);
        nameTv.setTextColor(p.textPrimary);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        nameTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (!removable) {
            row.addView(nameTv, nameLp);
            return row;
        }

        ImageView removeBtn = new ImageView(activity);
        removeBtn.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
        removeBtn.setScaleType(ImageView.ScaleType.CENTER);
        removeBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, CreditsSheet.dp(activity, 16)));
        removeBtn.setOnClickListener(v -> onRemove.run());

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                CreditsSheet.dp(activity, 32), CreditsSheet.dp(activity, 32));
        if (rtl) {
            btnLp.rightMargin = CreditsSheet.dp(activity, 10);
            row.addView(removeBtn, btnLp);
            row.addView(nameTv, nameLp);
        } else {
            nameLp.rightMargin = CreditsSheet.dp(activity, 10);
            row.addView(nameTv, nameLp);
            row.addView(removeBtn, btnLp);
        }
        return row;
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
