package com.magiii.televipnext.features.translator;

import android.os.Handler;
import android.os.Looper;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.hooks.MessageBubblePipeline;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Paints a finished translation straight into a message bubble, so the client never needs to open
 * its translate panel.
 *
 * <p>Every name in this client is renamed by R8, and the translation fields
 * ({@code MessageObject#translatedLocally}, {@code TLRPC.Message#translatedText}) are not part of the
 * mapping table either, so nothing here is looked up by name. The class is resolved through the
 * module's mapping layer and its members are found by signature and by value:
 *
 * <ul>
 *   <li>{@code messageOwner} — the single field whose type is {@code TLRPC$Message};
 *   <li>the text sink — the public {@code void (CharSequence)} method, i.e. the client's own
 *       {@code applyNewText}, which rebuilds the text layout and the bubble type;
 *   <li>validation — the {@code CharSequence} field that now holds the text we asked for.
 * </ul>
 *
 * <p>The rich-text entries are detached for the duration of the call (they describe the original
 * text and would not line up with the translation) and restored right after, so the message itself is
 * never modified: copying, replying and forwarding keep the source text.
 */
public final class InlineTranslation {

    static final String CLS_TRANSLATE_ALERT2 = "org.telegram.ui.Components.TranslateAlert2";
    static final String CLS_BASE_FRAGMENT = "org.telegram.ui.ActionBar.BaseFragment";

    /** Message cells bind a few dozen bubbles; older entries are dropped. */
    private static final int MAX_CACHE = 240;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final Map<String, String> OVERRIDES = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    private static final Map<String, WeakReference<Object>> MESSAGES = Collections.synchronizedMap(
            new LinkedHashMap<String, WeakReference<Object>>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, WeakReference<Object>> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    private static final Map<String, WeakReference<View>> CELLS = Collections.synchronizedMap(
            new LinkedHashMap<String, WeakReference<View>>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, WeakReference<View>> eldest) {
                    return size() > MAX_CACHE;
                }
            });

    private static volatile boolean probed;
    private static volatile boolean ready;
    private static volatile String probeNote = "";
    private static volatile Field ownerField;
    private static volatile Method applyTextMethod;
    private static volatile List<Field> textFields = Collections.emptyList();
    private static volatile boolean unsupportedLogged;

    private InlineTranslation() {}

    /** True when the user asked for in-bubble output and this client can actually paint it. */
    static boolean isEnabled() {
        if (!TranslatorConfig.getState().inlineInBubble) return false;
        probe();
        if (ready) return true;
        if (!unsupportedLogged) {
            unsupportedLogged = true;
            Logger.w("Inline: this client cannot paint bubbles (" + probeNote
                    + "), the panel is kept");
        }
        return false;
    }

    // ---------------------------------------------------------------------
    // Capability probe (signature based, no obfuscated names required)
    // ---------------------------------------------------------------------

    private static void probe() {
        if (probed) return;
        synchronized (InlineTranslation.class) {
            if (probed) return;
            probed = true;
            StringBuilder note = new StringBuilder();
            try {
                Class<?> moCls = ClassLoad.getClass(
                        ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
                if (moCls == null) {
                    note.append("MessageObject missing");
                } else {
                    ownerField = findOwnerField(moCls, note);
                    applyTextMethod = findApplyText(moCls, note);
                    textFields = findTextFields(moCls);
                    note.append("textFields=").append(textFields.size());
                }
            } catch (Throwable t) {
                note.append("probe failed: ").append(t);
            }
            probeNote = note.toString();
            ready = ownerField != null && applyTextMethod != null && !textFields.isEmpty();
            Logger.w("Inline: render probe ready=" + ready + " (" + probeNote + ")");
        }
    }

    /** The field holding {@code TLRPC.Message}; the mapping usually knows it already. */
    private static Field findOwnerField(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getFieldName("MessageObject", "messageOwner");
        Field f = ReflectHelper.findFieldIfExists(moCls, mapped);
        if (f == null && !"messageOwner".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(moCls, "messageOwner");
        }
        if (f != null) {
            note.append("owner=").append(f.getName()).append("; ");
            return f;
        }
        Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);
        if (msgCls != null) {
            for (Class<?> c = moCls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field cand : c.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers())) continue;
                    if (cand.getType() != msgCls) continue;
                    cand.setAccessible(true);
                    note.append("owner=").append(cand.getName()).append("(type); ");
                    return cand;
                }
            }
        }
        note.append("owner missing; ");
        return null;
    }

    /** The client's own {@code applyNewText(CharSequence)}: rebuilds text, layout and type. */
    private static Method findApplyText(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getMethodName("MessageObject", "applyNewText");
        for (String name : new String[]{mapped, "applyNewText"}) {
            Method m = ReflectHelper.findMethodInHierarchy(moCls, name, CharSequence.class);
            if (m != null && m.getReturnType() == void.class) {
                note.append("sink=").append(m.getName()).append("/name; ");
                return m;
            }
        }
        // Signature match: a void method taking a bare CharSequence.
        for (Method m : moCls.getMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            if (m.getReturnType() != void.class || m.getParameterTypes().length != 1) continue;
            if (m.getParameterTypes()[0] != CharSequence.class) continue;
            m.setAccessible(true);
            note.append("sink=").append(m.getName()).append("/sig; ");
            return m;
        }
        note.append("sink missing; ");
        return null;
    }

    /** Every non-static {@code CharSequence} field: the message text lives in one of them. */
    private static List<Field> findTextFields(Class<?> moCls) {
        List<Field> out = new ArrayList<>();
        for (Class<?> c = moCls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!CharSequence.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                out.add(f);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------------
    // Bubble cache
    // ---------------------------------------------------------------------

    /** Remembers the client-side MessageObject and its cell, keyed by chat + message id. */
    static void onBound(long dialogId, int msgId, Object messageObject, View cell) {
        if (dialogId == 0L || msgId == 0 || messageObject == null) return;
        String key = key(dialogId, msgId);
        MESSAGES.put(key, new WeakReference<>(messageObject));
        if (cell != null) {
            synchronized (CELLS) {
                CELLS.put(key, new WeakReference<>(cell));
            }
        }
        if (!ready) return;
        String display = OVERRIDES.get(key);
        if (display == null) return;
        if (holdsText(messageObject, display)) return;
        // The client reloaded this message from the database: paint it again.
        if (apply(messageObject, display, null)) {
            MAIN.post(() -> refreshCell(cell));
        }
    }

    static Object lookup(long dialogId, int msgId) {
        if (dialogId == 0L || msgId == 0) return null;
        WeakReference<Object> ref = MESSAGES.get(key(dialogId, msgId));
        return ref != null ? ref.get() : null;
    }

    /** Re-lays out the bubble that shows this message. */
    static void refresh(long dialogId, int msgId) {
        View cell;
        synchronized (CELLS) {
            WeakReference<View> ref = CELLS.get(key(dialogId, msgId));
            cell = ref != null ? ref.get() : null;
        }
        if (cell == null) {
            Logger.w("Inline: no live cell for " + key(dialogId, msgId)
                    + ", the bubble repaints on its next bind");
            return;
        }
        final View target = cell;
        MAIN.post(() -> refreshCell(target));
    }

    private static void refreshCell(View cell) {
        if (cell == null) return;
        try {
            if (!MessageBubblePipeline.rebindCell(cell)) {
                cell.requestLayout();
                cell.invalidate();
            }
        } catch (Throwable t) {
            Logger.w("Inline: could not refresh the bubble: " + t);
        }
    }

    // ---------------------------------------------------------------------
    // Painting
    // ---------------------------------------------------------------------

    /**
     * Writes {@code displayText} into the bubble.
     *
     * @return false when the client refused the text, in which case the caller keeps its panel.
     */
    static boolean apply(Object messageObject, String displayText, String ignoredLang) {
        if (messageObject == null || displayText == null) return false;
        probe();
        if (!ready) return false;

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return applyOnMain(messageObject, displayText);
        }
        final boolean[] ok = new boolean[1];
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(() -> {
            try {
                ok[0] = applyOnMain(messageObject, displayText);
            } catch (Throwable t) {
                Logger.w("Inline: paint failed: " + t);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return ok[0];
    }

    private static boolean applyOnMain(Object messageObject, String displayText) {
        Field owner = ownerField;
        Method sink = applyTextMethod;
        if (owner == null || sink == null) return false;
        try {
            Object message = owner.get(messageObject);
            if (message == null) return false;

            List<Field> detached = new ArrayList<>(2);
            List<Object> saved = new ArrayList<>(2);
            detachEntities(message, detached, saved, false);
            boolean painted;
            try {
                sink.invoke(messageObject, displayText);
                painted = true;
            } catch (Throwable first) {
                // Entity offsets describe the source text; drop every list and retry once.
                restore(message, detached, saved);
                detached = new ArrayList<>(2);
                saved = new ArrayList<>(2);
                detachEntities(message, detached, saved, true);
                try {
                    sink.invoke(messageObject, displayText);
                    painted = true;
                } catch (Throwable second) {
                    Logger.w("Inline: the client rejected the text: " + second);
                    painted = false;
                }
            }
            restore(message, detached, saved);

            if (!painted) return false;
            if (!holdsText(messageObject, displayText)) {
                Logger.w("Inline: the bubble kept the source text, this is not a text bubble");
                return false;
            }
            return true;
        } catch (Throwable t) {
            Logger.w("Inline: paint failed: " + t);
            return false;
        }
    }

    private static void restore(Object message, List<Field> fields, List<Object> values) {
        for (int i = 0; i < fields.size(); i++) {
            try {
                fields.get(i).set(message, values.get(i));
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Temporarily clears the rich-text entries so the client does not apply source offsets to the
     * translated text. Only {@code MessageEntity} lists are touched unless {@code everything} is set.
     */
    private static void detachEntities(
            Object message, List<Field> detached, List<Object> saved, boolean everything) {
        for (Class<?> c = message.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!List.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(message);
                    if (!(value instanceof List) || ((List<?>) value).isEmpty()) continue;
                    Object first = ((List<?>) value).get(0);
                    if (first == null) continue;
                    if (!everything && !first.getClass().getName().contains("Entity")) continue;
                    detached.add(f);
                    saved.add(value);
                    f.set(message, null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** True when one of the message's text fields now holds exactly {@code text}. */
    private static boolean holdsText(Object messageObject, String text) {
        for (Field f : textFields) {
            try {
                Object v = f.get(messageObject);
                if (v instanceof CharSequence && text.contentEquals((CharSequence) v)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static String key(long dialogId, int msgId) {
        return dialogId + ":" + msgId;
    }

    /** Keeps the override so a reloaded message is repainted without asking again. */
    static void remember(long dialogId, int msgId, String displayText) {
        if (dialogId == 0L || msgId == 0 || displayText == null) return;
        OVERRIDES.put(key(dialogId, msgId), displayText);
    }
}
