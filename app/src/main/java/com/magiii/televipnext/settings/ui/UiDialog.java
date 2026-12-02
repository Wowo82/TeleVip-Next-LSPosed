package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;

/**
 * Self-contained modal dialog that renders without relying on Telegram's ActionBar.AlertDialog
 * while syncing its palette with {@link Theme}.
 */
public final class UiDialog {

    private UiDialog() {}

    public static EditText createEditText(Context ctx, String hint, int inputType) {
        UiDesign.Palette p = UiDesign.Palette.of(Theme.isLight());
        boolean rtl = Translator.isRtl();

        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setTextColor(p.textPrimary);
        et.setHintTextColor(p.textSecondary);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        et.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        et.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        et.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        et.setBackground(UiDesign.createPillDrawable(p, dp(ctx, p.usesFloatingChrome ? 14f : 10f)));
        return et;
    }

    public static final class Builder {
        private final Context context;
        private boolean showBrandEmblem = false;
        private CharSequence title;
        private CharSequence message;
        private View customView;
        private boolean customViewScrollable = false;
        private CharSequence positiveText;
        private Runnable positiveAction;
        private CharSequence negativeText;
        private Runnable negativeAction;
        private CharSequence neutralText;
        private Runnable neutralAction;
        private boolean cancelable = true;

        public Builder(Context context) {
            this.context = context;
        }

        public Builder setShowBrandEmblem(boolean showBrandEmblem) {
            this.showBrandEmblem = showBrandEmblem;
            return this;
        }

        public Builder setTitle(CharSequence title) {
            this.title = title;
            return this;
        }

        public Builder setMessage(CharSequence message) {
            this.message = message;
            return this;
        }

        public Builder setView(View customView) {
            this.customView = customView;
            this.customViewScrollable = false;
            return this;
        }

        public Builder setScrollableView(View scrollableView) {
            this.customView = scrollableView;
            this.customViewScrollable = true;
            return this;
        }

        public Builder setPositiveButton(CharSequence text, Runnable onClick) {
            this.positiveText = text;
            this.positiveAction = onClick;
            return this;
        }

        public Builder setNegativeButton(CharSequence text, Runnable onClick) {
            this.negativeText = text;
            this.negativeAction = onClick;
            return this;
        }

        public Builder setNeutralButton(CharSequence text, Runnable onClick) {
            this.neutralText = text;
            this.neutralAction = onClick;
            return this;
        }

        public Builder setCancelable(boolean cancelable) {
            this.cancelable = cancelable;
            return this;
        }

        public Dialog show() {
            Activity activity = resolveActivity(context);
            if (activity == null) return null;

            try {
                boolean light = Theme.isLight();
                boolean rtl = Translator.isRtl();
                UiDesign.Palette p = UiDesign.Palette.of(light);
                Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);

                boolean hasInput = customView != null && !customViewScrollable;
                Dialog dialog = createBaseDialog(activity, hasInput);
                dialog.setCancelable(cancelable);
                dialog.setCanceledOnTouchOutside(cancelable);

                int maxCardH = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.78f);
                FrameLayout scrim = createScrim(activity, cancelable, dialog);
                LinearLayout card = createCardContainer(activity, p, maxCardH);
                card.setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 18));

                if (showBrandEmblem) {
                    ImageView emblem = new ImageView(activity);
                    emblem.setImageDrawable(UiDesign.UiIcons.brandEmblemDrawable(p, dp(activity, 13)));
                    emblem.setElevation(dp(activity, 4));
                    LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 44));
                    emLp.gravity = Gravity.CENTER_HORIZONTAL;
                    emLp.bottomMargin = dp(activity, 12);
                    card.addView(emblem, emLp);
                }

                if (!TextUtils.isEmpty(title)) {
                    TextView titleTv = new TextView(activity);
                    titleTv.setText(title);
                    titleTv.setTextColor(p.textPrimary);
                    titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
                    titleTv.setTypeface(mediumTf);
                    titleTv.setGravity(showBrandEmblem ? Gravity.CENTER_HORIZONTAL : (rtl ? Gravity.RIGHT : Gravity.LEFT));
                    titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tLp.bottomMargin = (!TextUtils.isEmpty(message) || customView != null) ? dp(activity, 10) : dp(activity, 16);
                    card.addView(titleTv, tLp);
                }

                if (!TextUtils.isEmpty(message)) {
                    ScrollView msgScroll = new ScrollView(activity);
                    msgScroll.setVerticalScrollBarEnabled(false);
                    msgScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

                    TextView msgTv = new TextView(activity);
                    msgTv.setText(message);
                    msgTv.setTextColor(p.textSecondary);
                    msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                    msgTv.setLineSpacing(dp(activity, 3), 1.0f);
                    msgTv.setGravity(showBrandEmblem ? Gravity.CENTER_HORIZONTAL : (rtl ? Gravity.RIGHT : Gravity.LEFT));
                    msgTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    msgScroll.addView(msgTv, new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                    mLp.bottomMargin = dp(activity, 16);
                    card.addView(msgScroll, mLp);
                }

                if (customView != null) {
                    if (customView.getParent() instanceof ViewGroup) {
                        ((ViewGroup) customView.getParent()).removeView(customView);
                    }
                    FrameLayout customHolder = new FrameLayout(activity);
                    customHolder.addView(customView, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    LinearLayout.LayoutParams cLp = customViewScrollable
                            ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                            : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cLp.bottomMargin = dp(activity, 16);
                    card.addView(customHolder, cLp);
                }

                boolean hasPos = !TextUtils.isEmpty(positiveText);
                boolean hasNeg = !TextUtils.isEmpty(negativeText);
                if (hasPos || hasNeg) {
                    LinearLayout btnRow = new LinearLayout(activity);
                    btnRow.setOrientation(LinearLayout.HORIZONTAL);
                    btnRow.setGravity(Gravity.CENTER_VERTICAL);

                    if (hasPos && hasNeg) {
                        TextView posBtn = createActionPill(activity, p, mediumTf, positiveText, true, dp(activity, 42));
                        posBtn.setOnClickListener(v -> {
                            dialog.dismiss();
                            if (positiveAction != null) positiveAction.run();
                        });

                        TextView negBtn = createActionPill(activity, p, mediumTf, negativeText, false, dp(activity, 42));
                        negBtn.setOnClickListener(v -> {
                            dialog.dismiss();
                            if (negativeAction != null) negativeAction.run();
                        });

                        LinearLayout.LayoutParams firstLp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);
                        firstLp.rightMargin = dp(activity, 10);
                        LinearLayout.LayoutParams secondLp = new LinearLayout.LayoutParams(0, dp(activity, 42), 1f);

                        if (rtl) {
                            btnRow.addView(posBtn, firstLp);
                            btnRow.addView(negBtn, secondLp);
                        } else {
                            btnRow.addView(negBtn, firstLp);
                            btnRow.addView(posBtn, secondLp);
                        }
                    } else if (hasPos) {
                        TextView posBtn = createActionPill(activity, p, mediumTf, positiveText, true, dp(activity, 42));
                        posBtn.setOnClickListener(v -> {
                            dialog.dismiss();
                            if (positiveAction != null) positiveAction.run();
                        });
                        btnRow.addView(posBtn, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42)));
                    } else {
                        TextView negBtn = createActionPill(activity, p, mediumTf, negativeText, false, dp(activity, 42));
                        negBtn.setOnClickListener(v -> {
                            dialog.dismiss();
                            if (negativeAction != null) negativeAction.run();
                        });
                        btnRow.addView(negBtn, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42)));
                    }

                    card.addView(btnRow, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }

                if (!TextUtils.isEmpty(neutralText)) {
                    TextView neutralBtn = new TextView(activity);
                    neutralBtn.setText(neutralText);
                    neutralBtn.setTextColor(p.textSecondary);
                    neutralBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    neutralBtn.setTypeface(mediumTf);
                    neutralBtn.setGravity(Gravity.CENTER);
                    neutralBtn.setSingleLine(true);
                    neutralBtn.setEllipsize(TextUtils.TruncateAt.END);
                    neutralBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(activity, 12)));
                    UiDesign.attachPressScale(neutralBtn);
                    neutralBtn.setOnClickListener(v -> {
                        dialog.dismiss();
                        if (neutralAction != null) neutralAction.run();
                    });
                    LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38));
                    nLp.topMargin = dp(activity, 8);
                    card.addView(neutralBtn, nLp);
                }

                attachAndShow(dialog, scrim, card, hasInput, customView instanceof EditText ? customView : null);
                return dialog;
            } catch (Throwable t) {
                Logger.e(t);
                return null;
            }
        }
    }

    private static Activity resolveActivity(Context ctx) {
        return ctx instanceof Activity ? (Activity) ctx : Utils.getCurrentActivity();
    }

    private static Dialog createBaseDialog(Activity activity, boolean forInput) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = dialog.getWindow();
        if (win != null && forInput) {
            win.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        return dialog;
    }

    private static FrameLayout createScrim(Activity activity, boolean cancelable, Dialog dialog) {
        FrameLayout scrim = new FrameLayout(activity);
        scrim.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scrim.setBackgroundColor(Color.TRANSPARENT);
        if (cancelable) {
            scrim.setOnClickListener(v -> dialog.dismiss());
        }
        return scrim;
    }

    private static LinearLayout createCardContainer(Activity activity, UiDesign.Palette p, int maxCardH) {
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - dp(activity, 40), dp(activity, 360));

        LinearLayout card = new LinearLayout(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                int capped = (mode == MeasureSpec.UNSPECIFIED) ? maxCardH : Math.min(size, maxCardH);
                super.onMeasure(
                        MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
            }
        };
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setBackground(UiDesign.createDialogDrawable(p, dp(activity, p.dialogRadiusDp)));
        card.setClipToOutline(true);
        card.setElevation(dp(activity, 8));
        return card;
    }

    private static void attachAndShow(
            Dialog dialog, FrameLayout scrim, LinearLayout card, boolean forInput, View focusTarget) {
        if (forInput) {
            scrim.setOnApplyWindowInsetsListener((v, insets) -> {
                int imeBottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? insets.getInsets(WindowInsets.Type.ime()).bottom
                        : insets.getSystemWindowInsetBottom();
                v.setPadding(0, 0, 0, imeBottom);
                return insets;
            });
        }
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        scrim.addView(card, cardLp);

        dialog.setContentView(scrim);
        boolean light = Theme.isLight();
        UiDesign.configureEdgeToEdgeSheetDialog(dialog, light);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setDimAmount(light ? 0.36f : 0.62f);
        }

        card.setScaleX(0.94f);
        card.setScaleY(0.94f);
        card.setAlpha(0f);
        dialog.show();
        UiDesign.applySheetSystemBarAppearance(dialog, light);
        card.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180)
                .setInterpolator(new DecelerateInterpolator(2.0f))
                .start();

        if (focusTarget != null) {
            focusTarget.requestFocus();
            focusTarget.post(() -> {
                InputMethodManager imm = (InputMethodManager) dialog.getContext()
                        .getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(focusTarget, InputMethodManager.SHOW_IMPLICIT);
                }
            });
        }
    }

    private static TextView createActionPill(
            Context ctx, UiDesign.Palette p, Typeface mediumTf, CharSequence label, boolean primary, int heightPx) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        btn.setTypeface(mediumTf);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0);
        btn.setMinHeight(heightPx);

        float pillRadius = dp(ctx, p.usesFloatingChrome ? 14f : 10f);
        if (primary) {
            btn.setBackground(UiDesign.createPrimaryButtonDrawable(p, pillRadius));
            btn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), pillRadius));
            btn.setTextColor(Color.WHITE);
        } else {
            btn.setBackground(UiDesign.createPillDrawable(p, pillRadius));
            btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, pillRadius));
            btn.setTextColor(p.textPrimary);
        }
        UiDesign.attachPressScale(btn);
        return btn;
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
