package com.magiii.televipnext.features.other;

import android.app.Activity;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.Toast;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.settings.ui.ForwardModePickerSheet;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.FileLoader;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.UserConfig;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import com.magiii.televipnext.xposed.XposedCompat;
import com.magiii.televipnext.xposed.ReflectHelper;

/**
 * Intercepts forwarding in {@code SendMessagesHelper} to bypass restricted-chat copy
 * restrictions when Removes Content-Saving is enabled and present the interactive
 * {@link ForwardModePickerSheet} (Native Forward / Message Only / With Source Info) with
 * customizable {@link CopyAttributionFormatter} attribution when enabled.
 */
public class ForwardAsCopyHelper {

    static final int RESULT_OK = 0;
    static final int RESULT_MISSING_MEDIA = 1;
    static final int RESULT_SEND_FAILED = 2;

    private static final int[] MEDIA_DIRS = {4, 5, 2, 3, 0, 1, 6, 100, 101};
    private static final int MIN_FALLBACK_PHOTO_DIM = 320;

    private static final long POLL_INTERVAL_MS = 400L;
    private static final long RETRIGGER_DOWNLOAD_MS = 15_000L;
    private static final long DEFAULT_DOWNLOAD_TIMEOUT_MS = 90_000L;
    private static final long LARGE_DOWNLOAD_TIMEOUT_MS = 180_000L;
    private static final long LARGE_MEDIA_THRESHOLD_BYTES = 20_000_000L;

    private static final class MainHandlerHolder {
        static final Handler INSTANCE = new Handler(Looper.getMainLooper());
    }
    private static final ScheduledExecutorService DOWNLOAD_POLL_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "TeleVip-ForwardDownload");
                t.setDaemon(true);
                return t;
            });

    private static final ThreadLocal<Boolean> BYPASS_INTERCEPT = new ThreadLocal<>();
    private static final ThreadLocal<ChatForwardPanelSnapshot> ACTIVE_CHAT_PANEL = new ThreadLocal<>();
    private static final CopyOnWriteArrayList<PendingForwardTask> ACTIVE_PENDING_TASKS = new CopyOnWriteArrayList<>();
    private static PendingForwardBatch activePickerBatch = null;
    private static boolean initialized = false;
    private static volatile Field cachedOwnerField = null;
    private static volatile boolean ownerFieldScanned = false;
    private static volatile Method cachedLoadDocMethod = null;
    private static volatile Method cachedLoadImageMethod = null;
    private static volatile Method cachedGetForPhotoMethod = null;
    private static volatile Method cachedGetLocalFileMethod = null;
    private static volatile Method cachedGetDirMethod = null;
    private static volatile boolean getDirMethodScanned = false;

    public static void init() {
        if (initialized) return;
        initialized = true;

        try {
            Class<?> smhClass = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
            if (smhClass == null) return;

            String fwdName = Obfuscate.getMethodName("SendMessagesHelper", "sendMessageForward");
            if (fwdName == null || "sendMessageForward".equals(fwdName)) {
                fwdName = "sendMessage";
            }

            XposedCompat.hookAllMethods(smhClass, fwdName, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(BYPASS_INTERCEPT.get())) {
                        return;
                    }
                    boolean removeSaving = ConfigManager.removesContentSaving != null
                            && ConfigManager.removesContentSaving.isEnable();
                    CopyAttributionFormatter.Config attrConfig = CopyAttributionConfig.load();
                    boolean attrEnabled = attrConfig.enabled;
                    if (!removeSaving && !attrEnabled) {
                        return;
                    }
                    if (param.args == null || param.args.length < 6) return;
                    if (!(param.args[0] instanceof ArrayList) || !(param.args[1] instanceof Long)
                            || !(param.args[2] instanceof Boolean) || !(param.args[3] instanceof Boolean)) {
                        return;
                    }

                    @SuppressWarnings("unchecked")
                    ArrayList<Object> messages = (ArrayList<Object>) param.args[0];
                    if (messages == null || messages.isEmpty()) return;

                    long peer = (Long) param.args[1];
                    boolean forwardFromMyName = (Boolean) param.args[2];
                    boolean hideCaption = (Boolean) param.args[3];
                    boolean notify = param.args.length > 4 && param.args[4] instanceof Boolean ? (Boolean) param.args[4] : true;
                    int scheduleDate = param.args.length > 5 && param.args[5] instanceof Integer ? (Integer) param.args[5] : 0;
                    int scheduleRepeat = param.args.length > 6 && param.args[6] instanceof Integer ? (Integer) param.args[6] : 0;
                    Object replyToTopMsg = extractReplyToTopMsg(param.args);
                    long monoForumPeer = extractMonoForumPeer(param.args);

                    boolean copyNormalFallback = attrEnabled && !forwardFromMyName;
                    int account = resolveAccount(param.thisObject);

                    ArrayList<Object> restrictedMsgs = new ArrayList<>();
                    ArrayList<Object> normalMsgs = new ArrayList<>();
                    ArrayList<Object> restrictedCopy = new ArrayList<>();
                    ArrayList<Object> normalCopy = new ArrayList<>();
                    ArrayList<Object> passthrough = new ArrayList<>();
                    for (Object msgObj : messages) {
                        if (msgObj == null) continue;
                        if (isRestrictedMessage(msgObj, account)) {
                            restrictedMsgs.add(msgObj);
                            if (removeSaving) {
                                restrictedCopy.add(msgObj);
                            } else {
                                passthrough.add(msgObj);
                            }
                        } else {
                            normalMsgs.add(msgObj);
                            if (copyNormalFallback) {
                                normalCopy.add(msgObj);
                            } else {
                                passthrough.add(msgObj);
                            }
                        }
                    }

                    if (CopyAttributionFormatter.shouldShowForwardPicker(attrConfig.enabled, forwardFromMyName)) {
                        boolean allowNative = !normalMsgs.isEmpty();
                        boolean hasAnyHandled = allowNative || (!restrictedMsgs.isEmpty() && removeSaving);
                        Method hookedMethod = param.method instanceof Method ? (Method) param.method : null;
                        if (hasAnyHandled && hookedMethod != null && showInteractiveForwardPicker(
                                param.thisObject, hookedMethod, param.args, restrictedMsgs, normalMsgs,
                                removeSaving, allowNative, peer, hideCaption, notify,
                                scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, attrConfig)) {
                            param.setResult(0);
                            return;
                        }
                    }

                    if (restrictedCopy.isEmpty() && normalCopy.isEmpty()) return;

                    if (!restrictedCopy.isEmpty()) {
                        sendCopies(param.thisObject, restrictedCopy, peer, forwardFromMyName, hideCaption,
                                notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, false, attrConfig);
                    }
                    if (!normalCopy.isEmpty()) {
                        sendCopies(param.thisObject, normalCopy, peer, forwardFromMyName, hideCaption,
                                notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, true, attrConfig);
                    }

                    if (passthrough.isEmpty()) {
                        param.setResult(0);
                    } else {
                        param.args[0] = passthrough;
                    }
                }
            });
            initForwardFromMyNameHook(smhClass);
            initPlusShareForwardHook(smhClass);
            initChatForwardPanelHook();
            initFileLoadNotificationHook();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void initFileLoadNotificationHook() {
        try {
            Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATION_CENTER, Utils.classLoader, false);
            if (ncCls == null) return;
            String postName = Obfuscate.getMethodName("NotificationCenter", "postNotificationName");
            if (TextUtils.isEmpty(postName)) postName = "postNotificationName";
            XposedCompat.hookAllMethods(ncCls, postName, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (ACTIVE_PENDING_TASKS.isEmpty() || param.args == null || param.args.length < 2) {
                        return;
                    }
                    Object[] payload = null;
                    if (param.args[1] instanceof Object[]) {
                        payload = (Object[]) param.args[1];
                    } else if (param.args[0] instanceof Object[]) {
                        payload = (Object[]) param.args[0];
                    }
                    if (payload == null || payload.length < 2 || !(payload[0] instanceof String)) {
                        return;
                    }
                    String fileName = (String) payload[0];
                    if (payload[1] instanceof File) {
                        for (PendingForwardTask task : ACTIVE_PENDING_TASKS) {
                            task.onFileLoaded(fileName);
                        }
                    } else if (payload[1] instanceof Integer) {
                        int state = (Integer) payload[1];
                        for (PendingForwardTask task : ACTIVE_PENDING_TASKS) {
                            task.onFileLoadFailed(fileName, state);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    /**
     * Intercepts Plus Messenger's custom {@code processForwardFromMyName(ArrayList, long)} path
     * ("Forward without quote") only for restricted ({@code noforwards}) messages so they are
     * copied and re-uploaded locally, while leaving non-restricted messages on the native fast path.
     */
    private static void initForwardFromMyNameHook(Class<?> smhClass) {
        try {
            String mapped = Obfuscate.getMethodName("SendMessagesHelper", "processForwardFromMyName");
            String methodName = TextUtils.isEmpty(mapped) ? "processForwardFromMyName" : mapped;
            Method target = ReflectHelper.findMethodExactIfExists(
                    smhClass, methodName, ArrayList.class, long.class);
            if (target == null && !"processForwardFromMyName".equals(methodName)) {
                target = ReflectHelper.findMethodExactIfExists(
                        smhClass, "processForwardFromMyName", ArrayList.class, long.class);
            }
            if (target == null || Modifier.isStatic(target.getModifiers())
                    || target.getReturnType() != void.class) {
                return;
            }

            XposedCompat.hookMethod(target, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2) {
                        return;
                    }
                    interceptRestrictedCopyForward(param, smhClass, true, true, 0, null);
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    /**
     * Intercepts Plus Messenger's {@code ShareAlert} copy-forward helper
     * ({@code PlusForwardHelper.processForwardFromMyName(ArrayList, long, boolean, int, MessageObject)})
     * triggered whenever Quote is unchecked or Edit is checked, routing restricted messages through
     * {@link #sendCopies} while keeping non-restricted messages on the native path.
     */
    private static void initPlusShareForwardHook(final Class<?> smhClass) {
        try {
            Class<?> helperCls = ClassLoad.getClass(ClassNames.PLUS_FORWARD_HELPER, Utils.classLoader, false);
            if (helperCls == null) return;
            String methodName = Obfuscate.getMethodName("PlusForwardHelper", "processForwardFromMyName");
            if (TextUtils.isEmpty(methodName)) return;

            Method target = null;
            for (Method m : helperCls.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
                if (!m.getName().equals(methodName)) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 5 && pt[0] == ArrayList.class && pt[1] == long.class
                        && pt[2] == boolean.class && pt[3] == int.class && !pt[4].isPrimitive()) {
                    target = m;
                    break;
                }
            }
            if (target == null) return;

            XposedCompat.hookMethod(target, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 5) {
                        return;
                    }
                    boolean notify = !(param.args[2] instanceof Boolean) || (Boolean) param.args[2];
                    int scheduleDate = param.args[3] instanceof Integer ? (Integer) param.args[3] : 0;
                    Object replyToTopMsg = isMessageObjectInstance(param.args[4]) ? param.args[4] : null;
                    interceptRestrictedCopyForward(param, smhClass, false, notify, scheduleDate, replyToTopMsg);
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void interceptRestrictedCopyForward(
            BaseMethodHook.MethodHookParam param,
            Class<?> smhClass,
            boolean useThisAsSmh,
            boolean notify,
            int scheduleDate,
            Object replyToTopMsg) {
        if (Boolean.TRUE.equals(BYPASS_INTERCEPT.get())) {
            return;
        }
        boolean removeSaving = ConfigManager.removesContentSaving != null
                && ConfigManager.removesContentSaving.isEnable();
        if (!removeSaving) {
            return;
        }
        if (param.args == null || param.args.length < 2
                || !(param.args[0] instanceof ArrayList)
                || !(param.args[1] instanceof Long)) {
            return;
        }

        @SuppressWarnings("unchecked")
        ArrayList<Object> messages = (ArrayList<Object>) param.args[0];
        if (messages == null || messages.isEmpty()) {
            return;
        }

        int account = resolveAccount(param.thisObject);
        ArrayList<Object> restrictedCopy = new ArrayList<>();
        ArrayList<Object> passthrough = new ArrayList<>();
        partitionRestrictedMessages(messages, account, restrictedCopy, passthrough);
        if (restrictedCopy.isEmpty()) {
            return;
        }

        Object smh = useThisAsSmh
                ? param.thisObject
                : getSendMessagesHelperInstance(smhClass, account);
        if (smh == null) {
            return;
        }

        long peer = (Long) param.args[1];
        sendCopies(smh, restrictedCopy, peer, true, false,
                notify, scheduleDate, 0, replyToTopMsg, 0L, false, null);

        if (passthrough.isEmpty()) {
            param.setResult(null);
        } else {
            param.args[0] = passthrough;
        }
    }

    private static int resolveAccount(Object controllerObj) {
        if (controllerObj != null) {
            try {
                Field f = ReflectHelper.findFieldIfExists(controllerObj.getClass(), "currentAccount");
                if (f != null && f.getType() == int.class) {
                    f.setAccessible(true);
                    int acc = f.getInt(controllerObj);
                    if (acc >= 0) {
                        return acc;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return UserConfig.getSelectedAccount();
    }

    private static void partitionRestrictedMessages(
            ArrayList<Object> messages,
            int account,
            ArrayList<Object> restrictedOut,
            ArrayList<Object> passthroughOut) {
        for (Object msgObj : messages) {
            if (msgObj == null) continue;
            if (isRestrictedMessage(msgObj, account)) {
                restrictedOut.add(msgObj);
            } else {
                passthroughOut.add(msgObj);
            }
        }
    }

    private static Object getSendMessagesHelperInstance(Class<?> smhClass, int account) {
        if (smhClass == null) return null;
        String getInst = Obfuscate.getMethodName("SendMessagesHelper", "getInstance");
        String methodName = TextUtils.isEmpty(getInst) ? "getInstance" : getInst;
        try {
            Method m = ReflectHelper.findMethodExactIfExists(smhClass, methodName, int.class);
            if (m == null && !"getInstance".equals(methodName)) {
                m = ReflectHelper.findMethodExactIfExists(smhClass, "getInstance", int.class);
            }
            if (m != null && Modifier.isStatic(m.getModifiers())) {
                m.setAccessible(true);
                return m.invoke(null, account);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        return null;
    }

    private static void initChatForwardPanelHook() {
        try {
            Class<?> chatActClass = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
            if (chatActClass == null) return;
            String showFieldPanelName = Obfuscate.getMethodName("ChatActivity", "showFieldPanel");
            if (TextUtils.isEmpty(showFieldPanelName)) return;
            String paramsFieldName = Obfuscate.getFieldName("ChatActivity", "messagePreviewParams");
            String topVisFieldName = Obfuscate.getFieldName("ChatActivity", "topViewWasVisible");
            String fieldPanelShownName = Obfuscate.getFieldName("ChatActivity", "fieldPanelShown");

            XposedCompat.hookAllMethods(chatActClass, showFieldPanelName, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!CopyAttributionConfig.isEnabled() || param.thisObject == null || param.args == null
                            || param.args.length < 8 || !(param.args[0] instanceof Boolean)
                            || (Boolean) param.args[0]) {
                        return;
                    }
                    try {
                        Field paramsFld = ReflectHelper.findFieldIfExists(param.thisObject.getClass(), paramsFieldName);
                        if (paramsFld == null) return;
                        Object previewParams = paramsFld.get(param.thisObject);
                        if (previewParams == null) return;

                        Field topVisFld = ReflectHelper.findFieldIfExists(param.thisObject.getClass(), topVisFieldName);
                        boolean hasTopVis = topVisFld != null;
                        int topVis = hasTopVis ? readIntLikeField(topVisFld, param.thisObject) : 0;

                        Field panelShownFld = ReflectHelper.findFieldIfExists(
                                param.thisObject.getClass(), fieldPanelShownName);
                        boolean hasPanelShown = panelShownFld != null;
                        int panelShown = hasPanelShown ? readIntLikeField(panelShownFld, param.thisObject) : 0;

                        ACTIVE_CHAT_PANEL.set(new ChatForwardPanelSnapshot(
                                param.thisObject, previewParams, topVis, hasTopVis, panelShown, hasPanelShown));
                    } catch (Throwable ignored) {}
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    ACTIVE_CHAT_PANEL.remove();
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static int readIntLikeField(Field field, Object target) throws IllegalAccessException {
        field.setAccessible(true);
        Class<?> type = field.getType();
        if (type == byte.class) {
            return field.getByte(target);
        } else if (type == short.class) {
            return field.getShort(target);
        }
        return field.getInt(target);
    }

    private static final class ChatForwardPanelSnapshot {
        final Object chatActivity;
        final Object savedMessagePreviewParams;
        final int savedTopViewWasVisible;
        final boolean hasTopViewWasVisible;
        final int savedFieldPanelShown;
        final boolean hasFieldPanelShown;

        ChatForwardPanelSnapshot(
                Object chatActivity,
                Object savedMessagePreviewParams,
                int savedTopViewWasVisible,
                boolean hasTopViewWasVisible,
                int savedFieldPanelShown,
                boolean hasFieldPanelShown) {
            this.chatActivity = chatActivity;
            this.savedMessagePreviewParams = savedMessagePreviewParams;
            this.savedTopViewWasVisible = savedTopViewWasVisible;
            this.hasTopViewWasVisible = hasTopViewWasVisible;
            this.savedFieldPanelShown = savedFieldPanelShown;
            this.hasFieldPanelShown = hasFieldPanelShown;
        }

        void markWaitingForSending() {
            setWaitingFlag(true);
        }

        void restorePendingForward() {
            setWaitingFlag(false);
            try {
                String paramsField = Obfuscate.getFieldName("ChatActivity", "messagePreviewParams");
                Field pf = ReflectHelper.findFieldIfExists(chatActivity.getClass(), paramsField);
                if (pf != null) {
                    pf.set(chatActivity, savedMessagePreviewParams);
                }
                if (hasTopViewWasVisible) {
                    restoreIntField("topViewWasVisible", savedTopViewWasVisible);
                }
                if (hasFieldPanelShown) {
                    restoreIntField("fieldPanelShown", savedFieldPanelShown);
                }
                invokeEnterViewMethod(
                        Obfuscate.getMethodName("ChatActivityEnterView", "setForceShowSendButton"),
                        new Class<?>[]{boolean.class, boolean.class},
                        true, true);
            } catch (Throwable t) {
                Logger.e(t);
            }
        }

        private void restoreIntField(String logicalFieldName, int value) throws IllegalAccessException {
            String fieldName = Obfuscate.getFieldName("ChatActivity", logicalFieldName);
            Field f = ReflectHelper.findFieldIfExists(chatActivity.getClass(), fieldName);
            if (f != null) {
                f.setAccessible(true);
                Class<?> type = f.getType();
                if (type == byte.class) {
                    f.setByte(chatActivity, (byte) value);
                } else if (type == short.class) {
                    f.setShort(chatActivity, (short) value);
                } else {
                    f.setInt(chatActivity, value);
                }
            }
        }

        void dismissTopViewAfterSend() {
            setWaitingFlag(false);
            try {
                invokeEnterViewMethod(
                        Obfuscate.getMethodName("ChatActivityEnterView", "hideTopView"),
                        new Class<?>[]{boolean.class},
                        true);
            } catch (Throwable t) {
                Logger.e(t);
            }
        }

        private void setWaitingFlag(boolean waiting) {
            try {
                String waitingField = Obfuscate.getFieldName("ChatActivity", "waitingForSendingMessageLoad");
                Field wf = ReflectHelper.findFieldIfExists(chatActivity.getClass(), waitingField);
                if (wf != null) {
                    wf.setBoolean(chatActivity, waiting);
                }
            } catch (Throwable ignored) {}
        }

        private void invokeEnterViewMethod(String methodName, Class<?>[] paramTypes, Object... args) throws Throwable {
            if (TextUtils.isEmpty(methodName)) return;
            String enterField = Obfuscate.getFieldName("ChatActivity", "chatActivityEnterView");
            Field ef = ReflectHelper.findFieldIfExists(chatActivity.getClass(), enterField);
            if (ef == null) return;
            Object enterView = ef.get(chatActivity);
            if (enterView == null) return;
            Method m = ReflectHelper.findMethodInHierarchy(enterView.getClass(), methodName, paramTypes);
            if (m != null) {
                m.invoke(enterView, args);
            }
        }
    }

    private static final class PendingForwardTarget {
        final Object smhRef;
        final Method hookedMethod;
        final Object[] savedArgs;
        final ArrayList<Object> restrictedMsgs;
        final ArrayList<Object> normalMsgs;
        final boolean removeSaving;
        final long peer;
        final boolean hideCaption;
        final boolean notify;
        final int scheduleDate;
        final int scheduleRepeat;
        final Object replyToTopMsg;
        final long monoForumPeer;
        final CopyAttributionFormatter.Config attrConfig;

        PendingForwardTarget(
                Object smhRef,
                Method hookedMethod,
                Object[] rawArgs,
                ArrayList<Object> restrictedMsgs,
                ArrayList<Object> normalMsgs,
                boolean removeSaving,
                long peer,
                boolean hideCaption,
                boolean notify,
                int scheduleDate,
                int scheduleRepeat,
                Object replyToTopMsg,
                long monoForumPeer,
                CopyAttributionFormatter.Config attrConfig) {
            this.smhRef = smhRef;
            this.hookedMethod = hookedMethod;
            this.savedArgs = rawArgs.clone();
            this.restrictedMsgs = new ArrayList<>(restrictedMsgs);
            this.normalMsgs = new ArrayList<>(normalMsgs);
            this.removeSaving = removeSaving;
            this.peer = peer;
            this.hideCaption = hideCaption;
            this.notify = notify;
            this.scheduleDate = scheduleDate;
            this.scheduleRepeat = scheduleRepeat;
            this.replyToTopMsg = replyToTopMsg;
            this.monoForumPeer = monoForumPeer;
            this.attrConfig = attrConfig;
        }
    }

    private static final class PendingForwardBatch {
        final List<PendingForwardTarget> targets = new ArrayList<>();
        ChatForwardPanelSnapshot chatPanel;
    }

    private static boolean showInteractiveForwardPicker(
            Object smhRef,
            Method hookedMethod,
            Object[] rawArgs,
            ArrayList<Object> restrictedMsgs,
            ArrayList<Object> normalMsgs,
            boolean removeSaving,
            boolean allowNative,
            long peer,
            boolean hideCaption,
            boolean notify,
            int scheduleDate,
            int scheduleRepeat,
            Object replyToTopMsg,
            long monoForumPeer,
            CopyAttributionFormatter.Config attrConfig) {
        PendingForwardTarget target = new PendingForwardTarget(
                smhRef, hookedMethod, rawArgs, restrictedMsgs, normalMsgs, removeSaving,
                peer, hideCaption, notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, attrConfig);

        if (Looper.myLooper() == Looper.getMainLooper() && activePickerBatch != null) {
            activePickerBatch.targets.add(target);
            return true;
        }

        PendingForwardBatch batch = new PendingForwardBatch();
        batch.targets.add(target);
        batch.chatPanel = ACTIVE_CHAT_PANEL.get();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activePickerBatch = batch;
        }

        int totalCount = restrictedMsgs.size() + normalMsgs.size();
        boolean shown = ForwardModePickerSheet.show(
                totalCount,
                allowNative,
                choice -> dispatchBatch(batch, choice),
                () -> {
                    if (activePickerBatch == batch) {
                        activePickerBatch = null;
                    }
                },
                () -> {
                    if (batch.chatPanel != null) {
                        batch.chatPanel.restorePendingForward();
                    }
                });
        if (shown && batch.chatPanel != null) {
            batch.chatPanel.markWaitingForSending();
        }
        if (!shown && activePickerBatch == batch) {
            activePickerBatch = null;
        }
        return shown;
    }

    private static void dispatchBatch(PendingForwardBatch batch, int choice) {
        if (activePickerBatch == batch) {
            activePickerBatch = null;
        }
        for (PendingForwardTarget t : batch.targets) {
            dispatchTarget(t, choice);
        }
        if (batch.chatPanel != null) {
            batch.chatPanel.dismissTopViewAfterSend();
        }
    }

    private static void dispatchTarget(PendingForwardTarget t, int choice) {
        boolean hideSender = choice == ForwardModePickerSheet.CHOICE_HIDE_SENDER;
        ArrayList<Object> restrictedCopy = t.removeSaving ? t.restrictedMsgs : new ArrayList<>();
        ArrayList<Object> unbypassableRestricted = t.removeSaving ? new ArrayList<>() : t.restrictedMsgs;

        if (!restrictedCopy.isEmpty()) {
            sendCopies(t.smhRef, restrictedCopy, t.peer, hideSender, t.hideCaption,
                    t.notify, t.scheduleDate, t.scheduleRepeat, t.replyToTopMsg, t.monoForumPeer, false, t.attrConfig);
        }

        if (choice == ForwardModePickerSheet.CHOICE_SOURCE) {
            if (!t.normalMsgs.isEmpty()) {
                sendCopies(t.smhRef, t.normalMsgs, t.peer, false, t.hideCaption,
                        t.notify, t.scheduleDate, t.scheduleRepeat, t.replyToTopMsg, t.monoForumPeer, true, t.attrConfig);
            }
            if (!unbypassableRestricted.isEmpty()) {
                invokeOriginalForward(t.smhRef, t.hookedMethod, t.savedArgs, unbypassableRestricted, false);
            }
            return;
        }

        ArrayList<Object> passthrough = new ArrayList<>(t.normalMsgs);
        passthrough.addAll(unbypassableRestricted);
        if (!passthrough.isEmpty()) {
            invokeOriginalForward(t.smhRef, t.hookedMethod, t.savedArgs, passthrough, hideSender);
        }
    }

    private static void invokeOriginalForward(
            Object smhRef, Method hookedMethod, Object[] savedArgs, ArrayList<Object> list, boolean forwardFromMyName) {
        if (hookedMethod == null || list == null || list.isEmpty()) return;
        Object[] argsCopy = savedArgs.clone();
        argsCopy[0] = list;
        argsCopy[2] = Boolean.valueOf(forwardFromMyName);
        BYPASS_INTERCEPT.set(Boolean.TRUE);
        try {
            hookedMethod.setAccessible(true);
            hookedMethod.invoke(smhRef, argsCopy);
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            BYPASS_INTERCEPT.remove();
        }
    }

    static Object extractReplyToTopMsg(Object[] args) {
        if (args == null) return null;
        for (int i = 5; i < args.length; i++) {
            Object arg = args[i];
            if (arg != null && isMessageObjectInstance(arg)) {
                return arg;
            }
        }
        return null;
    }

    static long extractMonoForumPeer(Object[] args) {
        if (args == null) return 0L;
        if (args.length == 7 && args[6] instanceof Long) {
            return (Long) args[6];
        }
        int longCount = 0;
        for (int i = 6; i < args.length; i++) {
            if (args[i] instanceof Long) {
                longCount++;
                if (longCount == 2) {
                    return (Long) args[i];
                }
            }
        }
        return 0L;
    }

    static boolean shouldAssignTopicReply(int msgObjIdx) {
        return msgObjIdx == 0 || msgObjIdx == 1;
    }

    static void applyMonoForumPeer(Object params, long monoForumPeer) {
        if (params == null || monoForumPeer == 0L) return;
        String fieldName = Obfuscate.getFieldName("SendMessageParams", "monoForumPeer");
        if (fieldName == null || fieldName.isEmpty()) {
            fieldName = "monoForumPeer";
        }
        Field f = ReflectHelper.findFieldIfExists(params.getClass(), fieldName);
        if (f != null && f.getType() == long.class) {
            try {
                f.setAccessible(true);
                f.setLong(params, monoForumPeer);
            } catch (Throwable ignored) {}
        }
    }

    private static boolean isMessageObjectInstance(Object arg) {
        if (arg == null) return false;
        Class<?> moCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
        if (moCls != null && moCls.isInstance(arg)) return true;
        return arg.getClass().getName().contains("MessageObject");
    }

    private static boolean isRestrictedMessage(Object msgObj, int account) {
        try {
            Object owner = getOwner(msgObj);
            if (owner != null && getMappedBooleanField(owner, "TLRPC$Message", "noforwards")) {
                return true;
            }
            long dialogId = getMessageDialogId(msgObj, owner);
            MessagesController mcWrapper = MessagesController.getInstance(account);
            Object mc = mcWrapper != null ? mcWrapper.getMessagesControllerObject() : null;
            if (dialogId < 0) {
                Object chat = getChatById(mc, -dialogId);
                if (chat != null && getMappedBooleanField(chat, "TLRPC$Chat", "noforwards")) {
                    return true;
                }
            } else if (dialogId > 0) {
                Object userFull = getUserFullById(mc, dialogId);
                if (userFull != null && (getMappedBooleanField(userFull, "TLRPC$UserFull", "noforwards_peer_enabled")
                        || getMappedBooleanField(userFull, "TLRPC$UserFull", "noforwards_my_enabled"))) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static long getMessageDialogId(Object msgObj, Object owner) {
        try {
            com.magiii.televipnext.virtuals.messenger.MessageObject mo =
                    new com.magiii.televipnext.virtuals.messenger.MessageObject(msgObj);
            long did = mo.getDialogId();
            if (did != 0L) return did;
        } catch (Throwable ignored) {}
        if (owner != null) {
            try {
                long did = ReflectHelper.getLongField(owner, Obfuscate.getFieldName("Message", "dialog_id"));
                if (did != 0L) return did;
            } catch (Throwable ignored) {}
            Object peerId = getMappedField(owner, "TLRPC$Message", "peer_id");
            if (peerId != null) {
                long channelId = getMappedLongField(peerId, "TLRPC$Peer", "channel_id");
                if (channelId != 0L) return -channelId;
                long chatId = getMappedLongField(peerId, "TLRPC$Peer", "chat_id");
                if (chatId != 0L) return -chatId;
                long userId = getMappedLongField(peerId, "TLRPC$Peer", "user_id");
                if (userId != 0L) return userId;
            }
        }
        return 0L;
    }

    private static Object getChatById(Object mc, long chatId) {
        if (mc == null) return null;
        String getChatName = Obfuscate.getMethodName("MessagesController", "getChat");
        if (getChatName != null && !"getChat".equals(getChatName)) {
            Method mBoxed = ReflectHelper.findMethodExactIfExists(mc.getClass(), getChatName, Long.class);
            if (mBoxed != null) {
                try { return mBoxed.invoke(mc, Long.valueOf(chatId)); } catch (Throwable ignored) {}
            }
            Method mLong = ReflectHelper.findMethodExactIfExists(mc.getClass(), getChatName, long.class);
            if (mLong != null) {
                try { return mLong.invoke(mc, chatId); } catch (Throwable ignored) {}
            }
        }
        Method mBoxedFb = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getChat", Long.class);
        if (mBoxedFb != null) {
            try { return mBoxedFb.invoke(mc, Long.valueOf(chatId)); } catch (Throwable ignored) {}
        }
        Method mLongFb = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getChat", long.class);
        if (mLongFb != null) {
            try { return mLongFb.invoke(mc, chatId); } catch (Throwable ignored) {}
        }
        return null;
    }

    private static Object getUserFullById(Object mc, long userId) {
        if (mc == null) return null;
        String getFull = Obfuscate.getMethodName("MessagesController", "getUserFull");
        if (getFull != null && !"getUserFull".equals(getFull)) {
            Method mLong = ReflectHelper.findMethodExactIfExists(mc.getClass(), getFull, long.class);
            if (mLong != null) {
                try { return mLong.invoke(mc, userId); } catch (Throwable ignored) {}
            }
            Method mBoxed = ReflectHelper.findMethodExactIfExists(mc.getClass(), getFull, Long.class);
            if (mBoxed != null) {
                try { return mBoxed.invoke(mc, Long.valueOf(userId)); } catch (Throwable ignored) {}
            }
        }
        Method mLongFb = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getUserFull", long.class);
        if (mLongFb != null) {
            try { return mLongFb.invoke(mc, userId); } catch (Throwable ignored) {}
        }
        Class<?> userFullCls = ClassLoad.getClass(ClassNames.TLRPC_USER_FULL, Utils.classLoader, false);
        if (userFullCls != null) {
            for (Method m : mc.getClass().getDeclaredMethods()) {
                Class<?>[] pt = m.getParameterTypes();
                if (!Modifier.isStatic(m.getModifiers()) && pt.length == 1
                        && (pt[0] == long.class || pt[0] == Long.class)
                        && userFullCls.isAssignableFrom(m.getReturnType())) {
                    try {
                        m.setAccessible(true);
                        return m.invoke(mc, pt[0] == Long.class ? Long.valueOf(userId) : userId);
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static Object getUserById(Object mc, long userId) {
        if (mc == null) return null;
        String getUserName = Obfuscate.getMethodName("MessagesController", "getUser");
        if (getUserName != null && !"getUser".equals(getUserName)) {
            Method mBoxed = ReflectHelper.findMethodExactIfExists(mc.getClass(), getUserName, Long.class);
            if (mBoxed != null) {
                try { return mBoxed.invoke(mc, Long.valueOf(userId)); } catch (Throwable ignored) {}
            }
            Method mLong = ReflectHelper.findMethodExactIfExists(mc.getClass(), getUserName, long.class);
            if (mLong != null) {
                try { return mLong.invoke(mc, userId); } catch (Throwable ignored) {}
            }
        }
        Method mBoxedFb = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getUser", Long.class);
        if (mBoxedFb != null) {
            try { return mBoxedFb.invoke(mc, Long.valueOf(userId)); } catch (Throwable ignored) {}
        }
        Method mLongFb = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getUser", long.class);
        if (mLongFb != null) {
            try { return mLongFb.invoke(mc, userId); } catch (Throwable ignored) {}
        }
        return null;
    }

    private static void sendCopies(Object smh, List<Object> messages, long peer,
                                   boolean forwardFromMyName, boolean hideCaption,
                                   boolean notify, int scheduleDate, int scheduleRepeat,
                                   Object replyToTopMsg, long monoForumPeer, boolean allowServerMediaRef,
                                   CopyAttributionFormatter.Config attrConfig) {
        // Group consecutive album items sharing non-zero grouped_id
        Map<Long, List<Object>> albumBuckets = new LinkedHashMap<>();
        long syntheticKey = -1L;

        for (Object msgObj : messages) {
            Object owner = getOwner(msgObj);
            long groupedId = owner != null ? getMappedLongField(owner, "TLRPC$Message", "grouped_id") : 0L;
            long key = groupedId != 0L ? groupedId : (syntheticKey--);
            List<Object> bucket = albumBuckets.get(key);
            if (bucket == null) {
                bucket = new ArrayList<>();
                albumBuckets.put(key, bucket);
            }
            bucket.add(msgObj);
        }

        List<List<Object>> orderedBuckets = new ArrayList<>(albumBuckets.values());
        if (orderedBuckets.isEmpty()) return;

        int account = resolveAccount(smh);

        int idx = 0;
        boolean missingMediaNotified = false;
        boolean sendFailedNotified = false;
        while (idx < orderedBuckets.size() && isBucketReady(orderedBuckets.get(idx), account, allowServerMediaRef, false)) {
            int r = sendBucket(smh, account, orderedBuckets.get(idx), peer, forwardFromMyName, hideCaption,
                    notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, allowServerMediaRef, false, attrConfig);
            if (r == RESULT_MISSING_MEDIA) missingMediaNotified = true;
            else if (r == RESULT_SEND_FAILED) sendFailedNotified = true;
            idx++;
        }

        if (idx >= orderedBuckets.size()) {
            notifyErrorToast(missingMediaNotified, sendFailedNotified);
            return;
        }

        boolean startedAny = false;
        for (int i = idx; i < orderedBuckets.size(); i++) {
            List<Object> b = orderedBuckets.get(i);
            if (!isBucketReady(b, account, allowServerMediaRef, false)) {
                if (triggerDownloadsForBucket(b, account)) {
                    startedAny = true;
                }
            }
        }

        if (!startedAny) {
            for (int i = idx; i < orderedBuckets.size(); i++) {
                List<Object> b = orderedBuckets.get(i);
                List<Object> readyItems = new ArrayList<>();
                List<Object> unreadyItems = new ArrayList<>();
                partitionBucketReadiness(b, account, allowServerMediaRef, true, readyItems, unreadyItems);
                if (!readyItems.isEmpty()) {
                    int r = sendBucket(smh, account, readyItems, peer, forwardFromMyName, hideCaption,
                            notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, allowServerMediaRef, true, attrConfig);
                    if (r == RESULT_MISSING_MEDIA) missingMediaNotified = true;
                    else if (r == RESULT_SEND_FAILED) sendFailedNotified = true;
                }
                if (!unreadyItems.isEmpty()) {
                    missingMediaNotified = true;
                }
            }
            notifyErrorToast(missingMediaNotified, sendFailedNotified);
            return;
        }

        showToast(Translator.get(Keys.DownloadingMediaToForward));
        PendingForwardTask task = new PendingForwardTask(
                smh, account, orderedBuckets, idx, peer, forwardFromMyName, hideCaption,
                notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer, allowServerMediaRef, attrConfig);
        task.start();
    }

    private static final class PendingForwardTask {
        final Object smh;
        final int account;
        final List<List<Object>> buckets;
        final long peer;
        final boolean forwardFromMyName;
        final boolean hideCaption;
        final boolean notify;
        final int scheduleDate;
        final int scheduleRepeat;
        final Object replyToTopMsg;
        final long monoForumPeer;
        final boolean allowServerMediaRef;
        final CopyAttributionFormatter.Config attrConfig;

        int nextIdx;
        long bucketStartMs;
        boolean retriggered;
        int headFailCount;
        Set<String> headExpectedFiles;
        boolean missingToastShown;
        boolean failedToastShown;
        volatile boolean finished;
        volatile ScheduledFuture<?> future;

        PendingForwardTask(Object smh, int account, List<List<Object>> buckets, int startIdx, long peer,
                           boolean forwardFromMyName, boolean hideCaption, boolean notify,
                           int scheduleDate, int scheduleRepeat, Object replyToTopMsg,
                           long monoForumPeer, boolean allowServerMediaRef, CopyAttributionFormatter.Config attrConfig) {
            this.smh = smh;
            this.account = account;
            this.buckets = buckets;
            this.nextIdx = startIdx;
            this.peer = peer;
            this.forwardFromMyName = forwardFromMyName;
            this.hideCaption = hideCaption;
            this.notify = notify;
            this.scheduleDate = scheduleDate;
            this.scheduleRepeat = scheduleRepeat;
            this.replyToTopMsg = replyToTopMsg;
            this.monoForumPeer = monoForumPeer;
            this.allowServerMediaRef = allowServerMediaRef;
            this.attrConfig = attrConfig;
            this.bucketStartMs = System.currentTimeMillis();
            this.headExpectedFiles = collectExpectedFileNames(
                    startIdx < buckets.size() ? buckets.get(startIdx) : null, account);
        }

        void start() {
            ACTIVE_PENDING_TASKS.add(this);
            future = DOWNLOAD_POLL_EXECUTOR.scheduleAtFixedRate(
                    this::pollTick, POLL_INTERVAL_MS, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        }

        void onFileLoaded(String fileName) {
            if (finished || TextUtils.isEmpty(fileName)) return;
            DOWNLOAD_POLL_EXECUTOR.execute(() -> {
                if (finished) return;
                if (headExpectedFiles == null || headExpectedFiles.isEmpty()
                        || headExpectedFiles.contains(fileName)) {
                    pollTick();
                }
            });
        }

        void onFileLoadFailed(String fileName, int state) {
            if (finished || TextUtils.isEmpty(fileName)) return;
            DOWNLOAD_POLL_EXECUTOR.execute(() -> {
                if (finished || nextIdx >= buckets.size()) return;
                if (headExpectedFiles == null || !headExpectedFiles.contains(fileName)) {
                    return;
                }
                List<Object> head = buckets.get(nextIdx);
                if (isBucketReady(head, account, allowServerMediaRef, false)) {
                    pollTick();
                    return;
                }
                headFailCount++;
                if (!retriggered && state != 1) {
                    retriggered = true;
                    MainHandlerHolder.INSTANCE.post(() -> triggerDownloadsForBucket(head, account));
                    return;
                }
                if (state == 1 || headFailCount >= 2) {
                    dispatchReadyOnlyAndAdvance(head);
                    pollTick();
                }
            });
        }

        private void pollTick() {
            if (finished) return;
            try {
                while (nextIdx < buckets.size()) {
                    List<Object> head = buckets.get(nextIdx);
                    if (isBucketReady(head, account, allowServerMediaRef, false)) {
                        dispatchBucket(head, false);
                        advance();
                        continue;
                    }

                    long elapsed = System.currentTimeMillis() - bucketStartMs;
                    long timeoutMs = hasLargeMedia(head) ? LARGE_DOWNLOAD_TIMEOUT_MS : DEFAULT_DOWNLOAD_TIMEOUT_MS;
                    if (!retriggered && elapsed >= RETRIGGER_DOWNLOAD_MS) {
                        retriggered = true;
                        MainHandlerHolder.INSTANCE.post(() -> triggerDownloadsForBucket(head, account));
                    }
                    if (elapsed >= timeoutMs) {
                        dispatchReadyOnlyAndAdvance(head);
                        continue;
                    }
                    break;
                }

                if (nextIdx >= buckets.size()) {
                    finish();
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
        }

        private void dispatchReadyOnlyAndAdvance(List<Object> head) {
            List<Object> readyItems = new ArrayList<>();
            List<Object> unreadyItems = new ArrayList<>();
            partitionBucketReadiness(head, account, allowServerMediaRef, true, readyItems, unreadyItems);
            if (!readyItems.isEmpty()) {
                dispatchBucket(readyItems, true);
            }
            if (!unreadyItems.isEmpty()) {
                MainHandlerHolder.INSTANCE.post(() -> {
                    if (!missingToastShown) {
                        missingToastShown = true;
                        showToast(Translator.get(Keys.DownloadMediaForForwardFailed));
                    }
                });
            }
            advance();
        }

        private void dispatchBucket(List<Object> items, boolean allowFallbackPhotoSize) {
            MainHandlerHolder.INSTANCE.post(() -> {
                int r = sendBucket(smh, account, items, peer, forwardFromMyName, hideCaption,
                        notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer,
                        allowServerMediaRef, allowFallbackPhotoSize, attrConfig);
                if (r == RESULT_MISSING_MEDIA && !missingToastShown) {
                    missingToastShown = true;
                    showToast(Translator.get(Keys.DownloadMediaForForwardFailed));
                } else if (r == RESULT_SEND_FAILED && !failedToastShown) {
                    failedToastShown = true;
                    showToast(Translator.get(Keys.ForwardRestrictedFailed));
                }
            });
        }

        private void advance() {
            nextIdx++;
            bucketStartMs = System.currentTimeMillis();
            retriggered = false;
            headFailCount = 0;
            headExpectedFiles = nextIdx < buckets.size()
                    ? collectExpectedFileNames(buckets.get(nextIdx), account)
                    : Collections.emptySet();
        }

        private void finish() {
            finished = true;
            ACTIVE_PENDING_TASKS.remove(this);
            ScheduledFuture<?> f = future;
            if (f != null) f.cancel(false);
        }
    }

    private static void notifyErrorToast(boolean missingMedia, boolean sendFailed) {
        if (missingMedia) {
            showToast(Translator.get(Keys.DownloadMediaForForwardFailed));
        } else if (sendFailed) {
            showToast(Translator.get(Keys.ForwardRestrictedFailed));
        }
    }

    private static int sendBucket(Object smh, int account, List<Object> bucket, long peer,
                                  boolean forwardFromMyName, boolean hideCaption,
                                  boolean notify, int scheduleDate, int scheduleRepeat,
                                  Object replyToTopMsg, long monoForumPeer, boolean allowServerMediaRef,
                                  boolean allowFallbackPhotoSize, CopyAttributionFormatter.Config attrConfig) {
        if (bucket == null || bucket.isEmpty()) return RESULT_OK;
        if (bucket.size() > 1) {
            if (sendMediaAlbum(account, bucket, peer, forwardFromMyName, hideCaption,
                    notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer,
                    allowFallbackPhotoSize, attrConfig)) {
                return RESULT_OK;
            }
        }
        int status = RESULT_OK;
        for (Object m : bucket) {
            int r = sendSingleCopy(smh, account, m, peer, forwardFromMyName, hideCaption,
                    notify, scheduleDate, scheduleRepeat, replyToTopMsg, monoForumPeer,
                    allowServerMediaRef, allowFallbackPhotoSize, attrConfig);
            if (r == RESULT_MISSING_MEDIA) {
                status = RESULT_MISSING_MEDIA;
            } else if (r == RESULT_SEND_FAILED && status == RESULT_OK) {
                status = RESULT_SEND_FAILED;
            }
        }
        return status;
    }

    private static void partitionBucketReadiness(
            List<Object> bucket,
            int account,
            boolean allowServerMediaRef,
            boolean allowFallbackPhotoSize,
            List<Object> readyOut,
            List<Object> unreadyOut) {
        if (bucket == null) return;
        for (Object msgObj : bucket) {
            boolean ready = (allowServerMediaRef && bucket.size() == 1 && canUseServerMediaRef(msgObj))
                    || isMediaReadyForMessage(msgObj, account, allowFallbackPhotoSize);
            if (ready) {
                readyOut.add(msgObj);
            } else {
                unreadyOut.add(msgObj);
            }
        }
    }

    private static boolean isBucketReady(
            List<Object> bucket, int account, boolean allowServerMediaRef, boolean allowFallbackPhotoSize) {
        if (bucket == null || bucket.isEmpty()) return true;
        if (allowServerMediaRef && bucket.size() == 1 && canUseServerMediaRef(bucket.get(0))) {
            return true;
        }
        for (Object msgObj : bucket) {
            if (!isMediaReadyForMessage(msgObj, account, allowFallbackPhotoSize)) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> collectExpectedFileNames(List<Object> bucket, int account) {
        if (bucket == null || bucket.isEmpty()) return Collections.emptySet();
        Set<String> names = new HashSet<>();
        try {
            FileLoader fl = FileLoader.getInstance(account);
            for (Object msgObj : bucket) {
                Object owner = getOwner(msgObj);
                if (owner == null) continue;
                Object media = getMappedField(owner, "TLRPC$Message", "media");
                if (isEmptyOrWebPageMedia(media)) continue;
                Object photo = getMappedField(media, "TLRPC$MessageMedia", "photo");
                if (!isEmptyPhoto(photo)) {
                    List<Object> sizesDesc = getPhotoSizesDesc(photo);
                    if (!sizesDesc.isEmpty()) {
                        Object best = sizesDesc.get(0);
                        Object imgLoc = createImageLocationForPhoto(best, photo);
                        File lf = imgLoc != null ? callGetLocalFile(fl, imgLoc) : null;
                        if (lf != null && !TextUtils.isEmpty(lf.getName())) names.add(lf.getName());
                        File af = callGetPathToAttach(fl, best);
                        if (af != null && !TextUtils.isEmpty(af.getName())) names.add(af.getName());
                    }
                    continue;
                }
                Object document = getMappedField(media, "TLRPC$MessageMedia", "document");
                if (!isEmptyDocument(document) && !isStickerMessage(msgObj, document)) {
                    File mf = callGetPathToMessage(fl, owner);
                    if (mf != null && !TextUtils.isEmpty(mf.getName())) names.add(mf.getName());
                    File af = callGetPathToAttach(fl, document);
                    if (af != null && !TextUtils.isEmpty(af.getName())) names.add(af.getName());
                }
            }
        } catch (Throwable ignored) {}
        return names;
    }

    private static boolean canUseServerMediaRef(Object msgObj) {
        Object owner = getOwner(msgObj);
        if (owner == null) return false;
        Object media = getMappedField(owner, "TLRPC$Message", "media");
        if (isEmptyOrWebPageMedia(media)) return true;

        Object photo = getMappedField(media, "TLRPC$MessageMedia", "photo");
        if (!isEmptyPhoto(photo)) {
            return hasServerRef(photo, "TLRPC$Photo");
        }
        Object document = getMappedField(media, "TLRPC$MessageMedia", "document");
        if (!isEmptyDocument(document)) {
            if (isStickerMessage(msgObj, document)) return true;
            return hasServerRef(document, "TLRPC$Document");
        }
        return true;
    }

    private static boolean hasServerRef(Object tlMediaObj, String ownerKey) {
        return tlMediaObj != null
                && getMappedLongOrIntField(tlMediaObj, ownerKey, "id") != 0L
                && getMappedLongOrIntField(tlMediaObj, ownerKey, "access_hash") != 0L;
    }

    private static boolean hasLargeMedia(List<Object> bucket) {
        if (bucket == null) return false;
        for (Object msgObj : bucket) {
            Object owner = getOwner(msgObj);
            Object media = getMappedField(owner, "TLRPC$Message", "media");
            Object doc = getMappedField(media, "TLRPC$MessageMedia", "document");
            if (doc != null && getMappedLongOrIntField(doc, "TLRPC$Document", "size") > LARGE_MEDIA_THRESHOLD_BYTES) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMediaReadyForMessage(Object msgObj, int account, boolean allowFallbackPhotoSize) {
        Object owner = getOwner(msgObj);
        if (owner == null) return true;
        Object media = getMappedField(owner, "TLRPC$Message", "media");
        if (isEmptyOrWebPageMedia(media)) return true;

        Object photo = getMappedField(media, "TLRPC$MessageMedia", "photo");
        if (!isEmptyPhoto(photo)) {
            return resolvePhotoFile(account, owner, photo, allowFallbackPhotoSize) != null;
        }

        Object document = getMappedField(media, "TLRPC$MessageMedia", "document");
        if (!isEmptyDocument(document)) {
            if (isStickerMessage(msgObj, document)) return true;
            File f = resolveDocumentFile(account, owner, document);
            long expectedSize = getMappedLongOrIntField(document, "TLRPC$Document", "size");
            return isCompleteDocumentFile(f, expectedSize);
        }
        return true;
    }

    private static boolean triggerDownloadsForBucket(List<Object> bucket, int account) {
        if (bucket == null || bucket.isEmpty()) return false;
        boolean triggered = false;
        for (Object msgObj : bucket) {
            if (isMediaReadyForMessage(msgObj, account, false)) continue;
            Object owner = getOwner(msgObj);
            Object media = getMappedField(owner, "TLRPC$Message", "media");
            if (media == null) continue;

            Object photo = getMappedField(media, "TLRPC$MessageMedia", "photo");
            if (!isEmptyPhoto(photo)) {
                List<Object> sizesDesc = getPhotoSizesDesc(photo);
                Object bestSize = !sizesDesc.isEmpty() ? sizesDesc.get(0) : null;
                if (bestSize != null && triggerPhotoDownload(account, photo, bestSize, msgObj)) {
                    triggered = true;
                }
                continue;
            }

            Object document = getMappedField(media, "TLRPC$MessageMedia", "document");
            if (!isEmptyDocument(document) && !isStickerMessage(msgObj, document)) {
                if (triggerDocumentDownload(account, document, msgObj)) {
                    triggered = true;
                }
            }
        }
        return triggered;
    }

    private static boolean triggerDocumentDownload(int account, Object document, Object parentMsgObj) {
        try {
            FileLoader fl = FileLoader.getInstance(account);
            Object flObj = fl.getFileLoaderObject();
            if (flObj == null) return false;
            Class<?> flCls = flObj.getClass();
            String mapped = Obfuscate.getMethodName("FileLoader", "loadFileDocument");
            Method target = findFileLoaderDocumentMethod(flCls, mapped, document.getClass());
            if (target == null) return false;
            target.setAccessible(true);
            target.invoke(flObj, document, parentMsgObj, 3, 0);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean triggerPhotoDownload(int account, Object photo, Object photoSize, Object parentMsgObj) {
        try {
            Object imgLoc = createImageLocationForPhoto(photoSize, photo);
            if (imgLoc == null) return false;
            FileLoader fl = FileLoader.getInstance(account);
            Object flObj = fl.getFileLoaderObject();
            if (flObj == null) return false;
            Class<?> flCls = flObj.getClass();
            String mapped = Obfuscate.getMethodName("FileLoader", "loadFileImage");
            Method target = findFileLoaderImageMethod(flCls, mapped, imgLoc.getClass());
            if (target == null) return false;
            target.setAccessible(true);
            target.invoke(flObj, imgLoc, parentMsgObj, "jpg", 3, 1);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static Object createImageLocationForPhoto(Object photoSize, Object photo) {
        try {
            Class<?> imgLocCls = ClassLoad.getClass(ClassNames.IMAGE_LOCATION, Utils.classLoader, false);
            if (imgLocCls == null) return null;
            String mapped = Obfuscate.getMethodName("ImageLocation", "getForPhoto");
            Method target = findImageLocationFactoryMethod(imgLocCls, mapped, photoSize.getClass(), photo.getClass());
            if (target == null) return null;
            target.setAccessible(true);
            return target.invoke(null, photoSize, photo);
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static Method findFileLoaderDocumentMethod(Class<?> flCls, String mapped, Class<?> docCls) {
        if (cachedLoadDocMethod != null) return cachedLoadDocMethod;
        Method fallbackByName = null;
        Method fallbackBySig = null;
        for (Method m : flCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 4 && pt[0].isAssignableFrom(docCls) && pt[1] == Object.class
                    && pt[2] == int.class && pt[3] == int.class) {
                if (mapped != null && m.getName().equals(mapped)) {
                    cachedLoadDocMethod = m;
                    return m;
                }
                if ("loadFile".equals(m.getName()) && fallbackByName == null) fallbackByName = m;
                if (fallbackBySig == null) fallbackBySig = m;
            }
        }
        Method res = fallbackByName != null ? fallbackByName : fallbackBySig;
        if (res != null) cachedLoadDocMethod = res;
        return res;
    }

    private static Method findFileLoaderImageMethod(Class<?> flCls, String mapped, Class<?> imgLocCls) {
        if (cachedLoadImageMethod != null) return cachedLoadImageMethod;
        Method fallbackByName = null;
        Method fallbackBySig = null;
        for (Method m : flCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 5 && pt[0].isAssignableFrom(imgLocCls) && pt[1] == Object.class
                    && pt[2] == String.class && pt[3] == int.class && pt[4] == int.class) {
                if (mapped != null && m.getName().equals(mapped)) {
                    cachedLoadImageMethod = m;
                    return m;
                }
                if ("loadFile".equals(m.getName()) && fallbackByName == null) fallbackByName = m;
                if (fallbackBySig == null) fallbackBySig = m;
            }
        }
        Method res = fallbackByName != null ? fallbackByName : fallbackBySig;
        if (res != null) cachedLoadImageMethod = res;
        return res;
    }

    private static Method findImageLocationFactoryMethod(Class<?> imgLocCls, String mapped,
                                                         Class<?> photoSizeCls, Class<?> photoCls) {
        if (cachedGetForPhotoMethod != null) return cachedGetForPhotoMethod;
        Method fallbackByName = null;
        Method fallbackBySig = null;
        for (Method m : imgLocCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || !imgLocCls.isAssignableFrom(m.getReturnType())) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 2 && pt[0].isAssignableFrom(photoSizeCls) && pt[1].isAssignableFrom(photoCls)) {
                if (mapped != null && m.getName().equals(mapped)) {
                    cachedGetForPhotoMethod = m;
                    return m;
                }
                if ("getForPhoto".equals(m.getName()) && fallbackByName == null) fallbackByName = m;
                if (fallbackBySig == null) fallbackBySig = m;
            }
        }
        Method res = fallbackByName != null ? fallbackByName : fallbackBySig;
        if (res != null) cachedGetForPhotoMethod = res;
        return res;
    }

    private static int sendSingleCopy(Object smh, int account, Object msgObj, long peer,
                                      boolean forwardFromMyName, boolean hideCaption,
                                      boolean notify, int scheduleDate, int scheduleRepeat,
                                      Object replyToTopMsg, long monoForumPeer, boolean allowServerMediaRef,
                                      boolean allowFallbackPhotoSize, CopyAttributionFormatter.Config attrConfig) {
        try {
            Object owner = getOwner(msgObj);
            if (owner == null) return RESULT_OK;

            ResolvedHeader resolved = buildAttribution(account, msgObj, owner, forwardFromMyName, attrConfig);
            CopyAttributionFormatter.FormattedHeader header = resolved != null ? resolved.header : null;
            Object media = getMappedField(owner, "TLRPC$Message", "media");
            String rawText = getMappedStringField(owner, "TLRPC$Message", "message");
            ArrayList<Object> rawEntities = getMappedListField(owner, "TLRPC$Message", "entities");

            if (isEmptyOrWebPageMedia(media)) {
                CopyAttributionFormatter.ComposedText composed = CopyAttributionFormatter.compose(
                        header, attrConfig, rawText, CopyAttributionFormatter.MAX_TEXT_LENGTH, false);
                if (TextUtils.isEmpty(composed.text)) return RESULT_OK;
                ArrayList<Object> entities = combineEntities(resolved, composed, rawEntities, true);
                Object webPage = media != null ? getMappedField(media, "TLRPC$MessageMedia", "webpage") : null;
                boolean ok = sendTextParams(smh, composed.text, peer, replyToTopMsg, monoForumPeer, webPage, entities, notify, scheduleDate, scheduleRepeat);
                if (!ok) Logger.w("ForwardAsCopy: sendTextParams failed peer=" + peer);
                return ok ? RESULT_OK : RESULT_SEND_FAILED;
            }

            Object photo = getMappedField(media, "TLRPC$MessageMedia", "photo");
            if (!isEmptyPhoto(photo)) {
                String body = hideCaption ? "" : rawText;
                CopyAttributionFormatter.ComposedText composed = CopyAttributionFormatter.compose(
                        header, attrConfig, body, CopyAttributionFormatter.MAX_CAPTION_LENGTH, true);
                ArrayList<Object> entities = combineEntities(resolved, composed, rawEntities, !hideCaption);

                File f = resolvePhotoFile(account, owner, photo, allowFallbackPhotoSize);
                if (allowServerMediaRef && hasServerRef(photo, "TLRPC$Photo")) {
                    if (sendExistingPhotoParams(smh, photo, f, peer, replyToTopMsg, monoForumPeer,
                            composed.text, entities, notify, scheduleDate, scheduleRepeat, msgObj)) {
                        return RESULT_OK;
                    }
                }
                if (f == null || !isCompletePhotoFile(f, 0L)) {
                    Logger.w("ForwardAsCopy: photo file missing or incomplete f=" + f);
                    return RESULT_MISSING_MEDIA;
                }
                boolean ok = sendPhotoFile(account, f, peer, replyToTopMsg, monoForumPeer, composed.text, entities,
                        notify, scheduleDate, scheduleRepeat);
                if (!ok) {
                    ok = sendSingleFileAsMedia(account, f, false, false, peer, replyToTopMsg, monoForumPeer, composed.text, entities,
                            notify, scheduleDate, scheduleRepeat);
                }
                if (!ok) Logger.w("ForwardAsCopy: sendPhotoFile failed path=" + f.getAbsolutePath());
                return ok ? RESULT_OK : RESULT_SEND_FAILED;
            }

            Object document = getMappedField(media, "TLRPC$MessageMedia", "document");
            if (!isEmptyDocument(document)) {
                if (isStickerMessage(msgObj, document)) {
                    boolean bottomAttr = attrConfig != null && attrConfig.position == CopyAttributionFormatter.POS_BOTTOM;
                    if (!bottomAttr && resolved != null) {
                        sendSeparateAttribution(smh, resolved, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                    }
                    boolean ok = sendStickerDocument(smh, document, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                    if (ok && bottomAttr && resolved != null) {
                        sendSeparateAttribution(smh, resolved, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                    }
                    if (!ok) Logger.w("ForwardAsCopy: sendStickerDocument failed");
                    return ok ? RESULT_OK : RESULT_SEND_FAILED;
                }
                String body = hideCaption ? "" : rawText;
                CopyAttributionFormatter.ComposedText composed = CopyAttributionFormatter.compose(
                        header, attrConfig, body, CopyAttributionFormatter.MAX_CAPTION_LENGTH, true);
                ArrayList<Object> entities = combineEntities(resolved, composed, rawEntities, !hideCaption);

                File f = resolveDocumentFile(account, owner, document);
                long expectedSize = getMappedLongOrIntField(document, "TLRPC$Document", "size");
                if (allowServerMediaRef && hasServerRef(document, "TLRPC$Document")) {
                    if (sendExistingDocumentParams(smh, document, f, peer, replyToTopMsg, monoForumPeer,
                            composed.text, entities, notify, scheduleDate, scheduleRepeat, msgObj)) {
                        return RESULT_OK;
                    }
                }
                if (!isCompleteDocumentFile(f, expectedSize)) {
                    Logger.w("ForwardAsCopy: document file missing or incomplete f=" + f
                            + " len=" + (f != null ? f.length() : -1) + " expected=" + expectedSize);
                    return RESULT_MISSING_MEDIA;
                }
                boolean isVideo = isVideoDocument(document);
                boolean isGif = isAnimatedGifDocument(document);
                if (isVideo || isGif) {
                    if (sendSingleFileAsMedia(account, f, isVideo, false, peer, replyToTopMsg, monoForumPeer,
                            composed.text, entities, notify, scheduleDate, scheduleRepeat)) {
                        return RESULT_OK;
                    }
                } else {
                    if (sendSingleDocumentAsMedia(account, f, peer, replyToTopMsg, monoForumPeer, composed.text, entities,
                            notify, scheduleDate, scheduleRepeat)) {
                        return RESULT_OK;
                    }
                }
                String mime = getMappedStringField(document, "TLRPC$Document", "mime_type");
                String fallbackCap = header != null
                        ? CopyAttributionFormatter.compose(
                                new CopyAttributionFormatter.FormattedHeader(header.plainFallback, header.plainFallback, header.entities),
                                attrConfig, body, CopyAttributionFormatter.MAX_CAPTION_LENGTH, true).text
                        : body;
                boolean ok = sendDocumentFile(account, f, mime, peer, replyToTopMsg, fallbackCap, notify);
                if (!ok) Logger.w("ForwardAsCopy: sendDocumentFile failed path=" + f.getAbsolutePath());
                return ok ? RESULT_OK : RESULT_SEND_FAILED;
            }

            boolean bottomAttr = attrConfig != null && attrConfig.position == CopyAttributionFormatter.POS_BOTTOM;
            if (isGeoOrVenueMedia(media)) {
                if (!bottomAttr && resolved != null) {
                    sendSeparateAttribution(smh, resolved, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                }
                boolean ok = sendMediaParams(smh, media, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate);
                if (ok && bottomAttr && resolved != null) {
                    sendSeparateAttribution(smh, resolved, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                }
                return ok ? RESULT_OK : RESULT_SEND_FAILED;
            }

            String phone = getMappedStringField(media, "TLRPC$MessageMedia", "phone_number");
            if (phone != null) {
                if (!bottomAttr && resolved != null) {
                    sendSeparateAttribution(smh, resolved, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                }
                boolean ok = sendContactParams(smh, media, phone, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                if (ok && bottomAttr && resolved != null) {
                    sendSeparateAttribution(smh, resolved, peer, replyToTopMsg, monoForumPeer, notify, scheduleDate, scheduleRepeat);
                }
                return ok ? RESULT_OK : RESULT_SEND_FAILED;
            }

            // Fallback: send text/caption if present
            if (!TextUtils.isEmpty(rawText)) {
                CopyAttributionFormatter.ComposedText composed = CopyAttributionFormatter.compose(
                        header, attrConfig, rawText, CopyAttributionFormatter.MAX_TEXT_LENGTH, false);
                ArrayList<Object> entities = combineEntities(resolved, composed, rawEntities, true);
                return sendTextParams(smh, composed.text, peer, replyToTopMsg, monoForumPeer, null, entities, notify, scheduleDate, scheduleRepeat)
                        ? RESULT_OK : RESULT_SEND_FAILED;
            }
            Logger.w("ForwardAsCopy: unsupported media without text: " + media.getClass().getName());
            return classifyUnsupportedFallbackResult(true, false);
        } catch (Throwable t) {
            Logger.e(t);
            return RESULT_SEND_FAILED;
        }
    }

    static int classifyUnsupportedFallbackResult(boolean hasNonEmptyUnsupportedMedia, boolean hasFallbackText) {
        if (hasFallbackText) return RESULT_OK;
        return hasNonEmptyUnsupportedMedia ? RESULT_SEND_FAILED : RESULT_OK;
    }

    private static void sendSeparateAttribution(
            Object smh, ResolvedHeader resolved, long peer, Object replyToTopMsg, long monoForumPeer,
            boolean notify, int scheduleDate, int scheduleRepeat) {
        if (resolved == null || resolved.header == null) return;
        CopyAttributionFormatter.ComposedText composed = new CopyAttributionFormatter.ComposedText(
                resolved.header.headerText, 0, 0, 0);
        ArrayList<Object> ents = combineEntities(resolved, composed, null, false);
        sendTextParams(smh, composed.text, peer, replyToTopMsg, monoForumPeer, null, ents, notify, scheduleDate, scheduleRepeat);
    }

    private static boolean sendMediaAlbum(int account, List<Object> bucket, long peer,
                                          boolean forwardFromMyName, boolean hideCaption,
                                          boolean notify, int scheduleDate, int scheduleRepeat,
                                          Object replyToTopMsg, long monoForumPeer,
                                          boolean allowFallbackPhotoSize, CopyAttributionFormatter.Config attrConfig) {
        try {
            Class<?> smiClass = ClassLoad.getClass(ClassNames.SENDING_MEDIA_INFO, Utils.classLoader, false);
            if (smiClass == null) return false;

            String pathField = Obfuscate.getFieldName("SendingMediaInfo", "path");
            String origPathField = Obfuscate.getFieldName("SendingMediaInfo", "originalPath");
            String captionField = Obfuscate.getFieldName("SendingMediaInfo", "caption");
            String entitiesField = Obfuscate.getFieldName("SendingMediaInfo", "entities");
            String isVideoField = Obfuscate.getFieldName("SendingMediaInfo", "isVideo");

            ArrayList<Object> mediaList = new ArrayList<>();
            for (Object msgObj : bucket) {
                Object owner = getOwner(msgObj);
                if (owner == null) continue;
                Object media = getMappedField(owner, "TLRPC$Message", "media");
                if (media == null) return false;

                File f = null;
                boolean isVideo = false;
                Object photo = getMappedField(media, "TLRPC$MessageMedia", "photo");
                Object doc = getMappedField(media, "TLRPC$MessageMedia", "document");
                if (!isEmptyPhoto(photo)) {
                    f = resolvePhotoFile(account, owner, photo, allowFallbackPhotoSize);
                    if (!isCompletePhotoFile(f, 0L)) return false;
                } else if (!isEmptyDocument(doc)) {
                    f = resolveDocumentFile(account, owner, doc);
                    long expectedSize = getMappedLongOrIntField(doc, "TLRPC$Document", "size");
                    if (!isCompleteDocumentFile(f, expectedSize)) return false;
                    isVideo = isVideoDocument(doc);
                }
                if (f == null || !f.exists()) return false;

                Object smi = smiClass.newInstance();
                String absPath = f.getAbsolutePath();
                ReflectHelper.setObjectField(smi, pathField, absPath);
                if (!TextUtils.isEmpty(origPathField)
                        && ReflectHelper.findFieldIfExists(smiClass, origPathField) != null) {
                    ReflectHelper.setObjectField(smi, origPathField, absPath);
                }
                ReflectHelper.setBooleanField(smi, isVideoField, isVideo);

                ResolvedHeader resolved = mediaList.isEmpty()
                        ? buildAttribution(account, msgObj, owner, forwardFromMyName, attrConfig)
                        : null;
                CopyAttributionFormatter.FormattedHeader header = resolved != null ? resolved.header : null;
                String rawCap = hideCaption ? "" : getMappedStringField(owner, "TLRPC$Message", "message");
                CopyAttributionFormatter.ComposedText composed = CopyAttributionFormatter.compose(
                        header, attrConfig, rawCap, CopyAttributionFormatter.MAX_CAPTION_LENGTH, true);
                if (!TextUtils.isEmpty(composed.text)) {
                    ReflectHelper.setObjectField(smi, captionField, composed.text);
                }
                ArrayList<Object> ents = combineEntities(resolved, composed,
                        getMappedListField(owner, "TLRPC$Message", "entities"), !hideCaption);
                if (ents != null && !ents.isEmpty()) {
                    ReflectHelper.setObjectField(smi, entitiesField, ents);
                }
                mediaList.add(smi);
            }

            if (mediaList.isEmpty()) return false;
            return invokePrepareSendingMedia(account, mediaList, peer, replyToTopMsg, monoForumPeer, false, true, notify, scheduleDate, scheduleRepeat);
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean sendSingleDocumentAsMedia(int account, File file, long peer, Object replyToTopMsg, long monoForumPeer,
                                                     String caption, ArrayList<Object> entities,
                                                     boolean notify, int scheduleDate, int scheduleRepeat) {
        return sendSingleFileAsMedia(account, file, false, true, peer, replyToTopMsg, monoForumPeer, caption, entities, notify, scheduleDate, scheduleRepeat);
    }

    private static boolean sendSingleFileAsMedia(int account, File file, boolean isVideo, boolean forceDocument,
                                                 long peer, Object replyToTopMsg, long monoForumPeer,
                                                 String caption, ArrayList<Object> entities,
                                                 boolean notify, int scheduleDate, int scheduleRepeat) {
        try {
            Class<?> smiClass = ClassLoad.getClass(ClassNames.SENDING_MEDIA_INFO, Utils.classLoader, false);
            if (smiClass == null) return false;
            Object smi = smiClass.newInstance();
            String absPath = file.getAbsolutePath();
            ReflectHelper.setObjectField(smi, Obfuscate.getFieldName("SendingMediaInfo", "path"), absPath);
            String origPathField = Obfuscate.getFieldName("SendingMediaInfo", "originalPath");
            if (!TextUtils.isEmpty(origPathField)
                    && ReflectHelper.findFieldIfExists(smiClass, origPathField) != null) {
                ReflectHelper.setObjectField(smi, origPathField, absPath);
            }
            ReflectHelper.setBooleanField(smi, Obfuscate.getFieldName("SendingMediaInfo", "isVideo"), isVideo);
            if (!TextUtils.isEmpty(caption)) {
                ReflectHelper.setObjectField(smi, Obfuscate.getFieldName("SendingMediaInfo", "caption"), caption);
            }
            if (entities != null && !entities.isEmpty()) {
                ReflectHelper.setObjectField(smi, Obfuscate.getFieldName("SendingMediaInfo", "entities"), entities);
            }
            ArrayList<Object> mediaList = new ArrayList<>(1);
            mediaList.add(smi);
            return invokePrepareSendingMedia(account, mediaList, peer, replyToTopMsg, monoForumPeer, forceDocument, false, notify, scheduleDate, scheduleRepeat);
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean sendTextParams(Object smh, String text, long peer, Object replyToTopMsg, long monoForumPeer,
                                          Object webPage, ArrayList<Object> entities,
                                          boolean notify, int scheduleDate, int scheduleRepeat) {
        Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
        if (paramsCls == null) return false;
        String ofText = Obfuscate.getMethodName("SendMessageParams", "ofText");
        if (ofText == null || "ofText".equals(ofText)) ofText = "of";

        Object params = null;
        for (Method m : paramsCls.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(ofText)
                    && paramsCls.isAssignableFrom(m.getReturnType())
                    && pt.length >= 12 && pt.length <= 16
                    && pt[0] == String.class && pt[1] == long.class) {
                Object[] args = new Object[pt.length];
                int msgObjIdx = 0;
                int boolIdx = 0;
                int intIdx = 0;
                args[0] = text;
                args[1] = peer;
                for (int i = 2; i < pt.length; i++) {
                    Class<?> t = pt[i];
                    if (t == boolean.class) {
                        if (boolIdx == 0) args[i] = webPage != null;
                        else if (boolIdx == 1) args[i] = notify;
                        else args[i] = Boolean.FALSE;
                        boolIdx++;
                    } else if (t == int.class) {
                        args[i] = (intIdx == 0) ? scheduleDate : scheduleRepeat;
                        intIdx++;
                    } else if (t == ArrayList.class) {
                        args[i] = entities;
                    } else if (webPage != null && t.isInstance(webPage)) {
                        args[i] = webPage;
                    } else if (isMessageObjectParam(t, replyToTopMsg)) {
                        if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                        msgObjIdx++;
                    }
                }
                try {
                    m.setAccessible(true);
                    params = m.invoke(null, args);
                    break;
                } catch (Throwable ignored) {}
            }
        }
        return invokeSendMessageParams(smh, params, monoForumPeer);
    }

    private static boolean sendMediaParams(Object smh, Object media, long peer, Object replyToTopMsg, long monoForumPeer,
                                           boolean notify, int scheduleDate) {
        Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
        if (paramsCls == null) return false;
        String ofMedia = Obfuscate.getMethodName("SendMessageParams", "ofMedia");
        if (ofMedia == null || "ofMedia".equals(ofMedia)) ofMedia = "of";

        Object params = null;
        for (Method m : paramsCls.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(ofMedia)
                    && pt.length >= 8 && pt.length <= 10
                    && pt[0].isInstance(media) && pt[1] == long.class) {
                Object[] args = new Object[pt.length];
                args[0] = media;
                args[1] = peer;
                int intIdx = 0;
                int msgObjIdx = 0;
                for (int i = 2; i < pt.length; i++) {
                    if (pt[i] == boolean.class) args[i] = notify;
                    else if (pt[i] == int.class) {
                        args[i] = (intIdx == 0) ? scheduleDate : 0;
                        intIdx++;
                    } else if (isMessageObjectParam(pt[i], replyToTopMsg)) {
                        if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                        msgObjIdx++;
                    }
                }
                try {
                    m.setAccessible(true);
                    params = m.invoke(null, args);
                    break;
                } catch (Throwable ignored) {}
            }
        }
        return invokeSendMessageParams(smh, params, monoForumPeer);
    }

    private static boolean sendContactParams(Object smh, Object media, String phone, long peer,
                                             Object replyToTopMsg, long monoForumPeer, boolean notify, int scheduleDate, int scheduleRepeat) {
        try {
            Object user = ClassLoad.newTlInstance(ClassNames.TLRPC_TL_USER_CONTACT_OLD2);
            if (user == null) {
                Class<?> userOldCls = ReflectHelper.findClassIfExists(ClassNames.TLRPC_TL_USER_CONTACT_OLD2, Utils.classLoader);
                if (userOldCls == null) return false;
                user = userOldCls.newInstance();
            }
            setMappedObjectField(user, "TLRPC$User", "phone", phone);
            setMappedObjectField(user, "TLRPC$User", "first_name", getMappedStringField(media, "TLRPC$MessageMedia", "first_name"));
            setMappedObjectField(user, "TLRPC$User", "last_name", getMappedStringField(media, "TLRPC$MessageMedia", "last_name"));
            setMappedLongField(user, "TLRPC$User", "id", getMappedLongField(media, "TLRPC$MessageMedia", "user_id"));

            Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
            if (paramsCls == null) return false;
            String ofUser = Obfuscate.getMethodName("SendMessageParams", "ofUser");
            if (ofUser == null || "ofUser".equals(ofUser)) ofUser = "of";

            Object params = null;
            for (Method m : paramsCls.getDeclaredMethods()) {
                Class<?>[] pt = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(ofUser)
                        && pt.length >= 8 && pt.length <= 10
                        && pt[0].isInstance(user) && pt[1] == long.class) {
                    Object[] args = new Object[pt.length];
                    args[0] = user;
                    args[1] = peer;
                    int intIdx = 0;
                    int msgObjIdx = 0;
                    for (int i = 2; i < pt.length; i++) {
                        if (pt[i] == boolean.class) args[i] = notify;
                        else if (pt[i] == int.class) { args[i] = (intIdx == 0) ? scheduleDate : scheduleRepeat; intIdx++; }
                        else if (isMessageObjectParam(pt[i], replyToTopMsg)) {
                            if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                            msgObjIdx++;
                        }
                    }
                    m.setAccessible(true);
                    params = m.invoke(null, args);
                    break;
                }
            }
            return invokeSendMessageParams(smh, params, monoForumPeer);
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean sendExistingPhotoParams(
            Object smh, Object photo, File localFile, long peer, Object replyToTopMsg, long monoForumPeer,
            String caption, ArrayList<Object> entities, boolean notify,
            int scheduleDate, int scheduleRepeat, Object parentObj) {
        Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
        if (paramsCls == null) return false;

        Method best = null;
        for (Method m : paramsCls.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (!Modifier.isStatic(m.getModifiers()) || !paramsCls.isAssignableFrom(m.getReturnType())) continue;
            if (pt.length < 25 || pt[0] != String.class || pt[1] != String.class) continue;
            for (Class<?> t : pt) {
                if (t.isInstance(photo)) {
                    if (best == null || pt.length > best.getParameterTypes().length) {
                        best = m;
                    }
                    break;
                }
            }
        }
        if (best == null) return false;

        Class<?>[] pt = best.getParameterTypes();
        Object[] args = new Object[pt.length];
        String localPath = (localFile != null && localFile.exists()) ? localFile.getAbsolutePath() : null;
        int strIdx = 0;
        int boolIdx = 0;
        int intIdx = 0;
        int msgObjIdx = 0;
        for (int i = 0; i < pt.length; i++) {
            Class<?> t = pt[i];
            if (t == String.class) {
                if (strIdx == 1) args[i] = caption;
                else if (strIdx == 2) args[i] = localPath;
                strIdx++;
            } else if (t.isInstance(photo) && args[i] == null && i > 1 && i < 10) {
                args[i] = photo;
            } else if (t == long.class) {
                args[i] = peer;
            } else if (t == boolean.class) {
                args[i] = (boolIdx == 1) ? notify : Boolean.FALSE;
                boolIdx++;
            } else if (t == int.class) {
                args[i] = (intIdx == 0) ? scheduleDate : (intIdx == 1 ? scheduleRepeat : 0);
                intIdx++;
            } else if (t == ArrayList.class) {
                args[i] = entities;
            } else if (t == Object.class) {
                args[i] = parentObj;
            } else if (isMessageObjectParam(t, replyToTopMsg)) {
                if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                msgObjIdx++;
            }
        }
        try {
            best.setAccessible(true);
            Object params = best.invoke(null, args);
            return invokeSendMessageParams(smh, params, monoForumPeer);
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean sendExistingDocumentParams(
            Object smh, Object document, File localFile, long peer, Object replyToTopMsg, long monoForumPeer,
            String caption, ArrayList<Object> entities, boolean notify,
            int scheduleDate, int scheduleRepeat, Object parentObj) {
        Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
        if (paramsCls == null) return false;
        String ofDoc = Obfuscate.getMethodName("SendMessageParams", "ofDocument");
        if (ofDoc == null || "ofDocument".equals(ofDoc)) ofDoc = "of";

        String localPath = (localFile != null && localFile.exists()) ? localFile.getAbsolutePath() : null;
        Object params = null;
        for (Method m : paramsCls.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(ofDoc)
                    && pt.length >= 15 && pt[0].isInstance(document)) {
                Object[] args = new Object[pt.length];
                args[0] = document;
                int strIdx = 0;
                int intIdx = 0;
                int boolIdx = 0;
                int msgObjIdx = 0;
                for (int i = 1; i < pt.length; i++) {
                    Class<?> t = pt[i];
                    if (t == long.class) {
                        args[i] = peer;
                    } else if (t == String.class) {
                        args[i] = (strIdx == 0) ? localPath : caption;
                        strIdx++;
                    } else if (t == ArrayList.class) {
                        args[i] = entities;
                    } else if (t == boolean.class) {
                        args[i] = (boolIdx == 0) ? notify : Boolean.FALSE;
                        boolIdx++;
                    } else if (t == int.class) {
                        args[i] = (intIdx == 0) ? scheduleDate : (intIdx == 1 ? scheduleRepeat : 0);
                        intIdx++;
                    } else if (t == Object.class) {
                        args[i] = parentObj;
                    } else if (isMessageObjectParam(t, replyToTopMsg)) {
                        if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                        msgObjIdx++;
                    }
                }
                try {
                    m.setAccessible(true);
                    params = m.invoke(null, args);
                    break;
                } catch (Throwable ignored) {}
            }
        }
        return invokeSendMessageParams(smh, params, monoForumPeer);
    }

    private static boolean sendStickerDocument(Object smh, Object document, long peer,
                                               Object replyToTopMsg, long monoForumPeer, boolean notify, int scheduleDate, int scheduleRepeat) {
        Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
        if (paramsCls == null) return false;
        String ofDoc = Obfuscate.getMethodName("SendMessageParams", "ofDocument");
        if (ofDoc == null || "ofDocument".equals(ofDoc)) ofDoc = "of";

        Object params = null;
        for (Method m : paramsCls.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(ofDoc)
                    && pt.length >= 15 && pt[0].isInstance(document)) {
                Object[] args = new Object[pt.length];
                args[0] = document;
                int intIdx = 0;
                int boolIdx = 0;
                int msgObjIdx = 0;
                for (int i = 1; i < pt.length; i++) {
                    if (pt[i] == long.class) args[i] = peer;
                    else if (pt[i] == boolean.class) { args[i] = (boolIdx == 0) ? notify : Boolean.FALSE; boolIdx++; }
                    else if (pt[i] == int.class) { args[i] = (intIdx == 0) ? scheduleDate : (intIdx == 1 ? scheduleRepeat : 0); intIdx++; }
                    else if (isMessageObjectParam(pt[i], replyToTopMsg)) {
                        if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                        msgObjIdx++;
                    }
                }
                try {
                    m.setAccessible(true);
                    params = m.invoke(null, args);
                    break;
                } catch (Throwable ignored) {}
            }
        }
        return invokeSendMessageParams(smh, params, monoForumPeer);
    }

    private static boolean invokeSendMessageParams(Object smh, Object params, long monoForumPeer) {
        if (smh == null || params == null) return false;
        applyMonoForumPeer(params, monoForumPeer);
        String sendParamsName = Obfuscate.getMethodName("SendMessagesHelper", "sendMessageParams");
        if (sendParamsName == null || "sendMessageParams".equals(sendParamsName)) sendParamsName = "sendMessage";
        try {
            ReflectHelper.callMethod(smh, sendParamsName, params);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean sendPhotoFile(int account, File file, long peer, Object replyToTopMsg, long monoForumPeer,
                                         String caption, ArrayList<Object> entities,
                                         boolean notify, int scheduleDate, int scheduleRepeat) {
        Class<?> smhClass = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
        Object accInst = getAccountInstance(account);
        if (smhClass == null || accInst == null) return false;

        String methodName = Obfuscate.getMethodName("SendMessagesHelper", "prepareSendingPhoto");
        if (methodName == null || "prepareSendingPhoto".equals(methodName)) methodName = "prepareSendingPhoto";

        Method best = null;
        for (Method m : smhClass.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(methodName)
                    && pt.length >= 18 && pt[0].isInstance(accInst)
                    && pt[1] == String.class && pt[3] == Uri.class && pt[4] == long.class) {
                if (best == null || pt.length > best.getParameterTypes().length) {
                    best = m;
                }
            }
        }
        if (best == null) return false;

        Object[] args = buildPrepareSendingPhotoArgs(
                best.getParameterTypes(), accInst, file.getAbsolutePath(), peer,
                replyToTopMsg, monoForumPeer, caption, entities, notify, scheduleDate, scheduleRepeat);
        try {
            best.setAccessible(true);
            best.invoke(null, args);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    static Object[] buildPrepareSendingPhotoArgs(
            Class<?>[] pt,
            Object accInst,
            String absPath,
            long peer,
            Object replyToTopMsg,
            long monoForumPeer,
            String caption,
            ArrayList<Object> entities,
            boolean notify,
            int scheduleDate,
            int scheduleRepeat) {
        Object[] args = new Object[pt.length];
        args[0] = accInst;
        args[1] = absPath;
        if (pt.length > 2 && pt[2] == String.class) {
            args[2] = absPath;
        }
        int totalIntsAfter2 = 0;
        for (int i = 2; i < pt.length; i++) {
            if (pt[i] == int.class) totalIntsAfter2++;
        }
        int boolIdx = 0;
        int intIdx = 0;
        int listIdx = 0;
        int longIdx = 0;
        int msgObjIdx = 0;
        for (int i = 2; i < pt.length; i++) {
            Class<?> t = pt[i];
            if (i == 2 && t == String.class) {
                continue;
            }
            if (t == long.class) {
                args[i] = (longIdx == 0) ? peer : (longIdx == 3 ? monoForumPeer : 0L);
                longIdx++;
            } else if (t == boolean.class) {
                args[i] = (boolIdx == 0) ? notify : Boolean.FALSE;
                boolIdx++;
            } else if (t == int.class) {
                if (intIdx == 1) {
                    args[i] = scheduleDate;
                } else if (intIdx == 2 && totalIntsAfter2 >= 3) {
                    args[i] = scheduleRepeat;
                } else {
                    args[i] = 0;
                }
                intIdx++;
            } else if (t == CharSequence.class) {
                args[i] = caption;
            } else if (t == ArrayList.class) {
                args[i] = (listIdx == 0) ? entities : null;
                listIdx++;
            } else if (isMessageObjectParam(t, replyToTopMsg)) {
                if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                msgObjIdx++;
            }
        }
        return args;
    }

    private static boolean sendDocumentFile(int account, File file, String mime, long peer, Object replyToTopMsg,
                                            String caption, boolean notify) {
        Class<?> smhClass = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
        Object accInst = getAccountInstance(account);
        if (smhClass == null || accInst == null) return false;

        String methodName = Obfuscate.getMethodName("SendMessagesHelper", "prepareSendingDocument");
        if (methodName == null || "prepareSendingDocument".equals(methodName)) methodName = "prepareSendingDocument";

        for (Method m : smhClass.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(methodName)
                    && pt.length >= 12 && pt[0].isInstance(accInst)
                    && pt[1] == String.class && pt[2] == String.class && pt[3] == Uri.class
                    && pt[4] == String.class && pt[5] == String.class && pt[6] == long.class) {
                Object[] args = new Object[pt.length];
                args[0] = accInst;
                args[1] = file.getAbsolutePath();
                args[2] = file.getAbsolutePath();
                args[4] = caption;
                args[5] = mime;
                args[6] = peer;
                int boolIdx = 0;
                int msgObjIdx = 0;
                for (int i = 7; i < pt.length; i++) {
                    Class<?> t = pt[i];
                    if (t == boolean.class) {
                        args[i] = (boolIdx == 0) ? notify : Boolean.FALSE;
                        boolIdx++;
                    } else if (t == int.class) {
                        args[i] = 0;
                    } else if (isMessageObjectParam(t, replyToTopMsg)) {
                        if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                        msgObjIdx++;
                    }
                }
                try {
                    m.setAccessible(true);
                    m.invoke(null, args);
                    return true;
                } catch (Throwable t) {
                    Logger.e(t);
                    return false;
                }
            }
        }
        return false;
    }

    private static boolean invokePrepareSendingMedia(int account, ArrayList<Object> mediaList, long peer,
                                                     Object replyToTopMsg, long monoForumPeer, boolean forceDocument,
                                                     boolean groupMedia, boolean notify,
                                                     int scheduleDate, int scheduleRepeat) {
        Class<?> smhClass = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
        Object accInst = getAccountInstance(account);
        if (smhClass == null || accInst == null) return false;

        String methodName = Obfuscate.getMethodName("SendMessagesHelper", "prepareSendingMedia");
        if (methodName == null || "prepareSendingMedia".equals(methodName)) methodName = "prepareSendingMedia";

        Method best = null;
        for (Method m : smhClass.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getName().equals(methodName)
                    && pt.length >= 18 && pt[0].isInstance(accInst)
                    && pt[1] == ArrayList.class && pt[2] == long.class) {
                if (best == null || pt.length > best.getParameterTypes().length) {
                    best = m;
                }
            }
        }
        if (best == null) return false;

        Class<?>[] pt = best.getParameterTypes();
        Object[] args = new Object[pt.length];
        args[0] = accInst;
        args[1] = mediaList;
        args[2] = peer;
        int boolIdx = 0;
        int intIdx = 0;
        int longIdx = 0;
        int msgObjIdx = 0;
        for (int i = 3; i < pt.length; i++) {
            Class<?> t = pt[i];
            if (t == long.class) {
                args[i] = (longIdx == 2) ? monoForumPeer : 0L;
                longIdx++;
            } else if (t == boolean.class) {
                if (boolIdx == 0) args[i] = forceDocument;
                else if (boolIdx == 1) args[i] = groupMedia;
                else if (boolIdx == 2) args[i] = notify;
                else args[i] = Boolean.FALSE;
                boolIdx++;
            } else if (t == int.class) {
                args[i] = (intIdx == 0) ? scheduleDate : (intIdx == 1 ? scheduleRepeat : 0);
                intIdx++;
            } else if (isMessageObjectParam(t, replyToTopMsg)) {
                if (shouldAssignTopicReply(msgObjIdx)) args[i] = replyToTopMsg;
                msgObjIdx++;
            }
        }
        try {
            best.setAccessible(true);
            best.invoke(null, args);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static boolean isMessageObjectParam(Class<?> t, Object replyToTopMsg) {
        Class<?> moCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
        if (moCls != null && t == moCls) return true;
        if (t.getName().contains("MessageObject")) return true;
        return replyToTopMsg != null && t.isInstance(replyToTopMsg);
    }

    private static Object getAccountInstance(int account) {
        Class<?> accCls = ClassLoad.getClass(ClassNames.ACCOUNT_INSTANCE, Utils.classLoader, false);
        if (accCls == null) return null;
        String getInst = Obfuscate.getMethodName("AccountInstance", "getInstance");
        if (getInst == null || "getInstance".equals(getInst)) getInst = "getInstance";
        try {
            return ReflectHelper.callStaticMethod(accCls, getInst, account);
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static File resolvePhotoFile(int account, Object owner, Object photo, boolean allowFallbackSize) {
        File attach = checkAttachPath(owner);
        if (attach != null && isCompletePhotoFile(attach, 0L)) return attach;

        FileLoader fl = FileLoader.getInstance(account);
        List<Object> sizesDesc = getPhotoSizesDesc(photo);
        if (!sizesDesc.isEmpty()) {
            Object best = sizesDesc.get(0);
            File bestFile = resolvePhotoFileForSize(fl, photo, best);
            if (isCompletePhotoFile(bestFile, getExpectedPhotoSizeBytes(best))) {
                return bestFile;
            }
            if (allowFallbackSize) {
                for (int i = 1; i < sizesDesc.size(); i++) {
                    Object ps = sizesDesc.get(i);
                    if (photoMaxDim(ps) < MIN_FALLBACK_PHOTO_DIM && i < sizesDesc.size() - 1) {
                        continue;
                    }
                    File f = resolvePhotoFileForSize(fl, photo, ps);
                    if (isCompletePhotoFile(f, getExpectedPhotoSizeBytes(ps))) {
                        return f;
                    }
                }
            } else {
                return null;
            }
        }
        File f = resolveExistingFile(callGetPathToAttach(fl, photo));
        if (isCompletePhotoFile(f, 0L)) return f;
        File mf = resolveExistingFile(callGetPathToMessage(fl, owner));
        return isCompletePhotoFile(mf, 0L) ? mf : null;
    }

    private static File resolvePhotoFileForSize(FileLoader fl, Object photo, Object photoSize) {
        if (fl == null || photoSize == null) return null;
        if (photo != null) {
            Object imgLoc = createImageLocationForPhoto(photoSize, photo);
            if (imgLoc != null) {
                File local = resolveExistingFile(callGetLocalFile(fl, imgLoc));
                if (local != null) return local;
            }
        }
        return resolveExistingFile(callGetPathToAttach(fl, photoSize));
    }

    private static File callGetLocalFile(FileLoader fl, Object imgLoc) {
        if (fl == null || imgLoc == null) return null;
        Object flObj = fl.getFileLoaderObject();
        if (flObj == null) return null;
        Method target = cachedGetLocalFileMethod;
        if (target == null) {
            String mapped = Obfuscate.getMethodName("FileLoader", "getLocalFile");
            Class<?> flCls = flObj.getClass();
            Method fallback = null;
            for (Method m : flCls.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != File.class) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 1 && pt[0].isInstance(imgLoc)) {
                    if (mapped != null && m.getName().equals(mapped)) {
                        target = m;
                        break;
                    }
                    if ("getLocalFile".equals(m.getName()) || fallback == null) {
                        fallback = m;
                    }
                }
            }
            if (target == null) target = fallback;
            if (target != null) cachedGetLocalFileMethod = target;
        }
        return target != null ? invokeFileMethod(target, flObj, imgLoc) : null;
    }

    static long getExpectedPhotoSizeBytes(Object photoSize) {
        if (photoSize == null) return 0L;
        long size = getMappedLongOrIntField(photoSize, "TLRPC$PhotoSize", "size");
        if (ClassLoad.isTlInstance(photoSize, ClassNames.TLRPC_TL_PHOTO_SIZE_PROGRESSIVE, "TL_photoSizeProgressive")
                || photoSize.getClass().getSimpleName().contains("Progressive")) {
            ArrayList<Object> progSizes = getMappedListField(photoSize, "TLRPC$TL_photoSizeProgressive", "sizes");
            if (progSizes != null && !progSizes.isEmpty()) {
                Object last = progSizes.get(progSizes.size() - 1);
                if (last instanceof Number) {
                    size = Math.max(size, ((Number) last).longValue());
                }
            }
        }
        return Math.max(0L, size);
    }

    static boolean isCompletePhotoFile(File file, long expectedBytes) {
        if (!existsNonEmpty(file) || !file.canRead()) return false;
        long len = file.length();
        if (expectedBytes > 0L && len < expectedBytes) {
            return false;
        }
        return hasValidImageHeaderAndTail(file);
    }

    static boolean isCompleteDocumentFile(File file, long expectedBytes) {
        if (!existsNonEmpty(file) || !file.canRead()) return false;
        return expectedBytes <= 0L || file.length() >= expectedBytes;
    }

    static boolean hasValidImageHeaderAndTail(File file) {
        if (file == null || !file.isFile()) return false;
        long len = file.length();
        if (len < 12L) return false;
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            byte[] head = new byte[12];
            int hRead = raf.read(head);
            if (hRead < 12) return false;

            // JPEG: starts with SOI (FF D8) and must contain EOI (FF D9) near EOF
            if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) {
                int tailLen = (int) Math.min(len, 64L);
                byte[] tail = new byte[tailLen];
                raf.seek(len - tailLen);
                int tRead = raf.read(tail);
                if (tRead < 2) return false;
                for (int i = tRead - 2; i >= 0; i--) {
                    if ((tail[i] & 0xFF) == 0xFF && (tail[i + 1] & 0xFF) == 0xD9) {
                        return true;
                    }
                }
                return false;
            }

            // PNG: 89 50 4E 47 0D 0A 1A 0A ... IEND
            if ((head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G'
                    && head[4] == 0x0D && head[5] == 0x0A && head[6] == 0x1A && head[7] == 0x0A) {
                int tailLen = (int) Math.min(len, 64L);
                byte[] tail = new byte[tailLen];
                raf.seek(len - tailLen);
                int tRead = raf.read(tail);
                for (int i = tRead - 4; i >= 0; i--) {
                    if (tail[i] == 'I' && tail[i + 1] == 'E' && tail[i + 2] == 'N' && tail[i + 3] == 'D') {
                        return true;
                    }
                }
                return false;
            }

            // WebP: RIFF <uint32-le size> WEBP
            if (head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                    && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
                long riffPayload = (head[4] & 0xFFL)
                        | ((head[5] & 0xFFL) << 8)
                        | ((head[6] & 0xFFL) << 16)
                        | ((head[7] & 0xFFL) << 24);
                return riffPayload >= 4L && len >= riffPayload + 8L;
            }

            // GIF: GIF87a / GIF89a ending with trailer 0x3B
            if (head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8'
                    && (head[4] == '7' || head[4] == '9') && head[5] == 'a') {
                int tailLen = (int) Math.min(len, 16L);
                byte[] tail = new byte[tailLen];
                raf.seek(len - tailLen);
                int tRead = raf.read(tail);
                for (int i = tRead - 1; i >= 0; i--) {
                    int b = tail[i] & 0xFF;
                    if (b == 0x00) continue;
                    return b == 0x3B;
                }
                return false;
            }

            // Unknown format (e.g., HEIC/AVIF): require minimum plausible header size
            return len >= 64L;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static File resolveDocumentFile(int account, Object owner, Object document) {
        File attach = checkAttachPath(owner);
        if (attach != null) return attach;

        if (!ClientManager.isTgnetObfuscated()) {
            String localPath = getStringField(document, "localPath");
            if (!TextUtils.isEmpty(localPath)) {
                File localFile = new File(localPath);
                if (existsNonEmpty(localFile)) return localFile;
            }
        }

        FileLoader fl = FileLoader.getInstance(account);
        File f = resolveExistingFile(callGetPathToMessage(fl, owner));
        if (f != null) return f;

        return resolveExistingFile(callGetPathToAttach(fl, document));
    }

    private static File resolveExistingFile(File candidate) {
        if (existsNonEmpty(candidate)) return candidate;
        return findInMediaDirs(candidate);
    }

    private static File checkAttachPath(Object owner) {
        String p = getMappedStringField(owner, "TLRPC$Message", "attachPath");
        if (p != null && !p.isEmpty()) {
            File f = new File(p);
            if (existsNonEmpty(f)) return f;
        }
        return null;
    }

    private static List<Object> getPhotoSizesDesc(Object photo) {
        ArrayList<Object> sizes = getMappedListField(photo, "TLRPC$Photo", "sizes");
        if (sizes == null || sizes.isEmpty()) return Collections.emptyList();
        List<Object> candidates = new ArrayList<>();
        for (Object ps : sizes) {
            if (!isDownloadablePhotoSize(ps)) continue;
            candidates.add(ps);
        }
        Collections.sort(candidates, new Comparator<Object>() {
            @Override
            public int compare(Object a, Object b) {
                return Long.compare(photoArea(b), photoArea(a));
            }
        });
        return candidates;
    }

    private static boolean isDownloadablePhotoSize(Object ps) {
        if (ps == null) return false;
        if (ClassLoad.isTlInstance(ps, ClassNames.TLRPC_TL_PHOTO_SIZE, "TL_photoSize")
                || ClassLoad.isTlInstance(ps, ClassNames.TLRPC_TL_PHOTO_SIZE_PROGRESSIVE, "TL_photoSizeProgressive")) {
            return true;
        }
        if (ClientManager.isTgnetObfuscated()) {
            return false;
        }
        String sn = ps.getClass().getSimpleName();
        return !sn.contains("Empty") && !sn.contains("Stripped")
                && !sn.contains("Path") && !sn.contains("Cached");
    }

    private static long photoArea(Object ps) {
        int w = getMappedIntField(ps, "TLRPC$PhotoSize", "w");
        int h = getMappedIntField(ps, "TLRPC$PhotoSize", "h");
        return (long) w * h;
    }

    private static int photoMaxDim(Object ps) {
        int w = getMappedIntField(ps, "TLRPC$PhotoSize", "w");
        int h = getMappedIntField(ps, "TLRPC$PhotoSize", "h");
        return Math.max(w, h);
    }

    private static File callGetPathToMessage(FileLoader fl, Object owner) {
        if (owner == null) return null;
        Class<?> flClass = ClassLoad.getClass(ClassNames.FILE_LOADER, Utils.classLoader, false);
        if (flClass == null) return null;
        String mName = Obfuscate.getMethodName("FileLoader", "getPathToMessage");
        if (mName == null || "getPathToMessage".equals(mName)) mName = "getPathToMessage";
        Object flObj = fl.getFileLoaderObject();
        File firstNonNull = null;
        for (int pass = 0; pass < 2; pass++) {
            boolean wantMapped = (pass == 0);
            boolean matchedMapped = false;
            for (Method m : flClass.getDeclaredMethods()) {
                if (m.getReturnType() != File.class || m.getName().equals(mName) != wantMapped) continue;
                Class<?>[] pt = m.getParameterTypes();
                Object target = Modifier.isStatic(m.getModifiers()) ? null : flObj;
                if (pt.length == 1 && pt[0].isInstance(owner)) {
                    matchedMapped = true;
                    File f = invokeFileMethod(m, target, owner);
                    if (existsNonEmpty(f)) return f;
                    if (firstNonNull == null && f != null) firstNonNull = f;
                } else if (pt.length == 3 && pt[0].isInstance(owner)
                        && pt[1] == boolean.class && pt[2] == boolean.class) {
                    matchedMapped = true;
                    File f = invokeFileMethod(m, target, owner, Boolean.TRUE, Boolean.TRUE);
                    if (existsNonEmpty(f)) return f;
                    if (firstNonNull == null && f != null) firstNonNull = f;
                }
            }
            if (wantMapped && matchedMapped) break;
        }
        return firstNonNull;
    }

    private static File callGetPathToAttach(FileLoader fl, Object tlObj) {
        if (tlObj == null) return null;
        Class<?> flClass = ClassLoad.getClass(ClassNames.FILE_LOADER, Utils.classLoader, false);
        if (flClass == null) return null;
        String mName = Obfuscate.getMethodName("FileLoader", "getPathToAttach");
        if (mName == null || "getPathToAttach".equals(mName)) mName = "getPathToAttach";
        Object flObj = fl.getFileLoaderObject();
        File firstNonNull = null;
        for (int pass = 0; pass < 2; pass++) {
            boolean wantMapped = (pass == 0);
            boolean matchedMapped = false;
            for (Method m : flClass.getDeclaredMethods()) {
                if (m.getReturnType() != File.class || m.getName().equals(mName) != wantMapped) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length < 1 || !pt[0].isInstance(tlObj)) continue;
                Object target = Modifier.isStatic(m.getModifiers()) ? null : flObj;
                if (pt.length == 1) {
                    matchedMapped = true;
                    File f = invokeFileMethod(m, target, tlObj);
                    if (existsNonEmpty(f)) return f;
                    if (firstNonNull == null && f != null) firstNonNull = f;
                } else if (pt.length == 2 && pt[1] == boolean.class) {
                    matchedMapped = true;
                    for (boolean forceCache : new boolean[]{false, true}) {
                        File f = invokeFileMethod(m, target, tlObj, forceCache);
                        if (existsNonEmpty(f)) return f;
                        if (firstNonNull == null && f != null) firstNonNull = f;
                    }
                } else if (pt.length == 3 && pt[1] == String.class && pt[2] == boolean.class) {
                    matchedMapped = true;
                    for (boolean forceCache : new boolean[]{false, true}) {
                        File f = invokeFileMethod(m, target, tlObj, null, forceCache);
                        if (existsNonEmpty(f)) return f;
                        if (firstNonNull == null && f != null) firstNonNull = f;
                    }
                }
            }
            if (wantMapped && matchedMapped) break;
        }
        return firstNonNull;
    }

    private static File invokeFileMethod(Method m, Object target, Object... args) {
        try {
            m.setAccessible(true);
            Object res = m.invoke(target, args);
            return res instanceof File ? (File) res : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static File findInMediaDirs(File orig) {
        if (orig == null) return null;
        String fileName = orig.getName();
        if (TextUtils.isEmpty(fileName)) return null;

        Method dirMethod = cachedGetDirMethod;
        if (dirMethod == null && !getDirMethodScanned) {
            synchronized (ForwardAsCopyHelper.class) {
                if (!getDirMethodScanned) {
                    Class<?> flClass = ClassLoad.getClass(ClassNames.FILE_LOADER, Utils.classLoader, false);
                    if (flClass != null) {
                        String name = Obfuscate.getMethodName("FileLoader", "getDirectory");
                        if (name == null || "getDirectory".equals(name)) name = "getDirectory";
                        Method mapped = ReflectHelper.findMethodExactIfExists(flClass, name, int.class);
                        if (mapped != null && mapped.getReturnType() == File.class) {
                            cachedGetDirMethod = mapped;
                        } else {
                            for (Method m : flClass.getDeclaredMethods()) {
                                Class<?>[] pt = m.getParameterTypes();
                                if (Modifier.isStatic(m.getModifiers()) && m.getReturnType() == File.class
                                        && pt.length == 1 && pt[0] == int.class) {
                                    cachedGetDirMethod = m;
                                    break;
                                }
                            }
                        }
                    }
                    getDirMethodScanned = true;
                    dirMethod = cachedGetDirMethod;
                }
            }
        }
        if (dirMethod == null) return null;

        for (int dirId : MEDIA_DIRS) {
            File dir = invokeFileMethod(dirMethod, null, dirId);
            if (dir != null) {
                File candidate = new File(dir, fileName);
                if (existsNonEmpty(candidate)) return candidate;
            }
        }
        return null;
    }

    private static boolean existsNonEmpty(File f) {
        if (f == null || !f.exists() || !f.isFile() || f.length() <= 0) return false;
        String name = f.getName();
        return !name.endsWith(".temp") && !name.endsWith(".preload");
    }

    private static boolean isEmptyPhoto(Object photo) {
        if (photo == null) return true;
        if (!ClientManager.isTgnetObfuscated() && photo.getClass().getSimpleName().contains("Empty")) {
            return true;
        }
        ArrayList<Object> sizes = getMappedListField(photo, "TLRPC$Photo", "sizes");
        long id = getMappedLongOrIntField(photo, "TLRPC$Photo", "id");
        return id == 0L && (sizes == null || sizes.isEmpty());
    }

    private static boolean isEmptyDocument(Object document) {
        if (document == null) return true;
        if (!ClientManager.isTgnetObfuscated() && document.getClass().getSimpleName().contains("Empty")) {
            return true;
        }
        long id = getMappedLongOrIntField(document, "TLRPC$Document", "id");
        long size = getMappedLongOrIntField(document, "TLRPC$Document", "size");
        ArrayList<Object> attrs = getMappedListField(document, "TLRPC$Document", "attributes");
        return id == 0L && size == 0L && (attrs == null || attrs.isEmpty());
    }

    private static boolean isEmptyOrWebPageMedia(Object media) {
        if (media == null) return true;
        if (ClassLoad.isTlInstance(media, ClassNames.TLRPC_MESSAGE_MEDIA_EMPTY, "MediaEmpty")
                || ClassLoad.isTlInstance(media, ClassNames.TLRPC_MESSAGE_MEDIA_WEBPAGE, "MediaWebPage")) {
            return true;
        }
        return getMappedField(media, "TLRPC$MessageMedia", "webpage") != null;
    }

    private static boolean isGeoOrVenueMedia(Object media) {
        if (media == null) return false;
        if (getMappedField(media, "TLRPC$MessageMedia", "geo") != null) return true;
        if (!ClientManager.isTgnetObfuscated()) {
            String sn = media.getClass().getSimpleName();
            return sn.contains("Geo") || sn.contains("Venue");
        }
        return false;
    }

    private static boolean isStickerMessage(Object msgObj, Object document) {
        ArrayList<Object> attrs = getMappedListField(document, "TLRPC$Document", "attributes");
        if (attrs != null) {
            for (Object a : attrs) {
                if (ClassLoad.isTlInstance(a, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_STICKER, "Sticker")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isVideoDocument(Object document) {
        ArrayList<Object> attrs = getMappedListField(document, "TLRPC$Document", "attributes");
        if (attrs != null) {
            for (Object a : attrs) {
                if (ClassLoad.isTlInstance(a, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_VIDEO, "AttributeVideo")) {
                    return true;
                }
            }
        }
        String mime = getMappedStringField(document, "TLRPC$Document", "mime_type");
        return mime != null && mime.startsWith("video/");
    }

    private static boolean isAnimatedGifDocument(Object document) {
        ArrayList<Object> attrs = getMappedListField(document, "TLRPC$Document", "attributes");
        if (attrs != null) {
            for (Object a : attrs) {
                if (ClassLoad.isTlInstance(a, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_ANIMATED, "AttributeAnimated")) {
                    return true;
                }
            }
        }
        String mime = getMappedStringField(document, "TLRPC$Document", "mime_type");
        return "image/gif".equalsIgnoreCase(mime);
    }

    private static final class ResolvedHeader {
        final CopyAttributionFormatter.FormattedHeader header;
        final Object mc;
        final Object senderUser;

        ResolvedHeader(CopyAttributionFormatter.FormattedHeader header, Object mc, Object senderUser) {
            this.header = header;
            this.mc = mc;
            this.senderUser = senderUser;
        }
    }

    static final class ResolvedSender {
        final String name;
        final String url;
        final Object user;

        ResolvedSender(String name, String url, Object user) {
            this.name = name;
            this.url = url;
            this.user = user;
        }
    }

    static boolean isEmptyStr(String s) {
        return s == null || s.isEmpty();
    }

    static ResolvedSender resolveForwardedSender(Object mc, Object fwdFrom) {
        if (fwdFrom == null) return null;
        Object fromPeer = getMappedField(fwdFrom, "TLRPC$MessageFwdHeader", "from_id");
        if (fromPeer != null) {
            long fwdUserId = getMappedLongField(fromPeer, "TLRPC$Peer", "user_id");
            long fwdChannelId = getMappedLongField(fromPeer, "TLRPC$Peer", "channel_id");
            long fwdChatId = getMappedLongField(fromPeer, "TLRPC$Peer", "chat_id");
            if (fwdUserId != 0L) {
                Object fwdUser = getUserById(mc, fwdUserId);
                String name = formatUserName(fwdUser, fwdUserId);
                String su = getActiveUsername(fwdUser, "TLRPC$User");
                String url = !isEmptyStr(su) ? ("https://t.me/" + su) : null;
                return new ResolvedSender(name, url, fwdUser);
            }
            if (fwdChannelId != 0L) {
                Object fwdChat = getChatById(mc, fwdChannelId);
                if (fwdChat != null) {
                    String title = getMappedStringField(fwdChat, "TLRPC$Chat", "title");
                    String scu = getActiveUsername(fwdChat, "TLRPC$Chat");
                    String url = !isEmptyStr(scu) ? ("https://t.me/" + scu) : null;
                    if (!isEmptyStr(title)) {
                        return new ResolvedSender(title, url, null);
                    }
                }
                String fwdPostAuthor = getMappedStringField(fwdFrom, "TLRPC$MessageFwdHeader", "post_author");
                if (!isEmptyStr(fwdPostAuthor)) {
                    return new ResolvedSender(fwdPostAuthor, null, null);
                }
            }
            if (fwdChatId != 0L) {
                Object fwdChat = getChatById(mc, fwdChatId);
                if (fwdChat != null) {
                    String title = getMappedStringField(fwdChat, "TLRPC$Chat", "title");
                    if (!isEmptyStr(title)) {
                        return new ResolvedSender(title, null, null);
                    }
                }
            }
        }
        String fromName = getMappedStringField(fwdFrom, "TLRPC$MessageFwdHeader", "from_name");
        if (!isEmptyStr(fromName)) {
            String trimmed = fromName.trim();
            if (!trimmed.isEmpty()) {
                return new ResolvedSender(trimmed, null, null);
            }
        }
        return null;
    }

    private static ResolvedHeader buildAttribution(
            int account,
            Object msgObj,
            Object owner,
            boolean forwardFromMyName,
            CopyAttributionFormatter.Config attrConfig) {
        if (forwardFromMyName || attrConfig == null || !attrConfig.enabled) {
            return null;
        }
        long did = getMessageDialogId(msgObj, owner);
        if (did == 0L) return null;

        int msgId = getMappedIntField(owner, "TLRPC$Message", "id");
        long dateEpochSec = getMappedLongOrIntField(owner, "TLRPC$Message", "date");
        Object fwdFrom = getMappedField(owner, "TLRPC$Message", "fwd_from");
        if (dateEpochSec <= 0L && fwdFrom != null) {
            dateEpochSec = getMappedLongOrIntField(fwdFrom, "TLRPC$MessageFwdHeader", "date");
        }
        String chatTitle = null;
        String messageUrl = null;
        String senderName = null;
        String senderUrl = null;
        Object senderUser = null;
        Object mc = null;

        try {
            MessagesController mcWrapper = MessagesController.getInstance(account);
            mc = mcWrapper != null ? mcWrapper.getMessagesControllerObject() : null;
            ResolvedSender fwdSender = resolveForwardedSender(mc, fwdFrom);

            if (did < 0) {
                long chatAbsId = -did;
                Object chat = getChatById(mc, chatAbsId);
                if (chat != null) {
                    chatTitle = getMappedStringField(chat, "TLRPC$Chat", "title");
                }

                String chatUsername = getActiveUsername(chat, "TLRPC$Chat");
                Object peerId = getMappedField(owner, "TLRPC$Message", "peer_id");
                long channelId = peerId != null ? getMappedLongField(peerId, "TLRPC$Peer", "channel_id") : 0L;
                if (channelId == 0L && chat != null
                        && (getMappedBooleanField(chat, "TLRPC$Chat", "megagroup")
                        || getMappedBooleanField(chat, "TLRPC$Chat", "broadcast"))) {
                    channelId = chatAbsId;
                }

                int topicId = 0;
                Object replyTo = getMappedField(owner, "TLRPC$Message", "reply_to");
                if (replyTo != null && getMappedBooleanField(replyTo, "TLRPC$MessageReplyHeader", "forum_topic")) {
                    topicId = getMappedIntField(replyTo, "TLRPC$MessageReplyHeader", "reply_to_top_id");
                    if (topicId <= 0) {
                        topicId = getMappedIntField(replyTo, "TLRPC$MessageReplyHeader", "reply_to_msg_id");
                    }
                }

                if (msgId > 0) {
                    if (!TextUtils.isEmpty(chatUsername)) {
                        messageUrl = topicId > 0
                                ? ("https://t.me/" + chatUsername + "/" + topicId + "/" + msgId)
                                : ("https://t.me/" + chatUsername + "/" + msgId);
                    } else if (channelId > 0L) {
                        messageUrl = topicId > 0
                                ? ("https://t.me/c/" + channelId + "/" + topicId + "/" + msgId)
                                : ("https://t.me/c/" + channelId + "/" + msgId);
                    }
                }

                if (fwdSender != null && !TextUtils.isEmpty(fwdSender.name)) {
                    senderName = fwdSender.name;
                    senderUrl = fwdSender.url;
                    senderUser = fwdSender.user;
                } else {
                    Object fromPeer = getMappedField(owner, "TLRPC$Message", "from_id");
                    if (fromPeer != null) {
                        long fromUserId = getMappedLongField(fromPeer, "TLRPC$Peer", "user_id");
                        long fromChannelId = getMappedLongField(fromPeer, "TLRPC$Peer", "channel_id");
                        if (fromUserId != 0L) {
                            senderUser = getUserById(mc, fromUserId);
                            senderName = formatUserName(senderUser, fromUserId);
                            String su = getActiveUsername(senderUser, "TLRPC$User");
                            if (!TextUtils.isEmpty(su)) {
                                senderUrl = "https://t.me/" + su;
                            }
                        } else if (fromChannelId != 0L && fromChannelId != chatAbsId) {
                            Object sChat = getChatById(mc, fromChannelId);
                            if (sChat != null) {
                                senderName = getMappedStringField(sChat, "TLRPC$Chat", "title");
                                String scu = getActiveUsername(sChat, "TLRPC$Chat");
                                if (!TextUtils.isEmpty(scu)) {
                                    senderUrl = "https://t.me/" + scu;
                                }
                            }
                        }
                    }
                    if (TextUtils.isEmpty(senderName)) {
                        String postAuthor = getMappedStringField(owner, "TLRPC$Message", "post_author");
                        if (!TextUtils.isEmpty(postAuthor)) {
                            senderName = postAuthor;
                        }
                    }
                }
                if (senderName != null && senderName.equals(chatTitle)) {
                    senderName = null;
                    senderUser = null;
                    senderUrl = null;
                }
            } else {
                if (fwdSender != null && !TextUtils.isEmpty(fwdSender.name)) {
                    senderName = fwdSender.name;
                    senderUrl = fwdSender.url;
                    senderUser = fwdSender.user;
                } else {
                    long senderUserId = did;
                    if (getMappedBooleanField(owner, "TLRPC$Message", "out")) {
                        try {
                            UserConfig uc = UserConfig.getInstance(account);
                            long selfId = uc != null ? uc.getClientUserId() : 0L;
                            if (selfId != 0L) senderUserId = selfId;
                        } catch (Throwable ignored) {}
                    }
                    senderUser = getUserById(mc, senderUserId);
                    senderName = formatUserName(senderUser, senderUserId);
                    String su = getActiveUsername(senderUser, "TLRPC$User");
                    if (!TextUtils.isEmpty(su)) {
                        senderUrl = "https://t.me/" + su;
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }

        boolean hasMentionableUser = senderUser != null
                && (senderUrl != null || isValidInputUser(getInputUser(mc, senderUser)));
        CopyAttributionFormatter.SourceMeta meta = new CopyAttributionFormatter.SourceMeta(
                senderName, senderUrl, hasMentionableUser,
                chatTitle, messageUrl, msgId, dateEpochSec, TimeZone.getDefault());
        CopyAttributionFormatter.FormattedHeader formatted = CopyAttributionFormatter.format(attrConfig, meta);
        if (formatted == null) return null;
        return new ResolvedHeader(formatted, mc, hasMentionableUser ? senderUser : null);
    }

    private static ArrayList<Object> combineEntities(
            ResolvedHeader resolved,
            CopyAttributionFormatter.ComposedText composed,
            ArrayList<Object> rawEntities,
            boolean includeBodyEntities) {
        ArrayList<Object> result = new ArrayList<>();
        int totalLen = composed != null && composed.text != null ? composed.text.length() : 0;

        if (resolved != null && resolved.header != null && composed != null) {
            for (CopyAttributionFormatter.EntitySpec spec : resolved.header.entities) {
                int off = spec.offset + composed.headerShift;
                int len = Math.min(spec.length, Math.max(0, totalLen - off));
                if (off < 0 || len <= 0) continue;
                Object ent = instantiateEntitySpec(spec, off, len, resolved.mc, resolved.senderUser);
                if (ent != null) {
                    result.add(ent);
                }
            }
        }

        if (includeBodyEntities && rawEntities != null && !rawEntities.isEmpty()
                && composed != null && composed.bodyLimit > 0) {
            ArrayList<Object> shifted = cloneAndShiftEntities(rawEntities, composed.bodyShift, composed.bodyLimit);
            if (shifted != null) {
                result.addAll(shifted);
            }
        }
        return result.isEmpty() ? null : result;
    }

    private static Object instantiateEntitySpec(
            CopyAttributionFormatter.EntitySpec spec,
            int off,
            int len,
            Object mc,
            Object senderUser) {
        switch (spec.kind) {
            case ITALIC:
                return createSimpleEntity(ClassNames.TLRPC_TL_MESSAGE_ENTITY_ITALIC, off, len);
            case BOLD:
                return createSimpleEntity(ClassNames.TLRPC_TL_MESSAGE_ENTITY_BOLD, off, len);
            case BLOCKQUOTE:
                return createSimpleEntity(ClassNames.TLRPC_TL_MESSAGE_ENTITY_BLOCKQUOTE, off, len);
            case TEXT_URL:
                return createTextUrlEntity(off, len, spec.url);
            case MENTION_NAME:
                return (senderUser != null && mc != null)
                        ? createMentionNameEntity(mc, off, len, senderUser)
                        : null;
            default:
                return null;
        }
    }

    private static Object createSimpleEntity(String className, int offset, int length) {
        try {
            Object ent = ClassLoad.newTlInstance(className);
            if (ent == null) return null;
            setMappedIntField(ent, "TLRPC$MessageEntity", "offset", offset);
            setMappedIntField(ent, "TLRPC$MessageEntity", "length", length);
            return ent;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getActiveUsername(Object obj, String ownerKey) {
        if (obj == null) return null;
        String u = getMappedStringField(obj, ownerKey, "username");
        if (!isEmptyStr(u)) return u;
        ArrayList<Object> list = getMappedListField(obj, ownerKey, "usernames");
        if (list != null) {
            for (Object item : list) {
                if (item == null) continue;
                if (getMappedBooleanField(item, "TLRPC$TL_username", "active")) {
                    String name = getMappedStringField(item, "TLRPC$TL_username", "username");
                    if (!isEmptyStr(name)) return name;
                }
            }
        }
        return null;
    }

    private static String formatUserName(Object user, long fallbackId) {
        if (user != null) {
            String fn = getMappedStringField(user, "TLRPC$User", "first_name");
            String ln = getMappedStringField(user, "TLRPC$User", "last_name");
            String full = ((fn != null ? fn : "") + (ln != null && !ln.isEmpty() ? " " + ln : "")).trim();
            if (!full.isEmpty()) return full;
            String uname = getActiveUsername(user, "TLRPC$User");
            if (!isEmptyStr(uname)) return "@" + uname;
        }
        return fallbackId != 0L ? ("User " + fallbackId) : null;
    }

    private static Object createTextUrlEntity(int offset, int length, String url) {
        try {
            Object ent = ClassLoad.newTlInstance(ClassNames.TLRPC_TL_MESSAGE_ENTITY_TEXT_URL);
            if (ent == null) return null;
            setMappedIntField(ent, "TLRPC$MessageEntity", "offset", offset);
            setMappedIntField(ent, "TLRPC$MessageEntity", "length", length);
            setMappedObjectField(ent, "TLRPC$MessageEntity", "url", url);
            return ent;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object createMentionNameEntity(Object mc, int offset, int length, Object user) {
        try {
            Object inputUser = getInputUser(mc, user);
            if (!isValidInputUser(inputUser)) return null;
            Object ent = ClassLoad.newTlInstance(ClassNames.TLRPC_TL_INPUT_MESSAGE_ENTITY_MENTION_NAME);
            if (ent == null) return null;
            setMappedIntField(ent, "TLRPC$MessageEntity", "offset", offset);
            setMappedIntField(ent, "TLRPC$MessageEntity", "length", length);
            setMappedObjectField(ent, "TLRPC$TL_inputMessageEntityMentionName", "user_id", inputUser);
            return ent;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean isValidInputUser(Object inputUser) {
        if (inputUser == null) return false;
        if (ClassLoad.isTlInstance(inputUser, ClassNames.TLRPC_TL_INPUT_USER_SELF, "TL_inputUserSelf")) {
            return true;
        }
        if (!ClientManager.isTgnetObfuscated()
                && inputUser.getClass().getSimpleName().contains("Empty")) {
            return false;
        }
        long userId = getMappedLongField(inputUser, "TLRPC$InputUser", "user_id");
        long accessHash = getMappedLongField(inputUser, "TLRPC$InputUser", "access_hash");
        return userId != 0L && accessHash != 0L;
    }

    private static Object getInputUser(Object mc, Object user) {
        if (mc == null || user == null) return null;
        Class<?> userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
        String mapped = Obfuscate.getMethodName("MessagesController", "getInputUser");
        if (mapped != null && userCls != null) {
            Method m = ReflectHelper.findMethodExactIfExists(mc.getClass(), mapped, userCls);
            if (m != null && !Modifier.isStatic(m.getModifiers())) {
                try {
                    m.setAccessible(true);
                    return m.invoke(mc, user);
                } catch (Throwable ignored) {}
            }
        }
        Class<?> inputUserCls = ClassLoad.getClass(ClassNames.TLRPC_INPUT_USER, Utils.classLoader, false);
        if (inputUserCls != null && userCls != null) {
            for (Method m : mc.getClass().getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == inputUserCls) {
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length == 1 && pt[0] == userCls) {
                        try {
                            m.setAccessible(true);
                            return m.invoke(mc, user);
                        } catch (Throwable ignored) {}
                    }
                }
            }
        }
        try {
            return ReflectHelper.callMethod(mc, "getInputUser", user);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ArrayList<Object> cloneAndShiftEntities(ArrayList<Object> entities, int shift, int bodyLimit) {
        if (entities == null || entities.isEmpty() || bodyLimit <= 0) return null;
        ArrayList<Object> out = new ArrayList<>(entities.size());
        for (Object ent : entities) {
            if (ent == null) continue;
            try {
                int origOff = getMappedIntField(ent, "TLRPC$MessageEntity", "offset");
                int origLen = getMappedIntField(ent, "TLRPC$MessageEntity", "length");
                if (origOff < 0 || origOff >= bodyLimit || origLen <= 0) continue;
                int clampedLen = Math.min(origLen, bodyLimit - origOff);
                if (clampedLen <= 0) continue;

                Object copy = ent.getClass().newInstance();
                for (Class<?> c = ent.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field f : c.getDeclaredFields()) {
                        if (Modifier.isStatic(f.getModifiers()) || Modifier.isFinal(f.getModifiers())) continue;
                        f.setAccessible(true);
                        f.set(copy, f.get(ent));
                    }
                }
                setMappedIntField(copy, "TLRPC$MessageEntity", "offset", origOff + shift);
                setMappedIntField(copy, "TLRPC$MessageEntity", "length", clampedLen);
                out.add(copy);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static void showToast(String msg) {
        MainHandlerHolder.INSTANCE.post(() -> {
            Activity act = Utils.getCurrentActivity();
            if (act != null) {
                Toast.makeText(act, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static Object getOwner(Object msgObj) {
        if (msgObj == null) return null;
        String ownerFieldName = Obfuscate.getFieldName("MessageObject", "messageOwner");
        if (ownerFieldName != null) {
            try {
                Object val = ReflectHelper.getObjectField(msgObj, ownerFieldName);
                if (val != null) return val;
            } catch (Throwable ignored) {}
        }
        Field fallback = cachedOwnerField;
        if (fallback == null && !ownerFieldScanned) {
            synchronized (ForwardAsCopyHelper.class) {
                if (!ownerFieldScanned) {
                    Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE, Utils.classLoader, false);
                    if (msgCls != null) {
                        for (Class<?> c = msgObj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                            for (Field f : c.getDeclaredFields()) {
                                if (!Modifier.isStatic(f.getModifiers()) && msgCls.isAssignableFrom(f.getType())) {
                                    f.setAccessible(true);
                                    cachedOwnerField = f;
                                    break;
                                }
                            }
                            if (cachedOwnerField != null) break;
                        }
                    }
                    ownerFieldScanned = true;
                    fallback = cachedOwnerField;
                }
            }
        }
        if (fallback != null) {
            try {
                return fallback.get(msgObj);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static String resolveFieldName(String ownerKey, String rawField) {
        if (ownerKey == null || rawField == null) return rawField;
        String mapped = Obfuscate.getFieldName(ownerKey, rawField);
        return (mapped != null && !mapped.isEmpty()) ? mapped : rawField;
    }

    private static Object getMappedField(Object obj, String ownerKey, String rawField) {
        if (obj == null) return null;
        String mapped = resolveFieldName(ownerKey, rawField);
        Object val = getField(obj, mapped);
        if (val != null || mapped.equals(rawField)) return val;
        return getField(obj, rawField);
    }

    private static String getMappedStringField(Object obj, String ownerKey, String rawField) {
        Object val = getMappedField(obj, ownerKey, rawField);
        return val instanceof String ? (String) val : null;
    }

    private static int getMappedIntField(Object obj, String ownerKey, String rawField) {
        if (obj == null) return 0;
        String mapped = resolveFieldName(ownerKey, rawField);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !mapped.equals(rawField)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), rawField);
        }
        if (f != null) {
            try {
                f.setAccessible(true);
                return f.getInt(obj);
            } catch (Throwable ignored) {}
        }
        return 0;
    }

    private static long getMappedLongField(Object obj, String ownerKey, String rawField) {
        if (obj == null) return 0L;
        String mapped = resolveFieldName(ownerKey, rawField);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !mapped.equals(rawField)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), rawField);
        }
        if (f != null) {
            try {
                f.setAccessible(true);
                return f.getLong(obj);
            } catch (Throwable ignored) {}
        }
        return 0L;
    }

    private static long getMappedLongOrIntField(Object obj, String ownerKey, String rawField) {
        if (obj == null) return 0L;
        String mapped = resolveFieldName(ownerKey, rawField);
        long v = getLongOrIntField(obj, mapped);
        if (v != 0L || mapped.equals(rawField)) return v;
        return getLongOrIntField(obj, rawField);
    }

    private static boolean getMappedBooleanField(Object obj, String ownerKey, String rawField) {
        if (obj == null) return false;
        String mapped = resolveFieldName(ownerKey, rawField);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !mapped.equals(rawField)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), rawField);
        }
        if (f != null) {
            try {
                f.setAccessible(true);
                return f.getBoolean(obj);
            } catch (Throwable ignored) {}
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static ArrayList<Object> getMappedListField(Object obj, String ownerKey, String rawField) {
        Object val = getMappedField(obj, ownerKey, rawField);
        return val instanceof ArrayList ? (ArrayList<Object>) val : null;
    }

    private static void setMappedObjectField(Object obj, String ownerKey, String rawField, Object value) {
        if (obj == null) return;
        String mapped = resolveFieldName(ownerKey, rawField);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !mapped.equals(rawField)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), rawField);
        }
        if (f != null) {
            try {
                f.setAccessible(true);
                f.set(obj, value);
            } catch (Throwable ignored) {}
        }
    }

    private static void setMappedIntField(Object obj, String ownerKey, String rawField, int value) {
        if (obj == null) return;
        String mapped = resolveFieldName(ownerKey, rawField);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !mapped.equals(rawField)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), rawField);
        }
        if (f != null) {
            try {
                f.setAccessible(true);
                f.setInt(obj, value);
            } catch (Throwable ignored) {}
        }
    }

    private static void setMappedLongField(Object obj, String ownerKey, String rawField, long value) {
        if (obj == null) return;
        String mapped = resolveFieldName(ownerKey, rawField);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !mapped.equals(rawField)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), rawField);
        }
        if (f != null) {
            try {
                f.setAccessible(true);
                f.setLong(obj, value);
            } catch (Throwable ignored) {}
        }
    }

    private static Object getField(Object obj, String field) {
        if (obj == null) return null;
        try {
            return ReflectHelper.getObjectField(obj, field);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getStringField(Object obj, String field) {
        Object val = getField(obj, field);
        return val instanceof String ? (String) val : null;
    }

    private static long getLongOrIntField(Object obj, String field) {
        if (obj == null) return 0L;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), field);
            if (f != null) {
                f.setAccessible(true);
                Object v = f.get(obj);
                if (v instanceof Number) return ((Number) v).longValue();
            }
        } catch (Throwable ignored) {}
        return 0L;
    }
}
