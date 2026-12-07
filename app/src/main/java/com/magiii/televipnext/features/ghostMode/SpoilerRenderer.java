package com.magiii.televipnext.features.ghostMode;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.MaskFilterSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Handles Telegram spoiler reflection (SpoilersTextView / TextStyleSpan / TextStyleRun),
 * view swap and restoration, fallback BlurMaskFilter rendering, listener lifecycle,
 * and typed per-view state tracking for {@link HidePhone}.
 */
final class SpoilerRenderer {

    private static final int FLAG_STYLE_SPOILER = 1 << 8;
    private static final int TAG_VIEW_STATE = 0x54564850;

    private static volatile boolean spoilerReflectionInitialized;
    private static volatile boolean loggedSpoilerSpanError;
    private static volatile boolean anyFallbackBlurApplied;

    private static Class<?> spoilersTextViewClass;
    private static Constructor<?> spoilersTextViewCtor;
    private static Class<?> textStyleSpanClass;
    private static Constructor<?> textStyleSpanCtor;
    private static int textStyleSpanCtorArity;
    private static Class<?> textStyleRunClass;
    private static Constructor<?> textStyleRunCtor;
    private static Object unsafeInstance;
    private static Method unsafeAllocateInstance;
    private static Field runFlagsField;

    private SpoilerRenderer() {
    }

    static final class SpoilerViewState {
        boolean modifiedByHidePhone;
        boolean spoilerActive;
        boolean blurActive;
        boolean currentlyBlurred;
        String phonePart;
        String restPart;
        View.OnClickListener blurRevealListener;
        View.OnClickListener spoilerToggleListener;
        View.OnAttachStateChangeListener attachListener;
        ViewTreeObserver.OnWindowFocusChangeListener focusListener;
        TextView originalView;
        ViewGroup.LayoutParams originalLayoutParams;
    }

    static SpoilerViewState getState(View v) {
        if (v == null) return null;
        Object tag = v.getTag(TAG_VIEW_STATE);
        return tag instanceof SpoilerViewState ? (SpoilerViewState) tag : null;
    }

    private static SpoilerViewState getOrCreateState(View v) {
        SpoilerViewState state = getState(v);
        if (state == null) {
            state = new SpoilerViewState();
            v.setTag(TAG_VIEW_STATE, state);
        }
        return state;
    }

    private static void clearTagIfEmpty(View v, SpoilerViewState state) {
        if (!state.modifiedByHidePhone
                && !state.spoilerActive
                && !state.blurActive
                && state.blurRevealListener == null
                && state.spoilerToggleListener == null
                && state.attachListener == null
                && state.focusListener == null
                && state.originalView == null) {
            v.setTag(TAG_VIEW_STATE, null);
        }
    }

    static boolean isModifiedByHidePhone(TextView tv) {
        SpoilerViewState state = getState(tv);
        return state != null && state.modifiedByHidePhone;
    }

    static void markModifiedByHidePhone(TextView tv) {
        if (tv == null) return;
        getOrCreateState(tv).modifiedByHidePhone = true;
    }

    static boolean hasAnyFallbackBlurApplied() {
        return anyFallbackBlurApplied;
    }

    static boolean hasActiveFallbackBlur(TextView tv) {
        SpoilerViewState state = getState(tv);
        return state != null && (state.blurActive || state.blurRevealListener != null);
    }

    static Class<?> getSpoilersTextViewClass() {
        ensureSpoilerReflection();
        return spoilersTextViewClass;
    }

    static boolean isSpoilersTextView(TextView tv) {
        ensureSpoilerReflection();
        return tv != null && spoilersTextViewClass != null && spoilersTextViewClass.isInstance(tv);
    }

    static boolean hasSpoilerSpan(CharSequence text) {
        if (!(text instanceof Spanned) || text.length() == 0) {
            return false;
        }
        ensureSpoilerReflection();
        if (textStyleSpanClass == null) {
            return false;
        }
        Spanned spanned = (Spanned) text;
        Object[] spans = spanned.getSpans(0, text.length(), textStyleSpanClass);
        if (spans == null || spans.length == 0) {
            return false;
        }
        for (Object span : spans) {
            if (spanned.getSpanStart(span) == 0 && spanned.getSpanEnd(span) == text.length()) {
                return true;
            }
        }
        return false;
    }

    static void ensureSpoilerReflection() {
        if (spoilerReflectionInitialized) return;
        synchronized (SpoilerRenderer.class) {
            if (spoilerReflectionInitialized) return;
            try {
                Class<?> spCls = ClassLoad.getClass(ClassNames.SPOILERS_TEXT_VIEW, Utils.classLoader, false);
                if (spCls != null && TextView.class.isAssignableFrom(spCls)) {
                    Constructor<?> ctor = spCls.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    spoilersTextViewClass = spCls;
                    spoilersTextViewCtor = ctor;
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
            try {
                Class<?> tssCls = ClassLoad.getClass(ClassNames.TEXT_STYLE_SPAN, Utils.classLoader, false);
                Class<?> runCls = ClassLoad.getClass(ClassNames.TEXT_STYLE_RUN, Utils.classLoader, false);
                if (tssCls != null && runCls != null) {
                    Constructor<?> spanCtor = null;
                    int arity = 0;
                    Class<?>[][] candidates = new Class<?>[][]{
                            {runCls},
                            {runCls, int.class},
                            {runCls, int.class, int.class}
                    };
                    for (int i = 0; i < candidates.length; i++) {
                        try {
                            spanCtor = tssCls.getDeclaredConstructor(candidates[i]);
                            arity = i + 1;
                            break;
                        } catch (NoSuchMethodException ignored) {
                        }
                    }
                    Constructor<?> runCtor = null;
                    try {
                        runCtor = runCls.getDeclaredConstructor();
                        runCtor.setAccessible(true);
                    } catch (NoSuchMethodException ignored) {
                    }
                    Field flags = HidePhone.findFieldWithFallback(runCls, "TextStyleRun", "flags", "flags");
                    if (spanCtor != null && flags != null) {
                        spanCtor.setAccessible(true);
                        textStyleSpanClass = tssCls;
                        textStyleSpanCtor = spanCtor;
                        textStyleSpanCtorArity = arity;
                        textStyleRunClass = runCls;
                        textStyleRunCtor = runCtor;
                        runFlagsField = flags;
                        if (runCtor == null) {
                            try {
                                Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
                                Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
                                theUnsafe.setAccessible(true);
                                unsafeInstance = theUnsafe.get(null);
                                unsafeAllocateInstance = unsafeClass.getMethod("allocateInstance", Class.class);
                            } catch (Throwable t) {
                                Logger.e(t);
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
            spoilerReflectionInitialized = true;
        }
    }

    private static Object newTextStyleRun() {
        try {
            if (textStyleRunCtor != null) {
                return textStyleRunCtor.newInstance();
            }
            if (textStyleRunClass != null && unsafeInstance != null && unsafeAllocateInstance != null) {
                return unsafeAllocateInstance.invoke(unsafeInstance, textStyleRunClass);
            }
        } catch (Throwable t) {
            if (!loggedSpoilerSpanError) {
                loggedSpoilerSpanError = true;
                Logger.e(t);
            }
        }
        return null;
    }

    static Object createTelegramSpoilerSpan() {
        ensureSpoilerReflection();
        if (textStyleSpanCtor == null || textStyleRunClass == null || runFlagsField == null) {
            return null;
        }
        try {
            Object run = newTextStyleRun();
            if (run == null) {
                return null;
            }
            runFlagsField.setInt(run, FLAG_STYLE_SPOILER);
            if (textStyleSpanCtorArity == 2) {
                return textStyleSpanCtor.newInstance(run, 0);
            }
            if (textStyleSpanCtorArity == 3) {
                return textStyleSpanCtor.newInstance(run, 0, 0);
            }
            return textStyleSpanCtor.newInstance(run);
        } catch (Throwable t) {
            if (!loggedSpoilerSpanError) {
                loggedSpoilerSpanError = true;
                Logger.e(t);
            }
            return null;
        }
    }

    static SpannableStringBuilder buildSpoilerText(
            String phonePart, String restPart, Object spoilerSpan) {
        SpannableStringBuilder sb = new SpannableStringBuilder(phonePart);
        sb.setSpan(spoilerSpan, 0, phonePart.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!TextUtils.isEmpty(restPart)) {
            sb.append(restPart);
        }
        return sb;
    }

    static void applySpoilerOrBlurToView(
            Object owner, Field field, TextView tv,
            String phonePart, String restPart) {
        ensureSpoilerReflection();
        Object spoilerSpan = createTelegramSpoilerSpan();
        if (spoilersTextViewClass != null && spoilerSpan != null) {
            if (!spoilersTextViewClass.isInstance(tv)) {
                TextView swapped = swapWithSpoilersTextView(owner, field, tv);
                if (swapped != null) {
                    tv = swapped;
                }
            }
            if (spoilersTextViewClass.isInstance(tv)) {
                clearFallbackBlur(tv);
                SpoilerViewState state = getOrCreateState(tv);
                state.modifiedByHidePhone = true;
                state.spoilerActive = true;
                state.phonePart = phonePart;
                state.restPart = restPart;
                tv.setText(buildSpoilerText(phonePart, restPart, spoilerSpan));
                tv.setVisibility(View.VISIBLE);
                installSettingsSpoilerListeners(tv, true);
                tv.requestLayout();
                tv.invalidate();
                return;
            }
        }
        clearSettingsSpoilerToggleOnly(tv);
        applyFallbackBlur(tv, phonePart, restPart);
        installSettingsSpoilerListeners(tv, false);
    }

    static void recoverSpoilerView(TextView tv) {
        if (tv == null || HidePhone.getMode() != HidePhone.MODE_SPOILER) {
            return;
        }
        SpoilerViewState state = getState(tv);
        if (state == null || TextUtils.isEmpty(state.phonePart)) {
            return;
        }
        if (state.spoilerActive) {
            Object spoilerSpan = createTelegramSpoilerSpan();
            if (spoilerSpan == null) {
                return;
            }
            tv.setText(buildSpoilerText(state.phonePart, state.restPart, spoilerSpan));
            tv.invalidate();
        } else if (state.blurActive && !state.currentlyBlurred) {
            state.currentlyBlurred = true;
            renderFallbackBlurText(
                    tv, state.phonePart, state.restPart != null ? state.restPart : "", true);
        }
    }

    static TextView clearAllAndRestoreIfSwapped(
            Object owner, Field field, TextView tv, String restoreText) {
        if (tv == null) return null;
        SpoilerViewState state = getState(tv);
        if (state == null) return tv;

        TextView originalView = state.originalView;
        ViewGroup.LayoutParams originalLp = state.originalLayoutParams;

        clearFallbackBlur(tv);
        clearSettingsSpoilerState(tv);

        state.originalView = null;
        state.originalLayoutParams = null;
        state.modifiedByHidePhone = false;
        tv.setTag(TAG_VIEW_STATE, null);

        if (originalView != null && field != null && owner != null) {
            TextView restored = restoreOriginalView(
                    owner, field, tv, originalView, originalLp, restoreText);
            if (restored != null) {
                restored.setTag(TAG_VIEW_STATE, null);
                return restored;
            }
        }
        return tv;
    }

    private static TextView swapWithSpoilersTextView(
            Object owner, Field field, TextView oldTv) {
        if (spoilersTextViewCtor == null || oldTv == null || field == null || owner == null) {
            return null;
        }
        if (!field.getType().isAssignableFrom(spoilersTextViewCtor.getDeclaringClass())) {
            return null;
        }
        if (!(oldTv.getParent() instanceof ViewGroup)) return null;
        try {
            ViewGroup parent = (ViewGroup) oldTv.getParent();
            int idx = parent.indexOfChild(oldTv);
            if (idx < 0) return null;

            float density = oldTv.getResources().getDisplayMetrics().density;
            int dp2 = Math.round(2f * (density > 0f ? density : 1f));
            ViewGroup.LayoutParams origLp = oldTv.getLayoutParams();
            ViewGroup.LayoutParams lp = copyAdjustedLayoutParams(oldTv);

            TextView replacement = (TextView) spoilersTextViewCtor.newInstance(oldTv.getContext());
            replacement.setId(oldTv.getId());
            replacement.setContentDescription(oldTv.getContentDescription());
            replacement.setLayoutDirection(oldTv.getLayoutDirection());
            replacement.setTextAlignment(oldTv.getTextAlignment());
            replacement.setTextSize(TypedValue.COMPLEX_UNIT_PX, oldTv.getTextSize());
            if (oldTv.getTextColors() != null) {
                replacement.setTextColor(oldTv.getTextColors());
            }
            replacement.setTypeface(oldTv.getTypeface());
            if (lp.width == ViewGroup.LayoutParams.WRAP_CONTENT) {
                replacement.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            } else {
                replacement.setGravity(oldTv.getGravity());
            }
            replacement.setLines(1);
            replacement.setMaxLines(1);
            replacement.setSingleLine(true);
            replacement.setHorizontallyScrolling(false);
            replacement.setEllipsize(oldTv.getEllipsize());
            if (oldTv.isPaddingRelative()) {
                replacement.setPaddingRelative(
                        oldTv.getPaddingStart(), oldTv.getPaddingTop(),
                        oldTv.getPaddingEnd(), Math.max(oldTv.getPaddingBottom(), dp2));
            } else {
                replacement.setPadding(
                        oldTv.getPaddingLeft(), oldTv.getPaddingTop(),
                        oldTv.getPaddingRight(), Math.max(oldTv.getPaddingBottom(), dp2));
            }
            replacement.setAlpha(oldTv.getAlpha());
            replacement.setVisibility(oldTv.getVisibility());

            clearFallbackBlur(oldTv);
            clearSettingsSpoilerState(oldTv);
            oldTv.setTag(TAG_VIEW_STATE, null);

            parent.removeViewAt(idx);
            parent.addView(replacement, idx, lp);
            field.set(owner, replacement);

            SpoilerViewState state = getOrCreateState(replacement);
            state.modifiedByHidePhone = true;
            state.originalView = oldTv;
            state.originalLayoutParams = origLp;
            return replacement;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static TextView restoreOriginalView(
            Object owner, Field field, TextView replacement,
            TextView originalView, ViewGroup.LayoutParams originalLp, String restoreText) {
        if (!(replacement.getParent() instanceof ViewGroup) || originalView.getParent() != null) {
            return null;
        }
        try {
            ViewGroup parent = (ViewGroup) replacement.getParent();
            int idx = parent.indexOfChild(replacement);
            if (idx < 0) return null;

            if (restoreText != null) {
                originalView.setText(restoreText);
            }
            if (replacement.getTextColors() != null) {
                originalView.setTextColor(replacement.getTextColors());
            }
            originalView.setAlpha(replacement.getAlpha());

            parent.removeViewAt(idx);
            if (originalLp != null) {
                parent.addView(originalView, idx, originalLp);
            } else {
                parent.addView(originalView, idx);
            }
            field.set(owner, originalView);
            return originalView;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static ViewGroup.LayoutParams copyAdjustedLayoutParams(TextView oldTv) {
        ViewGroup.LayoutParams orig = oldTv.getLayoutParams();
        float density = oldTv.getResources().getDisplayMetrics().density;
        int minSideMargin = Math.round(16f * (density > 0f ? density : 1f));

        if (orig instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams((FrameLayout.LayoutParams) orig);
            flp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            flp.gravity = Gravity.CENTER_HORIZONTAL | (flp.gravity & Gravity.VERTICAL_GRAVITY_MASK);
            if (flp.leftMargin < minSideMargin) flp.leftMargin = minSideMargin;
            if (flp.rightMargin < minSideMargin) flp.rightMargin = minSideMargin;
            return flp;
        }
        if (orig instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams((LinearLayout.LayoutParams) orig);
            llp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            int vertGravity = llp.gravity != -1 ? (llp.gravity & Gravity.VERTICAL_GRAVITY_MASK) : 0;
            llp.gravity = Gravity.CENTER_HORIZONTAL | vertGravity;
            if (llp.leftMargin < minSideMargin) llp.leftMargin = minSideMargin;
            if (llp.rightMargin < minSideMargin) llp.rightMargin = minSideMargin;
            return llp;
        }
        if (orig instanceof ViewGroup.MarginLayoutParams) {
            return new ViewGroup.MarginLayoutParams((ViewGroup.MarginLayoutParams) orig);
        }
        return orig != null
                ? new ViewGroup.LayoutParams(orig)
                : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static void applyFallbackBlur(TextView tv, String phonePart, String restPart) {
        if (tv == null || phonePart == null) return;
        String safeRest = restPart != null ? restPart : "";
        SpoilerViewState state = getOrCreateState(tv);
        if (state.blurActive && state.currentlyBlurred
                && phonePart.equals(state.phonePart) && safeRest.equals(state.restPart)) {
            tv.setVisibility(View.VISIBLE);
            return;
        }
        anyFallbackBlurApplied = true;
        tv.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        state.modifiedByHidePhone = true;
        state.blurActive = true;
        state.currentlyBlurred = true;
        state.phonePart = phonePart;
        state.restPart = safeRest;
        renderFallbackBlurText(tv, phonePart, safeRest, true);

        if (state.blurRevealListener == null) {
            View.OnClickListener listener = v -> {
                if (!(v instanceof TextView)) return;
                SpoilerViewState s = getState(v);
                if (s == null || !s.blurActive || s.phonePart == null) return;
                s.currentlyBlurred = !s.currentlyBlurred;
                renderFallbackBlurText(
                        (TextView) v, s.phonePart, s.restPart != null ? s.restPart : "", s.currentlyBlurred);
            };
            state.blurRevealListener = listener;
            tv.setOnClickListener(listener);
        }
        tv.setVisibility(View.VISIBLE);
    }

    private static void renderFallbackBlurText(
            TextView tv, String phonePart, String restPart, boolean blurred) {
        if (!blurred) {
            tv.setText(restPart.isEmpty() ? phonePart : phonePart + restPart);
            return;
        }
        float radius = Math.max(4f, tv.getTextSize() * 0.45f);
        SpannableStringBuilder sb = new SpannableStringBuilder(phonePart);
        sb.setSpan(new MaskFilterSpan(new BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)),
                0, phonePart.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!restPart.isEmpty()) {
            sb.append(restPart);
        }
        tv.setText(sb);
    }

    static void clearFallbackBlur(TextView tv) {
        if (tv == null) return;
        SpoilerViewState state = getState(tv);
        if (state == null) return;
        if (state.blurActive) {
            state.blurActive = false;
            state.currentlyBlurred = false;
            tv.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        if (state.blurRevealListener != null) {
            state.blurRevealListener = null;
            tv.setOnClickListener(null);
            tv.setClickable(false);
        }
        if (!state.spoilerActive) {
            state.phonePart = null;
            state.restPart = null;
            if (state.originalView == null && state.attachListener == null
                    && state.focusListener == null && state.spoilerToggleListener == null) {
                state.modifiedByHidePhone = false;
            }
        }
        clearTagIfEmpty(tv, state);
    }

    private static void installSettingsSpoilerListeners(TextView tv, boolean installTapToRecover) {
        SpoilerViewState state = getOrCreateState(tv);
        if (installTapToRecover && state.spoilerToggleListener == null) {
            View.OnClickListener toggleListener = v -> {
                if (v instanceof TextView) {
                    recoverSpoilerView((TextView) v);
                }
            };
            state.spoilerToggleListener = toggleListener;
            tv.setOnClickListener(toggleListener);
        }
        if (state.attachListener == null) {
            final ViewTreeObserver.OnWindowFocusChangeListener focusListener = hasFocus -> {
                if (!hasFocus) {
                    recoverSpoilerView(tv);
                }
            };
            View.OnAttachStateChangeListener attachListener = new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    registerWindowFocusListener(v, focusListener);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    unregisterWindowFocusListener(v, focusListener);
                    if (v instanceof TextView) {
                        recoverSpoilerView((TextView) v);
                    }
                }
            };
            state.focusListener = focusListener;
            state.attachListener = attachListener;
            tv.addOnAttachStateChangeListener(attachListener);
            if (tv.isAttachedToWindow()) {
                registerWindowFocusListener(tv, focusListener);
            }
        }
    }

    private static void clearSettingsSpoilerToggleOnly(TextView tv) {
        SpoilerViewState state = getState(tv);
        if (state == null) return;
        state.spoilerActive = false;
        if (state.spoilerToggleListener != null) {
            state.spoilerToggleListener = null;
            tv.setOnClickListener(null);
            tv.setClickable(false);
        }
    }

    private static void clearSettingsSpoilerState(TextView tv) {
        SpoilerViewState state = getState(tv);
        if (state == null) return;
        clearSettingsSpoilerToggleOnly(tv);
        if (state.attachListener != null) {
            tv.removeOnAttachStateChangeListener(state.attachListener);
            state.attachListener = null;
        }
        if (state.focusListener != null) {
            unregisterWindowFocusListener(tv, state.focusListener);
            state.focusListener = null;
        }
        if (!state.blurActive) {
            state.phonePart = null;
            state.restPart = null;
        }
    }

    private static void registerWindowFocusListener(
            View v, ViewTreeObserver.OnWindowFocusChangeListener listener) {
        try {
            ViewTreeObserver vto = v.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.removeOnWindowFocusChangeListener(listener);
                vto.addOnWindowFocusChangeListener(listener);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void unregisterWindowFocusListener(
            View v, ViewTreeObserver.OnWindowFocusChangeListener listener) {
        try {
            ViewTreeObserver vto = v.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.removeOnWindowFocusChangeListener(listener);
            }
        } catch (Throwable ignored) {
        }
    }
}
