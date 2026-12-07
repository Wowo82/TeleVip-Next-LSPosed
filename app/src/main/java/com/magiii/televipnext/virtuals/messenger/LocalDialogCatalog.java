package com.magiii.televipnext.virtuals.messenger;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared read-only catalog over Telegram's locally cached {@link MessagesController} dialogs and peers
 * (0ms, no network calls), working across both unobfuscated forks and R8-obfuscated builds.
 */
public final class LocalDialogCatalog {

    public enum ChatType {
        CHANNEL,
        GROUP,
        PRIVATE
    }

    public static final class DialogInfo {
        public final long dialogId;
        public final String title;
        public final String username;
        public final ChatType type;

        public DialogInfo(long dialogId, String title, String username, ChatType type) {
            this.dialogId = dialogId;
            this.title = title;
            this.username = username;
            this.type = type != null ? type : ChatType.GROUP;
        }
    }

    private static volatile Field cachedDialogsDictField;
    private static volatile boolean dialogsDictScanned;
    private static volatile Method cachedGetDialogsMethod;
    private static volatile boolean getDialogsScanned;
    private static volatile Method cachedLsaSizeMethod;
    private static volatile Method cachedLsaValueAtMethod;
    private static volatile Method cachedLsaGetMethod;
    private static volatile Class<?> cachedDialogFolderClass;
    private static volatile boolean dialogFolderClassScanned;

    private LocalDialogCatalog() {}

    /**
     * Checks whether {@code dialogId} already exists in {@code MessagesController#dialogs_dict}
     * for {@code account} in O(log N) time without iterating or resolving titles/usernames.
     */
    public static boolean hasDialog(int account, long dialogId) {
        if (dialogId == 0L) return false;
        try {
            MessagesController mcWrap = MessagesController.getInstance(account);
            Object mc = mcWrap != null ? mcWrap.getMessagesControllerObject() : null;
            if (mc == null) return false;
            Field dictField = resolveDialogsDictField(mc.getClass());
            if (dictField == null) return false;
            Object dict = dictField.get(mc);
            if (dict == null) return false;
            Method getM = resolveLsaGetMethod(dict.getClass());
            if (getM != null) {
                return getM.invoke(dict, dialogId) != null;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static Method resolveLsaGetMethod(Class<?> lsaCls) {
        Method cached = cachedLsaGetMethod;
        if (cached != null && cached.getDeclaringClass().isAssignableFrom(lsaCls)) return cached;
        Method named = ReflectHelper.findMethodInHierarchy(lsaCls, "get", false, long.class);
        if (named != null && named.getReturnType() == Object.class) {
            cachedLsaGetMethod = named;
            return named;
        }
        String mapped = Obfuscate.getMethodName("LongSparseArray", "get");
        if (mapped != null && !mapped.isEmpty()) {
            Method m = ReflectHelper.findMethodInHierarchy(lsaCls, mapped, false, long.class);
            if (m != null && m.getReturnType() == Object.class) {
                cachedLsaGetMethod = m;
                return m;
            }
        }
        for (Class<?> cur = lsaCls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getParameterTypes().length == 1
                        && m.getParameterTypes()[0] == long.class
                        && m.getReturnType() == Object.class) {
                    m.setAccessible(true);
                    cachedLsaGetMethod = m;
                    return m;
                }
            }
        }
        return null;
    }

    /**
     * Lists locally cached Telegram dialogs (channels, groups, and private chats) from
     * {@code MessagesController} in recency order without network calls.
     */
    public static List<DialogInfo> listDialogs() {
        Map<Long, DialogInfo> out = new LinkedHashMap<>();
        try {
            MessagesController mcWrap = MessagesController.getMessagesController();
            Object mc = mcWrap != null ? mcWrap.getMessagesControllerObject() : null;
            if (mc == null) return Collections.emptyList();

            Method getDialogsM = resolveGetDialogsMethod(mc.getClass());
            if (getDialogsM != null) {
                for (int folder : new int[]{0, 1}) {
                    try {
                        Object listObj = getDialogsM.invoke(mc, folder);
                        if (listObj instanceof List) {
                            collectDialogsFromIterable((List<?>) listObj, out);
                        }
                    } catch (Throwable ignored) {}
                }
            }

            Field dictField = resolveDialogsDictField(mc.getClass());
            if (dictField != null) {
                Object dict = dictField.get(mc);
                if (dict != null) {
                    Method sizeM = resolveLsaSizeMethod(dict.getClass());
                    Method valAtM = resolveLsaValueAtMethod(dict.getClass());
                    if (sizeM != null && valAtM != null) {
                        int size = (Integer) sizeM.invoke(dict);
                        List<Object> extra = new ArrayList<>();
                        for (int i = 0; i < size; i++) {
                            Object d = valAtM.invoke(dict, i);
                            if (d != null) extra.add(d);
                        }
                        extra.sort((a, b) -> Integer.compare(
                                readIntField(b, "last_message_date", 0),
                                readIntField(a, "last_message_date", 0)));
                        collectDialogsFromIterable(extra, out);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return new ArrayList<>(out.values());
    }

    /**
     * Resolves a locally cached user, group, or channel by {@code @username} with its signed
     * Telegram Android {@code dialogId} ({@code >0} for users, {@code <0} for chats/channels).
     */
    public static DialogInfo resolveDialogByUsername(String rawUsername) {
        String clean = TelegramChannelClient.normalizeUsername(rawUsername);
        if (clean == null) return null;
        try {
            MessagesController mcWrap = MessagesController.getMessagesController();
            Object mc = mcWrap != null ? mcWrap.getMessagesControllerObject() : null;
            if (mc == null) return null;
            String mName = Obfuscate.getMethodName("MessagesController", "getUserOrChat");
            Method m = ReflectHelper.findMethodExactIfExists(mc.getClass(), mName, String.class);
            if (m == null && !"getUserOrChat".equals(mName)) {
                m = ReflectHelper.findMethodExactIfExists(mc.getClass(), "getUserOrChat", String.class);
            }
            Object entity = m != null ? m.invoke(mc, clean) : null;
            if (entity == null) return null;

            Class<?> chatCls = ClassLoad.getClass(ClassNames.TLRPC_CHAT, Utils.classLoader, false);
            boolean isChat = chatCls != null && chatCls.isInstance(entity);
            long rawId = isChat
                    ? readMappedLong(entity, "TLRPC$Chat", "id")
                    : readMappedLong(entity, "TLRPC$User", "id");
            if (rawId == 0L) rawId = readLongField(entity, "id", 0L);
            long absId = normalizePeerId(rawId);
            if (absId <= 0L) return null;

            if (chatCls == null) {
                String chatTitle = readMappedString(entity, "TLRPC$Chat", "title");
                if (chatTitle != null && !chatTitle.trim().isEmpty()) {
                    isChat = true;
                }
            }
            long dialogId = isChat ? -absId : absId;
            ChatType type = isChat
                    ? (readMappedBoolean(entity, "TLRPC$Chat", "broadcast", false) ? ChatType.CHANNEL : ChatType.GROUP)
                    : ChatType.PRIVATE;
            String title = isChat ? readMappedString(entity, "TLRPC$Chat", "title") : formatUserName(entity);
            if (title == null || title.trim().isEmpty()) {
                title = "@" + clean;
            }
            return new DialogInfo(dialogId, title.trim(), clean, type);
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Resolves a human-readable title/name for a Telegram {@code dialogId} or {@code peerId}
     * from {@code MessagesController}'s local cache.
     */
    public static String resolvePeerTitle(long id) {
        if (id == 0L) return null;
        try {
            MessagesController mc = MessagesController.getMessagesController();
            if (mc == null) return null;
            if (id > 0L) {
                Object user = mc.getUser(id);
                if (user != null) {
                    String name = formatUserName(user);
                    if (name != null) return name;
                }
            }
            long abs = normalizePeerId(id);
            if (abs > 0L) {
                Object chat = mc.getChat(abs);
                if (chat != null) {
                    String title = readMappedString(chat, "TLRPC$Chat", "title");
                    if (title != null && !title.trim().isEmpty()) return title.trim();
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static String resolvePeerUsername(long id) {
        if (id == 0L) return null;
        try {
            MessagesController mc = MessagesController.getMessagesController();
            if (mc == null) return null;
            long abs = normalizePeerId(id);
            boolean isUser = id > 0L;
            Object entity = isUser ? mc.getUser(id) : mc.getChat(abs);
            if (entity == null) return null;
            String un = isUser
                    ? readMappedString(entity, "TLRPC$User", "username")
                    : readMappedString(entity, "TLRPC$Chat", "username");
            if (un != null && !un.trim().isEmpty()) return un.trim();
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Returns {@code true} if {@code dialogId} refers to a cached broadcast channel
     * ({@code TLRPC$Chat.broadcast == true}), as opposed to a group/supergroup or private chat.
     */
    public static boolean isBroadcastChannel(long dialogId) {
        if (dialogId >= 0L) return false;
        try {
            MessagesController mc = MessagesController.getMessagesController();
            if (mc == null) return false;
            long abs = normalizePeerId(dialogId);
            if (abs <= 0L) return false;
            Object chat = mc.getChat(abs);
            return chat != null && readMappedBoolean(chat, "TLRPC$Chat", "broadcast", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static ChatType inferChatType(long dialogId) {
        if (dialogId > 0L) return ChatType.PRIVATE;
        return isBroadcastChannel(dialogId) ? ChatType.CHANNEL : ChatType.GROUP;
    }

    /**
     * Returns the positive peer ID magnitude (normalizing Bot-API {@code -100xxxxxxxxxx} IDs).
     */
    public static long normalizePeerId(long rawId) {
        if (rawId == 0L) return 0L;
        if (rawId <= -1_000_000_000_000L) {
            return -(rawId + 1_000_000_000_000L);
        }
        return Math.abs(rawId);
    }

    /**
     * Parses a manually entered dialog ID (supporting optional {@code #} prefix and normalizing
     * Bot-API {@code -100xxxxxxxxxx} channel/supergroup IDs to Telegram Android's signed {@code -xxxxxxxxxx}).
     */
    public static Long parseManualDialogId(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1).trim();
        if (s.isEmpty()) return null;
        try {
            long val = Long.parseLong(s);
            if (val == 0L) return null;
            if (val <= -1_000_000_000_000L) {
                val = val + 1_000_000_000_000L;
            }
            return val;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static void collectDialogsFromIterable(List<?> dialogs, Map<Long, DialogInfo> out) {
        if (dialogs == null) return;
        for (Object d : dialogs) {
            if (d == null || isFolderDialogObject(d)) continue;
            long did = readLongField(d, "id", 0L);
            if (did == 0L) {
                did = extractPeerId(readMappedObject(d, "TLRPC$Dialog", "peer"));
            }
            if (did == 0L || isEncryptedDialogId(did) || out.containsKey(did)) continue;
            String title = resolvePeerTitle(did);
            if (title == null || title.trim().isEmpty()) continue;
            String username = resolvePeerUsername(did);
            out.put(did, new DialogInfo(did, title.trim(), username, inferChatType(did)));
        }
    }

    private static boolean isEncryptedDialogId(long did) {
        return (did & 0x4000000000000000L) != 0L && (did & 0x8000000000000000L) == 0L;
    }

    private static boolean isFolderDialogObject(Object d) {
        if (!dialogFolderClassScanned) {
            cachedDialogFolderClass = ClassLoad.getClass(ClassNames.TLRPC_TL_DIALOG_FOLDER, Utils.classLoader, false);
            dialogFolderClassScanned = true;
        }
        return cachedDialogFolderClass != null && cachedDialogFolderClass.isInstance(d);
    }

    private static Method resolveGetDialogsMethod(Class<?> mcCls) {
        if (getDialogsScanned) return cachedGetDialogsMethod;
        getDialogsScanned = true;
        String mapped = Obfuscate.getMethodName("MessagesController", "getDialogs");
        Method m = mapped != null ? ReflectHelper.findMethodExactIfExists(mcCls, mapped, int.class) : null;
        if (m == null && !"getDialogs".equals(mapped)) {
            m = ReflectHelper.findMethodExactIfExists(mcCls, "getDialogs", int.class);
        }
        if (m != null && ArrayList.class.isAssignableFrom(m.getReturnType())) {
            m.setAccessible(true);
            cachedGetDialogsMethod = m;
        }
        return cachedGetDialogsMethod;
    }

    private static Field resolveDialogsDictField(Class<?> mcCls) {
        if (dialogsDictScanned) return cachedDialogsDictField;
        dialogsDictScanned = true;
        String mapped = Obfuscate.getFieldName("MessagesController", "dialogs_dict");
        Field f = mapped != null ? ReflectHelper.findFieldIfExists(mcCls, mapped) : null;
        if (f == null && !"dialogs_dict".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(mcCls, "dialogs_dict");
        }
        if (f != null) {
            f.setAccessible(true);
            cachedDialogsDictField = f;
        }
        return cachedDialogsDictField;
    }

    private static Method resolveLsaSizeMethod(Class<?> lsaCls) {
        if (cachedLsaSizeMethod != null) return cachedLsaSizeMethod;
        Method exact = ReflectHelper.findMethodExactIfExists(lsaCls, "size");
        if (exact != null && exact.getReturnType() == int.class) {
            exact.setAccessible(true);
            cachedLsaSizeMethod = exact;
            return exact;
        }
        for (Method m : lsaCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == int.class
                    && m.getParameterCount() == 0 && !"hashCode".equals(m.getName())) {
                m.setAccessible(true);
                cachedLsaSizeMethod = m;
                return m;
            }
        }
        return null;
    }

    private static Method resolveLsaValueAtMethod(Class<?> lsaCls) {
        if (cachedLsaValueAtMethod != null) return cachedLsaValueAtMethod;
        Method exact = ReflectHelper.findMethodExactIfExists(lsaCls, "valueAt", int.class);
        if (exact != null && exact.getReturnType() == Object.class) {
            exact.setAccessible(true);
            cachedLsaValueAtMethod = exact;
            return exact;
        }
        for (Method m : lsaCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == Object.class
                    && m.getParameterCount() == 1 && m.getParameterTypes()[0] == int.class) {
                m.setAccessible(true);
                cachedLsaValueAtMethod = m;
                return m;
            }
        }
        return null;
    }

    private static String formatUserName(Object user) {
        String first = readMappedString(user, "TLRPC$User", "first_name");
        String last = readMappedString(user, "TLRPC$User", "last_name");
        String a = first != null ? first.trim() : "";
        String b = last != null ? last.trim() : "";
        String joined = a.isEmpty() ? b : (b.isEmpty() ? a : (a + " " + b));
        if (!joined.isEmpty()) return joined;
        String un = readMappedString(user, "TLRPC$User", "username");
        return un != null && !un.trim().isEmpty() ? "@" + un.trim() : null;
    }

    private static long extractPeerId(Object peer) {
        if (peer == null) return 0L;
        long uid = readMappedLong(peer, "TLRPC$Peer", "user_id");
        if (uid != 0L) return uid;
        long cid = readMappedLong(peer, "TLRPC$Peer", "channel_id");
        if (cid != 0L) return -cid;
        long gid = readMappedLong(peer, "TLRPC$Peer", "chat_id");
        if (gid != 0L) return -gid;
        return 0L;
    }

    private static Object readMappedObject(Object obj, String owner, String name) {
        String mapped = Obfuscate.getFieldName(owner, name);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !name.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        }
        if (f == null) return null;
        try {
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readMappedString(Object obj, String owner, String name) {
        Object v = readMappedObject(obj, owner, name);
        return v instanceof String ? (String) v : null;
    }

    private static long readMappedLong(Object obj, String owner, String name) {
        String mapped = Obfuscate.getFieldName(owner, name);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !name.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        }
        if (f == null) return 0L;
        try {
            f.setAccessible(true);
            return f.getLong(obj);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean readMappedBoolean(Object obj, String owner, String name, boolean def) {
        String mapped = Obfuscate.getFieldName(owner, name);
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), mapped);
        if (f == null && !name.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        }
        if (f == null || f.getType() != boolean.class) return def;
        try {
            f.setAccessible(true);
            return f.getBoolean(obj);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static int readIntField(Object obj, String name, int def) {
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        if (f == null || f.getType() != int.class) return def;
        try {
            f.setAccessible(true);
            return f.getInt(obj);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static long readLongField(Object obj, String name, long def) {
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        if (f == null || f.getType() != long.class) return def;
        try {
            f.setAccessible(true);
            return f.getLong(obj);
        } catch (Throwable ignored) {
            return def;
        }
    }
}
