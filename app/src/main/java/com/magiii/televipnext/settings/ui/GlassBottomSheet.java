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

/**
 * Shared Liquid Glass bottom sheet scaffold with interactive drag-to-dismiss,
 * synchronized scrim fade, smooth slide transitions, and live navigation-bar inset sync.
 */
public final class GlassBottomSheet {

    public final Dialog dialog;
    public final LinearLayout content;

    private final FrameLayout scrim;
    private final LinearLayout sheet;
    private final ScrollView scrollView;

    private final Activity activity;
    private final SheetDialog sheetDialog;
    private final ColorDrawable scrimBg;
    private final int navTopBarIndex;

    private int maxScrimAlpha;
    private int appliedNavInsetBottom = -1;
    private TextView attachedToastView;
    private ValueAnimator activeAnimator;
    private boolean dismissing;

    private GlassBottomSheet(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            String title,
            String subtitle,
            float maxHeightRatio,
            int maxHeightDp) {
        this.activity = activity;
        this.sheetDialog = new SheetDialog(activity, this);
        this.dialog = sheetDialog;

        this.scrimBg = new ColorDrawable(Color.TRANSPARENT);
        this.scrim = new FrameLayout(activity);
        this.scrim.setLayoutDirection(Translator.isRtl() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        this.scrim.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        this.scrim.setBackground(scrimBg);
        this.scrim.setOnClickListener(v -> dismiss());

        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        int maxSheetH = Math.min((int) (screenH * maxHeightRatio), dp(activity, maxHeightDp));
        float topRadius = dp(activity, 28);

        DragSheetLayout dragSheet = new DragSheetLayout(activity, maxSheetH);
        this.sheet = dragSheet;
        dragSheet.setOrientation(LinearLayout.VERTICAL);
        dragSheet.setClickable(true);
        dragSheet.setBackground(GlassDesign.createAuroraBackground(p));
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

        // 2. Top bar: [32dp spacer] [Title (+ optional Subtitle)] [Close circle]
        boolean hasSubtitle = !TextUtils.isEmpty(subtitle);
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topBarLp.setMargins(dp(activity, 14), 0, dp(activity, 14), dp(activity, hasSubtitle ? 12 : 10));
        dragSheet.addView(topBar, topBarLp);

        topBar.addView(new View(activity), new LinearLayout.LayoutParams(dp(activity, 32), dp(activity, 32)));

        if (hasSubtitle) {
            LinearLayout titleCol = new LinearLayout(activity);
            titleCol.setOrientation(LinearLayout.VERTICAL);
            titleCol.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.leftMargin = dp(activity, 8);
            colLp.rightMargin = dp(activity, 8);

            TextView titleTv = new TextView(activity);
            titleTv.setText(title);
            titleTv.setTextColor(p.textPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            titleTv.setTypeface(mediumTf);
            titleTv.setGravity(Gravity.CENTER);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            titleCol.addView(titleTv);

            TextView subTv = new TextView(activity);
            subTv.setText(subtitle);
            subTv.setTextColor(p.textMuted);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            subTv.setTypeface(mediumTf);
            subTv.setGravity(Gravity.CENTER);
            subTv.setSingleLine(true);
            titleCol.addView(subTv);

            topBar.addView(titleCol, colLp);
        } else {
            TextView titleTv = new TextView(activity);
            titleTv.setText(title);
            titleTv.setTextColor(p.textPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            titleTv.setTypeface(mediumTf);
            titleTv.setGravity(Gravity.CENTER);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            topBar.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        ImageView closeBtn = GlassDesign.createCloseCircleButton(activity, p, this::dismiss);
        topBar.addView(closeBtn, new LinearLayout.LayoutParams(dp(activity, 32), dp(activity, 32)));

        // 3. Scrollable content column
        this.navTopBarIndex = dragSheet.getChildCount();
        this.scrollView = new ScrollView(activity);
        this.scrollView.setVerticalScrollBarEnabled(false);
        this.scrollView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        this.scrollView.setClipToPadding(false);
        dragSheet.addView(this.scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        this.content = new LinearLayout(activity);
        this.content.setOrientation(LinearLayout.VERTICAL);
        this.content.setPadding(
                dp(activity, 14),
                dp(activity, 2),
                dp(activity, 14),
                getNavBarHeight(activity) + dp(activity, 22));
        this.scrollView.addView(this.content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        this.scrim.setOnApplyWindowInsetsListener((v, insets) -> {
            int navBottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.systemBars()).bottom
                    : insets.getSystemWindowInsetBottom();
            if (navBottom != appliedNavInsetBottom) {
                appliedNavInsetBottom = navBottom;
                this.content.setPadding(
                        dp(activity, 14),
                        dp(activity, 2),
                        dp(activity, 14),
                        navBottom + dp(activity, 22));
                if (attachedToastView != null
                        && attachedToastView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams toastLp = (FrameLayout.LayoutParams) attachedToastView.getLayoutParams();
                    toastLp.bottomMargin = navBottom + dp(activity, 20);
                    attachedToastView.setLayoutParams(toastLp);
                }
            }
            return insets;
        });
    }

    public static GlassBottomSheet create(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            String title,
            float maxHeightRatio,
            int maxHeightDp) {
        return new GlassBottomSheet(activity, p, mediumTf, title, null, maxHeightRatio, maxHeightDp);
    }

    public static GlassBottomSheet create(
            Activity activity,
            GlassDesign.Palette p,
            Typeface mediumTf,
            String title,
            String subtitle,
            float maxHeightRatio,
            int maxHeightDp) {
        return new GlassBottomSheet(activity, p, mediumTf, title, subtitle, maxHeightRatio, maxHeightDp);
    }

    public void addPinnedHeader(View view, LinearLayout.LayoutParams lp) {
        if (view == null) return;
        int idx = sheet.indexOfChild(scrollView);
        if (idx < 0) idx = navTopBarIndex;
        if (lp != null) {
            sheet.addView(view, idx, lp);
        } else {
            sheet.addView(view, idx);
        }
    }

    public void present(boolean light) {
        this.maxScrimAlpha = light ? 66 : 122;
        this.dismissing = false;
        dialog.setContentView(scrim);
        GlassDesign.configureEdgeToEdgeSheetDialog(dialog, light);
        Window win = dialog.getWindow();
        if (win != null) {
            // Draw and fade our own edge-to-edge scrim in lockstep with sheet translation.
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0f);
            win.setWindowAnimations(0);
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
        GlassDesign.applySheetSystemBarAppearance(dialog, light);
    }

    public void dismiss() {
        animateDismiss(0f);
    }

    public void dismissImmediate() {
        dismissing = true;
        cancelActiveAnimator();
        sheetDialog.superDismiss();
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
        GradientDrawable toastBg = new GradientDrawable();
        toastBg.setColor(Color.argb(235, 20, 27, 38));
        toastBg.setCornerRadius(dp(activity, 20));
        toastView.setBackground(toastBg);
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
        cancelActiveAnimator();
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
        private final GlassBottomSheet owner;

        SheetDialog(Activity activity, GlassBottomSheet owner) {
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
            owner.dismiss();
        }

        void superDismiss() {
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
                        if (!scrollView.canScrollVertically(-1)) {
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
            if (scrollView == null || scrollView.getVisibility() != View.VISIBLE || scrollView.getHeight() <= 0) {
                return false;
            }
            scrollView.getLocationOnScreen(locBuf);
            float rx = ev.getRawX();
            float ry = ev.getRawY();
            return rx >= locBuf[0] && rx <= locBuf[0] + scrollView.getWidth()
                    && ry >= locBuf[1] && ry <= locBuf[1] + scrollView.getHeight();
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
