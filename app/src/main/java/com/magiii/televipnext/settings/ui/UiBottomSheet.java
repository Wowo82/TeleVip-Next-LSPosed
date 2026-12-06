package com.magiii.televipnext.settings.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.language.Translator;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared bottom sheet scaffold with interactive drag-to-dismiss,
 * synchronized scrim fade, smooth slide transitions, live navigation-bar inset sync,
 * and optional in-sheet horizontal page navigation ({@link #pushPage}/{@link #popPage}).
 */
public final class UiBottomSheet {

    public final Dialog dialog;
    public final LinearLayout content;

    private final FrameLayout scrim;
    private final LinearLayout sheet;
    private final FrameLayout pageContainer;
    private final ImageView backBtn;
    private final TextView titleTv;
    private final TextView subTv;

    private final Activity activity;
    private final UiDesign.Palette palette;
    private final SheetDialog sheetDialog;
    private final ColorDrawable scrimBg;
    private boolean rtl;
    private final int navTopBarIndex;
    private final List<PageEntry> pageStack = new ArrayList<>();
    private final List<View> pinnedHeaders = new ArrayList<>();

    private ScrollView activeScrollView;
    private int maxScrimAlpha;
    private int appliedNavInsetBottom = -1;
    private int appliedImeInsetBottom = -1;
    private boolean keyboardInsetsEnabled = false;
    private TextView attachedToastView;
    private ValueAnimator activeAnimator;
    private ValueAnimator pageAnimator;
    private boolean dismissing;
    private boolean pageTransitioning;

    private static final class PageEntry {
        String title;
        String subtitle;
        final ScrollView scrollView;
        final LinearLayout content;
        final Runnable onPop;
        boolean popRan;

        PageEntry(String title, String subtitle, ScrollView scrollView, LinearLayout content, Runnable onPop) {
            this.title = title;
            this.subtitle = subtitle;
            this.scrollView = scrollView;
            this.content = content;
            this.onPop = onPop;
        }

        void runPopOnce() {
            if (!popRan && onPop != null) {
                popRan = true;
                onPop.run();
            }
        }
    }

    private UiBottomSheet(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String title,
            String subtitle,
            float maxHeightRatio,
            int maxHeightDp) {
        this.activity = activity;
        this.palette = p;
        this.rtl = Translator.isRtl();
        this.sheetDialog = new SheetDialog(activity, this);
        this.dialog = sheetDialog;

        this.scrimBg = new ColorDrawable(Color.TRANSPARENT);
        this.scrim = new FrameLayout(activity);
        this.scrim.setLayoutDirection(this.rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        this.scrim.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        this.scrim.setBackground(scrimBg);
        this.scrim.setOnClickListener(v -> dismiss());

        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        int maxSheetH = Math.min((int) (screenH * maxHeightRatio), dp(activity, maxHeightDp));
        float topRadius = dp(activity, p.sheetTopRadiusDp);

        DragSheetLayout dragSheet = new DragSheetLayout(activity, maxSheetH);
        this.sheet = dragSheet;
        dragSheet.setOrientation(LinearLayout.VERTICAL);
        dragSheet.setClickable(true);
        dragSheet.setBackground(UiDesign.createAuroraBackground(p));
        dragSheet.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + Math.round(topRadius), topRadius);
            }
        });
        dragSheet.setClipToOutline(true);
        this.scrim.addView(dragSheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // 1. Grab handle
        View handle = new View(activity);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(p.light ? Color.argb(42, 15, 23, 42) : Color.argb(56, 255, 255, 255));
        handleBg.setCornerRadius(dp(activity, 2));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.topMargin = dp(activity, 10);
        handleLp.bottomMargin = dp(activity, 10);
        dragSheet.addView(handle, handleLp);

        // 2. Top bar: [Back circle] [Title (+ optional Subtitle)] [Close circle]
        boolean hasSubtitle = !TextUtils.isEmpty(subtitle);
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topBarLp.setMargins(dp(activity, 14), 0, dp(activity, 14), dp(activity, hasSubtitle ? 12 : 10));
        dragSheet.addView(topBar, topBarLp);

        this.backBtn = UiDesign.createBackCircleButton(activity, p, this::popPage);
        this.backBtn.setVisibility(View.INVISIBLE);
        this.backBtn.setAlpha(0f);
        this.backBtn.setEnabled(false);
        topBar.addView(this.backBtn, new LinearLayout.LayoutParams(dp(activity, 32), dp(activity, 32)));

        if (hasSubtitle) {
            LinearLayout titleCol = new LinearLayout(activity);
            titleCol.setOrientation(LinearLayout.VERTICAL);
            titleCol.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.leftMargin = dp(activity, 8);
            colLp.rightMargin = dp(activity, 8);

            this.titleTv = new TextView(activity);
            this.titleTv.setText(title);
            this.titleTv.setTextColor(p.textPrimary);
            this.titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            this.titleTv.setTypeface(mediumTf);
            this.titleTv.setLetterSpacing(-0.015f);
            this.titleTv.setGravity(Gravity.CENTER);
            this.titleTv.setSingleLine(true);
            this.titleTv.setEllipsize(TextUtils.TruncateAt.END);
            titleCol.addView(this.titleTv);

            this.subTv = new TextView(activity);
            this.subTv.setText(subtitle);
            this.subTv.setTextColor(p.textMuted);
            this.subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            this.subTv.setTypeface(mediumTf);
            this.subTv.setGravity(Gravity.CENTER);
            this.subTv.setSingleLine(true);
            titleCol.addView(this.subTv);

            topBar.addView(titleCol, colLp);
        } else {
            this.titleTv = new TextView(activity);
            this.titleTv.setText(title);
            this.titleTv.setTextColor(p.textPrimary);
            this.titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            this.titleTv.setTypeface(mediumTf);
            this.titleTv.setLetterSpacing(-0.015f);
            this.titleTv.setGravity(Gravity.CENTER);
            this.titleTv.setSingleLine(true);
            this.titleTv.setEllipsize(TextUtils.TruncateAt.END);
            this.subTv = null;
            topBar.addView(this.titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        ImageView closeBtn = UiDesign.createCloseCircleButton(activity, p, this::dismiss);
        topBar.addView(closeBtn, new LinearLayout.LayoutParams(dp(activity, 32), dp(activity, 32)));

        // 3. Scrollable page stack container
        this.navTopBarIndex = dragSheet.getChildCount();
        this.pageContainer = new FrameLayout(activity);
        this.pageContainer.setClipChildren(true);
        dragSheet.addView(this.pageContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        PageEntry rootPage = createPageEntry(title, subtitle, getNavBarHeight(activity), null);
        this.pageStack.add(rootPage);
        this.activeScrollView = rootPage.scrollView;
        this.content = rootPage.content;
        this.pageContainer.addView(rootPage.scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        this.scrim.setOnApplyWindowInsetsListener((v, insets) -> {
            int navBottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.systemBars()).bottom
                    : insets.getSystemWindowInsetBottom();
            int imeBottom = 0;
            if (keyboardInsetsEnabled) {
                imeBottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? insets.getInsets(WindowInsets.Type.ime()).bottom
                        : Math.max(0, insets.getSystemWindowInsetBottom() - getNavBarHeight(activity));
            }
            if (navBottom != appliedNavInsetBottom || imeBottom != appliedImeInsetBottom) {
                appliedNavInsetBottom = navBottom;
                appliedImeInsetBottom = imeBottom;
                if (keyboardInsetsEnabled) {
                    this.scrim.setPadding(0, 0, 0, imeBottom);
                }
                int contentBottom = (keyboardInsetsEnabled && imeBottom > 0)
                        ? dp(activity, 14)
                        : (navBottom + dp(activity, 22));
                for (PageEntry entry : pageStack) {
                    entry.content.setPadding(
                            dp(activity, 14),
                            dp(activity, 2),
                            dp(activity, 14),
                            contentBottom);
                }
                if (attachedToastView != null
                        && attachedToastView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams toastLp = (FrameLayout.LayoutParams) attachedToastView.getLayoutParams();
                    toastLp.bottomMargin = (keyboardInsetsEnabled && imeBottom > 0)
                            ? dp(activity, 14)
                            : (navBottom + dp(activity, 20));
                    attachedToastView.setLayoutParams(toastLp);
                }
            }
            return insets;
        });
    }

    public static UiBottomSheet create(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String title,
            float maxHeightRatio,
            int maxHeightDp) {
        return new UiBottomSheet(activity, p, mediumTf, title, null, maxHeightRatio, maxHeightDp);
    }

    public static UiBottomSheet create(
            Activity activity,
            UiDesign.Palette p,
            Typeface mediumTf,
            String title,
            String subtitle,
            float maxHeightRatio,
            int maxHeightDp) {
        return new UiBottomSheet(activity, p, mediumTf, title, subtitle, maxHeightRatio, maxHeightDp);
    }

    public void enableKeyboardInsets() {
        this.keyboardInsetsEnabled = true;
    }

    public void refreshLayoutDirection() {
        this.rtl = Translator.isRtl();
        this.scrim.setLayoutDirection(this.rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
    }

    public void setRootHeader(String title, String subtitle) {
        if (pageStack.isEmpty()) return;
        PageEntry root = pageStack.get(0);
        root.title = title;
        root.subtitle = subtitle;
        if (pageStack.size() == 1) {
            titleTv.setText(title);
            if (subTv != null) {
                if (TextUtils.isEmpty(subtitle)) {
                    subTv.setVisibility(View.GONE);
                } else {
                    subTv.setText(subtitle);
                    subTv.setVisibility(View.VISIBLE);
                }
            }
        }
    }

    public void addPinnedHeader(View view, LinearLayout.LayoutParams lp) {
        if (view == null) return;
        int idx = sheet.indexOfChild(pageContainer);
        if (idx < 0) idx = navTopBarIndex;
        if (lp != null) {
            sheet.addView(view, idx, lp);
        } else {
            sheet.addView(view, idx);
        }
        pinnedHeaders.add(view);
        if (pageStack.size() > 1) {
            view.setVisibility(View.GONE);
        }
    }

    /**
     * Slides a sub-page horizontally inside this same bottom sheet without spawning a stacked dialog.
     *
     * @return the vertical content container to populate for the pushed page, or {@code null} if
     *         the sheet is dismissing or currently mid-transition.
     */
    public LinearLayout pushPage(String pageTitle, Runnable onPop) {
        if (dismissing || pageTransitioning || pageStack.isEmpty()) {
            return null;
        }
        int navBottom = appliedNavInsetBottom >= 0 ? appliedNavInsetBottom : getNavBarHeight(activity);
        PageEntry prev = pageStack.get(pageStack.size() - 1);
        PageEntry next = createPageEntry(pageTitle, null, navBottom, onPop);
        pageStack.add(next);
        activeScrollView = next.scrollView;
        pageContainer.addView(next.scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        float dir = rtl ? -1f : 1f;
        float w = pageContainer.getWidth() > 0 ? pageContainer.getWidth() : dp(activity, 360);
        slidePages(prev, next, dir * w, -dir * w, 240L, false);

        updateHeaderForTopPage(pageTitle, null, true);
        return next.content;
    }

    public boolean popPage() {
        if (dismissing || pageTransitioning || pageStack.size() <= 1) {
            return false;
        }
        PageEntry outgoing = pageStack.remove(pageStack.size() - 1);
        PageEntry incoming = pageStack.get(pageStack.size() - 1);
        activeScrollView = incoming.scrollView;

        float dir = rtl ? -1f : 1f;
        float w = pageContainer.getWidth() > 0 ? pageContainer.getWidth() : dp(activity, 360);
        slidePages(outgoing, incoming, -dir * w, dir * w, 220L, true);

        updateHeaderForTopPage(incoming.title, incoming.subtitle, pageStack.size() > 1);
        return true;
    }

    private void slidePages(
            final PageEntry outgoing,
            final PageEntry incoming,
            final float incomingStartX,
            final float outgoingEndX,
            long durationMs,
            final boolean removeOutgoingOnEnd) {
        cancelPageAnimator();
        pageTransitioning = true;

        incoming.scrollView.setAlpha(1f);
        incoming.scrollView.setTranslationX(incomingStartX);
        incoming.scrollView.setVisibility(View.VISIBLE);

        outgoing.scrollView.setAlpha(1f);
        outgoing.scrollView.setTranslationX(0f);
        outgoing.scrollView.setVisibility(View.VISIBLE);

        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(durationMs);
        anim.setInterpolator(new DecelerateInterpolator(2.2f));
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            incoming.scrollView.setTranslationX(incomingStartX * (1f - t));
            outgoing.scrollView.setTranslationX(outgoingEndX * t);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (pageAnimator == animation) {
                    pageAnimator = null;
                }
                incoming.scrollView.setTranslationX(0f);
                outgoing.scrollView.setTranslationX(outgoingEndX);
                if (removeOutgoingOnEnd) {
                    pageContainer.removeView(outgoing.scrollView);
                    outgoing.runPopOnce();
                } else {
                    outgoing.scrollView.setVisibility(View.INVISIBLE);
                }
                pageTransitioning = false;
            }
        });
        pageAnimator = anim;
        anim.start();
    }

    private PageEntry createPageEntry(String title, String subtitle, int bottomInsetPx, Runnable onPop) {
        ScrollView sv = new ScrollView(activity);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        sv.setClipToPadding(false);

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(activity, 14), dp(activity, 2), dp(activity, 14), bottomInsetPx + dp(activity, 22));
        sv.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new PageEntry(title, subtitle, sv, col, onPop);
    }

    private void updateHeaderForTopPage(String title, String subtitle, boolean showBack) {
        titleTv.animate().cancel();
        titleTv.setAlpha(0.35f);
        titleTv.setText(title);
        titleTv.animate().alpha(1f).setDuration(150).start();

        if (subTv != null) {
            if (TextUtils.isEmpty(subtitle)) {
                subTv.setVisibility(View.GONE);
            } else {
                subTv.setText(subtitle);
                subTv.setVisibility(View.VISIBLE);
            }
        }

        for (View pinned : pinnedHeaders) {
            pinned.setVisibility(showBack ? View.GONE : View.VISIBLE);
        }

        backBtn.animate().cancel();
        if (showBack) {
            backBtn.setVisibility(View.VISIBLE);
            backBtn.setEnabled(true);
            backBtn.setScaleX(0.85f);
            backBtn.setScaleY(0.85f);
            backBtn.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160)
                    .withEndAction(null)
                    .start();
        } else {
            backBtn.setEnabled(false);
            backBtn.animate()
                    .alpha(0f)
                    .scaleX(0.85f)
                    .scaleY(0.85f)
                    .setDuration(150)
                    .withEndAction(() -> backBtn.setVisibility(View.INVISIBLE))
                    .start();
        }
    }

    private void runPendingPagePopCallbacks() {
        for (int i = pageStack.size() - 1; i >= 1; i--) {
            pageStack.get(i).runPopOnce();
        }
    }

    public void present(boolean light) {
        this.maxScrimAlpha = light ? 66 : 122;
        this.dismissing = false;
        dialog.setContentView(scrim);
        UiDesign.configureEdgeToEdgeSheetDialog(dialog, light);
        Window win = dialog.getWindow();
        if (win != null) {
            // Draw and fade our own edge-to-edge scrim in lockstep with sheet translation.
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0f);
            win.setWindowAnimations(0);
            if (keyboardInsetsEnabled) {
                win.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
            }
        }

        sheet.setAlpha(0f);
        sheet.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver vto = sheet.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnPreDrawListener(this);
                }
                int h = sheet.getHeight();
                float startY = h > 0 ? h : dp(activity, 320);
                sheet.setAlpha(1f);
                setSheetOffset(startY);
                animateEnter(startY);
                return true;
            }
        });

        dialog.show();
        UiDesign.applySheetSystemBarAppearance(dialog, light);
    }

    public void dismiss() {
        animateDismiss(0f);
    }

    public TextView attachToastOverlay() {
        if (attachedToastView != null) {
            return attachedToastView;
        }
        TextView toastView = new TextView(activity);
        toastView.setTextColor(Color.WHITE);
        toastView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        toastView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toastView.setPadding(dp(activity, 16), dp(activity, 9), dp(activity, 16), dp(activity, 9));
        toastView.setBackground(UiDesign.createFloatingToastDrawable(palette, dp(activity, 20)));
        toastView.setElevation(dp(activity, 6));
        toastView.setAlpha(0f);
        toastView.setVisibility(View.GONE);

        int navH = appliedNavInsetBottom >= 0 ? appliedNavInsetBottom : getNavBarHeight(activity);
        FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        toastLp.bottomMargin = navH + dp(activity, 20);
        scrim.addView(toastView, toastLp);
        attachedToastView = toastView;
        return toastView;
    }

    public static void showToast(TextView tv, Handler handler, Runnable[] hideHolder, String text) {
        if (tv == null || handler == null || hideHolder == null) return;
        if (hideHolder[0] != null) {
            handler.removeCallbacks(hideHolder[0]);
        }
        int slidePx = dp(tv.getContext(), 12);
        tv.setText(text);
        tv.setVisibility(View.VISIBLE);
        tv.animate().cancel();
        tv.setTranslationY(slidePx);
        tv.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
        Runnable hide = () -> tv.animate()
                .alpha(0f)
                .translationY(slidePx)
                .setDuration(180)
                .withEndAction(() -> tv.setVisibility(View.GONE))
                .start();
        hideHolder[0] = hide;
        handler.postDelayed(hide, 1800);
    }

    private void setSheetOffset(float translationY) {
        float clamped = Math.max(0f, translationY);
        sheet.setTranslationY(clamped);
        int alpha = computeScrimAlpha(maxScrimAlpha, clamped, sheet.getHeight());
        scrimBg.setColor(Color.argb(alpha, 0, 0, 0));
    }

    private void animateEnter(float startY) {
        if (dismissing) return;
        cancelActiveAnimator();
        ValueAnimator anim = ValueAnimator.ofFloat(startY, 0f);
        anim.setDuration(260);
        anim.setInterpolator(new DecelerateInterpolator(2.4f));
        anim.addUpdateListener(a -> setSheetOffset((float) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (activeAnimator == animation) {
                    activeAnimator = null;
                }
            }
        });
        activeAnimator = anim;
        anim.start();
    }

    private void animateSnapBack() {
        if (dismissing) return;
        cancelActiveAnimator();
        float startY = sheet.getTranslationY();
        if (startY <= 0f) {
            setSheetOffset(0f);
            return;
        }
        ValueAnimator anim = ValueAnimator.ofFloat(startY, 0f);
        anim.setDuration(220);
        anim.setInterpolator(new DecelerateInterpolator(2.4f));
        anim.addUpdateListener(a -> setSheetOffset((float) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (activeAnimator == animation) {
                    activeAnimator = null;
                }
            }
        });
        activeAnimator = anim;
        anim.start();
    }

    private void animateDismiss(float velocityY) {
        if (dismissing) return;
        dismissing = true;
        pageTransitioning = false;
        cancelActiveAnimator();
        cancelPageAnimator();
        int h = sheet.getHeight();
        if (h <= 0 || !dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) {
            sheetDialog.superDismiss();
            return;
        }
        float currentTy = Math.max(0f, sheet.getTranslationY());
        float targetTy = h;
        float remaining = Math.max(0f, targetTy - currentTy);
        long duration = velocityY > 0f
                ? computeDismissDurationMs(remaining, velocityY)
                : 180L;
        ValueAnimator anim = ValueAnimator.ofFloat(currentTy, targetTy);
        anim.setDuration(duration);
        anim.setInterpolator(new DecelerateInterpolator(1.8f));
        anim.addUpdateListener(a -> setSheetOffset((float) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (activeAnimator == animation) {
                    activeAnimator = null;
                }
                sheetDialog.superDismiss();
            }
        });
        activeAnimator = anim;
        anim.start();
    }

    private void cancelActiveAnimator() {
        if (activeAnimator != null) {
            ValueAnimator anim = activeAnimator;
            activeAnimator = null;
            anim.cancel();
        }
    }

    private void cancelPageAnimator() {
        if (pageAnimator != null) {
            ValueAnimator anim = pageAnimator;
            pageAnimator = null;
            anim.cancel();
        }
    }

    static int computeScrimAlpha(int maxAlpha, float translationY, float sheetHeight) {
        if (maxAlpha <= 0 || sheetHeight <= 0f) return 0;
        float progress = 1f - Math.max(0f, translationY) / sheetHeight;
        if (progress <= 0f) return 0;
        if (progress >= 1f) return maxAlpha;
        return Math.round(maxAlpha * progress);
    }

    static boolean shouldDismissOnRelease(float translationY, float velocityY, float sheetHeight, float density) {
        if (translationY <= 0f) return false;
        float d = Math.max(1f, density);
        float minDragForFling = 12f * d;
        float flingVelThreshold = 650f * d;
        if (velocityY >= flingVelThreshold && translationY >= minDragForFling) {
            return true;
        }
        if (sheetHeight <= 0f) return false;
        float distThreshold = Math.min(sheetHeight * 0.28f, 140f * d);
        return translationY >= distThreshold;
    }

    static long computeDismissDurationMs(float remainingPx, float velocityY) {
        if (remainingPx <= 0f) return 120L;
        if (velocityY <= 0f) return 180L;
        long ms = Math.round((remainingPx / velocityY) * 1000f);
        return Math.max(120L, Math.min(220L, ms));
    }

    private static int getNavBarHeight(Context ctx) {
        try {
            int id = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
            return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static final class SheetDialog extends Dialog {
        private final UiBottomSheet owner;

        SheetDialog(Activity activity, UiBottomSheet owner) {
            super(activity, android.R.style.Theme_Translucent_NoTitleBar);
            this.owner = owner;
            requestWindowFeature(Window.FEATURE_NO_TITLE);
        }

        @Override
        public void dismiss() {
            owner.dismiss();
        }

        @Override
        public void cancel() {
            owner.dismiss();
        }

        @Override
        public void onBackPressed() {
            if (!owner.popPage()) {
                owner.dismiss();
            }
        }

        void superDismiss() {
            owner.runPendingPagePopCallbacks();
            try {
                if (isShowing()) {
                    super.dismiss();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private final class DragSheetLayout extends LinearLayout {
        private final int maxSheetHeight;
        private final int touchSlop;
        private final float density;
        private final int[] locBuf = new int[2];

        private boolean dragging;
        private boolean lockedToChild;
        private boolean touchInScrollView;
        private int activePointerId = MotionEvent.INVALID_POINTER_ID;
        private float downRawX;
        private float downRawY;
        private float dragAnchorRawY;
        private float dragStartTranslationY;
        private VelocityTracker velocityTracker;

        DragSheetLayout(Context context, int maxSheetHeight) {
            super(context);
            this.maxSheetHeight = maxSheetHeight;
            this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            this.density = context.getResources().getDisplayMetrics().density;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int capped = (mode == MeasureSpec.UNSPECIFIED) ? maxSheetHeight : Math.min(size, maxSheetHeight);
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (dismissing) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                resetGestureState(ev);
                return false;
            }
            if (action == MotionEvent.ACTION_POINTER_UP) {
                handlePointerUp(ev);
                return dragging;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (dragging) return true;
                if (lockedToChild) return false;
                addRawMotionEvent(velocityTracker, ev);
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (touchInScrollView) {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) >= Math.abs(dy)) {
                        lockedToChild = true;
                        return false;
                    }
                    if (dy < -touchSlop && Math.abs(dy) >= Math.abs(dx)) {
                        lockedToChild = true;
                        return false;
                    }
                    if (dy > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.15f) {
                        if (activeScrollView == null || !activeScrollView.canScrollVertically(-1)) {
                            startDragging(ev.getRawY());
                            return true;
                        }
                        lockedToChild = true;
                        return false;
                    }
                } else {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                        lockedToChild = true;
                        return false;
                    }
                    if (dy > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.15f) {
                        startDragging(ev.getRawY());
                        return true;
                    }
                }
                return false;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (!dragging) {
                    recycleTracker();
                }
                lockedToChild = false;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
            }
            return dragging;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (dismissing) return true;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                resetGestureState(ev);
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_UP) {
                handlePointerUp(ev);
                return true;
            }
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            addRawMotionEvent(velocityTracker, ev);

            if (action == MotionEvent.ACTION_MOVE) {
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (!dragging && !lockedToChild) {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                        lockedToChild = true;
                    } else if (dy > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.15f) {
                        startDragging(ev.getRawY());
                    }
                }
                if (dragging) {
                    float ty = Math.max(0f, dragStartTranslationY + (ev.getRawY() - dragAnchorRawY));
                    setSheetOffset(ty);
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (dragging) {
                    float vy = 0f;
                    if (action == MotionEvent.ACTION_UP && velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        vy = velocityTracker.getYVelocity();
                    }
                    dragging = false;
                    lockedToChild = false;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    recycleTracker();

                    if (action == MotionEvent.ACTION_UP
                            && shouldDismissOnRelease(getTranslationY(), vy, getHeight(), density)) {
                        animateDismiss(vy);
                    } else {
                        animateSnapBack();
                    }
                    return true;
                }
                lockedToChild = false;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                recycleTracker();
            }
            return true;
        }

        private void resetGestureState(MotionEvent ev) {
            dragging = false;
            lockedToChild = false;
            activePointerId = ev.getPointerId(0);
            downRawX = ev.getRawX();
            downRawY = ev.getRawY();
            dragAnchorRawY = downRawY;
            dragStartTranslationY = getTranslationY();
            touchInScrollView = isTouchInScrollView(ev);
            recycleTracker();
            velocityTracker = VelocityTracker.obtain();
            addRawMotionEvent(velocityTracker, ev);
        }

        private void handlePointerUp(MotionEvent ev) {
            int pointerIndex = ev.getActionIndex();
            int pointerId = ev.getPointerId(pointerIndex);
            if (pointerId == activePointerId) {
                int newIndex = pointerIndex == 0 ? 1 : 0;
                if (newIndex < ev.getPointerCount()) {
                    activePointerId = ev.getPointerId(newIndex);
                    dragAnchorRawY = ev.getRawY();
                    dragStartTranslationY = getTranslationY();
                }
            }
        }

        private void startDragging(float rawY) {
            cancelActiveAnimator();
            dragging = true;
            dragAnchorRawY = rawY;
            dragStartTranslationY = getTranslationY();
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
        }

        private boolean isTouchInScrollView(MotionEvent ev) {
            ScrollView sv = activeScrollView;
            if (sv == null || sv.getVisibility() != View.VISIBLE || sv.getHeight() <= 0) {
                return false;
            }
            sv.getLocationOnScreen(locBuf);
            float rx = ev.getRawX();
            float ry = ev.getRawY();
            return rx >= locBuf[0] && rx <= locBuf[0] + sv.getWidth()
                    && ry >= locBuf[1] && ry <= locBuf[1] + sv.getHeight();
        }

        private void recycleTracker() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }

        private void addRawMotionEvent(VelocityTracker tracker, MotionEvent src) {
            if (tracker == null || src == null) return;
            MotionEvent copy = MotionEvent.obtain(src);
            copy.setLocation(src.getRawX(), src.getRawY());
            tracker.addMovement(copy);
            copy.recycle();
        }
    }
}
