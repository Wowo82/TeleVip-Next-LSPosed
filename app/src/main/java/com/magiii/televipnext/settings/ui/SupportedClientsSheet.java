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
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.util.List;

/**
 * Liquid Glass sub-sheet displaying all supported official and third-party Telegram
 * clients alongside their verified max versions and an active indicator on the current host.
 */
final class SupportedClientsSheet {

    private SupportedClientsSheet() {}

    static void show(Activity activity, GlassDesign.Palette p, Typeface mediumTf, Typeface boldTf) {
        if (activity == null) return;
        try {
            CreditsSheet.SheetScaffold scaffold = CreditsSheet.createSheetScaffold(
                    activity, p, mediumTf, Translator.get(Keys.SupportedClientsTitle), 0.86f, 700);

            Handler mainHandler = new Handler(Looper.getMainLooper());
            Runnable[] hideToastHolder = new Runnable[1];
            scaffold.dialog.setOnDismissListener(d -> {
                if (hideToastHolder[0] != null) {
                    mainHandler.removeCallbacks(hideToastHolder[0]);
                    hideToastHolder[0] = null;
                }
            });

            TextView toastView = CreditsSheet.attachToastOverlay(activity, scaffold.scrim);

            String currentPkg = !TextUtils.isEmpty(Utils.pkgName) ? Utils.pkgName : activity.getPackageName();
            List<ClientManager.Client> officialClients = ClientManager.getSupportedClients(true);
            List<ClientManager.Client> thirdPartyClients = ClientManager.getSupportedClients(false);
            boolean rtl = Translator.isRtl();

            View officialCard = buildCategoryCard(
                    activity, p, mediumTf, boldTf, rtl,
                    Translator.get(Keys.SupportedClientsOfficial),
                    Color.rgb(42, 133, 255),
                    officialClients, currentPkg, mainHandler, toastView, hideToastHolder);
            scaffold.content.addView(officialCard, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            View thirdPartyCard = buildCategoryCard(
                    activity, p, mediumTf, boldTf, rtl,
                    Translator.get(Keys.SupportedClientsThirdParty),
                    Color.rgb(175, 82, 222),
                    thirdPartyClients, currentPkg, mainHandler, toastView, hideToastHolder);
            LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tpLp.topMargin = CreditsSheet.dp(activity, 12);
            scaffold.content.addView(thirdPartyCard, tpLp);

            scaffold.present(activity, p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static View buildCategoryCard(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            boolean rtl,
            String title,
            int badgeColor,
            List<ClientManager.Client> clients,
            String currentPkg,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(GlassDesign.createGlassCardDrawable(p, CreditsSheet.dp(activity, 22)));
        card.setClipToOutline(true);

        LinearLayout headerRow = CreditsSheet.createSectionHeaderRow(
                activity, p, mediumTf, title, badgeColor, GlassDesign.ICON_DEVICES);
        TextView countPill = createPill(
                activity, mediumTf, String.valueOf(clients.size()), 12f,
                p.accentBlue, p.accentSoft, 0, 9, 3, 10);
        View spacer = new View(activity);
        if (rtl) {
            headerRow.addView(countPill, 0, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            headerRow.addView(spacer, 1, new LinearLayout.LayoutParams(0, 1, 1f));
        } else {
            headerRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
            headerRow.addView(countPill, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        card.addView(headerRow);

        for (ClientManager.Client client : clients) {
            card.addView(CreditsSheet.createDivider(activity, p));
            card.addView(buildClientRow(activity, p, mediumTf, boldTf, rtl, client, currentPkg, mainHandler, toastView, hideToastHolder));
        }
        return card;
    }

    private static View buildClientRow(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            boolean rtl,
            ClientManager.Client client,
            String currentPkg,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        String pkg = client.getPackageName();
        String name = client.getDisplayName();
        String variant = client.getVariantTag();
        boolean active = client.hasPackage(currentPkg);
        int avatarBg = CreditsSheet.resolveAutoAvatarColor(pkg, p.accentBlue);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(CreditsSheet.dp(activity, rtl ? 14 : 16), CreditsSheet.dp(activity, 11),
                CreditsSheet.dp(activity, rtl ? 16 : 14), CreditsSheet.dp(activity, 11));
        row.setBackground(GlassDesign.createRowRipple(p.ripple));

        TextView orb = new TextView(activity);
        orb.setText(CreditsSheet.extractInitial(name, pkg));
        orb.setTextColor(Color.WHITE);
        orb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        orb.setTypeface(boldTf);
        orb.setGravity(Gravity.CENTER);
        GradientDrawable orbBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{avatarBg, CreditsSheet.darken(avatarBg, 0.82f)});
        orbBg.setShape(GradientDrawable.OVAL);
        orb.setBackground(orbBg);
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(
                CreditsSheet.dp(activity, 34), CreditsSheet.dp(activity, 34));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        LinearLayout titleLine = new LinearLayout(activity);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);

        TextView nameTv = new TextView(activity);
        nameTv.setText(name);
        nameTv.setTextColor(p.textPrimary);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        nameTv.setTypeface(mediumTf);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);

        TextView varPill = !variant.isEmpty()
                ? createPill(activity, mediumTf, variant, 10.5f, p.textSecondary, p.nativeMutedPillBg, 0, 7, 1.5f, 7)
                : null;
        ImageView checkBadge = active
                ? createCheckCircleBadge(activity, p.accentBlue)
                : null;

        if (rtl) {
            if (checkBadge != null) {
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 16));
                cLp.rightMargin = CreditsSheet.dp(activity, 6);
                titleLine.addView(checkBadge, cLp);
            }
            if (varPill != null) {
                LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                vLp.rightMargin = CreditsSheet.dp(activity, 6);
                titleLine.addView(varPill, vLp);
            }
            titleLine.addView(nameTv);
        } else {
            titleLine.addView(nameTv);
            if (varPill != null) {
                LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                vLp.leftMargin = CreditsSheet.dp(activity, 6);
                titleLine.addView(varPill, vLp);
            }
            if (checkBadge != null) {
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 16));
                cLp.leftMargin = CreditsSheet.dp(activity, 6);
                titleLine.addView(checkBadge, cLp);
            }
        }
        textCol.addView(titleLine);

        TextView pkgTv = new TextView(activity);
        pkgTv.setText(pkg);
        pkgTv.setTextColor(p.textSecondary);
        pkgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        pkgTv.setSingleLine(true);
        pkgTv.setEllipsize(TextUtils.TruncateAt.END);
        pkgTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        pkgTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams pkgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pkgLp.topMargin = CreditsSheet.dp(activity, 2);
        textCol.addView(pkgTv, pkgLp);

        String maxVer = client.getMaxTestedVersion();
        boolean hasMax = !maxVer.isEmpty();
        String verLabel = hasMax
                ? String.format(Translator.get(Keys.SupportedClientsUpTo), maxVer)
                : Translator.get(Keys.SupportedClientsAuto);
        TextView verPill = createPill(
                activity, mediumTf, verLabel, 11.5f,
                hasMax ? p.accentBlue : p.textSecondary,
                hasMax ? p.accentSoft : p.nativeMutedPillBg,
                0, 9, 3.5f, 9);

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (rtl) {
            verLp.rightMargin = CreditsSheet.dp(activity, 8);
            orbLp.leftMargin = CreditsSheet.dp(activity, 12);
            row.addView(verPill, verLp);
            row.addView(textCol, textLp);
            row.addView(orb, orbLp);
        } else {
            orbLp.rightMargin = CreditsSheet.dp(activity, 12);
            textLp.rightMargin = CreditsSheet.dp(activity, 8);
            row.addView(orb, orbLp);
            row.addView(textCol, textLp);
            row.addView(verPill, verLp);
        }

        row.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Client Package", pkg));
            }
            CreditsSheet.showToast(toastView, mainHandler, hideToastHolder,
                    String.format(Translator.get(Keys.CopiedItem), pkg));
        });
        return row;
    }

    private static ImageView createCheckCircleBadge(Activity activity, int circleColor) {
        ImageView iv = new ImageView(activity);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(circleColor);
        iv.setBackground(bg);
        int pad = CreditsSheet.dp(activity, 3);
        iv.setPadding(pad, pad, pad, pad);
        iv.setImageDrawable(GlassDesign.GlassIcons.checkIcon(Color.WHITE));
        return iv;
    }

    private static TextView createPill(
            Activity activity,
            Typeface tf,
            String text,
            float textSp,
            int textColor,
            int bgColor,
            int borderColor,
            float padHDp,
            float padVDp,
            float radiusDp) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(tf);
        tv.setSingleLine(true);
        tv.setPadding(CreditsSheet.dp(activity, padHDp), CreditsSheet.dp(activity, padVDp),
                CreditsSheet.dp(activity, padHDp), CreditsSheet.dp(activity, padVDp));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(CreditsSheet.dp(activity, radiusDp));
        if (borderColor != 0) {
            bg.setStroke(Math.max(1, CreditsSheet.dp(activity, 0.75f)), borderColor);
        }
        tv.setBackground(bg);
        return tv;
    }
}
