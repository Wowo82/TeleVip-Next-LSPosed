package com.magiii.televipnext.features.ghostMode;

import com.magiii.televipnext.Callback.IntCallback;
import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.AndroidUtilities;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.SQLite.SQLiteCursor;
import com.magiii.televipnext.virtuals.messenger.DispatchQueue;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.messenger.Utilities;
import com.magiii.televipnext.virtuals.tgnet.ConnectionsManager;
import com.magiii.televipnext.virtuals.tgnet.RequestDelegate;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import com.magiii.televipnext.xposed.ReflectHelper;

public class HideSeen {


    public static Object TLChannels_readHistory;
    public static Object TLMessages_readHistory;

    private static final Set<Object> allowedReadRequests = Collections.newSetFromMap(new IdentityHashMap<>());

    static void markAllowedReadRequest(Object req) {
        if (req == null) return;
        synchronized (allowedReadRequests) {
            if (allowedReadRequests.size() > 64) {
                allowedReadRequests.clear();
            }
            allowedReadRequests.add(req);
        }
    }

    static boolean consumeAllowedReadRequest(Object req) {
        if (req == null) return false;
        synchronized (allowedReadRequests) {
            return allowedReadRequests.remove(req);
        }
    }

    public static boolean isHideSeenEnabled() {
        return (ConfigManager.hideSeen != null && ConfigManager.hideSeen.isEnable())
                || (ConfigManager.hideSeenPrivateChat != null && ConfigManager.hideSeenPrivateChat.isEnable())
                || (ConfigManager.hideSeenChannel != null && ConfigManager.hideSeenChannel.isEnable());
    }

    public static void sendFakeReadResponse(Object onCompleteOrig) {
        sendFakeReadResponse(null, onCompleteOrig);
    }

    public static void sendFakeReadResponse(Object request, Object onCompleteOrig) {
        if (onCompleteOrig == null) return;
        try {
            Object fakeResObj = buildFakeReadResponse(request);
            if (fakeResObj == null) return;
            RequestDelegate onComplete = new RequestDelegate(onCompleteOrig);
            Runnable runnable = () -> {
                try {
                    if (onComplete.requestDelegate != null) {
                        onComplete.run(fakeResObj, null);
                    }
                } catch (Throwable e) {
                    Logger.e(e);
                }
            };
            DispatchQueue queue = Utilities.getStageQueue();
            if (queue == null) {
                try {
                    queue = MessagesStorage.getMessagesStorage().getStorageQueue();
                } catch (Throwable ignored) {}
            }
            if (queue != null) {
                queue.postRunnable(runnable);
            } else {
                AndroidUtilities.runOnUIThread(runnable);
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private static Object buildFakeReadResponse(Object request) {
        if (request != null && isAffectedHistoryReadRequest(request)) {
            Object history = createFakeAffectedHistory();
            if (history != null) {
                return history;
            }
        }
        TLRPC.TL_messages_affectedMessages fakeRes = new TLRPC.TL_messages_affectedMessages();
        if (fakeRes.getTL_messages_affectedMessages() == null) return null;
        fakeRes.setPts(-1);
        fakeRes.setPtsCount(0);
        return fakeRes.getTL_messages_affectedMessages();
    }

    static boolean isAffectedHistoryReadRequest(Object object) {
        return ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_MENTIONS, "TL_messages_readMentions")
                || ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_REACTIONS, "TL_messages_readReactions")
                || ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_POLL_VOTES, "TL_messages_readPollVotes");
    }

    private static Object createFakeAffectedHistory() {
        try {
            Object instance = ClassLoad.newTlInstance(ClassNames.TL_MESSAGES_AFFECTED_HISTORY);
            if (instance == null) return null;
            setIntFieldSafe(instance, "TLRPC$TL_messages_affectedHistory", "pts", -1);
            setIntFieldSafe(instance, "TLRPC$TL_messages_affectedHistory", "pts_count", 0);
            setIntFieldSafe(instance, "TLRPC$TL_messages_affectedHistory", "offset", 0);
            return instance;
        } catch (Throwable e) {
            Logger.e(e);
            return null;
        }
    }

    private static void setIntFieldSafe(Object obj, String classKey, String rawName, int value) {
        Class<?> cls = obj.getClass();
        String field = Obfuscate.getFieldName(classKey, rawName);
        if (ReflectHelper.findFieldIfExists(cls, field) != null) {
            ReflectHelper.setIntField(obj, field, value);
        } else if (!rawName.equals(field) && ReflectHelper.findFieldIfExists(cls, rawName) != null) {
            ReflectHelper.setIntField(obj, rawName, value);
        }
    }

    public static boolean isTLMessagesReadHistoryRequest(Object object) {
        return ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_HISTORY, "TL_messages_readHistory");
    }

    public static boolean isTLChannelsReadHistoryRequest(Object object) {
        return ClassLoad.isTlInstance(object, ClassNames.TL_CHANNELS_READ_HISTORY, "TL_channels_readHistory");
    }

    public static boolean isReadMessageRequest(Object object) {
        if (object == null) return false;
        boolean privateHide = ConfigManager.hideSeenPrivateChat != null && ConfigManager.hideSeenPrivateChat.isEnable();
        boolean channelHide = ConfigManager.hideSeenChannel != null && ConfigManager.hideSeenChannel.isEnable();
        if (!privateHide && !channelHide) return false;

        boolean readHistory = isTLMessagesReadHistoryRequest(object);
        boolean readDiscussion = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_DISCUSSION, "TL_messages_readDiscussion");
        boolean readMentions = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_MENTIONS, "TL_messages_readMentions");
        boolean readReactions = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_REACTIONS, "TL_messages_readReactions");
        boolean readPollVotes = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_POLL_VOTES, "TL_messages_readPollVotes");
        boolean readSavedHistory = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_SAVED_HISTORY, "TL_messages_readSavedHistory");
        boolean encryptedHistory = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_ENCRYPTED_HISTORY, "TL_messages_readEncryptedHistory");
        boolean readMessageContents = ClassLoad.isTlInstance(object, ClassNames.TL_MESSAGES_READ_MESSAGE_CONTENTS, "TL_messages_readMessageContents");
        boolean channelReadMessageContents = ClassLoad.isTlInstance(object, ClassNames.TL_CHANNELS_READ_MESSAGE_CONTENTS, "TL_channels_readMessageContents");
        boolean channelReadHistory = isTLChannelsReadHistoryRequest(object);

        boolean peerScoped = readHistory || readDiscussion || readMentions
                || readReactions || readPollVotes || readSavedHistory;

        if (!(peerScoped ||
                (privateHide && encryptedHistory) ||
                (privateHide && readMessageContents) ||
                (channelHide && channelReadMessageContents) ||
                (channelHide && channelReadHistory))) {
            return false;
        }

        if (privateHide && channelHide) {
            return true;
        }

        if (peerScoped) {
            boolean isChannelOrGroup;
            if (readSavedHistory) {
                Object parentPeer = readMappedField(object, "TLRPC$TL_messages_readSavedHistory", "parent_peer");
                Object peer = readMappedField(object, "TLRPC$TL_messages_readSavedHistory", "peer");
                isChannelOrGroup = isChannelOrGroupInputPeer(parentPeer) || isChannelOrGroupInputPeer(peer);
            } else {
                String objectName;
                if (readHistory) {
                    objectName = "TLRPC$TL_messages_readHistory";
                } else if (readDiscussion) {
                    objectName = "TLRPC$TL_messages_readDiscussion";
                } else if (readMentions) {
                    objectName = "TLRPC$TL_messages_readMentions";
                } else if (readReactions) {
                    objectName = "TLRPC$TL_messages_readReactions";
                } else {
                    objectName = "TLRPC$TL_messages_readPollVotes";
                }
                Object peer = readMappedField(object, objectName, "peer");
                isChannelOrGroup = isChannelOrGroupInputPeer(peer);
            }
            return shouldHidePeerScopedRead(privateHide, channelHide, isChannelOrGroup);
        }

        return true;
    }

    static boolean shouldHidePeerScopedRead(boolean privateHide, boolean channelHide, boolean isChannelOrGroup) {
        if (privateHide && channelHide) return true;
        if (privateHide) return !isChannelOrGroup;
        if (channelHide) return isChannelOrGroup;
        return false;
    }

    private static Object readMappedField(Object target, String classKey, String rawFieldName) {
        if (target == null) return null;
        Class<?> cls = target.getClass();
        String field = Obfuscate.getFieldName(classKey, rawFieldName);
        if (ReflectHelper.findFieldIfExists(cls, field) == null
                && ReflectHelper.findFieldIfExists(cls, rawFieldName) != null) {
            field = rawFieldName;
        }
        if (ReflectHelper.findFieldIfExists(cls, field) == null) {
            return null;
        }
        return ReflectHelper.getObjectField(target, field);
    }

    static boolean isChannelOrGroupInputPeer(Object rawPeer) {
        if (rawPeer == null) return false;
        long channelId = readLongFieldSafe(rawPeer, "TLRPC$InputPeer", "channel_id");
        long chatId = readLongFieldSafe(rawPeer, "TLRPC$InputPeer", "chat_id");
        return channelId > 0 || chatId > 0;
    }

    private static long readLongFieldSafe(Object target, String classKey, String rawFieldName) {
        Class<?> cls = target.getClass();
        String field = Obfuscate.getFieldName(classKey, rawFieldName);
        if (ReflectHelper.findFieldIfExists(cls, field) != null) {
            return ReflectHelper.getLongField(target, field);
        }
        if (!rawFieldName.equals(field) && ReflectHelper.findFieldIfExists(cls, rawFieldName) != null) {
            return ReflectHelper.getLongField(target, rawFieldName);
        }
        return 0L;
    }

    public static void saveReadHistory(Object object) {
        if (HideSeen.TLChannels_readHistory == null && HideSeen.isTLChannelsReadHistoryRequest(object)) {
            HideSeen.TLChannels_readHistory = object;
        } else if (HideSeen.TLMessages_readHistory == null && HideSeen.isTLMessagesReadHistoryRequest(object)) {
            HideSeen.TLMessages_readHistory = object;
        }
    }

    public static void handleReadAfterSend(Object object) {
        try {
            if (isHideSeenEnabled() && ConfigManager.markReadAfterSend != null && ConfigManager.markReadAfterSend.isEnable()) {
                TLRPC.InputPeer peer = extractPeerFromSendObject(object);

                if (peer != null && peer.getInputPeer() != null) {
                    Long dialogId = getDialogId(peer);
                    if (dialogId != null && dialogId != 0L) {
                        MessagesStorage messagesStorage = MessagesStorage.getMessagesStorage();
                        messagesStorage.getStorageQueue().postRunnable(() ->
                                getDialogMaxMessageId(messagesStorage, dialogId, param -> {
                                    if (param > 0) {
                                        markReadOnServer(param, peer);
                                    }
                                }));
                    }
                }
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    public static void getDialogMaxMessageId(MessagesStorage messagesStorage, long dialog_id, IntCallback callback) {
        messagesStorage.getStorageQueue().postRunnable(() -> {
            int max = queryMaxMid(messagesStorage, "SELECT MAX(mid) FROM messages_v2 WHERE uid = " + dialog_id);
            if (max <= 0) {
                max = queryMaxMid(messagesStorage, "SELECT MAX(mid) FROM messages_topics WHERE uid = " + dialog_id);
            }
            final int resolvedMax = max;
            AndroidUtilities.runOnUIThread(() -> callback.run(resolvedMax));
        });
    }

    private static int queryMaxMid(MessagesStorage messagesStorage, String sql) {
        SQLiteCursor cursor = null;
        try {
            cursor = messagesStorage.getDatabase().queryFinalized(sql, new Object[]{});
            if (cursor != null && cursor.next()) {
                return cursor.intValue(0);
            }
        } catch (Throwable e) {
            Logger.e(e);
        } finally {
            if (cursor != null) {
                try {
                    cursor.dispose();
                } catch (Throwable ignored) {}
            }
        }
        return 0;
    }

    public static void markReadOnServer(int messageId, TLRPC.InputPeer peer) {
        try {
            if (messageId <= 0 || peer == null || peer.getInputPeer() == null) return;
            Object req;
            boolean inputPeerChannel = ClassLoad.isTlInstance(
                    peer.getInputPeer(), ClassNames.TL_INPUT_PEER_CHANNEL, "TL_inputPeerChannel");

            if (inputPeerChannel) {
                TLRPC.TL_channels_readHistory request;
                if (!ClientManager.is(ClientManager.Client.Nagram) || TLChannels_readHistory == null) {
                    request = new TLRPC.TL_channels_readHistory();
                    Object inputChannel = buildInputChannel(peer);
                    if (inputChannel == null) {
                        inputChannel = MessagesController.getInputChannel(peer);
                    }
                    request.setChannel(inputChannel);
                } else {
                    request = new TLRPC.TL_channels_readHistory(TLChannels_readHistory);
                    request.setChannel(MessagesController.getInputChannel(getDialogId(peer)));
                }
                request.setMax_id(messageId);
                req = request.getTL_channels_readHistory();
            } else {
                TLRPC.TL_messages_readHistory request;
                if (!ClientManager.is(ClientManager.Client.Nagram) || TLMessages_readHistory == null) {
                    request = new TLRPC.TL_messages_readHistory();
                } else {
                    request = new TLRPC.TL_messages_readHistory(TLMessages_readHistory);
                }
                request.setPeer(peer);
                request.setMax_id(messageId);
                req = request.getTL_messages_readHistory();
            }

            if (req == null) return;
            markAllowedReadRequest(req);
            Long dialogId = getDialogId(peer);
            if (dialogId != null && dialogId != 0L) {
                LocalReadWatermark.onServerCaughtUp(UserConfig.getSelectedAccount(), dialogId, messageId);
            }
            ConnectionsManager.getConnectionsManager().sendRequest(req, RequestDelegate.run((response, error) -> {
                if (error == null && response != null) {
                    Class<?> affectedCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_AFFECTED);
                    if (affectedCls != null && affectedCls.isInstance(response)) {
                        TLRPC.TL_messages_affectedMessages res = new TLRPC.TL_messages_affectedMessages(response);
                        MessagesController.getMessagesController().processNewDifferenceParams(-1, res.getPts(), -1, res.getPtsCount());
                    }
                }
            }));
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private static Object buildInputChannel(TLRPC.InputPeer peer) {
        try {
            Class<?> icClass = ClassLoad.getClass("org.telegram.tgnet.TLRPC$TL_inputChannel", Utils.classLoader, false);
            if (icClass == null) return null;
            Object ic = ReflectHelper.newInstance(icClass);
            ReflectHelper.setLongField(ic, "channel_id", peer.getChannel_id());
            ReflectHelper.setLongField(ic, "access_hash", ReflectHelper.getLongField(peer.getInputPeer(), "access_hash"));
            return ic;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static TLRPC.InputPeer extractPeerFromSendObject(Object object) {
        if (!ClientManager.isTgnetObfuscated()) {
        String className = object.getClass().getName();
        if (className.contains("TL_messages_sendMessage") ||
                className.contains("TL_messages_sendMedia") ||
                className.contains("TL_messages_sendReaction") ||
                className.contains("TL_messages_sendPaidReaction") ||
                className.contains("TL_messages_sendMultiMedia"))
            return new TLRPC.InputPeer(getPeer(object));
        } else {
            Class<?> objectClass = object.getClass();
            if (objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_MESSAGE))) ||
                    objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_MEDIA))) ||
                    objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_REACTION))) ||
                    objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_PAID_REACTION))) ||
                    objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_MULTI_MEDIA))))
                return new TLRPC.InputPeer(getPeer(object));
        }
        return null;
    }

    private static Object getPeer(Object msg) {
        Class<?> objectClass = msg.getClass();
        String msgName = null;
        if (ClientManager.isTgnetObfuscated()) {
            if (objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_MESSAGE))))
                msgName = "TLRPC$TL_messages_sendMessage";
            if (objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_MEDIA))))
                msgName = "TLRPC$TL_messages_sendMedia";
            if (objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_REACTION))))
                msgName = "TLRPC$TL_messages_sendReaction";
            if (objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_PAID_REACTION))))
                msgName = "TLRPC$TL_messages_sendPaidReaction";
            if (objectClass.equals(ClassLoad.getClass(Obfuscate.getClassName(ClassNames.TL_MESSAGES_SEND_MULTI_MEDIA))))
                msgName = "TLRPC$TL_messages_sendMultiMedia";
            return ReflectHelper.getObjectField(msg, Obfuscate.getFieldName(msgName, "peer"));
        } else {
            return ReflectHelper.getObjectField(msg, "peer");
        }
    }

    public static Long getDialogId(TLRPC.InputPeer peer) {
        if (peer == null || peer.getInputPeer() == null) return 0L;
        long dialogId;
        if (peer.getChat_id() != 0) {
            dialogId = -peer.getChat_id();
        } else if (peer.getChannel_id() != 0) {
            dialogId = -peer.getChannel_id();
        } else {
            dialogId = peer.getUser_id();
        }
        if (dialogId == 0L && peer.getInputPeer().getClass().getSimpleName().contains("Self")) {
            try {
                UserConfig uc = UserConfig.getInstance(UserConfig.getSelectedAccount());
                if (uc != null && uc.get_UserConfig() != null) {
                    Object ucObj = uc.get_UserConfig();
                    String mName = Obfuscate.getMethodName("UserConfig", "getClientUserId");
                    if (ReflectHelper.findMethodExactIfExists(ucObj.getClass(), mName) != null) {
                        return (long) ReflectHelper.callMethod(ucObj, mName);
                    }
                    return uc.getClientUserId();
                }
            } catch (Throwable ignored) {}
        }

        return dialogId;
    }

}
