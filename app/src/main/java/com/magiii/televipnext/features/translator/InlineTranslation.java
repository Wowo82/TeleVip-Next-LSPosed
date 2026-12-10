package com.magiii.televipnext.features.translator;

import android.os.Handler;
import android.os.Looper;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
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
 * Paints a finished translation straight into a message bubble, so the client never opens its
 * translate panel.
 *
 * <p>Every name in this client is renamed by R8 and the panel is not even {@code TranslateAlert2},
 * so nothing here is looked up by an obfuscated name. The translation is attached the way the client
 * attaches it itself:
 *
 * <ul>
 *   <li>{@code messageOwner} — the single field whose type is {@code TLRPC$Message};
 *   <li>{@code translatedText} — the {@code TL_textWithEntities} field on {@code TLRPC.Message};
 *   <li>the language tag — the {@code String} field declared next to it;
 *   <li>the text sink — the client's own {@code applyNewText(CharSequence)}, matched by signature.
 * </ul>
 *
 * <p>The rich-text entries of the source message are dropped first: their offsets describe the
 * original string and would land far outside the translation, which is what turned the previous
 * build into a tall, empty bubble.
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
    private static volatile Method refreshTranslationMethod;
    private static volatile Class<?> textWithEntitiesCls;
    private static volatile Constructor<?> textWithEntitiesCtor;
    private static volatile Field tweTextField;
    private static volatile Field tweEntitiesField;
    private static volatile Field translatedTextField;
    private static volatile Field translatedLangField;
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
                Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);
                if (moCls == null) {
                    note.append("MessageObject missing");
                } else {
                    ownerField = findOwnerField(moCls, note);
                    applyTextMethod = findApplyText(moCls, note);
                    refreshTranslationMethod = findRefreshTranslation(moCls, note);
                    textFields = findTextFields(moCls);
                    if (msgCls != null) resolveTranslatedText(msgCls, note);
                    note.append("textFields=").append(textFields.size());
                }
            } catch (Throwable t) {
                note.append("probe failed: ").append(t);
            }
            probeNote = note.toString();
            ready = ownerField != null && (applyTextMethod != null || translatedTextField != null);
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
        for (Method m : moCls.getDeclaredMethods()) {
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

    /**
     * The client's translation refresh ({@code boolean updateTranslation(boolean)}): it flips the
     * "translated" flag and re-applies the translated text through the client's own path.
     */
    private static Method findRefreshTranslation(Class<?> moCls, StringBuilder note) {
        String mapped = Obfuscate.getMethodName("MessageObject", "updateTranslation");
        for (String name : new String[]{mapped, "updateTranslation"}) {
            Method m = ReflectHelper.findMethodInHierarchy(moCls, name, boolean.class);
            if (m != null && m.getReturnType() == boolean.class) {
                note.append("refresh=").append(m.getName()).append("/name; ");
                return m;
            }
        }
        note.append("refresh missing; ");
        return null;
    }

    /**
     * Locates {@code TLRPC.Message#translatedText} by type. The language tag sits next to it in the
     * class (a {@code String} field), and {@code TL_textWithEntities} carries {@code text} +
     * {@code entities}.
     */
    private static void resolveTranslatedText(Class<?> msgCls, StringBuilder note) {
        Field[] fields = msgCls.getDeclaredFields();
        int idx = -1;
        for (int i = 0; i < fields.length; i++) {
            if (Modifier.isStatic(fields[i].getModifiers())) continue;
            if (!fields[i].getType().getName().endsWith("TL_textWithEntities")) continue;
            idx = i;
            translatedTextField = fields[i];
            textWithEntitiesCls = fields[i].getType();
            break;
        }
        if (idx < 0) {
            note.append("translatedText missing; ");
            return;
        }
        translatedTextField.setAccessible(true);
        // The language tag is declared right before it, but only write it when the name survived:
        // a wrong guess would overwrite an unrelated String on the message.
        Field candidate = null;
        for (int i = idx - 1; i >= 0 && candidate == null; i--) {
            if (fields[i].getType() == String.class) candidate = fields[i];
        }
        for (int i = idx + 1; i < fields.length && candidate == null; i++) {
            if (fields[i].getType() == String.class) candidate = fields[i];
        }
        if (candidate != null && candidate.getName().toLowerCase(java.util.Locale.ROOT)
                .matches(".*(translated|lang|language).*")) {
            translatedLangField = candidate;
            translatedLangField.setAccessible(true);
        }

        try {
            textWithEntitiesCtor = textWithEntitiesCls.getDeclaredConstructor();
            textWithEntitiesCtor.setAccessible(true);
        } catch (Throwable ignored) {
        }
        for (Field f : textWithEntitiesCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            if (f.getType() == String.class && tweTextField == null) {
                tweTextField = f;
            } else if (List.class.isAssignableFrom(f.getType()) && tweEntitiesField == null) {
                tweEntitiesField = f;
            }
        }
        note.append("translatedText=").append(translatedTextField.getName())
                .append("(lang=").append(translatedLangField != null
                        ? translatedLangField.getName() : "?").append("); ");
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
            // The bubble measures itself from the message's text layout, so a fresh layout pass is
            // enough; re-running bind would push a second set of stale arguments into it.
            cell.forceLayout();
            cell.requestLayout();
            cell.invalidate();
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
    static boolean apply(Object messageObject, String displayText, String lang) {
        if (messageObject == null || displayText == null) return false;
        probe();
        if (!ready) return false;

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return applyOnMain(messageObject, displayText, lang);
        }
        final boolean[] ok = new boolean[1];
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(() -> {
            try {
                ok[0] = applyOnMain(messageObject, displayText, lang);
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

    private static boolean applyOnMain(Object messageObject, String displayText, String lang) {
        Field owner = ownerField;
        if (owner == null) return false;
        try {
            Object message = owner.get(messageObject);
            if (message == null) return false;

            String langTag = lang != null && !lang.isEmpty()
                    ? lang : TranslatorConfig.getState().targetLangOverride;

            // Source entities describe the original string; keeping them would push spans past the
            // end of the translation and leave the bubble blank.
            clearEntities(message);

            boolean nativePath = installTranslatedText(message, displayText, langTag);

            if (nativePath && refreshTranslationMethod != null) {
                try {
                    refreshTranslationMethod.invoke(messageObject, true);
                } catch (Throwable t) {
                    Logger.w("Inline: translation refresh refused: " + t);
                }
            }
            if (!holdsText(messageObject, displayText)) {
                Method sink = applyTextMethod;
                if (sink == null) {
                    Logger.w("Inline: no text sink, this client cannot repaint bubbles");
                    return false;
                }
                try {
                    sink.invoke(messageObject, displayText);
                } catch (Throwable t) {
                    Logger.w("Inline: the client rejected the text: " + t);
                    return false;
                }
            }
            if (!holdsText(messageObject, displayText)) {
                Logger.w("Inline: the bubble kept the source text, this is not a text bubble");
                return false;
            }
            Logger.w("Inline: painted (lang=" + langTag + " native=" + nativePath
                    + " len=" + displayText.length() + ")");
            return true;
        } catch (Throwable t) {
            Logger.w("Inline: paint failed: " + t);
            return false;
        }
    }

    /** Builds {@code messageOwner.translatedText} and its language tag, like the client does. */
    private static boolean installTranslatedText(Object message, String text, String lang) {
        if (translatedTextField == null || textWithEntitiesCtor == null) return false;
        try {
            Object holder = textWithEntitiesCtor.newInstance();
            if (tweTextField != null) tweTextField.set(holder, text);
            if (tweEntitiesField != null) tweEntitiesField.set(holder, new ArrayList<>());
            translatedTextField.set(message, holder);
            if (translatedLangField != null && lang != null && !lang.isEmpty()) {
                translatedLangField.set(message, lang);
            }
            return translatedTextField.get(message) == holder;
        } catch (Throwable t) {
            Logger.w("Inline: could not attach translatedText: " + t);
            return false;
        }
    }

    /**
     * Drops every entity list on the message. The translation is plain text, so nothing of the
     * original formatting can apply to it; the client rebuilds them on the next server update.
     */
    private static void clearEntities(Object message) {
        for (Class<?> c = message.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!List.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(message);
                    if (!(value instanceof List)) continue;
                    ((List<?>) value).clear();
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
