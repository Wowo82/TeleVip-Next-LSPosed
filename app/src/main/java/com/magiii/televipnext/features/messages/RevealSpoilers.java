package com.magiii.televipnext.features.messages;

import android.text.Layout;
import android.text.Spanned;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.ghostMode.HidePhone;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Stack;

/**
 * Automatically reveals Telegram text and media spoilers so spoiler-masked messages, captions,
 * photos, videos, and notifications appear like normal messages without tapping to reveal.
 * <p>
 * Preserves:
 * <ul>
 *   <li>Message compose / edit inputs ({@link EditText}) so you still preview spoilers you write.</li>
 *   <li>TeleVip's own {@link HidePhone} spoiler mode on Settings / Profile phone rows.</li>
 *   <li>View-Once / TTL secret media and Paid Stars media ({@code needDrawBluredPreview()}).</li>
 *   <li>Telegram's account-level 18+ sensitive media filter ({@code isHiddenSensitive()}).</li>
 *   <li>Outgoing media spoiler flags when editing captions or retrying failed sends.</li>
 * </ul>
 */
public class RevealSpoilers {

    public static volatile boolean loaded;

    private static final ThreadLocal<Integer> MEDIA_SPOILER_BYPASS_DEPTH = new ThreadLocal<>();

    private static volatile Field messageOwnerField;
    private static volatile Field messageTextField;
    private static volatile Field messageMediaField;
    private static volatile Field mediaSpoilerField;
    private static volatile Method needDrawBluredPreviewMethod;
    private static volatile Method isHiddenSensitiveMethod;

    public static boolean isEnabled() {
        return ConfigManager.revealSpoilers != null && ConfigManager.revealSpoilers.isEnable();
    }

    public static void init() {
        if (loaded) return;
        synchronized (RevealSpoilers.class) {
            if (loaded) return;
            boolean anyHooked = false;
            try {
                anyHooked |= hookTextSpoilers();
            } catch (Throwable t) {
                Logger.e(t);
            }
            try {
                anyHooked |= hookMediaSpoilers();
            } catch (Throwable t) {
                Logger.e(t);
            }
            try {
                anyHooked |= hookNotificationSpoilers();
            } catch (Throwable t) {
                Logger.e(t);
            }
            if (anyHooked) {
                loaded = true;
            }
        }
    }

    /**
     * Text spoilers (chat bubbles, captions, replies, chat list previews, PhotoViewer captions,
     * story captions, action messages, shared links, translations) all funnel through the master
     * 8-argument {@code SpoilerEffect.addSpoilers(...)}.
     */
    private static boolean hookTextSpoilers() {
        Class<?> spoilerEffectCls = ClassLoad.getClass(ClassNames.SPOILER_EFFECT);
        if (spoilerEffectCls == null) return false;

        String methodName = Obfuscate.getMethodName("SpoilerEffect", "addSpoilers");
        Method target = findMasterAddSpoilersMethod(spoilerEffectCls, methodName);
        if (target == null) return false;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!isEnabled()) return;
                Object viewArg = param.args.length > 0 ? param.args[0] : null;
                if (shouldPreserveTextSpoiler(viewArg)) return;
                // Mirror SpoilerEffect.addSpoilers tail cleanup so recycled effects don't linger in pool
                if (viewArg instanceof TextView && param.args.length > 5 && param.args[5] instanceof Stack) {
                    try {
                        ((Stack<?>) param.args[5]).clear();
                    } catch (Throwable ignored) {
                    }
                }
                param.setResult(null);
            }
        });
        return true;
    }

    /**
     * Media spoilers (photos, videos, GIFs, albums, chat list thumbs, pinned bar, shared media,
     * link previews, audio covers, calendar) are gated by {@code MessageObject.hasMediaSpoilers()}.
     */
    private static boolean hookMediaSpoilers() {
        Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
        if (msgObjCls == null) return false;

        Method hasMediaSpoilersMethod = findZeroArgBooleanMethod(
                msgObjCls, Obfuscate.getMethodName("MessageObject", "hasMediaSpoilers"));
        Method blurMethod = findZeroArgBooleanMethod(
                msgObjCls, Obfuscate.getMethodName("MessageObject", "needDrawBluredPreview"));
        Method sensMethod = findZeroArgBooleanMethod(
                msgObjCls, Obfuscate.getMethodName("MessageObject", "isHiddenSensitive"));
        Field ownerF = findFieldInHierarchy(msgObjCls, Obfuscate.getFieldName("MessageObject", "messageOwner"));

        // Fail-safe: require all guard methods and fields so View-Once / Paid Stars / 18+ media
        // can never be misclassified as a regular user spoiler.
        if (hasMediaSpoilersMethod == null || blurMethod == null || sensMethod == null || ownerF == null) {
            return false;
        }

        Class<?> tlMsgCls = ownerF.getType();
        Field mediaF = findFieldInHierarchy(tlMsgCls, Obfuscate.getFieldName("TLRPC$Message", "media"));
        Field msgTextF = findFieldInHierarchy(tlMsgCls, Obfuscate.getFieldName("TLRPC$Message", "message"));
        if (mediaF == null) return false;

        Class<?> tlMediaCls = mediaF.getType();
        Field spoilerF = findFieldInHierarchy(tlMediaCls, Obfuscate.getFieldName("TLRPC$MessageMedia", "spoiler"));
        if (spoilerF == null) return false;

        messageOwnerField = ownerF;
        messageTextField = msgTextF;
        messageMediaField = mediaF;
        mediaSpoilerField = spoilerF;
        needDrawBluredPreviewMethod = blurMethod;
        isHiddenSensitiveMethod = sensMethod;

        hookMediaSpoilerBypassGuards(msgObjCls);

        HMethod.hookMethod(hasMediaSpoilersMethod, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!isEnabled() || !Boolean.TRUE.equals(param.getResult())) return;
                if (isMediaSpoilerBypassActive()) return;
                Object msgObj = param.thisObject;
                if (msgObj == null) return;
                try {
                    if (shouldSuppressMediaSpoiler(msgObj)) {
                        param.setResult(false);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
        return true;
    }

    /**
     * Keeps {@code MessageObject.hasMediaSpoilers()} returning the true value during outgoing
     * caption edits and message retries so Telegram servers never lose the spoiler flag.
     */
    private static void hookMediaSpoilerBypassGuards(Class<?> msgObjCls) {
        BaseMethodHook bypassHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                enterMediaSpoilerBypass();
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                exitMediaSpoilerBypass();
            }
        };

        Class<?> smhCls = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER);
        if (smhCls != null) {
            String retryName = Obfuscate.getMethodName("SendMessagesHelper", "retrySendMessage");
            Method retryMethod = findRetrySendMessageMethod(smhCls, retryName, msgObjCls);
            if (retryMethod != null) {
                HMethod.hookMethod(retryMethod, bypassHook);
            }
        }

        Class<?> enterViewCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY_ENTER_VIEW);
        if (enterViewCls != null) {
            String doneEditName = Obfuscate.getMethodName("ChatActivityEnterView", "doneEditingMessage");
            for (Method m : findMethodsByName(enterViewCls, doneEditName)) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == void.class
                        && (m.getParameterCount() == 0
                                || (m.getParameterCount() == 1 && m.getParameterTypes()[0] == boolean.class))) {
                    HMethod.hookMethod(m, bypassHook);
                }
            }
        }
    }

    /**
     * Reveals spoiler text in Android push notifications instead of masking characters with blocks.
     */
    private static boolean hookNotificationSpoilers() {
        Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATIONS_CONTROLLER);
        Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
        if (ncCls == null || msgObjCls == null) return false;

        String methodName = Obfuscate.getMethodName("NotificationsController", "replaceSpoilers");
        Method target = findSingleArgStringMethod(ncCls, methodName, msgObjCls);
        if (target == null) return false;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!isEnabled() || param.getResult() == null) return;
                Object msgObj = param.args.length > 0 ? param.args[0] : null;
                String raw = extractRawMessageText(msgObj);
                if (raw != null) {
                    param.setResult(raw);
                }
            }
        });
        return true;
    }

    static boolean shouldPreserveTextSpoiler(Object viewArg) {
        if (viewArg instanceof EditText) {
            return true;
        }
        if (viewArg instanceof View) {
            try {
                if (HidePhone.isSpoilerView((View) viewArg)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    static boolean shouldSuppressMediaSpoiler(
            boolean rawMediaSpoiler,
            boolean needDrawBluredPreview,
            boolean isHiddenSensitive,
            boolean bypassActive) {
        return rawMediaSpoiler && !needDrawBluredPreview && !isHiddenSensitive && !bypassActive;
    }

    private static boolean shouldSuppressMediaSpoiler(Object msgObj) throws Throwable {
        Field ownerF = messageOwnerField;
        Field mediaF = messageMediaField;
        Field spoilerF = mediaSpoilerField;
        Method blurM = needDrawBluredPreviewMethod;
        Method sensM = isHiddenSensitiveMethod;
        if (ownerF == null || mediaF == null || spoilerF == null || blurM == null || sensM == null) {
            return false;
        }
        Object owner = ownerF.get(msgObj);
        if (owner == null) return false;
        Object media = mediaF.get(owner);
        if (media == null) return false;
        if (!spoilerF.getBoolean(media)) return false;

        enterMediaSpoilerBypass();
        try {
            boolean needBlur = Boolean.TRUE.equals(blurM.invoke(msgObj));
            if (needBlur) return false;
            boolean hiddenSens = Boolean.TRUE.equals(sensM.invoke(msgObj));
            return shouldSuppressMediaSpoiler(true, false, hiddenSens, false);
        } finally {
            exitMediaSpoilerBypass();
        }
    }

    private static String extractRawMessageText(Object msgObj) {
        if (msgObj == null) return null;
        try {
            Field ownerF = messageOwnerField;
            Field textF = messageTextField;
            if (ownerF == null) {
                ownerF = findFieldInHierarchy(msgObj.getClass(), Obfuscate.getFieldName("MessageObject", "messageOwner"));
                if (ownerF != null) messageOwnerField = ownerF;
            }
            if (ownerF == null) return null;
            Object owner = ownerF.get(msgObj);
            if (owner == null) return null;
            if (textF == null) {
                textF = findFieldInHierarchy(owner.getClass(), Obfuscate.getFieldName("TLRPC$Message", "message"));
                if (textF != null) messageTextField = textF;
            }
            if (textF == null) return null;
            Object val = textF.get(owner);
            return val instanceof String ? (String) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void enterMediaSpoilerBypass() {
        Integer cur = MEDIA_SPOILER_BYPASS_DEPTH.get();
        MEDIA_SPOILER_BYPASS_DEPTH.set((cur != null ? cur : 0) + 1);
    }

    static void exitMediaSpoilerBypass() {
        Integer cur = MEDIA_SPOILER_BYPASS_DEPTH.get();
        int next = (cur != null ? cur : 0) - 1;
        if (next <= 0) {
            MEDIA_SPOILER_BYPASS_DEPTH.remove();
        } else {
            MEDIA_SPOILER_BYPASS_DEPTH.set(next);
        }
    }

    static boolean isMediaSpoilerBypassActive() {
        Integer cur = MEDIA_SPOILER_BYPASS_DEPTH.get();
        return cur != null && cur > 0;
    }

    static Method findMasterAddSpoilersMethod(Class<?> cls, String preferredName) {
        if (cls == null) return null;
        Method fallback = null;
        for (Method m : cls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length != 8) continue;
            if (p[0] == View.class
                    && p[1] == Layout.class
                    && p[2] == int.class
                    && p[3] == int.class
                    && p[4] == Spanned.class
                    && p[5] == Stack.class
                    && (p[6] == List.class || p[6] == ArrayList.class)
                    && p[7] == ArrayList.class) {
                if (preferredName != null && preferredName.equals(m.getName())) {
                    m.setAccessible(true);
                    return m;
                }
                if (fallback == null) fallback = m;
            }
        }
        if (fallback != null) fallback.setAccessible(true);
        return fallback;
    }

    static Method findRetrySendMessageMethod(Class<?> smhCls, String name, Class<?> msgObjCls) {
        if (smhCls == null || name == null || name.isEmpty() || msgObjCls == null) return null;
        for (Class<?> cur = smhCls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers())
                        || !name.equals(m.getName())
                        || m.getReturnType() != boolean.class
                        || m.getParameterCount() != 3) {
                    continue;
                }
                boolean hasLong = false;
                boolean hasBool = false;
                boolean hasMsgObj = false;
                for (Class<?> pt : m.getParameterTypes()) {
                    if (pt == long.class) hasLong = true;
                    else if (pt == boolean.class) hasBool = true;
                    else if (pt == msgObjCls) hasMsgObj = true;
                }
                if (hasLong && hasBool && hasMsgObj) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Method findZeroArgBooleanMethod(Class<?> cls, String name) {
        if (cls == null || name == null || name.isEmpty()) return null;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        && name.equals(m.getName())
                        && m.getParameterCount() == 0
                        && m.getReturnType() == boolean.class) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Method findSingleArgStringMethod(Class<?> cls, String name, Class<?> paramType) {
        if (cls == null || name == null || name.isEmpty() || paramType == null) return null;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (name.equals(m.getName())
                        && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == paramType
                        && m.getReturnType() == String.class) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static List<Method> findMethodsByName(Class<?> cls, String name) {
        List<Method> result = new ArrayList<>();
        if (cls == null || name == null || name.isEmpty()) return result;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (name.equals(m.getName())) {
                    m.setAccessible(true);
                    result.add(m);
                }
            }
            if (!result.isEmpty()) break;
        }
        return result;
    }

    private static Field findFieldInHierarchy(Class<?> cls, String name) {
        if (cls == null || name == null || name.isEmpty()) return null;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }
}
