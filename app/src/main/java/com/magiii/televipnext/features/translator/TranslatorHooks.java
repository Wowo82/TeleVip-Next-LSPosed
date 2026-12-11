package com.magiii.televipnext.features.translator;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.MessageBubblePipeline;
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

import java.lang.reflect.Constructor;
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

    /**
     * The peer+ids of the {@code translateText} batch we served a moment ago.
     *
     * <p>The client asks for exactly the messages the user tapped, so this is the only link between
     * "translate was pressed" and "which bubble" that never has to be guessed. The sheet that opens
     * right after carries no usable message reference in this build, which is why every earlier
     * attempt painted a neighbouring message instead of the one on screen.
     */
    private static final long PENDING_TTL_MS = 6_000L;
    private static final int PENDING_KEEP = 4;
    private static final Object PENDING_LOCK = new Object();
    private static final List<PendingBatch> PENDING = new ArrayList<>(PENDING_KEEP);

    /** One {@code translateText} batch, kept with the source text it carried. */
    private static final class PendingBatch {
        final long dialogId;
        final int[] ids;
        final String[] texts;
        final String toLang;
        final long at;

        PendingBatch(long dialogId, int[] ids, String[] texts, String toLang, long at) {
            this.dialogId = dialogId;
            this.ids = ids;
            this.texts = texts;
            this.toLang = toLang;
            this.at = at;
        }

        String firstText() {
            for (String t : texts) {
                if (t != null && !t.trim().isEmpty()) return t;
            }
            return null;
        }
    }

    private TranslatorHooks() {}

    public static void init() {
        if (initialized) return;
        initialized = true;
        try {
            TranslatorConfig.addListener(TranslatorEngine::clearCache);
            hookConnectionsManager();
            hookTranslateController();
            hookChatMessageCellCache();
            hookTranslateSheet();
            hookTextSink();
            hookChatClose();
            Logger.w("Translator: output mode = "
                    + (TranslatorConfig.isInlineEnabled()
                        ? "bubble (the sheet is suppressed)"
                        : "panel (the client's own sheet shows the translation)"));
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
                                lastTranslateAt = System.currentTimeMillis();
                                handleRichTranslateRequest(param, req, delegate);
                                return;
                            }

                            List<String> sourceTexts = extractRequestTexts(req);
                            if (sourceTexts == null || sourceTexts.isEmpty()) {
                                // Some message IDs were not locally cached; let Telegram server handle seamlessly
                                Logger.w("Translator: chat-translate batch handed to the server ("
                                        + describeBatch(req) + "); only visible messages are cached");
                                return;
                            }
                            Logger.w("Translator: chat-translate batch served locally ("
                                    + sourceTexts.size() + " msgs, to="
                                    + readStringField(req, "to_lang")
                                    + describeBatchIds(req) + " txt=\""
                                    + preview(sourceTexts.isEmpty() ? null : sourceTexts.get(0)) + "\")");

                            String reqToLang = readStringField(req, "to_lang");
                            final long reqDialogId =
                                    extractInputPeerDialogId(readObjectField(req, "peer"));
                            // The sheet that follows this request carries no message reference in
                            // this client, so keep the one we were just given.
                            lastTranslateAt = System.currentTimeMillis();
                            rememberPendingBatch(reqDialogId, readObjectField(req, "id"),
                                    sourceTexts, reqToLang);
                            State snapshotState = TranslatorConfig.getMutableCopy();

                            // Bilingual output only makes sense for message bubbles. Plain text
                            // requests (compose box, bio, channel description) keep replacing the
                            // original, otherwise the user would get "translation + source" pasted
                            // into an input field.
                            final int displayMode = isMessageScopedRequest(req)
                                    ? snapshotState.displayMode
                                    : TranslatorConfig.DISPLAY_REPLACE;

                            // Intercept request completely so Telegram never returns PREMIUM_ACCOUNT_REQUIRED
                            param.setResult(null);

                            EXECUTOR.execute(() -> {
                                try {
                                    TranslationResponse res = TranslatorEngine.translateBatch(
                                            snapshotState, sourceTexts, reqToLang);
                                    List<String> displayTexts = BilingualFormatter.combineBatch(
                                            displayMode, res.texts, sourceTexts);
                                    Object tlResponse = buildPlainTranslateResponse(displayTexts);
                                    if (tlResponse != null) {
                                        new RequestDelegate(delegate).run(tlResponse, null);
                                    } else {
                                        new RequestDelegate(delegate).run(null, buildTlError(500, "TRANSLATE_BUILD_FAILED"));
                                    }
                                    // Only the bubble mode needs this: in panel mode the client
                                    // applies our response itself, with its own text metrics.
                                    if (InlineTranslation.isEnabled()) {
                                        paintServedBatch(reqDialogId, readObjectField(req, "id"),
                                                sourceTexts, displayTexts, reqToLang);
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

        // isChatTranslateEnabled()Z is the per-chat switch behind the "translate this chat" bar.
        // Faking it made every chat show the bar while no translation pipeline was running, which
        // looks exactly like "the bar is there and nothing gets translated". The Premium gate below
        // is what actually has to be unlocked; the bar itself stays under the user's own toggle.
        Logger.w("Translator: chat-translate bar left to the client's own switch");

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
                    cacheRawMessageObject(param.args[0], null);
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
                        cacheRawMessageObject(param.args[0], null);
                    }
                });
            } catch (Throwable ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // 3. ChatMessageCell: Passive O(1) cache on cell bind via MessageBubblePipeline
    // -------------------------------------------------------------------------

    private static void hookChatMessageCellCache() {
        MessageBubblePipeline.registerCellBindObserver((cell, rawMsgObj) -> {
            if (!isFeatureEnabled() || rawMsgObj == null) return;
            cacheRawMessageObject(rawMsgObj, cell);
        });
    }

    /**
     * Keeps in-bubble translations alive: the client rebuilds a message's text from the database on
     * every update, which silently reverted earlier translations. Every text re-application now goes
     * through our cached translation for that message.
     */
    private static void hookTextSink() {
        java.lang.reflect.Method sink = InlineTranslation.applyTextSink();
        if (sink == null) {
            Logger.w("Translator: no text sink to hook, translations may revert on reload");
            return;
        }
        try {
            XposedCompat.hookMethod(sink, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length != 1) return;
                        String display = InlineTranslation.displayFor(param.thisObject);
                        if (display == null || display.isEmpty()) return;
                        Object arg = param.args[0];
                        if (arg instanceof CharSequence && display.contentEquals((CharSequence) arg)) {
                            return;
                        }
                        param.args[0] = display;
                    } catch (Throwable ignored) {
                    }
                }
            });
            Logger.w("Translator: text sink hooked, translations survive client reloads");
        } catch (Throwable t) {
            Logger.w("Translator: could not hook the text sink: " + t);
        }
    }

    /**
     * Restores the original message text when the chat is closed.
     *
     * <p>A translation is only a rendering of the message; leaving the chat and coming back has to
     * show the source again, otherwise the translated text stays behind in the client's message
     * cache with no way to bring the original back.
     */
    private static void hookChatClose() {
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return;
        String name = Obfuscate.getMethodName("BaseFragment", "onFragmentDestroy");
        if (name == null || name.isEmpty()) name = "onFragmentDestroy";

        BaseMethodHook hook = new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!isFeatureEnabled()) return;
                try {
                    InlineTranslation.revertAll("chat closed");
                } catch (Throwable ignored) {
                }
            }
        };
        int hooked = 0;
        for (Class<?> c = chatCls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getParameterTypes().length != 0) continue;
                if (m.getReturnType() != void.class) continue;
                if (!name.equals(m.getName())) continue;
                try {
                    HMethod.hookMethod(m, hook);
                    hooked++;
                } catch (Throwable ignored) {
                }
            }
            if (hooked > 0) break;
        }
        Logger.w("Translator: chat-close hook " + (hooked > 0 ? "installed (" + name + ")" : "missing"));
    }

    private static void cacheRawMessageObject(Object rawMsgObj, android.view.View cell) {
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

            // Keep a weak handle on the object itself: in-bubble output needs the exact instance the
            // cell renders, not just the text.
            InlineTranslation.onBound(dialogId, msgId, rawMsgObj, cell);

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
    // 4. TranslateAlert2: put the result in the bubble instead of the panel
    // -------------------------------------------------------------------------

    /** Guards a re-shown panel from being intercepted again by the same hook. */
    private static final ThreadLocal<Boolean> SHEET_BYPASS = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    /**
     * Tapping "Translate" on a message makes the client open a {@code TranslateAlert2} bottom sheet
     * and render the result there. When the client can show a local translation in the bubble
     * ({@link InlineTranslation}), the sheet is skipped: the text is translated here and written
     * straight into the message. Free-standing text (compose field, bio, channel description) and
     * anything that cannot be resolved to a live bubble keep the panel untouched.
     */
    private static void hookTranslateSheet() {
        final Class<?> alertCls = ClassLoad.getClass(
                InlineTranslation.CLS_TRANSLATE_ALERT2, Utils.classLoader, false);
        final Class<?> fragmentCls = ClassLoad.getClass(
                InlineTranslation.CLS_BASE_FRAGMENT, Utils.classLoader, false);
        if (fragmentCls == null) {
            Logger.w("Translator: BaseFragment missing (" + fragmentCls
                    + "), keeping the native panel");
            return;
        }

        if (alertCls == null) {
            // Telegram 13.x web builds rename TranslateAlert2 entirely; the panel is then matched
            // by shape (a Dialog holding a Peer plus a message id that we already know).
            Logger.w("Translator: TranslateAlert2 not resolvable in this client,"
                    + " falling back to structural panel detection");
        } else {
            // Obfuscated clients rename the panel's fields but not its constructor signature, so
            // the request is captured as (Peer, int messageId, String text) before it opens.
            for (Constructor<?> ctor : alertCls.getDeclaredConstructors()) {
                try {
                    XposedCompat.hookConstructor(ctor, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            try {
                                PanelArgs captured = scanPanelArgs(param.args, fragmentCls);
                                if (captured != null) PANEL_ARGS.set(captured);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        }

        BaseMethodHook dialogHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0) return;
                    Object dialog = param.args[0];
                    if (dialog == null) return;
                    if (dialog instanceof android.app.Dialog
                            && ((android.app.Dialog) dialog).isShowing()) {
                        // Already on screen: cancelling a second show() leaves the dialog marked as
                        // shown while its window is live, and the chat then stops responding.
                        return;
                    }
                    if (isFeatureEnabled() && InlineTranslation.isEnabled()
                            && isTranslateSheet(dialog)) {
                        suppressSheet(dialog);
                        Logger.w("Translator: sheet suppressed (cls="
                                + dialog.getClass().getName() + ", via showDialog)");
                        return;
                    }
                    boolean known = alertCls != null && alertCls.isInstance(dialog);
                    if (!known) {
                        if (!looksLikeTranslatePanel(dialog)) {
                            logSeenDialog(dialog);
                            return;
                        }
                    }
                    interceptTranslatePanel(dialog, param.thisObject,
                            known ? "showDialog" : "showDialog/struct", param);
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        };

        try {
            // showDialog itself is renamed by R8, so match it by signature: void (Dialog[, int]).
            int hooked = 0;
            for (Method m : fragmentCls.getDeclaredMethods()) {
                if (m.getReturnType() != void.class) continue;
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length < 1 || ps.length > 2) continue;
                if (ps[0] != android.app.Dialog.class) continue;
                try {
                    XposedCompat.hookMethod(m, dialogHook);
                    hooked++;
                } catch (Throwable ignored) {
                }
            }
            if (hooked == 0) {
                XposedCompat.hookAllMethods(fragmentCls, "showDialog", dialogHook);
            }
            Logger.w("Translator: showDialog hooks installed: " + hooked);

            // Some client builds push the sheet without BaseFragment.showDialog.
            Method show = alertCls != null
                    ? ReflectHelper.findMethodInHierarchy(alertCls, "show")
                    : null;
            if (show != null) {
                XposedCompat.hookMethod(show, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        try {
                            Object dialog = param.thisObject;
                            if (dialog == null) return;
                            interceptTranslatePanel(
                                    dialog, findFragmentOn(dialog, fragmentCls), "show", param);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
            Logger.w("Translator: translate panel hook armed (alert="
                    + (alertCls != null ? alertCls.getName() : "structural") + ", show=" + (show != null) + ")");
        } catch (Throwable t) {
            Logger.w("Translator: could not hook the translate panel: " + t);
        }

        // Last resort: every Dialog (Telegram's BottomSheet included) passes through Dialog.show(),
        // which also catches sheets pushed without BaseFragment.showDialog.
        try {
            Method dialogShow = android.app.Dialog.class.getDeclaredMethod("show");
            XposedCompat.hookMethod(dialogShow, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    try {
                        Object dialog = param.thisObject;
                        if (dialog == null) return;
                        if (dialog instanceof android.app.Dialog
                                && ((android.app.Dialog) dialog).isShowing()) return;
                        if (isFeatureEnabled() && InlineTranslation.isEnabled()
                                && isTranslateSheet(dialog)) {
                            suppressSheet(dialog);
                            Logger.w("Translator: sheet suppressed (cls="
                                    + dialog.getClass().getName() + ")");
                            return;
                        }
                        if (!looksLikeTranslatePanel(dialog)) return;
                        interceptTranslatePanel(dialog,
                                findFragmentOn(dialog, fragmentCls), "dialog.show", param);
                    } catch (Throwable ignored) {
                    }
                }
            });
            Logger.w("Translator: Dialog.show hook installed");
        } catch (Throwable t) {
            Logger.w("Translator: could not hook Dialog.show: " + t);
        }
    }

    private static final java.util.Set<String> PEER_DIALOGS = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    private static final java.util.Set<String> SEEN_DIALOGS = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /**
     * Class names known to be the translate sheet.
     *
     * <p>The sheet is opened <em>before</em> the client sends {@code translateText} (the log shows
     * the dialog first, the request a moment later), so a link built from "the request we just
     * served" can never cancel the first sheet of a tap. The class name is the only fact available
     * at that moment, which is why it is learned on every successful interception and seeded with
     * the name this client actually uses.
     */
    private static final java.util.Set<String> SHEET_CLASSES = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    private static volatile long lastTranslateAt = 0L;

    static {
        // Measured on Telegram 13.4.6 (web) by intercepting the sheet repeatedly.
        SHEET_CLASSES.add("kzb");
    }

    /**
     * True when a dialog is the translate sheet: either a class we have already intercepted, or a
     * dialog carrying a language pair (its "english -> chinese" header), which no other sheet has.
     */
    private static boolean isTranslateSheet(Object dialog) {
        if (!(dialog instanceof android.app.Dialog)) return false;
        if (SHEET_CLASSES.contains(dialog.getClass().getName())) return true;
        if (System.currentTimeMillis() - lastTranslateAt > 30_000L) return false;
        int langs = 0;
        for (Class<?> c = dialog.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(dialog);
                    if (v instanceof String && looksLikeLangCode((String) v)) langs++;
                } catch (Throwable ignored) {
                }
            }
        }
        return langs >= 2;
    }

    /** Records a class name as a translate sheet, so the next tap is cancelled up front. */
    private static void learnSheetClass(Object dialog) {
        if (!(dialog instanceof android.app.Dialog)) return;
        String name = dialog.getClass().getName();
        if (SHEET_CLASSES.add(name)) {
            Logger.w("Translator: learned the translate sheet class " + name);
        }
    }

    /** Records dialog class names (max 8) so a future report shows what the translate sheet is called. */
    private static void logSeenDialog(Object dialog) {
        String name = dialog.getClass().getName();
        if (SEEN_DIALOGS.size() >= 8 || !SEEN_DIALOGS.add(name)) return;
        Logger.w("Translator: dialog seen " + name);
    }

    /**
     * Structural match for clients that renamed {@code TranslateAlert2}: any {@link Dialog} that
     * carries a Telegram peer and an int field equal to a message we have cached on screen.
     */
    private static boolean looksLikeTranslatePanel(Object dialog) {
        if (!(dialog instanceof android.app.Dialog)) return false;

        // Best link: the sheet carries the message itself. No guessing, no text comparison.
        PanelRequest linked = requestFromMessageField(dialog);
        if (linked != null && InlineTranslation.lookup(linked.dialogId, linked.msgId) != null) {
            return true;
        }

        long dialogId = resolvePeerDialogId(dialog);
        if (dialogId != 0L && findCachedMessageId(dialog, dialogId) > 0) return true;

        // Some builds open the sheet with a bare message id, so the body text is the only link
        // left. A translate sheet always carries the full message body, and no other dialog in
        // this client repeats a chat message verbatim.
        String body = findBodyText(dialog);
        if (body != null && body.trim().length() >= 8 && findCachedByText(body) != null) {
            return true;
        }
        if (dialogId != 0L) {
            String name = dialog.getClass().getName();
            if (PEER_DIALOGS.size() < 8 && PEER_DIALOGS.add(name)) {
                Logger.w("Translator: dialog " + name + " holds peer " + dialogId
                        + " but no cached message; leaving it alone");
            }
        }
        return false;
    }

    /** The message a dialog is about, when it holds a {@code TLRPC.Message}/{@code MessageObject}. */
    private static PanelRequest requestFromMessageField(Object dialog) {
        Object link = null;
        for (Class<?> c = dialog.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                String type = f.getType().getName();
                if (!"org.telegram.tgnet.TLRPC$Message".equals(type)
                        && !"org.telegram.messenger.MessageObject".equals(type)) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object v = f.get(dialog);
                    if (v != null) {
                        link = v;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (link != null) break;
        }
        if (link == null) return null;

        Object tlMessage = link;
        if ("org.telegram.messenger.MessageObject".equals(link.getClass().getName())) {
            tlMessage = InlineTranslation.messageOf(link);
        }
        if (tlMessage == null) return null;

        int msgId = readMappedInt(tlMessage, "TLRPC$Message", "id");
        if (msgId <= 0) return null;
        long dialogId = extractInputPeerDialogId(readObjectField(tlMessage, "peer_id"));
        String text = readStringField(tlMessage, "message");
        if (text == null || text.trim().isEmpty()) return null;
        return new PanelRequest(null, dialogId, msgId, text, null, "message-field");
    }

    private static volatile boolean peerClassLogged;

    /** First field on the dialog that holds a TLRPC peer, resolved to a dialog id. */
    private static long resolvePeerDialogId(Object dialog) {
        Class<?> peerCls = ClassLoad.getClass(
                "org.telegram.tgnet.TLRPC$Peer", Utils.classLoader, false);
        Class<?> inputPeerCls = ClassLoad.getClass(
                "org.telegram.tgnet.TLRPC$InputPeer", Utils.classLoader, false);
        if (peerCls == null && inputPeerCls == null) {
            if (!peerClassLogged) {
                peerClassLogged = true;
                Logger.w("Translator: TLRPC$Peer not resolvable, structural detection is off");
            }
            return 0L;
        }
        for (Class<?> c = dialog.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] fields = c.getDeclaredFields();
            for (Field f : fields) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                boolean isPeer = (peerCls != null && peerCls.isAssignableFrom(ft))
                        || (inputPeerCls != null && inputPeerCls.isAssignableFrom(ft));
                if (!isPeer) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(dialog);
                    if (v == null) continue;
                    long id = extractInputPeerDialogId(v);
                    if (id != 0L) return id;
                } catch (Throwable ignored) {
                }
            }
        }
        return 0L;
    }

    /** Longest string field on the dialog: for the translate sheet that is the source text. */
    private static String findBodyText(Object dialog) {
        String best = null;
        for (Class<?> c = dialog.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] fields = c.getDeclaredFields();
            for (Field f : fields) {
                if (f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(dialog);
                    if (!(v instanceof String)) continue;
                    String s = (String) v;
                    if (s.trim().isEmpty() || looksLikeLangCode(s)) continue;
                    if (looksLikeTechnicalString(s)) continue;
                    if (best == null || s.length() > best.length()) best = s;
                } catch (Throwable ignored) {
                }
            }
        }
        return best;
    }

    /**
     * Rejects strings that cannot be a message body: resource keys ({@code android:dialogHierarchy}),
     * fully-qualified names, and anything built out of identifiers instead of words.
     *
     * <p>These are the strings the sheet keeps for its own bookkeeping, and they are longer than a
     * short message, so a plain "longest String" rule selected them and every later comparison was
     * made against the wrong text.
     */
    private static boolean looksLikeTechnicalString(String s) {
        String t = s.trim();
        if (t.startsWith("android:") || t.startsWith("android.")) return true;
        if (t.startsWith("org.telegram") || t.startsWith("java.")) return true;
        if (t.indexOf(':') >= 0 && t.indexOf(' ') < 0) return true;
        if (t.indexOf('.') >= 0 && t.indexOf(' ') < 0) return true;
        if (t.indexOf('/') >= 0 && t.indexOf(' ') < 0) return true;
        int letters = 0;
        for (int i = 0; i < t.length(); i++) {
            if (Character.isLetter(t.charAt(i))) letters++;
        }
        return letters * 2 < t.length();
    }

    /** Constructor arguments captured before the panel is built; survives field renaming. */
    private static final ThreadLocal<PanelArgs> PANEL_ARGS = new ThreadLocal<>();

    private static final class PanelArgs {
        final Object peer;
        final Object fragment;
        final int msgId;
        final String text;
        final String toLang;
        final String origin;

        PanelArgs(Object peer, Object fragment, int msgId, String text, String toLang, String origin) {
            this.peer = peer;
            this.fragment = fragment;
            this.msgId = msgId;
            this.text = text;
            this.toLang = toLang;
            this.origin = origin;
        }
    }

    /** A translate panel resolved back to the message it was opened for. */
    private static final class PanelRequest {
        final Object fragment;
        final long dialogId;
        final int msgId;
        final String text;
        final String toLang;
        final String origin;

        PanelRequest(Object fragment, long dialogId, int msgId,
                     String text, String toLang, String origin) {
            this.fragment = fragment;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.text = text;
            this.toLang = toLang;
            this.origin = origin;
        }
    }

    /**
     * Cancels a dialog that showed up right after a translate request we served, when the sheet
     * itself could not be resolved to a message. Only single-message requests qualify (a tap, not
     * a whole-chat batch), and only within the short window after the request, so unrelated
     * dialogs are left alone.
     */
    private static boolean cancelSheetOnFreshRequest(Object dialog,
                                                     BaseMethodHook.MethodHookParam param,
                                                     String entry) {
        if (!(dialog instanceof android.app.Dialog)) return false;
        List<PendingBatch> live = livePending();
        if (live.isEmpty()) return false;
        long peer = resolvePeerDialogId(dialog);
        String body = findBodyText(dialog);
        // The body is only a hint: the sheet also keeps resource keys as strings, and one of those
        // is what the old code compared against ("android:dialogHierarchy"). A hint we cannot
        // trust must not veto a request that was served a second ago.
        boolean bodyTrusted = body != null && !looksLikeTechnicalString(body);
        PendingBatch byBody = null;
        PendingBatch byPeer = null;
        PendingBatch newest = null;
        for (int i = live.size() - 1; i >= 0; i--) {
            PendingBatch b = live.get(i);
            if (b.ids.length != 1) continue;
            if (newest == null) newest = b;
            String src = b.firstText();
            boolean peerOk = peer == 0L || b.dialogId == 0L || peer == b.dialogId;
            if (peerOk && byPeer == null) byPeer = b;
            if (byBody == null && bodyTrusted && src != null && textOverlaps(body, src)) byBody = b;
        }
        PendingBatch hit = byBody != null ? byBody : (byPeer != null ? byPeer : newest);
        if (hit == null) return false;
        suppressSheet(dialog);
        Logger.w("Translator: panel " + entry + " cancelled on a fresh request (pid="
                + hit.dialogId + " mid=" + hit.ids[0] + "), bubble mode shows no sheet");
        return true;
    }

    private static void interceptTranslatePanel(Object dialog, Object fragment, String entry,
                                                BaseMethodHook.MethodHookParam param) {
        if (Boolean.TRUE.equals(SHEET_BYPASS.get())) return;
        if (!isFeatureEnabled() || !InlineTranslation.isEnabled()) return;
        if (dialog instanceof android.app.Dialog && ((android.app.Dialog) dialog).isShowing()) {
            // Never touch a sheet that is already visible: skipping show() on it desynchronises
            // the dialog (mShowing stays true with no window callback) and the chat stops
            // accepting input until the app is restarted.
            return;
        }

        final PanelRequest request = resolvePanelRequest(dialog, fragment, entry);
        if (request == null) {
            // Bubble mode promises no sheet at all. When the link cannot be pinned down but a
            // translate request was served a second ago, this dialog can only be its sheet, and
            // leaving it on screen is exactly the behaviour the mode is meant to remove.
            if (cancelSheetOnFreshRequest(dialog, param, entry)) return;
            return;
        }

        final Object messageObject = InlineTranslation.lookup(request.dialogId, request.msgId);
        if (messageObject == null) {
            if ("pending".equals(request.origin)) {
                // The user just asked for this exact message: never let the sheet appear, even when
                // the bubble itself is not cached yet (the batch paint repainted it already).
                suppressSheet(dialog);
                Logger.w("Translator: panel " + entry + " cancelled (pid=" + request.dialogId
                        + " mid=" + request.msgId + "), the bubble paints on its next bind");
                return;
            }
            Logger.w("Translator: panel " + entry + " pid=" + request.dialogId
                    + " mid=" + request.msgId + " src=" + request.origin
                    + " but the bubble is not cached; keeping the panel");
            return;
        }

        learnSheetClass(dialog);
        Logger.w("Translator: intercepting panel " + entry + " pid=" + request.dialogId
                + " mid=" + request.msgId + " len=" + request.text.length()
                + " cls=" + dialog.getClass().getName()
                + " src=" + request.origin + " txt=\"" + preview(request.text) + "\"");

        final State st = TranslatorConfig.getMutableCopy();
        final String targetLang = request.toLang != null && !request.toLang.isEmpty()
                ? request.toLang : st.targetLangOverride;
        final String source = request.text;
        final Object panel = dialog;
        final Object owner = fragment != null ? fragment : request.fragment;

        suppressSheet(dialog);
        EXECUTOR.execute(() -> {
            try {
                TranslationResponse res = TranslatorEngine.translateBatch(
                        st, Collections.singletonList(source), targetLang);
                String translated = res.texts.isEmpty() ? null : res.texts.get(0);
                if (translated == null || translated.trim().isEmpty()) {
                    throw new IllegalStateException("empty translation");
                }
                if (translated.trim().equals(source.trim())) {
                    // Nothing to paint: the provider handed the source back (identifiers, proper
                    // nouns, or a target language the text already is in). Silently swallowing the
                    // tap is what makes this look like a broken module, so say it out loud.
                    Logger.w("Translator: provider echoed the source for mid=" + request.msgId
                            + " (" + source.length() + " chars), nothing to show");
                    notifyNothingToTranslate(panel);
                    return;
                }
                String display = BilingualFormatter.combine(st.displayMode, translated, source);
                // apply() also re-measures the bubble: the geometry of the source string is what
                // clipped long translations at the bubble edge.
                if (!InlineTranslation.apply(messageObject, display, targetLang)) {
                    throw new IllegalStateException("bubble refused the text");
                }
                InlineTranslation.remember(request.dialogId, request.msgId, display, source);
                Logger.w("Translator: in-bubble output ok (pid=" + request.dialogId
                        + " mid=" + request.msgId + " mode=" + st.displayMode
                        + " src=" + source.length() + " out=" + display.length() + ")");
            } catch (Throwable err) {
                Logger.w("Translator: in-bubble output failed (" + err + ")");
                // Bubble mode never falls back to the sheet: the client would then show the very
                // panel the user switched off, and its fragment state would stay half-open.
                notifyTranslateFailed(panel);
            }
        });
    }

    /** First characters of a message body, single line, for the diagnostic log only. */
    private static String preview(String text) {
        if (text == null) return "";
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= 24 ? flat : flat.substring(0, 24) + "…";
    }

    private static void notifyNothingToTranslate(Object dialog) {
        try {
            android.content.Context ctx = appContext(dialog);
            if (ctx == null) {
                Logger.w("Translator: no context for the 'nothing to translate' hint");
                return;
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    android.widget.Toast.makeText(ctx,
                            "这段内容翻译后与原样相同（代码、链接或专有名词）",
                            android.widget.Toast.LENGTH_SHORT).show());
        } catch (Throwable t) {
            Logger.w("Translator: could not show the 'nothing to translate' hint: " + t);
        }
    }

    private static void notifyTranslateFailed(Object dialog) {
        try {
            android.content.Context ctx = appContext(dialog);
            if (ctx == null) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    android.widget.Toast.makeText(ctx,
                            "这条消息没能翻译成功，换个翻译服务再试",
                            android.widget.Toast.LENGTH_SHORT).show());
        } catch (Throwable ignored) {
        }
    }

    /**
     * Makes a sheet that is about to open invisible, untouchable and closed, without interrupting
     * the call that opened it.
     *
     * <p>Skipping {@code show()} looks like the obvious fix and is a trap: the client starts its
     * open animation against the sheet's container view, and cancelling the call leaves that
     * animation with a null target - the UI thread dies with an NPE inside
     * {@code setTranslationY}, and everything after the tap stops working. So the call runs, and
     * the very next message on the main looper hides the window, blocks touches and dismisses it,
     * which lets the client run its own teardown.
     */
    /** Callbacks already run for a sheet, so re-posted passes never fire one twice. */
    private static final java.util.Set<Object> RAN_CALLBACKS = java.util.Collections.newSetFromMap(
            new java.util.WeakHashMap<Object, Boolean>());

    private static void suppressSheet(Object dialog) {
        if (!(dialog instanceof android.app.Dialog)) return;
        final android.app.Dialog d = (android.app.Dialog) dialog;
        // Neutralise the window BEFORE it is attached. Hiding the decor one message-loop later
        // (the previous approach) still let the sheet take focus for a frame: the chat dimmed,
        // the keyboard lost focus and taps near the bottom did nothing until the sheet was gone.
        // A zero-size, fully transparent, non-focusable window never draws and never steals input.
        neutraliseWindow(d);
        // Dismissing is not enough on its own, and not dismissing is what broke the chat: the
        // message menu dims the whole fragment (black at 0.2) and only the sheet's own dismiss()
        // lifts it again - ChatActivity hands TranslateAlert2.showAlert() the callback
        // `() -> dimBehindView(false)` and the sheet runs it from an anonymous dismiss() override.
        // A suppressed sheet that never reaches that override leaves the chat permanently dark,
        // cursorless and scroll-locked, which is exactly the "chat is dead" screen being reported.
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        // The last two passes also undo the menu's dim: by then the sheet and the menu that opened
        // it are gone, so a scrim that is still at 0.2 belongs to nobody.
        h.postDelayed(() -> retireSheet(d, false), 0L);
        h.postDelayed(() -> retireSheet(d, false), 120L);
        h.postDelayed(() -> retireSheet(d, false), 350L);
        h.postDelayed(() -> retireSheet(d, true), 800L);
        h.postDelayed(() -> retireSheet(d, true), 1500L);
    }

    /** Makes the window invisible, unfocusable and untouchable - before and after it is attached. */
    private static void neutraliseWindow(android.app.Dialog d) {
        try {
            android.view.Window w = d.getWindow();
            if (w == null) return;
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            w.setWindowAnimations(0);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.alpha = 0f;
            lp.dimAmount = 0f;
            lp.width = 1;
            lp.height = 1;
            lp.flags |= android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            lp.flags &= ~android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            w.setAttributes(lp);
            w.setDimAmount(0f);
            w.setLayout(1, 1);
            android.view.View decor = w.getDecorView();
            if (decor != null) {
                decor.setAlpha(0f);
                decor.setVisibility(android.view.View.INVISIBLE);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Dismisses the sheet and runs the callbacks the client attached to it.
     *
     * <p>Running them matters more than the dismissal: the sheet's {@code onDismiss} is what
     * restores the chat after the message menu dimmed it. The client's own {@code dismiss()} can
     * return early (delegate refused, already marked dismissed, window not attached), so the
     * callback is run directly when it is still there.
     */
    private static void retireSheet(android.app.Dialog d, boolean late) {
        neutraliseWindow(d);
        try {
            if (d.isShowing()) d.dismiss();
        } catch (Throwable t) {
            Logger.w("Translator: could not dismiss the sheet: " + t);
        }
        boolean callback = runDismissCallbacks(d);
        boolean showing;
        try {
            showing = d.isShowing();
        } catch (Throwable t) {
            showing = false;
        }
        if (showing) {
            // The client refuses to remove the window (its dismiss() bails out when the delegate
            // or the attached fragment has already gone). It is already zero-size, transparent and
            // untouchable, so hiding the decor is enough: nothing of it can be seen or pressed.
            try {
                android.view.Window w = d.getWindow();
                android.view.View decor = w != null ? w.getDecorView() : null;
                if (decor != null) {
                    decor.setAlpha(0f);
                    decor.setVisibility(android.view.View.GONE);
                }
            } catch (Throwable ignored) {
            }
        }
        boolean lifted = late && clearMenuScrim(d);
        if (lifted) dismissStalePopup(d);
        Logger.w("Translator: sheet retired (showing=" + showing + ", callback=" + callback
                + ", dimLifted=" + lifted + ")");
    }

    /**
     * Runs the Runnables captured by the sheet's anonymous subclass - the one the client uses to
     * report "the sheet is gone" back to the chat. Only anonymous classes are looked at, because a
     * captured callback always lives there while the sheet's own animation runnables do not.
     */
    private static boolean runDismissCallbacks(android.app.Dialog d) {
        boolean ran = false;
        for (Class<?> c = d.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if (!c.getName().contains("$")) continue;
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (!Runnable.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(d);
                    if (!(value instanceof Runnable)) continue;
                    if (!RAN_CALLBACKS.add(value)) continue;
                    ((Runnable) value).run();
                    ran = true;
                } catch (Throwable ignored) {
                }
            }
        }
        return ran;
    }

    /**
     * Lifts the dim the message menu leaves over the chat.
     *
     * <p>Opening the menu calls {@code dimBehindView(view, true)}, which paints black at 0.2 over
     * the whole fragment - action bar included - and keeps it there until the sheet that replaced
     * the menu reports its dismissal. When that report is lost, the chat stays 20% black after the
     * translation: it looks disabled even though it is not. The alpha is a plain float on the
     * activity and its settled value is exactly the 0.2 the client passes in, so it can be found
     * without knowing the field's name.
     *
     * @return true when a leftover dim was found (which also means the menu never cleaned up)
     */
    private static boolean clearMenuScrim(android.app.Dialog d) {
        Object act = activityOf(d);
        if (act == null) return false;
        Class<?> owner = null;
        String name = null;
        int depth = 0;
        for (Class<?> c = act.getClass(); c != null && c != Object.class && depth < 2; c = c.getSuperclass(), depth++) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType() != float.class) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    float v = f.getFloat(act);
                    if (v < 0.195f || v > 0.205f) continue;
                    f.setFloat(act, 0f);
                    owner = c;
                    name = f.getName();
                } catch (Throwable ignored) {
                }
            }
        }
        if (owner == null) return false;
        try {
            ((android.app.Activity) act).getWindow().getDecorView().invalidate();
        } catch (Throwable ignored) {
        }
        Logger.w("Translator: lifted the menu scrim (" + owner.getSimpleName() + "." + name + ")");
        return true;
    }

    /**
     * The menu is a popup window and its own dismiss() is what re-enables the input cursor and
     * unlocks the chat list. A leftover popup means that never ran, so it is asked to dismiss now.
     */
    private static void dismissStalePopup(android.app.Dialog d) {
        Object act = activityOf(d);
        if (act == null) return;
        for (Class<?> c = act.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (!android.widget.PopupWindow.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object popup = f.get(act);
                    if (!(popup instanceof android.widget.PopupWindow)) continue;
                    ((android.widget.PopupWindow) popup).dismiss();
                    Logger.w("Translator: dismissed the menu window the sheet left behind");
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** The activity behind the dialog's context. */
    private static Object activityOf(android.app.Dialog d) {
        android.content.Context ctx;
        try {
            ctx = d.getContext();
        } catch (Throwable t) {
            return null;
        }
        for (int i = 0; i < 8 && ctx instanceof android.content.ContextWrapper; i++) {
            if (ctx instanceof android.app.Activity) return ctx;
            try {
                ctx = ((android.content.ContextWrapper) ctx).getBaseContext();
            } catch (Throwable t) {
                return null;
            }
        }
        return ctx instanceof android.app.Activity ? ctx : null;
    }

    /** The dialog's own context, falling back to the process-wide application context. */
    private static android.content.Context appContext(Object dialog) {
        if (dialog instanceof android.app.Dialog) {
            android.content.Context own = ((android.app.Dialog) dialog).getContext();
            if (own != null) return own;
        }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof android.content.Context) return (android.content.Context) app;
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Remembers the batch we just served, so the sheet it provokes can name its own message. */
    private static void rememberPendingBatch(long dialogId, Object idsRaw,
                                             List<String> texts, String toLang) {
        if (dialogId == 0L || !(idsRaw instanceof List)) return;
        List<?> ids = (List<?>) idsRaw;
        if (ids.isEmpty() || ids.size() > 4) return;
        int[] arr = new int[ids.size()];
        for (int i = 0; i < arr.length; i++) {
            Object el = ids.get(i);
            if (!(el instanceof Number)) return;
            arr[i] = ((Number) el).intValue();
        }
        String[] src = new String[arr.length];
        if (texts != null) {
            for (int i = 0; i < arr.length && i < texts.size(); i++) src[i] = texts.get(i);
        }
        synchronized (PENDING_LOCK) {
            PENDING.add(new PendingBatch(dialogId, arr, src, toLang,
                    System.currentTimeMillis()));
            while (PENDING.size() > PENDING_KEEP) PENDING.remove(0);
        }
    }

    /** Drops expired batches and returns the live ones, oldest first. */
    private static List<PendingBatch> livePending() {
        synchronized (PENDING_LOCK) {
            long now = System.currentTimeMillis();
            PENDING.removeIf(b -> now - b.at > PENDING_TTL_MS);
            return new ArrayList<>(PENDING);
        }
    }

    private static void clearPendingBatch() {
        synchronized (PENDING_LOCK) {
            PENDING.clear();
        }
    }

    /**
     * Builds the request from the batch served moments ago, which is the only exact link available
     * in this client: {@code TranslateAlert2} is renamed, its {@code MessageObject} field is gone,
     * and its int fields no longer carry the message id we need.
     *
     * <p>The source text now travels with the batch, so this no longer depends on the message
     * having been visible long enough to reach the text cache — that dependency is what used to
     * make the link fail silently and the sheet reappear.
     */
    private static PanelRequest requestFromPendingBatch(Object dialog, Object fragment,
                                                        String entry) {
        List<PendingBatch> live = livePending();
        if (live.isEmpty()) return null;
        String body = findBodyText(dialog);
        PendingBatch picked = null;
        PendingBatch newest = null;
        for (int i = live.size() - 1; i >= 0; i--) {
            PendingBatch b = live.get(i);
            if (b.ids.length != 1) continue;
            if (newest == null) newest = b;
            String src = b.firstText();
            if (src != null && body != null && textOverlaps(body, src)) {
                picked = b;
                break;
            }
        }
        if (picked == null) picked = newest;
        if (picked == null) return null;
        int mid = picked.ids[0];
        String text = picked.firstText();
        if (text == null || text.trim().isEmpty()) {
            text = MESSAGE_TEXT_CACHE.get(msgCacheKey(picked.dialogId, mid));
        }
        if (text == null || text.trim().isEmpty()) return null;
        synchronized (PENDING_LOCK) {
            PENDING.remove(picked);
        }
        Logger.w("Translator: panel " + entry + " resolved from the translate request (mid=" + mid
                + " pid=" + picked.dialogId + " len=" + text.length()
                + " txt=\"" + preview(text) + "\")");
        return new PanelRequest(fragment, picked.dialogId, mid, text, picked.toLang, "pending");
    }

    /** Loose match between a sheet's body and a batch source: long enough prefix or containment. */
    private static boolean textOverlaps(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.replaceAll("\\s+", " ").trim();
        String y = b.replaceAll("\\s+", " ").trim();
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        int n = Math.min(40, Math.min(x.length(), y.length()));
        if (n < 8) return false;
        return x.startsWith(y.substring(0, n)) || y.startsWith(x.substring(0, n));
    }

    private static PanelRequest resolvePanelRequest(Object dialog, Object fragment, String entry) {
        PanelRequest linked = requestFromMessageField(dialog);
        if (linked != null) {
            Logger.w("Translator: panel " + entry + " resolved from the message field (mid="
                    + linked.msgId + " pid=" + linked.dialogId + " len=" + linked.text.length()
                    + ")");
            return new PanelRequest(fragment != null ? fragment : linked.fragment,
                    linked.dialogId, linked.msgId, linked.text, linked.toLang, linked.origin);
        }
        // Second best: the batch we served seconds ago names the message the user actually pressed.
        PanelRequest pending = requestFromPendingBatch(dialog, fragment, entry);
        if (pending != null) return pending;

        int msgId = (int) readLongField(dialog, "reqMessageId", 0L);
        String text = readStringField(dialog, "reqText");
        String toLang = readStringField(dialog, "toLanguage");
        long dialogId = extractInputPeerDialogId(readObjectField(dialog, "reqPeer"));
        String origin = "fields";

        PanelArgs args = PANEL_ARGS.get();
        if (args != null) {
            if (dialogId == 0L) dialogId = extractInputPeerDialogId(args.peer);
            if (msgId <= 0) msgId = args.msgId;
            if (text == null) text = args.text;
            if (toLang == null) toLang = args.toLang;
            if (fragment == null) fragment = args.fragment;
            origin = origin + "+ctor(" + args.origin + ")";
        }

        // The sheet keeps its peer in an InputPeer-typed field, so resolve it by role, not by name.
        if (dialogId == 0L) {
            long shaped = resolvePeerDialogId(dialog);
            if (shaped != 0L) {
                dialogId = shaped;
                origin = origin + "+shape";
            }
        }
        if (text == null) {
            text = findBodyText(dialog);
            if (text != null) origin = origin + "+text";
        }

        if (text == null || text.trim().isEmpty()) {
            Logger.w("Translator: panel " + entry + " carries no source text; keeping it");
            return null;
        }

        if (dialogId == 0L && msgId > 0) {
            String hit = keyForMessageId(msgId);
            if (hit != null) {
                dialogId = dialogIdOf(hit);
                origin = origin + "+mid";
            }
        }
        if (dialogId == 0L) {
            String hit = findCachedByText(text);
            if (hit != null) {
                dialogId = dialogIdOf(hit);
                msgId = msgIdOf(hit);
                origin = origin + "+textcache";
            }
        }
        if (dialogId == 0L) {
            Logger.w("Translator: panel " + entry + " has no peer or message link (mid=" + msgId
                    + ", len=" + text.length() + "); keeping it");
            return null;
        }

        if (msgId <= 0 || InlineTranslation.lookup(dialogId, msgId) == null) {
            int cached = findCachedMessageId(dialog, dialogId);
            if (cached > 0 && textMatchesMessage(dialogId, cached, text)) {
                msgId = cached;
                origin = origin + "+cache";
            } else if (cached > 0) {
                // An int that merely equals *some* cached id is not a link: this is exactly how
                // earlier versions ended up translating a neighbouring message.
                Logger.w("Translator: panel " + entry + " kept: guessed mid=" + cached
                        + " does not carry \"" + preview(text) + "\"");
                return null;
            }
        }
        if (msgId <= 0) {
            Logger.w("Translator: panel " + entry + " has no usable message id");
            return null;
        }
        return new PanelRequest(fragment, dialogId, msgId, text, toLang, origin);
    }

    /** True when the sheet's body text and the cached text of that message agree. */
    private static boolean textMatchesMessage(long dialogId, int msgId, String text) {
        if (text == null) return false;
        String cached = MESSAGE_TEXT_CACHE.get(msgCacheKey(dialogId, msgId));
        if (cached == null || cached.trim().isEmpty()) return false;
        String a = text.trim();
        String b = cached.trim();
        return a.equals(b) || a.startsWith(b) || b.startsWith(a);
    }

    /** Last cached key with this message id; ids are unique enough within one account. */
    private static String keyForMessageId(int msgId) {
        String suffix = ":" + msgId;
        String hit = null;
        synchronized (MESSAGE_TEXT_CACHE) {
            for (String k : MESSAGE_TEXT_CACHE.keySet()) {
                if (k.endsWith(suffix)) hit = k;
            }
        }
        return hit;
    }

    private static long dialogIdOf(String key) {
        try {
            return Long.parseLong(key.substring(0, key.lastIndexOf(':')));
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static int msgIdOf(String key) {
        try {
            return Integer.parseInt(key.substring(key.lastIndexOf(':') + 1));
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Finds the cached message whose text is exactly (or at least prefix-identical to) the sheet's
     * source text. Iteration order is access order, so the last match wins and the message the user
     * just acted on is preferred over older ones with identical text.
     */
    private static String findCachedByText(String text) {
        String needle = normalizeBody(text);
        if (needle.isEmpty()) return null;
        String prefix = needle.length() > 48 ? needle.substring(0, 48) : needle;
        String exact = null;
        String loose = null;
        synchronized (MESSAGE_TEXT_CACHE) {
            for (Map.Entry<String, String> e : MESSAGE_TEXT_CACHE.entrySet()) {
                String candidate = normalizeBody(e.getValue());
                if (candidate.isEmpty()) continue;
                if (candidate.equals(needle)) {
                    exact = e.getKey();
                } else if (loose == null && candidate.startsWith(prefix)) {
                    loose = e.getKey();
                }
            }
        }
        return exact != null ? exact : loose;
    }

    /** Collapses whitespace so a re-wrapped sheet body still matches the stored message text. */
    private static String normalizeBody(String raw) {
        if (raw == null) return "";
        return raw.replace('\r', ' ').replaceAll("[ \\t\\u00A0]+", " ").trim();
    }

    /** Picks the int field on the panel whose value is a message id we already cached. */
    private static int findCachedMessageId(Object dialog, long dialogId) {
        for (Class<?> c = dialog.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] fields = c.getDeclaredFields();
            for (Field f : fields) {
                if (f.getType() != int.class) continue;
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    int v = f.getInt(dialog);
                    if (v > 0 && InlineTranslation.lookup(dialogId, v) != null) return v;
                } catch (Throwable ignored) {
                }
            }
        }
        return 0;
    }

    private static PanelArgs scanPanelArgs(Object[] args, Class<?> fragmentCls) {
        if (args == null || args.length == 0) return null;
        Object peer = null;
        Object fragment = null;
        int msgId = 0;
        String text = null;
        String toLang = null;
        StringBuilder origin = new StringBuilder();

        for (Object arg : args) {
            if (arg == null) continue;
            Class<?> type = arg.getClass();
            String name = type.getName();

            if (peer == null && name.startsWith("org.telegram.tgnet.TLRPC$")
                    && (name.contains("Peer") || name.contains("InputPeer"))) {
                peer = arg;
                origin.append('p');
            } else if (fragment == null && fragmentCls.isInstance(arg)) {
                fragment = arg;
            } else if (type == int.class || type == Integer.class) {
                int v = ((Number) arg).intValue();
                if (msgId <= 0 && v > 0) {
                    msgId = v;
                    origin.append('m');
                }
            } else if (arg instanceof CharSequence) {
                String s = arg.toString();
                if (text == null && looksLikeBody(s)) {
                    text = s;
                    origin.append('t');
                } else if (toLang == null && looksLikeLangCode(s)) {
                    toLang = s;
                    origin.append('l');
                }
            }
        }
        if (peer == null && text == null) return null;
        return new PanelArgs(peer, fragment, msgId, text, toLang, origin.toString());
    }

    private static Object findFragmentOn(Object dialog, Class<?> fragmentCls) {
        for (Class<?> c = dialog.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] fields = c.getDeclaredFields();
            for (Field f : fields) {
                if (!fragmentCls.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(dialog);
                    if (v != null) return v;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static boolean looksLikeBody(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() < 1) return false;
        return !looksLikeLangCode(t);
    }

    private static boolean looksLikeLangCode(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty() || t.length() > 8) return false;
        return t.matches("(?i)[a-z]{2,3}([-_][a-z]{2,4})?");
    }

    /** Re-opens the panel the user would have seen, bypassing this hook for that one call. */
    private static void reshowTranslateSheet(Object fragment, Object panel) {
        if (fragment == null || panel == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                SHEET_BYPASS.set(Boolean.TRUE);
                ReflectHelper.callMethod(fragment, "showDialog", panel);
            } catch (Throwable t) {
                Logger.w("Translator: could not reopen the translate panel: " + t);
            } finally {
                SHEET_BYPASS.set(Boolean.FALSE);
            }
        });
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

    /**
     * True when the request is scoped to messages of a chat (peer + id batch, or a translate panel
     * opened from a message), false for free-standing text such as the compose field, a bio or a
     * channel description. Bilingual output is only applied to the former.
     */
    private static boolean isMessageScopedRequest(Object req) {
        if (req == null) return false;
        if (readObjectField(req, "id") instanceof List) return true;
        return readObjectField(req, "peer") != null;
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

    /**
     * Paints the bubbles of a small message-scoped batch we just served.
     *
     * <p>The client accepts our {@code translateResult} but does not always apply it to the visible
     * cell, and for a single message it follows up with a sheet that the interception cancels — so
     * nothing would repaint. Small batches are exactly the per-message translate the user tapped;
     * whole-chat batches stay with the client's own pipeline.
     */
    private static void paintServedBatch(long dialogId, Object idsRaw, List<String> sources,
                                         List<String> displays, String lang) {
        if (dialogId == 0L || !(idsRaw instanceof List) || sources == null || displays == null) return;
        List<?> ids = (List<?>) idsRaw;
        if (ids.isEmpty() || ids.size() > 12 || ids.size() != displays.size()) return;
        List<Integer> mids = new ArrayList<>(ids.size());
        List<String> texts = new ArrayList<>(ids.size());
        List<String> srcs = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            Object el = ids.get(i);
            if (!(el instanceof Number)) return;
            int mid = ((Number) el).intValue();
            String display = displays.get(i);
            String source = sources.get(i);
            if (display == null || display.trim().isEmpty()) continue;
            if (source != null && display.trim().equals(source.trim())) continue;
            InlineTranslation.remember(dialogId, mid, display, source);
            mids.add(mid);
            texts.add(display);
            srcs.add(source);
        }
        if (mids.isEmpty()) {
            Logger.w("Translator: batch came back unchanged, nothing to paint (pid=" + dialogId + ")");
            return;
        }
        int[] midIds = new int[mids.size()];
        for (int i = 0; i < midIds.length; i++) midIds[i] = mids.get(i);
        Logger.w("Translator: painting served batch (pid=" + dialogId + " ids=" + midIds.length + ")");
        InlineTranslation.commitBatch(dialogId, midIds, texts, srcs, lang);
    }

    /** The message ids of a batch, for the log: tells which bubble the user actually pressed. */
    private static String describeBatchIds(Object req) {
        Object ids = readObjectField(req, "id");
        if (!(ids instanceof List) || ((List<?>) ids).isEmpty()) return "";
        StringBuilder sb = new StringBuilder(" ids=[");
        List<?> list = (List<?>) ids;
        for (int i = 0; i < list.size() && i < 4; i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        if (list.size() > 4) sb.append(",…");
        return sb.append(']').toString();
    }

    /** Summarises a peer+id translate batch for the log: how many ids we can serve locally. */
    private static String describeBatch(Object req) {
        Object ids = readObjectField(req, "id");
        if (!(ids instanceof List)) return "free text";
        long dialogId = extractInputPeerDialogId(readObjectField(req, "peer"));
        int hit = 0;
        for (Object idEl : (List<?>) ids) {
            if (!(idEl instanceof Number)) continue;
            if (MESSAGE_TEXT_CACHE.containsKey(
                    msgCacheKey(dialogId, ((Number) idEl).intValue()))) {
                hit++;
            }
        }
        return ((List<?>) ids).size() + " ids, " + hit + " cached";
    }

    /** Summarises a rich translate batch for the log: how many ids we can serve locally. */
    private static String describeRichBatch(Object req) {
        Object ids = readObjectField(req, "id");
        if (!(ids instanceof List)) return "free text";
        long dialogId = extractInputPeerDialogId(readObjectField(req, "peer"));
        int hit = 0;
        for (Object idEl : (List<?>) ids) {
            if (!(idEl instanceof Number)) continue;
            if (MESSAGE_RICH_CACHE.containsKey(
                    msgCacheKey(dialogId, ((Number) idEl).intValue()))) {
                hit++;
            }
        }
        return ((List<?>) ids).size() + " ids, " + hit + " cached";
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
            Logger.w("Translator: rich batch handed to the server (" + describeRichBatch(req)
                    + "); only visible messages are cached");
            return;
        }

        // Clone on the calling thread before intercepting so Telegram's live objects are never mutated or raced
        RichMessageTranslator.PreparedBatch batch =
                RichMessageTranslator.prepare(sourceRichMessages, richMessageCls);
        if (batch == null) {
            Logger.w("Translator: rich batch could not be cloned, left to the server");
            return;
        }
        Logger.w("Translator: rich batch served locally (" + sourceRichMessages.size()
                + " msgs, " + batch.coreTexts.size() + " text blocks, to="
                + readStringField(req, "to_lang") + describeBatchIds(req) + ")");

        String reqToLang = readStringField(req, "to_lang");
        State snapshotState = TranslatorConfig.getMutableCopy();

        param.setResult(null);

        EXECUTOR.execute(() -> {
            try {
                if (batch.hasTranslatableTexts()) {
                    TranslationResponse res = TranslatorEngine.translateBatch(
                            snapshotState, batch.coreTexts, reqToLang);
                    batch.applyTranslations(res.texts, snapshotState.displayMode);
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
