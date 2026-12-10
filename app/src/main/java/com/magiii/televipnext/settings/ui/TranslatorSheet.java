package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.features.translator.TranslatorConfig.State;
import com.magiii.televipnext.features.translator.TranslatorEngine;
import com.magiii.televipnext.features.translator.TranslatorEngine.TranslationResponse;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Configuration bottom sheet for TeleVip Next's Third-Party Translator Provider:
 * provider picker (Google, Bing, Yandex, DeepL/DeepLX, OpenAI-compatible LLM),
 * dynamic API credentials card, whole-chat translation unlock, target language override,
 * and an inline Live Test sandbox.
 */
public final class TranslatorSheet {

    private static final int ERROR_COLOR_LIGHT = 0xFFD93025;
    private static final int ERROR_COLOR_DARK = 0xFFFF6B6B;
    private static final int SUCCESS_COLOR_LIGHT = 0xFF15803D;
    private static final int SUCCESS_COLOR_DARK = 0xFF4ADE80;

    private static final String[] OPENAI_MODEL_PRESETS = new String[]{
            "gpt-4o-mini", "deepseek-chat", "gemini-2.5-flash"
    };

    private static final ExecutorService TEST_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tv-translator-test");
        t.setDaemon(true);
        return t;
    });

    private TranslatorSheet() {}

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
            int successColor = p.light ? SUCCESS_COLOR_LIGHT : SUCCESS_COLOR_DARK;
            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToastHolder = new Runnable[1];
            AtomicBoolean dismissed = new AtomicBoolean(false);
            AtomicBoolean testing = new AtomicBoolean(false);

            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.TranslatorProvider), 0.92f, 760);
            sheet.enableKeyboardInsets();
            TextView toastView = sheet.attachToastOverlay();
            LinearLayout content = sheet.content;

            Runnable notifyChanged = () -> {
                if (onChanged != null) onChanged.run();
            };

            java.util.function.BiConsumer<String, Boolean> showToast = (msg, isErr) -> {
                if (dismissed.get() || msg == null || msg.trim().isEmpty()) return;
                mainHandler.post(() -> {
                    if (dismissed.get()) return;
                    if (hideToastHolder[0] != null) mainHandler.removeCallbacks(hideToastHolder[0]);
                    toastView.setText(msg);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(dp(activity, 14));
                    bg.setColor(isErr ? errorColor : (p.light ? 0xFF1E293B : 0xFF334155));
                    toastView.setBackground(bg);
                    toastView.setTextColor(Color.WHITE);
                    toastView.setVisibility(View.VISIBLE);
                    toastView.setAlpha(0f);
                    toastView.animate().alpha(1f).setDuration(150).start();
                    hideToastHolder[0] = () -> toastView.animate().alpha(0f).setDuration(180)
                            .withEndAction(() -> toastView.setVisibility(View.GONE)).start();
                    mainHandler.postDelayed(hideToastHolder[0], 2200);
                });
            };

            // Mutable references for dynamic credential fields so Save & Live Test always read latest edits
            final EditText[] deeplKeyEtRef = new EditText[1];
            final EditText[] deeplUrlEtRef = new EditText[1];
            final EditText[] openaiBaseEtRef = new EditText[1];
            final EditText[] openaiKeyEtRef = new EditText[1];
            final EditText[] openaiModelEtRef = new EditText[1];
            final EditText[] openaiPromptEtRef = new EditText[1];
            final boolean[] langExpanded = new boolean[]{false};

            Runnable flushCredentialEdits = () -> {
                State st = TranslatorConfig.getMutableCopy();
                boolean changed = false;
                if (deeplKeyEtRef[0] != null) {
                    String v = deeplKeyEtRef[0].getText().toString().trim();
                    if (!v.equals(st.deeplApiKey)) { st.deeplApiKey = v; changed = true; }
                }
                if (deeplUrlEtRef[0] != null) {
                    String v = deeplUrlEtRef[0].getText().toString().trim();
                    if (!v.equals(st.deeplCustomUrl)) { st.deeplCustomUrl = v; changed = true; }
                }
                if (openaiBaseEtRef[0] != null) {
                    String v = openaiBaseEtRef[0].getText().toString().trim();
                    if (!v.equals(st.openaiBaseUrl)) { st.openaiBaseUrl = v; changed = true; }
                }
                if (openaiKeyEtRef[0] != null) {
                    String v = openaiKeyEtRef[0].getText().toString().trim();
                    if (!v.equals(st.openaiApiKey)) { st.openaiApiKey = v; changed = true; }
                }
                if (openaiModelEtRef[0] != null) {
                    String v = openaiModelEtRef[0].getText().toString().trim();
                    if (!v.equals(st.openaiModel)) { st.openaiModel = v; changed = true; }
                }
                if (openaiPromptEtRef[0] != null) {
                    String v = openaiPromptEtRef[0].getText().toString().trim();
                    if (!v.equals(st.openaiPrompt)) { st.openaiPrompt = v; changed = true; }
                }
                if (changed) {
                    TranslatorConfig.saveState(st);
                    notifyChanged.run();
                }
            };

            // 1. Master Toggle Card
            LinearLayout toggleCard = createCard(activity, p);
            content.addView(toggleCard, matchWrap());

            // 2. Provider Picker Card
            LinearLayout providerCard = createCard(activity, p);
            LinearLayout.LayoutParams cardGap = matchWrap();
            cardGap.topMargin = dp(activity, 12);
            content.addView(providerCard, cardGap);

            // 3. Dynamic Credentials Card (DeepL / OpenAI only)
            LinearLayout credsCard = createCard(activity, p);
            LinearLayout.LayoutParams credsLp = matchWrap();
            credsLp.topMargin = dp(activity, 12);
            content.addView(credsCard, credsLp);

            // 4. Options Card
            LinearLayout optionsCard = createCard(activity, p);
            LinearLayout.LayoutParams optLp = matchWrap();
            optLp.topMargin = dp(activity, 12);
            content.addView(optionsCard, optLp);

            // 5. Live Test Card
            LinearLayout testCard = createCard(activity, p);
            LinearLayout.LayoutParams testLp = matchWrap();
            testLp.topMargin = dp(activity, 12);
            content.addView(testCard, testLp);

            testCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.TranslatorSectionTest),
                    Color.rgb(16, 185, 129), UiDesign.ICON_MESSAGES));
            testCard.addView(CreditsSheet.createDivider(activity, p));

            LinearLayout testBody = new LinearLayout(activity);
            testBody.setOrientation(LinearLayout.VERTICAL);
            testBody.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 14));

            LinearLayout testInputRow = new LinearLayout(activity);
            testInputRow.setOrientation(LinearLayout.HORIZONTAL);
            testInputRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            testInputRow.setGravity(Gravity.CENTER_VERTICAL);

            EditText testEt = createStyledEditText(activity, p, rtl,
                    Translator.get(Keys.TranslatorTestHint), false);
            testEt.setText("TeleVip Next 2.5.0 is awesome!");

            TextView testBtn = makePrimaryButton(activity, p, mediumTf, Translator.get(Keys.TranslatorTestBtn));
            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 40));
            if (rtl) {
                btnLp.rightMargin = dp(activity, 8);
                testInputRow.addView(testBtn, btnLp);
                testInputRow.addView(testEt, etLp);
            } else {
                etLp.rightMargin = dp(activity, 8);
                testInputRow.addView(testEt, etLp);
                testInputRow.addView(testBtn, btnLp);
            }
            testBody.addView(testInputRow, matchWrap());

            TextView testResultTv = new TextView(activity);
            testResultTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            testResultTv.setLineSpacing(dp(activity, 2), 1f);
            testResultTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            testResultTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            testResultTv.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
            GradientDrawable resBg = new GradientDrawable();
            resBg.setCornerRadius(dp(activity, 12));
            resBg.setColor(p.light ? 0xFFF1F5F9 : 0xFF1A2230);
            testResultTv.setBackground(resBg);
            testResultTv.setVisibility(View.GONE);
            LinearLayout.LayoutParams resLp = matchWrap();
            resLp.topMargin = dp(activity, 10);
            testBody.addView(testResultTv, resLp);
            testCard.addView(testBody, matchWrap());

            testBtn.setOnClickListener(v -> {
                if (testing.get()) return;
                hideKeyboard(sheet, activity);
                flushCredentialEdits.run();
                String sample = testEt.getText().toString().trim();
                if (sample.isEmpty()) {
                    sample = "TeleVip Next 2.5.0 is awesome!";
                    testEt.setText(sample);
                }
                final String query = sample;
                final State snap = TranslatorConfig.getMutableCopy();
                String fallbackLang = Locale.getDefault().getLanguage();
                if (fallbackLang == null || fallbackLang.isEmpty()) fallbackLang = "en";
                final String reqLang = !snap.targetLangOverride.isEmpty() ? snap.targetLangOverride : fallbackLang;

                testing.set(true);
                testBtn.setAlpha(0.6f);
                testResultTv.setVisibility(View.VISIBLE);
                testResultTv.setTextColor(p.textSecondary);
                testResultTv.setText(Translator.get(Keys.TranslatorTesting));

                TEST_EXECUTOR.execute(() -> {
                    try {
                        TranslationResponse resp = TranslatorEngine.translateSingle(snap, query, reqLang);
                        String rawTranslated = resp.texts.isEmpty() ? "" : resp.texts.get(0);
                        final String translated = TranslatorEngine.formatForDisplay(
                                snap.displayMode, rawTranslated, query);
                        String meta = TranslatorConfig.getProviderDisplayName(resp.usedProvider)
                                + " \u00B7 " + resp.latencyMs + " ms";
                        mainHandler.post(() -> {
                            testing.set(false);
                            testBtn.setAlpha(1f);
                            if (dismissed.get()) return;
                            testResultTv.setTextColor(successColor);
                            testResultTv.setText(translated + "\n(" + meta + ")");
                        });
                    } catch (Throwable err) {
                        String msg = err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName();
                        mainHandler.post(() -> {
                            testing.set(false);
                            testBtn.setAlpha(1f);
                            if (dismissed.get()) return;
                            testResultTv.setTextColor(errorColor);
                            testResultTv.setText(String.format(Locale.getDefault(),
                                    Translator.get(Keys.TranslatorTestError), msg));
                        });
                    }
                });
            });

            // Dynamic Rebuild Controller
            Runnable[] rebuildHolder = new Runnable[1];
            rebuildHolder[0] = () -> {
                State st = TranslatorConfig.getState();

                // 1. Master Toggle
                toggleCard.removeAllViews();
                toggleCard.addView(buildSwitchRow(
                        activity, p, mediumTf, rtl,
                        Translator.get(Keys.TranslatorEnableTitle),
                        Translator.get(Keys.TranslatorEnableDesc),
                        st.enabled,
                        next -> {
                            State cur = TranslatorConfig.getMutableCopy();
                            cur.enabled = next;
                            TranslatorConfig.saveState(cur);
                            notifyChanged.run();
                            rebuildHolder[0].run();
                        }));

                // 2. Provider Picker
                providerCard.removeAllViews();
                providerCard.addView(CreditsSheet.createSectionHeaderRow(
                        activity, p, mediumTf, Translator.get(Keys.TranslatorSectionProvider),
                        Color.rgb(59, 130, 246), UiDesign.ICON_LANGUAGE));
                for (String prov : TranslatorConfig.ALL_PROVIDERS) {
                    providerCard.addView(CreditsSheet.createDivider(activity, p));
                    boolean selected = prov.equals(st.provider);
                    providerCard.addView(buildProviderRow(
                            activity, p, mediumTf, rtl,
                            TranslatorConfig.getProviderDisplayName(prov),
                            providerDescription(prov),
                            selected,
                            () -> {
                                flushCredentialEdits.run();
                                State cur = TranslatorConfig.getMutableCopy();
                                cur.provider = prov;
                                TranslatorConfig.saveState(cur);
                                notifyChanged.run();
                                rebuildHolder[0].run();
                            }));
                }

                // 3. Dynamic Credentials Card
                credsCard.removeAllViews();
                deeplKeyEtRef[0] = null;
                deeplUrlEtRef[0] = null;
                openaiBaseEtRef[0] = null;
                openaiKeyEtRef[0] = null;
                openaiModelEtRef[0] = null;
                openaiPromptEtRef[0] = null;

                if (TranslatorConfig.PROVIDER_DEEPL.equals(st.provider)) {
                    credsCard.setVisibility(View.VISIBLE);
                    credsCard.addView(CreditsSheet.createSectionHeaderRow(
                            activity, p, mediumTf, Translator.get(Keys.TranslatorSectionCredentials),
                            Color.rgb(245, 158, 11), UiDesign.ICON_CODE));
                    credsCard.addView(CreditsSheet.createDivider(activity, p));

                    LinearLayout body = new LinearLayout(activity);
                    body.setOrientation(LinearLayout.VERTICAL);
                    body.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 14));

                    body.addView(makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.TranslatorApiKeyLabel)));
                    EditText keyEt = createStyledEditText(activity, p, rtl,
                            Translator.get(Keys.TranslatorDeepLKeyHint), true);
                    keyEt.setText(st.deeplApiKey);
                    deeplKeyEtRef[0] = keyEt;
                    body.addView(keyEt, fieldMarginLp(activity, 6));

                    body.addView(makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.TranslatorDeepLUrlLabel)),
                            fieldMarginLp(activity, 12));
                    EditText urlEt = createStyledEditText(activity, p, rtl,
                            Translator.get(Keys.TranslatorDeepLUrlHint), false);
                    urlEt.setText(st.deeplCustomUrl);
                    deeplUrlEtRef[0] = urlEt;
                    body.addView(urlEt, fieldMarginLp(activity, 6));

                    TextView saveBtn = makePrimaryButton(activity, p, mediumTf, Translator.get(Keys.TranslatorSaveConfig));
                    saveBtn.setOnClickListener(v -> {
                        hideKeyboard(sheet, activity);
                        flushCredentialEdits.run();
                        showToast.accept(Translator.get(Keys.TranslatorConfigSaved), false);
                    });
                    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42));
                    sLp.topMargin = dp(activity, 12);
                    body.addView(saveBtn, sLp);

                    credsCard.addView(body, matchWrap());
                } else if (TranslatorConfig.PROVIDER_OPENAI.equals(st.provider)) {
                    credsCard.setVisibility(View.VISIBLE);
                    credsCard.addView(CreditsSheet.createSectionHeaderRow(
                            activity, p, mediumTf, Translator.get(Keys.TranslatorSectionCredentials),
                            Color.rgb(245, 158, 11), UiDesign.ICON_CODE));
                    credsCard.addView(CreditsSheet.createDivider(activity, p));

                    LinearLayout body = new LinearLayout(activity);
                    body.setOrientation(LinearLayout.VERTICAL);
                    body.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 14));

                    body.addView(makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.TranslatorOpenAIBaseUrlLabel)));
                    EditText baseEt = createStyledEditText(activity, p, rtl,
                            TranslatorConfig.DEFAULT_OPENAI_BASE_URL, false);
                    baseEt.setText(st.openaiBaseUrl);
                    openaiBaseEtRef[0] = baseEt;
                    body.addView(baseEt, fieldMarginLp(activity, 6));

                    body.addView(makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.TranslatorApiKeyLabel)),
                            fieldMarginLp(activity, 12));
                    EditText keyEt = createStyledEditText(activity, p, rtl,
                            Translator.get(Keys.TranslatorOpenAIKeyHint), true);
                    keyEt.setText(st.openaiApiKey);
                    openaiKeyEtRef[0] = keyEt;
                    body.addView(keyEt, fieldMarginLp(activity, 6));

                    body.addView(makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.TranslatorOpenAIModelLabel)),
                            fieldMarginLp(activity, 12));
                    EditText modelEt = createStyledEditText(activity, p, rtl,
                            TranslatorConfig.DEFAULT_OPENAI_MODEL, false);
                    modelEt.setText(st.openaiModel);
                    openaiModelEtRef[0] = modelEt;
                    body.addView(modelEt, fieldMarginLp(activity, 6));

                    // Quick model preset chips
                    FilterKeywordChips.WrapChipGroup modelChips = new FilterKeywordChips.WrapChipGroup(activity, 6f, 6f, rtl);
                    for (String preset : OPENAI_MODEL_PRESETS) {
                        TextView chip = makeSmallChip(activity, p, mediumTf, preset, preset.equalsIgnoreCase(st.openaiModel));
                        chip.setOnClickListener(v -> {
                            modelEt.setText(preset);
                            modelEt.setSelection(preset.length());
                        });
                        modelChips.addView(chip);
                    }
                    body.addView(modelChips, fieldMarginLp(activity, 8));

                    body.addView(makeFieldLabel(activity, p, mediumTf, rtl, Translator.get(Keys.TranslatorOpenAIPromptLabel)),
                            fieldMarginLp(activity, 12));
                    EditText promptEt = createStyledEditText(activity, p, rtl,
                            Translator.get(Keys.TranslatorOpenAIPromptHint), false);
                    promptEt.setSingleLine(false);
                    promptEt.setMaxLines(3);
                    promptEt.setText(st.openaiPrompt);
                    openaiPromptEtRef[0] = promptEt;
                    body.addView(promptEt, fieldMarginLp(activity, 6));

                    TextView saveBtn = makePrimaryButton(activity, p, mediumTf, Translator.get(Keys.TranslatorSaveConfig));
                    saveBtn.setOnClickListener(v -> {
                        hideKeyboard(sheet, activity);
                        flushCredentialEdits.run();
                        showToast.accept(Translator.get(Keys.TranslatorConfigSaved), false);
                    });
                    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42));
                    sLp.topMargin = dp(activity, 12);
                    body.addView(saveBtn, sLp);

                    credsCard.addView(body, matchWrap());
                } else {
                    credsCard.setVisibility(View.GONE);
                }

                // 4. Options Card
                optionsCard.removeAllViews();
                optionsCard.addView(CreditsSheet.createSectionHeaderRow(
                        activity, p, mediumTf, Translator.get(Keys.TranslatorSectionOptions),
                        Color.rgb(139, 92, 246), UiDesign.ICON_SPARKLES));

                optionsCard.addView(CreditsSheet.createDivider(activity, p));
                optionsCard.addView(buildSwitchRow(
                        activity, p, mediumTf, rtl,
                        Translator.get(Keys.TranslatorUnlockChatTitle),
                        Translator.get(Keys.TranslatorUnlockChatDesc),
                        st.unlockChatTranslate,
                        next -> {
                            State cur = TranslatorConfig.getMutableCopy();
                            cur.unlockChatTranslate = next;
                            TranslatorConfig.saveState(cur);
                            notifyChanged.run();
                            rebuildHolder[0].run();
                        }));

                optionsCard.addView(CreditsSheet.createDivider(activity, p));
                optionsCard.addView(buildSwitchRow(
                        activity, p, mediumTf, rtl,
                        Translator.get(Keys.TranslatorAutoFallbackTitle),
                        Translator.get(Keys.TranslatorAutoFallbackDesc),
                        st.autoFallback,
                        next -> {
                            State cur = TranslatorConfig.getMutableCopy();
                            cur.autoFallback = next;
                            TranslatorConfig.saveState(cur);
                            notifyChanged.run();
                            rebuildHolder[0].run();
                        }));

                // Translation display mode — fixed by settings so translating never asks again
                optionsCard.addView(CreditsSheet.createDivider(activity, p));
                LinearLayout displayBody = new LinearLayout(activity);
                displayBody.setOrientation(LinearLayout.VERTICAL);
                displayBody.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));

                TextView displayTitle = new TextView(activity);
                displayTitle.setText(Translator.get(Keys.TranslatorDisplayTitle));
                displayTitle.setTextColor(p.textPrimary);
                displayTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                displayTitle.setTypeface(mediumTf);
                displayTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                displayTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                displayBody.addView(displayTitle, matchWrap());

                TextView displayDesc = new TextView(activity);
                displayDesc.setText(Translator.get(Keys.TranslatorDisplayDesc));
                displayDesc.setTextColor(p.textSecondary);
                displayDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                displayDesc.setLineSpacing(dp(activity, 1.5f), 1f);
                displayDesc.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                displayDesc.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                LinearLayout.LayoutParams displayDescLp = matchWrap();
                displayDescLp.topMargin = dp(activity, 2);
                displayBody.addView(displayDesc, displayDescLp);

                FilterKeywordChips.WrapChipGroup displayChips =
                        new FilterKeywordChips.WrapChipGroup(activity, 7f, 7f, rtl);
                displayChips.setPadding(0, dp(activity, 8), 0, 0);
                String[] displayLabels = new String[]{
                        Translator.get(Keys.TranslatorDisplayReplace),
                        Translator.get(Keys.TranslatorDisplayBilingual)
                };
                int[] displayModes = new int[]{
                        TranslatorConfig.DISPLAY_REPLACE,
                        TranslatorConfig.DISPLAY_BILINGUAL
                };
                for (int di = 0; di < displayModes.length; di++) {
                    final int mode = displayModes[di];
                    TextView chip = makeSmallChip(activity, p, mediumTf, displayLabels[di],
                            st.displayMode == mode);
                    chip.setOnClickListener(v -> {
                        State cur = TranslatorConfig.getMutableCopy();
                        cur.displayMode = mode;
                        TranslatorConfig.saveState(cur);
                        notifyChanged.run();
                        rebuildHolder[0].run();
                    });
                    displayChips.addView(chip);
                }
                displayBody.addView(displayChips, matchWrap());
                optionsCard.addView(displayBody, matchWrap());

                // In-bubble output: skip the client's translate panel entirely
                optionsCard.addView(CreditsSheet.createDivider(activity, p));
                optionsCard.addView(buildSwitchRow(
                        activity, p, mediumTf, rtl,
                        Translator.get(Keys.TranslatorInlineTitle),
                        Translator.get(Keys.TranslatorInlineDesc),
                        st.inlineInBubble,
                        next -> {
                            State cur = TranslatorConfig.getMutableCopy();
                            cur.inlineInBubble = next;
                            TranslatorConfig.saveState(cur);
                            notifyChanged.run();
                            rebuildHolder[0].run();
                        }));

                // Target Language selector row + collapsible chip grid
                optionsCard.addView(CreditsSheet.createDivider(activity, p));
                LinearLayout langRow = new LinearLayout(activity);
                langRow.setOrientation(LinearLayout.HORIZONTAL);
                langRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                langRow.setGravity(Gravity.CENTER_VERTICAL);
                langRow.setMinimumHeight(dp(activity, 52));
                langRow.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
                langRow.setBackground(UiDesign.createRowRipple(p.ripple));

                TextView langTitle = new TextView(activity);
                langTitle.setText(Translator.get(Keys.TranslatorTargetLangTitle));
                langTitle.setTextColor(p.textPrimary);
                langTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                langTitle.setTypeface(mediumTf);
                langTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
                langTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

                String curLangLabel = TranslatorConfig.getTargetLangLabel(
                        st.targetLangOverride, Translator.get(Keys.TranslatorTargetLangAuto));
                TextView langPill = makeSmallChip(activity, p, mediumTf, curLangLabel + (langExpanded[0] ? " \u25B4" : " \u25BE"), true);

                LinearLayout.LayoutParams ltLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (rtl) {
                    langRow.addView(langPill);
                    ltLp.leftMargin = dp(activity, 10);
                    langRow.addView(langTitle, ltLp);
                } else {
                    ltLp.rightMargin = dp(activity, 10);
                    langRow.addView(langTitle, ltLp);
                    langRow.addView(langPill);
                }
                langRow.setOnClickListener(v -> {
                    langExpanded[0] = !langExpanded[0];
                    rebuildHolder[0].run();
                });
                optionsCard.addView(langRow, matchWrap());

                if (langExpanded[0]) {
                    FilterKeywordChips.WrapChipGroup langGrid = new FilterKeywordChips.WrapChipGroup(activity, 7f, 7f, rtl);
                    langGrid.setPadding(dp(activity, 14), dp(activity, 4), dp(activity, 14), dp(activity, 14));
                    String autoText = Translator.get(Keys.TranslatorTargetLangAuto);
                    for (String[] opt : TranslatorConfig.TARGET_LANG_OPTIONS) {
                        String code = opt[0];
                        String display = code.isEmpty() ? autoText : opt[1];
                        boolean active = code.equalsIgnoreCase(st.targetLangOverride);
                        TextView chip = makeSmallChip(activity, p, mediumTf, display, active);
                        chip.setOnClickListener(v -> {
                            State cur = TranslatorConfig.getMutableCopy();
                            cur.targetLangOverride = code;
                            TranslatorConfig.saveState(cur);
                            langExpanded[0] = false;
                            notifyChanged.run();
                            rebuildHolder[0].run();
                        });
                        langGrid.addView(chip);
                    }
                    optionsCard.addView(langGrid, matchWrap());
                }
            };

            rebuildHolder[0].run();

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                flushCredentialEdits.run();
                if (hideToastHolder[0] != null) mainHandler.removeCallbacks(hideToastHolder[0]);
            });
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static String providerDescription(String provider) {
        switch (TranslatorConfig.normalizeProvider(provider)) {
            case TranslatorConfig.PROVIDER_BING:
                return Translator.get(Keys.TranslatorBingDesc);
            case TranslatorConfig.PROVIDER_YANDEX:
                return Translator.get(Keys.TranslatorYandexDesc);
            case TranslatorConfig.PROVIDER_DEEPL:
                return Translator.get(Keys.TranslatorDeepLDesc);
            case TranslatorConfig.PROVIDER_OPENAI:
                return Translator.get(Keys.TranslatorOpenAIDesc);
            case TranslatorConfig.PROVIDER_GOOGLE:
            default:
                return Translator.get(Keys.TranslatorGoogleDesc);
        }
    }

    private static LinearLayout createCard(Activity activity, UiDesign.Palette p) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(activity, p.cardRadiusDp)));
        card.setClipToOutline(true);
        return card;
    }

    private static View buildProviderRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String title,
            String subtitle,
            boolean selected,
            Runnable onSelect) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 56));
        row.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        row.setBackground(UiDesign.createRowRipple(p.ripple));
        row.setOnClickListener(v -> onSelect.run());

        // Clean circular radio indicator
        View radio = new View(activity);
        GradientDrawable rBg = new GradientDrawable();
        rBg.setShape(GradientDrawable.OVAL);
        if (selected) {
            rBg.setColor(p.accentBlue);
            rBg.setStroke(dp(activity, 4), p.accentSoft);
        } else {
            rBg.setColor(Color.TRANSPARENT);
            rBg.setStroke(Math.max(2, dp(activity, 1.8f)), p.textMuted);
        }
        radio.setBackground(rBg);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(dp(activity, 20), dp(activity, 20));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(selected ? p.accentBlue : p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tTv.setTypeface(mediumTf);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(tTv, matchWrap());

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sTv = new TextView(activity);
            sTv.setText(subtitle);
            sTv.setTextColor(p.textSecondary);
            sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            sTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            sTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams sLp = matchWrap();
            sLp.topMargin = dp(activity, 2);
            textCol.addView(sTv, sLp);
        }

        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            tLp.rightMargin = dp(activity, 12);
            row.addView(textCol, tLp);
            row.addView(radio, rLp);
        } else {
            rLp.rightMargin = dp(activity, 12);
            row.addView(radio, rLp);
            row.addView(textCol, tLp);
        }
        return row;
    }

    private static View buildSwitchRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String title,
            String subtitle,
            boolean checked,
            java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(activity, 56));
        row.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tTv.setTypeface(mediumTf);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(tTv, matchWrap());

        if (subtitle != null && !subtitle.isEmpty()) {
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

        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, checked, p);
        View.OnClickListener click = v -> onToggle.accept(!checked);
        row.setOnClickListener(click);
        sw.setOnClickListener(click);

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
        return row;
    }

    private static TextView makeFieldLabel(
            Activity activity, UiDesign.Palette p, Typeface mediumTf, boolean rtl, String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(mediumTf);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        return tv;
    }

    private static EditText createStyledEditText(
            Activity activity, UiDesign.Palette p, boolean rtl, String hint, boolean isSecret) {
        EditText et = new EditText(activity);
        et.setHint(hint);
        et.setHintTextColor(p.textMuted);
        et.setTextColor(p.textPrimary);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setSingleLine(true);
        et.setEllipsize(TextUtils.TruncateAt.END);
        et.setInputType(isSecret
                ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        et.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        et.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        et.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(activity, 12));
        bg.setColor(p.light ? 0xFFF1F5F9 : 0xFF1A2230);
        bg.setStroke(Math.max(1, dp(activity, 1f)), p.divider);
        et.setBackground(bg);
        return et;
    }

    private static TextView makePrimaryButton(Activity activity, UiDesign.Palette p, Typeface mediumTf, String text) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(mediumTf);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(activity, 16), dp(activity, 8), dp(activity, 16), dp(activity, 8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(activity, 12));
        bg.setColor(p.accentBlue);
        btn.setBackground(bg);
        return btn;
    }

    private static TextView makeSmallChip(
            Activity activity, UiDesign.Palette p, Typeface mediumTf, String text, boolean active) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(mediumTf);
        tv.setTextColor(active ? p.accentBlue : p.textSecondary);
        tv.setPadding(dp(activity, 11), dp(activity, 6), dp(activity, 11), dp(activity, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(activity, 10));
        if (active) {
            bg.setColor(p.accentSoft);
            bg.setStroke(Math.max(1, dp(activity, 1f)), p.accentBlue);
        } else {
            bg.setColor(p.light ? 0xFFF1F5F9 : 0xFF1A2230);
            bg.setStroke(Math.max(1, dp(activity, 0.8f)), p.divider);
        }
        tv.setBackground(bg);
        return tv;
    }

    private static void hideKeyboard(UiBottomSheet sheet, Activity activity) {
        try {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = sheet != null && sheet.dialog != null ? sheet.dialog.getCurrentFocus() : null;
            if (imm != null && focus != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {}
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams fieldMarginLp(Activity activity, float topDp) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(activity, topDp);
        return lp;
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
