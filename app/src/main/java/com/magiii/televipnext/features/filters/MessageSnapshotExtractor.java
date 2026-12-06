package com.magiii.televipnext.features.filters;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MessageSnapshot;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Extracts a normalized {@link MessageSnapshot} from Telegram's {@code MessageObject},
 * {@code MessageObject$GroupedMessages}, or raw {@code TLRPC$Message} across both
 * unobfuscated forks and R8-obfuscated Official Telegram 13.4+ builds.
 */
public final class MessageSnapshotExtractor {

    private static final ConcurrentHashMap<Class<?>, List<Field>> CHARSEQ_FIELDS_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Field> GROUP_MESSAGES_LIST_FIELD = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Method> LSIA_INDEX_OF_KEY_CACHE = new ConcurrentHashMap<>();
    private static volatile Field cachedBlockePeersField;
    private static volatile boolean blockePeersScanned = false;
    private static volatile Field cachedDialogsDictField;
    private static volatile boolean dialogsDictScanned = false;
    private static volatile Method cachedGetDialogsMethod;
    private static volatile boolean getDialogsScanned = false;
    private static volatile Method cachedLsaSizeMethod;
    private static volatile Method cachedLsaValueAtMethod;
    private static volatile Class<?> cachedDialogFolderClass;
    private static volatile boolean dialogFolderClassScanned = false;

    private MessageSnapshotExtractor() {}

    /**
     * Extracts a snapshot for a {@code MessageObject}, merging text/caption/links/buttons from
     * sibling items if {@code groupedMessages} (album) is supplied.
     */
    public static MessageSnapshot fromMessageObject(Object rawMessageObject, Object groupedMessages) {
        if (rawMessageObject == null) return null;
        try {
            MessageSnapshot snap = extractSingleMessageObject(rawMessageObject);
            if (snap == null) return null;

            if (groupedMessages != null) {
                List<?> siblings = extractGroupedMessageList(groupedMessages);
                if (siblings != null && siblings.size() > 1) {
                    mergeGroupedSiblings(snap, rawMessageObject, siblings);
                }
            }
            return snap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Extracts a snapshot directly from a raw {@code TLRPC$Message} (used by {@code DownloadController}).
     */
    public static MessageSnapshot fromTlMessage(Object tlMessage) {
        if (tlMessage == null) return null;
        try {
            MessageSnapshot snap = new MessageSnapshot();
            populateFromTlMessage(snap, tlMessage, null);
            return snap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Checks whether {@code peerId} is present in Telegram's native {@code MessagesController.blockePeers}.
     */
    public static boolean isPeerBlockedInTelegram(long peerId) {
        if (peerId == 0L) return false;
        try {
            MessagesController mcWrap = MessagesController.getMessagesController();
            Object mc = mcWrap != null ? mcWrap.getMessagesControllerObject() : null;
            if (mc == null) return false;
            Field f = resolveBlockePeersField(mc.getClass());
            if (f == null) return false;
            Object lsia = f.get(mc);
            if (lsia == null) return false;
            Method idxMethod = resolveIndexOfKeyMethod(lsia.getClass());
            if (idxMethod == null) return false;

            Object r1 = idxMethod.invoke(lsia, peerId);
            if (r1 instanceof Integer && (Integer) r1 >= 0) return true;
            long norm = MessageFilterConfig.normalizePeerId(peerId);
            if (norm > 0L && norm != peerId) {
                Object r2 = idxMethod.invoke(lsia, norm);
                if (r2 instanceof Integer && (Integer) r2 >= 0) return true;
                Object r3 = idxMethod.invoke(lsia, -norm);
                if (r3 instanceof Integer && (Integer) r3 >= 0) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * Resolves a human-readable title/name for a Telegram {@code dialogId} or {@code peerId}
     * from {@code MessagesController}'s local cache (0ms, no network).
     */
    public static String resolveLocalPeerTitle(long id) {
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
            long abs = MessageFilterConfig.normalizePeerId(id);
            if (abs > 0L) {
                Object chat = mc.getChat(abs);
                if (chat != null) {
                    String title = readMappedString(chat, "TLRPC$Chat", "title");
                    if (title != null && !title.trim().isEmpty()) return title.trim();
                }
                if (id < 0L) {
                    Object user = mc.getUser(abs);
                    if (user != null) {
                        String name = formatUserName(user);
                        if (name != null) return name;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static final class LocalDialogInfo {
        public final long dialogId;
        public final String title;
        public final String username;
        public final int scopeBit;

        public LocalDialogInfo(long dialogId, String title, String username, int scopeBit) {
            this.dialogId = dialogId;
            this.title = title;
            this.username = username;
            this.scopeBit = scopeBit;
        }
    }

    /**
     * Lists locally cached Telegram dialogs (channels, groups, and private chats) from
     * {@code MessagesController} in recency order without network calls.
     */
    public static List<LocalDialogInfo> listLocalDialogs() {
        Map<Long, LocalDialogInfo> out = new LinkedHashMap<>();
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
    public static LocalDialogInfo resolveLocalDialogByUsername(String rawUsername) {
        String clean = com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient.normalizeUsername(rawUsername);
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
            long rawId = isChat ? readMappedLong(entity, "TLRPC$Chat", "id") : readMappedLong(entity, "TLRPC$User", "id");
            if (rawId == 0L) rawId = readLongField(entity, "id", 0L);
            long absId = MessageFilterConfig.normalizePeerId(rawId);
            if (absId <= 0L) return null;

            if (!isChat) {
                String chatTitle = readMappedString(entity, "TLRPC$Chat", "title");
                if (chatTitle != null && !chatTitle.trim().isEmpty()) {
                    isChat = true;
                }
            }
            long dialogId = isChat ? -absId : absId;
            int scopeBit = isChat
                    ? (readMappedBoolean(entity, "TLRPC$Chat", "broadcast", false)
                    ? MessageFilterConfig.SCOPE_CHANNELS : MessageFilterConfig.SCOPE_GROUPS)
                    : MessageFilterConfig.SCOPE_PRIVATE;
            String title = isChat ? readMappedString(entity, "TLRPC$Chat", "title") : formatUserName(entity);
            if (title == null || title.trim().isEmpty()) {
                title = "@" + clean;
            }
            return new LocalDialogInfo(dialogId, title.trim(), clean, scopeBit);
        } catch (Throwable ignored) {}
        return null;
    }

    private static void collectDialogsFromIterable(List<?> dialogs, Map<Long, LocalDialogInfo> out) {
        if (dialogs == null) return;
        for (Object d : dialogs) {
            if (d == null || isFolderDialogObject(d)) continue;
            long did = readLongField(d, "id", 0L);
            if (did == 0L) {
                did = extractPeerId(readMappedObject(d, "TLRPC$Dialog", "peer"));
            }
            if (did == 0L || isEncryptedDialogId(did) || out.containsKey(did)) continue;
            String title = resolveLocalPeerTitle(did);
            if (title == null || title.trim().isEmpty()) continue;
            String username = resolveLocalPeerUsername(did);
            int scopeBit = did > 0L
                    ? MessageFilterConfig.SCOPE_PRIVATE
                    : (isLocalBroadcastChannel(did)
                    ? MessageFilterConfig.SCOPE_CHANNELS
                    : MessageFilterConfig.SCOPE_GROUPS);
            out.put(did, new LocalDialogInfo(did, title.trim(), username, scopeBit));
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

    public static final class LocalPeerInfo {
        public final long peerId;
        public final String username;
        public final String displayName;

        public LocalPeerInfo(long peerId, String username, String displayName) {
            this.peerId = peerId;
            this.username = username;
            this.displayName = displayName;
        }
    }

    public static String resolveLocalPeerUsername(long id) {
        if (id == 0L) return null;
        try {
            MessagesController mc = MessagesController.getMessagesController();
            if (mc == null) return null;
            long abs = MessageFilterConfig.normalizePeerId(id);
            boolean isUser = id > 0L;
            Object entity = isUser ? mc.getUser(id) : mc.getChat(abs);
            if (entity == null && abs > 0L) {
                entity = mc.getUser(abs);
                if (entity != null) isUser = true;
            }
            if (entity == null) return null;
            String un = isUser
                    ? readMappedString(entity, "TLRPC$User", "username")
                    : readStringField(entity, "username");
            if (un != null && !un.trim().isEmpty()) return un.trim();
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Resolves a user or chat by {@code @username} from Telegram's local {@code MessagesController}
     * cache (0ms, no network). Returns {@code null} if not cached locally.
     */
    public static LocalPeerInfo resolveLocalPeerByUsername(String rawUsername) {
        String clean = com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient.normalizeUsername(rawUsername);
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

            long id = readMappedLong(entity, "TLRPC$User", "id");
            if (id == 0L) id = readMappedLong(entity, "TLRPC$Chat", "id");
            if (id == 0L) id = readLongField(entity, "id", 0L);
            long normId = MessageFilterConfig.normalizePeerId(id);
            if (normId <= 0L) return null;

            String title = readMappedString(entity, "TLRPC$Chat", "title");
            if (title == null || title.trim().isEmpty()) {
                title = formatUserName(entity);
            }
            return new LocalPeerInfo(normId, clean, title);
        } catch (Throwable ignored) {}
        return null;
    }

    // -------------------------------------------------------------------------
    // Internal extraction
    // -------------------------------------------------------------------------

    private static MessageSnapshot extractSingleMessageObject(Object rawMessageObject) {
        MessageObject mo = new MessageObject(rawMessageObject);
        TLRPC.Message msgWrap = mo.getMessageOwner();
        Object tlMsg = msgWrap != null ? msgWrap.get_Message() : null;
        if (tlMsg == null) return null;

        MessageSnapshot snap = new MessageSnapshot();
        try {
            snap.dialogId = mo.getDialogId();
        } catch (Throwable ignored) {}
        populateFromTlMessage(snap, tlMsg, rawMessageObject);
        return snap;
    }

    private static void populateFromTlMessage(MessageSnapshot snap, Object tlMsg, Object rawMessageObject) {
        snap.messageId = readMappedInt(tlMsg, "TLRPC$Message", "id");
        if (snap.dialogId == 0L) {
            snap.dialogId = extractPeerId(readMappedObject(tlMsg, "TLRPC$Message", "peer_id"));
            if (snap.dialogId == 0L) {
                snap.dialogId = readMappedLong(tlMsg, "TLRPC$Message", "dialog_id");
            }
        }
        snap.privateChat = snap.dialogId > 0L;
        snap.broadcastChannel = snap.dialogId < 0L && isLocalBroadcastChannel(snap.dialogId);
        snap.outgoing = readBooleanField(tlMsg, "out", false);

        // Sender ID: prefer from_id, fallback to dialogId (for channel broadcasts where from_id is null)
        Object fromPeer = readMappedObject(tlMsg, "TLRPC$Message", "from_id");
        long fromId = extractPeerId(fromPeer);
        if (fromId == 0L) {
            fromId = snap.dialogId;
        }
        snap.senderId = fromId;

        long viaBotId = readMappedLong(tlMsg, "TLRPC$Message", "via_bot_id");
        if (viaBotId != 0L) {
            snap.fromBot = true;
        }

        // Sender name & bot / blocked check
        if (snap.senderId != 0L) {
            snap.senderName = nonNull(resolveLocalPeerTitle(snap.senderId));
            if (snap.senderId > 0L && !snap.fromBot) {
                snap.fromBot = isLocalUserBot(snap.senderId);
            }
            if (!snap.outgoing) {
                snap.blockedSender = isPeerBlockedInTelegram(snap.senderId);
            }
        }

        // Message text / caption
        String rawText = readMappedString(tlMsg, "TLRPC$Message", "message");
        if (rawText == null) rawText = readStringField(tlMsg, "message");
        snap.text = nonNull(rawText);

        // Caption / formatted text fallback from MessageObject if rawText is empty
        if (rawMessageObject != null) {
            String caption = readCharSeqField(rawMessageObject, "caption");
            if (caption != null && !caption.isEmpty()) {
                snap.caption = caption;
            }
            if (snap.text.isEmpty() && snap.caption.isEmpty()) {
                String moText = readCharSeqField(rawMessageObject, "messageText");
                if (moText != null && !moText.isEmpty()) {
                    snap.text = moText;
                }
            }
        }

        // Forwarded metadata (fwd_from)
        Object fwdFrom = readMappedObject(tlMsg, "TLRPC$Message", "fwd_from");
        if (fwdFrom != null) {
            snap.forwarded = true;
            Object fwdPeer = readObjectField(fwdFrom, "from_id");
            long fwdId = extractPeerId(fwdPeer);
            if (fwdId != 0L) {
                snap.forwardPeerId = fwdId;
                String title = resolveLocalPeerTitle(fwdId);
                String uname = resolveLocalPeerUsername(fwdId);
                snap.forwardSourceName = joinParts(" ", title, uname != null ? "@" + uname : null);
            }
            String fromName = readStringField(fwdFrom, "from_name");
            if (fromName != null && !fromName.trim().isEmpty()) {
                snap.forwardSourceName = joinParts(" ", snap.forwardSourceName, fromName.trim());
            }
        }

        StringBuilder urls = new StringBuilder();
        StringBuilder webpage = new StringBuilder();
        StringBuilder buttons = new StringBuilder();

        // Entities (extract hidden text URLs: TLRPC$TL_messageEntityTextUrl#url)
        Object entitiesObj = readObjectField(tlMsg, "entities");
        if (entitiesObj instanceof List) {
            for (Object ent : (List<?>) entitiesObj) {
                if (ent == null) continue;
                String url = readStringField(ent, "url");
                if (url != null && !url.trim().isEmpty()) {
                    appendLine(urls, url.trim());
                }
            }
        }

        // Media & WebPage preview
        Object media = readMappedObject(tlMsg, "TLRPC$Message", "media");
        if (media != null) {
            String mClsName = media.getClass().getSimpleName().toLowerCase(Locale.US);
            String mappedEmpty = Obfuscate.getClassName("org.telegram.tgnet.TLRPC$TL_messageMediaEmpty");
            boolean isEmptyMedia = mClsName.contains("empty")
                    || (mappedEmpty != null && mappedEmpty.equals(media.getClass().getName()));
            if (!isEmptyMedia) {
                Object wp = readMappedObject(media, "TLRPC$MessageMedia", "webpage");
                if (wp != null) {
                    appendLine(webpage, readStringField(wp, "site_name"));
                    appendLine(webpage, readStringField(wp, "title"));
                    appendLine(webpage, readStringField(wp, "description"));
                    appendLine(urls, readStringField(wp, "url"));
                    appendLine(urls, readStringField(wp, "display_url"));
                } else {
                    snap.hasMedia = true;
                }
                Object doc = readMappedObject(media, "TLRPC$MessageMedia", "document");
                if (doc != null) {
                    snap.hasMedia = true;
                    String mime = readMappedString(doc, "TLRPC$Document", "mime_type");
                    if (mime != null) {
                        String lm = mime.toLowerCase(Locale.US);
                        if (lm.contains("sticker") || lm.contains("webp") || lm.equals("image/gif")) {
                            snap.stickerOrGif = true;
                        }
                    }
                    Object attrs = readMappedObject(doc, "TLRPC$Document", "attributes");
                    if (attrs instanceof List) {
                        for (Object a : (List<?>) attrs) {
                            if (a == null) continue;
                            String an = a.getClass().getSimpleName().toLowerCase(Locale.US);
                            if (an.contains("sticker") || an.contains("animated")) {
                                snap.stickerOrGif = true;
                                break;
                            }
                        }
                    }
                }
            }
        }

        // Inline keyboard buttons (reply_markup.rows[].buttons[])
        Object markup = readObjectField(tlMsg, "reply_markup");
        if (markup != null) {
            Object rows = readObjectField(markup, "rows");
            if (rows instanceof List) {
                for (Object row : (List<?>) rows) {
                    if (row == null) continue;
                    Object btns = readObjectField(row, "buttons");
                    if (!(btns instanceof List)) continue;
                    for (Object btn : (List<?>) btns) {
                        if (btn == null) continue;
                        snap.hasInlineButtons = true;
                        appendLine(buttons, readStringField(btn, "text"));
                        appendLine(urls, readStringField(btn, "url"));
                    }
                }
            }
        }

        snap.urls = urls.toString();
        snap.webpageText = webpage.toString();
        snap.buttonTexts = buttons.toString();
    }

    private static void mergeGroupedSiblings(MessageSnapshot target, Object selfRaw, List<?> siblings) {
        StringBuilder text = new StringBuilder(nonNull(target.text));
        StringBuilder caption = new StringBuilder(nonNull(target.caption));
        StringBuilder urls = new StringBuilder(nonNull(target.urls));
        StringBuilder buttons = new StringBuilder(nonNull(target.buttonTexts));
        StringBuilder webpage = new StringBuilder(nonNull(target.webpageText));

        for (Object sib : siblings) {
            if (sib == null || sib == selfRaw) continue;
            MessageSnapshot s = extractSingleMessageObject(sib);
            if (s == null) continue;
            appendLine(text, s.text);
            appendLine(caption, s.caption);
            appendLine(urls, s.urls);
            appendLine(buttons, s.buttonTexts);
            appendLine(webpage, s.webpageText);
            if (s.hasInlineButtons) target.hasInlineButtons = true;
            if (s.hasMedia) target.hasMedia = true;
            if (s.stickerOrGif) target.stickerOrGif = true;
            if (s.fromBot) target.fromBot = true;
            if (s.forwarded) target.forwarded = true;
            if (target.forwardPeerId == 0L && s.forwardPeerId != 0L) {
                target.forwardPeerId = s.forwardPeerId;
                target.forwardSourceName = s.forwardSourceName;
            }
            if (s.blockedSender) target.blockedSender = true;
        }
        target.text = text.toString();
        target.caption = caption.toString();
        target.urls = urls.toString();
        target.buttonTexts = buttons.toString();
        target.webpageText = webpage.toString();
    }

    static List<?> extractGroupedMessageList(Object groupedMessages) {
        Class<?> cls = groupedMessages.getClass();
        Field f = GROUP_MESSAGES_LIST_FIELD.get(cls);
        if (f == null) {
            f = ReflectHelper.findFieldIfExists(cls, "messages");
            if (f == null) {
                Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
                for (Field cand : cls.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers()) || !ArrayList.class.isAssignableFrom(cand.getType())) {
                        continue;
                    }
                    cand.setAccessible(true);
                    try {
                        Object v = cand.get(groupedMessages);
                        if (v instanceof List && !((List<?>) v).isEmpty()) {
                            Object first = ((List<?>) v).get(0);
                            if (msgObjCls == null || msgObjCls.isInstance(first)) {
                                f = cand;
                                break;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (f != null) {
                f.setAccessible(true);
                GROUP_MESSAGES_LIST_FIELD.put(cls, f);
            }
        }
        if (f == null) return null;
        try {
            Object v = f.get(groupedMessages);
            return v instanceof List ? (List<?>) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field resolveBlockePeersField(Class<?> mcCls) {
        if (blockePeersScanned) return cachedBlockePeersField;
        blockePeersScanned = true;
        String mapped = Obfuscate.getFieldName("MessagesController", "blockePeers");
        Field f = ReflectHelper.findFieldIfExists(mcCls, mapped);
        if (f == null && !"blockePeers".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(mcCls, "blockePeers");
        }
        if (f != null) {
            f.setAccessible(true);
            cachedBlockePeersField = f;
        }
        return cachedBlockePeersField;
    }

    private static Method resolveIndexOfKeyMethod(Class<?> lsiaCls) {
        Method m = LSIA_INDEX_OF_KEY_CACHE.get(lsiaCls);
        if (m != null) return m;
        m = ReflectHelper.findMethodExactIfExists(lsiaCls, "indexOfKey", long.class);
        if (m != null) {
            m.setAccessible(true);
            LSIA_INDEX_OF_KEY_CACHE.put(lsiaCls, m);
        }
        return m;
    }

    /**
     * Returns {@code true} if {@code dialogId} refers to a cached broadcast channel
     * ({@code TLRPC$Chat.broadcast == true}), as opposed to a group / supergroup or private chat.
     */
    public static boolean isLocalBroadcastChannel(long dialogId) {
        if (dialogId >= 0L) return false;
        try {
            MessagesController mc = MessagesController.getMessagesController();
            if (mc == null) return false;
            long abs = MessageFilterConfig.normalizePeerId(dialogId);
            if (abs <= 0L) return false;
            Object chat = mc.getChat(abs);
            return chat != null && readMappedBoolean(chat, "TLRPC$Chat", "broadcast", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isLocalUserBot(long userId) {
        try {
            MessagesController mc = MessagesController.getMessagesController();
            if (mc == null) return false;
            Object user = mc.getUser(userId);
            return user != null && readMappedBoolean(user, "TLRPC$User", "bot", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String formatUserName(Object user) {
        String first = readMappedString(user, "TLRPC$User", "first_name");
        String last = readMappedString(user, "TLRPC$User", "last_name");
        String joined = joinParts(" ", first, last);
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

    private static Object readObjectField(Object obj, String name) {
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
        if (f == null) return null;
        try {
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readStringField(Object obj, String name) {
        Object v = readObjectField(obj, name);
        return v instanceof String ? (String) v : null;
    }

    private static String readCharSeqField(Object obj, String name) {
        Object v = readObjectField(obj, name);
        return v instanceof CharSequence ? v.toString() : null;
    }

    private static boolean readBooleanField(Object obj, String name, boolean def) {
        Field f = ReflectHelper.findFieldIfExists(obj.getClass(), name);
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

    /** Returns all instance {@link CharSequence} fields on a {@code MessageObject} class (cached). */
    static List<Field> getCharSequenceFields(Class<?> cls) {
        List<Field> cached = CHARSEQ_FIELDS_CACHE.get(cls);
        if (cached != null) return cached;
        List<Field> list = new ArrayList<>();
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && CharSequence.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    list.add(f);
                }
            }
        }
        CHARSEQ_FIELDS_CACHE.put(cls, list);
        return list;
    }

    private static void appendLine(StringBuilder sb, String s) {
        if (s == null || s.trim().isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append(s.trim());
    }

    private static String joinParts(String sep, String a, String b) {
        String sa = a != null ? a.trim() : "";
        String sb = b != null ? b.trim() : "";
        if (sa.isEmpty()) return sb;
        if (sb.isEmpty()) return sa;
        return sa + sep + sb;
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }
}
