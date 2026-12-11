package com.magiii.televipnext.features.translator;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.PopupWindow;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.lang.ref.WeakReference;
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
 * <p>The field cannot be looked up by name (R8 renames every field of the chat screen), so the
 * value is used as its own fingerprint: the scrim handle is the chat screen's {@code View} field
 * whose value is the bubble being translated. Nothing else on it points at that row.
 *
 * <p><b>Whose fields.</b> The Telegram class called {@code ChatActivity} is a {@code BaseFragment},
 * not an {@link Activity}: the Android activity above the chat is {@code LaunchActivity}, which
 * knows nothing about scrims, menus or rows. Earlier passes scanned that activity and so always
 * reported "no scrim" while the real handle stayed set. Everything below that touches the scrim,
 * the dim or the menu popup works on the chat fragment found by {@link #ownerOf(View)}; the
 * Android activity is only used for window flags.
 */
final class ChatScrim {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The scrim handle, resolved once per activity class. */
    private static Field scrimField;
    private static Class<?> scrimOwner;

    private ChatScrim() {
    }

    /** The chat screen the last lift ran against, so the sheet's late passes can reuse it. */
    private static WeakReference<Object> lastOwner = new WeakReference<>(null);
    private static WeakReference<View> lastAnchor = new WeakReference<>(null);

    /** BaseFragment, resolved lazily; null until the client's class can be found. */
    private static Class<?> fragmentClass;

    /** Lifts the scrim if {@code anchor} (a bubble) is in a chat that still has one. */
    static void lift(View anchor) {
        if (anchor == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> lift(anchor));
            return;
        }
        // Resolved and remembered before the window check: the sheet's own late passes have no
        // bubble of their own and reuse this one.
        Object owner = ownerOf(anchor);
        if (owner != null) {
            lastOwner = new WeakReference<>(owner);
            lastAnchor = new WeakReference<>(anchor);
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
        // A chat window never legitimately refuses touch or focus. If it does, nothing in the app
        // answers to a finger while the back key keeps working - the exact shape of the frozen
        // chat - so the flags are put back before anything else is looked at.
        try {
            android.view.Window window = activity.getWindow();
            android.view.WindowManager.LayoutParams lp = window.getAttributes();
            int bad = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            if ((lp.flags & bad) != 0) {
                lp.flags &= ~bad;
                if (lp.alpha < 1f) lp.alpha = 1f;
                window.setAttributes(lp);
                Logger.w("Inline: the chat window refused touch, its flags are restored");
            }
        } catch (Throwable ignored) {
        }
        if (owner == null) {
            Logger.w("Inline: the chat screen object was not found, scrim not checked");
            return;
        }
        liftOwner(owner, anchor);
    }

    /**
     * Clears the scrim handle on the chat screen {@code owner}.
     *
     * @param anchor the bubble that was translated, or null when only the chat is known
     * @return true when a handle was set and has been cleared
     */
    private static boolean liftOwner(Object owner, View anchor) {
        View list = anchor != null ? listAbove(anchor) : null;
        Field field = scrimField;
        if (field == null || scrimOwner == null || !scrimOwner.isInstance(owner)) {
            field = null;
            // The pressed bubble is what the menu stores, so a field holding exactly that view is
            // the handle. That match is remembered; the looser "some row of the list" match is not.
            Field exact = anchor != null ? findScrimField(owner, list, anchor, true) : null;
            if (exact != null) {
                scrimField = exact;
                scrimOwner = owner.getClass();
                field = exact;
            } else {
                field = findScrimField(owner, list, anchor, false);
            }
        }
        if (field == null) {
            Logger.w("Inline: the chat holds no scrim, touches are free");
            return false;
        }
        View scrim;
        try {
            Object value = field.get(owner);
            if (!(value instanceof View)) {
                Logger.w("Inline: the chat holds no scrim, touches are free");
                return false;
            }
            scrim = (View) value;
            field.set(owner, null);
        } catch (Throwable t) {
            Logger.w("Inline: could not clear the chat scrim: " + t);
            return false;
        }
        int dims = zeroDim(owner);
        try {
            Activity activity = anchor != null ? activityOf(anchor) : null;
            if (activity != null) activity.getWindow().getDecorView().invalidate();
        } catch (Throwable ignored) {
        }
        Logger.w("Inline: chat scrim cleared (" + simple(field.getDeclaringClass()) + "."
                + field.getName() + ", dim=" + dims + ", was=" + simple(scrim.getClass()) + ")");
        return true;
    }

    /**
     * The sheet's late passes: the sheet has no bubble of its own, so the chat and bubble of the
     * last translation are used.
     *
     * <p>A menu popup that is still on screen is asked to dismiss first, because its own teardown
     * clears everything the menu set (the lock on the list, the dim, the handle) in the order the
     * client expects. Only a handle that survives that is cleared by hand, on a later pass.
     */
    static boolean liftFromSheet() {
        if (Looper.myLooper() != Looper.getMainLooper()) return false;
        Object owner = lastOwner.get();
        if (owner == null) return false;
        View anchor = lastAnchor.get();
        if (anchor != null && (!anchor.isAttachedToWindow() || !anchor.hasWindowFocus())) {
            return false;
        }
        if (dismissStalePopup(owner)) return true;
        return liftOwner(owner, anchor);
    }

    /** Dismisses a menu popup still showing on the chat screen; true when one was. */
    private static boolean dismissStalePopup(Object owner) {
        boolean any = false;
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isFramework(c)) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!PopupWindow.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object popup = f.get(owner);
                    if (!(popup instanceof PopupWindow) || !((PopupWindow) popup).isShowing()) continue;
                    ((PopupWindow) popup).dismiss();
                    any = true;
                    Logger.w("Inline: dismissed the menu window the sheet left behind");
                } catch (Throwable ignored) {
                }
            }
        }
        return any;
    }

    /**
     * The chat screen's field that holds the pressed row.
     *
     * @param exactOnly match only the field holding {@code anchor} itself; otherwise any
     *                  {@code View} field whose value is a row of the chat list
     */
    private static Field findScrimField(Object owner, View list, View anchor, boolean exactOnly) {
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isFramework(c)) break;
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
                    value = f.get(owner);
                } catch (Throwable t) {
                    continue;
                }
                if (!(value instanceof View)) continue;
                View view = (View) value;
                if (view == list) continue;
                if (exactOnly) {
                    if (view == anchor) return f;
                    continue;
                }
                // A row is a child of the list, or of a group container inside it. Walking up a
                // few levels covers both, and still cannot match the chat screen's own views.
                if (isRow(view, list)) return f;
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
    private static int zeroDim(Object owner) {
        int cleared = 0;
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isFramework(c)) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() != float.class) continue;
                try {
                    f.setAccessible(true);
                    float v = f.getFloat(owner);
                    if (Math.abs(v - 0.2f) > 0.01f && Math.abs(v - 0.3f) > 0.01f) continue;
                    f.setFloat(owner, 0f);
                    cleared++;
                } catch (Throwable ignored) {
                }
            }
        }
        return cleared;
    }

    /**
     * The chat screen (a {@code BaseFragment}) that hosts {@code anchor}.
     *
     * <p>The chat's own views are anonymous classes created inside the fragment, so each keeps a
     * reference back to it. Walking up from the bubble and taking the first fragment that also
     * holds the chat list in one of its fields finds the right one even when other fragments are
     * stacked underneath.
     */
    static Object ownerOf(View anchor) {
        Class<?> base = fragmentClass();
        if (base == null || anchor == null) return null;
        View list = listAbove(anchor);
        View v = anchor;
        for (int depth = 0; v != null && depth < 40; depth++) {
            Object found = fragmentHeldBy(v, base);
            if (found != null && (list == null || holdsView(found, list))) return found;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return null;
    }

    private static Class<?> fragmentClass() {
        if (fragmentClass == null) {
            try {
                fragmentClass = ClassLoad.getClass(
                        InlineTranslation.CLS_BASE_FRAGMENT, Utils.classLoader, false);
            } catch (Throwable ignored) {
            }
        }
        return fragmentClass;
    }

    /** The fragment a view object points back at, if any of its own fields does. */
    private static Object fragmentHeldBy(Object holder, Class<?> base) {
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isFramework(c)) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !base.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(holder);
                    if (base.isInstance(value)) return value;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** True when one of {@code owner}'s own fields holds exactly {@code view}. */
    private static boolean holdsView(Object owner, View view) {
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (isFramework(c)) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    if (f.get(owner) == view) return true;
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    private static boolean isFramework(Class<?> c) {
        String n = c.getName();
        return n.startsWith("android.") || n.startsWith("androidx.") || n.startsWith("java.")
                || n.startsWith("javax.") || n.startsWith("kotlin.");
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

    /**
     * Logs what is in the way of a touch in the middle of the chat.
     *
     * <p>A frozen chat with every known flag released means the event never reaches the list, or
     * reaches it and is dropped. This walks the view tree from the decor down along the point at
     * the centre of the screen, the way a touch does, and prints the chain it ends on - an overlay
     * or an invisible window shows up here immediately. The chat list's own answers, the activity's
     * window flags and its booleans are printed with it, so one report settles which of the two it
     * is.
     */
    static void probe(View anchor) {
        if (anchor == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> probe(anchor));
            return;
        }
        Activity activity = activityOf(anchor);
        if (activity == null) return;
        View decor;
        try {
            decor = activity.getWindow().getDecorView();
        } catch (Throwable t) {
            return;
        }
        if (decor == null || decor.getWidth() <= 0 || decor.getHeight() <= 0) return;

        int[] origin = new int[2];
        decor.getLocationOnScreen(origin);
        int px = origin[0] + decor.getWidth() / 2;
        int py = origin[1] + decor.getHeight() / 2;

        StringBuilder chain = new StringBuilder();
        View current = decor;
        for (int depth = 0; depth < 24; depth++) {
            chain.append(simple(current.getClass())).append('>');
            if (!(current instanceof android.view.ViewGroup)) break;
            android.view.ViewGroup group = (android.view.ViewGroup) current;
            View hit = null;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                int[] loc = new int[2];
                child.getLocationOnScreen(loc);
                if (px >= loc[0] && px < loc[0] + child.getWidth()
                        && py >= loc[1] && py < loc[1] + child.getHeight()) {
                    hit = child;
                    break;
                }
            }
            if (hit == null) break;
            current = hit;
        }

        View list = listAbove(anchor);
        Object owner = ownerOf(anchor);
        StringBuilder sb = new StringBuilder("Inline: input state top=");
        sb.append(chain);
        sb.append(" list=");
        if (list == null) {
            sb.append("none");
        } else {
            sb.append("(enabled=").append(list.isEnabled())
                    .append(" vis=").append(list.getVisibility())
                    .append(" alpha=").append(list.getAlpha())
                    .append(" up=").append(list.canScrollVertically(-1))
                    .append(" down=").append(list.canScrollVertically(1))
                    .append(" attached=").append(list.isAttachedToWindow())
                    .append(" focus=").append(list.hasWindowFocus())
                    .append(')');
        }
        sb.append(" owner=").append(owner == null ? "none" : simple(owner.getClass()));
        sb.append(" activityFocus=").append(activity.hasWindowFocus());
        try {
            android.view.WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
            sb.append(" windowFlags=0x").append(Integer.toHexString(lp.flags))
                    .append(" notTouchable=")
                    .append((lp.flags & android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
                    .append(" notFocusable=")
                    .append((lp.flags & android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
        } catch (Throwable ignored) {
        }
        Logger.w(sb.toString());
        Object subject = owner != null ? owner : activity;
        Logger.w("Inline: chat booleans " + booleans(subject)
                + " | rows " + rowFields(subject, list));
    }

    /** The chat screen's own flags, as names even when only the values matter. */
    private static String booleans(Object subject) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Field f : subject.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType() != boolean.class) continue;
            try {
                f.setAccessible(true);
                sb.append(f.getName()).append('=').append(f.getBoolean(subject)).append(' ');
            } catch (Throwable ignored) {
                continue;
            }
            if (++n >= 24) break;
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }

    /** The chat screen's fields that point at a row - the scrim handle is one of them. */
    private static String rowFields(Object subject, View list) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Class<?> c = subject.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!View.class.isAssignableFrom(f.getType())) continue;
                Object value;
                try {
                    f.setAccessible(true);
                    value = f.get(subject);
                } catch (Throwable t) {
                    continue;
                }
                if (!(value instanceof View)) continue;
                if (!isRow((View) value, list)) continue;
                View view = (View) value;
                sb.append(simple(f.getDeclaringClass())).append('.')
                        .append(f.getName()).append('=').append(simple(view.getClass()))
                        .append(":a=").append(view.getAlpha()).append(' ');
                if (++n >= 6) return sb.toString();
            }
        }
        return n == 0 ? "none" : sb.toString();
    }

    private static boolean isRow(View view, View list) {
        View parent = view.getParent() instanceof View ? (View) view.getParent() : null;
        for (int up = 0; up < 4 && parent != null; up++) {
            if (list != null ? parent == list : isList(parent)) return true;
            parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
        }
        return false;
    }

    private static String simple(Class<?> cls) {
        String name = cls.getSimpleName();
        if (name != null && !name.isEmpty()) return name;
        String full = cls.getName();
        int dot = full.lastIndexOf('.');
        return dot >= 0 ? full.substring(dot + 1) : full;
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
