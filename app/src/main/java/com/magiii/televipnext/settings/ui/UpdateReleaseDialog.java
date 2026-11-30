package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.features.media.MediaFileSizeConfig;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.updater.ReleaseNotesParser;
import com.magiii.televipnext.virtuals.ActionBar.Theme;

import java.util.List;

/**
 * Liquid Glass "What's New" dialog presented before launching an update installation.
 * Formats GitHub Release Markdown into readable sections, bullets, and inline styling.
 */
public final class UpdateReleaseDialog {

    private UpdateReleaseDialog() {}

    public static Dialog show(
            Activity activity,
            String tag,
            String rawChangelog,
            long apkSizeBytes,
            Runnable onInstall,
            Runnable onDismissWithoutInstall) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        try {
            boolean light = Theme.isLight();
            boolean rtl = Translator.isRtl();
            GlassDesign.Palette p = GlassDesign.Palette.of(light);
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);

            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            GradientDrawable boxBg = new GradientDrawable();
            boxBg.setCornerRadius(dp(activity, 16));
            boxBg.setColor(light ? Color.argb(22, 20, 40, 80) : Color.argb(56, 0, 0, 0));
            boxBg.setStroke(Math.max(1, dp(activity, 0.75f)), p.divider);
            box.setBackground(boxBg);
            box.setClipToOutline(true);

            box.addView(buildHeaderRow(activity, p, mediumTf, rtl, apkSizeBytes));

            View divider = new View(activity);
            divider.setBackgroundColor(p.divider);
            box.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(1, dp(activity, 0.7f))));

            ScrollView scroll = new ScrollView(activity);
            scroll.setVerticalScrollBarEnabled(true);
            scroll.setScrollbarFadingEnabled(true);
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

            LinearLayout bodyCol = new LinearLayout(activity);
            bodyCol.setOrientation(LinearLayout.VERTICAL);
            bodyCol.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
            populateReleaseNotes(activity, bodyCol, p, mediumTf, rtl, rawChangelog);

            scroll.addView(bodyCol, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            box.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            final boolean[] installTriggered = {false};
            String title = !TextUtils.isEmpty(tag) ? ("TeleVip Next " + tag) : "TeleVip Next";

            Dialog dialog = new GlassDialog.Builder(activity)
                    .setShowBrandEmblem(true)
                    .setTitle(title)
                    .setScrollableView(box)
                    .setPositiveButton(Translator.get(Keys.UpdateInstallAction), () -> {
                        installTriggered[0] = true;
                        if (onInstall != null) {
                            onInstall.run();
                        }
                    })
                    .setNegativeButton(Translator.get(Keys.Cancel), null)
                    .show();

            if (dialog != null) {
                dialog.setOnDismissListener(d -> {
                    if (!installTriggered[0] && onDismissWithoutInstall != null) {
                        onDismissWithoutInstall.run();
                    }
                });
            }
            return dialog;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static LinearLayout buildHeaderRow(
            Context ctx,
            GlassDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            long apkSizeBytes) {
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));

        TextView whatsNewTv = new TextView(ctx);
        whatsNewTv.setText(Translator.get(Keys.UpdateWhatsNew));
        whatsNewTv.setTextColor(p.accentBlue);
        whatsNewTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        whatsNewTv.setTypeface(mediumTf);
        whatsNewTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        whatsNewTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            titleLp.leftMargin = dp(ctx, 8);
        } else {
            titleLp.rightMargin = dp(ctx, 8);
        }
        header.addView(whatsNewTv, titleLp);

        String sizeLabel = MediaFileSizeConfig.formatFileSize(apkSizeBytes);
        if (!TextUtils.isEmpty(sizeLabel)) {
            TextView sizePill = new TextView(ctx);
            sizePill.setText(sizeLabel);
            sizePill.setTextColor(p.textSecondary);
            sizePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            sizePill.setTypeface(mediumTf);
            sizePill.setSingleLine(true);
            sizePill.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setColor(p.nativeMutedPillBg);
            pillBg.setCornerRadius(dp(ctx, 8));
            sizePill.setBackground(pillBg);
            header.addView(sizePill);
        }
        return header;
    }

    private static void populateReleaseNotes(
            Context ctx,
            LinearLayout container,
            GlassDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            String rawChangelog) {
        ReleaseNotesParser.ParsedNotes parsed = ReleaseNotesParser.parse(rawChangelog);
        if (parsed.isEmpty()) {
            TextView emptyTv = new TextView(ctx);
            emptyTv.setText(Translator.get(Keys.UpdateNoChangelog));
            emptyTv.setTextColor(p.textSecondary);
            emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            emptyTv.setLineSpacing(dp(ctx, 3), 1.0f);
            emptyTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            emptyTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            container.addView(emptyTv);
            return;
        }

        List<ReleaseNotesParser.Section> sections = parsed.sections;
        for (int sIdx = 0; sIdx < sections.size(); sIdx++) {
            ReleaseNotesParser.Section section = sections.get(sIdx);
            boolean hasSectionTitle = !section.title.isEmpty();
            if (hasSectionTitle) {
                TextView secTv = new TextView(ctx);
                secTv.setText(section.title);
                secTv.setTextColor(p.accentBlue);
                secTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                secTv.setTypeface(mediumTf);
                secTv.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
                LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (sIdx > 0) {
                    secLp.topMargin = dp(ctx, 10);
                }
                secLp.bottomMargin = dp(ctx, 4);
                container.addView(secTv, secLp);
            }

            List<ReleaseNotesParser.Entry> entries = section.entries;
            for (int eIdx = 0; eIdx < entries.size(); eIdx++) {
                ReleaseNotesParser.Entry entry = entries.get(eIdx);
                View itemView = entry.bullet
                        ? buildBulletRow(ctx, p, entry)
                        : createEntryTextView(ctx, p, entry, p.textSecondary);
                LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (eIdx > 0 || (!hasSectionTitle && sIdx > 0)) {
                    itemLp.topMargin = dp(ctx, 4);
                }
                container.addView(itemView, itemLp);
            }
        }
    }

    private static View buildBulletRow(
            Context ctx,
            GlassDesign.Palette p,
            ReleaseNotesParser.Entry entry) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.TOP);

        TextView dotTv = new TextView(ctx);
        dotTv.setText("\u2022");
        dotTv.setTextColor(p.accentBlue);
        dotTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        dotTv.setTypeface(Typeface.DEFAULT_BOLD);
        dotTv.setLineSpacing(dp(ctx, 2.5f), 1.0f);
        row.addView(dotTv, new LinearLayout.LayoutParams(dp(ctx, 14), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView textTv = createEntryTextView(ctx, p, entry, p.textPrimary);
        row.addView(textTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private static TextView createEntryTextView(
            Context ctx,
            GlassDesign.Palette p,
            ReleaseNotesParser.Entry entry,
            int textColor) {
        TextView tv = new TextView(ctx);
        tv.setText(buildStyledText(entry, p));
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setLineSpacing(dp(ctx, 2.5f), 1.0f);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        return tv;
    }

    private static CharSequence buildStyledText(ReleaseNotesParser.Entry entry, GlassDesign.Palette p) {
        SpannableStringBuilder ssb = new SpannableStringBuilder();
        for (ReleaseNotesParser.Segment seg : entry.segments) {
            int start = ssb.length();
            ssb.append(seg.text);
            int end = ssb.length();
            if (seg.bold) {
                ssb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new ForegroundColorSpan(p.textPrimary), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (seg.code) {
                ssb.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new ForegroundColorSpan(p.accentBlue), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ssb;
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
