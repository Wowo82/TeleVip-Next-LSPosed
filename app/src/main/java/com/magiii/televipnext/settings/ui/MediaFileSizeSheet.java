package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.features.media.MediaFileSizeConfig;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

/**
 * Bottom sheet for toggling media file size display overall
 * and choosing which media categories show sizes (corner badge vs inline duration).
 */
final class MediaFileSizeSheet {

    private interface BoolGetter { boolean get(); }
    private interface BoolSetter { void set(boolean v); }

    private static final class TypeEntry {
        final String key;
        final BoolGetter getter;
        final BoolSetter setter;

        TypeEntry(String key, BoolGetter getter, BoolSetter setter) {
            this.key = key;
            this.getter = getter;
            this.setter = setter;
        }
    }

    private static final TypeEntry[] TYPE_ENTRIES = {
            new TypeEntry(Keys.MediaFileSizePhoto, MediaFileSizeConfig::getPhotoEnabled, MediaFileSizeConfig::setPhotoEnabled),
            new TypeEntry(Keys.MediaFileSizeVideo, MediaFileSizeConfig::getVideoEnabled, MediaFileSizeConfig::setVideoEnabled),
            new TypeEntry(Keys.MediaFileSizeRoundVideo, MediaFileSizeConfig::getRoundVideoEnabled, MediaFileSizeConfig::setRoundVideoEnabled),
            new TypeEntry(Keys.MediaFileSizeGif, MediaFileSizeConfig::getGifEnabled, MediaFileSizeConfig::setGifEnabled),
            new TypeEntry(Keys.MediaFileSizeDocument, MediaFileSizeConfig::getDocumentEnabled, MediaFileSizeConfig::setDocumentEnabled),
            new TypeEntry(Keys.MediaFileSizeMusic, MediaFileSizeConfig::getMusicEnabled, MediaFileSizeConfig::setMusicEnabled),
            new TypeEntry(Keys.MediaFileSizeVoice, MediaFileSizeConfig::getVoiceEnabled, MediaFileSizeConfig::setVoiceEnabled),
            new TypeEntry(Keys.MediaFileSizeSticker, MediaFileSizeConfig::getStickerEnabled, MediaFileSizeConfig::setStickerEnabled),
    };

    private MediaFileSizeSheet() {}

    static void show(Context ctx, UiDesign.Palette p, Runnable onChanged) {
        Activity activity = ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing()) return;
        try {
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();
            UiBottomSheet sheet = UiBottomSheet.create(
                    activity, p, mediumTf, Translator.get(Keys.ShowMediaFileSize), 0.88f, 640);
            LinearLayout content = sheet.content;

            // 1. Live Preview Card
            LinearLayout previewCard = new LinearLayout(activity);
            previewCard.setOrientation(LinearLayout.VERTICAL);
            previewCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            previewCard.setClipToOutline(true);
            previewCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.MediaFileSizePreview),
                    Color.rgb(255, 77, 126), UiDesign.ICON_MEDIA));

            LinearLayout previewBox = new LinearLayout(activity);
            previewBox.setOrientation(LinearLayout.VERTICAL);
            previewBox.setPadding(CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12),
                    CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 12));
            GradientDrawable previewBg = new GradientDrawable();
            previewBg.setCornerRadius(CreditsSheet.dp(activity, 14));
            previewBg.setColor(p.light ? Color.argb(26, 20, 40, 80) : Color.argb(60, 0, 0, 0));
            previewBox.setBackground(previewBg);

            LinearLayout badgeRow = new LinearLayout(activity);
            badgeRow.setOrientation(LinearLayout.HORIZONTAL);
            badgeRow.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            badgeRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView photoPill = createSamplePill(activity, mediumTf);
            TextView videoPill = createSamplePill(activity, mediumTf);
            TextView gifPill = createSamplePill(activity, mediumTf);
            TextView docPill = createSamplePill(activity, mediumTf);
            TextView stickerPill = createSamplePill(activity, mediumTf);
            HorizontalScrollView badgeScroll = new HorizontalScrollView(activity);
            badgeScroll.setHorizontalScrollBarEnabled(false);
            badgeRow.addView(photoPill);
            badgeRow.addView(videoPill, pillMarginLp(activity));
            badgeRow.addView(gifPill, pillMarginLp(activity));
            badgeRow.addView(docPill, pillMarginLp(activity));
            badgeRow.addView(stickerPill, pillMarginLp(activity));
            badgeScroll.addView(badgeRow);
            previewBox.addView(badgeScroll);

            TextView inlineVoiceTv = createInlinePreviewText(activity, p, rtl);
            TextView inlineMusicTv = createInlinePreviewText(activity, p, rtl);
            TextView inlineRoundTv = createInlinePreviewText(activity, p, rtl);
            LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lineLp.topMargin = CreditsSheet.dp(activity, 8);
            previewBox.addView(inlineVoiceTv, lineLp);
            previewBox.addView(inlineMusicTv, compactLineLp(activity));
            previewBox.addView(inlineRoundTv, compactLineLp(activity));

            LinearLayout.LayoutParams pBoxLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pBoxLp.setMargins(CreditsSheet.dp(activity, 14), 0, CreditsSheet.dp(activity, 14), CreditsSheet.dp(activity, 8));
            previewCard.addView(previewBox, pBoxLp);

            TextView hintTv = new TextView(activity);
            hintTv.setText(Translator.get(Keys.MediaFileSizeHint));
            hintTv.setTextColor(p.textSecondary);
            hintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            hintTv.setLineSpacing(CreditsSheet.dp(activity, 2f), 1.0f);
            hintTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            hintTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hintLp.setMargins(CreditsSheet.dp(activity, 16), 0, CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 12));
            previewCard.addView(hintTv, hintLp);
            content.addView(previewCard);

            // 2. Master Toggle Card
            LinearLayout toggleCard = new LinearLayout(activity);
            toggleCard.setOrientation(LinearLayout.VERTICAL);
            toggleCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            toggleCard.setClipToOutline(true);

            // 3. Per-Type Toggles Card
            LinearLayout typesCard = new LinearLayout(activity);
            typesCard.setOrientation(LinearLayout.VERTICAL);
            typesCard.setBackground(UiDesign.createCardDrawable(p, CreditsSheet.dp(activity, p.cardRadiusDp)));
            typesCard.setClipToOutline(true);
            typesCard.addView(CreditsSheet.createSectionHeaderRow(
                    activity, p, mediumTf, Translator.get(Keys.MediaFileSizeTypes),
                    Color.rgb(42, 133, 255), UiDesign.ICON_MEDIA));

            Runnable refreshAll = () -> {
                MediaFileSizeConfig.Config cfg = MediaFileSizeConfig.load();
                previewCard.setAlpha(cfg.enabled ? 1.0f : 0.55f);
                typesCard.setAlpha(cfg.enabled ? 1.0f : 0.55f);

                updateSamplePill(photoPill, p, cfg.isKindEnabled(MediaFileSizeConfig.KIND_PHOTO), "2.4 MB");
                updateSamplePill(videoPill, p, cfg.isKindEnabled(MediaFileSizeConfig.KIND_VIDEO), "18.6 MB");
                updateSamplePill(gifPill, p, cfg.isKindEnabled(MediaFileSizeConfig.KIND_GIF), "940.0 KB");
                updateSamplePill(docPill, p, cfg.isKindEnabled(MediaFileSizeConfig.KIND_DOCUMENT), "4.1 MB");
                updateSamplePill(stickerPill, p, cfg.isKindEnabled(MediaFileSizeConfig.KIND_STICKER), "48.2 KB");

                inlineVoiceTv.setText(formatInlinePreview(
                        Keys.MediaFileSizeVoice, "00:23", "142.3 KB",
                        cfg.isKindEnabled(MediaFileSizeConfig.KIND_VOICE)));
                inlineMusicTv.setText(formatInlinePreview(
                        Keys.MediaFileSizeMusic, "0:00 / 3:42", "8.4 MB",
                        cfg.isKindEnabled(MediaFileSizeConfig.KIND_MUSIC)));
                inlineRoundTv.setText(formatInlinePreview(
                        Keys.MediaFileSizeRoundVideo, "00:12", "1.2 MB",
                        cfg.isKindEnabled(MediaFileSizeConfig.KIND_ROUND_VIDEO)));

                if (onChanged != null) onChanged.run();
            };

            addToggleRow(activity, p, rtl, toggleCard, Keys.ShowMediaFileSize,
                    MediaFileSizeConfig::isEnabled, MediaFileSizeConfig::setEnabled, refreshAll, false);

            LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(toggleCard, toggleLp);

            for (TypeEntry entry : TYPE_ENTRIES) {
                addToggleRow(activity, p, rtl, typesCard, entry.key,
                        entry.getter, entry.setter, refreshAll, true);
            }

            LinearLayout.LayoutParams typesLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            typesLp.topMargin = CreditsSheet.dp(activity, 12);
            content.addView(typesCard, typesLp);

            refreshAll.run();
            sheet.present(p.light);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static String formatInlinePreview(
            String typeKey, String duration, String size, boolean enabled) {
        String value = enabled ? MediaFileSizeConfig.formatDurationWithSize(duration, size) : duration;
        return Translator.get(typeKey) + ": " + value;
    }

    private static TextView createSamplePill(Context ctx, Typeface mediumTf) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(mediumTf);
        tv.setSingleLine(true);
        tv.setPadding(CreditsSheet.dp(ctx, 7), CreditsSheet.dp(ctx, 3),
                CreditsSheet.dp(ctx, 7), CreditsSheet.dp(ctx, 3));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(CreditsSheet.dp(ctx, 10));
        tv.setBackground(bg);
        return tv;
    }

    private static void updateSamplePill(
            TextView tv, UiDesign.Palette p, boolean active, String sizeText) {
        tv.setText(sizeText);
        tv.setTextColor(active ? Color.WHITE : p.textMuted);
        GradientDrawable bg = (GradientDrawable) tv.getBackground();
        bg.setColor(active ? Color.argb(150, 0, 0, 0) : p.divider);
    }

    private static LinearLayout.LayoutParams pillMarginLp(Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(CreditsSheet.dp(ctx, 6));
        return lp;
    }

    private static TextView createInlinePreviewText(Context ctx, UiDesign.Palette p, boolean rtl) {
        TextView tv = new TextView(ctx);
        tv.setTextColor(p.textPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        return tv;
    }

    private static LinearLayout.LayoutParams compactLineLp(Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = CreditsSheet.dp(ctx, 3);
        return lp;
    }

    private static void addToggleRow(
            Activity activity,
            UiDesign.Palette p,
            boolean rtl,
            LinearLayout card,
            String titleKey,
            BoolGetter getter,
            BoolSetter setter,
            Runnable onUpdate,
            boolean withDivider) {
        if (withDivider) {
            card.addView(CreditsSheet.createDivider(activity, p));
        }
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11),
                CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 11));
        row.setMinimumHeight(CreditsSheet.dp(activity, 48));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        TextView titleTv = new TextView(activity);
        titleTv.setText(Translator.get(titleKey));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(activity, getter.get(), p);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                CreditsSheet.dp(activity, 48), CreditsSheet.dp(activity, 28));
        if (rtl) {
            swLp.rightMargin = CreditsSheet.dp(activity, 14);
            row.addView(sw, swLp);
            row.addView(titleTv, textLp);
        } else {
            textLp.rightMargin = CreditsSheet.dp(activity, 14);
            row.addView(titleTv, textLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next, true);
            setter.set(next);
            onUpdate.run();
        });
        card.addView(row);
    }
}
