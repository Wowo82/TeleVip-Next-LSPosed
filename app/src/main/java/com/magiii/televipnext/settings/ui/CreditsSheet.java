package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.Configs.NativeFeatureRegistry;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.DiagnosticReportBuilder;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.updater.BuildIdentity;
import com.magiii.televipnext.updater.UpdateManager;
import com.magiii.televipnext.utils.JsonAssetReader;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.browser.Browser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Credits & About bottom sheet with module/client versions,
 * update controls, language selector, and data-driven sections from {@code assets/credits.json}.
 */
public final class CreditsSheet {

    private static final int[] AUTO_AVATAR_COLORS = new int[]{
            0xFF2A85FF, 0xFF34C759, 0xFFAF52DE, 0xFFFF9F0A,
            0xFF5856D6, 0xFFFF375F, 0xFF0EA5E9, 0xFF14B8A6
    };

    @FunctionalInterface
    interface SwitchToggleListener {
        void onToggle(boolean checked);
    }

    private CreditsSheet() {}

    public static void show(Context ctx) {
        show(ctx, null);
    }

    public static void show(Context ctx, Runnable onSettingsChanged) {
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null) return;

        try {
            boolean light = Theme.isLight();
            UiDesign.Palette p = UiDesign.Palette.of(light);
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            Typeface boldTf = Typeface.DEFAULT_BOLD;
            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToastHolder = new Runnable[1];
            UpdateManager.Listener[] updateListenerHolder = new UpdateManager.Listener[1];
            ContributorsRepository.Listener[] contribListenerHolder = new ContributorsRepository.Listener[1];

            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.CreditsTitle), 0.86f, 720);
            Dialog dialog = sheet.dialog;
            dialog.setOnDismissListener(d -> {
                if (updateListenerHolder[0] != null) {
                    UpdateManager.removeListener(updateListenerHolder[0]);
                    updateListenerHolder[0] = null;
                }
                if (contribListenerHolder[0] != null) {
                    ContributorsRepository.removeListener(contribListenerHolder[0]);
                    contribListenerHolder[0] = null;
                }
                if (hideToastHolder[0] != null) {
                    mainHandler.removeCallbacks(hideToastHolder[0]);
                    hideToastHolder[0] = null;
                }
            });

            // Floating toast overlay
            TextView toastView = sheet.attachToastOverlay();

            final LinearLayout content = sheet.content;
            final JSONObject json = loadCreditsData();
            final String appName = json.optString("name", "TeleVip Next");
            final String supportBot = json.optString("supportBot", DiagnosticReportBuilder.DEFAULT_SUPPORT_BOT);
            final List<JSONObject> specialThanks = collectSpecialThanks(json.optJSONArray("specialThanks"));
            final Map<String, JSONObject> contributorMeta = collectContributorMeta(json.optJSONObject("contributorMeta"));
            final JSONArray sections = json.optJSONArray("sections");

            final Runnable[] rebuildRootHolder = new Runnable[1];
            rebuildRootHolder[0] = () -> {
                if (updateListenerHolder[0] != null) {
                    UpdateManager.removeListener(updateListenerHolder[0]);
                    updateListenerHolder[0] = null;
                }
                if (contribListenerHolder[0] != null) {
                    ContributorsRepository.removeListener(contribListenerHolder[0]);
                    contribListenerHolder[0] = null;
                }
                sheet.refreshLayoutDirection();
                sheet.setRootHeader(Translator.get(Keys.CreditsTitle), null);
                content.removeAllViews();

                String tagline = resolveLocalized(json, "taglineKey", "tagline", Translator.get(Keys.CreditsTagline));

                // 3a. Compact Identity & Client Environment Card
                content.addView(buildHeroCard(activity, p, mediumTf, boldTf, appName, tagline, mainHandler, toastView, hideToastHolder));

                // 3b. Updates Card (first options section)
                View updatesCard = buildUpdatesCard(activity, p, mediumTf, updateListenerHolder);
                LinearLayout.LayoutParams updatesLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                updatesLp.topMargin = dp(activity, 12);
                content.addView(updatesCard, updatesLp);

                // 3c. Experimental Card (only on clients with built-in native equivalents)
                if (NativeFeatureRegistry.hasAnyForClient(ClientManager.getCurrent())) {
                    View experimentalCard = buildExperimentalCard(activity, p, mediumTf, onSettingsChanged);
                    LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    expLp.topMargin = dp(activity, 12);
                    content.addView(experimentalCard, expLp);
                }

                // 3d. Language Card
                View languageCard = buildLanguageCard(activity, p, mediumTf, sheet, onSettingsChanged, rebuildRootHolder[0]);
                LinearLayout.LayoutParams langLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                langLp.topMargin = dp(activity, 12);
                content.addView(languageCard, langLp);

                // 3e. Supported Clients Card
                View clientsCard = buildSupportedClientsCard(
                        activity, sheet, p, mediumTf, boldTf, mainHandler, toastView, hideToastHolder);
                LinearLayout.LayoutParams clientsLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clientsLp.topMargin = dp(activity, 12);
                content.addView(clientsCard, clientsLp);

                // 3f. Direct Bug Reporting Card
                View bugReportCard = buildBugReportCard(
                        activity, sheet, p, mediumTf, supportBot,
                        mainHandler, toastView, hideToastHolder);
                LinearLayout.LayoutParams bugLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bugLp.topMargin = dp(activity, 12);
                content.addView(bugReportCard, bugLp);

                // 3g. Data-driven Credits & Links sections + compact Contributors entry row
                final FrameLayout contribSlot = new FrameLayout(activity);
                LinearLayout.LayoutParams contribSlotLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                contribSlotLp.topMargin = dp(activity, 12);
                content.addView(contribSlot, contribSlotLp);

                if (sections != null) {
                    for (int i = 0; i < sections.length(); i++) {
                        JSONObject sec = sections.optJSONObject(i);
                        if (sec == null) continue;
                        View card = buildSectionCard(activity, p, mediumTf, boldTf, sec, dialog);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        lp.topMargin = dp(activity, 12);
                        content.addView(card, lp);
                    }
                }

                populateContributorsEntrySlot(
                        contribSlot, activity, sheet, p, mediumTf, boldTf,
                        ContributorsRepository.getCached(), contributorMeta, specialThanks,
                        ContributorsRepository.isLoading());
                contribListenerHolder[0] = (contributors, loading) -> {
                    if (dialog.isShowing()) {
                        populateContributorsEntrySlot(
                                contribSlot, activity, sheet, p, mediumTf, boldTf,
                                contributors, contributorMeta, specialThanks, loading);
                    }
                };
                ContributorsRepository.addListener(contribListenerHolder[0]);
                ContributorsRepository.refreshIfNeeded();
            };

            rebuildRootHolder[0].run();
            sheet.present(light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static View buildHeroCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            String appName,
            String tagline,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {

        final boolean rtl = Translator.isRtl();
        LinearLayout hero = new LinearLayout(activity);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(activity, 16), dp(activity, 16), dp(activity, 16), dp(activity, 14));
        float cardR = dp(activity, p.cardRadiusDp);
        hero.setBackground(UiDesign.createCardDrawable(p, cardR));
        hero.setForeground(UiDesign.createPillRippleOverlay(p.ripple, cardR));
        hero.setClipToOutline(true);

        String versionLabel = BuildIdentity.getLoadedVersionWithCode();
        String clientName = ClientManager.getCurrentDisplayName(activity);
        String clientVer = resolveClientVersion(activity);
        String clientFull = clientVer.isEmpty() ? clientName : (clientName + " · " + clientVer);

        // Compact horizontal header: [40dp emblem] [AppName + VersionTag / Tagline]
        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView emblem = new ImageView(activity);
        emblem.setImageDrawable(UiDesign.UiIcons.brandEmblemDrawable(p, dp(activity, 10)));
        LinearLayout.LayoutParams emblemLp = new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40));

        LinearLayout infoCol = new LinearLayout(activity);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        LinearLayout titleLine = new LinearLayout(activity);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);

        TextView nameTv = new TextView(activity);
        nameTv.setText(appName);
        nameTv.setTextColor(p.textPrimary);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        nameTv.setTypeface(boldTf);
        nameTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        nameTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        nameTv.setSingleLine(true);

        TextView verPill = new TextView(activity);
        verPill.setText(versionLabel);
        verPill.setTextColor(p.accentBlue);
        verPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        verPill.setTypeface(mediumTf);
        verPill.setSingleLine(true);
        verPill.setPadding(dp(activity, 8), dp(activity, 2.5f), dp(activity, 8), dp(activity, 2.5f));
        GradientDrawable verBg = new GradientDrawable();
        verBg.setCornerRadius(dp(activity, 6));
        verBg.setColor(p.accentSoft);
        verPill.setBackground(verBg);

        TextView devPill = null;
        if (BuildIdentity.isDevBuild()) {
            devPill = new TextView(activity);
            devPill.setText(BuildIdentity.getDevBadgeLabel());
            devPill.setTextColor(UiDesign.devBadgeTextColor(p));
            devPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            devPill.setTypeface(mediumTf);
            devPill.setSingleLine(true);
            devPill.setPadding(dp(activity, 7), dp(activity, 2.5f), dp(activity, 7), dp(activity, 2.5f));
            GradientDrawable devBg = new GradientDrawable();
            devBg.setCornerRadius(dp(activity, 6));
            devBg.setColor(UiDesign.devBadgeBgColor(p));
            devPill.setBackground(devBg);
        }

        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (rtl) {
            if (devPill != null) {
                LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                devLp.rightMargin = dp(activity, 6);
                titleLine.addView(devPill, devLp);
            }
            verLp.rightMargin = dp(activity, 8);
            titleLine.addView(verPill, verLp);
            titleLine.addView(nameTv);
        } else {
            verLp.leftMargin = dp(activity, 8);
            titleLine.addView(nameTv);
            titleLine.addView(verPill, verLp);
            if (devPill != null) {
                LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                devLp.leftMargin = dp(activity, 6);
                titleLine.addView(devPill, devLp);
            }
        }
        infoCol.addView(titleLine);

        TextView tagTv = new TextView(activity);
        tagTv.setText(tagline);
        tagTv.setTextColor(p.textSecondary);
        tagTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tagTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tagTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.topMargin = dp(activity, 2);
        infoCol.addView(tagTv, tagLp);

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            emblemLp.leftMargin = dp(activity, 12);
            topRow.addView(infoCol, colLp);
            topRow.addView(emblem, emblemLp);
        } else {
            emblemLp.rightMargin = dp(activity, 12);
            topRow.addView(emblem, emblemLp);
            topRow.addView(infoCol, colLp);
        }
        hero.addView(topRow);

        // Host client + version pill below header (+ festive greeting pill during Christmas)
        LinearLayout pillsRow = new LinearLayout(activity);
        pillsRow.setOrientation(LinearLayout.HORIZONTAL);
        pillsRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        pillsRow.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);

        TextView clientPill = new TextView(activity);
        clientPill.setText(clientFull);
        clientPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        clientPill.setTypeface(mediumTf);
        clientPill.setTextColor(p.textSecondary);
        clientPill.setSingleLine(true);
        clientPill.setEllipsize(TextUtils.TruncateAt.END);
        clientPill.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5));
        GradientDrawable clientBg = new GradientDrawable();
        clientBg.setCornerRadius(dp(activity, 8));
        clientBg.setColor(p.pillFillTop);
        clientPill.setBackground(clientBg);

        if (ChristmasTheme.isActive()) {
            clientPill.setMaxWidth(dp(activity, 185));
            LinearLayout holidayPill = new LinearLayout(activity);
            holidayPill.setOrientation(LinearLayout.HORIZONTAL);
            holidayPill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            holidayPill.setGravity(Gravity.CENTER_VERTICAL);
            holidayPill.setPadding(dp(activity, 9), dp(activity, 4.5f), dp(activity, 10), dp(activity, 4.5f));
            int tintText = p.light ? Color.rgb(190, 32, 54) : Color.rgb(255, 168, 178);
            GradientDrawable holBg = new GradientDrawable();
            holBg.setCornerRadius(dp(activity, 8));
            holBg.setColor(p.light ? Color.argb(24, 225, 48, 70) : Color.argb(42, 239, 68, 92));
            holBg.setStroke(Math.max(1, dp(activity, 0.8f)),
                    p.light ? Color.argb(56, 225, 48, 70) : Color.argb(85, 255, 130, 145));
            holidayPill.setBackground(holBg);

            ImageView flakeIv = new ImageView(activity);
            flakeIv.setImageDrawable(ChristmasDecor.createSnowflakeIcon(tintText));
            LinearLayout.LayoutParams flakeLp = new LinearLayout.LayoutParams(dp(activity, 12), dp(activity, 12));

            TextView holTv = new TextView(activity);
            holTv.setText(Translator.get(Keys.ChristmasGreeting));
            holTv.setTextColor(tintText);
            holTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            holTv.setTypeface(mediumTf);
            holTv.setSingleLine(true);

            if (rtl) {
                flakeLp.leftMargin = dp(activity, 5);
                holidayPill.addView(holTv);
                holidayPill.addView(flakeIv, flakeLp);
            } else {
                flakeLp.rightMargin = dp(activity, 5);
                holidayPill.addView(flakeIv, flakeLp);
                holidayPill.addView(holTv);
            }

            LinearLayout.LayoutParams clientPillLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            LinearLayout.LayoutParams holLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rtl) {
                holLp.rightMargin = dp(activity, 8);
                pillsRow.addView(holidayPill, holLp);
                pillsRow.addView(clientPill, clientPillLp);
            } else {
                holLp.leftMargin = dp(activity, 8);
                pillsRow.addView(clientPill, clientPillLp);
                pillsRow.addView(holidayPill, holLp);
            }
        } else {
            pillsRow.addView(clientPill, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout.LayoutParams pillsRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillsRowLp.topMargin = dp(activity, 12);
        hero.addView(pillsRow, pillsRowLp);

        hero.setOnClickListener(v -> {
            String pkg = !TextUtils.isEmpty(Utils.pkgName) ? Utils.pkgName : activity.getPackageName();
            String copyText = appName + " " + versionLabel + " • " + clientFull
                    + (!TextUtils.isEmpty(pkg) ? " (" + pkg + ")" : "");
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("TeleVip Info", copyText));
            }
            UiBottomSheet.showToast(toastView, mainHandler, hideToastHolder, Translator.get(Keys.CreditsCopiedInfo));
        });

        return hero;
    }

    private static View buildUpdatesCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            UpdateManager.Listener[] updateListenerHolder) {

        final boolean rtl = Translator.isRtl();
        LinearLayout card = createOptionsCard(
                activity, p, mediumTf, Color.rgb(48, 209, 88), UiDesign.ICON_UPDATE, Keys.UpdatesSettings);

        // Row 1: Check for Updates
        card.addView(createDivider(activity, p));
        LinearLayout checkRow = new LinearLayout(activity);
        checkRow.setOrientation(LinearLayout.HORIZONTAL);
        checkRow.setGravity(Gravity.CENTER_VERTICAL);
        checkRow.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        checkRow.setMinimumHeight(dp(activity, 52));
        checkRow.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout checkTextCol = new LinearLayout(activity);
        checkTextCol.setOrientation(LinearLayout.VERTICAL);
        checkTextCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView checkTitle = new TextView(activity);
        checkTitle.setText(Translator.get(Keys.CheckForUpdates));
        checkTitle.setTextColor(p.textPrimary);
        checkTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        checkTitle.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        checkTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        checkTextCol.addView(checkTitle);

        TextView checkSub = new TextView(activity);
        checkSub.setText(Translator.get(Keys.CheckForUpdatesDesc, UpdateManager.getCurrentVersionTag()));
        checkSub.setTextColor(p.textSecondary);
        checkSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        checkSub.setLineSpacing(dp(activity, 2), 1.0f);
        checkSub.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        checkSub.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams checkSubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkSubLp.topMargin = dp(activity, 2);
        checkTextCol.addView(checkSub, checkSubLp);

        TextView valTv = new TextView(activity);
        valTv.setTextColor(p.accentBlue);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        valTv.setTypeface(mediumTf);
        valTv.setSingleLine(true);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(p.accentSoft);
        pillBg.setCornerRadius(dp(activity, 10));
        valTv.setBackground(pillBg);
        valTv.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));

        bindUpdateStatusPill(valTv, pillBg, p, UpdateManager.getState(), UpdateManager.getLatestRelease());
        if (updateListenerHolder[0] != null) {
            UpdateManager.removeListener(updateListenerHolder[0]);
        }
        updateListenerHolder[0] = (state, release) -> bindUpdateStatusPill(valTv, pillBg, p, state, release);
        UpdateManager.addListener(updateListenerHolder[0]);

        LinearLayout.LayoutParams checkTextLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (rtl) {
            valLp.rightMargin = dp(activity, 12);
            checkRow.addView(valTv, valLp);
            checkRow.addView(checkTextCol, checkTextLp);
        } else {
            checkTextLp.rightMargin = dp(activity, 12);
            checkRow.addView(checkTextCol, checkTextLp);
            checkRow.addView(valTv, valLp);
        }
        checkRow.setOnClickListener(v -> UpdateManager.onCheckRowClicked(activity));
        card.addView(checkRow);

        // Row 2: Auto-Check & Download Updates
        card.addView(createDivider(activity, p));
        boolean autoEnabled = !ConfigPreferences.contains(Keys.AutoUpdateCheck)
                || ConfigPreferences.getBoolean(Keys.AutoUpdateCheck);
        card.addView(createSwitchRow(
                activity, p, Keys.AutoUpdateCheck, Keys.AutoUpdateCheck + "Desc",
                autoEnabled, next -> ConfigPreferences.putBoolean(Keys.AutoUpdateCheck, next)));

        return card;
    }

    private static View buildLanguageCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            UiBottomSheet creditsSheet,
            Runnable onSettingsChanged,
            Runnable onRebuildRoot) {
        return buildEntryNavigationCard(
                activity, p, mediumTf,
                Color.rgb(88, 86, 214), UiDesign.ICON_LANGUAGE,
                Translator.get(Keys.Language),
                Translator.get(Keys.Language + "Desc"),
                Translator.getLanguageDisplayName(Translator.getSelectedLanguage()),
                v -> pushLanguagePage(activity, creditsSheet, p, mediumTf, onSettingsChanged, onRebuildRoot));
    }

    private static View buildSupportedClientsCard(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        return buildEntryNavigationCard(
                activity, p, mediumTf,
                Color.rgb(14, 165, 233), UiDesign.ICON_DEVICES,
                Translator.get(Keys.SupportedClientsTitle),
                Translator.get(Keys.SupportedClientsSubtitle),
                String.valueOf(ClientManager.Client.values().length),
                v -> SupportedClientsSheet.pushInto(
                        activity, sheet, p, mediumTf, boldTf, mainHandler, toastView, hideToastHolder));
    }

    private static View buildBugReportCard(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            String supportBot,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        String handle = DiagnosticReportBuilder.formatDisplayHandle(supportBot);
        return buildEntryNavigationCard(
                activity, p, mediumTf,
                Color.rgb(249, 115, 22), UiDesign.ICON_BUG,
                Translator.get(Keys.BugReportTitle),
                Translator.get(Keys.BugReportSubtitle),
                handle,
                v -> BugReportSheet.pushInto(
                        activity, sheet, p, mediumTf, supportBot,
                        mainHandler, toastView, hideToastHolder));
    }

    private static View buildEntryNavigationCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            int badgeColor,
            int iconType,
            String title,
            String subtitle,
            String pillText,
            View.OnClickListener onClick) {

        final boolean rtl = Translator.isRtl();
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
        card.setMinimumHeight(dp(activity, 58));
        float cardR = dp(activity, p.cardRadiusDp);
        card.setBackground(UiDesign.createCardDrawable(p, cardR));
        card.setForeground(UiDesign.createPillRippleOverlay(p.ripple, cardR));
        card.setClipToOutline(true);

        ImageView badge = new ImageView(activity);
        badge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(p, badgeColor, dp(activity, 10), iconType, Color.WHITE));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(activity);
        titleTv.setText(title);
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTypeface(mediumTf);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        TextView subTv = new TextView(activity);
        subTv.setText(subtitle);
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subTv.setLineSpacing(dp(activity, 2), 1.0f);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(activity, 2);
        textCol.addView(subTv, subLp);

        TextView endPill = new TextView(activity);
        endPill.setText(pillText);
        endPill.setTextColor(p.accentBlue);
        endPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        endPill.setTypeface(mediumTf);
        endPill.setMaxLines(1);
        endPill.setEllipsize(TextUtils.TruncateAt.END);
        endPill.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(p.accentSoft);
        pillBg.setCornerRadius(dp(activity, 10));
        endPill.setBackground(pillBg);

        ImageView chev = new ImageView(activity);
        chev.setImageDrawable(UiDesign.UiIcons.chevronRight(p.textMuted, rtl));
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));

        LinearLayout endGroup = new LinearLayout(activity);
        endGroup.setOrientation(LinearLayout.HORIZONTAL);
        endGroup.setGravity(Gravity.CENTER_VERTICAL);
        if (rtl) {
            chevLp.rightMargin = dp(activity, 6);
            endGroup.addView(chev, chevLp);
            endGroup.addView(endPill);
        } else {
            chevLp.leftMargin = dp(activity, 6);
            endGroup.addView(endPill);
            endGroup.addView(chev, chevLp);
        }

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (rtl) {
            endLp.rightMargin = dp(activity, 10);
            badgeLp.leftMargin = dp(activity, 12);
            card.addView(endGroup, endLp);
            card.addView(textCol, textLp);
            card.addView(badge, badgeLp);
        } else {
            badgeLp.rightMargin = dp(activity, 12);
            textLp.rightMargin = dp(activity, 10);
            card.addView(badge, badgeLp);
            card.addView(textCol, textLp);
            card.addView(endGroup, endLp);
        }

        card.setOnClickListener(onClick);
        UiDesign.attachPressScale(card);
        return card;
    }

    private static View buildExperimentalCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            Runnable onSettingsChanged) {
        LinearLayout card = createOptionsCard(
                activity, p, mediumTf, Color.rgb(255, 149, 0), UiDesign.ICON_EXPERIMENTAL, Keys.ExperimentalSettings);
        card.addView(createDivider(activity, p));
        card.addView(createSwitchRow(
                activity, p, Keys.AllowNativeClientFeatures, Keys.AllowNativeClientFeaturesDesc,
                ConfigManager.isAllowNativeClientFeatures(), next -> {
                    ConfigManager.setAllowNativeClientFeatures(activity, next);
                    if (onSettingsChanged != null) onSettingsChanged.run();
                }));
        return card;
    }

    static LinearLayout createOptionsCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            int badgeColor,
            int iconType,
            String titleKey) {
        final boolean rtl = Translator.isRtl();
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(activity, p.cardRadiusDp)));
        card.setClipToOutline(true);

        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 10));

        ImageView badge = new ImageView(activity);
        badge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(p, badgeColor, dp(activity, 7), iconType, Color.WHITE));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24));

        TextView headerTv = new TextView(activity);
        headerTv.setText(Translator.get(titleKey));
        headerTv.setTextColor(p.accentBlue);
        headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        headerTv.setTypeface(mediumTf);
        headerTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        if (rtl) {
            badgeLp.leftMargin = dp(activity, 10);
            headerRow.addView(headerTv);
            headerRow.addView(badge, badgeLp);
        } else {
            badgeLp.rightMargin = dp(activity, 10);
            headerRow.addView(badge, badgeLp);
            headerRow.addView(headerTv);
        }
        card.addView(headerRow);
        return card;
    }

    static View createSwitchRow(
            Activity activity,
            UiDesign.Palette p,
            String titleKey,
            String descKey,
            boolean initialChecked,
            SwitchToggleListener onToggle) {
        final boolean rtl = Translator.isRtl();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        row.setMinimumHeight(dp(activity, 52));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(activity);
        titleTv.setText(Translator.get(titleKey));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        TextView subTv = new TextView(activity);
        subTv.setText(Translator.get(descKey));
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subTv.setLineSpacing(dp(activity, 2), 1.0f);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(activity, 2);
        textCol.addView(subTv, subLp);

        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, initialChecked, p);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 28));
        if (rtl) {
            swLp.rightMargin = dp(activity, 14);
            row.addView(sw, swLp);
            row.addView(textCol, textLp);
        } else {
            textLp.rightMargin = dp(activity, 14);
            row.addView(textCol, textLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next, true);
            if (onToggle != null) onToggle.onToggle(next);
        });
        return row;
    }

    private static void pushLanguagePage(
            Activity activity,
            UiBottomSheet creditsSheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            Runnable onLanguageChanged,
            Runnable onRebuildRoot) {
        if (activity == null || creditsSheet == null) return;
        LinearLayout page = creditsSheet.pushPage(Translator.get(Keys.Language), null);
        if (page == null) return;

        final boolean rtl = Translator.isRtl();
        final String[] codes = Translator.SUPPORTED_LANGS;
        final String selected = Translator.getSelectedLanguage();

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 8));
        card.setBackground(UiDesign.createCardDrawable(p, dp(activity, p.cardRadiusDp)));
        card.setClipToOutline(true);

        View selectedRow = null;
        for (int i = 0; i < codes.length; i++) {
            final String chosen = codes[i];
            final boolean isSelected = chosen.equals(selected);

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(activity, 46));
            row.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));

            if (isSelected) {
                GradientDrawable selBg = new GradientDrawable();
                selBg.setColor(p.accentSoft);
                selBg.setCornerRadius(dp(activity, 12));
                selBg.setStroke(Math.max(1, dp(activity, 0.85f)),
                        Color.argb(54, Color.red(p.accentBlue), Color.green(p.accentBlue), Color.blue(p.accentBlue)));
                row.setBackground(selBg);
                row.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 12)));
                selectedRow = row;
            } else {
                row.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 12)));
            }

            TextView labelTv = new TextView(activity);
            labelTv.setText(Translator.getLanguagePickerLabel(chosen));
            labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            labelTv.setTextColor(isSelected ? p.accentBlue : p.textPrimary);
            if (isSelected) {
                labelTv.setTypeface(mediumTf);
            }
            labelTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            labelTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            labelTv.setSingleLine(true);
            labelTv.setEllipsize(TextUtils.TruncateAt.END);

            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

            if (isSelected) {
                ImageView checkBadge = new ImageView(activity);
                checkBadge.setBackground(UiDesign.createPrimaryButtonDrawable(p, dp(activity, 11)));
                int pad = dp(activity, 4);
                checkBadge.setPadding(pad, pad, pad, pad);
                checkBadge.setImageDrawable(UiDesign.UiIcons.checkIcon(Color.WHITE));
                LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(dp(activity, 22), dp(activity, 22));
                if (rtl) {
                    checkLp.rightMargin = dp(activity, 10);
                    row.addView(checkBadge, checkLp);
                    row.addView(labelTv, labelLp);
                } else {
                    labelLp.rightMargin = dp(activity, 10);
                    row.addView(labelTv, labelLp);
                    row.addView(checkBadge, checkLp);
                }
            } else {
                row.addView(labelTv, labelLp);
            }

            row.setOnClickListener(v -> {
                if (chosen.equals(selected)) {
                    creditsSheet.popPage();
                    return;
                }
                Translator.setSelectedLanguage(chosen);
                if (onLanguageChanged != null) {
                    onLanguageChanged.run();
                }
                if (onRebuildRoot != null) {
                    onRebuildRoot.run();
                }
                creditsSheet.popPage();
            });

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                rowLp.topMargin = dp(activity, 2);
            }
            card.addView(row, rowLp);
        }

        page.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (selectedRow != null) {
            final View targetRow = selectedRow;
            page.post(() -> {
                if (page.getParent() instanceof ScrollView) {
                    ScrollView sv = (ScrollView) page.getParent();
                    int h = sv.getHeight();
                    if (h > 0) {
                        sv.scrollTo(0, Math.max(0, targetRow.getTop() - h / 3));
                    }
                }
            });
        }
    }

    private static void bindUpdateStatusPill(
            TextView pillTv,
            GradientDrawable pillBg,
            UiDesign.Palette p,
            UpdateManager.State state,
            UpdateManager.ReleaseInfo info) {
        int readyGreen = Color.rgb(48, 209, 88);
        int readyBg = Color.argb(p.light ? 28 : 40, 48, 209, 88);
        if (state == UpdateManager.State.READY_TO_INSTALL && info != null) {
            pillTv.setText(Translator.get(Keys.UpdateInstallAction) + " " + info.tag);
            pillTv.setTextColor(readyGreen);
            pillBg.setColor(readyBg);
        } else if (state == UpdateManager.State.INSTALLED_NEEDS_RESTART) {
            pillTv.setText(Translator.get(Keys.UpdateRestartAction));
            pillTv.setTextColor(readyGreen);
            pillBg.setColor(readyBg);
        } else if (state == UpdateManager.State.CHECKING) {
            pillTv.setText(Translator.get(Keys.UpdateChecking));
            pillTv.setTextColor(p.accentBlue);
            pillBg.setColor(p.accentSoft);
        } else if (state == UpdateManager.State.DOWNLOADING) {
            pillTv.setText(Translator.get(Keys.UpdateDownloading));
            pillTv.setTextColor(p.accentBlue);
            pillBg.setColor(p.accentSoft);
        } else if (BuildIdentity.isDevBuild()) {
            pillTv.setText(BuildIdentity.getDevBadgeLabel());
            pillTv.setTextColor(UiDesign.devBadgeTextColor(p));
            pillBg.setColor(UiDesign.devBadgeBgColor(p));
        } else {
            pillTv.setText(UpdateManager.getCurrentVersionTag());
            pillTv.setTextColor(p.accentBlue);
            pillBg.setColor(p.accentSoft);
        }
    }

    static Map<String, JSONObject> collectContributorMeta(JSONObject obj) {
        if (obj == null) return Collections.emptyMap();
        Map<String, JSONObject> out = new LinkedHashMap<>();
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key == null) continue;
            JSONObject meta = obj.optJSONObject(key);
            if (meta != null) {
                out.put(key.trim().toLowerCase(Locale.ROOT), meta);
            }
        }
        return out.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(out);
    }

    private static List<JSONObject> collectSpecialThanks(JSONArray arr) {
        List<JSONObject> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }

    private static void populateContributorsEntrySlot(
            FrameLayout slot,
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            List<ContributorsRepository.Contributor> ghContributors,
            Map<String, JSONObject> contributorMeta,
            List<JSONObject> specialThanks,
            boolean loading) {
        slot.removeAllViews();
        slot.addView(buildContributorsEntryCard(
                activity, sheet, p, mediumTf, boldTf, ghContributors, contributorMeta, specialThanks, loading));
    }

    private static View buildContributorsEntryCard(
            Activity activity,
            UiBottomSheet sheet,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            List<ContributorsRepository.Contributor> ghContributors,
            Map<String, JSONObject> contributorMeta,
            List<JSONObject> specialThanks,
            boolean loading) {

        final boolean rtl = Translator.isRtl();
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(activity, 16), dp(activity, 13), dp(activity, 16), dp(activity, 13));
        card.setMinimumHeight(dp(activity, 58));
        float cardR = dp(activity, p.cardRadiusDp);
        card.setBackground(UiDesign.createCardDrawable(p, cardR));
        card.setForeground(UiDesign.createPillRippleOverlay(p.ripple, cardR));
        card.setClipToOutline(true);

        // Overlapping monogram avatar stack (up to 4 avatars: GitHub contributors first, then Special Thanks)
        List<String> avNames = new ArrayList<>(4);
        List<String> avHandles = new ArrayList<>(4);
        List<Integer> avColors = new ArrayList<>(4);
        for (ContributorsRepository.Contributor c : ghContributors) {
            if (avNames.size() >= 4) break;
            avNames.add(c.login);
            avHandles.add("");
            avColors.add(resolveAvatarColor(null, c.login, p.accentBlue));
        }
        for (JSONObject item : specialThanks) {
            if (avNames.size() >= 4) break;
            String name = resolveLocalized(item, "nameKey", "name", "");
            String handle = item.optString("handle", "");
            avNames.add(name);
            avHandles.add(handle);
            avColors.add(resolveAvatarColor(item, name, p.accentBlue));
        }

        int shown = avNames.size();
        FrameLayout avatarStack = null;
        LinearLayout.LayoutParams stackLp = null;
        if (shown > 0) {
            int avSize = dp(activity, 26);
            int step = dp(activity, 18);
            int stackW = avSize + (shown - 1) * step;
            avatarStack = new FrameLayout(activity);
            int ringColor = (p.cardFillTop & 0x00FFFFFF) | 0xFF000000;
            int strokePx = Math.max(1, dp(activity, 1.5f));
            for (int i = 0; i < shown; i++) {
                int bg = avColors.get(i);
                TextView av = new TextView(activity);
                av.setText(extractInitial(avNames.get(i), avHandles.get(i)));
                av.setTextColor(Color.WHITE);
                av.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                av.setTypeface(boldTf);
                av.setGravity(Gravity.CENTER);
                GradientDrawable circle = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{bg, darken(bg, 0.82f)}
                );
                circle.setShape(GradientDrawable.OVAL);
                circle.setStroke(strokePx, ringColor);
                av.setBackground(circle);

                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(avSize, avSize);
                int visualIdx = rtl ? (shown - 1 - i) : i;
                flp.leftMargin = visualIdx * step;
                avatarStack.addView(av, flp);
            }
            stackLp = new LinearLayout.LayoutParams(stackW, avSize);
        }

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(activity);
        titleTv.setText(Translator.get(Keys.CreditsContributors));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTypeface(mediumTf);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        String subtitle = !specialThanks.isEmpty()
                ? (Translator.get(Keys.CreditsContributors) + " · " + Translator.get(Keys.CreditsSpecialThanks))
                : "GitHub";
        TextView subTv = new TextView(activity);
        subTv.setText(subtitle);
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subTv.setMaxLines(1);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(activity, 2);
        textCol.addView(subTv, subLp);

        int totalCount = ghContributors.size() + specialThanks.size();
        TextView countPill = new TextView(activity);
        countPill.setText((ghContributors.isEmpty() && loading) ? "..." : String.valueOf(totalCount));
        countPill.setTextColor(p.accentBlue);
        countPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        countPill.setTypeface(mediumTf);
        countPill.setSingleLine(true);
        countPill.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        GradientDrawable countBg = new GradientDrawable();
        countBg.setColor(p.accentSoft);
        countBg.setCornerRadius(dp(activity, 10));
        countPill.setBackground(countBg);

        ImageView chev = new ImageView(activity);
        chev.setImageDrawable(UiDesign.UiIcons.chevronRight(p.textMuted, rtl));
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));

        LinearLayout endGroup = new LinearLayout(activity);
        endGroup.setOrientation(LinearLayout.HORIZONTAL);
        endGroup.setGravity(Gravity.CENTER_VERTICAL);
        if (rtl) {
            chevLp.rightMargin = dp(activity, 6);
            endGroup.addView(chev, chevLp);
            endGroup.addView(countPill);
        } else {
            chevLp.leftMargin = dp(activity, 6);
            endGroup.addView(countPill);
            endGroup.addView(chev, chevLp);
        }

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (rtl) {
            endLp.rightMargin = dp(activity, 10);
            card.addView(endGroup, endLp);
            card.addView(textCol, textLp);
            if (avatarStack != null) {
                stackLp.leftMargin = dp(activity, 12);
                card.addView(avatarStack, stackLp);
            }
        } else {
            if (avatarStack != null) {
                stackLp.rightMargin = dp(activity, 12);
                card.addView(avatarStack, stackLp);
            }
            textLp.rightMargin = dp(activity, 10);
            card.addView(textCol, textLp);
            card.addView(endGroup, endLp);
        }

        card.setOnClickListener(v -> ContributorsSheet.pushInto(
                activity, sheet, p, mediumTf, boldTf, contributorMeta, specialThanks));
        UiDesign.attachPressScale(card);
        return card;
    }

    static LinearLayout createSectionHeaderRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String title,
            int badgeColor,
            int iconType) {
        final boolean rtl = Translator.isRtl();
        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        headerRow.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 10));

        ImageView badge = new ImageView(activity);
        badge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(p, badgeColor, dp(activity, 6), iconType, Color.WHITE));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(activity, 22), dp(activity, 22));

        TextView headerTv = new TextView(activity);
        headerTv.setText(title);
        headerTv.setTextColor(p.accentBlue);
        headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        headerTv.setTypeface(mediumTf);
        headerTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        if (rtl) {
            badgeLp.leftMargin = dp(activity, 10);
            headerRow.addView(headerTv);
            headerRow.addView(badge, badgeLp);
        } else {
            badgeLp.rightMargin = dp(activity, 10);
            headerRow.addView(badge, badgeLp);
            headerRow.addView(headerTv);
        }
        return headerRow;
    }

    private static LinearLayout buildSectionCard(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            JSONObject sec,
            Dialog dialog) {

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(activity, p.cardRadiusDp)));
        card.setClipToOutline(true);

        String title = resolveLocalized(sec, "titleKey", "title", "");
        int badgeColor = parseColorSafe(sec.optString("badgeColor", ""), p.accentBlue);
        int iconType = resolveIconType(sec.optString("icon", ""));
        card.addView(createSectionHeaderRow(activity, p, mediumTf, title, badgeColor, iconType));

        JSONArray items = sec.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                card.addView(createDivider(activity, p));
                card.addView(buildItemRow(activity, p, mediumTf, boldTf, item, dialog));
            }
        }
        return card;
    }

    static View buildItemRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            JSONObject item,
            Dialog dialog) {
        return buildItemRow(activity, p, mediumTf, boldTf, item, dialog, true);
    }

    static View buildItemRow(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            JSONObject item,
            Dialog dialog,
            boolean interactive) {

        String name = resolveLocalized(item, "nameKey", "name", "");
        String handle = interactive ? item.optString("handle", "") : "";
        String role = resolveItemRole(item);
        String url = interactive ? item.optString("url", "") : "";
        String iconName = item.optString("icon", "");
        int avatarBg = resolveAvatarColor(item, name, p.accentBlue);
        boolean clickable = interactive && !url.isEmpty();

        final boolean rtl = Translator.isRtl();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, rtl ? 14 : 16), dp(activity, 11), dp(activity, rtl ? 16 : 14), dp(activity, 11));
        if (clickable) {
            row.setBackground(UiDesign.createRowRipple(p.ripple));
        } else {
            row.setClickable(false);
            row.setFocusable(false);
        }

        // Left avatar / icon badge (Right in RTL)
        View avatarView;
        if (!iconName.isEmpty()) {
            ImageView iv = new ImageView(activity);
            iv.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                    p, avatarBg, dp(activity, 10), resolveIconType(iconName), Color.WHITE));
            avatarView = iv;
        } else {
            TextView mono = new TextView(activity);
            mono.setText(extractInitial(name, handle));
            mono.setTextColor(p.usesSolidBadges ? Color.WHITE : avatarBg);
            mono.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            mono.setTypeface(boldTf);
            mono.setGravity(Gravity.CENTER);
            mono.setBackground(createMonogramOrbDrawable(p, avatarBg));
            avatarView = mono;
        }
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34));

        // Middle column: [Name + @handle] / role
        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        LinearLayout nameLine = new LinearLayout(activity);
        nameLine.setOrientation(LinearLayout.HORIZONTAL);
        nameLine.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);

        TextView nameTv = new TextView(activity);
        nameTv.setText(name);
        nameTv.setTextColor(p.textPrimary);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        nameTv.setTypeface(mediumTf);
        nameTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        nameTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        nameTv.setSingleLine(true);

        TextView handleTv = null;
        LinearLayout.LayoutParams hLp = null;
        if (!handle.isEmpty()) {
            handleTv = new TextView(activity);
            handleTv.setText(handle);
            handleTv.setTextColor(p.accentBlue);
            handleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            handleTv.setTypeface(mediumTf);
            handleTv.setSingleLine(true);
            handleTv.setPadding(dp(activity, 7), dp(activity, 2), dp(activity, 7), dp(activity, 2));
            GradientDrawable hBg = new GradientDrawable();
            hBg.setCornerRadius(dp(activity, 8));
            hBg.setColor(p.accentSoft);
            handleTv.setBackground(hBg);
            hLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (rtl) {
            if (handleTv != null) {
                hLp.rightMargin = dp(activity, 8);
                nameLine.addView(handleTv, hLp);
            }
            nameLine.addView(nameTv);
        } else {
            nameLine.addView(nameTv);
            if (handleTv != null) {
                hLp.leftMargin = dp(activity, 8);
                nameLine.addView(handleTv, hLp);
            }
        }
        textCol.addView(nameLine);

        if (!role.isEmpty()) {
            TextView roleTv = new TextView(activity);
            roleTv.setText(role);
            roleTv.setTextColor(p.textSecondary);
            roleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            roleTv.setLineSpacing(dp(activity, 2), 1.0f);
            roleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            roleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(activity, 2);
            textCol.addView(roleTv, rLp);
        }

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ImageView chev = null;
        if (clickable) {
            chev = new ImageView(activity);
            chev.setImageDrawable(UiDesign.UiIcons.chevronRight(p.textMuted, rtl));
            row.setOnClickListener(v -> openUrl(activity, url, dialog));
        }

        if (rtl) {
            if (chev != null) {
                LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18));
                chevLp.rightMargin = dp(activity, 8);
                row.addView(chev, chevLp);
            }
            row.addView(textCol, colLp);
            avLp.leftMargin = dp(activity, 12);
            row.addView(avatarView, avLp);
        } else {
            avLp.rightMargin = dp(activity, 12);
            row.addView(avatarView, avLp);
            if (chev != null) {
                colLp.rightMargin = dp(activity, 8);
            }
            row.addView(textCol, colLp);
            if (chev != null) {
                row.addView(chev, new LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18)));
            }
        }

        return row;
    }

    static void openUrl(Activity activity, String url, Dialog dialog) {
        try {
            if (dialog != null) dialog.dismiss();
            if (url.contains("t.me/")) {
                Browser.openUrl(activity, url);
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Throwable t) {
            try {
                Browser.openUrl(activity, url);
            } catch (Throwable ignored) {
                Logger.e(t);
            }
        }
    }

    static View createDivider(Context ctx, UiDesign.Palette p) {
        View div = new View(ctx);
        div.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.7f * ctx.getResources().getDisplayMetrics().density)));
        lp.setMarginStart(dp(ctx, 16));
        lp.setMarginEnd(dp(ctx, 16));
        div.setLayoutParams(lp);
        return div;
    }

    private static JSONObject loadCreditsData() {
        JSONObject obj = JsonAssetReader.readObject("assets/credits.json");
        if (obj != null) return obj;
        try {
            return new JSONObject(
                    "{\"name\":\"TeleVip Next\",\"taglineKey\":\"CreditsTagline\",\"supportBot\":\"@televipnext_bot\",\"sections\":[{\"titleKey\":\"CreditsLinks\",\"icon\":\"telegram\",\"badgeColor\":\"#28A8EA\",\"items\":[{\"nameKey\":\"DeveloperChannel\",\"handle\":\"@televipnext\",\"roleKey\":\"CreditsChannelRole\",\"icon\":\"telegram\",\"avatarBg\":\"#28A8EA\",\"url\":\"https://t.me/televipnext\"},{\"nameKey\":\"CreditsSourceCode\",\"handle\":\"GitHub\",\"roleKey\":\"CreditsSourceCodeRole\",\"icon\":\"code\",\"avatarBg\":\"#34C759\",\"url\":\"https://github.com/doandat943/TeleVip-Next-LSPosed\"}]}],\"contributorMeta\":{\"mustafa1dev\":{\"roleKey\":\"CreditsOriginalAuthorRole\"},\"doandat943\":{\"roleKey\":\"CreditsMaintainerRole\"},\"ronaldiputra09\":{\"lang\":\"id\"},\"riolove1\":{\"lang\":\"ja\"},\"imshiratama\":{\"roleKey\":\"CreditsContributorRole\"}},\"specialThanks\":[{\"name\":\"Crowdboy Web\",\"roleKey\":\"CreditsHelper\",\"avatarBg\":\"#0EA5E9\"},{\"name\":\"CarlosR7\",\"roleKey\":\"CreditsTester\",\"avatarBg\":\"#34C759\"},{\"name\":\"\u5c0f\u56e1\u56e1\",\"roleKey\":\"CreditsIdeas\",\"avatarBg\":\"#AF52DE\"}]}");
        } catch (Throwable ignored) {
            return new JSONObject();
        }
    }

    static String resolveItemRole(JSONObject item) {
        if (item == null) return "";
        String baseRole = resolveLocalized(item, "roleKey", "role", "");
        StringBuilder langSb = new StringBuilder();
        String singleLang = item.optString("lang", "");
        if (!TextUtils.isEmpty(singleLang)) {
            langSb.append(Translator.getLanguageDisplayName(singleLang));
        }
        JSONArray langs = item.optJSONArray("langs");
        if (langs != null) {
            for (int i = 0; i < langs.length(); i++) {
                String code = langs.optString(i, "");
                if (TextUtils.isEmpty(code)) continue;
                if (langSb.length() > 0) langSb.append(" \u00b7 ");
                langSb.append(Translator.getLanguageDisplayName(code));
            }
        }
        if (!TextUtils.isEmpty(baseRole) && langSb.length() > 0) {
            return baseRole + " \u00b7 " + langSb;
        }
        return !TextUtils.isEmpty(baseRole) ? baseRole : langSb.toString();
    }

    static int resolveAutoAvatarColor(String name, int fallback) {
        if (!TextUtils.isEmpty(name)) {
            return AUTO_AVATAR_COLORS[(name.hashCode() & 0x7FFFFFFF) % AUTO_AVATAR_COLORS.length];
        }
        return fallback;
    }

    private static int resolveAvatarColor(JSONObject item, String name, int fallback) {
        String hex = item != null ? item.optString("avatarBg", "") : "";
        if (!TextUtils.isEmpty(hex)) {
            return parseColorSafe(hex, fallback);
        }
        return resolveAutoAvatarColor(name, fallback);
    }

    private static String resolveLocalized(JSONObject obj, String keyField, String literalField, String fallback) {
        String key = obj.optString(keyField, "");
        if (!key.isEmpty()) {
            String translated = Translator.get(key);
            if (!TextUtils.isEmpty(translated) && !translated.equals(key)) {
                return translated;
            }
        }
        String lit = obj.optString(literalField, "");
        return !lit.isEmpty() ? lit : fallback;
    }

    private static String resolveClientVersion(Activity activity) {
        String pkg = !TextUtils.isEmpty(Utils.pkgName) ? Utils.pkgName : activity.getPackageName();
        if (TextUtils.isEmpty(pkg)) return "";
        try {
            PackageInfo pi = activity.getPackageManager().getPackageInfo(pkg, 0);
            if (pi == null || pi.versionName == null) return "";
            String vn = ClientManager.normalizeVersion(pi.versionName);
            if (vn.isEmpty()) return "";
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
            return code > 0 ? ("v" + vn + " (" + code + ")") : ("v" + vn);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static int resolveIconType(String iconName) {
        if ("telegram".equalsIgnoreCase(iconName)) return UiDesign.ICON_TELEGRAM;
        if ("code".equalsIgnoreCase(iconName)) return UiDesign.ICON_CODE;
        if ("ghost".equalsIgnoreCase(iconName)) return UiDesign.ICON_GHOST;
        if ("language".equalsIgnoreCase(iconName)) return UiDesign.ICON_LANGUAGE;
        return UiDesign.ICON_SPARKLES;
    }

    static int parseColorSafe(String hex, int fallback) {
        try {
            if (!TextUtils.isEmpty(hex)) return Color.parseColor(hex);
        } catch (Throwable ignored) {}
        return fallback;
    }

    static GradientDrawable createMonogramOrbDrawable(UiDesign.Palette p, int avatarColor) {
        final GradientDrawable orbBg;
        if (p != null && p.usesSolidBadges) {
            orbBg = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{avatarColor, darken(avatarColor, 0.80f)});
        } else {
            orbBg = new GradientDrawable();
            orbBg.setColor(Color.argb(30, Color.red(avatarColor), Color.green(avatarColor), Color.blue(avatarColor)));
        }
        orbBg.setShape(GradientDrawable.OVAL);
        return orbBg;
    }

    static int darken(int color, float factor) {
        return Color.rgb(
                Math.max(0, Math.round(Color.red(color) * factor)),
                Math.max(0, Math.round(Color.green(color) * factor)),
                Math.max(0, Math.round(Color.blue(color) * factor))
        );
    }

    static String extractInitial(String name, String handle) {
        String src = !TextUtils.isEmpty(name) ? name : handle;
        if (!TextUtils.isEmpty(src)) {
            for (int i = 0; i < src.length(); i++) {
                char ch = src.charAt(i);
                if (Character.isLetterOrDigit(ch)) {
                    return String.valueOf(ch).toUpperCase(Locale.ROOT);
                }
            }
        }
        return "T";
    }

    static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
