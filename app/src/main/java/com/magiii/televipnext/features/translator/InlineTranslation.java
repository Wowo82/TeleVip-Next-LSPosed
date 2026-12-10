package com.magiii.televipnext.features.translator;

import android.os.Handler;
import android.os.Looper;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Writes a finished translation into a message bubble instead of letting the client open its
 * translate panel.
 *
 * <p>The client shows a {@code TranslateAlert2} bottom sheet for a single-message translation and
 * displays the result there; the bubble itself is untouched. When the client exposes the local
 * translation state used by its own offline translators ({@code MessageObject#translatedLocally}
 * plus {@code TLRPC.Message#translatedText}), the same fields can be filled in directly: the cell
 * re-renders through {@code MessageObject#updateTranslation} and no sheet is needed.
 *
 * <p>Everything here is reflection and every entry point fails closed: if the client does not have
 * the fields, {@link #isSupported()} stays false and the caller keeps the panel.
 */
public final class InlineTranslation {

    static final String CLS_MESSAGE_OBJECT = "org.telegram.messenger.MessageObject";
    static final String CLS_NOTIFICATION_CENTER = "org.telegram.messenger.NotificationCenter";
    static final String CLS_TRANSLATE_ALERT2 = "org.telegram.ui.Components.TranslateAlert2";
    static final String CLS_BASE_FRAGMENT = "org.telegram.ui.ActionBar.BaseFragment";
    private static final String CLS_TEXT_WITH_ENTITIES = "org.telegram.tgnet.TLRPC$TL_textWithEntities";

    /** Message cells bind at most a few dozen bubbles; anything older is re-bound before it is used. */
    private static final int MAX_CACHE = 240;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final Map<String, WeakReference<Object>> MESSAGES =
            new LinkedHashMap<String, WeakReference<Object>>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, WeakReference<Object>> eldest) {
                    return size() > MAX_CACHE;
                }
            };

    private static volatile Boolean supported;
    private static volatile boolean unsupportedLogged;

    private InlineTranslation() {}

    /** True when the user asked for in-bubble output and the running client can do it. */
    static boolean isEnabled() {
        if (!TranslatorConfig.getState().inlineInBubble) return false;
        if (isSupported()) return true;
        if (!unsupportedLogged) {
            unsupportedLogged = true;
            Logger.w("Inline: client has no local-translation fields (translatedLocally /"
                    + " translatedText), in-bubble output stays off and the panel is kept");
        }
        return false;
    }

    /**
     * Probes the client once. Requires the local-translation flag on {@code MessageObject}, the
     * matching field on {@code TLRPC.Message}, and the {@code messageTranslated} notification id.
     */
    static boolean isSupported() {
        if (Boolean.TRUE.equals(supported)) return true;
        boolean ok = false;
        try {
            Class<?> moCls = ClassLoad.getClass(CLS_MESSAGE_OBJECT, Utils.classLoader, false);
            Class<?> ncCls = ClassLoad.getClass(CLS_NOTIFICATION_CENTER, Utils.classLoader, false);
            Field ownerField = ReflectHelper.findFieldIfExists(moCls, "messageOwner");
            Class<?> ownerCls = ownerField != null ? ownerField.getType() : null;
            ok = ownerCls != null
                    && ReflectHelper.findFieldIfExists(moCls, "translatedLocally") != null
                    && ReflectHelper.findFieldIfExists(ownerCls, "translatedText") != null
                    && ReflectHelper.findFieldIfExists(ncCls, "messageTranslated") != null;
        } catch (Throwable t) {
            Logger.w("Inline: capability probe failed: " + t);
        }
        if (ok) supported = Boolean.TRUE;
        return ok;
    }

    /** Remembers the client-side MessageObject currently bound to a bubble. */
    static void remember(long dialogId, int msgId, Object messageObject) {
        if (dialogId == 0L || msgId == 0 || messageObject == null) return;
        synchronized (MESSAGES) {
            MESSAGES.put(dialogId + ":" + msgId, new WeakReference<>(messageObject));
        }
    }

    static Object lookup(long dialogId, int msgId) {
        if (dialogId == 0L || msgId == 0) return null;
        synchronized (MESSAGES) {
            WeakReference<Object> ref = MESSAGES.get(dialogId + ":" + msgId);
            return ref != null ? ref.get() : null;
        }
    }

    /**
     * Stores {@code displayText} as the message translation and repaints the bubble.
     *
     * @return false when the client object no longer matches what this class expects, in which case
     *         the caller should fall back to the normal translate panel.
     */
    static boolean apply(Object messageObject, String displayText, String toLang) {
        if (messageObject == null || displayText == null) return false;
        try {
            Object owner = ReflectHelper.getObjectField(messageObject, "messageOwner");
            if (owner == null) return false;

            Object text = newTextWithEntities(displayText);
            if (text == null) return false;

            Field translatedField = ReflectHelper.findFieldIfExists(owner.getClass(), "translatedText");
            if (translatedField == null) return false;
            translatedField.set(owner, text);

            Field languageField = ReflectHelper.findFieldIfExists(owner.getClass(), "translatedToLanguage");
            if (languageField != null && toLang != null && !toLang.isEmpty()) {
                languageField.set(owner, toLang);
            }

            Field localField = ReflectHelper.findFieldIfExists(messageObject.getClass(), "translatedLocally");
            if (localField == null) return false;
            localField.set(messageObject, Boolean.TRUE);

            notifyTranslated(messageObject);
            return true;
        } catch (Throwable t) {
            Logger.w("Inline: could not store translation: " + t);
            return false;
        }
    }

    private static Object newTextWithEntities(String displayText) {
        try {
            Class<?> cls = ClassLoad.getClass(CLS_TEXT_WITH_ENTITIES, Utils.classLoader, false);
            if (cls == null) return null;
            Object instance = cls.getDeclaredConstructor().newInstance();
            Field field = ReflectHelper.findFieldIfExists(cls, "text");
            if (field == null) return null;
            field.set(instance, displayText);
            return instance;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Asks the open chat to re-render the bubble. The client's own handler copies the translated
     * fields into the visible cell and rebuilds it, so no view is touched from here.
     */
    private static void notifyTranslated(Object messageObject) {
        final int account = readAccount(messageObject);
        MAIN.post(() -> {
            try {
                Class<?> nc = ClassLoad.getClass(CLS_NOTIFICATION_CENTER, Utils.classLoader, false);
                if (nc == null) return;
                Field idField = ReflectHelper.findFieldIfExists(nc, "messageTranslated");
                if (idField == null) return;
                int id = idField.getInt(null);
                Method getInstance = nc.getDeclaredMethod("getInstance", int.class);
                getInstance.setAccessible(true);
                Object instance = getInstance.invoke(null, account);
                if (instance == null) return;
                Method post = nc.getMethod("postNotificationName", int.class, Object[].class);
                post.invoke(instance, id, new Object[]{messageObject});
            } catch (Throwable t) {
                Logger.w("Inline: could not refresh bubble: " + t);
            }
        });
    }

    private static int readAccount(Object messageObject) {
        try {
            Field field = ReflectHelper.findFieldIfExists(messageObject.getClass(), "currentAccount");
            if (field != null) return field.getInt(messageObject);
        } catch (Throwable ignored) {
        }
        return 0;
    }
}
