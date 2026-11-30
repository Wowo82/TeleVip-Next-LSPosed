package com.magiii.televipnext.features.media;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Allows saving normal voice messages to Downloads by suppressing {@code MessageObject.isVoice()}
 * strictly during {@code ChatActivity.getMessageType(MessageObject)}.
 */
public class VoiceToMusicHook {

    private static final String EXTRA_SUPPRESSION_TOKEN = "voiceToMusicSuppressionToken";
    private static final Object NO_PREVIOUS_TARGET = new Object();

    public static boolean isEnable = false;
    private static final ThreadLocal<Object> SUPPRESS_VOICE_FOR = new ThreadLocal<>();

    public static void init() {
        try {
            if (isEnable) return;

            Class<?> msgObjClass = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
            Class<?> chatActivityClass = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY);
            if (msgObjClass == null || chatActivityClass == null) {
                Logger.w("VoiceToMusicHook: missing MessageObject or ChatActivity class");
                return;
            }

            String getMessageTypeName = Obfuscate.getMethodName("ChatActivity", "getMessageType");
            String isVoiceName = Obfuscate.getMethodName("MessageObject", "isVoice");
            Method getMessageTypeMethod = ReflectHelper.findMethodExactIfExists(
                    chatActivityClass, getMessageTypeName, msgObjClass);
            Method isVoiceMethod = ReflectHelper.findMethodExactIfExists(msgObjClass, isVoiceName);
            if (getMessageTypeMethod == null || isVoiceMethod == null) {
                Logger.w("VoiceToMusicHook: required methods unavailable (getMessageType="
                        + (getMessageTypeMethod != null) + ", isVoice=" + (isVoiceMethod != null)
                        + "); skipping hook to avoid global override");
                return;
            }

            isEnable = true;

            HMethod.hookMethod(getMessageTypeMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    boolean enabled = isFeatureEnabled();
                    Object msgObj = param.args.length > 0 ? param.args[0] : null;
                    boolean viewOnceOrSecret = enabled && msgObj != null && isViewOnceOrSecretVoice(msgObj);
                    Object token = beginSuppression(enabled, msgObj, viewOnceOrSecret);
                    if (token != null) {
                        param.setObjectExtra(EXTRA_SUPPRESSION_TOKEN, token);
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    endSuppression(param.getObjectExtra(EXTRA_SUPPRESSION_TOKEN));
                }
            });

            HMethod.hookMethod(isVoiceMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (shouldSuppressVoice(isFeatureEnabled(), SUPPRESS_VOICE_FOR.get(), param.thisObject)) {
                        param.setResult(false);
                    }
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    static boolean isFeatureEnabled() {
        return ConfigManager.enableVoiceMessageSaving != null
                && ConfigManager.enableVoiceMessageSaving.isEnable();
    }

    static boolean shouldSuppressVoice(boolean enabled, Object target, Object current) {
        return enabled && target != null && current == target;
    }

    static boolean isProtectedTtl(boolean isVoiceOnce, int msgTtl, int mediaTtlSeconds) {
        return isVoiceOnce || msgTtl > 0 || mediaTtlSeconds > 0;
    }

    static Object beginSuppression(boolean enabled, Object msgObj, boolean viewOnceOrSecret) {
        if (!enabled || msgObj == null || viewOnceOrSecret) {
            return null;
        }
        Object prev = SUPPRESS_VOICE_FOR.get();
        SUPPRESS_VOICE_FOR.set(msgObj);
        return prev != null ? prev : NO_PREVIOUS_TARGET;
    }

    static void endSuppression(Object token) {
        if (token == null) {
            return;
        }
        if (token == NO_PREVIOUS_TARGET) {
            SUPPRESS_VOICE_FOR.remove();
        } else {
            SUPPRESS_VOICE_FOR.set(token);
        }
    }

    static Object currentSuppressionTarget() {
        return SUPPRESS_VOICE_FOR.get();
    }

    static void clearSuppressionForTest() {
        SUPPRESS_VOICE_FOR.remove();
    }

    private static boolean isViewOnceOrSecretVoice(Object msgObj) {
        boolean isVoiceOnce = false;
        Object savedTarget = SUPPRESS_VOICE_FOR.get();
        if (savedTarget != null) {
            SUPPRESS_VOICE_FOR.remove();
        }
        try {
            String isVoiceOnceName = Obfuscate.getMethodName("MessageObject", "isVoiceOnce");
            Method isVoiceOnceMethod = ReflectHelper.findMethodExactIfExists(msgObj.getClass(), isVoiceOnceName);
            if (isVoiceOnceMethod != null) {
                Object res = isVoiceOnceMethod.invoke(msgObj);
                if (res instanceof Boolean && (Boolean) res) {
                    isVoiceOnce = true;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (savedTarget != null) {
                SUPPRESS_VOICE_FOR.set(savedTarget);
            }
        }
        if (isVoiceOnce) {
            return true;
        }

        int msgTtl = 0;
        int mediaTtlSeconds = 0;
        try {
            Field ownerField = findFieldWithFallback(msgObj.getClass(), "MessageObject", "messageOwner", "messageOwner");
            Object owner = ownerField != null ? ownerField.get(msgObj) : null;
            if (owner != null) {
                Field ttlField = findFieldWithFallback(owner.getClass(), "TLRPC$Message", "ttl", "ttl");
                if (ttlField != null && ttlField.getType() == int.class) {
                    msgTtl = ttlField.getInt(owner);
                }
                Field mediaField = findFieldWithFallback(owner.getClass(), "TLRPC$Message", "media", "media");
                Object media = mediaField != null ? mediaField.get(owner) : null;
                if (media != null) {
                    Field ttlSecField = ReflectHelper.findFieldIfExists(media.getClass(), "ttl_seconds");
                    if (ttlSecField != null && ttlSecField.getType() == int.class) {
                        mediaTtlSeconds = ttlSecField.getInt(media);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return isProtectedTtl(false, msgTtl, mediaTtlSeconds);
    }

    private static Field findFieldWithFallback(Class<?> cls, String classKey, String fieldKey, String rawName) {
        String mapped = Obfuscate.getFieldName(classKey, fieldKey);
        Field f = mapped != null ? ReflectHelper.findFieldIfExists(cls, mapped) : null;
        if (f == null && rawName != null && !rawName.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, rawName);
        }
        return f;
    }
}
