package com.magiii.televipnext.features.ui;

import android.view.View;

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
import java.lang.reflect.Modifier;

/**
 * Prevents pulling up at the bottom of a channel to jump to the next unread or recommended channel.
 *
 * <p>Hooks ChatActivity's GridLayoutManagerFixed subclass ({@code scrollVerticallyBy}) to reset
 * {@code pullingDownOffset} to 0 and restore standard {@link View#OVER_SCROLL_ALWAYS} before
 * RecyclerView completes the scroll step (preserving forum topic pull-up via {@code isTopic}),
 * plus a secondary guard on {@code ChatActivity#animateToNextChat()} when available.
 */
public class DisableNextChannel {

    public static boolean isEnable = false;

    private static volatile Method cachedVisAnimSetMethod;

    public static void init() {
        try {
            if (isEnable) return;
            isEnable = true;

            Class<?> chatActClass = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY);
            if (chatActClass == null) {
                Logger.w("DisableNextChannel: ChatActivity class not found");
                return;
            }

            final Field pullingDownOffsetField = findField(
                    chatActClass, Obfuscate.getFieldName("ChatActivity", "pullingDownOffset"), float.class);
            final Field chatListViewField = findField(
                    chatActClass, Obfuscate.getFieldName("ChatActivity", "chatListView"), null);
            final Field isTopicField = findField(
                    chatActClass, Obfuscate.getFieldName("ChatActivity", "isTopic"), boolean.class);
            final Field visAnimField = findField(
                    chatActClass,
                    Obfuscate.getFieldName("ChatActivity", "animatorPullingDownContainerVisibility"),
                    null);
            final String visAnimSetMethodName =
                    Obfuscate.getMethodName("ChatPullingDownVisAnimator", "setValue");

            boolean hookedPrimary = false;
            Class<?> lmClass = ClassLoad.getClass(ClassNames.CHAT_LAYOUT_MANAGER,
                    chatActClass.getClassLoader(), false);
            if (lmClass != null && pullingDownOffsetField != null) {
                String scrollName = Obfuscate.getMethodName(
                        "ChatActivity$ChatLayoutManager", "scrollVerticallyBy");
                String outerFieldName = Obfuscate.getFieldName(
                        "ChatActivity$ChatLayoutManager", "this$0");
                Method scrollMethod = findScrollVerticallyByMethod(lmClass, scrollName);
                final Field outerField = findOuterChatActivityField(lmClass, chatActClass, outerFieldName);

                if (scrollMethod != null && outerField != null) {
                    HMethod.hookMethod(scrollMethod, new BaseMethodHook() {
                        @Override
                        protected void afterMethod(MethodHookParam param) {
                            if (ConfigManager.disableNextChannel == null
                                    || !ConfigManager.disableNextChannel.isEnable()) {
                                return;
                            }
                            Object layoutManager = param.thisObject;
                            if (layoutManager == null) return;
                            try {
                                Object chatActivity = outerField.get(layoutManager);
                                if (chatActivity == null) return;
                                boolean isTopic = isTopicField != null && isTopicField.getBoolean(chatActivity);
                                if (!shouldBlockPullUp(true, isTopic)) return;

                                float offset = pullingDownOffsetField.getFloat(chatActivity);
                                if (!shouldResetOffset(offset)) return;

                                pullingDownOffsetField.setFloat(chatActivity, 0f);

                                if (chatListViewField != null) {
                                    Object lv = chatListViewField.get(chatActivity);
                                    if (lv instanceof View) {
                                        ((View) lv).setOverScrollMode(View.OVER_SCROLL_ALWAYS);
                                    }
                                }

                                if (visAnimField != null && visAnimSetMethodName != null) {
                                    Object anim = visAnimField.get(chatActivity);
                                    if (anim != null) {
                                        Method setM = cachedVisAnimSetMethod;
                                        if (setM == null || !setM.getDeclaringClass().isInstance(anim)) {
                                            setM = findBoolAnimatorSetValueMethod(anim.getClass(), visAnimSetMethodName);
                                            if (setM != null) {
                                                cachedVisAnimSetMethod = setM;
                                            }
                                        }
                                        if (setM != null) {
                                            setM.invoke(anim, Boolean.FALSE, Boolean.FALSE);
                                        }
                                    }
                                }
                            } catch (Throwable t) {
                                Logger.e(t);
                            }
                        }
                    });
                    hookedPrimary = true;
                }
            }

            // Secondary belt-and-suspenders guard on ChatActivity#animateToNextChat()V when resolved
            boolean hookedSecondary = false;
            String animateName = Obfuscate.getMethodName("ChatActivity", "animateToNextChat");
            Method animateMethod = findZeroArgVoidMethod(chatActClass, animateName);
            if (animateMethod != null) {
                HMethod.hookMethod(animateMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (ConfigManager.disableNextChannel == null
                                || !ConfigManager.disableNextChannel.isEnable()) {
                            return;
                        }
                        Object chatActivity = param.thisObject;
                        if (chatActivity == null) return;
                        try {
                            boolean isTopic = isTopicField != null && isTopicField.getBoolean(chatActivity);
                            if (shouldBlockPullUp(true, isTopic)) {
                                param.setResult(null);
                            }
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                });
                hookedSecondary = true;
            }

            if (!hookedPrimary && !hookedSecondary) {
                Logger.w("DisableNextChannel: failed to resolve scrollVerticallyBy or animateToNextChat");
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    static boolean shouldBlockPullUp(boolean enabled, boolean isTopic) {
        return enabled && !isTopic;
    }

    static boolean shouldResetOffset(float pullingDownOffset) {
        return pullingDownOffset != 0f;
    }

    static Method findScrollVerticallyByMethod(Class<?> lmClass, String methodName) {
        if (lmClass == null || methodName == null || methodName.isEmpty()) return null;
        for (Class<?> cur = lmClass; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || !methodName.equals(m.getName())) continue;
                if (m.getReturnType() != int.class) continue;
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 3 && params[0] == int.class
                        && !params[1].isPrimitive() && !params[2].isPrimitive()) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    static Field findOuterChatActivityField(Class<?> lmClass, Class<?> chatActClass, String mappedFieldName) {
        if (lmClass == null || chatActClass == null) return null;
        if (mappedFieldName != null && !mappedFieldName.isEmpty()) {
            Field f = ReflectHelper.findFieldIfExists(lmClass, mappedFieldName);
            if (f != null && !Modifier.isStatic(f.getModifiers()) && chatActClass.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                return f;
            }
        }
        for (Class<?> cur = lmClass; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && chatActClass.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    static Method findBoolAnimatorSetValueMethod(Class<?> animClass, String methodName) {
        if (animClass == null || methodName == null || methodName.isEmpty()) return null;
        for (Class<?> cur = animClass; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Method m = cur.getDeclaredMethod(methodName, boolean.class, boolean.class);
                if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == void.class) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    static Method findZeroArgVoidMethod(Class<?> cls, String methodName) {
        if (cls == null || methodName == null || methodName.isEmpty()) return null;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Method m = cur.getDeclaredMethod(methodName);
                if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == void.class) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    private static Field findField(Class<?> cls, String fieldName, Class<?> expectedType) {
        if (cls == null || fieldName == null || fieldName.isEmpty()) return null;
        Field f = ReflectHelper.findFieldIfExists(cls, fieldName);
        if (f == null || Modifier.isStatic(f.getModifiers())) return null;
        if (expectedType != null && f.getType() != expectedType) return null;
        f.setAccessible(true);
        return f;
    }
}
