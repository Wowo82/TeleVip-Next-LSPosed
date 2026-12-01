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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Liquid Glass sub-sheet displaying all supported official and third-party Telegram
 * clients alongside their verified max versions and live installed detection.
 */
final class SupportedClientsSheet {

    static final int FILTER_ALL = 0;
    static final int FILTER_OFFICIAL = 1;
    static final int FILTER_THIRD_PARTY = 2;
    static final int FILTER_INSTALLED = 3;

    static final class ClientRowSpec {
        final ClientManager.Client client;
        final String installedVersion;
        final boolean active;

        ClientRowSpec(ClientManager.Client client, String installedVersion, boolean active) {
            this.client = client;
            this.installedVersion = installedVersion != null ? installedVersion : "";
            this.active = active;
        }

        boolean isInstalled() {
            return !installedVersion.isEmpty() || active;
        }
    }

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
            List<ClientRowSpec> officialRows = collectClientRows(activity, currentPkg, true);
            List<ClientRowSpec> thirdPartyRows = collectClientRows(activity, currentPkg, false);

            final LinearLayout bodyContainer = new LinearLayout(activity);
            bodyContainer.setOrientation(LinearLayout.VERTICAL);
            scaffold.content.addView(bodyContainer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            final int[] activeFilter = {FILTER_ALL};
            renderBody(activity, p, mediumTf, boldTf, bodyContainer,
                    officialRows, thirdPartyRows, activeFilter, mainHandler, toastView, hideToastHolder);

            scaffold.present(activity, p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    static List<ClientRowSpec> collectClientRows(Context ctx, String currentPkg, boolean official) {
        List<ClientManager.Client> clients = ClientManager.getSupportedClients(official);
        List<ClientRowSpec> rows = new ArrayList<>(clients.size());
        for (ClientManager.Client client : clients) {
            String pkg = client.getPackageName();
            boolean active = pkg.equals(currentPkg);
            String installedVer = CreditsSheet.resolveInstalledVersion(ctx, pkg, false);
            rows.add(new ClientRowSpec(client, installedVer, active));
        }
        return Collections.unmodifiableList(rows);
    }

    static List<ClientRowSpec> filterInstalled(List<ClientRowSpec> rows) {
        if (rows == null || rows.isEmpty()) return Collections.emptyList();
        List<ClientRowSpec> out = new ArrayList<>();
        for (ClientRowSpec row : rows) {
            if (row != null && row.isInstalled()) {
                out.add(row);
            }
        }
        return Collections.unmodifiableList(out);
    }

    static int countInstalled(List<ClientRowSpec> officialRows, List<ClientRowSpec> thirdPartyRows) {
        return filterInstalled(officialRows).size() + filterInstalled(thirdPartyRows).size();
    }

    private static void renderBody(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            LinearLayout bodyContainer,
            List<ClientRowSpec> officialRows,
            List<ClientRowSpec> thirdPartyRows,
            int[] activeFilter,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        bodyContainer.removeAllViews();
        final boolean rtl = Translator.isRtl();
        int installedCount = countInstalled(officialRows, thirdPartyRows);
        if (activeFilter[0] == FILTER_INSTALLED && installedCount == 0) {
            activeFilter[0] = FILTER_ALL;
        }

        // Filter chips
        bodyContainer.addView(buildFilterBar(
                activity, p, mediumTf, rtl, officialRows.size(), thirdPartyRows.size(), installedCount,
                activeFilter[0], filter -> {
                    activeFilter[0] = filter;
                    renderBody(activity, p, mediumTf, boldTf, bodyContainer,
                            officialRows, thirdPartyRows, activeFilter, mainHandler, toastView, hideToastHolder);
                }));

        // Official & Third-Party sections
        int mode = activeFilter[0];
        List<ClientRowSpec> visOfficial = mode == FILTER_THIRD_PARTY ? Collections.emptyList()
                : (mode == FILTER_INSTALLED ? filterInstalled(officialRows) : officialRows);
        List<ClientRowSpec> visThirdParty = mode == FILTER_OFFICIAL ? Collections.emptyList()
                : (mode == FILTER_INSTALLED ? filterInstalled(thirdPartyRows) : thirdPartyRows);

        boolean addedCard = false;
        if (!visOfficial.isEmpty()) {
            View card = buildCategoryCard(
                    activity, p, mediumTf, boldTf, rtl,
                    Translator.get(Keys.SupportedClientsOfficial),
                    Color.rgb(42, 133, 255),
                    visOfficial, mainHandler, toastView, hideToastHolder);
            bodyContainer.addView(card, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            addedCard = true;
        }

        if (!visThirdParty.isEmpty()) {
            View card = buildCategoryCard(
                    activity, p, mediumTf, boldTf, rtl,
                    Translator.get(Keys.SupportedClientsThirdParty),
                    Color.rgb(175, 82, 222),
                    visThirdParty, mainHandler, toastView, hideToastHolder);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (addedCard) lp.topMargin = CreditsSheet.dp(activity, 12);
            bodyContainer.addView(card, lp);
            addedCard = true;
        }

        if (!addedCard) {
            TextView emptyTv = new TextView(activity);
            emptyTv.setText(Translator.get(Keys.SupportedClientsEmptyInstalled));
            emptyTv.setTextColor(p.textSecondary);
            emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            emptyTv.setGravity(Gravity.CENTER);
            emptyTv.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 24),
                    CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 24));
            bodyContainer.addView(emptyTv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private interface FilterSelectListener {
        void onSelect(int filter);
    }

    private static View buildFilterBar(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            int officialCount,
            int thirdPartyCount,
            int installedCount,
            int selectedFilter,
            FilterSelectListener onSelect) {
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

        List<Integer> filterIds = new ArrayList<>();
        List<String> filterLabels = new ArrayList<>();
        filterIds.add(FILTER_ALL);
        filterLabels.add(String.format(Translator.get(Keys.SupportedClientsFilterAll), officialCount + thirdPartyCount));
        filterIds.add(FILTER_OFFICIAL);
        filterLabels.add(String.format(Translator.get(Keys.SupportedClientsFilterOfficial), officialCount));
        filterIds.add(FILTER_THIRD_PARTY);
        filterLabels.add(String.format(Translator.get(Keys.SupportedClientsFilterThirdParty), thirdPartyCount));
        if (installedCount > 0) {
            filterIds.add(FILTER_INSTALLED);
            filterLabels.add(String.format(Translator.get(Keys.SupportedClientsFilterInstalled), installedCount));
        }

        for (int i = 0; i < filterIds.size(); i++) {
            final int id = filterIds.get(i);
            boolean selected = id == selectedFilter;
            TextView chip = createPill(
                    activity, mediumTf, filterLabels.get(i), 12.5f,
                    selected ? p.accentBlue : p.textSecondary,
                    selected ? p.accentSoft : p.divider,
                    0, 12, 6, 14);
            chip.setOnClickListener(v -> {
                if (id != selectedFilter) {
                    onSelect.onSelect(id);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(CreditsSheet.dp(activity, 8));
            row.addView(chip, lp);
        }

        scroll.addView(row);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = CreditsSheet.dp(activity, 12);
        scroll.setLayoutParams(sLp);
        return scroll;
    }

    private static View buildCategoryCard(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            boolean rtl,
            String title,
            int badgeColor,
            List<ClientRowSpec> rows,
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
                activity, mediumTf, String.valueOf(rows.size()), 12f,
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

        for (ClientRowSpec spec : rows) {
            card.addView(CreditsSheet.createDivider(activity, p));
            card.addView(buildClientRow(activity, p, mediumTf, boldTf, rtl, spec, mainHandler, toastView, hideToastHolder));
        }
        return card;
    }

    private static View buildClientRow(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            Typeface boldTf,
            boolean rtl,
            ClientRowSpec spec,
            Handler mainHandler,
            TextView toastView,
            Runnable[] hideToastHolder) {
        ClientManager.Client client = spec.client;
        String pkg = client.getPackageName();
        String name = client.getDisplayName();
        String variant = client.getVariantTag();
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
        ImageView checkBadge = spec.isInstalled()
                ? createCheckCircleBadge(activity, spec.active ? p.accentBlue : Color.rgb(52, 199, 89))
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
