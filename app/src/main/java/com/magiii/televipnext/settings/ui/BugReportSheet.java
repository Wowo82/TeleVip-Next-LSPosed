package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.DiagnosticLogBuffer;
import com.magiii.televipnext.logging.DiagnosticReportBuilder;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.settings.NativeFeatureNavigator;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.LocalDialogCatalog;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;

import java.io.File;
import java.lang.reflect.Constructor;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-sheet Bug Report sub-page pushed from {@link CreditsSheet}.
 * Prepares privacy-safe environment diagnostics and recent error logs automatically without
 * requiring manual form entry, then sends the full {@code .txt} report directly as a file
 * attachment to the developer's Telegram support bot and opens the chat.
 */
final class BugReportSheet {

    private static final int BUG_ACCENT_COLOR = Color.rgb(249, 115, 22);
    private static final int DANGER_LIGHT = 0xFFD93025;
    private static final int DANGER_DARK = 0xFFFF6B6B;
    private static final int DANGER_BG_LIGHT = 0x1AD93025;
    private static final int DANGER_BG_DARK = 0x26FF6B6B;

    private final Activity activity;
    private final UiBottomSheet sheet;
    private final UiDesign.Palette p;
    private final Typeface mediumTf;
    private final boolean rtl;
    private final String displayHandle;
    private final Handler mainHandler;
    private final TextView toastView;
    private final Runnable[] hideToastHolder;
    private final AtomicBoolean sending = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private DiagnosticReportBuilder.EnvironmentSnapshot snapshot;
    private TelegramChannelClient.Handle activeResolveHandle;
    private Runnable pendingDispatchRunnable;
    private boolean includeFeatures = true;
    private boolean includeLogs;
    private boolean previewExpanded = false;

    private TextView logsValueTv;
    private TextView previewToggleTv;
    private TextView previewBodyTv;
    private TextView sendBtnTv;
    private View clearLogsBtn;

    private BugReportSheet(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            String botHandle,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        this.activity = activity;
        this.sheet = sheet;
        this.p = p;
        this.mediumTf = mediumTf;
        this.rtl = Translator.isRtl();
        this.displayHandle = DiagnosticReportBuilder.formatDisplayHandle(botHandle);
        this.mainHandler = mainHandler;
        this.toastView = toastView;
        this.hideToastHolder = hideToastHolder;
        this.snapshot = DiagnosticReportBuilder.collect(activity);
        this.includeLogs = !this.snapshot.recentLogs.isEmpty();
    }

    static void pushInto(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            String botHandle,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        if (activity == null || sheet == null) return;
        try {
            new BugReportSheet(
                    activity, sheet, p, mediumTf, botHandle,
                    mainHandler, toastView, hideToastHolder
            ).render();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private void render() {
        LinearLayout page = sheet.pushPage(Translator.get(Keys.BugReportTitle), this::onPageClosed);
        if (page == null) return;

        // 1. Helpful intro banner (explains 1-tap file attachment + natural chat workflow)
        page.addView(buildIntroBanner(), matchWrap());

        // 2. Auto-collected diagnostics summary + live expandable preview
        LinearLayout.LayoutParams diagLp = matchWrap();
        diagLp.topMargin = dp(12);
        page.addView(buildDiagnosticsCard(), diagLp);

        // 3. Privacy toggles card
        LinearLayout.LayoutParams privLp = matchWrap();
        privLp.topMargin = dp(12);
        page.addView(buildPrivacyCard(), privLp);

        // 4. Action buttons (Primary: Send .txt to bot | Secondary: Copy Full & Save .txt | Optional: Clear logs)
        LinearLayout.LayoutParams actLp = matchWrap();
        actLp.topMargin = dp(14);
        page.addView(buildActionsSection(), actLp);

        refreshDynamicViews();
    }

    private void onPageClosed() {
        closed.set(true);
        TelegramChannelClient.Handle h = activeResolveHandle;
        activeResolveHandle = null;
        if (h != null) {
            try { h.cancel(); } catch (Throwable ignored) {}
        }
        Runnable pending = pendingDispatchRunnable;
        pendingDispatchRunnable = null;
        if (pending != null) {
            mainHandler.removeCallbacks(pending);
        }
    }

    private boolean isInactive() {
        return closed.get() || activity.isFinishing() || !sheet.dialog.isShowing();
    }

    private View buildIntroBanner() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(p.accentSoft);
        bg.setCornerRadius(dp(p.cardRadiusDp));
        box.setBackground(bg);

        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                p, p.accentBlue, dp(8), UiDesign.ICON_TELEGRAM, Color.WHITE));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(30), dp(30));

        TextView tv = new TextView(activity);
        tv.setText(String.format(Locale.getDefault(), Translator.get(Keys.BugReportHint), displayHandle));
        tv.setTextColor(p.textPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setLineSpacing(dp(2.5f), 1.0f);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        if (rtl) {
            iconLp.leftMargin = dp(12);
            box.addView(tv, tvLp);
            box.addView(icon, iconLp);
        } else {
            iconLp.rightMargin = dp(12);
            box.addView(icon, iconLp);
            box.addView(tv, tvLp);
        }
        return box;
    }

    private View buildDiagnosticsCard() {
        LinearLayout card = CreditsSheet.createOptionsCard(
                activity, p, mediumTf, BUG_ACCENT_COLOR, UiDesign.ICON_BUG, Keys.BugReportSectionDiagnostics);

        String modValue = snapshot.xposedBackend.isEmpty()
                ? snapshot.moduleVersion
                : (snapshot.moduleVersion + " · " + snapshot.xposedBackend);
        String clientValue = snapshot.clientVersion.isEmpty()
                ? snapshot.clientName
                : (snapshot.clientName + " " + snapshot.clientVersion);
        if (snapshot.clientCompatSummary.startsWith("NEWER")) {
            clientValue = clientValue + " (" + snapshot.clientCompatSummary + ")";
        }
        String mappingValue = snapshot.mappingSummary.isEmpty() ? "Direct" : snapshot.mappingSummary;
        String featuresValue = String.format(
                Locale.getDefault(), Translator.get(Keys.BugReportFeaturesCount), snapshot.activeFeatures.size());

        addInfoRow(card, Translator.get(Keys.BugReportModuleLabel), modValue);
        addInfoRow(card, Translator.get(Keys.BugReportClientLabel), clientValue);
        addInfoRow(card, Translator.get(Keys.BugReportResolverLabel), mappingValue);
        addInfoRow(card, Translator.get(Keys.BugReportSystemLabel), snapshot.formatSystemSummary());
        addInfoRow(card, Translator.get(Keys.BugReportFeaturesLabel), featuresValue);
        logsValueTv = addInfoRow(card, Translator.get(Keys.BugReportLogsLabel), "");

        // Expandable live preview toggle
        card.addView(CreditsSheet.createDivider(activity, p));
        LinearLayout toggleRow = new LinearLayout(activity);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        toggleRow.setPadding(dp(16), dp(11), dp(16), dp(11));
        toggleRow.setMinimumHeight(dp(44));
        toggleRow.setBackground(UiDesign.createRowRipple(p.ripple));

        previewToggleTv = new TextView(activity);
        previewToggleTv.setTextColor(p.accentBlue);
        previewToggleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        previewToggleTv.setTypeface(mediumTf);
        previewToggleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        previewToggleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        toggleRow.addView(previewToggleTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        toggleRow.setOnClickListener(v -> {
            previewExpanded = !previewExpanded;
            refreshDynamicViews();
        });
        card.addView(toggleRow, matchWrap());

        previewBodyTv = new TextView(activity);
        previewBodyTv.setTypeface(Typeface.MONOSPACE);
        previewBodyTv.setTextColor(p.textSecondary);
        previewBodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        previewBodyTv.setLineSpacing(dp(2f), 1.0f);
        previewBodyTv.setTextIsSelectable(true);
        previewBodyTv.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable codeBg = new GradientDrawable();
        codeBg.setColor(p.nativeMutedPillBg);
        codeBg.setCornerRadius(dp(10));
        previewBodyTv.setBackground(codeBg);
        previewBodyTv.setVisibility(View.GONE);

        LinearLayout.LayoutParams codeLp = matchWrap();
        codeLp.setMargins(dp(14), dp(2), dp(14), dp(14));
        card.addView(previewBodyTv, codeLp);

        return card;
    }

    private TextView addInfoRow(LinearLayout card, String label, String value) {
        card.addView(CreditsSheet.createDivider(activity, p));

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        TextView labelTv = new TextView(activity);
        labelTv.setText(label);
        labelTv.setTextColor(p.textSecondary);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        labelTv.setSingleLine(true);

        TextView valueTv = new TextView(activity);
        valueTv.setText(value);
        valueTv.setTextColor(p.textPrimary);
        valueTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        valueTv.setTypeface(mediumTf);
        valueTv.setMaxLines(2);
        valueTv.setEllipsize(TextUtils.TruncateAt.END);
        valueTv.setGravity(rtl ? Gravity.LEFT : Gravity.RIGHT);
        valueTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        if (rtl) {
            labelLp.leftMargin = dp(12);
            row.addView(valueTv, valueLp);
            row.addView(labelTv, labelLp);
        } else {
            labelLp.rightMargin = dp(12);
            row.addView(labelTv, labelLp);
            row.addView(valueTv, valueLp);
        }
        card.addView(row, matchWrap());
        return valueTv;
    }

    private View buildPrivacyCard() {
        LinearLayout card = CreditsSheet.createOptionsCard(
                activity, p, mediumTf, Color.rgb(52, 199, 89), UiDesign.ICON_GHOST, Keys.BugReportSectionPrivacy);

        card.addView(CreditsSheet.createDivider(activity, p));
        card.addView(CreditsSheet.createSwitchRow(
                activity, p, Keys.BugReportIncludeFeatures, Keys.BugReportIncludeFeaturesDesc,
                includeFeatures, checked -> {
                    includeFeatures = checked;
                    refreshDynamicViews();
                }));

        card.addView(CreditsSheet.createDivider(activity, p));
        card.addView(CreditsSheet.createSwitchRow(
                activity, p, Keys.BugReportIncludeLogs, Keys.BugReportIncludeLogsDesc,
                includeLogs, checked -> {
                    includeLogs = checked;
                    refreshDynamicViews();
                }));

        return card;
    }

    private View buildActionsSection() {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);

        // Primary CTA: Send .txt report file directly to @televipnext_bot
        sendBtnTv = new TextView(activity);
        sendBtnTv.setText(String.format(Locale.getDefault(), Translator.get(Keys.BugReportOpenBot), displayHandle));
        sendBtnTv.setTextColor(Color.WHITE);
        sendBtnTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        sendBtnTv.setTypeface(mediumTf);
        sendBtnTv.setGravity(Gravity.CENTER);
        sendBtnTv.setPadding(dp(16), dp(13), dp(16), dp(13));
        sendBtnTv.setMinimumHeight(dp(48));
        float btnRadius = dp(14);
        sendBtnTv.setBackground(UiDesign.createPrimaryButtonDrawable(p, btnRadius));
        sendBtnTv.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), btnRadius));
        sendBtnTv.setClipToOutline(true);
        sendBtnTv.setOnClickListener(v -> sendReportFileToBot());
        UiDesign.attachPressScale(sendBtnTv);
        container.addView(sendBtnTv, matchWrap());

        // Secondary row: Copy Full Report | Save Log (.txt)
        LinearLayout secRow = new LinearLayout(activity);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        LinearLayout.LayoutParams secLp = matchWrap();
        secLp.topMargin = dp(10);

        TextView copyBtn = createSecondaryPill(Translator.get(Keys.BugReportCopyFull), p.accentBlue, p.accentSoft);
        copyBtn.setOnClickListener(v -> copyFullReport());

        TextView saveBtn = createSecondaryPill(Translator.get(Keys.BugReportSaveFile), p.textPrimary, p.nativeMutedPillBg);
        final AtomicBoolean saving = new AtomicBoolean(false);
        saveBtn.setOnClickListener(v -> saveFullReportAsync(saving));

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        leftLp.setMarginEnd(dp(8));
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        secRow.addView(copyBtn, leftLp);
        secRow.addView(saveBtn, rightLp);
        container.addView(secRow, secLp);

        // Tertiary action: Clear Recent Logs (only shown when logs exist)
        int dangerFg = p.light ? DANGER_LIGHT : DANGER_DARK;
        int dangerBg = p.light ? DANGER_BG_LIGHT : DANGER_BG_DARK;
        TextView clearBtn = createSecondaryPill(Translator.get(Keys.BugReportClearLogs), dangerFg, dangerBg);
        clearBtn.setOnClickListener(v -> clearRecentLogs());
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        clearLp.topMargin = dp(10);
        clearLogsBtn = clearBtn;
        container.addView(clearBtn, clearLp);

        return container;
    }

    private TextView createSecondaryPill(String label, int textColor, int bgColor) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(mediumTf);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        float r = dp(12);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(r);
        tv.setBackground(bg);
        tv.setForeground(UiDesign.createPillRippleOverlay(p.ripple, r));
        tv.setClipToOutline(true);
        UiDesign.attachPressScale(tv);
        return tv;
    }

    private void refreshDynamicViews() {
        int logCount = snapshot.recentLogs.size();
        if (logsValueTv != null) {
            if (logCount > 0) {
                logsValueTv.setText(String.format(
                        Locale.getDefault(), Translator.get(Keys.BugReportLogsCount), logCount));
                logsValueTv.setTextColor(BUG_ACCENT_COLOR);
            } else {
                logsValueTv.setText(Translator.get(Keys.BugReportLogsEmpty));
                logsValueTv.setTextColor(p.textMuted);
            }
        }
        if (previewToggleTv != null) {
            previewToggleTv.setText(Translator.get(
                    previewExpanded ? Keys.BugReportPreviewHide : Keys.BugReportPreviewShow));
        }
        if (previewBodyTv != null) {
            if (previewExpanded) {
                previewBodyTv.setText(DiagnosticReportBuilder.buildFullReport(
                        snapshot, includeFeatures, includeLogs));
                previewBodyTv.setVisibility(View.VISIBLE);
            } else {
                previewBodyTv.setVisibility(View.GONE);
            }
        }
        if (clearLogsBtn != null) {
            clearLogsBtn.setVisibility(logCount > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void setSendingState(boolean busy) {
        if (sendBtnTv == null) return;
        sendBtnTv.setEnabled(!busy);
        sendBtnTv.setAlpha(busy ? 0.72f : 1f);
        sendBtnTv.setText(busy
                ? Translator.get(Keys.BugReportSending)
                : String.format(Locale.getDefault(), Translator.get(Keys.BugReportOpenBot), displayHandle));
    }

    /**
     * Generates the full {@code .txt} diagnostic report, resolves {@code @televipnext_bot},
     * attaches and sends the file directly via Telegram's native {@code SendMessagesHelper},
     * then opens the bot chat so the user can describe the issue or send screenshots naturally.
     * Falls back cleanly to Telegram's native {@code ACTION_SEND} file share picker if direct
     * sending is unavailable.
     */
    private void sendReportFileToBot() {
        if (!sending.compareAndSet(false, true)) return;
        setSendingState(true);

        final int account = UserConfig.getSelectedAccount();
        final String fullReport = DiagnosticReportBuilder.buildFullReport(snapshot, includeFeatures, includeLogs);
        final String caption = DiagnosticReportBuilder.buildAttachmentCaption(snapshot, includeFeatures, includeLogs);

        MessageStorage.getStorage().post(() -> {
            final File reportFile = DiagnosticReportBuilder.writeTempReportFile(activity, fullReport);
            mainHandler.post(() -> {
                if (isInactive()) {
                    sending.set(false);
                    return;
                }
                if (reportFile == null) {
                    fallbackShareOrOpenBot(fullReport, caption);
                    return;
                }
                activeResolveHandle = TelegramChannelClient.resolveUser(account, displayHandle, true, userInfo -> {
                    activeResolveHandle = null;
                    if (isInactive()) {
                        sending.set(false);
                        return;
                    }
                    if (userInfo == null || userInfo.userId <= 0L) {
                        fallbackShareOrOpenBot(fullReport, caption);
                        return;
                    }
                    final long botUserId = userInfo.userId;
                    boolean alreadyStarted = hasExistingDialog(botUserId);
                    Runnable dispatchDocument = () -> {
                        pendingDispatchRunnable = null;
                        if (isInactive()) {
                            sending.set(false);
                            return;
                        }
                        boolean sent = TelegramChannelClient.sendDocumentToPeer(
                                account, botUserId, reportFile, "text/plain", caption);
                        if (sent) {
                            sending.set(false);
                            showSystemToast(String.format(
                                    Locale.getDefault(), Translator.get(Keys.BugReportOpeningBotToast), displayHandle));
                            openBotChat(botUserId);
                        } else {
                            fallbackShareOrOpenBot(fullReport, caption);
                        }
                    };

                    if (!alreadyStarted) {
                        // First contact with the support bot: send /start first so the bot
                        // initializes the conversation before receiving the report attachment.
                        TelegramChannelClient.sendTextToPeer(account, botUserId, "/start");
                        pendingDispatchRunnable = dispatchDocument;
                        mainHandler.postDelayed(dispatchDocument, 450L);
                    } else {
                        dispatchDocument.run();
                    }
                });
            });
        });
    }

    private static boolean hasExistingDialog(long dialogId) {
        if (dialogId == 0L) return false;
        try {
            for (LocalDialogCatalog.DialogInfo info : LocalDialogCatalog.listDialogs()) {
                if (info != null && info.dialogId == dialogId) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void openBotChat(long botUserId) {
        try {
            if (sheet.dialog.isShowing()) {
                sheet.dialog.dismiss();
            }
        } catch (Throwable ignored) {}

        if (botUserId > 0L) {
            try {
                Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
                if (chatCls != null) {
                    Constructor<?> ctor = chatCls.getDeclaredConstructor(Bundle.class);
                    ctor.setAccessible(true);
                    Bundle args = new Bundle();
                    args.putLong("user_id", botUserId);
                    Object fragment = ctor.newInstance(args);
                    if (NativeFeatureNavigator.presentFragment(activity, fragment, false, false)) {
                        return;
                    }
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
        String url = DiagnosticReportBuilder.buildTelegramBotUrl(displayHandle);
        CreditsSheet.openUrl(activity, url, null);
    }

    private void fallbackShareOrOpenBot(String fullReport, String caption) {
        MessageStorage.getStorage().post(() -> {
            final DiagnosticReportBuilder.ExportedReport exported =
                    DiagnosticReportBuilder.exportReportToDownloadsWithUri(activity, fullReport);
            mainHandler.post(() -> {
                sending.set(false);
                setSendingState(false);
                if (isInactive()) return;

                if (exported != null && exported.contentUri != null) {
                    try {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("text/plain");
                        share.putExtra(Intent.EXTRA_STREAM, exported.contentUri);
                        share.putExtra(Intent.EXTRA_SUBJECT, "TeleVip Next Bug Report");
                        share.putExtra(Intent.EXTRA_TEXT, caption);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        String pkg = !TextUtils.isEmpty(Utils.pkgName) ? Utils.pkgName : activity.getPackageName();
                        if (!TextUtils.isEmpty(pkg)) {
                            share.setPackage(pkg);
                        }
                        if (sheet.dialog.isShowing()) {
                            sheet.dialog.dismiss();
                        }
                        activity.startActivity(share);
                        return;
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }

                if (exported != null && exported.displayPath != null) {
                    showSystemToast(String.format(
                            Locale.getDefault(), Translator.get(Keys.BugReportSavedFile), exported.displayPath));
                }
                String url = DiagnosticReportBuilder.buildTelegramBotUrl(displayHandle);
                CreditsSheet.openUrl(activity, url, sheet.dialog);
            });
        });
    }

    private void showSystemToast(String msg) {
        try {
            Toast.makeText(activity.getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {}
    }

    private void copyFullReport() {
        String full = DiagnosticReportBuilder.buildFullReport(snapshot, includeFeatures, includeLogs);
        copyToClipboard("TeleVip Diagnostic Report", full);
        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, Translator.get(Keys.BugReportCopiedFull));
    }

    private void saveFullReportAsync(AtomicBoolean saving) {
        if (!saving.compareAndSet(false, true)) return;
        final String full = DiagnosticReportBuilder.buildFullReport(snapshot, includeFeatures, includeLogs);
        MessageStorage.getStorage().post(() -> {
            String savedPath = null;
            try {
                savedPath = DiagnosticReportBuilder.exportReportToDownloads(activity, full);
            } catch (Throwable t) {
                Logger.e(t);
            }
            final String target = savedPath;
            mainHandler.post(() -> {
                saving.set(false);
                if (activity.isFinishing() || !sheet.dialog.isShowing()) return;
                if (target != null) {
                    UiBottomSheet.showToast(
                            toastView, mainHandler, hideToastHolder,
                            String.format(Locale.getDefault(), Translator.get(Keys.BugReportSavedFile), target));
                } else {
                    UiBottomSheet.showToast(
                            toastView, mainHandler, hideToastHolder,
                            Translator.get(Keys.BugReportSaveFailed));
                }
            });
        });
    }

    private void clearRecentLogs() {
        DiagnosticLogBuffer.getDefault().clear();
        snapshot = DiagnosticReportBuilder.collect(activity);
        refreshDynamicViews();
        UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, Translator.get(Keys.BugReportLogsCleared));
    }

    private void copyToClipboard(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && text != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
            }
        } catch (Throwable ignored) {}
    }

    private int dp(float v) {
        return CreditsSheet.dp(activity, v);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
