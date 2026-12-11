package com.magiii.televipnext.features.translator;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import com.magiii.televipnext.logging.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Removes the scrim the message menu leaves behind, which is what makes the chat "dead" after a
 * translation.
 *
 * <p>The menu does not only tint the chat. It keeps the pressed cell in a field
 * ({@code ChatActivity.scrimView}) and the layout that hosts the whole chat starts like this:
 *
 * <pre>
 *   public boolean dispatchTouchEvent(MotionEvent ev) {
 *       ...
 *       if ((scrimView != null &amp;&amp; scrimView != actionBar.getBackButton()) || ...) {
 *           return false;
 *       }
 * </pre>
 *
 * <p>So while that field is set, the chat is not dimmed - it is switched off. Dragging does
 * nothing, links do nothing, a long press on another message does nothing, the input box does not
 * react; the back key and every other screen keep working, which is exactly the "the chat is
 * frozen, only leaving fixes it" report.
 *
 * <p>Two things keep the field alive after a translation:
 *
 * <ul>
 *   <li>the translate entry runs {@code closeMenu(false)}, so the menu's own dismissal deliberately
 *       leaves the dim in place and only fades the highlighted cell ({@code scrimViewAlpha} to 0).
 *       The chat therefore stops <em>looking</em> dimmed while the touch gate stays closed;
 *   <li>the dim is lifted by {@code dimBehindView(false)}, which is what the translate panel calls
 *       when it is dismissed - and the panel is suppressed here, so that call never happens, and
 *       the animator that would finally run {@code setScrimView(null)} is never started.
 *
 * <p>The field cannot be looked up by name (R8 renames every field of the activity), so the value
 * is used as its own fingerprint: the scrim handle is the activity's {@code View} field whose value
 * is a child of the chat list. Nothing else on the activity points at a row.
 */
final class ChatScrim {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The scrim handle, resolved once per activity class. */
    private static Field scrimField;
    private static Class<?> scrimOwner;

    private ChatScrim() {
    }

    /** Lifts the scrim if {@code anchor} (a bubble) is in a chat that still has one. */
    static void lift(View anchor) {
        if (anchor == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> lift(anchor));
            return;
        }
        if (!anchor.isAttachedToWindow() || !anchor.hasWindowFocus()) {
            // A menu or dialog owns the window right now; the scrim it painted is still in use.
            return;
        }
        Activity activity = activityOf(anchor);
        if (activity == null) {
            Logger.w("Inline: no activity above the bubble, chat scrim not checked");
            return;
        }
        Field field = scrimField;
        if (field == null || scrimOwner == null || !scrimOwner.isInstance(activity)) {
            field = findScrimField(activity, listAbove(anchor));
            if (field != null) {
                scrimField = field;
                scrimOwner = activity.getClass();
            }
        }
        if (field == null) {
            // No row is referenced by the activity, so there is nothing that could swallow touches.
            Logger.w("Inline: the chat holds no scrim, touches are free");
            return;
        }
        View scrim;
        try {
            Object value = field.get(activity);
            if (!(value instanceof View)) return;
            scrim = (View) value;
            field.set(activity, null);
        } catch (Throwable t) {
            Logger.w("Inline: could not clear the chat scrim: " + t);
            return;
        }
        int dims = zeroDim(activity);
        try {
            activity.getWindow().getDecorView().invalidate();
        } catch (Throwable ignored) {
        }
        Logger.w("Inline: chat scrim cleared (" + field.getDeclaringClass().getSimpleName() + "."
                + field.getName() + ", dim=" + dims + ", was=" + scrim.getClass().getSimpleName() + ")");
    }

    /**
     * The activity's field that holds a row of the chat list.
     *
     * <p>Matched by value: the scrim handle is the only {@code View} field on the activity whose
     * value is a direct child of the {@code RecyclerView}. Everything else the activity keeps
     * (fragment view, list, action bar, overlay views) either is the list, contains it, or lives
     * outside it.
     */
    private static Field findScrimField(Activity activity, View list) {
        for (Class<?> c = activity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                } catch (Throwable t) {
                    continue;
                }
                Object value;
                try {
                    value = f.get(activity);
                } catch (Throwable t) {
                    continue;
                }
                if (!(value instanceof View)) continue;
                View view = (View) value;
                if (view == list) continue;
                if (!(view.getParent() instanceof View)) continue;
                View parent = (View) view.getParent();
                if (parent == list) return f;
                if (list == null && isList(parent)) return f;
            }
        }
        return null;
    }

    /**
     * Zeroes the alpha the client paints the dim with.
     *
     * <p>The menu uses 0.2 and the back-button dim uses 0.3; both are constants of
     * {@code dimBehindView}, so only values around them are touched. Clearing the handle above is
     * what restores input; this is what makes the chat look normal again when the fade never ran.
     */
    private static int zeroDim(Activity activity) {
        int cleared = 0;
        for (Class<?> c = activity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() != float.class) continue;
                try {
                    f.setAccessible(true);
                    float v = f.getFloat(activity);
                    if (Math.abs(v - 0.2f) > 0.02f && Math.abs(v - 0.3f) > 0.02f) continue;
                    f.setFloat(activity, 0f);
                    cleared++;
                } catch (Throwable ignored) {
                }
            }
        }
        return cleared;
    }

    /** The chat list above a bubble, recognised by what it can do rather than by its name. */
    private static View listAbove(View view) {
        for (View v = view; v != null && v.getParent() instanceof View; ) {
            View parent = (View) v.getParent();
            if (isList(parent)) return parent;
            v = parent;
        }
        return null;
    }

    private static boolean isList(View view) {
        for (Class<?> c = view.getClass(); c != null; c = c.getSuperclass()) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) return true;
        }
        return method(view.getClass(), "getChildAdapterPosition", View.class) != null
                && method(view.getClass(), "getLayoutManager") != null;
    }

    private static Method method(Class<?> cls, String name, Class<?>... types) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod(name, types);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Activity activityOf(View view) {
        Context context;
        try {
            context = view.getContext();
        } catch (Throwable t) {
            return null;
        }
        for (int i = 0; i < 10 && context instanceof ContextWrapper; i++) {
            if (context instanceof Activity) return (Activity) context;
            try {
                context = ((ContextWrapper) context).getBaseContext();
            } catch (Throwable t) {
                return null;
            }
        }
        return context instanceof Activity ? (Activity) context : null;
    }
}
