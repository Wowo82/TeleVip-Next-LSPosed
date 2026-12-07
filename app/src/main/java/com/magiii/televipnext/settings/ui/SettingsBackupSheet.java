package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.magiii.televipnext.Configs.SettingsBackupCodec;
import com.magiii.televipnext.Configs.SettingsBackupManager;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.ui.RestartTrampolineActivity;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.vault.VaultBackupCodec;
import com.magiii.televipnext.virtuals.ActionBar.Theme;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Self-contained bottom sheet for exporting and restoring portable TeleVip Next app-wide
 * Settings configurations via {@code .json} files or clipboard JSON with a full Import Preview
 * and Merge vs. Reset &amp; Apply selector.
 */
public final class SettingsBackupSheet {

    private static final int WARN_LIGHT = 0xFFB45309;
    private static final int WARN_DARK = 0xFFFFB74D;
    private static final int WARN_BG_LIGHT = 0x1AF59E0B;
    private static final int WARN_BG_DARK = 0x26FFB74D;

    private static final int SAFE_LIGHT = 0xFF15803D;
    private static final int SAFE_DARK = 0xFF4ADE80;
    private static final int SAFE_BG_LIGHT = 0x1A22C55E;
    private static final int SAFE_BG_DARK = 0x264ADE80;

    private SettingsBackupSheet() {}

    public static void show(Context ctx, UiDesign.Palette palette, Runnable onSettingsRestored) {
        final Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;

        try {
            final UiDesign.Palette p = palette != null ? palette : UiDesign.Palette.of(Theme.isLight());
            final Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            final boolean rtl = Translator.isRtl();
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            final Runnable[] hideToastHolder = new Runnable[1];
            final AtomicBoolean dismissed = new AtomicBoolean(false);
            final AtomicBoolean ioBusy = new AtomicBoolean(false);
            final boolean[] includeApiKeys = {false};

            final UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf,
                    Translator.get(Keys.SettingsBackupTitle),
                    Translator.get(Keys.SettingsBackupSubtitle),
                    0.88f, 640);
            sheet.enableKeyboardInsets();
            final TextView toastView = sheet.attachToastOverlay();
            final LinearLayout content = sheet.content;

            // 1. Scope & Privacy Info Card
            LinearLayout infoCard = createCard(activity, p);
            infoCard.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
            TextView scopeTv = new TextView(activity);
            scopeTv.setText(Translator.get(Keys.SettingsBackupScopeHint));
            scopeTv.setTextColor(p.textSecondary);
            scopeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
            scopeTv.setLineSpacing(dp(activity, 2.2f), 1f);
            scopeTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            scopeTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            infoCard.addView(scopeTv, matchWrap());
            content.addView(infoCard, matchWrap());

            // 2. Export Card
            LinearLayout exportCard = createCard(activity, p);
            LinearLayout.LayoutParams exCardLp = matchWrap();
            exCardLp.topMargin = dp(activity, 12);

            TextView exportHeader = createSectionCaption(activity, p, mediumTf, rtl,
                    Translator.get(Keys.SettingsBackupSectionExport));
            exportHeader.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 6));
            exportCard.addView(exportHeader, matchWrap());

            final TextView apiWarnTv = new TextView(activity);
            apiWarnTv.setText(Translator.get(Keys.SettingsBackupApiKeyWarn));
            apiWarnTv.setTextColor(p.light ? WARN_LIGHT : WARN_DARK);
            apiWarnTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            apiWarnTv.setLineSpacing(dp(activity, 1.5f), 1f);
            apiWarnTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            apiWarnTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            apiWarnTv.setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8));
            GradientDrawable warnBg = new GradientDrawable();
            warnBg.setColor(p.light ? WARN_BG_LIGHT : WARN_BG_DARK);
            warnBg.setCornerRadius(dp(activity, 10));
            apiWarnTv.setBackground(warnBg);
            apiWarnTv.setVisibility(View.GONE);

            exportCard.addView(buildSwitchRow(activity, p, mediumTf, rtl,
                    Translator.get(Keys.SettingsBackupIncludeApiKeys),
                    Translator.get(Keys.SettingsBackupIncludeApiKeysDesc),
                    false,
                    v -> {
                        includeApiKeys[0] = v;
                        apiWarnTv.setVisibility(v ? View.VISIBLE : View.GONE);
                    }));

            LinearLayout.LayoutParams warnLp = matchWrap();
            warnLp.setMargins(dp(activity, 16), dp(activity, 4), dp(activity, 16), dp(activity, 4));
            exportCard.addView(apiWarnTv, warnLp);

            LinearLayout exportBtnRow = new LinearLayout(activity);
            exportBtnRow.setOrientation(LinearLayout.HORIZONTAL);
            exportBtnRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            exportBtnRow.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 14));

            TextView exportFileBtn = createActionPill(activity, p, mediumTf,
                    Translator.get(Keys.SettingsBackupExportFile), Color.WHITE, p.accentBlue);
            TextView copyJsonBtn = createActionPill(activity, p, mediumTf,
                    Translator.get(Keys.SettingsBackupCopyJson), p.textPrimary, p.nativeMutedPillBg);

            LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
            b1Lp.setMarginEnd(dp(activity, 8));
            exportBtnRow.addView(exportFileBtn, b1Lp);
            exportBtnRow.addView(copyJsonBtn, new LinearLayout.LayoutParams(0, dp(activity, 42), 1f));
            exportCard.addView(exportBtnRow, matchWrap());
            content.addView(exportCard, exCardLp);

            // 3. Import Card
            LinearLayout importCard = createCard(activity, p);
            LinearLayout.LayoutParams imCardLp = matchWrap();
            imCardLp.topMargin = dp(activity, 12);

            TextView importHeader = createSectionCaption(activity, p, mediumTf, rtl,
                    Translator.get(Keys.SettingsBackupSectionImport));
            importHeader.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 4));
            importCard.addView(importHeader, matchWrap());

            TextView importHintTv = new TextView(activity);
            importHintTv.setText(Translator.get(Keys.SettingsBackupImportHint));
            importHintTv.setTextColor(p.textSecondary);
            importHintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            importHintTv.setLineSpacing(dp(activity, 1.8f), 1f);
            importHintTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            importHintTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            importHintTv.setPadding(dp(activity, 16), dp(activity, 2), dp(activity, 16), dp(activity, 4));
            importCard.addView(importHintTv, matchWrap());

            LinearLayout importBtnRow = new LinearLayout(activity);
            importBtnRow.setOrientation(LinearLayout.HORIZONTAL);
            importBtnRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            importBtnRow.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 14));

            TextView importFileBtn = createActionPill(activity, p, mediumTf,
                    Translator.get(Keys.SettingsBackupImportFile), Color.WHITE, p.accentBlue);
            TextView pasteJsonBtn = createActionPill(activity, p, mediumTf,
                    Translator.get(Keys.SettingsBackupPasteJson), p.textPrimary, p.nativeMutedPillBg);

            LinearLayout.LayoutParams ib1Lp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
            ib1Lp.setMarginEnd(dp(activity, 8));
            importBtnRow.addView(importFileBtn, ib1Lp);
            importBtnRow.addView(pasteJsonBtn, new LinearLayout.LayoutParams(0, dp(activity, 42), 1f));
            importCard.addView(importBtnRow, matchWrap());
            content.addView(importCard, imCardLp);

            final Runnable syncBusy = () -> {
                boolean busy = ioBusy.get();
                float alpha = busy ? 0.55f : 1f;
                exportFileBtn.setEnabled(!busy);
                copyJsonBtn.setEnabled(!busy);
                importFileBtn.setEnabled(!busy);
                pasteJsonBtn.setEnabled(!busy);
                exportFileBtn.setAlpha(alpha);
                copyJsonBtn.setAlpha(alpha);
                importFileBtn.setAlpha(alpha);
                pasteJsonBtn.setAlpha(alpha);
            };

            // Wire Export .json to Downloads
            exportFileBtn.setOnClickListener(v -> {
                if (!ioBusy.compareAndSet(false, true)) return;
                syncBusy.run();
                final boolean incKeys = includeApiKeys[0];
                MessageStorage.getStorage().post(() -> {
                    try {
                        SettingsBackupCodec.ExportOutcome outcome =
                                SettingsBackupManager.exportCurrentSettings(incKeys);
                        String fileName = "TeleVip_Settings_"
                                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".json";
                        String savedTarget = SettingsBackupManager.writeJsonToDownloads(
                                activity, fileName, outcome.json);
                        mainHandler.post(() -> {
                            ioBusy.set(false);
                            syncBusy.run();
                            if (dismissed.get()) return;
                            if (savedTarget != null) {
                                String msg = String.format(Locale.getDefault(),
                                        Translator.get(Keys.SettingsBackupExportSuccess),
                                        outcome.settingCount, savedTarget);
                                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, msg);
                            } else {
                                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                        Translator.get(Keys.SettingsBackupExportFailed));
                            }
                        });
                    } catch (Throwable t) {
                        Logger.e(t);
                        mainHandler.post(() -> {
                            ioBusy.set(false);
                            syncBusy.run();
                            if (!dismissed.get()) {
                                UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                        Translator.get(Keys.SettingsBackupExportFailed));
                            }
                        });
                    }
                });
            });

            // Wire Copy JSON to Clipboard
            copyJsonBtn.setOnClickListener(v -> {
                if (ioBusy.get()) return;
                try {
                    SettingsBackupCodec.ExportOutcome outcome =
                            SettingsBackupManager.exportCurrentSettings(includeApiKeys[0]);
                    copyToClipboard(activity, outcome.json, outcome.includesApiKeys);
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                            String.format(Locale.getDefault(),
                                    Translator.get(Keys.SettingsBackupCopied),
                                    outcome.settingCount));
                } catch (Throwable t) {
                    Logger.e(t);
                    UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                            Translator.get(Keys.SettingsBackupExportFailed));
                }
            });

            // Wire Import .json via shared UiFilePicker
            importFileBtn.setOnClickListener(v -> {
                if (ioBusy.get()) return;
                UiFilePicker.openDocument(
                        activity,
                        "*/*",
                        null,
                        uri -> readJsonUriAndPreview(
                                activity, sheet, p, mediumTf, rtl, uri,
                                ioBusy, syncBusy, mainHandler, dismissed,
                                toastView, hideToastHolder, onSettingsRestored));
            });

            // Wire Paste JSON (auto-preview clipboard if valid JSON, otherwise open paste box)
            pasteJsonBtn.setOnClickListener(v -> {
                if (ioBusy.get()) return;
                String clip = readClipboardText(activity);
                if (!TextUtils.isEmpty(clip) && clip.length() <= SettingsBackupCodec.MAX_JSON_BYTES) {
                    SettingsBackupCodec.ParseResult quick = SettingsBackupCodec.parseFromJson(clip);
                    if (quick.validFormat) {
                        showImportPreviewDialog(
                                activity, sheet, p, mediumTf, rtl, quick,
                                mainHandler, dismissed, toastView, hideToastHolder, onSettingsRestored);
                        return;
                    }
                    if (quick.isVaultBackup) {
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                Translator.get(Keys.SettingsBackupWrongVaultFile));
                        return;
                    }
                    if (quick.unsupportedVersion) {
                        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                Translator.get(Keys.SettingsBackupUnsupportedVersion));
                        return;
                    }
                }
                showPasteDialog(
                        activity, sheet, p, mediumTf, rtl, clip,
                        mainHandler, dismissed, toastView, hideToastHolder, onSettingsRestored);
            });

            sheet.dialog.setOnDismissListener(d -> {
                dismissed.set(true);
                UiFilePicker.clearPendingCallback();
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

    private static void readJsonUriAndPreview(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final Uri uri,
            final AtomicBoolean ioBusy,
            final Runnable syncBusy,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onSettingsRestored) {
        if (uri == null) return;
        if (!ioBusy.compareAndSet(false, true)) return;
        syncBusy.run();

        MessageStorage.getStorage().post(() -> {
            String rawJson = null;
            try (InputStream is = activity.getContentResolver().openInputStream(uri)) {
                if (is != null) {
                    rawJson = VaultBackupCodec.readUtf8StreamBounded(is, SettingsBackupCodec.MAX_JSON_BYTES);
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
            final SettingsBackupCodec.ParseResult parsed = SettingsBackupCodec.parseFromJson(rawJson);
            mainHandler.post(() -> {
                ioBusy.set(false);
                syncBusy.run();
                if (dismissed.get() || activity.isFinishing()) return;
                handleParseResultForPreview(
                        activity, sheet, p, mediumTf, rtl, parsed,
                        mainHandler, dismissed, toastView, hideToastHolder, onSettingsRestored);
            });
        });
    }

    private static void showPasteDialog(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final String initialText,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onSettingsRestored) {
        EditText input = UiDialog.createEditText(
                activity,
                Translator.get(Keys.SettingsBackupPasteHint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setSingleLine(false);
        input.setMinLines(4);
        input.setMaxLines(7);
        input.setGravity(Gravity.TOP | (rtl ? Gravity.RIGHT : Gravity.LEFT));
        if (!TextUtils.isEmpty(initialText)
                && initialText.length() <= 64 * 1024
                && initialText.trim().startsWith("{")) {
            input.setText(initialText);
        }

        new UiDialog.Builder(activity)
                .setTitle(Translator.get(Keys.SettingsBackupPasteJson))
                .setView(input)
                .setPositiveButton(Translator.get(Keys.SettingsBackupPreviewBtn), () -> {
                    String text = input.getText() != null ? input.getText().toString() : "";
                    SettingsBackupCodec.ParseResult parsed = SettingsBackupCodec.parseFromJson(text);
                    handleParseResultForPreview(
                            activity, sheet, p, mediumTf, rtl, parsed,
                            mainHandler, dismissed, toastView, hideToastHolder, onSettingsRestored);
                })
                .setNegativeButton(Translator.get(Keys.Cancel), null)
                .show();
    }

    private static void handleParseResultForPreview(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            SettingsBackupCodec.ParseResult parsed,
            Handler mainHandler,
            AtomicBoolean dismissed,
            TextView toastView,
            Runnable[] hideToastHolder,
            Runnable onSettingsRestored) {
        if (parsed == null || !parsed.validFormat) {
            String err;
            if (parsed != null && parsed.isVaultBackup) {
                err = Translator.get(Keys.SettingsBackupWrongVaultFile);
            } else if (parsed != null && parsed.unsupportedVersion) {
                err = Translator.get(Keys.SettingsBackupUnsupportedVersion);
            } else {
                err = Translator.get(Keys.SettingsBackupInvalidFile);
            }
            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, err);
            return;
        }
        showImportPreviewDialog(
                activity, sheet, p, mediumTf, rtl, parsed,
                mainHandler, dismissed, toastView, hideToastHolder, onSettingsRestored);
    }

    private static void showImportPreviewDialog(
            final Activity activity,
            final UiBottomSheet sheet,
            final UiDesign.Palette p,
            final Typeface mediumTf,
            final boolean rtl,
            final SettingsBackupCodec.ParseResult parsed,
            final Handler mainHandler,
            final AtomicBoolean dismissed,
            final TextView toastView,
            final Runnable[] hideToastHolder,
            final Runnable onSettingsRestored) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);

        // Metadata summary card
        LinearLayout metaCard = new LinearLayout(activity);
        metaCard.setOrientation(LinearLayout.VERTICAL);
        metaCard.setPadding(dp(activity, 13), dp(activity, 11), dp(activity, 13), dp(activity, 11));
        GradientDrawable metaBg = new GradientDrawable();
        metaBg.setColor(p.nativeMutedPillBg);
        metaBg.setCornerRadius(dp(activity, 12));
        metaBg.setStroke(Math.max(1, dp(activity, 0.75f)), p.divider);
        metaCard.setBackground(metaBg);

        boolean firstMetaRow = true;
        if (parsed.exportedAtMs > 0L) {
            String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(parsed.exportedAtMs));
            addMetaRow(activity, metaCard, p, mediumTf, rtl,
                    Translator.get(Keys.SettingsBackupPreviewDate), dateStr, !firstMetaRow);
            firstMetaRow = false;
        }
        if (!parsed.appVersion.isEmpty()) {
            String verText = (parsed.appVersion.startsWith("v") || parsed.appVersion.startsWith("V"))
                    ? parsed.appVersion
                    : ("v" + parsed.appVersion);
            addMetaRow(activity, metaCard, p, mediumTf, rtl,
                    Translator.get(Keys.SettingsBackupPreviewVersion), verText, !firstMetaRow);
            firstMetaRow = false;
        }
        addMetaRow(activity, metaCard, p, mediumTf, rtl,
                Translator.get(Keys.SettingsBackupPreviewItems),
                String.format(Locale.getDefault(), Translator.get(Keys.SettingsBackupPreviewCount),
                        parsed.totalSettingItems()),
                !firstMetaRow);

        String catSummary = buildCategorySummary(parsed);
        if (!catSummary.isEmpty()) {
            TextView catTv = new TextView(activity);
            catTv.setText(catSummary);
            catTv.setTextColor(p.textSecondary);
            catTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            catTv.setLineSpacing(dp(activity, 2f), 1f);
            catTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            catTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams cLp = matchWrap();
            cLp.topMargin = dp(activity, 8);
            metaCard.addView(catTv, cLp);
        }

        // API key status pill
        TextView keyBadge = new TextView(activity);
        keyBadge.setText(Translator.get(parsed.hasApiKeys
                ? Keys.SettingsBackupPreviewHasKeys
                : Keys.SettingsBackupPreviewNoKeys));
        keyBadge.setTextColor(parsed.hasApiKeys
                ? (p.light ? WARN_LIGHT : WARN_DARK)
                : (p.light ? SAFE_LIGHT : SAFE_DARK));
        keyBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        keyBadge.setTypeface(mediumTf);
        keyBadge.setPadding(dp(activity, 9), dp(activity, 4), dp(activity, 9), dp(activity, 4));
        GradientDrawable kbBg = new GradientDrawable();
        kbBg.setColor(parsed.hasApiKeys
                ? (p.light ? WARN_BG_LIGHT : WARN_BG_DARK)
                : (p.light ? SAFE_BG_LIGHT : SAFE_BG_DARK));
        kbBg.setCornerRadius(dp(activity, 8));
        keyBadge.setBackground(kbBg);
        LinearLayout.LayoutParams kbLp = wrapWrap();
        kbLp.topMargin = dp(activity, 9);
        kbLp.gravity = rtl ? Gravity.RIGHT : Gravity.LEFT;
        metaCard.addView(keyBadge, kbLp);

        body.addView(metaCard, matchWrap());

        // Import mode selector (Merge vs Reset & Apply)
        final boolean[] resetFirst = {false};

        TextView modeCaption = createSectionCaption(activity, p, mediumTf, rtl,
                Translator.get(Keys.SettingsBackupModeTitle));
        LinearLayout.LayoutParams mcLp = matchWrap();
        mcLp.topMargin = dp(activity, 14);
        mcLp.bottomMargin = dp(activity, 6);
        body.addView(modeCaption, mcLp);

        final LinearLayout[] modeCards = new LinearLayout[2];
        final View[] radioDots = new View[2];

        Runnable updateModeSelection = () -> {
            for (int i = 0; i < 2; i++) {
                boolean selected = (i == 0 && !resetFirst[0]) || (i == 1 && resetFirst[0]);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(activity, 12));
                bg.setColor(selected ? p.accentSoft : p.nativeMutedPillBg);
                bg.setStroke(dp(activity, selected ? 1.5f : 0.75f), selected ? p.accentBlue : p.divider);
                modeCards[i].setBackground(bg);

                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                if (selected) {
                    dotBg.setColor(p.accentBlue);
                    dotBg.setStroke(dp(activity, 2f), p.accentBlue);
                } else {
                    dotBg.setColor(Color.TRANSPARENT);
                    dotBg.setStroke(dp(activity, 1.5f), p.textMuted);
                }
                radioDots[i].setBackground(dotBg);
            }
        };

        modeCards[0] = buildModeOptionCard(activity, p, mediumTf, rtl,
                Translator.get(Keys.SettingsBackupModeMerge),
                Translator.get(Keys.SettingsBackupModeMergeDesc),
                radioDots, 0, () -> {
                    resetFirst[0] = false;
                    updateModeSelection.run();
                });
        body.addView(modeCards[0], matchWrap());

        modeCards[1] = buildModeOptionCard(activity, p, mediumTf, rtl,
                Translator.get(Keys.SettingsBackupModeReset),
                Translator.get(Keys.SettingsBackupModeResetDesc),
                radioDots, 1, () -> {
                    resetFirst[0] = true;
                    updateModeSelection.run();
                });
        LinearLayout.LayoutParams m2Lp = matchWrap();
        m2Lp.topMargin = dp(activity, 8);
        body.addView(modeCards[1], m2Lp);
        updateModeSelection.run();

        TextView vaultSafeNote = new TextView(activity);
        vaultSafeNote.setText(Translator.get(Keys.SettingsBackupVaultUntouched));
        vaultSafeNote.setTextColor(p.textMuted);
        vaultSafeNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        vaultSafeNote.setLineSpacing(dp(activity, 1.5f), 1f);
        vaultSafeNote.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        vaultSafeNote.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams vsLp = matchWrap();
        vsLp.topMargin = dp(activity, 10);
        body.addView(vaultSafeNote, vsLp);

        scroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new UiDialog.Builder(activity)
                .setTitle(Translator.get(Keys.SettingsBackupPreviewTitle))
                .setScrollableView(scroll)
                .setPositiveButton(Translator.get(Keys.SettingsBackupApplyBtn), () -> {
                    SettingsBackupManager.RestoreResult res =
                            SettingsBackupManager.applyParsedSettings(parsed, resetFirst[0]);
                    if (!res.success) {
                        if (!dismissed.get()) {
                            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder,
                                    Translator.get(Keys.SettingsBackupInvalidFile));
                        }
                        return;
                    }
                    if (onSettingsRestored != null) {
                        try {
                            onSettingsRestored.run();
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                    try {
                        sheet.dialog.dismiss();
                    } catch (Throwable ignored) {}

                    if (!activity.isFinishing()) {
                        new UiDialog.Builder(activity)
                                .setTitle(Translator.get(Keys.SettingsBackupAppliedTitle))
                                .setMessage(String.format(Locale.getDefault(),
                                        Translator.get(Keys.SettingsBackupAppliedMsg),
                                        res.appliedSettingCount))
                                .setPositiveButton(Translator.get(Keys.RestartApp),
                                        () -> RestartTrampolineActivity.restartHost(activity))
                                .setNegativeButton(Translator.get(Keys.RestartLater), null)
                                .show();
                    } else {
                        Toast.makeText(activity, Translator.get(Keys.SettingsBackupAppliedTitle), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(Translator.get(Keys.Cancel), null)
                .show();
    }

    private static String buildCategorySummary(SettingsBackupCodec.ParseResult parsed) {
        List<String> parts = new ArrayList<>();
        Map<String, Integer> cats = parsed.categoryCounts;
        appendCat(parts, cats, SettingsBackupCodec.CAT_PRIVACY, Translator.get(Keys.TabPrivacy));
        appendCat(parts, cats, SettingsBackupCodec.CAT_STORIES, Translator.get(Keys.StoriesSettings));
        appendCat(parts, cats, SettingsBackupCodec.CAT_MESSAGES, Translator.get(Keys.MessagesSettings));
        appendCat(parts, cats, SettingsBackupCodec.CAT_MEDIA, Translator.get(Keys.MediaSettings));
        appendCat(parts, cats, SettingsBackupCodec.CAT_CONNECTIONS, Translator.get(Keys.ConnectionsSettings));
        appendCat(parts, cats, SettingsBackupCodec.CAT_APPEARANCE, Translator.get(Keys.TabAppearance));
        appendCat(parts, cats, SettingsBackupCodec.CAT_OTHER, Translator.get(Keys.OtherFeaturesSettings));
        if (parsed.messageFilters != null) {
            parts.add(Translator.get(Keys.MessageFilters) + " (" + parsed.filterRuleCount() + ")");
        }
        if (parsed.translator != null) {
            parts.add(Translator.get(Keys.TranslatorProvider) + " ("
                    + TranslatorConfig.getProviderShortName(parsed.translator.provider) + ")");
        }
        return TextUtils.join(" \u00B7 ", parts);
    }

    private static void appendCat(List<String> out, Map<String, Integer> cats, String key, String label) {
        Integer count = cats.get(key);
        if (count != null && count > 0) {
            out.add(label + " (" + count + ")");
        }
    }

    // =========================================================================
    // UI HELPERS
    // =========================================================================

    private interface BoolConsumer {
        void accept(boolean value);
    }

    private static LinearLayout buildModeOptionCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String title,
            String desc,
            View[] dotHolder,
            int index,
            Runnable onSelect) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(activity, 13), dp(activity, 10), dp(activity, 13), dp(activity, 10));

        View dot = new View(activity);
        dotHolder[index] = dot;
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tTv.setTypeface(mediumTf);
        tTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(tTv, matchWrap());

        TextView dTv = new TextView(activity);
        dTv.setText(desc);
        dTv.setTextColor(p.textSecondary);
        dTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        dTv.setLineSpacing(dp(activity, 1.5f), 1f);
        dTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        dTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams dtLp = matchWrap();
        dtLp.topMargin = dp(activity, 2);
        textCol.addView(dTv, dtLp);

        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            tcLp.rightMargin = dp(activity, 10);
            card.addView(textCol, tcLp);
            card.addView(dot, dLp);
        } else {
            dLp.rightMargin = dp(activity, 10);
            card.addView(dot, dLp);
            card.addView(textCol, tcLp);
        }

        card.setOnClickListener(v -> onSelect.run());
        UiDesign.attachPressScale(card);
        return card;
    }

    private static void addMetaRow(
            Activity activity,
            LinearLayout parent,
            UiDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String label,
            String value,
            boolean addTopMargin) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rLp = matchWrap();
        if (addTopMargin) rLp.topMargin = dp(activity, 5);

        TextView lblTv = new TextView(activity);
        lblTv.setText(label);
        lblTv.setTextColor(p.textSecondary);
        lblTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        lblTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        lblTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        row.addView(lblTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valTv = new TextView(activity);
        valTv.setText(value);
        valTv.setTextColor(p.textPrimary);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        valTv.setTypeface(mediumTf);
        row.addView(valTv, wrapWrap());

        parent.addView(row, rLp);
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
        row.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tTv = new TextView(activity);
        tTv.setText(title);
        tTv.setTextColor(p.textPrimary);
        tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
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

    private static TextView createActionPill(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String text,
            int textColor,
            int bgColor) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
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

    private static void copyToClipboard(Context ctx, String text, boolean sensitive) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                ClipData clip = ClipData.newPlainText("TeleVip Settings", text);
                if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                    clip.getDescription().setExtras(extras);
                }
                cm.setPrimaryClip(clip);
            }
        } catch (Throwable ignored) {}
    }

    private static String readClipboardText(Context ctx) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence cs = clip.getItemAt(0).coerceToText(ctx);
            return cs != null ? cs.toString() : "";
        } catch (Throwable ignored) {
            return "";
        }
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
