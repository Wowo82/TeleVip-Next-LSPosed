package com.magiii.televipnext.features.messages;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

/**
 * Draws a subtle translucent fill tint and crisp clipped native-path stroke outline in the active
 * Deleted Messages badge color directly onto {@code FLAG_DELETED} message bubbles across both
 * unobfuscated and full-R8 Telegram clients.
 */
final class DeletedBubbleHighlighter {

    private static final String EXTRA_OWNED = "televip_del_hl_owned";

    private static volatile boolean initialized;
    private static volatile Method cachedGetMsgObjMethod;

    private static final ThreadLocal<View> ACTIVE_CELL = new ThreadLocal<>();
    private static final ThreadLocal<Canvas> ACTIVE_CANVAS = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> DREW_THIS_PASS = new ThreadLocal<>();

    private static final Paint FILL_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint STROKE_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF TMP_BOUNDS = new RectF();

    static {
        FILL_PAINT.setStyle(Paint.Style.FILL);
        STROKE_PAINT.setStyle(Paint.Style.STROKE);
        STROKE_PAINT.setStrokeJoin(Paint.Join.ROUND);
        STROKE_PAINT.setStrokeCap(Paint.Cap.ROUND);
    }

    private DeletedBubbleHighlighter() {}

    static void init() {
        if (initialized) return;
        initialized = true;

        try {
            Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
            if (cellCls == null) return;

            resolveCellGetMessageObject(cellCls);
            if (cachedGetMsgObjMethod == null) return;

            if (!hookMessageDrawable()) return;
            hookCellBgDrawMethods(cellCls);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void resolveCellGetMessageObject(Class<?> cellCls) {
        String mapped = Obfuscate.getMethodName("ChatMessageCell", "getMessageObject");
        Method m = ReflectHelper.findMethodInHierarchy(cellCls, mapped);
        if (m == null && !"getMessageObject".equals(mapped)) {
            m = ReflectHelper.findMethodInHierarchy(cellCls, "getMessageObject");
        }
        if (m != null) {
            m.setAccessible(true);
            cachedGetMsgObjMethod = m;
        }
    }

    private static void hookCellBgDrawMethods(Class<?> cellCls) {
        Set<String> bgNames = new HashSet<>();
        String mappedBg = Obfuscate.getMethodName("ChatMessageCell", "bgDrawMethods");
        if (mappedBg != null && !mappedBg.isEmpty() && !"bgDrawMethods".equals(mappedBg)) {
            for (String part : mappedBg.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) bgNames.add(trimmed);
            }
        }
        bgNames.add("drawBackgroundInternal");
        bgNames.add("drawBackgroundInParent");
        bgNames.add("drawBackground");

        BaseMethodHook bgHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!DeletedMessagesConfig.isHighlightBubble()) return;
                if (!(param.thisObject instanceof View)) return;
                if (ACTIVE_CELL.get() != null) return;

                View cell = (View) param.thisObject;
                if (!isCellDeleted(cell)) return;

                int cIdx = findCanvasArgIndex(param.args);
                if (cIdx < 0) return;

                ACTIVE_CELL.set(cell);
                ACTIVE_CANVAS.set((Canvas) param.args[cIdx]);
                DREW_THIS_PASS.set(Boolean.FALSE);
                param.setObjectExtra(EXTRA_OWNED, Boolean.TRUE);
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(param.getObjectExtra(EXTRA_OWNED))) {
                    ACTIVE_CELL.remove();
                    ACTIVE_CANVAS.remove();
                    DREW_THIS_PASS.remove();
                }
            }
        };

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
                    HMethod.hookMethod(m, bgHook);
                } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean hookMessageDrawable() {
        Class<?> mdCls = ClassLoad.getClass(ClassNames.MESSAGE_DRAWABLE, Utils.classLoader, false);
        if (mdCls == null) return false;

        String drawName = Obfuscate.getMethodName("MessageDrawable", "drawWithPaint");
        Method drawMethod = drawName != null
                ? ReflectHelper.findMethodExactIfExists(mdCls, drawName, Canvas.class, Paint.class)
                : null;
        if (drawMethod == null && !"draw".equals(drawName)) {
            drawMethod = ReflectHelper.findMethodExactIfExists(mdCls, "draw", Canvas.class, Paint.class);
        }
        if (drawMethod == null) return false;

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
        if (getPathMethod != null) getPathMethod.setAccessible(true);
        if (pathField == null && getPathMethod == null) return false;

        final Field fPath = pathField;
        final Method mGetPath = getPathMethod;
        try {
            HMethod.hookMethod(drawMethod, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    View cell = ACTIVE_CELL.get();
                    if (cell == null || Boolean.TRUE.equals(DREW_THIS_PASS.get())) return;
                    Canvas expectedCanvas = ACTIVE_CANVAS.get();
                    if (expectedCanvas == null || param.args == null || param.args.length == 0
                            || param.args[0] != expectedCanvas) {
                        // Never paint into Telegram's offscreen 9-patch Bitmap cache Canvas.
                        return;
                    }
                    try {
                        if (!(param.thisObject instanceof Drawable)) return;
                        Rect b = ((Drawable) param.thisObject).getBounds();
                        Context ctx = cell.getContext();
                        int cw = cell.getWidth();
                        int ch = cell.getHeight();
                        if (cw <= 0 || ch <= 0 || b.width() < dp(ctx, 36f) || b.height() < dp(ctx, 18f)) {
                            return;
                        }
                        int tol = dp(ctx, 8f);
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

                        path.computeBounds(TMP_BOUNDS, true);
                        if (TMP_BOUNDS.width() < dp(ctx, 32f) || TMP_BOUNDS.height() < dp(ctx, 16f)) {
                            return;
                        }
                        if (TMP_BOUNDS.left < -tol || TMP_BOUNDS.top < -tol
                                || TMP_BOUNDS.right > cw + tol || TMP_BOUNDS.bottom > ch + tol) {
                            return;
                        }

                        int accent = DeletedMessagesConfig.resolveActiveBadgeColor();
                        boolean light = isLightThemeSafe();
                        int r = Color.red(accent);
                        int g = Color.green(accent);
                        int bl = Color.blue(accent);

                        FILL_PAINT.setColor(Color.argb(light ? 0x1A : 0x26, r, g, bl));
                        expectedCanvas.drawPath(path, FILL_PAINT);

                        // Clipped double-width stroke yields a razor-sharp 1.2dp inner outline
                        // hugging the exact rounded bubble corners and tail without outside bleed.
                        STROKE_PAINT.setColor(Color.argb(light ? 0x62 : 0x7A, r, g, bl));
                        STROKE_PAINT.setStrokeWidth(Math.max(2f, dpf(ctx, 2.4f)));
                        expectedCanvas.save();
                        try {
                            expectedCanvas.clipPath(path);
                            expectedCanvas.drawPath(path, STROKE_PAINT);
                        } finally {
                            expectedCanvas.restore();
                        }
                        DREW_THIS_PASS.set(Boolean.TRUE);
                    } catch (Throwable ignored) {}
                }
            });
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static volatile Field cachedMessageOwnerField;
    private static volatile Field cachedMessageFlagsField;
    private static volatile long lastThemeCheckMs;
    private static volatile boolean cachedLightTheme = true;

    private static boolean isCellDeleted(View cell) {
        Method m = cachedGetMsgObjMethod;
        if (m == null || cell == null) return false;
        try {
            Object msgObj = m.invoke(cell);
            if (msgObj == null) return false;
            Field ownerField = cachedMessageOwnerField;
            if (ownerField == null) {
                String ownerName = Obfuscate.getFieldName("MessageObject", "messageOwner");
                ownerField = ReflectHelper.findFieldIfExists(msgObj.getClass(), ownerName);
                if (ownerField != null) {
                    ownerField.setAccessible(true);
                    cachedMessageOwnerField = ownerField;
                }
            }
            if (ownerField == null) return false;
            Object rawMsg = ownerField.get(msgObj);
            if (rawMsg == null) return false;
            Field flagsField = cachedMessageFlagsField;
            if (flagsField == null || !flagsField.getDeclaringClass().isInstance(rawMsg)) {
                String flagsName = Obfuscate.getFieldName("TLRPC$Message", "flags");
                flagsField = ReflectHelper.findFieldIfExists(rawMsg.getClass(), flagsName);
                if (flagsField != null) {
                    flagsField.setAccessible(true);
                    cachedMessageFlagsField = flagsField;
                }
            }
            return flagsField != null && (flagsField.getInt(rawMsg) & ShowDeletedMessages.FLAG_DELETED) != 0;
        } catch (Throwable ignored) {
            return false;
        }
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

    private static boolean isLightThemeSafe() {
        long now = android.os.SystemClock.uptimeMillis();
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

    private static int dp(Context ctx, float v) {
        return Math.round(dpf(ctx, v));
    }

    private static float dpf(Context ctx, float v) {
        float density = (ctx != null && ctx.getResources() != null)
                ? ctx.getResources().getDisplayMetrics().density
                : 2.5f;
        return v * density;
    }
}
