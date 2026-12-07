package com.magiii.televipnext.features.translator;

import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.translator.TranslatorConfig.State;
import com.magiii.televipnext.features.translator.TranslatorEngine.TranslationResponse;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.RequestDelegate;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;
import com.magiii.televipnext.xposed.XposedCompat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Intercepts Telegram translation requests ({@code TL_messages_translateText} and
 * {@code TL_messages_translateRichMessage}) at {@code ConnectionsManager#sendRequestInternal},
 * routes them to the configured third-party provider ({@link TranslatorEngine}), and unlocks
 * whole-chat real-time translation in {@code TranslateController} without requiring Telegram Premium.
 */
public final class TranslatorHooks {

    private static final int MAX_MSG_CACHE = 3000;
    private static final int MAX_RICH_CACHE = 500;
    private static volatile boolean initialized = false;

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "tv-translator");
        t.setDaemon(true);
        return t;
    });

    /** Lightweight LRU cache of (dialogId:msgId) -> original message text for peer+id batch requests. */
    private static final Map<String, String> MESSAGE_TEXT_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_MSG_CACHE;
                }
            });

    /** Bounded LRU cache of (dialogId:msgId) -> original TL_iv$RichMessage for peer+id rich translate batches. */
    private static final Map<String, Object> MESSAGE_RICH_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, Object>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
                    return size() > MAX_RICH_CACHE;
                }
            });

    private static volatile Method cachedCellGetMsgObj;
    private static volatile boolean cellAccessorScanned = false;

    private TranslatorHooks() {}

    public static void init() {
        if (initialized) return;
        initialized = true;
        try {
            TranslatorConfig.addListener(TranslatorEngine::clearCache);
            hookConnectionsManager();
            hookTranslateController();
            hookChatMessageCellCache();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isSuppressedByNative() {
        return ConfigManager.translatorProvider != null && ConfigManager.translatorProvider.isNativeBuiltIn();
    }

    private static boolean isFeatureEnabled() {
        return !isSuppressedByNative() && TranslatorConfig.isEnabled();
    }

    // -------------------------------------------------------------------------
    // 1. ConnectionsManager#sendRequestInternal: Intercept all translate calls
    // -------------------------------------------------------------------------

    private static void hookConnectionsManager() {
        Class<?> cmCls = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
        if (cmCls == null) return;

        Class<?>[] expectedTypes = new Class[]{
                ClassLoad.getClass(ClassNames.TL_OBJECT),
                ClassLoad.getClass(ClassNames.REQUEST_DELEGATE),
                ClassLoad.getClass(ClassNames.REQUEST_DELEGATE_TIMESTAMP),
                ClassLoad.getClass(ClassNames.QUICK_ACK_DELEGATE),
                ClassLoad.getClass(ClassNames.WRITE_TO_SOCKET_DELEGATE),
                int.class, int.class, int.class, boolean.class, int.class
        };

        HMethod.hookMethod(
                cmCls,
                Obfuscate.getMethodName("ConnectionsManager", "sendRequestInternal"),
                ArgsResolver.merge("sendRequestInternal", expectedTypes, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            if (!isFeatureEnabled() || param.args == null || param.args.length < 2) return;
                            Object req = param.args[0];
                            Object delegate = param.args[1];
                            if (req == null || delegate == null) return;

                            boolean isPlainTranslate = isTranslateTextRequest(req);
                            boolean isRichTranslate = !isPlainTranslate && isTranslateRichRequest(req);
                            if (!isPlainTranslate && !isRichTranslate) return;

                            if (isRichTranslate) {
                                handleRichTranslateRequest(param, req, delegate);
                                return;
                            }

                            List<String> sourceTexts = extractRequestTexts(req);
                            if (sourceTexts == null || sourceTexts.isEmpty()) {
                                // Some message IDs were not locally cached; let Telegram server handle seamlessly
                                return;
                            }

                            String reqToLang = readStringField(req, "to_lang");
                            State snapshotState = TranslatorConfig.getMutableCopy();

                            // Intercept request completely so Telegram never returns PREMIUM_ACCOUNT_REQUIRED
                            param.setResult(null);

                            EXECUTOR.execute(() -> {
                                try {
                                    TranslationResponse res = TranslatorEngine.translateBatch(
                                            snapshotState, sourceTexts, reqToLang);
                                    Object tlResponse = buildPlainTranslateResponse(res.texts);
                                    if (tlResponse != null) {
                                        new RequestDelegate(delegate).run(tlResponse, null);
                                    } else {
                                        new RequestDelegate(delegate).run(null, buildTlError(500, "TRANSLATE_BUILD_FAILED"));
                                    }
                                } catch (Throwable err) {
                                    Logger.e(err);
                                    String msg = err.getMessage() != null ? err.getMessage() : "TRANSLATE_FAILED";
                                    new RequestDelegate(delegate).run(null, buildTlError(500, msg));
                                }
                            });
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                })
        );
    }

    // -------------------------------------------------------------------------
    // 2. TranslateController: Unlock whole-chat real-time translate & cache msgs
    // -------------------------------------------------------------------------

    private static void hookTranslateController() {
        Class<?> tcCls = ClassLoad.getClass(ClassNames.TRANSLATE_CONTROLLER, Utils.classLoader, false);
        if (tcCls == null) return;

        BaseMethodHook unlockHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!isFeatureEnabled()) return;
                if (TranslatorConfig.getState().unlockChatTranslate) {
                    param.setResult(Boolean.TRUE);
                }
            }
        };

        // isChatTranslateEnabled()Z
        String chatEnabledName = Obfuscate.getMethodName("TranslateController", "isChatTranslateEnabled");
        Method mChatEnabled = ReflectHelper.findMethodExactIfExists(tcCls, chatEnabledName);
        if (mChatEnabled == null && !"isChatTranslateEnabled".equals(chatEnabledName)) {
            mChatEnabled = ReflectHelper.findMethodExactIfExists(tcCls, "isChatTranslateEnabled");
        }
        if (mChatEnabled != null && mChatEnabled.getReturnType() == boolean.class) {
            HMethod.hookMethod(mChatEnabled, unlockHook);
        }

        // isFeatureAvailable()Z
        String feat0Name = Obfuscate.getMethodName("TranslateController", "isFeatureAvailable0");
        Method mFeat0 = ReflectHelper.findMethodExactIfExists(tcCls, feat0Name);
        if (mFeat0 == null) {
            mFeat0 = ReflectHelper.findMethodExactIfExists(tcCls, "isFeatureAvailable");
        }
        if (mFeat0 != null && mFeat0.getReturnType() == boolean.class) {
            HMethod.hookMethod(mFeat0, unlockHook);
        }

        // isFeatureAvailable(long)Z
        String feat1Name = Obfuscate.getMethodName("TranslateController", "isFeatureAvailable1");
        Method mFeat1 = ReflectHelper.findMethodExactIfExists(tcCls, feat1Name, long.class);
        if (mFeat1 == null) {
            mFeat1 = ReflectHelper.findMethodExactIfExists(tcCls, "isFeatureAvailable", long.class);
        }
        if (mFeat1 != null && mFeat1.getReturnType() == boolean.class) {
            HMethod.hookMethod(mFeat1, unlockHook);
        }

        // Cache MessageObject texts as they enter TranslateController#pushToTranslate
        String pushMapped = Obfuscate.getMethodName("TranslateController", "pushToTranslateMethods");
        if (pushMapped != null && !pushMapped.isEmpty() && !"pushToTranslateMethods".equals(pushMapped)) {
            BaseMethodHook cacheMsgHook = new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!isFeatureEnabled() || param.args == null || param.args.length == 0) return;
                    cacheRawMessageObject(param.args[0]);
                }
            };
            for (String part : pushMapped.split(",")) {
                String mn = part.trim();
                if (!mn.isEmpty()) {
                    try {
                        XposedCompat.hookAllMethods(tcCls, mn, cacheMsgHook);
                    } catch (Throwable ignored) {}
                }
            }
        } else {
            try {
                XposedCompat.hookAllMethods(tcCls, "pushToTranslate", new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (!isFeatureEnabled() || param.args == null || param.args.length == 0) return;
                        cacheRawMessageObject(param.args[0]);
                    }
                });
            } catch (Throwable ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // 3. ChatMessageCell: Passive O(1) cache for visible single-message translates
    // -------------------------------------------------------------------------

    private static void hookChatMessageCellCache() {
        Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL, Utils.classLoader, false);
        if (cellCls == null) return;
        resolveCellGetMsgObj(cellCls);
        Method onMeasure = ReflectHelper.findMethodInHierarchy(cellCls, "onMeasure", int.class, int.class);
        if (onMeasure == null) return;

        HMethod.hookMethod(onMeasure, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!isFeatureEnabled()) return;
                try {
                    Method getter = cachedCellGetMsgObj;
                    if (getter == null) return;
                    Object rawMsgObj = getter.invoke((View) param.thisObject);
                    if (rawMsgObj != null) {
                        cacheRawMessageObject(rawMsgObj);
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private static void resolveCellGetMsgObj(Class<?> cellCls) {
        if (cellAccessorScanned) return;
        cellAccessorScanned = true;
        String name = Obfuscate.getMethodName("ChatMessageCell", "getMessageObject");
        Method m = ReflectHelper.findMethodInHierarchy(cellCls, name);
        if (m == null && !"getMessageObject".equals(name)) {
            m = ReflectHelper.findMethodInHierarchy(cellCls, "getMessageObject");
        }
        if (m != null) {
            m.setAccessible(true);
            cachedCellGetMsgObj = m;
        }
    }

    private static void cacheRawMessageObject(Object rawMsgObj) {
        if (rawMsgObj == null) return;
        try {
            MessageObject mo = new MessageObject(rawMsgObj);
            TLRPC.Message msgWrap = mo.getMessageOwner();
            Object tlMsg = msgWrap != null ? msgWrap.get_Message() : null;
            if (tlMsg == null) return;

            long dialogId = mo.getDialogId();
            int msgId = readMappedInt(tlMsg, "TLRPC$Message", "id");
            if (dialogId == 0L || msgId == 0) return;

            String key = msgCacheKey(dialogId, msgId);
            String text = readMappedString(tlMsg, "TLRPC$Message", "message");
            if (text == null) text = readStringField(tlMsg, "message");
            MESSAGE_TEXT_CACHE.put(key, text != null ? text : "");

            Object richMsg = readObjectField(tlMsg, "rich_message");
            if (richMsg != null) {
                MESSAGE_RICH_CACHE.put(key, richMsg);
            } else {
                MESSAGE_RICH_CACHE.remove(key);
            }
        } catch (Throwable ignored) {}
    }

    private static String msgCacheKey(long dialogId, int msgId) {
        return dialogId + ":" + msgId;
    }

    // -------------------------------------------------------------------------
    // Request / Response TLRPC helpers
    // -------------------------------------------------------------------------

    private static boolean isTranslateTextRequest(Object req) {
        return ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_TRANSLATE_TEXT, "TL_messages_translateText");
    }

    private static boolean isTranslateRichRequest(Object req) {
        return ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_TRANSLATE_RICH_MESSAGE, "TL_messages_translateRichMessage");
    }

    private static List<String> extractRequestTexts(Object req) {
        // 1. Direct text array (TranslateAlert2, Polls, Bio, Selected Text)
        Object textFieldVal = readObjectField(req, "text");
        if (textFieldVal instanceof List && !((List<?>) textFieldVal).isEmpty()) {
            List<?> rawList = (List<?>) textFieldVal;
            List<String> out = new ArrayList<>(rawList.size());
            for (Object item : rawList) {
                if (item == null) {
                    out.add("");
                } else if (item instanceof CharSequence) {
                    out.add(item.toString());
                } else {
                    String s = readStringField(item, "text");
                    out.add(s != null ? s : "");
                }
            }
            return out;
        }

        // 2. Peer + Message IDs batch (Whole-chat real-time translate & inline chat translate)
        Object peerObj = readObjectField(req, "peer");
        Object idsObj = readObjectField(req, "id");
        if (peerObj == null || !(idsObj instanceof List) || ((List<?>) idsObj).isEmpty()) {
            return null;
        }
        long dialogId = extractInputPeerDialogId(peerObj);
        if (dialogId == 0L) return null;

        List<?> idList = (List<?>) idsObj;
        List<String> out = new ArrayList<>(idList.size());
        for (Object idEl : idList) {
            if (!(idEl instanceof Number)) return null;
            int msgId = ((Number) idEl).intValue();
            String cached = MESSAGE_TEXT_CACHE.get(msgCacheKey(dialogId, msgId));
            if (cached == null) {
                // Missing from local cache -> fall back to Telegram server for this batch
                return null;
            }
            out.add(cached);
        }
        return out;
    }

    private static long extractInputPeerDialogId(Object inputPeer) {
        if (inputPeer == null) return 0L;
        long cid = readMappedLongField(inputPeer, "TLRPC$InputPeer", "channel_id", 0L);
        if (cid != 0L) return -Math.abs(cid);
        long gid = readMappedLongField(inputPeer, "TLRPC$InputPeer", "chat_id", 0L);
        if (gid != 0L) return -Math.abs(gid);
        long uid = readMappedLongField(inputPeer, "TLRPC$InputPeer", "user_id", 0L);
        if (uid != 0L) return Math.abs(uid);
        // TL_inputPeerSelf has 0 for all ID fields -> resolve active client user ID
        try {
            UserConfig uc = UserConfig.getUserConfig();
            if (uc != null) {
                return uc.getClientUserId();
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static long readMappedLongField(Object obj, String classKey, String fieldKey, long def) {
        String mapped = Obfuscate.getFieldName(classKey, fieldKey);
        if (mapped != null && !mapped.isEmpty()) {
            long val = readLongField(obj, mapped, Long.MIN_VALUE);
            if (val != Long.MIN_VALUE) return val;
        }
        if (!fieldKey.equals(mapped)) {
            return readLongField(obj, fieldKey, def);
        }
        return def;
    }

    private static void handleRichTranslateRequest(
            BaseMethodHook.MethodHookParam param, Object req, Object delegate) {
        Class<?> translatedRichCls = ClassLoad.getClass(
                ClassNames.TL_MESSAGES_TRANSLATED_RICH_MESSAGE, Utils.classLoader, false);
        Class<?> richMessageCls = ClassLoad.getClass(
                ClassNames.TL_IV_RICH_MESSAGE, Utils.classLoader, false);
        if (translatedRichCls == null || richMessageCls == null) {
            return;
        }

        List<Object> sourceRichMessages = extractRequestRichMessages(req);
        if (sourceRichMessages == null || sourceRichMessages.isEmpty()) {
            // Some rich messages were not locally cached; let Telegram server handle seamlessly
            return;
        }

        // Clone on the calling thread before intercepting so Telegram's live objects are never mutated or raced
        RichMessageTranslator.PreparedBatch batch =
                RichMessageTranslator.prepare(sourceRichMessages, richMessageCls);
        if (batch == null) {
            return;
        }

        String reqToLang = readStringField(req, "to_lang");
        State snapshotState = TranslatorConfig.getMutableCopy();

        param.setResult(null);

        EXECUTOR.execute(() -> {
            try {
                if (batch.hasTranslatableTexts()) {
                    TranslationResponse res = TranslatorEngine.translateBatch(
                            snapshotState, batch.coreTexts, reqToLang);
                    batch.applyTranslations(res.texts);
                }
                Object tlResponse = batch.buildResponse(translatedRichCls);
                if (tlResponse != null) {
                    new RequestDelegate(delegate).run(tlResponse, null);
                } else {
                    new RequestDelegate(delegate).run(null, buildTlError(500, "TRANSLATE_BUILD_FAILED"));
                }
            } catch (Throwable err) {
                Logger.e(err);
                String msg = err.getMessage() != null ? err.getMessage() : "TRANSLATE_FAILED";
                new RequestDelegate(delegate).run(null, buildTlError(500, msg));
            }
        });
    }

    private static List<Object> extractRequestRichMessages(Object req) {
        // 1. Direct inputRichMessage array
        Object textFieldVal = readObjectField(req, "text");
        if (textFieldVal instanceof List && !((List<?>) textFieldVal).isEmpty()) {
            List<?> rawList = (List<?>) textFieldVal;
            List<Object> out = new ArrayList<>(rawList.size());
            for (Object item : rawList) {
                if (item == null) return null;
                out.add(item);
            }
            return out;
        }

        // 2. Peer + Message IDs batch (whole-chat real-time translate & inline rich translate)
        Object peerObj = readObjectField(req, "peer");
        Object idsObj = readObjectField(req, "id");
        if (peerObj == null || !(idsObj instanceof List) || ((List<?>) idsObj).isEmpty()) {
            return null;
        }
        long dialogId = extractInputPeerDialogId(peerObj);
        if (dialogId == 0L) return null;

        List<?> idList = (List<?>) idsObj;
        List<Object> out = new ArrayList<>(idList.size());
        for (Object idEl : idList) {
            if (!(idEl instanceof Number)) return null;
            int msgId = ((Number) idEl).intValue();
            Object cachedRich = MESSAGE_RICH_CACHE.get(msgCacheKey(dialogId, msgId));
            if (cachedRich == null) {
                return null;
            }
            out.add(cachedRich);
        }
        return out;
    }

    private static Object buildPlainTranslateResponse(List<String> translatedTexts) {
        try {
            Class<?> respCls = ClassLoad.getClass(
                    ClassNames.TL_MESSAGES_TRANSLATE_RESULT, Utils.classLoader, false);
            Class<?> tweCls = ClassLoad.getClass(ClassNames.TL_TEXT_WITH_ENTITIES, Utils.classLoader, false);
            if (respCls == null || tweCls == null) return null;

            Object respObj = respCls.getDeclaredConstructor().newInstance();
            ArrayList<Object> resultList = new ArrayList<>(translatedTexts.size());
            for (String t : translatedTexts) {
                Object twe = tweCls.getDeclaredConstructor().newInstance();
                setFieldValue(twe, "text", t != null ? t : "");
                Object ents = readObjectField(twe, "entities");
                if (ents == null) {
                    setFieldValue(twe, "entities", new ArrayList<>());
                }
                resultList.add(twe);
            }
            setFieldValue(respObj, "result", resultList);
            return respObj;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static Object buildTlError(int code, String message) {
        try {
            Class<?> errCls = ClassLoad.getClass(ClassNames.TL_ERROR, Utils.classLoader, false);
            if (errCls == null) return null;
            Object err = errCls.getDeclaredConstructor().newInstance();
            setFieldValue(err, "code", code);
            setFieldValue(err, "text", message != null ? message : "TRANSLATE_ERROR");
            return err;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Reflection helpers
    // -------------------------------------------------------------------------

    private static Object readObjectField(Object obj, String fieldName) {
        if (obj == null || fieldName == null) return null;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f == null) return null;
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readStringField(Object obj, String fieldName) {
        Object v = readObjectField(obj, fieldName);
        return v instanceof String ? (String) v : null;
    }

    private static long readLongField(Object obj, String fieldName, long def) {
        if (obj == null || fieldName == null) return def;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f == null) return def;
            f.setAccessible(true);
            if (f.getType() == long.class) return f.getLong(obj);
            if (f.getType() == int.class) return f.getInt(obj);
            Object v = f.get(obj);
            return v instanceof Number ? ((Number) v).longValue() : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static int readMappedInt(Object obj, String owner, String name) {
        String mapped = Obfuscate.getFieldName(owner, name);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !name.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        }
        if (f == null) return 0;
        try {
            f.setAccessible(true);
            return f.getInt(obj);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String readMappedString(Object obj, String owner, String name) {
        String mapped = Obfuscate.getFieldName(owner, name);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !name.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        }
        if (f == null) return null;
        try {
            f.setAccessible(true);
            Object v = f.get(obj);
            return v instanceof String ? (String) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void setFieldValue(Object obj, String fieldName, Object value) {
        if (obj == null || fieldName == null) return;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), fieldName);
            if (f != null) {
                f.setAccessible(true);
                f.set(obj, value);
            }
        } catch (Throwable ignored) {}
    }
}
