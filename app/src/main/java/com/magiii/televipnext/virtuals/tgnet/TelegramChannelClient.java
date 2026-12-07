package com.magiii.televipnext.virtuals.tgnet;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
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

    public static final class UserInfo {
        public final long userId;
        public final long accessHash;
        public final String username;

        public UserInfo(long userId, long accessHash, String username) {
            this.userId = userId;
            this.accessHash = accessHash;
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

    public interface UserCallback {
        void onResult(UserInfo info);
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
     * Resolves a Telegram user or bot by {@code @username}, checking {@code MessagesController}'s
     * RAM cache first and falling back to MTProto {@code contacts.resolveUsername}. When resolved
     * remotely, registers the returned {@code TLRPC$User} into {@code MessagesController} and
     * {@code MessagesStorage} so subsequent document sending and {@code ChatActivity} navigation
     * work even on first contact.
     */
    public static Handle resolveUser(int account, String username, UserCallback callback) {
        return resolveUser(account, username, false, callback);
    }

    /**
     * Resolves a public Telegram user or bot by {@code @username}. When {@code preferNetwork} is
     * {@code true}, queries MTProto {@code contacts.resolveUsername} first (avoiding stale cached
     * IDs when a bot/username is recreated) and falls back to Telegram's local RAM cache only if
     * the network call fails or times out.
     */
    public static Handle resolveUser(int account, String username, boolean preferNetwork, UserCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final String clean = normalizeUsername(username);
        if (clean == null) {
            return postUser(mainHandler, callback, null);
        }

        final UserInfo localFallback = findLocalUserInfo(account, clean);
        if (!preferNetwork && localFallback != null) {
            return postUser(mainHandler, callback, localFallback);
        }

        final Object connMgr = getConnectionsManagerInstance(account);
        if (connMgr == null) {
            return postUser(mainHandler, callback, localFallback);
        }

        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicInteger activeReqId = new AtomicInteger(0);
        final Runnable timeoutTask = () -> {
            if (!done.compareAndSet(false, true)) return;
            cancelMtprotoRequest(connMgr, activeReqId.get());
            if (callback != null) callback.onResult(localFallback);
        };
        final Handle handle = () -> {
            if (done.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutTask);
                cancelMtprotoRequest(connMgr, activeReqId.get());
            }
        };
        final UserCallback complete = info -> mainHandler.post(() -> {
            if (!done.compareAndSet(false, true)) return;
            mainHandler.removeCallbacks(timeoutTask);
            if (callback != null) callback.onResult(info);
        });

        mainHandler.postDelayed(timeoutTask, RESOLVE_TIMEOUT_MS);

        try {
            Object req = buildResolveUsernameRequest(clean);
            if (req == null) {
                complete.onResult(localFallback);
                return handle;
            }
            Object delegate = RequestDelegate.run((response, error) -> {
                if (done.get()) return;
                if (error != null) {
                    String errText = extractTlErrorText(error);
                    JoinOutcome cls = classifyJoinError(errText);
                    complete.onResult(cls == JoinOutcome.FAILED_TRANSIENT ? localFallback : null);
                    return;
                }
                if (response == null) {
                    complete.onResult(localFallback);
                    return;
                }
                UserInfo info = extractAndCacheUserFromResolvedPeer(account, response, clean);
                complete.onResult(info);
            });
            int reqId = sendMtprotoRequest(connMgr, req, delegate);
            if (reqId < 0) {
                complete.onResult(localFallback);
            } else {
                activeReqId.set(reqId);
            }
        } catch (Throwable t) {
            Logger.e(t);
            complete.onResult(localFallback);
        }
        return handle;
    }

    /**
     * Attaches and sends {@code file} as a Telegram document directly to {@code dialogId} via
     * Telegram's native {@code SendMessagesHelper.prepareSendingDocument}. Works across official
     * and R8-obfuscated clients.
     */
    public static boolean sendDocumentToPeer(
            int account, long dialogId, File file, String mimeType, String caption) {
        if (dialogId == 0L || file == null || !file.isFile() || file.length() <= 0L) return false;
        try {
            Class<?> smhClass = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
            Object accInst = getAccountInstance(account);
            if (smhClass == null || accInst == null) return false;

            String mapped = Obfuscate.getMethodName("SendMessagesHelper", "prepareSendingDocument");
            if (mapped == null || mapped.isEmpty()) mapped = "prepareSendingDocument";

            Method target = findPrepareSendingDocumentMethod(smhClass, accInst, mapped);
            if (target == null && !"prepareSendingDocument".equals(mapped)) {
                target = findPrepareSendingDocumentMethod(smhClass, accInst, "prepareSendingDocument");
            }
            if (target == null) {
                target = findPrepareSendingDocumentMethod(smhClass, accInst, null);
            }
            if (target == null) return false;

            Class<?>[] pt = target.getParameterTypes();
            Object[] args = new Object[pt.length];
            args[0] = accInst;
            args[1] = file.getAbsolutePath();
            args[2] = file.getAbsolutePath();
            args[3] = null; // Uri
            args[4] = caption;
            args[5] = (mimeType != null && !mimeType.isEmpty()) ? mimeType : "text/plain";
            args[6] = dialogId;

            int boolIdx = 0;
            for (int i = 7; i < pt.length; i++) {
                Class<?> t = pt[i];
                if (t == boolean.class) {
                    args[i] = (boolIdx == 0) ? Boolean.TRUE : Boolean.FALSE; // notify=true, rest=false
                    boolIdx++;
                } else if (t == int.class) {
                    args[i] = 0;
                } else if (t == long.class) {
                    args[i] = 0L;
                }
            }
            target.setAccessible(true);
            target.invoke(null, args);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    /**
     * Sends a plain text message (such as {@code "/start"} when initializing a bot on first
     * contact) directly to {@code dialogId} via Telegram's native {@code SendMessagesHelper}.
     */
    public static boolean sendTextToPeer(int account, long dialogId, String text) {
        if (dialogId == 0L || text == null || text.isEmpty()) return false;
        try {
            Object smh = getSendMessagesHelperInstance(account);
            Class<?> paramsCls = ClassLoad.getClass(ClassNames.SEND_MESSAGE_PARAMS, Utils.classLoader, false);
            if (smh == null || paramsCls == null) return false;

            String ofText = Obfuscate.getMethodName("SendMessageParams", "ofText");
            if (ofText == null || "ofText".equals(ofText)) ofText = "of";

            Method factory = findTextParamsFactory(paramsCls, ofText);
            if (factory == null && !"of".equals(ofText)) {
                factory = findTextParamsFactory(paramsCls, "of");
            }
            if (factory == null) {
                factory = findTextParamsFactory(paramsCls, null);
            }
            if (factory == null) return false;

            Class<?>[] pt = factory.getParameterTypes();
            Object[] args = new Object[pt.length];
            args[0] = text;
            args[1] = dialogId;
            int boolIdx = 0;
            for (int i = 2; i < pt.length; i++) {
                Class<?> t = pt[i];
                if (t == boolean.class) {
                    // boolIdx 0 = webPagePreview (false), boolIdx 1 = notify (true)
                    args[i] = (boolIdx == 1) ? Boolean.TRUE : Boolean.FALSE;
                    boolIdx++;
                } else if (t == int.class) {
                    args[i] = 0;
                } else if (t == long.class) {
                    args[i] = 0L;
                }
            }
            factory.setAccessible(true);
            Object params = factory.invoke(null, args);
            if (params == null) return false;

            String sendName = Obfuscate.getMethodName("SendMessagesHelper", "sendMessageParams");
            if (sendName == null || "sendMessageParams".equals(sendName)) sendName = "sendMessage";
            Method sendMethod = ReflectHelper.findMethodExactIfExists(smh.getClass(), sendName, paramsCls);
            if (sendMethod == null && !"sendMessage".equals(sendName)) {
                sendMethod = ReflectHelper.findMethodExactIfExists(smh.getClass(), "sendMessage", paramsCls);
            }
            if (sendMethod == null) {
                for (Method m : smh.getClass().getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers())
                            && m.getReturnType() == void.class
                            && m.getParameterTypes().length == 1
                            && m.getParameterTypes()[0] == paramsCls) {
                        sendMethod = m;
                        break;
                    }
                }
            }
            if (sendMethod == null) return false;
            sendMethod.setAccessible(true);
            sendMethod.invoke(smh, params);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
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

    private static Handle postUser(Handler mainHandler, UserCallback callback, UserInfo info) {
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

    private static UserInfo findLocalUserInfo(int account, String cleanUsername) {
        try {
            Object mc = getMessagesControllerInstance(account);
            if (mc == null) return null;
            Method getUserOrChat = findGetUserOrChatMethod(mc.getClass());
            if (getUserOrChat == null) return null;
            Object obj = getUserOrChat.invoke(mc, cleanUsername);
            if (obj == null) return null;

            Class<?> userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
            if (userCls != null && !userCls.isInstance(obj)) {
                return null;
            }
            return extractUserInfo(obj, cleanUsername);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static UserInfo extractUserInfo(Object user, String fallbackUsername) {
        if (user == null) return null;
        long id = readLongField(user, "TLRPC$User", "id");
        if (id <= 0L) return null;
        long accessHash = readLongField(user, "TLRPC$User", "access_hash");
        String rawUser = readStringField(user, "TLRPC$User", "username");
        String canonical = normalizeUsername(rawUser);
        if (canonical == null) canonical = fallbackUsername;
        return new UserInfo(id, accessHash, canonical);
    }

    private static UserInfo extractAndCacheUserFromResolvedPeer(int account, Object resolvedPeer, String fallbackUsername) {
        try {
            Class<?> cls = resolvedPeer.getClass();
            Class<?> userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
            List<?> users = null;
            Field usersField = findMappedField(cls, "TL_contacts_resolvedPeer", "users");
            if (usersField != null) {
                Object v = usersField.get(resolvedPeer);
                if (v instanceof List) users = (List<?>) v;
            }
            if (users == null || users.isEmpty()) {
                for (Field f : cls.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    Object v = f.get(resolvedPeer);
                    if (v instanceof List && !((List<?>) v).isEmpty()) {
                        Object first = ((List<?>) v).get(0);
                        if (userCls != null && userCls.isInstance(first)) {
                            users = (List<?>) v;
                            break;
                        }
                    }
                }
            }
            if (users == null || users.isEmpty()) return null;

            Object targetUser = users.get(0);
            for (Object candidate : users) {
                if (candidate == null) continue;
                String un = normalizeUsername(readStringField(candidate, "TLRPC$User", "username"));
                if (fallbackUsername != null && fallbackUsername.equalsIgnoreCase(un)) {
                    targetUser = candidate;
                    break;
                }
            }

            UserInfo info = extractUserInfo(targetUser, fallbackUsername);
            if (info == null) return null;

            cacheResolvedUserInController(account, users, targetUser, userCls);
            return info;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static void cacheResolvedUserInController(int account, List<?> users, Object targetUser, Class<?> userCls) {
        try {
            Object mc = getMessagesControllerInstance(account);
            if (mc != null && targetUser != null) {
                Method putUser = findPutUserMethod(mc.getClass(), userCls != null ? userCls : targetUser.getClass());
                if (putUser != null) {
                    putUser.invoke(mc, targetUser, Boolean.FALSE);
                } else if (users != null && !users.isEmpty()) {
                    Method putUsers = ReflectHelper.findMethodExactIfExists(
                            mc.getClass(), "putUsers", ArrayList.class, boolean.class);
                    if (putUsers != null) {
                        putUsers.setAccessible(true);
                        putUsers.invoke(mc, new ArrayList<>(users), Boolean.FALSE);
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            MessagesStorage msWrap = MessagesStorage.getInstance(account);
            Object ms = msWrap != null ? msWrap.getMessagesStorageObject() : null;
            if (ms != null && users != null && !users.isEmpty()) {
                ArrayList<Object> userArray = new ArrayList<>(users);
                Method putBoth = findPutUsersAndChatsMethod(ms.getClass());
                if (putBoth != null) {
                    putBoth.setAccessible(true);
                    putBoth.invoke(ms, userArray, null, Boolean.FALSE, Boolean.TRUE);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Method findPutUsersAndChatsMethod(Class<?> msCls) {
        if (msCls == null) return null;
        Method named = ReflectHelper.findMethodExactIfExists(
                msCls, "putUsersAndChats", ArrayList.class, ArrayList.class, boolean.class, boolean.class);
        if (named != null) return named;
        Method single = null;
        for (Method m : msCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 4
                    && pt[0] == ArrayList.class && pt[1] == ArrayList.class
                    && pt[2] == boolean.class && pt[3] == boolean.class) {
                if (single != null) return null;
                single = m;
            }
        }
        return single;
    }

    private static Object getSendMessagesHelperInstance(int account) {
        try {
            Class<?> smhCls = ClassLoad.getClass(ClassNames.SEND_MESSAGES_HELPER, Utils.classLoader, false);
            if (smhCls == null) return null;
            String getInst = Obfuscate.getMethodName("SendMessagesHelper", "getInstance");
            if (getInst == null || getInst.isEmpty()) getInst = "getInstance";
            Method m = ReflectHelper.findMethodExactIfExists(smhCls, getInst, int.class);
            if (m == null && !"getInstance".equals(getInst)) {
                m = ReflectHelper.findMethodExactIfExists(smhCls, "getInstance", int.class);
            }
            if (m == null) {
                for (Method cand : smhCls.getDeclaredMethods()) {
                    if (Modifier.isStatic(cand.getModifiers())
                            && cand.getReturnType() == smhCls
                            && cand.getParameterTypes().length == 1
                            && cand.getParameterTypes()[0] == int.class) {
                        m = cand;
                        break;
                    }
                }
            }
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(null, account);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findTextParamsFactory(Class<?> paramsCls, String requiredName) {
        Method best = null;
        for (Method m : paramsCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())) continue;
            if (requiredName != null && !requiredName.equals(m.getName())) continue;
            if (!paramsCls.isAssignableFrom(m.getReturnType())) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length >= 12 && pt.length <= 16
                    && pt[0] == String.class
                    && pt[1] == long.class) {
                if (best == null || pt.length > best.getParameterTypes().length) {
                    best = m;
                }
            }
        }
        return best;
    }

    private static Method findPutUserMethod(Class<?> mcCls, Class<?> userCls) {
        Method named = ReflectHelper.findMethodExactIfExists(mcCls, "putUser", userCls, boolean.class);
        if (named != null) {
            named.setAccessible(true);
            return named;
        }
        Method single = null;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && m.getReturnType() == boolean.class
                    && m.getParameterTypes().length == 2
                    && m.getParameterTypes()[0].isAssignableFrom(userCls)
                    && m.getParameterTypes()[1] == boolean.class) {
                if (single != null) return null;
                single = m;
            }
        }
        if (single != null) single.setAccessible(true);
        return single;
    }

    private static Object getAccountInstance(int account) {
        try {
            Class<?> accCls = ClassLoad.getClass(ClassNames.ACCOUNT_INSTANCE, Utils.classLoader, false);
            if (accCls == null) return null;
            String getInst = Obfuscate.getMethodName("AccountInstance", "getInstance");
            if (getInst == null || getInst.isEmpty()) getInst = "getInstance";
            Method m = ReflectHelper.findMethodExactIfExists(accCls, getInst, int.class);
            if (m == null && !"getInstance".equals(getInst)) {
                m = ReflectHelper.findMethodExactIfExists(accCls, "getInstance", int.class);
            }
            if (m == null) {
                for (Method cand : accCls.getDeclaredMethods()) {
                    if (Modifier.isStatic(cand.getModifiers())
                            && cand.getReturnType() == accCls
                            && cand.getParameterTypes().length == 1
                            && cand.getParameterTypes()[0] == int.class) {
                        m = cand;
                        break;
                    }
                }
            }
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(null, account);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findPrepareSendingDocumentMethod(Class<?> smhClass, Object accInst, String requiredName) {
        Method best = null;
        for (Method m : smhClass.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())) continue;
            if (requiredName != null && !requiredName.equals(m.getName())) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length >= 12
                    && pt[0].isInstance(accInst)
                    && pt[1] == String.class
                    && pt[2] == String.class
                    && pt[3] == Uri.class
                    && pt[4] == String.class
                    && pt[5] == String.class
                    && pt[6] == long.class) {
                if (best == null || pt.length > best.getParameterTypes().length) {
                    best = m;
                }
            }
        }
        return best;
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
        String mapped = Obfuscate.getMethodName("MessagesController", "getUserOrChat");
        if (mapped != null && !mapped.isEmpty()) {
            Method m = ReflectHelper.findMethodExactIfExists(mcCls, mapped, String.class);
            if (m != null) {
                m.setAccessible(true);
                return m;
            }
        }
        Method named = !"getUserOrChat".equals(mapped)
                ? ReflectHelper.findMethodExactIfExists(mcCls, "getUserOrChat", String.class)
                : null;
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
            Field textF = findMappedField(error.getClass(), "TLRPC$TL_error", "text");
            if (textF == null) {
                Field singleStr = null;
                for (Field f : error.getClass().getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && f.getType() == String.class) {
                        if (singleStr != null) {
                            singleStr = null;
                            break;
                        }
                        singleStr = f;
                    }
                }
                textF = singleStr;
            }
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
