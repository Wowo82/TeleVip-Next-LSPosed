package com.magiii.televipnext.features.other;

import android.view.View;
import android.widget.FrameLayout;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Isolates Telegram's server-validated story posting pipeline from {@code LocalPremiumStatus}
 * so non-Premium accounts do not trigger server rejections (e.g. {@code PREMIUM_ACCOUNT_REQUIRED},
 * {@code STORY_PERIOD_INVALID}, {@code STORIES_TOO_MUCH}, {@code STORY_CAPTION_TOO_LONG}),
 * while leaving genuine Telegram Premium accounts completely unaffected.
 */
final class StoryPostingPremiumGuard {

    static final int DEFAULT_STORY_PERIOD_SECONDS = 86400;
    static final int TL_SEND_STORY_FLAG_PERIOD = 1 << 3;

    private static final String EXTRA_SCOPE_ENTERED = "televip.story.realPremiumEntered";

    private static volatile boolean initialized = false;

    private StoryPostingPremiumGuard() {}

    static void init() {
        if (initialized) return;
        initialized = true;
        try {
            Set<Method> hooked = new HashSet<>();
            hookMessagesControllerGates(hooked);
            hookStoriesControllerLimit(hooked);
            hookStoryPrivacyAndMultiSelector(hooked);
            hookUploadingStoryRequest(hooked);
            hookCaptionLimitsAndPeriodPicker(hooked);
            hookPaintWidgetLimits(hooked);
            hookOutgoingSendStoryRequest();
        } catch (Throwable t) {
            initialized = false;
            Logger.e(t);
        }
    }

    private static void hookMessagesControllerGates(Set<Method> hooked) {
        Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
        if (mcCls == null) return;

        Predicate<Method> zeroArgBool = m ->
                !Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 0
                        && m.getReturnType() == boolean.class;

        hookRealPremiumScope(mcCls, Obfuscate.getMethodName("MessagesController", "storiesEnabled"),
                zeroArgBool, null, hooked);
        hookRealPremiumScope(mcCls, Obfuscate.getMethodName("MessagesController", "storyEntitiesAllowed"),
                zeroArgBool, null, hooked);
    }

    private static void hookStoriesControllerLimit(Set<Method> hooked) {
        Class<?> scCls = ClassLoad.getClass(ClassNames.STORIES_CONTROLLER, Utils.classLoader, false);
        if (scCls == null) return;

        hookRealPremiumScope(
                scCls,
                Obfuscate.getMethodName("StoriesController", "checkStoryLimit"),
                m -> !Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 0
                        && !m.getReturnType().isPrimitive()
                        && m.getReturnType() != void.class,
                null,
                hooked);
    }

    private static void hookStoryPrivacyAndMultiSelector(Set<Method> hooked) {
        Class<?> selCls = ClassLoad.getClass(ClassNames.STORY_PRIVACY_SELECTOR, Utils.classLoader, false);
        if (selCls != null) {
            hookRealPremiumScope(
                    selCls,
                    Obfuscate.getMethodName("StoryPrivacySelector", "applySaved"),
                    m -> Modifier.isStatic(m.getModifiers())
                            && m.getReturnType() == void.class
                            && m.getParameterCount() == 2
                            && m.getParameterTypes()[0] == int.class
                            && !m.getParameterTypes()[1].isPrimitive(),
                    null,
                    hooked);
        }

        Class<?> entryCls = ClassLoad.getClass(ClassNames.STORY_ENTRY, Utils.classLoader, false);
        if (entryCls != null) {
            hookRealPremiumScope(
                    entryCls,
                    Obfuscate.getMethodName("StoryEntry", "setupMultipleStoriesSelector"),
                    m -> !Modifier.isStatic(m.getModifiers())
                            && m.getParameterCount() == 0
                            && m.getReturnType() == void.class,
                    null,
                    hooked);
        }
    }

    private static void hookUploadingStoryRequest(Set<Method> hooked) {
        Class<?> upCls = ClassLoad.getClass(ClassNames.UPLOADING_STORY, Utils.classLoader, false);
        if (upCls == null) return;

        hookRealPremiumScope(
                upCls,
                Obfuscate.getMethodName("StoriesController$UploadingStory", "sendUploadedRequest"),
                m -> !Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == void.class
                        && m.getParameterCount() == 1
                        && !m.getParameterTypes()[0].isPrimitive(),
                null,
                hooked);
    }

    private static void hookCaptionLimitsAndPeriodPicker(Set<Method> hooked) {
        Class<?> ccvCls = ClassLoad.getClass(ClassNames.CAPTION_CONTAINER_VIEW, Utils.classLoader, false);
        if (ccvCls != null) {
            hookRealPremiumScope(
                    ccvCls,
                    Obfuscate.getMethodName("CaptionContainerView", "getCaptionLimit"),
                    m -> !Modifier.isStatic(m.getModifiers())
                            && m.getParameterCount() == 0
                            && m.getReturnType() == int.class,
                    null,
                    hooked);
        }

        Class<?> periodClickCls = ClassLoad.getClass(
                ClassNames.CAPTION_STORY_PERIOD_CLICK, Utils.classLoader, false);
        Class<?> captionStoryCls = ClassLoad.getClass(
                ClassNames.CAPTION_STORY, Utils.classLoader, false);
        if (periodClickCls == null) return;

        String clickMethod = Obfuscate.getMethodName("CaptionStory$PeriodClick", "onClick");
        boolean isUnmerged = FrameLayout.class.isAssignableFrom(periodClickCls)
                || (captionStoryCls != null && periodClickCls.equals(captionStoryCls));
        if (isUnmerged) {
            hookRealPremiumScope(
                    periodClickCls,
                    clickMethod,
                    m -> m.getReturnType() == void.class && m.getParameterCount() >= 1,
                    null,
                    hooked);
        } else if (captionStoryCls != null) {
            // R8 horizontally merges View.OnClickListener lambdas: filter by captured CaptionStory receiver.
            Field[] refFields = collectReferenceFields(periodClickCls);
            if (refFields.length > 0) {
                hookRealPremiumScope(
                        periodClickCls,
                        clickMethod,
                        m -> !Modifier.isStatic(m.getModifiers())
                                && m.getReturnType() == void.class
                                && m.getParameterCount() == 1
                                && View.class.isAssignableFrom(m.getParameterTypes()[0]),
                        receiver -> holdsInstanceOf(receiver, refFields, captionStoryCls),
                        hooked);
            }
        }
    }

    private static void hookPaintWidgetLimits(Set<Method> hooked) {
        Class<?> delegateCls = ClassLoad.getClass(
                ClassNames.STORY_PAINT_WIDGET_DELEGATE, Utils.classLoader, false);
        if (delegateCls != null) {
            hookRealPremiumScope(
                    delegateCls,
                    Obfuscate.getMethodName("PaintView$22", "canClickWidget"),
                    m -> !Modifier.isStatic(m.getModifiers())
                            && m.getReturnType() == boolean.class
                            && m.getParameterCount() == 1,
                    null,
                    hooked);
        }

        Class<?> linkClickCls = ClassLoad.getClass(
                ClassNames.STORY_PAINT_LINK_CLICK, Utils.classLoader, false);
        Class<?> paintViewCls = ClassLoad.getClass(
                ClassNames.STORY_PAINT_VIEW, Utils.classLoader, false);
        if (linkClickCls == null) return;

        String linkMethod = Obfuscate.getMethodName("PaintView$LinkClick", "run");
        boolean isUnmerged = paintViewCls != null && linkClickCls.equals(paintViewCls);
        if (isUnmerged) {
            hookRealPremiumScope(
                    linkClickCls,
                    linkMethod,
                    m -> m.getParameterCount() >= 1,
                    null,
                    hooked);
        } else if (paintViewCls != null) {
            Field[] refFields = collectReferenceFields(linkClickCls);
            if (refFields.length > 0) {
                Class<?>[] targets = delegateCls != null
                        ? new Class<?>[]{paintViewCls, delegateCls}
                        : new Class<?>[]{paintViewCls};
                hookRealPremiumScope(
                        linkClickCls,
                        linkMethod,
                        m -> !Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1,
                        receiver -> holdsInstanceOf(receiver, refFields, targets),
                        hooked);
            }
        }
    }

    private static void hookOutgoingSendStoryRequest() {
        Class<?> cmClass = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
        if (cmClass == null) return;

        Class<?> tlObjCls = ClassLoad.getClass(ClassNames.TL_OBJECT, Utils.classLoader, false);
        Class<?> reqDelCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
        Class<?> reqDelTsCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE_TIMESTAMP, Utils.classLoader, false);
        Class<?> quickAckCls = ClassLoad.getClass(ClassNames.QUICK_ACK_DELEGATE, Utils.classLoader, false);
        Class<?> writeSockCls = ClassLoad.getClass(ClassNames.WRITE_TO_SOCKET_DELEGATE, Utils.classLoader, false);
        if (tlObjCls == null || reqDelCls == null) return;

        String methodName = Obfuscate.getMethodName("ConnectionsManager", "sendRequestInternal");
        Object[] paramsAndHook = ArgsResolver.merge(
                "sendRequestInternal",
                new Class[]{tlObjCls, reqDelCls, reqDelTsCls, quickAckCls, writeSockCls,
                        int.class, int.class, int.class, boolean.class, int.class},
                new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        handleOutgoingSendStory(param);
                    }
                });
        if (paramsAndHook == null) return;

        HMethod.hookMethod(cmClass, methodName, paramsAndHook);
    }

    private static void handleOutgoingSendStory(BaseMethodHook.MethodHookParam param) {
        try {
            if (!TelePremium.isLocalPremiumEnabled()
                    || param.args == null || param.args.length == 0) {
                return;
            }
            Object req = param.args[0];
            if (!ClassLoad.isTlInstance(req, ClassNames.TL_STORIES_SEND_STORY, "TL_stories_sendStory")) {
                return;
            }
            int account = getAccountIndex(param.thisObject);
            if (TelePremium.isRealServerPremium(account)) {
                return;
            }
            String flagsField = Obfuscate.getFieldName("TL_stories$TL_stories_sendStory", "flags");
            String periodField = Obfuscate.getFieldName("TL_stories$TL_stories_sendStory", "period");
            String peerField = Obfuscate.getFieldName("TL_stories$TL_stories_sendStory", "peer");
            sanitizePersonalStoryPeriod(
                    req,
                    flagsField,
                    periodField,
                    peerField,
                    peer -> ClassLoad.isTlInstance(peer, ClassNames.TL_INPUT_PEER_CHANNEL, "TL_inputPeerChannel"));
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    /**
     * Strips non-default story period (flag bit 3) on personal non-Premium {@code TL_stories_sendStory}
     * requests (e.g. stale drafts or retries created before this guard) while preserving channel stories.
     */
    static boolean sanitizePersonalStoryPeriod(
            Object sendStoryReq,
            String flagsFieldName,
            String periodFieldName,
            String peerFieldName,
            Predicate<Object> isChannelPeer) {
        if (sendStoryReq == null || flagsFieldName == null || periodFieldName == null) {
            return false;
        }
        Class<?> cls = sendStoryReq.getClass();
        if (peerFieldName != null && isChannelPeer != null) {
            Field peerField = ReflectHelper.findFieldIfExists(cls, peerFieldName);
            if (peerField != null) {
                try {
                    Object peer = peerField.get(sendStoryReq);
                    if (peer != null && isChannelPeer.test(peer)) {
                        return false;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        Field flagsField = ReflectHelper.findFieldIfExists(cls, flagsFieldName);
        Field periodField = ReflectHelper.findFieldIfExists(cls, periodFieldName);
        if (flagsField == null || periodField == null) {
            return false;
        }
        try {
            int flags = flagsField.getInt(sendStoryReq);
            int period = periodField.getInt(sendStoryReq);
            if ((flags & TL_SEND_STORY_FLAG_PERIOD) != 0 && period != DEFAULT_STORY_PERIOD_SECONDS) {
                flagsField.setInt(sendStoryReq, flags & ~TL_SEND_STORY_FLAG_PERIOD);
                periodField.setInt(sendStoryReq, DEFAULT_STORY_PERIOD_SECONDS);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void hookRealPremiumScope(
            Class<?> cls,
            String methodName,
            Predicate<Method> methodFilter,
            Predicate<Object> receiverFilter,
            Set<Method> hooked) {
        if (cls == null || methodName == null || methodName.isEmpty()) return;
        for (Method m : cls.getDeclaredMethods()) {
            if (!methodName.equals(m.getName())) continue;
            if (methodFilter != null && !methodFilter.test(m)) continue;
            if (!hooked.add(m)) continue;

            HMethod.hookMethod(m, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!TelePremium.isLocalPremiumEnabled()) return;
                    if (receiverFilter != null && !receiverFilter.test(param.thisObject)) return;
                    TelePremium.enterRealPremiumScope();
                    param.setObjectExtra(EXTRA_SCOPE_ENTERED, Boolean.TRUE);
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(param.getObjectExtra(EXTRA_SCOPE_ENTERED))) {
                        TelePremium.exitRealPremiumScope();
                    }
                }
            });
        }
    }

    static Field[] collectReferenceFields(Class<?> cls) {
        if (cls == null) return new Field[0];
        List<Field> out = new ArrayList<>();
        for (Field f : cls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            f.setAccessible(true);
            out.add(f);
        }
        return out.toArray(new Field[0]);
    }

    static boolean holdsInstanceOf(Object receiver, Field[] refFields, Class<?>... expectedTypes) {
        if (receiver == null || refFields == null || expectedTypes == null) return false;
        for (Field f : refFields) {
            try {
                Object val = f.get(receiver);
                if (val == null) continue;
                for (Class<?> expected : expectedTypes) {
                    if (expected != null && expected.isInstance(val)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static int getAccountIndex(Object connectionsManager) {
        if (connectionsManager != null) {
            try {
                Field f = ReflectHelper.findFieldIfExists(connectionsManager.getClass(), "currentAccount");
                if (f != null) {
                    return f.getInt(connectionsManager);
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            return UserConfig.getSelectedAccount();
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
