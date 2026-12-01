package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Liquid Glass quick-picker bottom sheet shown before sending whenever "Say where a copy came from"
 * is enabled, allowing per-forward selection among Native Forward, Message Only, and With Source Info.
 */
public final class ForwardModePickerSheet {

    public static final int CHOICE_SOURCE = 1;
    public static final int CHOICE_NATIVE = 2;
    public static final int CHOICE_HIDE_SENDER = 3;

    public interface Callback {
        void onSelected(int choice);
    }

    private ForwardModePickerSheet() {}

    public static boolean show(
            int messageCount,
            boolean allowNativeForward,
            Callback callback,
            Runnable onDismiss,
            Runnable onCancel) {
        if (callback == null) return false;
        Activity activity = Utils.getCurrentActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return false;
        }
        try {
            boolean light = Theme.isLight();
            GlassDesign.Palette p = GlassDesign.Palette.of(light);
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            boolean rtl = Translator.isRtl();

            String title = Translator.get(Keys.CopyAttrPickerTitle);
            if (messageCount > 1) {
                title = title + " (" + messageCount + ")";
            }

            GlassBottomSheet sheet = GlassBottomSheet.create(
                    activity, p, mediumTf, title, 0.56f, 520);

            AtomicBoolean handled = new AtomicBoolean(false);
            AtomicBoolean dismissNotified = new AtomicBoolean(false);
            Runnable notifyDismissOnce = () -> {
                if (dismissNotified.compareAndSet(false, true) && onDismiss != null) {
                    onDismiss.run();
                }
            };
            if (onDismiss != null || onCancel != null) {
                sheet.dialog.setOnDismissListener(d -> {
                    notifyDismissOnce.run();
                    if (!handled.get() && onCancel != null) {
                        onCancel.run();
                    }
                });
            }

            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(GlassDesign.createGlassCardDrawable(p, CreditsSheet.dp(activity, 22)));
            card.setClipToOutline(true);

            boolean hasRows = false;

            if (allowNativeForward) {
                addChoiceRow(activity, p, mediumTf, rtl, card,
                        Translator.get(Keys.CopyAttrPickerNative),
                        Translator.get(Keys.CopyAttrPickerNativeDesc),
                        false,
                        Color.rgb(52, 199, 89),
                        makeChoiceAction(handled, notifyDismissOnce, sheet, callback, CHOICE_NATIVE));
                hasRows = true;
            }

            if (hasRows) {
                card.addView(CreditsSheet.createDivider(activity, p));
            }
            addChoiceRow(activity, p, mediumTf, rtl, card,
                    Translator.get(Keys.CopyAttrPickerMessageOnly),
                    Translator.get(Keys.CopyAttrPickerMessageOnlyDesc),
                    false,
                    Color.rgb(175, 82, 222),
                    makeChoiceAction(handled, notifyDismissOnce, sheet, callback, CHOICE_HIDE_SENDER));

            card.addView(CreditsSheet.createDivider(activity, p));
            addChoiceRow(activity, p, mediumTf, rtl, card,
                    Translator.get(Keys.CopyAttrPickerWithInfo),
                    Translator.get(Keys.CopyAttrPickerWithInfoDesc),
                    true,
                    Color.rgb(42, 133, 255),
                    makeChoiceAction(handled, notifyDismissOnce, sheet, callback, CHOICE_SOURCE));

            sheet.content.addView(card, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sheet.present(p.light);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static Runnable makeChoiceAction(
            AtomicBoolean handled,
            Runnable notifyDismissOnce,
            GlassBottomSheet sheet,
            Callback callback,
            int choice) {
        return () -> {
            if (handled.compareAndSet(false, true)) {
                // Clear pending picker batch synchronously before starting animated dismiss + dispatch.
                notifyDismissOnce.run();
                safeDismiss(sheet);
                callback.onSelected(choice);
            }
        };
    }

    private static void safeDismiss(GlassBottomSheet sheet) {
        try {
            if (sheet != null && sheet.dialog.isShowing()) {
                sheet.dismiss();
            }
        } catch (Throwable ignored) {}
    }

    private static void addChoiceRow(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            boolean rtl,
            LinearLayout card,
            String title,
            String subtitle,
            boolean isDefault,
            int dotColor,
            Runnable onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(CreditsSheet.dp(activity, 58));
        row.setPadding(CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 12),
                CreditsSheet.dp(activity, 16), CreditsSheet.dp(activity, 12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(GlassDesign.createRowRipple(p.ripple));

        View dot = new View(activity);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(dotColor);
        dot.setBackground(dotBg);
        int dotSize = CreditsSheet.dp(activity, 10);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dotSize, dotSize);
        if (rtl) {
            dotLp.leftMargin = CreditsSheet.dp(activity, 14);
        } else {
            dotLp.rightMargin = CreditsSheet.dp(activity, 14);
        }

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(activity);
        titleTv.setText(title);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTypeface(mediumTf);
        titleTv.setTextColor(isDefault ? p.accentBlue : p.textPrimary);
        titleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(titleTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subTv = new TextView(activity);
            subTv.setText(subtitle);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            subTv.setTextColor(p.textSecondary);
            subTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            subTv.setSingleLine(true);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = CreditsSheet.dp(activity, 2);
            textCol.addView(subTv, subLp);
        }

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            row.addView(textCol, colLp);
            row.addView(dot, dotLp);
        } else {
            row.addView(dot, dotLp);
            row.addView(textCol, colLp);
        }

        row.setOnClickListener(v -> onClick.run());
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
