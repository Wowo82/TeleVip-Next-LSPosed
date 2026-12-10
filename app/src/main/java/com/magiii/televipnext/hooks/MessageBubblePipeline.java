package com.magiii.televipnext.hooks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.xposed.ReflectHelper;
import com.magiii.televipnext.xposed.XposedCompat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Unified core pipeline owning the single Xposed hook seam on {@code ChatMessageCell} and
 * {@code Theme.MessageDrawable}.
 *
 * <p>Features register lightweight adapters instead of installing overlapping hooks or repeating
 * reflection and offscreen 9-patch Canvas guards. Execution order is strictly deterministic:
 * <ol>
 *   <li>{@code ChatMessageCell#onMeasure}: {@link CellRenderInterceptor#onBeforeMeasure} can
 *       short-circuit Telegram's expensive measure pass for hidden/compact rows.</li>
 *   <li>{@code ChatMessageCell#drawBackground*}: {@link CellRenderInterceptor#onBeforeBackgroundDraw}
 *       runs FIRST (may skip or redirect Canvas to an unblurred RenderNode), then the pipeline
 *       arms {@link BubbleSurface} against that final Canvas.</li>
 *   <li>{@code Theme.MessageDrawable#draw(Canvas, Paint)}:
 *       <ul>
 *         <li>{@code before}: {@link BubblePaintModifier} scales bubble alpha (e.g. LiquidGlass).</li>
 *         <li>{@code after}: alpha restored immediately; exact {@code Path} extracted ONCE for the
 *             active non-cached Canvas; {@link BubbleBackgroundDecorator} draws onto that Canvas
 *             (e.g. Deleted highlight); {@link BubbleShapeListener} receives the same {@code Path}
 *             (e.g. Blur clip).</li>
 *       </ul>
 *   </li>
 *   <li>{@code ChatMessageCell#onDraw} &amp; {@code drawOverlays}:
 *       {@link CellRenderInterceptor} controls masking/blur; {@link CellOverlayDecorator} draws
 *       overlays (e.g. Media File Size) only when not suppressed.</li>
 *   <li>{@code ChatMessageCell#setMessageObject}: notifies {@link CellBindObserver}s on cell bind
 *       and recycle.</li>
 * </ol>
 */
public final class MessageBubblePipeline {

    public static final int MEASURE_PASSTHROUGH = -1;

    public static final int BG_PASSTHROUGH = 0;
    public static final int BG_SKIP = 1;
    public static final int BG_REDIRECTED = 2;

    public static final int BOUND_TOP = 0;
    public static final int BOUND_BOTTOM = 1;
    public static final int BOUND_HEIGHT = 2;
    public static final int BOUND_LAYOUT_HEIGHT = 3;
    public static final int BOUND_PASSTHROUGH = Integer.MIN_VALUE;

    /** Reusable per-draw bubble geometry &amp; target Canvas (valid only during callback). */
    public static final class BubbleSurface {
        public View cell;
        public Object messageObject;
        public Canvas canvas;
        public Path path;
        public final RectF bounds = new RectF();
        public boolean lightTheme;

        void reset() {
            cell = null;
            messageObject = null;
            canvas = null;
            path = null;
            bounds.setEmpty();
            lightTheme = true;
        }
    }

    /** Reusable result of drawing Telegram's native {@code MessageDrawable} shell into a rect. */
    public static final class NativeShellResult {
        public boolean drawn;
        public boolean darkSurface;
        public final RectF bounds = new RectF();

        public void reset() {
            drawn = false;
            darkSurface = false;
            bounds.setEmpty();
        }
    }

    /** Adjusts {@code MessageDrawable} opacity before draw (restored automatically afterwards). */
    public interface BubblePaintModifier {
        /** Returns desired opacity percentage in {@code 0..100}; {@code >= 100} is a no-op. */
        int resolveBubbleOpacityPercent();
    }

    /** Draws directly onto the active bubble background Canvas using the exact native {@code Path}. */
    public interface BubbleBackgroundDecorator {
        boolean shouldDecorate(View cell, Object messageObject);
        void onBubbleBackgroundDrawn(BubbleSurface surface);

        /**
         * Returns a lightweight state fingerprint for caching render nodes (e.g., {@code 0} when
         * inactive or active accent color ARGB when active).
         */
        default int getDecorationStateKey(View cell, Object messageObject) {
            return shouldDecorate(cell, messageObject) ? 1 : 0;
        }
    }

    /** Observes the validated native bubble {@code Path} &amp; bounds (must copy {@code Path} to retain). */
    public interface BubbleShapeListener {
        boolean wantsShapeCapture(View cell);
        void onBubbleShapeCaptured(BubbleSurface surface);
    }

    /** Draws foreground overlays after {@code drawOverlays} (auto-skipped when cell is masked). */
    public interface CellOverlayDecorator {
        void onDrawOverlays(View cell, Canvas canvas);
    }

    /** Passively observes {@code ChatMessageCell#setMessageObject} binds and view recycles. */
    public interface CellBindObserver {
        void onMessageBound(View cell, Object messageObject);
    }

    /** Controls cell measurement, draw replacement/redirection, bounds, and touch events. */
    public interface CellRenderInterceptor {
        default int onBeforeMeasure(View cell, int widthMeasureSpec, int heightMeasureSpec) {
            return MEASURE_PASSTHROUGH;
        }

        default boolean onBeforeDraw(View cell, Canvas[] canvasHolder) {
            return false;
        }

        default void onAfterDraw(View cell, Canvas canvas) {}

        default int onBeforeBackgroundDraw(
                View cell, Canvas[] canvasHolder, boolean insideOnDraw, boolean returnsBoolean) {
            return BG_PASSTHROUGH;
        }

        default void onAfterBackgroundDraw(View cell, boolean insideOnDraw, boolean returnedTrue) {}

        default boolean shouldSuppressExternalDraw(View cell) {
            return false;
        }

        default void onAfterExternalDraw(View cell) {}

        default boolean shouldSuppressOverlays(View cell) {
            return false;
        }

        default int overrideBackgroundBound(View cell, int boundKind) {
            return BOUND_PASSTHROUGH;
        }

        default boolean shouldSuppressAvatarImage(View cell) {
            return false;
        }

        default Boolean onTouchEvent(View cell, MotionEvent event) {
            return null;
        }
    }

    // Registered adapters (lock-free iteration on UI thread)
    private static final CopyOnWriteArrayList<BubblePaintModifier> PAINT_MODIFIERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<BubbleBackgroundDecorator> BG_DECORATORS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<BubbleShapeListener> SHAPE_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<CellRenderInterceptor> RENDER_INTERCEPTORS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<CellOverlayDecorator> OVERLAY_DECORATORS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<CellBindObserver> BIND_OBSERVERS = new CopyOnWriteArrayList<>();

    // Live weak registry of observed ChatMessageCell instances for instant refresh
    private static final Map<View, Boolean> LIVE_CELLS = Collections.synchronizedMap(new WeakHashMap<>());

    // Last setMessageObject call per cell, so a feature can ask the bubble to rebuild its layout
    private static final Map<View, Method> LAST_BIND_METHOD = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Object[]> LAST_BIND_ARGS = Collections.synchronizedMap(new WeakHashMap<>());

    // Per-hook-group installation flags (each hook group installed at most once)
    private static volatile boolean mdHookAttempted = false;
    private static volatile String mdHookSummary = null;
    private static volatile boolean bgDrawHookInstalled = false;
    private static volatile boolean measureHookInstalled = false;
    private static volatile boolean onDrawHookInstalled = false;
    private static volatile boolean overlaysHookInstalled = false;
    private static volatile boolean clientHasDrawOverlays = false;
    private static volatile boolean externalDrawHookInstalled = false;
    private static volatile boolean boundsHookInstalled = false;
    private static volatile boolean touchHookInstalled = false;
    private static volatile boolean bindHookInstalled = false;

    // Cached reflection handles
    private static volatile Method cachedGetMsgObjMethod;
    private static volatile boolean getMsgObjScanned = false;
    private static volatile Method cachedSetMeasuredDimension;
    private static volatile boolean setMeasuredScanned = false;
    private static volatile Set<String> cachedBgDrawNames;
    private static volatile String cachedDrawOverlaysName;
    private static volatile boolean drawOverlaysNameScanned = false;
    private static volatile Method cachedCellGetThemedDrawable;
    private static volatile boolean cellGetThemedDrawableScanned = false;
    private static volatile Method cachedThemeGetDrawable;
    private static volatile boolean themeGetDrawableScanned = false;
    private static volatile Method cachedMdSetTop8;
    private static volatile Method cachedMdSetTop5;
    private static volatile boolean mdSetTopScanned = false;
    private static volatile Field cachedMdPaintField;
    private static volatile boolean mdPaintFieldScanned = false;
    private static volatile Field cachedMdDrawFullBubbleField;
    private static volatile Field cachedMdBotButtonsBottomField;
    private static volatile Field cachedMdOverrideRadiusField;
    private static volatile Field cachedMdOverrideColorField;
    private static volatile boolean mdTransientFieldsScanned = false;
    private static volatile Method cachedGetAvatarImageMethod;
    private static volatile boolean getAvatarImageScanned = false;

    // Lazy UI-thread scratch objects for native bubble shell rendering & shader luminance sampling
    // (never allocated in <clinit> so pure-JVM unit tests can load this class cleanly)
    private static Rect savedShellBounds;
    private static Bitmap shaderSampleBitmap;
    private static Canvas shaderSampleCanvas;
    private static Paint shaderSamplePaint;

    // Cached theme brightness (500ms TTL to avoid repeated reflection during scroll)
    private static volatile long lastThemeCheckMs;
    private static volatile boolean cachedLightTheme = true;

    // Thread-local draw pipeline state (pooled, zero-allocation on UI thread)
    private static final ThreadLocal<Boolean> IN_BUBBLE_PAINT_DRAW = new ThreadLocal<>();
    private static final ThreadLocal<int[]> CELL_ON_DRAW_DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[]{0};
        }
    };

    private static final class BgDrawContext {
        boolean active;
        View cell;
        Object msgObj;
        Canvas canvas;
        boolean needDecorate;
        boolean needShape;
        boolean drewDecor;
        final BubbleSurface surface = new BubbleSurface();

        void reset() {
            active = false;
            cell = null;
            msgObj = null;
            canvas = null;
            needDecorate = false;
            needShape = false;
            drewDecor = false;
            surface.reset();
        }
    }

    private static final ThreadLocal<BgDrawContext> BG_CTX = new ThreadLocal<BgDrawContext>() {
        @Override
        protected BgDrawContext initialValue() {
            return new BgDrawContext();
        }
    };

    private MessageBubblePipeline() {}

    // -------------------------------------------------------------------------
    // Public registration API
    // -------------------------------------------------------------------------

    public static String registerBubblePaintModifier(BubblePaintModifier modifier) {
        if (modifier != null && !PAINT_MODIFIERS.contains(modifier)) {
            PAINT_MODIFIERS.add(modifier);
        }
        return ensureMessageDrawableHook();
    }

    public static boolean registerBackgroundDecorator(BubbleBackgroundDecorator decorator) {
        if (decorator != null && !BG_DECORATORS.contains(decorator)) {
            BG_DECORATORS.add(decorator);
        }
        boolean mdOk = ensureMessageDrawableHook() != null;
        boolean bgOk = ensureBackgroundDrawHooks();
        return mdOk && bgOk;
    }

    public static boolean registerShapeListener(BubbleShapeListener listener) {
        if (listener != null && !SHAPE_LISTENERS.contains(listener)) {
            SHAPE_LISTENERS.add(listener);
        }
        boolean mdOk = ensureMessageDrawableHook() != null;
        boolean bgOk = ensureBackgroundDrawHooks();
        return mdOk && bgOk;
    }

    public static void registerRenderInterceptor(CellRenderInterceptor interceptor) {
        if (interceptor != null && !RENDER_INTERCEPTORS.contains(interceptor)) {
            RENDER_INTERCEPTORS.add(interceptor);
        }
        ensureMeasureHook();
        ensureOnDrawHook();
        ensureOverlaysHook();
        ensureBackgroundDrawHooks();
        ensureExternalDrawHooks();
        ensureBackgroundBoundsHooks();
        ensureTouchHook();
    }

    public static void registerOverlayDecorator(CellOverlayDecorator decorator) {
        if (decorator != null && !OVERLAY_DECORATORS.contains(decorator)) {
            OVERLAY_DECORATORS.add(decorator);
        }
        ensureOverlaysHook();
        if (!clientHasDrawOverlays) {
            ensureOnDrawHook();
        }
    }

    public static void registerCellBindObserver(CellBindObserver observer) {
        if (observer != null && !BIND_OBSERVERS.contains(observer)) {
            BIND_OBSERVERS.add(observer);
        }
        ensureSetMessageObjectHook();
    }

    /**
     * Replays the last {@code setMessageObject} call on {@code cell}. Used after a feature changes
     * the message's text in place (e.g. in-bubble translation) so the cell rebuilds its text layout.
     */
    public static boolean rebindCell(View cell) {
        if (cell == null) return false;
        Method method = LAST_BIND_METHOD.get(cell);
        Object[] args = LAST_BIND_ARGS.get(cell);
        if (method == null || args == null) return false;
        try {
            method.invoke(cell, args.clone());
            return true;
        } catch (Throwable t) {
            Logger.w("Bubble: could not rebind cell: " + t);
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Shared helpers (eliminating duplicate reflection & math across features)
    // -------------------------------------------------------------------------

    public static Object getCellMessageObject(View cell) {
        if (cell == null) return null;
        Method m = ensureGetMsgObjMethod(cell.getClass());
        if (m == null) return null;
        try {
            return m.invoke(cell);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Returns {@code true} when {@code cell} displays a sender/channel avatar (R8-safe across all clients). */
    public static boolean hasVisibleAvatar(View cell) {
        if (cell == null) return false;
        Method m = ensureGetAvatarImageMethod(cell.getClass());
        if (m == null) return false;
        try {
            return m.invoke(cell) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void registerLiveCell(View cell) {
        if (cell != null) {
            LIVE_CELLS.put(cell, Boolean.TRUE);
        }
    }

    public static List<View> snapshotLiveCells() {
        synchronized (LIVE_CELLS) {
            return new ArrayList<>(LIVE_CELLS.keySet());
        }
    }

    public static boolean isInsideOnDraw() {
        return CELL_ON_DRAW_DEPTH.get()[0] > 0;
    }

    /**
     * Computes a compact fingerprint representing active bubble paint modifiers and background
     * decorators for {@code (cell, messageObject)}, enabling cached RenderNodes to invalidate
     * automatically when opacity, deleted status, or highlight accent color changes.
     */
    public static int computeSurfaceStateKey(View cell, Object messageObject) {
        return computeSurfaceStateKey(PAINT_MODIFIERS, BG_DECORATORS, cell, messageObject);
    }

    public static int computeSurfaceStateKey(
            List<BubblePaintModifier> modifiers,
            List<BubbleBackgroundDecorator> decorators,
            View cell,
            Object messageObject) {
        int hash = resolveEffectiveBubbleOpacity(modifiers);
        if (decorators != null) {
            for (int i = 0, n = decorators.size(); i < n; i++) {
                BubbleBackgroundDecorator d = decorators.get(i);
                if (d == null) continue;
                try {
                    hash = 31 * hash + d.getDecorationStateKey(cell, messageObject);
                } catch (Throwable ignored) {}
            }
        }
        return hash;
    }

    public static boolean isLightThemeSafe() {
        long now = SystemClock.uptimeMillis();
        if (now - lastThemeCheckMs < 500L) {
            return cachedLightTheme;
        }
        lastThemeCheckMs = now;
        try {
            cachedLightTheme = Theme.isLight();
        } catch (Throwable ignored) {
            cachedLightTheme = true;
        }
        return cachedLightTheme;
    }

    /** Pure-Java alpha scaler shared by bubble opacity modifiers and JVM tests. */
    public static int computeScaledAlpha(int originalAlpha, int opacityPercent) {
        int clampedOrig = Math.max(0, Math.min(255, originalAlpha));
        int clampedPct = Math.max(0, Math.min(100, opacityPercent));
        if (clampedPct >= 100) return clampedOrig;
        return Math.max(0, Math.min(255, Math.round(clampedOrig * (clampedPct / 100f))));
    }

    /** Pure-Java helper combining registered bubble opacity modifiers (minimum wins). */
    public static int resolveEffectiveBubbleOpacity(List<BubblePaintModifier> modifiers) {
        int result = 100;
        if (modifiers == null) return result;
        for (int i = 0, n = modifiers.size(); i < n; i++) {
            BubblePaintModifier m = modifiers.get(i);
            if (m == null) continue;
            try {
                int pct = m.resolveBubbleOpacityPercent();
                if (pct < result) {
                    result = Math.max(0, pct);
                }
            } catch (Throwable ignored) {}
        }
        return result;
    }

    /** Pure-Java perceptual luminance check deciding whether foreground text on a bubble should be light. */
    public static boolean isColorDarkForForeground(int argbColor) {
        int r = (argbColor >> 16) & 0xFF;
        int g = (argbColor >> 8) & 0xFF;
        int b = argbColor & 0xFF;
        double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return lum < 0.68;
    }

    /**
     * Draws Telegram's real {@code Theme.MessageDrawable} shell (true theme fill/gradient,
     * dynamic {@code bubbleRadius}, drop shadow, curved tail, {@link BubblePaintModifier} opacity,
     * and {@link BubbleBackgroundDecorator} overlays such as Deleted highlights) into
     * {@code drawableBounds}, restoring the shared drawable's bounds afterwards.
     *
     * <p>Does not require {@code ChatMessageCell#onMeasure} or {@code drawBackground*} to run,
     * keeping compact/breaker rows lightweight while sharing the exact native bubble surface.</p>
     */
    public static boolean drawNativeBubbleShell(
            View cell,
            Canvas canvas,
            Rect drawableBounds,
            boolean outgoing,
            boolean isTopNear,
            boolean isBottomNear,
            NativeShellResult outResult) {
        if (outResult != null) {
            outResult.reset();
        }
        if (cell == null || canvas == null || drawableBounds == null || drawableBounds.isEmpty()) {
            return false;
        }
        Drawable md = resolveNativeBubbleDrawable(cell, outgoing);
        if (md == null) {
            return false;
        }

        ensureMessageDrawableHook();

        int displayW = cell.getWidth();
        int displayH = cell.getResources() != null
                ? cell.getResources().getDisplayMetrics().heightPixels
                : Math.max(cell.getHeight(), 1920);
        if (cell.getParent() instanceof View) {
            View parent = (View) cell.getParent();
            if (parent.getWidth() > 0) displayW = parent.getWidth();
            if (parent.getHeight() > 0) displayH = parent.getHeight();
        }
        int topY = cell.getTop();

        if (savedShellBounds == null) {
            savedShellBounds = new Rect();
        }
        savedShellBounds.set(md.getBounds());

        BgDrawContext ctx = BG_CTX.get();
        boolean ownedCtx = !ctx.active;
        if (ownedCtx && !BG_DECORATORS.isEmpty()) {
            Object msgObj = getCellMessageObject(cell);
            boolean needDecor = false;
            for (int i = 0, n = BG_DECORATORS.size(); i < n; i++) {
                try {
                    if (BG_DECORATORS.get(i).shouldDecorate(cell, msgObj)) {
                        needDecor = true;
                        break;
                    }
                } catch (Throwable ignored) {}
            }
            if (needDecor) {
                ctx.active = true;
                ctx.cell = cell;
                ctx.msgObj = msgObj;
                ctx.canvas = canvas;
                ctx.needDecorate = true;
                ctx.needShape = false;
                ctx.drewDecor = false;
            }
        }

        ensureMdTransientFields(md.getClass());
        Field fFullBubble = cachedMdDrawFullBubbleField;
        Field fBotButtons = cachedMdBotButtonsBottomField;
        Field fOvRadius = cachedMdOverrideRadiusField;
        Field fOvColor = cachedMdOverrideColorField;

        boolean savedFullBubble = false;
        boolean hasSavedFullBubble = false;
        boolean savedBotButtons = false;
        boolean hasSavedBotButtons = false;
        int savedOvRadius = 0;
        boolean hasSavedOvRadius = false;
        Object savedOvColor = null;
        boolean hasSavedOvColor = false;

        boolean drew = false;
        boolean darkSurface = !isLightThemeSafe();
        try {
            // Seal singleton MessageDrawable against any transient state left by the previous cell
            if (fFullBubble != null) {
                savedFullBubble = fFullBubble.getBoolean(md);
                hasSavedFullBubble = true;
                if (savedFullBubble) fFullBubble.setBoolean(md, false);
            }
            if (fBotButtons != null) {
                savedBotButtons = fBotButtons.getBoolean(md);
                hasSavedBotButtons = true;
                if (savedBotButtons) fBotButtons.setBoolean(md, false);
            }
            if (fOvRadius != null) {
                savedOvRadius = fOvRadius.getInt(md);
                hasSavedOvRadius = true;
                if (savedOvRadius != 0) fOvRadius.setInt(md, 0);
            }
            if (fOvColor != null) {
                savedOvColor = fOvColor.get(md);
                hasSavedOvColor = true;
                if (savedOvColor != null) fOvColor.set(md, null);
            }

            invokeMessageDrawableSetTop(md, topY, displayW, displayH, isTopNear, isBottomNear);
            md.setBounds(drawableBounds);
            md.draw(canvas);
            drew = true;
            darkSurface = resolveDrawableDarkSurface(md, drawableBounds, darkSurface);
        } catch (Throwable ignored) {
            drew = false;
        } finally {
            try {
                if (hasSavedFullBubble && savedFullBubble) fFullBubble.setBoolean(md, true);
            } catch (Throwable ignored) {}
            try {
                if (hasSavedBotButtons && savedBotButtons) fBotButtons.setBoolean(md, true);
            } catch (Throwable ignored) {}
            try {
                if (hasSavedOvRadius && savedOvRadius != 0) fOvRadius.setInt(md, savedOvRadius);
            } catch (Throwable ignored) {}
            try {
                if (hasSavedOvColor && savedOvColor != null) fOvColor.set(md, savedOvColor);
            } catch (Throwable ignored) {}
            try {
                md.setBounds(savedShellBounds);
            } catch (Throwable ignored) {}
            if (ownedCtx && ctx.active) {
                ctx.reset();
            }
        }

        if (drew && outResult != null) {
            outResult.drawn = true;
            outResult.darkSurface = darkSurface;
            outResult.bounds.set(drawableBounds);
        }
        return drew;
    }

    public static int dp(Context ctx, float v) {
        return Math.round(dpf(ctx, v));
    }

    public static float dpf(Context ctx, float v) {
        float density = (ctx != null && ctx.getResources() != null)
                ? ctx.getResources().getDisplayMetrics().density
                : 2.5f;
        return v * density;
    }

    // -------------------------------------------------------------------------
    // Hook group 1: Theme.MessageDrawable#draw(Canvas, Paint)
    // -------------------------------------------------------------------------

    private static synchronized String ensureMessageDrawableHook() {
        if (mdHookAttempted) return mdHookSummary;
        mdHookAttempted = true;

        Class<?> mdCls = ClassLoad.getClass(ClassNames.MESSAGE_DRAWABLE, Utils.classLoader, false);
        if (mdCls == null) return null;

        String drawName = Obfuscate.getMethodName("MessageDrawable", "drawWithPaint");
        Method drawMethod = findInstanceMethod(mdCls, drawName, "draw", Canvas.class, Paint.class);
        if (drawMethod == null) {
            Logger.w("MessageBubblePipeline: MessageDrawable.draw(Canvas, Paint) not found on " + mdCls.getName());
            return null;
        }

        // Alpha field for LiquidGlass opacity scaling
        String alphaFieldName = Obfuscate.getFieldName("MessageDrawable", "alpha");
        Field alphaField = ReflectHelper.findFieldIfExists(mdCls, alphaFieldName);
        if (alphaField == null && !"alpha".equals(alphaFieldName)) {
            alphaField = ReflectHelper.findFieldIfExists(mdCls, "alpha");
        }
        if (alphaField != null && (Modifier.isStatic(alphaField.getModifiers()) || alphaField.getType() != int.class)) {
            alphaField = null;
        }
        if (alphaField != null) {
            alphaField.setAccessible(true);
        }

        // Path field + getPath() method for exact bubble Path extraction
        Field pathField = null;
        for (Field f : mdCls.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) && f.getType() == Path.class) {
                f.setAccessible(true);
                pathField = f;
                break;
            }
        }
        String getPathName = Obfuscate.getMethodName("MessageDrawable", "getPath");
        Method getPathMethod = getPathName != null
                ? ReflectHelper.findMethodExactIfExists(mdCls, getPathName)
                : null;
        if (getPathMethod == null || getPathMethod.getReturnType() != Path.class) {
            getPathMethod = ReflectHelper.findMethodExactIfExists(mdCls, "getPath");
            if (getPathMethod != null && getPathMethod.getReturnType() != Path.class) {
                getPathMethod = null;
            }
        }
        if (getPathMethod != null) {
            getPathMethod.setAccessible(true);
        }

        final Field fAlpha = alphaField;
        final Field fPath = pathField;
        final Method mGetPath = getPathMethod;
        final String EXTRA_ALPHA_GUARD = "mbp_alpha_guard";
        final String EXTRA_ORIG_BUBBLE_ALPHA = "mbp_orig_bubble_alpha";
        final String EXTRA_ORIG_PAINT_ALPHA = "mbp_orig_paint_alpha";

        drawMethod.setAccessible(true);
        try {
            HMethod.hookMethod(drawMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (PAINT_MODIFIERS.isEmpty() || Boolean.TRUE.equals(IN_BUBBLE_PAINT_DRAW.get())) {
                        return;
                    }
                    int opacity = resolveEffectiveBubbleOpacity(PAINT_MODIFIERS);
                    if (opacity >= 100) return;

                    boolean acquired = false;
                    Object target = param.thisObject;
                    if (target instanceof Drawable && fAlpha != null) {
                        try {
                            int origAlpha = fAlpha.getInt(target);
                            int scaled = computeScaledAlpha(origAlpha, opacity);
                            if (scaled != origAlpha) {
                                IN_BUBBLE_PAINT_DRAW.set(Boolean.TRUE);
                                acquired = true;
                                param.setObjectExtra(EXTRA_ALPHA_GUARD, Boolean.TRUE);
                                param.setObjectExtra(EXTRA_ORIG_BUBBLE_ALPHA, origAlpha);
                                ((Drawable) target).setAlpha(scaled);
                            }
                        } catch (Throwable ignored) {}
                    }
                    if (param.args != null && param.args.length > 1 && param.args[1] instanceof Paint) {
                        Paint paint = (Paint) param.args[1];
                        int origPaintAlpha = paint.getAlpha();
                        int scaledPaint = computeScaledAlpha(origPaintAlpha, opacity);
                        if (scaledPaint != origPaintAlpha) {
                            if (!acquired) {
                                IN_BUBBLE_PAINT_DRAW.set(Boolean.TRUE);
                                param.setObjectExtra(EXTRA_ALPHA_GUARD, Boolean.TRUE);
                            }
                            param.setObjectExtra(EXTRA_ORIG_PAINT_ALPHA, origPaintAlpha);
                            paint.setAlpha(scaledPaint);
                        }
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    // 1. Always restore alpha first
                    if (Boolean.TRUE.equals(param.getObjectExtra(EXTRA_ALPHA_GUARD))) {
                        try {
                            Object origBubble = param.getObjectExtra(EXTRA_ORIG_BUBBLE_ALPHA);
                            if (origBubble instanceof Integer && param.thisObject instanceof Drawable) {
                                ((Drawable) param.thisObject).setAlpha((Integer) origBubble);
                            }
                            Object origPaint = param.getObjectExtra(EXTRA_ORIG_PAINT_ALPHA);
                            if (origPaint instanceof Integer && param.args != null
                                    && param.args.length > 1 && param.args[1] instanceof Paint) {
                                ((Paint) param.args[1]).setAlpha((Integer) origPaint);
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            IN_BUBBLE_PAINT_DRAW.remove();
                        }
                    }

                    // 2. Dispatch exact bubble Path to decorators & shape listeners
                    BgDrawContext ctx = BG_CTX.get();
                    if (!ctx.active || ctx.cell == null || ctx.canvas == null) return;
                    if (param.args == null || param.args.length == 0 || param.args[0] != ctx.canvas) {
                        // Never paint into or capture Telegram's offscreen 9-patch Bitmap cache Canvas.
                        return;
                    }
                    boolean runDecor = ctx.needDecorate && !ctx.drewDecor;
                    boolean runShape = ctx.needShape;
                    if (!runDecor && !runShape) return;
                    if (mGetPath == null && fPath == null) return;

                    try {
                        if (!(param.thisObject instanceof Drawable)) return;
                        View cell = ctx.cell;
                        Rect b = ((Drawable) param.thisObject).getBounds();
                        Context androidCtx = cell.getContext();
                        int cw = cell.getWidth();
                        int ch = cell.getHeight();
                        if (cw <= 0 || ch <= 0 || b.width() < dp(androidCtx, 36f) || b.height() < dp(androidCtx, 18f)) {
                            return;
                        }
                        int tol = dp(androidCtx, 8f);
                        if (b.left < -tol || b.top < -tol || b.right > cw + tol || b.bottom > ch + tol) {
                            return;
                        }

                        // Always invoke getPath() FIRST: solid-color bubbles use the 9-patch fast path
                        // without refreshing MessageDrawable's shared cached `path` field.
                        Path path = null;
                        if (mGetPath != null) {
                            path = (Path) mGetPath.invoke(param.thisObject);
                        }
                        if ((path == null || path.isEmpty()) && fPath != null) {
                            path = (Path) fPath.get(param.thisObject);
                        }
                        if (path == null || path.isEmpty()) return;

                        BubbleSurface surface = ctx.surface;
                        path.computeBounds(surface.bounds, true);
                        if (surface.bounds.width() < dp(androidCtx, 32f)
                                || surface.bounds.height() < dp(androidCtx, 16f)) {
                            return;
                        }
                        if (surface.bounds.left < -tol || surface.bounds.top < -tol
                                || surface.bounds.right > cw + tol || surface.bounds.bottom > ch + tol) {
                            return;
                        }

                        surface.cell = cell;
                        surface.messageObject = ctx.msgObj;
                        surface.canvas = ctx.canvas;
                        surface.path = path;
                        surface.lightTheme = isLightThemeSafe();

                        // Deterministic order: background decorators draw first, shape listeners second
                        if (runDecor) {
                            for (int i = 0, n = BG_DECORATORS.size(); i < n; i++) {
                                BubbleBackgroundDecorator d = BG_DECORATORS.get(i);
                                try {
                                    if (d.shouldDecorate(cell, ctx.msgObj)) {
                                        d.onBubbleBackgroundDrawn(surface);
                                    }
                                } catch (Throwable ignored) {}
                            }
                            ctx.drewDecor = true;
                        }
                        if (runShape) {
                            for (int i = 0, n = SHAPE_LISTENERS.size(); i < n; i++) {
                                try {
                                    SHAPE_LISTENERS.get(i).onBubbleShapeCaptured(surface);
                                } catch (Throwable ignored) {}
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
            mdHookSummary = mdCls.getName() + "#" + drawMethod.getName()
                    + "(" + (fAlpha != null ? fAlpha.getName() : "noAlpha") + ")";
        } catch (Throwable t) {
            Logger.e(t);
            mdHookSummary = null;
        }
        return mdHookSummary;
    }

    // -------------------------------------------------------------------------
    // Hook group 2: ChatMessageCell#drawBackground*
    // -------------------------------------------------------------------------

    private static synchronized boolean ensureBackgroundDrawHooks() {
        if (bgDrawHookInstalled) return true;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return false;
        ensureGetMsgObjMethod(cellCls);

        Set<String> bgNames = getBgDrawMethodNames();
        BaseMethodHook voidHook = createBackgroundDrawHook(false);
        BaseMethodHook boolHook = createBackgroundDrawHook(true);

        int hooked = 0;
        for (Class<?> c = cellCls; c != null && c != View.class && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isAbstract(mod) || m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                if (!bgNames.contains(m.getName())) continue;
                Class<?> ret = m.getReturnType();
                if (ret != void.class && ret != boolean.class) continue;
                if (findCanvasArgIndex(m.getParameterTypes()) < 0) continue;
                try {
                    HMethod.hookMethod(m, ret == boolean.class ? boolHook : voidHook);
                    hooked++;
                } catch (Throwable ignored) {}
            }
        }
        bgDrawHookInstalled = hooked > 0;
        return bgDrawHookInstalled;
    }

    private static BaseMethodHook createBackgroundDrawHook(final boolean returnsBoolean) {
        final String EXTRA_BG_OWNED = "mbp_bg_owned";
        final String EXTRA_BG_INTERCEPTOR = "mbp_bg_interceptor";
        final String EXTRA_ORIG_CANVAS = "mbp_bg_orig_canvas";
        final String EXTRA_CANVAS_IDX = "mbp_bg_canvas_idx";
        final String EXTRA_INSIDE_ON_DRAW = "mbp_bg_inside_ondraw";

        return new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof View)) return;
                int cIdx = findCanvasArgIndex(param.args);
                if (cIdx < 0) return;

                View cell = (View) param.thisObject;
                boolean insideOnDraw = CELL_ON_DRAW_DEPTH.get()[0] > 0;

                // Step 1: Render interceptors run FIRST (may skip or redirect Canvas to bgNode)
                if (!RENDER_INTERCEPTORS.isEmpty()) {
                    Canvas[] holder = new Canvas[]{(Canvas) param.args[cIdx]};
                    for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                        CellRenderInterceptor ic = RENDER_INTERCEPTORS.get(i);
                        int action;
                        try {
                            action = ic.onBeforeBackgroundDraw(cell, holder, insideOnDraw, returnsBoolean);
                        } catch (Throwable ignored) {
                            continue;
                        }
                        if (action == BG_SKIP) {
                            param.setResult(returnsBoolean ? Boolean.FALSE : null);
                            return;
                        }
                        if (action == BG_REDIRECTED) {
                            param.setObjectExtra(EXTRA_BG_INTERCEPTOR, ic);
                            param.setObjectExtra(EXTRA_INSIDE_ON_DRAW, insideOnDraw);
                            if (holder[0] != null && holder[0] != param.args[cIdx]) {
                                param.setObjectExtra(EXTRA_ORIG_CANVAS, param.args[cIdx]);
                                param.setObjectExtra(EXTRA_CANVAS_IDX, cIdx);
                                param.args[cIdx] = holder[0];
                            }
                            break;
                        }
                    }
                }

                // Step 2: Arm BubbleSurface against the FINAL Canvas (after any Blur redirect)
                BgDrawContext ctx = BG_CTX.get();
                if (ctx.active) return;
                if (BG_DECORATORS.isEmpty() && SHAPE_LISTENERS.isEmpty()) return;

                Object msgObj = null;
                boolean needDecor = false;
                if (!BG_DECORATORS.isEmpty()) {
                    msgObj = getCellMessageObject(cell);
                    for (int i = 0, n = BG_DECORATORS.size(); i < n; i++) {
                        try {
                            if (BG_DECORATORS.get(i).shouldDecorate(cell, msgObj)) {
                                needDecor = true;
                                break;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
                boolean needShape = false;
                if (!SHAPE_LISTENERS.isEmpty()) {
                    for (int i = 0, n = SHAPE_LISTENERS.size(); i < n; i++) {
                        try {
                            if (SHAPE_LISTENERS.get(i).wantsShapeCapture(cell)) {
                                needShape = true;
                                break;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
                if (!needDecor && !needShape) return;

                if (msgObj == null) {
                    msgObj = getCellMessageObject(cell);
                }
                ctx.active = true;
                ctx.cell = cell;
                ctx.msgObj = msgObj;
                ctx.canvas = (Canvas) param.args[cIdx];
                ctx.needDecorate = needDecor;
                ctx.needShape = needShape;
                ctx.drewDecor = false;
                param.setObjectExtra(EXTRA_BG_OWNED, Boolean.TRUE);
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(param.getObjectExtra(EXTRA_BG_OWNED))) {
                    BG_CTX.get().reset();
                }
                CellRenderInterceptor ic = (CellRenderInterceptor) param.getObjectExtra(EXTRA_BG_INTERCEPTOR);
                if (ic != null) {
                    Object origCanvas = param.getObjectExtra(EXTRA_ORIG_CANVAS);
                    Object idxObj = param.getObjectExtra(EXTRA_CANVAS_IDX);
                    if (origCanvas != null && idxObj instanceof Integer) {
                        int idx = (Integer) idxObj;
                        if (param.args != null && idx >= 0 && idx < param.args.length) {
                            param.args[idx] = origCanvas;
                        }
                    }
                    boolean insideOnDraw = Boolean.TRUE.equals(param.getObjectExtra(EXTRA_INSIDE_ON_DRAW));
                    boolean returnedTrue = returnsBoolean && Boolean.TRUE.equals(param.getResult());
                    try {
                        ic.onAfterBackgroundDraw((View) param.thisObject, insideOnDraw, returnedTrue);
                    } catch (Throwable ignored) {}
                }
            }
        };
    }

    // -------------------------------------------------------------------------
    // Hook group 3: ChatMessageCell#onMeasure (with early beforeMethod short-circuit)
    // -------------------------------------------------------------------------

    private static synchronized void ensureMeasureHook() {
        if (measureHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;
        Method onMeasure = ReflectHelper.findMethodInHierarchy(cellCls, "onMeasure", int.class, int.class);
        if (onMeasure == null) return;

        final String EXTRA_FALLBACK_H = "mbp_measure_fallback_h";
        try {
            HMethod.hookMethod(onMeasure, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof View)) return;
                    View cell = (View) param.thisObject;
                    LIVE_CELLS.put(cell, Boolean.TRUE);
                    if (RENDER_INTERCEPTORS.isEmpty() || param.args == null || param.args.length < 2) {
                        return;
                    }
                    int wSpec = (Integer) param.args[0];
                    int hSpec = (Integer) param.args[1];
                    for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                        int targetH;
                        try {
                            targetH = RENDER_INTERCEPTORS.get(i).onBeforeMeasure(cell, wSpec, hSpec);
                        } catch (Throwable ignored) {
                            continue;
                        }
                        if (targetH >= 0) {
                            int w = View.MeasureSpec.getSize(wSpec);
                            if (w > 0 && invokeSetMeasuredDimension(cell, w, targetH)) {
                                // Short-circuit Telegram's heavy ChatMessageCell#onMeasure completely
                                param.setResult(null);
                                return;
                            }
                            param.setObjectExtra(EXTRA_FALLBACK_H, targetH);
                            return;
                        }
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    Object fallback = param.getObjectExtra(EXTRA_FALLBACK_H);
                    if (fallback instanceof Integer && param.thisObject instanceof View) {
                        View cell = (View) param.thisObject;
                        invokeSetMeasuredDimension(cell, cell.getMeasuredWidth(), (Integer) fallback);
                    }
                }
            });
            measureHookInstalled = true;
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Hook group 4: ChatMessageCell#onDraw
    // -------------------------------------------------------------------------

    private static synchronized void ensureOnDrawHook() {
        if (onDrawHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;
        Method onDraw = ReflectHelper.findMethodInHierarchy(cellCls, "onDraw", Canvas.class);
        if (onDraw == null) return;

        final String EXTRA_ENTERED = "mbp_entered_ondraw";
        final String EXTRA_ORIG_CANVAS = "mbp_ondraw_orig_canvas";

        try {
            HMethod.hookMethod(onDraw, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof View)) return;
                    View cell = (View) param.thisObject;
                    Canvas origCanvas = (param.args != null && param.args.length > 0 && param.args[0] instanceof Canvas)
                            ? (Canvas) param.args[0] : null;

                    if (!RENDER_INTERCEPTORS.isEmpty()) {
                        Canvas[] holder = new Canvas[]{origCanvas};
                        for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                            boolean skip;
                            try {
                                skip = RENDER_INTERCEPTORS.get(i).onBeforeDraw(cell, holder);
                            } catch (Throwable ignored) {
                                continue;
                            }
                            if (skip) {
                                // Do NOT increment depth: ModernXposed skips afterMethod on early return
                                param.setResult(null);
                                return;
                            }
                            if (holder[0] != origCanvas && param.args != null && param.args.length > 0) {
                                param.setObjectExtra(EXTRA_ORIG_CANVAS, origCanvas);
                                param.args[0] = holder[0];
                                break;
                            }
                        }
                    }

                    param.setObjectExtra(EXTRA_ENTERED, Boolean.TRUE);
                    CELL_ON_DRAW_DEPTH.get()[0]++;
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(param.getObjectExtra(EXTRA_ENTERED))) {
                        int[] depth = CELL_ON_DRAW_DEPTH.get();
                        if (depth[0] > 0) depth[0]--;
                    }
                    if (!(param.thisObject instanceof View)) return;
                    View cell = (View) param.thisObject;

                    Canvas origCanvas = (Canvas) param.getObjectExtra(EXTRA_ORIG_CANVAS);
                    if (origCanvas != null && param.args != null && param.args.length > 0) {
                        param.args[0] = origCanvas;
                    }
                    Canvas activeCanvas = origCanvas != null
                            ? origCanvas
                            : ((param.args != null && param.args.length > 0 && param.args[0] instanceof Canvas)
                                ? (Canvas) param.args[0] : null);

                    for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                        try {
                            RENDER_INTERCEPTORS.get(i).onAfterDraw(cell, activeCanvas);
                        } catch (Throwable ignored) {}
                    }

                    // Fallback overlay dispatch when this client has no ChatMessageCell#drawOverlays
                    if (!clientHasDrawOverlays && activeCanvas != null && !OVERLAY_DECORATORS.isEmpty()) {
                        if (!isOverlaysSuppressed(cell)) {
                            for (int i = 0, n = OVERLAY_DECORATORS.size(); i < n; i++) {
                                try {
                                    OVERLAY_DECORATORS.get(i).onDrawOverlays(cell, activeCanvas);
                                } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            });
            onDrawHookInstalled = true;
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Hook group 5: ChatMessageCell#drawOverlays
    // -------------------------------------------------------------------------

    private static synchronized void ensureOverlaysHook() {
        if (overlaysHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;

        String drawOverlaysName = getDrawOverlaysName();
        boolean hasExact = drawOverlaysName != null
                && ReflectHelper.findMethodExactIfExists(cellCls, drawOverlaysName, Canvas.class) != null;
        clientHasDrawOverlays = hasExact;
        if (drawOverlaysName == null) {
            overlaysHookInstalled = true;
            return;
        }

        try {
            XposedCompat.hookAllMethods(cellCls, drawOverlaysName, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof View)) return;
                    if (isOverlaysSuppressed((View) param.thisObject)) {
                        param.setResult(null);
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (OVERLAY_DECORATORS.isEmpty()) return;
                    if (!(param.thisObject instanceof View)) return;
                    if (param.args == null || param.args.length != 1 || !(param.args[0] instanceof Canvas)) {
                        return;
                    }
                    View cell = (View) param.thisObject;
                    if (isOverlaysSuppressed(cell)) return;
                    Canvas canvas = (Canvas) param.args[0];
                    for (int i = 0, n = OVERLAY_DECORATORS.size(); i < n; i++) {
                        try {
                            OVERLAY_DECORATORS.get(i).onDrawOverlays(cell, canvas);
                        } catch (Throwable ignored) {}
                    }
                }
            });
            overlaysHookInstalled = true;
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isOverlaysSuppressed(View cell) {
        for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
            try {
                if (RENDER_INTERCEPTORS.get(i).shouldSuppressOverlays(cell)) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Hook group 6: External Canvas draws (non-bgDraw methods called by parent)
    // -------------------------------------------------------------------------

    private static synchronized void ensureExternalDrawHooks() {
        if (externalDrawHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;

        Set<String> bgNames = getBgDrawMethodNames();
        String drawOverlaysName = getDrawOverlaysName();

        BaseMethodHook voidHook = createExternalDrawHook(false);
        BaseMethodHook boolHook = createExternalDrawHook(true);

        for (Class<?> c = cellCls; c != null && c != View.class && c != android.view.ViewGroup.class && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isAbstract(mod) || m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                String name = m.getName();
                if ("onDraw".equals(name) || "draw".equals(name) || "dispatchDraw".equals(name)) {
                    continue;
                }
                if (bgNames.contains(name)) continue;
                if (drawOverlaysName != null && drawOverlaysName.equals(name)) continue;
                Class<?> ret = m.getReturnType();
                if (ret != void.class && ret != boolean.class) continue;
                if (findCanvasArgIndex(m.getParameterTypes()) < 0) continue;
                try {
                    HMethod.hookMethod(m, ret == boolean.class ? boolHook : voidHook);
                } catch (Throwable ignored) {}
            }
        }
        externalDrawHookInstalled = true;
    }

    private static BaseMethodHook createExternalDrawHook(final boolean returnsBoolean) {
        return new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (CELL_ON_DRAW_DEPTH.get()[0] > 0 || RENDER_INTERCEPTORS.isEmpty()) return;
                if (!(param.thisObject instanceof View)) return;
                View cell = (View) param.thisObject;
                for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                    try {
                        if (RENDER_INTERCEPTORS.get(i).shouldSuppressExternalDraw(cell)) {
                            param.setResult(returnsBoolean ? Boolean.FALSE : null);
                            return;
                        }
                    } catch (Throwable ignored) {}
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (CELL_ON_DRAW_DEPTH.get()[0] > 0 || RENDER_INTERCEPTORS.isEmpty()) return;
                if (!(param.thisObject instanceof View)) return;
                View cell = (View) param.thisObject;
                for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                    try {
                        RENDER_INTERCEPTORS.get(i).onAfterExternalDraw(cell);
                    } catch (Throwable ignored) {}
                }
            }
        };
    }

    // -------------------------------------------------------------------------
    // Hook group 7: Background bounds & floating avatar suppression
    // -------------------------------------------------------------------------

    private static synchronized void ensureBackgroundBoundsHooks() {
        if (boundsHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;

        hookBoundMethod(cellCls, "getBackgroundDrawableTop", BOUND_TOP, true);
        hookBoundMethod(cellCls, "getBackgroundDrawableBottom", BOUND_BOTTOM, true);
        hookBoundMethod(cellCls, "getBackgroundHeight", BOUND_HEIGHT, true);
        hookBoundMethod(cellCls, "getLayoutHeight", BOUND_LAYOUT_HEIGHT, false);

        Method getAvatar = ensureGetAvatarImageMethod(cellCls);
        if (getAvatar != null) {
            try {
                HMethod.hookMethod(getAvatar, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (CELL_ON_DRAW_DEPTH.get()[0] > 0 || RENDER_INTERCEPTORS.isEmpty()) return;
                        if (!(param.thisObject instanceof View)) return;
                        View cell = (View) param.thisObject;
                        for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                            try {
                                if (RENDER_INTERCEPTORS.get(i).shouldSuppressAvatarImage(cell)) {
                                    param.setResult(null);
                                    return;
                                }
                            } catch (Throwable ignored) {}
                        }
                    }
                });
            } catch (Throwable ignored) {}
        }
        boundsHookInstalled = true;
    }

    private static void hookBoundMethod(Class<?> cellCls, String name, final int kind, final boolean externalOnly) {
        Method m = ReflectHelper.findMethodExactIfExists(cellCls, name);
        if (m == null || m.getReturnType() != int.class) return;
        try {
            HMethod.hookMethod(m, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (externalOnly && CELL_ON_DRAW_DEPTH.get()[0] > 0) return;
                    if (RENDER_INTERCEPTORS.isEmpty() || !(param.thisObject instanceof View)) return;
                    View cell = (View) param.thisObject;
                    for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                        try {
                            int v = RENDER_INTERCEPTORS.get(i).overrideBackgroundBound(cell, kind);
                            if (v != BOUND_PASSTHROUGH) {
                                param.setResult(v);
                                return;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    // -------------------------------------------------------------------------
    // Hook group 8: ChatMessageCell#onTouchEvent
    // -------------------------------------------------------------------------

    private static synchronized void ensureTouchHook() {
        if (touchHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;
        Method onTouch = ReflectHelper.findMethodInHierarchy(cellCls, "onTouchEvent", MotionEvent.class);
        if (onTouch == null) return;

        try {
            HMethod.hookMethod(onTouch, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (RENDER_INTERCEPTORS.isEmpty() || !(param.thisObject instanceof View)) return;
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof MotionEvent)) {
                        return;
                    }
                    View cell = (View) param.thisObject;
                    MotionEvent ev = (MotionEvent) param.args[0];
                    for (int i = 0, n = RENDER_INTERCEPTORS.size(); i < n; i++) {
                        try {
                            Boolean handled = RENDER_INTERCEPTORS.get(i).onTouchEvent(cell, ev);
                            if (handled != null) {
                                param.setResult(handled);
                                return;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });
            touchHookInstalled = true;
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Hook group 9: ChatMessageCell#setMessageObject (bind & recycle observer)
    // -------------------------------------------------------------------------

    private static synchronized void ensureSetMessageObjectHook() {
        if (bindHookInstalled) return;
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
        if (cellCls == null || msgObjCls == null) return;

        List<Method> publicMatches = new ArrayList<>();
        List<Method> anyMatches = new ArrayList<>();
        for (Method m : cellCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] pts = m.getParameterTypes();
            if ((pts.length == 5 || pts.length == 6)
                    && pts[0] == msgObjCls
                    && pts[2] == boolean.class
                    && pts[3] == boolean.class
                    && pts[4] == boolean.class
                    && (pts.length == 5 || pts[5] == boolean.class)) {
                m.setAccessible(true);
                anyMatches.add(m);
                if (Modifier.isPublic(m.getModifiers())) {
                    publicMatches.add(m);
                }
            }
        }
        List<Method> targets = !publicMatches.isEmpty() ? publicMatches : anyMatches;
        if (targets.isEmpty()) return;

        BaseMethodHook hook = new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof View)) return;
                View cell = (View) param.thisObject;
                LIVE_CELLS.put(cell, Boolean.TRUE);
                if (param.method instanceof Method && param.args != null) {
                    Method bound = (Method) param.method;
                    bound.setAccessible(true);
                    LAST_BIND_METHOD.put(cell, bound);
                    LAST_BIND_ARGS.put(cell, param.args.clone());
                }
                if (BIND_OBSERVERS.isEmpty() || param.args == null || param.args.length == 0) return;
                Object msgObj = param.args[0];
                for (int i = 0, n = BIND_OBSERVERS.size(); i < n; i++) {
                    try {
                        BIND_OBSERVERS.get(i).onMessageBound(cell, msgObj);
                    } catch (Throwable ignored) {}
                }
            }
        };
        for (Method m : targets) {
            try {
                HMethod.hookMethod(m, hook);
            } catch (Throwable ignored) {}
        }
        bindHookInstalled = true;
    }

    // -------------------------------------------------------------------------
    // Internal reflection helpers
    // -------------------------------------------------------------------------

    private static Method ensureGetMsgObjMethod(Class<?> cellCls) {
        if (getMsgObjScanned) return cachedGetMsgObjMethod;
        getMsgObjScanned = true;
        String mapped = Obfuscate.getMethodName("ChatMessageCell", "getMessageObject");
        Method m = ReflectHelper.findMethodInHierarchy(cellCls, mapped);
        if (m == null && !"getMessageObject".equals(mapped)) {
            m = ReflectHelper.findMethodInHierarchy(cellCls, "getMessageObject");
        }
        if (m != null) {
            m.setAccessible(true);
            cachedGetMsgObjMethod = m;
        }
        return cachedGetMsgObjMethod;
    }

    private static boolean invokeSetMeasuredDimension(View cell, int w, int h) {
        if (!setMeasuredScanned) {
            setMeasuredScanned = true;
            Method m = ReflectHelper.findMethodInHierarchy(View.class, "setMeasuredDimension", int.class, int.class);
            if (m != null) {
                m.setAccessible(true);
                cachedSetMeasuredDimension = m;
            }
        }
        Method m = cachedSetMeasuredDimension;
        if (m == null) return false;
        try {
            m.invoke(cell, w, h);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Set<String> getBgDrawMethodNames() {
        Set<String> names = cachedBgDrawNames;
        if (names != null) return names;
        Set<String> built = new HashSet<>();
        String mappedBg = Obfuscate.getMethodName("ChatMessageCell", "bgDrawMethods");
        if (mappedBg != null && !mappedBg.isEmpty() && !"bgDrawMethods".equals(mappedBg)) {
            for (String part : mappedBg.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) built.add(trimmed);
            }
        }
        built.add("drawBackgroundInternal");
        built.add("drawBackgroundInParent");
        built.add("drawBackground");
        cachedBgDrawNames = built;
        return built;
    }

    private static String getDrawOverlaysName() {
        if (drawOverlaysNameScanned) return cachedDrawOverlaysName;
        drawOverlaysNameScanned = true;
        cachedDrawOverlaysName = Obfuscate.getMethodName("ChatMessageCell", "drawOverlays");
        return cachedDrawOverlaysName;
    }

    private static int findCanvasArgIndex(Object[] args) {
        if (args == null) return -1;
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof Canvas) return i;
        }
        return -1;
    }

    private static int findCanvasArgIndex(Class<?>[] paramTypes) {
        if (paramTypes == null) return -1;
        for (int i = 0; i < paramTypes.length; i++) {
            if (paramTypes[i] == Canvas.class) return i;
        }
        return -1;
    }

    private static Drawable resolveNativeBubbleDrawable(View cell, boolean outgoing) {
        String key = outgoing ? "drawableMsgOut" : "drawableMsgIn";
        // 1. Prefer ChatMessageCell#getThemedDrawable(String) so per-chat custom themes apply
        Method cellGetter = ensureCellGetThemedDrawable(cell.getClass());
        if (cellGetter != null) {
            try {
                Object d = cellGetter.invoke(cell, key);
                if (d instanceof Drawable) {
                    return (Drawable) d;
                }
            } catch (Throwable ignored) {}
        }
        // 2. Fallback to Theme.getThemeDrawable(String)
        Method themeGetter = ensureThemeGetDrawable();
        if (themeGetter != null) {
            try {
                Object d = themeGetter.invoke(null, key);
                if (d instanceof Drawable) {
                    return (Drawable) d;
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static Method ensureCellGetThemedDrawable(Class<?> cellCls) {
        if (cellGetThemedDrawableScanned) return cachedCellGetThemedDrawable;
        cellGetThemedDrawableScanned = true;
        Method named = ReflectHelper.findMethodInHierarchy(cellCls, "getThemedDrawable", String.class);
        if (named != null && !Modifier.isStatic(named.getModifiers())
                && Drawable.class.isAssignableFrom(named.getReturnType())) {
            named.setAccessible(true);
            cachedCellGetThemedDrawable = named;
            return named;
        }
        for (Class<?> c = cellCls; c != null && c != View.class && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isAbstract(mod) || m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                Class<?>[] pts = m.getParameterTypes();
                if (pts.length == 1 && pts[0] == String.class && m.getReturnType() == Drawable.class) {
                    m.setAccessible(true);
                    cachedCellGetThemedDrawable = m;
                    return m;
                }
            }
        }
        return null;
    }

    private static Method ensureThemeGetDrawable() {
        if (themeGetDrawableScanned) return cachedThemeGetDrawable;
        themeGetDrawableScanned = true;
        Class<?> themeCls = ClassLoad.getClass(ClassNames.THEME, Utils.classLoader, false);
        if (themeCls == null) return null;
        Method named = ReflectHelper.findMethodExactIfExists(themeCls, "getThemeDrawable", String.class);
        if (named != null && Modifier.isStatic(named.getModifiers())
                && Drawable.class.isAssignableFrom(named.getReturnType())) {
            named.setAccessible(true);
            cachedThemeGetDrawable = named;
            return named;
        }
        for (Method m : themeCls.getDeclaredMethods()) {
            int mod = m.getModifiers();
            if (!Modifier.isStatic(mod) || Modifier.isAbstract(mod) || m.isSynthetic() || m.isBridge()) {
                continue;
            }
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 1 && pts[0] == String.class && m.getReturnType() == Drawable.class) {
                m.setAccessible(true);
                cachedThemeGetDrawable = m;
                return m;
            }
        }
        return null;
    }

    private static void invokeMessageDrawableSetTop(
            Drawable md, int topY, int displayW, int displayH, boolean isTopNear, boolean isBottomNear) {
        if (!mdSetTopScanned) {
            mdSetTopScanned = true;
            Class<?> mdCls = md.getClass();
            for (Method m : mdCls.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isAbstract(mod) || m.getReturnType() != void.class) {
                    continue;
                }
                Class<?>[] pts = m.getParameterTypes();
                if (pts.length == 8
                        && pts[0] == int.class && pts[1] == int.class && pts[2] == int.class
                        && pts[3] == int.class && pts[4] == int.class && pts[5] == int.class
                        && pts[6] == boolean.class && pts[7] == boolean.class) {
                    m.setAccessible(true);
                    cachedMdSetTop8 = m;
                } else if (pts.length == 5
                        && pts[0] == int.class && pts[1] == int.class && pts[2] == int.class
                        && pts[3] == boolean.class && pts[4] == boolean.class) {
                    m.setAccessible(true);
                    cachedMdSetTop5 = m;
                }
            }
        }
        try {
            if (cachedMdSetTop8 != null) {
                cachedMdSetTop8.invoke(md, topY, displayW, displayH, displayH, 0, 0, isTopNear, isBottomNear);
            } else if (cachedMdSetTop5 != null) {
                cachedMdSetTop5.invoke(md, topY, displayW, displayH, isTopNear, isBottomNear);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean resolveDrawableDarkSurface(Drawable md, Rect bounds, boolean fallbackDark) {
        Paint p = getMessageDrawablePaint(md);
        if (p == null) return fallbackDark;
        try {
            Shader shader = p.getShader();
            if (shader == null) {
                int c = p.getColor();
                return Color.alpha(c) >= 32 ? isColorDarkForForeground(c) : fallbackDark;
            }
            if (shaderSampleBitmap == null) {
                shaderSampleBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                shaderSampleCanvas = new Canvas(shaderSampleBitmap);
                shaderSamplePaint = new Paint();
            }
            shaderSampleCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            shaderSamplePaint.setShader(shader);
            shaderSamplePaint.setColor(Color.WHITE);
            shaderSamplePaint.setAlpha(255);
            int cx = bounds.centerX();
            int cy = bounds.centerY();
            int save = shaderSampleCanvas.save();
            shaderSampleCanvas.translate(-cx, -cy);
            shaderSampleCanvas.drawRect(cx, cy, cx + 1, cy + 1, shaderSamplePaint);
            shaderSampleCanvas.restoreToCount(save);
            shaderSamplePaint.setShader(null);

            int sampled = shaderSampleBitmap.getPixel(0, 0);
            return Color.alpha(sampled) >= 32 ? isColorDarkForForeground(sampled) : fallbackDark;
        } catch (Throwable ignored) {
            return fallbackDark;
        }
    }

    private static Paint getMessageDrawablePaint(Drawable md) {
        if (!mdPaintFieldScanned) {
            mdPaintFieldScanned = true;
            Class<?> mdCls = md.getClass();
            Field named = ReflectHelper.findFieldIfExists(mdCls, "paint");
            if (named != null && !Modifier.isStatic(named.getModifiers()) && named.getType() == Paint.class) {
                named.setAccessible(true);
                cachedMdPaintField = named;
            } else {
                Field firstAny = null;
                for (Field f : mdCls.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType() != Paint.class) continue;
                    f.setAccessible(true);
                    if (firstAny == null) firstAny = f;
                    if (Modifier.isPublic(f.getModifiers())) {
                        cachedMdPaintField = f;
                        break;
                    }
                }
                if (cachedMdPaintField == null) {
                    cachedMdPaintField = firstAny;
                }
            }
        }
        Field f = cachedMdPaintField;
        if (f == null) return null;
        try {
            Object val = f.get(md);
            return val instanceof Paint ? (Paint) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method ensureGetAvatarImageMethod(Class<?> cellCls) {
        if (getAvatarImageScanned) return cachedGetAvatarImageMethod;
        getAvatarImageScanned = true;
        String mapped = Obfuscate.getMethodName("ChatMessageCell", "getAvatarImage");
        Method m = ReflectHelper.findMethodInHierarchy(cellCls, mapped);
        if (m == null && !"getAvatarImage".equals(mapped)) {
            m = ReflectHelper.findMethodInHierarchy(cellCls, "getAvatarImage");
        }
        if (m != null && !Modifier.isStatic(m.getModifiers())) {
            m.setAccessible(true);
            cachedGetAvatarImageMethod = m;
        }
        return cachedGetAvatarImageMethod;
    }

    private static void ensureMdTransientFields(Class<?> mdCls) {
        if (mdTransientFieldsScanned) return;
        mdTransientFieldsScanned = true;
        cachedMdDrawFullBubbleField = findMutableInstanceField(
                mdCls, "MessageDrawable", "drawFullBubble", boolean.class);
        cachedMdBotButtonsBottomField = findMutableInstanceField(
                mdCls, "MessageDrawable", "botButtonsBottom", boolean.class);
        cachedMdOverrideRadiusField = findMutableInstanceField(
                mdCls, "MessageDrawable", "overrideRoundRadius", int.class);
        cachedMdOverrideColorField = findMutableInstanceField(
                mdCls, "MessageDrawable", "overrideColor", Integer.class);
        if (cachedMdOverrideColorField == null) {
            // Fallback: single non-static Integer field on MessageDrawable
            Field single = null;
            int count = 0;
            for (Field f : mdCls.getDeclaredFields()) {
                int mod = f.getModifiers();
                if (!Modifier.isStatic(mod) && !Modifier.isFinal(mod) && f.getType() == Integer.class) {
                    single = f;
                    count++;
                }
            }
            if (count == 1 && single != null) {
                single.setAccessible(true);
                cachedMdOverrideColorField = single;
            }
        }
    }

    private static Field findMutableInstanceField(
            Class<?> cls, String ownerKey, String fieldKey, Class<?> expectedType) {
        String mapped = Obfuscate.getFieldName(ownerKey, fieldKey);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && !fieldKey.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, fieldKey);
        }
        if (f != null) {
            int mod = f.getModifiers();
            if (!Modifier.isStatic(mod) && !Modifier.isFinal(mod) && f.getType() == expectedType) {
                f.setAccessible(true);
                return f;
            }
        }
        return null;
    }

    private static Method findInstanceMethod(Class<?> cls, String resolvedName, String fallbackName, Class<?>... params) {
        if (cls == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(cls, resolvedName, (Object[]) params);
        if (m == null && !fallbackName.equals(resolvedName)) {
            m = ReflectHelper.findMethodExactIfExists(cls, fallbackName, (Object[]) params);
        }
        return (m != null && !Modifier.isStatic(m.getModifiers())) ? m : null;
    }
}
