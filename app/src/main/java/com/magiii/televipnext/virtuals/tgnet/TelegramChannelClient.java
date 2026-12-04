package com.magiii.televipnext.virtuals.tgnet;

import android.os.Handler;
import android.os.Looper;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reusable helper for looking up public Telegram channels by {@code @username}
 * (via Telegram's in-memory {@code MessagesController} cache or MTProto
 * {@code contacts.resolveUsername}) and joining them via MTProto
 * {@code channels.joinChannel} without leaving the current screen.
 */
public final class TelegramChannelClient {

    private static final long RESOLVE_TIMEOUT_MS = 4_000L;
    private static final long JOIN_TIMEOUT_MS = 10_000L;

    private TelegramChannelClient() {}

    public static final class ChannelInfo {
        public final long channelId;
        public final long accessHash;
        public final boolean member;
        public final String username;

        public ChannelInfo(long channelId, long accessHash, boolean member, String username) {
            this.channelId = channelId;
            this.accessHash = accessHash;
            this.member = member;
            this.username = username;
        }
    }

    public enum JoinOutcome {
        /** Joined via MTProto (or already a participant). */
        JOINED,
        /** Server rejection or client/fork incompatibility. */
        FAILED_PERMANENT,
        /** Transient network, timeout, or rate-limit failure. */
        FAILED_TRANSIENT
    }

    public interface Handle {
        void cancel();
    }

    public interface ChannelCallback {
        void onResult(ChannelInfo info);
    }

    public interface JoinCallback {
        void onResult(JoinOutcome outcome);
    }

    private interface ResolveInternalCallback {
        void onResult(ChannelInfo info, JoinOutcome failureOutcome);
    }

    /**
     * Normalizes a public Telegram username or {@code t.me/<username>} link to lowercase
     * without a leading {@code @}. Returns {@code null} for invite links or invalid handles.
     */
    public static String normalizeUsername(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;

        String lower = s.toLowerCase(Locale.US);
        if (lower.startsWith("https://")) {
            lower = lower.substring(8);
        } else if (lower.startsWith("http://")) {
            lower = lower.substring(7);
        } else if (lower.startsWith("tg://resolve?domain=")) {
            lower = lower.substring("tg://resolve?domain=".length());
            int amp = lower.indexOf('&');
            if (amp >= 0) lower = lower.substring(0, amp);
        }

        if (lower.startsWith("www.")) {
            lower = lower.substring(4);
        }
        if (lower.startsWith("t.me/")) {
            lower = lower.substring(5);
        } else if (lower.startsWith("telegram.me/")) {
            lower = lower.substring(12);
        } else if (lower.startsWith("telegram.dog/")) {
            lower = lower.substring(13);
        }

        if (lower.startsWith("@")) {
            lower = lower.substring(1);
        }

        int cut = lower.length();
        int slash = lower.indexOf('/');
        if (slash >= 0 && slash < cut) cut = slash;
        int q = lower.indexOf('?');
        if (q >= 0 && q < cut) cut = q;
        int hash = lower.indexOf('#');
        if (hash >= 0 && hash < cut) cut = hash;
        lower = lower.substring(0, cut).trim();

        if (lower.length() < 4 || lower.length() > 32) return null;
        if (lower.equals("joinchat") || lower.startsWith("+")) return null;

        char first = lower.charAt(0);
        if (first < 'a' || first > 'z') return null;
        for (int i = 1; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_')) {
                return null;
            }
        }
        return lower;
    }

    static boolean isChatMember(boolean creator, boolean left, boolean kicked) {
        return creator || (!left && !kicked);
    }

    static boolean isAlreadyParticipantError(String errorText) {
        return errorText != null && errorText.toUpperCase(Locale.US).contains("USER_ALREADY_PARTICIPANT");
    }

    static JoinOutcome classifyJoinError(String errorText) {
        if (isAlreadyParticipantError(errorText)) {
            return JoinOutcome.JOINED;
        }
        if (errorText == null || errorText.trim().isEmpty()) {
            return JoinOutcome.FAILED_TRANSIENT;
        }
        String upper = errorText.toUpperCase(Locale.US);
        if (upper.contains("TIMEOUT")
                || upper.contains("NETWORK")
                || upper.contains("CONNECT")
                || upper.contains("FLOOD_WAIT")
                || upper.contains("INTERNAL")
                || upper.contains("TRY_AGAIN")
                || upper.contains("500")
                || upper.contains("502")
                || upper.contains("503")) {
            return JoinOutcome.FAILED_TRANSIENT;
        }
        return JoinOutcome.FAILED_PERMANENT;
    }

    /**
     * Synchronously looks up a public channel in Telegram's in-memory {@code MessagesController}
     * cache for the currently selected account (0ms, no network).
     */
    public static ChannelInfo getLocalChannel(String username) {
        return getLocalChannel(safeSelectedAccount(), username);
    }

    /**
     * Synchronously looks up a public channel in Telegram's in-memory {@code MessagesController}
     * cache for the specified account (0ms, no network).
     */
    public static ChannelInfo getLocalChannel(int account, String username) {
        String clean = normalizeUsername(username);
        if (clean == null) return null;
        return findLocalChannelInfo(account, clean);
    }

    /**
     * Resolves a public channel for the currently selected account, checking Telegram's RAM cache
     * first unless {@code forceRemote} is {@code true}.
     */
    public static Handle resolveChannel(String username, boolean forceRemote, ChannelCallback callback) {
        return resolveChannel(safeSelectedAccount(), username, forceRemote, callback);
    }

    /**
     * Resolves a public channel for the specified account, checking Telegram's RAM cache first
     * unless {@code forceRemote} is {@code true}.
     */
    public static Handle resolveChannel(
            int account, String username, boolean forceRemote, ChannelCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final String clean = normalizeUsername(username);
        if (clean == null) {
            return postChannel(mainHandler, callback, null);
        }

        if (!forceRemote) {
            ChannelInfo local = findLocalChannelInfo(account, clean);
            if (local != null) {
                return postChannel(mainHandler, callback, local);
            }
        }

        return resolveChannelViaMtproto(account, clean, RESOLVE_TIMEOUT_MS, (info, failureOutcome) -> {
            if (callback != null) callback.onResult(info);
        });
    }

    /**
     * Joins a public channel on the currently selected account via MTProto
     * {@code channels.joinChannel} and dispatches returned {@code TLRPC$Updates} into
     * {@code MessagesController.processUpdates}.
     */
    public static Handle joinChannel(String username, ChannelInfo knownPeer, JoinCallback callback) {
        return joinChannel(safeSelectedAccount(), username, knownPeer, callback);
    }

    /**
     * Joins a public channel on the specified account via MTProto {@code channels.joinChannel}
     * and dispatches returned {@code TLRPC$Updates} into {@code MessagesController.processUpdates}.
     * If {@code knownPeer} already contains {@code channelId} and {@code accessHash}, skips
     * {@code contacts.resolveUsername}.
     */
    public static Handle joinChannel(
            int account, String username, ChannelInfo knownPeer, JoinCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final Object connMgr = getConnectionsManagerInstance(account);
        if (connMgr == null) {
            return postOutcome(mainHandler, callback, JoinOutcome.FAILED_PERMANENT);
        }

        if (knownPeer != null && knownPeer.member) {
            return postOutcome(mainHandler, callback, JoinOutcome.JOINED);
        }

        if (knownPeer != null && knownPeer.channelId != 0L && knownPeer.accessHash != 0L) {
            return sendJoinChannelRequest(account, connMgr, knownPeer.channelId, knownPeer.accessHash, callback);
        }

        final String clean = normalizeUsername(username);
        if (clean == null) {
            return postOutcome(mainHandler, callback, JoinOutcome.FAILED_PERMANENT);
        }

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Handle[] nestedHandle = new Handle[1];
        Handle resolveHandle = resolveChannelViaMtproto(account, clean, JOIN_TIMEOUT_MS, (info, failureOutcome) -> {
            if (cancelled.get()) return;
            if (info == null || info.channelId == 0L || info.accessHash == 0L) {
                JoinOutcome out = failureOutcome != null ? failureOutcome : JoinOutcome.FAILED_PERMANENT;
                if (callback != null) callback.onResult(out);
                return;
            }
            if (info.member) {
                if (callback != null) callback.onResult(JoinOutcome.JOINED);
                return;
            }
            nestedHandle[0] = sendJoinChannelRequest(account, connMgr, info.channelId, info.accessHash, callback);
        });

        return () -> {
            if (cancelled.compareAndSet(false, true)) {
                resolveHandle.cancel();
                if (nestedHandle[0] != null) {
                    nestedHandle[0].cancel();
                }
            }
        };
    }

    private static Handle postChannel(Handler mainHandler, ChannelCallback callback, ChannelInfo info) {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Runnable task = () -> {
            if (!cancelled.get() && callback != null) callback.onResult(info);
        };
        mainHandler.post(task);
        return () -> {
            if (cancelled.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(task);
            }
        };
    }

    private static Handle postOutcome(Handler mainHandler, JoinCallback callback, JoinOutcome outcome) {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Runnable task = () -> {
            if (!cancelled.get() && callback != null) callback.onResult(outcome);
        };
        mainHandler.post(task);
        return () -> {
            if (cancelled.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(task);
            }
        };
    }

    // -------------------------------------------------------------------------
    // Local MessagesController lookup
    // -------------------------------------------------------------------------

    private static ChannelInfo findLocalChannelInfo(int account, String cleanUsername) {
        try {
            Object mc = getMessagesControllerInstance(account);
            if (mc == null) return null;
            Method getUserOrChat = findGetUserOrChatMethod(mc.getClass());
            if (getUserOrChat == null) return null;
            Object obj = getUserOrChat.invoke(mc, cleanUsername);
            if (obj == null) return null;

            Class<?> chatCls = ClassLoad.getClass(ClassNames.TLRPC_CHAT, Utils.classLoader, false);
            if (chatCls != null && !chatCls.isInstance(obj)) {
                return null;
            }
            return extractChannelInfoFromChat(obj, cleanUsername);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ChannelInfo extractChannelInfoFromChat(Object chat, String fallbackUsername) {
        if (chat == null) return null;
        long id = readLongField(chat, "TLRPC$Chat", "id");
        if (id == 0L) return null;
        long accessHash = readLongField(chat, "TLRPC$Chat", "access_hash");
        boolean creator = readBooleanField(chat, "TLRPC$Chat", "creator", false);
        boolean left = readBooleanField(chat, "TLRPC$Chat", "left", true);
        boolean kicked = readBooleanField(chat, "TLRPC$Chat", "kicked", false);
        String rawUser = readStringField(chat, "TLRPC$Chat", "username");
        String canonical = normalizeUsername(rawUser);
        if (canonical == null) {
            canonical = fallbackUsername;
        }
        return new ChannelInfo(id, accessHash, isChatMember(creator, left, kicked), canonical);
    }

    // -------------------------------------------------------------------------
    // MTProto resolveUsername & channels.joinChannel
    // -------------------------------------------------------------------------

    private static Handle resolveChannelViaMtproto(
            int account, String cleanUsername, long timeoutMs, ResolveInternalCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final Object connMgr = getConnectionsManagerInstance(account);
        if (connMgr == null) {
            final AtomicBoolean cancelled = new AtomicBoolean(false);
            final Runnable task = () -> {
                if (!cancelled.get() && callback != null) {
                    callback.onResult(null, JoinOutcome.FAILED_PERMANENT);
                }
            };
            mainHandler.post(task);
            return () -> {
                if (cancelled.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(task);
                }
            };
        }

        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicInteger activeReqId = new AtomicInteger(0);
        final Runnable timeoutTask = () -> {
            if (!done.compareAndSet(false, true)) return;
            cancelMtprotoRequest(connMgr, activeReqId.get());
            if (callback != null) callback.onResult(null, JoinOutcome.FAILED_TRANSIENT);
        };
        final Handle handle = () -> {
            if (done.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutTask);
                cancelMtprotoRequest(connMgr, activeReqId.get());
            }
        };
        final ResolveInternalCallback complete = (info, failureOutcome) -> mainHandler.post(() -> {
            if (!done.compareAndSet(false, true)) return;
            mainHandler.removeCallbacks(timeoutTask);
            if (callback != null) callback.onResult(info, failureOutcome);
        });

        mainHandler.postDelayed(timeoutTask, timeoutMs);

        try {
            Object req = buildResolveUsernameRequest(cleanUsername);
            if (req == null) {
                complete.onResult(null, JoinOutcome.FAILED_PERMANENT);
                return handle;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (done.get()) return;
                if (error != null) {
                    JoinOutcome out = classifyJoinError(extractTlErrorText(error));
                    if (out == JoinOutcome.JOINED) out = JoinOutcome.FAILED_PERMANENT;
                    complete.onResult(null, out);
                    return;
                }
                if (response == null) {
                    complete.onResult(null, JoinOutcome.FAILED_TRANSIENT);
                    return;
                }
                ChannelInfo info = extractChannelInfoFromResolvedPeer(response, cleanUsername);
                complete.onResult(info, info != null ? null : JoinOutcome.FAILED_PERMANENT);
            });
            int reqId = sendMtprotoRequest(connMgr, req, delegate);
            if (reqId < 0) {
                complete.onResult(null, JoinOutcome.FAILED_PERMANENT);
            } else {
                activeReqId.set(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            complete.onResult(null, JoinOutcome.FAILED_PERMANENT);
        }
        return handle;
    }

    private static Handle sendJoinChannelRequest(
            int account, Object connMgr, long channelId, long accessHash, JoinCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicInteger activeReqId = new AtomicInteger(0);
        final Runnable timeoutTask = () -> {
            if (!done.compareAndSet(false, true)) return;
            cancelMtprotoRequest(connMgr, activeReqId.get());
            if (callback != null) callback.onResult(JoinOutcome.FAILED_TRANSIENT);
        };
        final Handle handle = () -> {
            if (done.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutTask);
                cancelMtprotoRequest(connMgr, activeReqId.get());
            }
        };
        final JoinCallback complete = outcome -> mainHandler.post(() -> {
            if (!done.compareAndSet(false, true)) return;
            mainHandler.removeCallbacks(timeoutTask);
            if (callback != null) callback.onResult(outcome);
        });

        mainHandler.postDelayed(timeoutTask, JOIN_TIMEOUT_MS);

        try {
            Object req = buildJoinChannelRequest(channelId, accessHash);
            if (req == null) {
                complete.onResult(JoinOutcome.FAILED_PERMANENT);
                return handle;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (done.get()) return;
                if (error != null) {
                    String errText = extractTlErrorText(error);
                    JoinOutcome outcome = classifyJoinError(errText);
                    if (outcome != JoinOutcome.JOINED) {
                        Logger.w("TelegramChannelClient: joinChannel failed (" + outcome + "): " + errText);
                    }
                    complete.onResult(outcome);
                    return;
                }
                dispatchJoinUpdates(account, response);
                complete.onResult(JoinOutcome.JOINED);
            });
            int reqId = sendMtprotoRequest(connMgr, req, delegate);
            if (reqId < 0) {
                complete.onResult(JoinOutcome.FAILED_PERMANENT);
            } else {
                activeReqId.set(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            complete.onResult(JoinOutcome.FAILED_PERMANENT);
        }
        return handle;
    }

    private static void dispatchJoinUpdates(int account, Object response) {
        if (response == null) return;
        try {
            Class<?> updatesCls = ClassLoad.getClass(ClassNames.TLRPC_UPDATES, Utils.classLoader, false);
            if (updatesCls == null) return;

            Object updates = null;
            if (updatesCls.isInstance(response)) {
                updates = response;
            } else {
                // Telegram 13.4+ wraps TLRPC$Updates inside ChatInviteJoinResult
                for (Class<?> c = response.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field f : c.getDeclaredFields()) {
                        if (Modifier.isStatic(f.getModifiers())) continue;
                        f.setAccessible(true);
                        Object v = f.get(response);
                        if (v != null && updatesCls.isInstance(v)) {
                            updates = v;
                            break;
                        }
                    }
                    if (updates != null) break;
                }
            }
            if (updates == null) return;

            Object mc = getMessagesControllerInstance(account);
            if (mc == null) return;
            Method processUpdates = findProcessUpdatesMethod(mc.getClass(), updatesCls);
            if (processUpdates != null) {
                processUpdates.invoke(mc, updates, Boolean.FALSE);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // TL builders & reflection helpers
    // -------------------------------------------------------------------------

    private static Object buildResolveUsernameRequest(String username) {
        try {
            Class<?> cls = ClassLoad.getClass(ClassNames.TL_CONTACTS_RESOLVE_USERNAME, Utils.classLoader, false);
            if (cls == null) return null;
            Object req = ClassLoad.instantiateTlClass(
                    cls, Obfuscate.getTlDiscriminator(ClassNames.TL_CONTACTS_RESOLVE_USERNAME));
            if (req == null) return null;
            Field f = findMappedField(cls, "TL_contacts_resolveUsername", "username");
            if (f == null) return null;
            f.set(req, username);
            return req;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static Object buildJoinChannelRequest(long channelId, long accessHash) {
        try {
            Class<?> inputChCls = ClassLoad.getClass(ClassNames.TL_INPUT_CHANNEL, Utils.classLoader, false);
            Class<?> joinCls = ClassLoad.getClass(ClassNames.TL_CHANNELS_JOIN_CHANNEL, Utils.classLoader, false);
            if (inputChCls == null || joinCls == null) return null;

            Object inputCh = ClassLoad.instantiateTlClass(
                    inputChCls, Obfuscate.getTlDiscriminator(ClassNames.TL_INPUT_CHANNEL));
            if (inputCh == null) return null;
            if (!writeLongField(inputCh, "TLRPC$InputChannel", "channel_id", channelId)) return null;
            writeLongField(inputCh, "TLRPC$InputChannel", "access_hash", accessHash);

            Object req = ClassLoad.instantiateTlClass(
                    joinCls, Obfuscate.getTlDiscriminator(ClassNames.TL_CHANNELS_JOIN_CHANNEL));
            if (req == null) return null;
            Field chField = findMappedField(joinCls, "TL_channels_joinChannel", "channel");
            if (chField == null) {
                for (Field f : joinCls.getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && f.getType().isAssignableFrom(inputChCls)) {
                        f.setAccessible(true);
                        chField = f;
                        break;
                    }
                }
            }
            if (chField == null) return null;
            chField.set(req, inputCh);
            return req;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static ChannelInfo extractChannelInfoFromResolvedPeer(Object resolvedPeer, String fallbackUsername) {
        try {
            Class<?> cls = resolvedPeer.getClass();
            Field chatsField = findMappedField(cls, "TL_contacts_resolvedPeer", "chats");
            List<?> chats = null;
            if (chatsField != null) {
                Object v = chatsField.get(resolvedPeer);
                if (v instanceof List) chats = (List<?>) v;
            }
            if (chats == null || chats.isEmpty()) {
                Class<?> chatCls = ClassLoad.getClass(ClassNames.TLRPC_CHAT, Utils.classLoader, false);
                for (Field f : cls.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    Object v = f.get(resolvedPeer);
                    if (v instanceof List && !((List<?>) v).isEmpty()) {
                        Object first = ((List<?>) v).get(0);
                        if (chatCls == null || chatCls.isInstance(first)) {
                            chats = (List<?>) v;
                            break;
                        }
                    }
                }
            }
            if (chats == null || chats.isEmpty()) return null;
            return extractChannelInfoFromChat(chats.get(0), fallbackUsername);
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static int safeSelectedAccount() {
        try {
            return UserConfig.getSelectedAccount();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Object getMessagesControllerInstance(int account) {
        try {
            Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
            if (mcCls == null) return null;
            String getInst = Obfuscate.getMethodName("MessagesController", "getInstance");
            Method m = ReflectHelper.findMethodExactIfExists(mcCls, getInst, int.class);
            if (m == null && !"getInstance".equals(getInst)) {
                m = ReflectHelper.findMethodExactIfExists(mcCls, "getInstance", int.class);
            }
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(null, account);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findGetUserOrChatMethod(Class<?> mcCls) {
        Method named = ReflectHelper.findMethodExactIfExists(mcCls, "getUserOrChat", String.class);
        if (named != null) {
            named.setAccessible(true);
            return named;
        }
        Class<?> tlObjCls = ClassLoad.getClass(ClassNames.TL_OBJECT, Utils.classLoader, false);
        if (tlObjCls == null) return null;
        Method single = null;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && m.getReturnType() == tlObjCls
                    && m.getParameterTypes().length == 1
                    && m.getParameterTypes()[0] == String.class) {
                if (single != null) return null;
                single = m;
            }
        }
        if (single != null) single.setAccessible(true);
        return single;
    }

    private static Method findProcessUpdatesMethod(Class<?> mcCls, Class<?> updatesCls) {
        Method named = ReflectHelper.findMethodExactIfExists(mcCls, "processUpdates", updatesCls, boolean.class);
        if (named != null) {
            named.setAccessible(true);
            return named;
        }
        Method single = null;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && m.getReturnType() == void.class
                    && m.getParameterTypes().length == 2
                    && m.getParameterTypes()[0] == updatesCls
                    && m.getParameterTypes()[1] == boolean.class) {
                if (single != null) return null;
                single = m;
            }
        }
        if (single != null) single.setAccessible(true);
        return single;
    }

    private static Object getConnectionsManagerInstance(int account) {
        try {
            Class<?> cmCls = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
            if (cmCls == null) return null;
            String getInst = Obfuscate.getMethodName("ConnectionsManager", "getInstance");
            Method m = ReflectHelper.findMethodExactIfExists(cmCls, getInst, int.class);
            if (m == null && !"getInstance".equals(getInst)) {
                m = ReflectHelper.findMethodExactIfExists(cmCls, "getInstance", int.class);
            }
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(null, account);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int sendMtprotoRequest(Object connMgr, Object req, Object delegate) {
        if (connMgr == null || req == null || delegate == null) return -1;
        try {
            Class<?> tlObjCls = ClassLoad.getClass(ClassNames.TL_OBJECT, Utils.classLoader, false);
            Class<?> delCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
            String sendName = Obfuscate.getMethodName("ConnectionsManager", "sendRequest");
            Method m = null;
            if (tlObjCls != null && delCls != null) {
                m = ReflectHelper.findMethodExactIfExists(connMgr.getClass(), sendName, tlObjCls, delCls);
                if (m == null && !"sendRequest".equals(sendName)) {
                    m = ReflectHelper.findMethodExactIfExists(connMgr.getClass(), "sendRequest", tlObjCls, delCls);
                }
            }
            if (m == null) {
                Object res = ReflectHelper.callMethod(connMgr, sendName, req, delegate);
                return res instanceof Integer ? (Integer) res : 0;
            }
            m.setAccessible(true);
            Object res = m.invoke(connMgr, req, delegate);
            return res instanceof Integer ? (Integer) res : 0;
        } catch (Throwable t) {
            Logger.e(t);
            return -1;
        }
    }

    private static void cancelMtprotoRequest(Object connMgr, int reqId) {
        if (connMgr == null || reqId <= 0) return;
        try {
            Method cancel = ReflectHelper.findMethodExactIfExists(
                    connMgr.getClass(), "cancelRequest", int.class, boolean.class);
            if (cancel != null) {
                cancel.setAccessible(true);
                cancel.invoke(connMgr, reqId, true);
            }
        } catch (Throwable ignored) {}
    }

    private static String extractTlErrorText(Object error) {
        if (error == null) return "";
        try {
            Field textF = ReflectHelper.findFieldIfExists(error.getClass(), "text");
            if (textF != null) {
                textF.setAccessible(true);
                Object v = textF.get(error);
                if (v != null) return v.toString();
            }
        } catch (Throwable ignored) {}
        return error.toString();
    }

    private static Field findMappedField(Class<?> cls, String ownerKey, String logicalName) {
        String mapped = Obfuscate.getFieldName(ownerKey, logicalName);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && !logicalName.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, logicalName);
        }
        if (f != null) f.setAccessible(true);
        return f;
    }

    private static long readLongField(Object obj, String ownerKey, String logicalName) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == long.class) {
            try {
                return f.getLong(obj);
            } catch (Throwable ignored) {}
        }
        return 0L;
    }

    private static boolean readBooleanField(Object obj, String ownerKey, String logicalName, boolean defaultVal) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == boolean.class) {
            try {
                return f.getBoolean(obj);
            } catch (Throwable ignored) {}
        }
        return defaultVal;
    }

    private static String readStringField(Object obj, String ownerKey, String logicalName) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == String.class) {
            try {
                Object v = f.get(obj);
                return v instanceof String ? (String) v : null;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static boolean writeLongField(Object obj, String ownerKey, String logicalName, long value) {
        Field f = findMappedField(obj.getClass(), ownerKey, logicalName);
        if (f != null && f.getType() == long.class) {
            try {
                f.setLong(obj, value);
                return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }
}
