package com.magiii.televipnext.features.messages;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.SparseArray;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.settings.ui.VaultSheet;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.ActionBarMenuItem;
import com.magiii.televipnext.virtuals.SettingsIconResolver;
import com.magiii.televipnext.virtuals.androidx.LongSparseArray;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.NotificationCenter;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.virtuals.ui.ChatActivity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.magiii.televipnext.xposed.XposedCompat;
import com.magiii.televipnext.xposed.ReflectHelper;

public class ShowDeletedMessages {

    public static final int FLAG_DELETED = 1 << 31;
    private static final int OPTION_LOCAL_DELETE = 99989;
    private static final int OPTION_DELETED_INFO = 99990;
    // Signed byte range (-128..-2) required for Telegram 13.4+ R8 ActionBarMenuItem$Item.id
    private static final int ID_CHAT_MENU_VAULT = -120;
    private static final int RED_DELETE_COLOR = 0xFFFF453A;

    private static volatile long allowDeleteUntilMs = 0L;
    private static final ConcurrentHashMap<Integer, Long> allowedLocalDeleteIds = new ConcurrentHashMap<>();
    private static final Set<Class<?>> HOOKED_HEADER_CLICK_CLASSES =
            Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static volatile Field cachedFragmentArgsBundleField;
    private static volatile boolean fragmentArgsScanned;
    private static boolean hooksInstalled = false;
    private static boolean menuHooksInstalled = false;
    private static boolean chatVaultHeaderHookInstalled = false;
    private static boolean ttlPrunedOnStartup = false;

    private static long lastMenuDialogId = 0L;
    private static long lastMenuChannelId = 0L;
    private static int lastMenuMsgId = 0;
    private static long lastMenuSenderId = 0L;
    private static String lastMenuText = "";
    private static String lastMenuMedia = "";
    private static long lastMenuSentAtSec = 0L;

    public static void allowLocalDeleteFor(long durationMs) {
        long target = System.currentTimeMillis() + Math.max(0L, durationMs);
        if (target > allowDeleteUntilMs) {
            allowDeleteUntilMs = target;
        }
    }

    public static void allowLocalDeleteIds(Collection<?> ids, long durationMs) {
        if (ids == null || ids.isEmpty()) return;
        long now = System.currentTimeMillis();
        long expiry = now + Math.max(0L, durationMs);
        if (allowedLocalDeleteIds.size() > 256) {
            Iterator<Map.Entry<Integer, Long>> it = allowedLocalDeleteIds.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue() < now) {
                    it.remove();
                }
            }
        }
        for (Object item : ids) {
            if (item instanceof Integer) {
                int id = (Integer) item;
                if (id > 0) {
                    allowedLocalDeleteIds.merge(id, expiry, Math::max);
                }
            }
        }
    }

    private static boolean isDeleteAllowedNow() {
        return System.currentTimeMillis() <= allowDeleteUntilMs;
    }

    private static boolean areAllIdsAllowed(List<?> ids) {
        if (ids == null || ids.isEmpty()) return false;
        long now = System.currentTimeMillis();
        boolean sawInt = false;
        for (Object item : ids) {
            if (!(item instanceof Integer)) continue;
            sawInt = true;
            Long exp = allowedLocalDeleteIds.get(item);
            if (exp == null || exp < now) return false;
        }
        return sawInt;
    }

    public static boolean isAnyScopeEnabled() {
        return ConfigManager.isShowDeletedAnyEnabled();
    }

    static boolean shouldSkipStorageDeleteMode(int mode) {
        // Telegram MessagesStorage.markMessagesAsDeletedInternal mode 9 deletes welcome_messages rows
        return mode == 9;
    }

    public static boolean isOutgoingFlags(int flags) {
        return (flags & 2) != 0;
    }

    static boolean isRemoteDialogWipeMode(int isOnlyHistory) {
        return isOnlyHistory == 2;
    }

    static boolean isLocalDialogWipeMode(int isOnlyHistory) {
        return isOnlyHistory == 0 || isOnlyHistory == 1;
    }

    static boolean shouldKeepChannelFlags(boolean broadcast, boolean megagroup, boolean groupsOn, boolean channelsOn) {
        if (groupsOn == channelsOn) return channelsOn;
        return (broadcast && !megagroup) ? channelsOn : groupsOn;
    }

    static boolean shouldKeepNonChannelFlag(Boolean isPrivate, boolean privOn, boolean grpOn) {
        if (!privOn && !grpOn) return false;
        if (isPrivate != null) return isPrivate ? privOn : grpOn;
        return true;
    }

    public static boolean shouldKeepNonChannelUid(long uid, boolean allowPrivate, boolean allowGroups) {
        if (uid > 0L) return allowPrivate;
        if (uid < 0L) return allowGroups;
        return allowPrivate || allowGroups;
    }

    static ArrayList<Integer> extractPositiveIds(List<?> rawIds) {
        ArrayList<Integer> out = new ArrayList<>();
        if (rawIds == null) return out;
        for (Object item : rawIds) {
            if (item instanceof Integer) {
                int id = (Integer) item;
                if (id > 0) out.add(id);
            }
        }
        return out;
    }

    private static boolean isPrivateScopeEnabled() {
        return ConfigManager.showDeletedPrivate != null && ConfigManager.showDeletedPrivate.isEnable();
    }

    private static boolean isGroupsScopeEnabled() {
        return ConfigManager.showDeletedGroups != null && ConfigManager.showDeletedGroups.isEnable();
    }

    private static boolean isChannelsScopeEnabled() {
        return ConfigManager.showDeletedChannels != null && ConfigManager.showDeletedChannels.isEnable();
    }

    private static boolean shouldKeepDialogByScope(MessagesController mc, long dialogId) {
        if (dialogId == 0L || DeletedMessagesConfig.isDialogExcluded(dialogId)) {
            return false;
        }
        if (dialogId > 0L) {
            return isPrivateScopeEnabled();
        }
        return shouldKeepChannelUpdate(mc, -dialogId);
    }

    private static boolean shouldKeepChannelUpdate(MessagesController mc, long channelId) {
        if (DeletedMessagesConfig.isDialogExcluded(-channelId)) {
            return false;
        }
        boolean groupsOn = isGroupsScopeEnabled();
        boolean channelsOn = isChannelsScopeEnabled();
        if (groupsOn == channelsOn) return channelsOn;

        try {
            Object chat = mc != null ? mc.getChat(channelId) : null;
            if (chat != null) {
                boolean broadcast = getMappedBooleanField(chat, "TLRPC$Chat", "broadcast");
                boolean megagroup = getMappedBooleanField(chat, "TLRPC$Chat", "megagroup");
                return shouldKeepChannelFlags(broadcast, megagroup, groupsOn, channelsOn);
            }
        } catch (Throwable ignored) {}
        return channelsOn || groupsOn;
    }

    private static void markInMemoryChannelMessages(MessagesController mc, long channelId, List<Integer> msgIds) {
        if (mc == null || msgIds == null || msgIds.isEmpty()) return;
        try {
            LongSparseArray dialogMessage = mc.getDialogMessage();
            ArrayList<Object> dialogMessages = dialogMessage != null ? dialogMessage.get(-channelId) : null;
            if (dialogMessages != null) {
                for (final Object msgObj : dialogMessages) {
                    TLRPC.Message owner = new MessageObject(msgObj).getMessageOwner();
                    if (owner != null && msgIds.contains(owner.getId())) {
                        owner.setFlags(owner.getFlags() | FLAG_DELETED);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean areAllNonChannelIdsDisallowed(MessagesController mc, List<?> rawIds, boolean privOn, boolean grpOn) {
        if (rawIds == null || rawIds.isEmpty()) return false;
        if (!privOn && !grpOn) return true;
        if (privOn == grpOn) return false;
        boolean sawId = false;
        for (Object item : rawIds) {
            if (!(item instanceof Integer)) continue;
            int id = (Integer) item;
            if (id <= 0) continue;
            sawId = true;
            Boolean isPrivate = classifyNonChannelMessage(mc, id);
            if (isPrivate == null) return false;
            if (isPrivate ? privOn : grpOn) return false;
        }
        return sawId;
    }

    private static Boolean classifyNonChannelMessage(MessagesController mc, int msgId) {
        try {
            SparseArray<Object> dialogMessages = mc != null ? mc.getDialogMessagesByIds() : null;
            Object msgObj = dialogMessages != null ? dialogMessages.get(msgId) : null;
            if (msgObj == null) return null;
            MessageObject mo = new MessageObject(msgObj);
            TLRPC.Message owner = mo.getMessageOwner();
            if (owner == null || owner.get_Message() == null) return null;
            long did = resolveDialogId(mo, owner.get_Message());
            if (did > 0L) return Boolean.TRUE;
            if (did < 0L) return Boolean.FALSE;
            Object peer = getMappedObjectField(owner.get_Message(), "TLRPC$Message", "peer_id");
            if (peer != null) {
                long chatId = getMappedLongField(peer, "TLRPC$Peer", "chat_id");
                if (chatId != 0L) return Boolean.FALSE; // basic group
                long userId = getMappedLongField(peer, "TLRPC$Peer", "user_id");
                if (userId != 0L) return Boolean.TRUE;  // private chat
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean processDeletedMessage(MessagesController messagesController, Object item, boolean updateDeleteChannelMessages, boolean updateDeleteMessages) {
        DeletedMessagesConfig.Snapshot cfg = DeletedMessagesConfig.load();
        if (updateDeleteChannelMessages) {
            TLRPC.TL_updateDeleteChannelMessages channelMessages = new TLRPC.TL_updateDeleteChannelMessages(item);
            long channelId = channelMessages.getChannelID();
            ArrayList<Integer> ids = channelMessages.getMessages();
            if (!shouldKeepChannelUpdate(messagesController, channelId)) {
                allowLocalDeleteIds(ids, 3000L);
                return false;
            }

            MessagesStorage ms = messagesController.getMessagesStorage();
            int account = ms != null ? ms.getCurrentAccount() : UserConfig.getSelectedAccount();
            if (!cfg.ignoreBots && !cfg.ignoreOwnMessages) {
                long nowMs = System.currentTimeMillis();
                if (ids != null) {
                    for (Integer id : ids) {
                        if (id != null && id > 0) {
                            VaultDatabase.putTimestampCache(account, -channelId, id, nowMs, true);
                        }
                    }
                }
                markInMemoryChannelMessages(messagesController, channelId, ids);
                if (ids != null && !ids.isEmpty()) {
                    MessageTimeModifier.refreshVisibleDeletedMessages(account, -channelId, ids);
                }
            }
            MessageStorage.markMessagesDeleted(ms, -channelId, ids);
            return true;
        }

        if (updateDeleteMessages) {
            boolean privOn = isPrivateScopeEnabled();
            boolean grpOn = isGroupsScopeEnabled();
            ArrayList<Integer> messages = new TLRPC.TL_updateDeleteMessages(item).getMessages();
            if (!privOn && !grpOn) {
                allowLocalDeleteIds(messages, 3000L);
                return false;
            }

            if (messages == null || messages.isEmpty()) return true;

            MessagesStorage ms = messagesController.getMessagesStorage();
            int account = ms != null ? ms.getCurrentAccount() : UserConfig.getSelectedAccount();
            SparseArray<Object> dialogMessages = messagesController.getDialogMessagesByIds();
            ArrayList<Integer> keepIds = new ArrayList<>();
            ArrayList<Integer> passIds = new ArrayList<>();
            ArrayList<Integer> immediateRefreshIds = new ArrayList<>();
            long nowMs = System.currentTimeMillis();
            boolean optimisticAllowed = !cfg.ignoreBots && !cfg.ignoreOwnMessages;

            for (int id : messages) {
                Boolean isPrivate = classifyNonChannelMessage(messagesController, id);
                boolean keep = shouldKeepNonChannelFlag(isPrivate, privOn, grpOn);
                Object msgObj = dialogMessages != null ? dialogMessages.get(id) : null;
                long inMemDialogId = 0L;
                boolean verifiedInMem = false;
                if (keep && msgObj != null) {
                    try {
                        MessageObject mo = new MessageObject(msgObj);
                        TLRPC.Message owner = mo.getMessageOwner();
                        if (owner != null && owner.get_Message() != null) {
                            inMemDialogId = resolveDialogId(mo, owner.get_Message());
                            if (inMemDialogId != 0L && cfg.isDialogExcluded(inMemDialogId)) {
                                keep = false;
                            } else if (cfg.ignoreOwnMessages && isOutgoingFlags(owner.getFlags())) {
                                keep = false;
                            } else if (cfg.ignoreBots && isInMemoryMessageFromBot(messagesController, inMemDialogId, owner.get_Message())) {
                                keep = false;
                            } else {
                                verifiedInMem = true;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
                if (keep) {
                    keepIds.add(id);
                    if (optimisticAllowed || verifiedInMem) {
                        VaultDatabase.putTimestampCache(account, inMemDialogId, id, nowMs, false);
                        if (msgObj != null) {
                            TLRPC.Message owner = new MessageObject(msgObj).getMessageOwner();
                            if (owner != null) {
                                owner.setFlags(owner.getFlags() | FLAG_DELETED);
                            }
                        }
                        immediateRefreshIds.add(id);
                    }
                } else {
                    passIds.add(id);
                }
            }

            if (!keepIds.isEmpty()) {
                if (!immediateRefreshIds.isEmpty()) {
                    MessageTimeModifier.refreshVisibleDeletedMessages(account, 0L, immediateRefreshIds);
                }
                MessageStorage.markMessagesDeleted(ms, 0, keepIds, privOn, grpOn);
            }
            if (passIds.isEmpty()) {
                return true;
            }
            allowLocalDeleteIds(passIds, 3000L);
            messages.clear();
            messages.addAll(passIds);
            return false;
        }
        return false;
    }

    private static boolean isInMemoryMessageFromBot(MessagesController mc, long dialogId, Object rawMsg) {
        if (mc == null || rawMsg == null) return false;
        try {
            if (getMappedLongField(rawMsg, "TLRPC$Message", "via_bot_id") != 0L) return true;
            long senderId = resolveSenderId(rawMsg, dialogId);
            if (senderId <= 0L) return false;
            Object user = mc.getUser(senderId);
            return user != null && getMappedBooleanField(user, "TLRPC$User", "bot");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void initProcessUpdateArray() {
        try {
            HMethod.hookMethod(
                    ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER),
                    Obfuscate.getMethodName("MessagesController", "processUpdateArray"),
                    ArgsResolver.merge("processUpdateArray", new Class[]{ArrayList.class, ArrayList.class, ArrayList.class, boolean.class, int.class},
                            new BaseMethodHook() {
                                @Override
                                protected void beforeMethod(MethodHookParam param) {
                                    if (!isAnyScopeEnabled()) return;
                                    try {
                                        if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof ArrayList)) {
                                            return;
                                        }
                                        @SuppressWarnings("unchecked")
                                        ArrayList<Object> updates = (ArrayList<Object>) param.args[0];
                                        if (updates == null || updates.isEmpty()) {
                                            return;
                                        }
                                        MessagesController messagesController = new MessagesController(param.thisObject);
                                        ArrayList<Object> result = new ArrayList<>();

                                        for (Object update : updates) {
                                            if (update == null) {
                                                result.add(null);
                                                continue;
                                            }
                                            boolean updateDeleteChannelMessages = ClassLoad.isTlInstance(
                                                    update, ClassNames.TL_UPDATE_DELETE_CHANNEL_MESSAGES, "TL_updateDeleteChannelMessages");
                                            boolean updateDeleteMessages = ClassLoad.isTlInstance(
                                                    update, ClassNames.TL_UPDATE_DELETE_MESSAGES, "TL_updateDeleteMessages");

                                            if (updateDeleteChannelMessages || updateDeleteMessages) {
                                                if (processDeletedMessage(messagesController, update,
                                                        updateDeleteChannelMessages, updateDeleteMessages)) {
                                                    continue;
                                                }
                                            }

                                            result.add(update);
                                        }

                                        param.args[0] = result;
                                    } catch (Throwable e) {
                                        Logger.e(e);
                                    }
                                }
                            }));
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    public static void init() {
        initMenuHooks();
        if (!MessageTimeModifier.loaded) {
            MessageTimeModifier.init();
        }
        VaultDatabase.warmCacheAsync();
        if (!ttlPrunedOnStartup) {
            ttlPrunedOnStartup = true;
            try {
                final int ttlDays = DeletedMessagesConfig.getTtlDays();
                if (ttlDays > 0) {
                    MessageStorage.getStorage().post(() -> {
                        VaultDatabase db = VaultDatabase.getInstance();
                        if (db != null) db.pruneExpired(ttlDays);
                    });
                }
            } catch (Throwable ignored) {}
        }
        if (hooksInstalled) return;
        hooksInstalled = true;

        try {
            Class<?> msClass = ClassLoad.getClass(ClassNames.MESSAGES_STORAGE);
            if (msClass != null) {
                XposedCompat.hookAllMethods(
                        msClass,
                        Obfuscate.getMethodName("MessagesStorage", "markMessagesAsDeleted"),
                        new BaseMethodHook() {
                            @Override
                            protected void beforeMethod(MethodHookParam param) {
                                if (!isAnyScopeEnabled()) return;
                                if (param.args == null || param.args.length < 5
                                        || !(param.args[0] instanceof Long)
                                        || !(param.args[1] instanceof ArrayList)) {
                                    return;
                                }
                                ArrayList<?> ids = (ArrayList<?>) param.args[1];
                                if (ids.isEmpty() || isDeleteAllowedNow() || areAllIdsAllowed(ids)) return;
                                int mode = (param.args[4] instanceof Integer) ? (Integer) param.args[4] : 0;
                                if (shouldSkipStorageDeleteMode(mode)) return;

                                MessagesStorage ms = new MessagesStorage(param.thisObject);
                                int account = ms.getCurrentAccount();
                                MessagesController mc = MessagesController.getInstance(account);
                                long channelIdOrZero = (Long) param.args[0];

                                if (channelIdOrZero != 0L) {
                                    long channelId = Math.abs(channelIdOrZero);
                                    if (!shouldKeepChannelUpdate(mc, channelId)) {
                                        return;
                                    }
                                    setBlockedStorageDeleteResult(param);
                                    ArrayList<Integer> intIds = extractPositiveIds(ids);
                                    if (!intIds.isEmpty()) {
                                        DeletedMessagesConfig.Snapshot cfg = DeletedMessagesConfig.load();
                                        if (!cfg.ignoreBots && !cfg.ignoreOwnMessages) {
                                            markInMemoryChannelMessages(mc, channelId, intIds);
                                        }
                                        MessageStorage.markMessagesDeleted(ms, -channelId, intIds);
                                    }
                                    return;
                                }

                                boolean privOn = isPrivateScopeEnabled();
                                boolean grpOn = isGroupsScopeEnabled();
                                if (!privOn && !grpOn) {
                                    return;
                                }
                                setBlockedStorageDeleteResult(param);
                                ArrayList<Integer> intIds = extractPositiveIds(ids);
                                if (!intIds.isEmpty()) {
                                    MessageStorage.markMessagesDeleted(ms, 0L, intIds, privOn, grpOn);
                                }
                            }
                        }
                );
                hookMarkMessagesAsDeletedMaxId(msClass);
            }

            HMethod.hookMethod(
                    ClassLoad.getClass(ClassNames.NOTIFICATIONS_CONTROLLER),
                    Obfuscate.getMethodName("NotificationsController", "removeDeletedMessagesFromNotifications"),
                    ArgsResolver.merge("removeDeletedMessagesFromNotifications", new Class[]{ClassLoad.getClass(ClassNames.LONG_SPARES_ARRAY), boolean.class},
                            new BaseMethodHook() {
                                @Override
                                protected void beforeMethod(MethodHookParam param) {
                                    if (isAnyScopeEnabled() && !isDeleteAllowedNow()) {
                                        param.setResult(null);
                                    }
                                }
                            }));

            Class<?> mcClass = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER);
            if (mcClass != null) {
                XposedCompat.hookAllMethods(
                        mcClass,
                        Obfuscate.getMethodName("MessagesController", "deleteMessages"),
                        new BaseMethodHook() {
                            @Override
                            protected void beforeMethod(MethodHookParam param) {
                                if (param.args == null || param.args.length < 6 || !(param.args[0] instanceof ArrayList)) {
                                    return;
                                }
                                ArrayList<?> ids = (ArrayList<?>) param.args[0];
                                if (!ids.isEmpty()) {
                                    allowLocalDeleteIds(ids, 5000L);
                                } else {
                                    allowLocalDeleteFor(1500L);
                                }
                            }
                        }
                );
                hookDeleteDialog7(mcClass);
            }

            Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATION_CENTER);
            String postName = Obfuscate.getMethodName("NotificationCenter", "postNotificationName");
            Class<?>[] overrideSig = ArgsResolver.resolveObject("postNotificationName", null);
            Method postMethod = null;
            if (ncCls != null && postName != null) {
                if (overrideSig != null) {
                    postMethod = ReflectHelper.findMethodExactIfExists(ncCls, postName, (Object[]) overrideSig);
                } else {
                    postMethod = ReflectHelper.findMethodExactIfExists(ncCls, postName, int.class, Object[].class);
                    if (postMethod == null) {
                        postMethod = ReflectHelper.findMethodExactIfExists(ncCls, postName, Object[].class, int.class);
                    }
                }
            }
            final boolean isReversedPostArgs;
            if (postMethod != null) {
                Class<?>[] pt = postMethod.getParameterTypes();
                isReversedPostArgs = pt.length >= 2 && pt[0] == Object[].class && pt[1] == int.class;
            } else if (overrideSig != null) {
                isReversedPostArgs = overrideSig.length >= 2 && overrideSig[0] == Object[].class && overrideSig[1] == int.class;
            } else {
                isReversedPostArgs = false;
            }
            BaseMethodHook postHook = new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!isAnyScopeEnabled() || param.args == null || param.args.length == 0) return;
                    final int id;
                    final Object rawArgs;
                    if (isReversedPostArgs && param.args.length >= 2 && param.args[1] instanceof Integer) {
                        id = (Integer) param.args[1];
                        rawArgs = param.args[0];
                    } else if (param.args[0] instanceof Integer) {
                        id = (Integer) param.args[0];
                        rawArgs = param.args.length > 1 ? param.args[1] : null;
                    } else if (param.args.length >= 2 && param.args[1] instanceof Integer) {
                        id = (Integer) param.args[1];
                        rawArgs = param.args[0];
                    } else {
                        return;
                    }
                    if (id == NotificationCenter.getMessagesDeleted()) {
                        if (isDeleteAllowedNow()) return;
                        Object[] notifArgs = (rawArgs instanceof Object[]) ? (Object[]) rawArgs : null;
                        if (notifArgs != null && notifArgs.length >= 1
                                && notifArgs[0] instanceof ArrayList
                                && areAllIdsAllowed((ArrayList<?>) notifArgs[0])) {
                            return;
                        }
                        int account = NotificationCenter.resolveAccount(param.thisObject);
                        MessagesController mc = MessagesController.getInstance(account);
                        if (notifArgs != null && notifArgs.length >= 2 && notifArgs[1] instanceof Long) {
                            long channelId = (Long) notifArgs[1];
                            if (channelId != 0L) {
                                if (!shouldKeepChannelUpdate(mc, Math.abs(channelId))) {
                                    return;
                                }
                            } else {
                                boolean privOn = isPrivateScopeEnabled();
                                boolean grpOn = isGroupsScopeEnabled();
                                if (!privOn && !grpOn) {
                                    return;
                                }
                                if (notifArgs[0] instanceof ArrayList
                                        && areAllNonChannelIdsDisallowed(mc, (ArrayList<?>) notifArgs[0], privOn, grpOn)) {
                                    return;
                                }
                            }
                        }
                        param.setResult(null);
                    }
                }
            };
            if (postMethod != null) {
                HMethod.hookMethod(postMethod, postHook);
            } else {
                HMethod.hookMethod(
                        ncCls,
                        postName,
                        ArgsResolver.merge("postNotificationName", new Class<?>[]{int.class, Object[].class}, postHook));
            }

            ShowDeletedMessages.initProcessUpdateArray();
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    /**
     * Installs ChatActivity menu hooks so any locally retained FLAG_DELETED message can be removed locally.
     */
    public static void initMenuHooks() {
        if (!MessageTimeModifier.loaded) {
            MessageTimeModifier.init();
        }
        VaultDatabase.warmCacheAsync();
        if (menuHooksInstalled) return;
        menuHooksInstalled = true;

        try {
            Class<?> chatActivityClass = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY);
            if (chatActivityClass == null) return;

            String fillMenuMethod = Obfuscate.getMethodName("ChatActivity", "fillMessageMenu");
            XposedCompat.hookAllMethods(chatActivityClass, fillMenuMethod, new BaseMethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void afterMethod(MethodHookParam param) {
                    try {
                        Object rawMsgObj = extractSelectedMessageObject(param);
                        if (rawMsgObj == null) return;

                        MessageObject messageObject = new MessageObject(rawMsgObj);
                        TLRPC.Message message = messageObject.getMessageOwner();
                        if (message == null || message.get_Message() == null) return;
                        if ((message.getFlags() & FLAG_DELETED) == 0) return;

                        int msgId = message.getId();
                        if (msgId <= 0) return;

                        List<ArrayList<?>> allLists = new ArrayList<>();
                        if (param.args != null) {
                            for (Object arg : param.args) {
                                if (arg instanceof ArrayList) {
                                    allLists.add((ArrayList<?>) arg);
                                }
                            }
                        }
                        if (allLists.size() < 2) return;

                        ArrayList<CharSequence> items = null;
                        ArrayList<Integer> icons = null;
                        ArrayList<Integer> options = null;
                        List<ArrayList<Integer>> intLists = new ArrayList<>();

                        for (ArrayList<?> list : allLists) {
                            Object first = firstNonNull(list);
                            if (first instanceof CharSequence) {
                                if (items == null) items = (ArrayList<CharSequence>) list;
                            } else if (first instanceof Integer) {
                                intLists.add((ArrayList<Integer>) list);
                            }
                        }
                        if (items == null) return;

                        for (ArrayList<Integer> intList : intLists) {
                            if (hasResourceId(intList)) {
                                icons = intList;
                            } else if (options == null) {
                                options = intList;
                            }
                        }
                        if (options == null) {
                            for (ArrayList<Integer> intList : intLists) {
                                if (intList != icons) {
                                    options = intList;
                                    break;
                                }
                            }
                        }
                        if (options == null || options.contains(OPTION_LOCAL_DELETE)) return;

                        lastMenuDialogId = resolveDialogId(messageObject, message.get_Message());
                        lastMenuChannelId = resolveChannelId(message.get_Message());
                        lastMenuMsgId = msgId;
                        lastMenuSenderId = resolveSenderId(message.get_Message(), lastMenuDialogId);
                        lastMenuText = message.getMessage() != null ? message.getMessage() : "";
                        lastMenuMedia = MessageStorage.describeMessageMedia(message.get_Message());
                        lastMenuSentAtSec = message.getDate();

                        if (!options.contains(OPTION_DELETED_INFO)) {
                            items.add(Translator.get(Keys.DeletedMessageInfo));
                            options.add(OPTION_DELETED_INFO);
                            if (icons != null) {
                                icons.add(resolveInfoIconResId(icons));
                            }
                        }

                        String label = Translator.get(Keys.DeleteLocally);
                        SpannableString redLabel = new SpannableString(label);
                        redLabel.setSpan(new ForegroundColorSpan(RED_DELETE_COLOR), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        items.add(redLabel);
                        options.add(OPTION_LOCAL_DELETE);
                        if (icons != null) {
                            icons.add(resolveDeleteIconResId(icons));
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });

            String processOptionMethod = Obfuscate.getMethodName("ChatActivity", "processSelectedOption");
            XposedCompat.hookAllMethods(chatActivityClass, processOptionMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) {
                            return;
                        }
                        int opt = (Integer) param.args[0];
                        if (opt != OPTION_LOCAL_DELETE && opt != OPTION_DELETED_INFO) return;

                        long dialogId = 0L;
                        long channelId = 0L;
                        int msgId = 0;
                        long senderId = 0L;
                        String text = "";
                        String media = "";
                        long sentAtSec = 0L;

                        try {
                            MessageObject selected = new ChatActivity(param.thisObject).getSelectedObject();
                            if (selected != null && selected.getMessageObject() != null) {
                                TLRPC.Message message = selected.getMessageOwner();
                                if (message != null && message.get_Message() != null && message.getId() > 0) {
                                    msgId = message.getId();
                                    dialogId = resolveDialogId(selected, message.get_Message());
                                    channelId = resolveChannelId(message.get_Message());
                                    senderId = resolveSenderId(message.get_Message(), dialogId);
                                    text = message.getMessage() != null ? message.getMessage() : "";
                                    media = MessageStorage.describeMessageMedia(message.get_Message());
                                    sentAtSec = message.getDate();
                                }
                            }
                        } catch (Throwable ignored) {}

                        if (msgId <= 0) {
                            dialogId = lastMenuDialogId;
                            channelId = lastMenuChannelId;
                            msgId = lastMenuMsgId;
                            senderId = lastMenuSenderId;
                            text = lastMenuText;
                            media = lastMenuMedia;
                            sentAtSec = lastMenuSentAtSec;
                        }
                        if (msgId <= 0) return;

                        param.setResult(null);
                        int account = UserConfig.getSelectedAccount();
                        if (opt == OPTION_DELETED_INFO) {
                            Context ctx = Utils.getCurrentActivity();
                            if (ctx == null) ctx = ApplicationLoaderHook.getApplicationContext();
                            if (ctx != null) {
                                DeletedMessageDetailsSheet.show(
                                        ctx, account, dialogId, channelId, msgId,
                                        senderId, text, media, sentAtSec);
                            }
                            return;
                        }

                        MessageStorage.deleteLocalMessage(
                                MessagesStorage.getInstance(account), dialogId, channelId, msgId, null);
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });

            initChatVaultHeaderHook(chatActivityClass);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    /**
     * Ensures the ChatActivity 3-dot overflow menu exposes the centralized Vault shortcut
     * even when only Edit History is enabled (or when native anti-delete is active).
     */
    public static void initChatVaultHeaderHook() {
        try {
            Class<?> chatActivityClass = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY);
            if (chatActivityClass != null) {
                initChatVaultHeaderHook(chatActivityClass);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void hookDeleteDialog7(Class<?> mcClass) {
        if (mcClass == null) return;
        String mapped = Obfuscate.getMethodName("MessagesController", "deleteDialog7");
        Method target = findDeleteDialog7Method(mcClass, mapped);
        if (target == null && !"deleteDialog".equals(mapped)) {
            target = findDeleteDialog7Method(mcClass, "deleteDialog");
        }
        if (target == null) return;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 3
                        || !(param.args[0] instanceof Long)
                        || !(param.args[1] instanceof Integer)
                        || !(param.args[2] instanceof Integer)) {
                    return;
                }
                long dialogId = (Long) param.args[0];
                int isOnlyHistory = (Integer) param.args[1];
                int maxId = (Integer) param.args[2];

                if (isLocalDialogWipeMode(isOnlyHistory)) {
                    allowLocalDeleteFor(4000L);
                    return;
                }
                if (!isRemoteDialogWipeMode(isOnlyHistory)) {
                    return;
                }
                if (!isAnyScopeEnabled() || isDeleteAllowedNow()) {
                    return;
                }
                MessagesController mc = new MessagesController(param.thisObject);
                if (!shouldKeepDialogByScope(mc, dialogId)) {
                    allowLocalDeleteFor(3000L);
                    return;
                }
                param.setResult(null);
                MessageStorage.markDialogMessagesDeletedUpTo(mc.getMessagesStorage(), dialogId, maxId);
            }
        });
    }

    private static Method findDeleteDialog7Method(Class<?> mcClass, String methodName) {
        if (mcClass == null || methodName == null || methodName.isEmpty()) return null;
        for (Method m : mcClass.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || !methodName.equals(m.getName())) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 7
                    && pt[0] == long.class
                    && pt[1] == int.class
                    && pt[2] == int.class
                    && pt[3] == int.class
                    && pt[4] == boolean.class
                    && !pt[5].isPrimitive()
                    && pt[6] == long.class) {
                return m;
            }
        }
        return null;
    }

    private static void setBlockedStorageDeleteResult(BaseMethodHook.MethodHookParam param) {
        if (param.method instanceof Method
                && ((Method) param.method).getReturnType() != void.class
                && ArrayList.class.isAssignableFrom(((Method) param.method).getReturnType())) {
            param.setResult(new ArrayList<>());
        } else {
            param.setResult(null);
        }
    }

    private static void hookMarkMessagesAsDeletedMaxId(Class<?> msClass) {
        if (msClass == null) return;
        String mapped = Obfuscate.getMethodName("MessagesStorage", "markMessagesAsDeletedMaxId");
        Method target = ReflectHelper.findMethodExactIfExists(
                msClass, mapped, long.class, int.class, boolean.class, boolean.class);
        if (target == null && !"markMessagesAsDeleted".equals(mapped)) {
            target = ReflectHelper.findMethodExactIfExists(
                    msClass, "markMessagesAsDeleted", long.class, int.class, boolean.class, boolean.class);
        }
        if (target == null) return;

        final boolean returnsVoid = target.getReturnType() == void.class;
        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!isAnyScopeEnabled() || isDeleteAllowedNow()) return;
                if (param.args == null || param.args.length < 4
                        || !(param.args[0] instanceof Long)
                        || !(param.args[1] instanceof Integer)
                        || !(param.args[2] instanceof Boolean)) {
                    return;
                }
                long dialogId = (Long) param.args[0];
                int maxId = (Integer) param.args[1];
                boolean scheduled = (Boolean) param.args[2];
                if (scheduled || dialogId == 0L) return;

                MessagesStorage ms = new MessagesStorage(param.thisObject);
                MessagesController mc = MessagesController.getInstance(ms.getCurrentAccount());
                if (!shouldKeepDialogByScope(mc, dialogId)) return;

                param.setResult(returnsVoid ? null : new ArrayList<>());
                MessageStorage.markDialogMessagesDeletedUpTo(ms, dialogId, maxId);
            }
        });
    }

    private static void initChatVaultHeaderHook(Class<?> chatActivityClass) {
        if (chatActivityClass == null || chatVaultHeaderHookInstalled) return;
        chatVaultHeaderHookInstalled = true;
        String createViewName = Obfuscate.getMethodName("ChatActivity", "createView");
        Method createViewMethod = ReflectHelper.findMethodInHierarchy(chatActivityClass, createViewName, Context.class);
        if (createViewMethod == null) {
            chatVaultHeaderHookInstalled = false;
            return;
        }

        HMethod.hookMethod(createViewMethod, new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                try {
                    boolean showVault = isAnyScopeEnabled()
                            || (ConfigManager.saveEditsHistory != null && ConfigManager.saveEditsHistory.isEnable());
                    if (!showVault) return;
                    ChatActivity chat = new ChatActivity(param.thisObject);
                    ActionBarMenuItem headerItem = chat.getHeaderItem();
                    if (headerItem.getActionBarMenuItem() != null) {
                        headerItem.lazilyAddSubItem(
                                ID_CHAT_MENU_VAULT,
                                resolveVaultIconResId(),
                                Translator.get(Keys.VaultTitle));
                    }
                    Object actionBar = chat.getActionBar();
                    if (actionBar == null) return;
                    String cbField = Obfuscate.getFieldName("ActionBar", "actionBarMenuOnItemClick");
                    if (ReflectHelper.findFieldIfExists(actionBar.getClass(), cbField) == null) return;
                    Object listener = ReflectHelper.getObjectField(actionBar, cbField);
                    if (listener != null) {
                        hookHeaderMenuClick(listener.getClass());
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private static int resolveVaultIconResId() {
        int id = SettingsIconResolver.resolveDrawableId("msg_archive", "msg_saved", "msg_log", "msg_delete");
        return id != 0 ? id : SettingsIconResolver.getIconSettings();
    }

    private static void hookHeaderMenuClick(Class<?> listenerCls) {
        if (listenerCls == null || !HOOKED_HEADER_CLICK_CLASSES.add(listenerCls)) return;
        String onItemClickName = Obfuscate.getMethodName("ActionBar$ActionBarMenuOnItemClick", "onItemClick");
        Method m = ReflectHelper.findMethodInHierarchy(listenerCls, onItemClickName, int.class);
        if (m == null) {
            HOOKED_HEADER_CLICK_CLASSES.remove(listenerCls);
            return;
        }
        HMethod.hookMethod(m, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) return;
                    if ((Integer) param.args[0] != ID_CHAT_MENU_VAULT) return;
                    Object outerChat = resolveOuterChatActivity(param.thisObject);
                    if (outerChat == null) return;
                    param.setResult(null);

                    long dialogId = extractChatActivityDialogId(outerChat);
                    int account = UserConfig.getSelectedAccount();
                    String title = dialogId != 0L ? MessageStorage.resolvePeerTitleForAccount(account, dialogId) : "";
                    Activity act = Utils.getCurrentActivity();
                    if (act != null && !act.isFinishing()) {
                        VaultSheet.showForChat(act, dialogId, title, outerChat);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
    }

    private static Object resolveOuterChatActivity(Object listener) {
        if (listener == null) return null;
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return null;
        for (Class<?> c = listener.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                if (ft.isPrimitive()) continue;
                if (chatCls.isAssignableFrom(ft) || ft.isAssignableFrom(chatCls)) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(listener);
                        if (chatCls.isInstance(v)) return v;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    public static long extractChatActivityDialogId(Object chatActivity) {
        if (chatActivity == null) return 0L;
        try {
            Method getDialogId = ReflectHelper.findMethodInHierarchy(chatActivity.getClass(), "getDialogId");
            if (getDialogId != null && getDialogId.getReturnType() == long.class) {
                getDialogId.setAccessible(true);
                Object r = getDialogId.invoke(chatActivity);
                if (r instanceof Long && (Long) r != 0L) return (Long) r;
            }
            Field f = ReflectHelper.findFieldIfExists(chatActivity.getClass(), "dialog_id");
            if (f != null && f.getType() == long.class) {
                f.setAccessible(true);
                long v = f.getLong(chatActivity);
                if (v != 0L) return v;
            }

            Field cached = cachedFragmentArgsBundleField;
            if (cached != null) {
                Object bObj = cached.get(chatActivity);
                long did = extractDialogIdFromBundle(bObj);
                if (did != 0L) return did;
            }
            for (Class<?> c = chatActivity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field cand : c.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers()) || cand.getType() != Bundle.class) {
                        continue;
                    }
                    cand.setAccessible(true);
                    Object bObj = cand.get(chatActivity);
                    long did = extractDialogIdFromBundle(bObj);
                    if (did != 0L) {
                        if (!fragmentArgsScanned) {
                            fragmentArgsScanned = true;
                            cachedFragmentArgsBundleField = cand;
                        }
                        return did;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static long extractDialogIdFromBundle(Object bundleObj) {
        if (!(bundleObj instanceof Bundle)) return 0L;
        Bundle b = (Bundle) bundleObj;
        long did = readBundleLong(b, "dialog_id");
        if (did != 0L) return did;
        long uid = readBundleLong(b, "user_id");
        if (uid > 0L) return uid;
        long cid = readBundleLong(b, "chat_id");
        if (cid > 0L) return -cid;
        long encId = readBundleLong(b, "enc_id");
        if (encId != 0L) return 0x4000000000000000L | (encId & 0xFFFFFFFFL);
        return 0L;
    }

    @SuppressWarnings("deprecation")
    private static long readBundleLong(Bundle b, String key) {
        if (b == null || !b.containsKey(key)) return 0L;
        Object v = b.get(key);
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }

    private static Object extractSelectedMessageObject(BaseMethodHook.MethodHookParam param) {
        if (param.args != null && param.args.length > 0 && param.args[0] != null) {
            Class<?> moClass = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT, Utils.classLoader, false);
            if (moClass == null || moClass.isInstance(param.args[0])) {
                return param.args[0];
            }
        }
        try {
            MessageObject selected = new ChatActivity(param.thisObject).getSelectedObject();
            return selected != null ? selected.getMessageObject() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long resolveDialogId(MessageObject messageObject, Object rawMsg) {
        try {
            long did = messageObject.getDialogId();
            if (did != 0L) return did;
        } catch (Throwable ignored) {}
        try {
            Object peerId = getMappedObjectField(rawMsg, "TLRPC$Message", "peer_id");
            if (peerId != null) {
                long cid = getMappedLongField(peerId, "TLRPC$Peer", "channel_id");
                if (cid != 0L) return -cid;
                long gid = getMappedLongField(peerId, "TLRPC$Peer", "chat_id");
                if (gid != 0L) return -gid;
                long uid = getMappedLongField(peerId, "TLRPC$Peer", "user_id");
                if (uid != 0L) return uid;
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    static long resolveChannelId(Object rawMsg) {
        try {
            Object peerId = getMappedObjectField(rawMsg, "TLRPC$Message", "peer_id");
            if (peerId != null) {
                long cid = getMappedLongField(peerId, "TLRPC$Peer", "channel_id");
                if (cid > 0L) return cid;
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static long resolveSenderId(Object rawMsg, long dialogId) {
        try {
            Object fromId = getMappedObjectField(rawMsg, "TLRPC$Message", "from_id");
            if (fromId != null) {
                long uid = getMappedLongField(fromId, "TLRPC$Peer", "user_id");
                if (uid != 0L) return uid;
                long cid = getMappedLongField(fromId, "TLRPC$Peer", "channel_id");
                if (cid != 0L) return -cid;
                long gid = getMappedLongField(fromId, "TLRPC$Peer", "chat_id");
                if (gid != 0L) return -gid;
            }
        } catch (Throwable ignored) {}
        return dialogId > 0L ? dialogId : 0L;
    }

    private static int resolveInfoIconResId(ArrayList<Integer> existingIcons) {
        int id = SettingsIconResolver.resolveDrawableId("msg_info", "msg_log");
        if (id != 0) return id;
        return resolveDeleteIconResId(existingIcons);
    }

    private static int resolveDeleteIconResId(ArrayList<Integer> existingIcons) {
        int id = SettingsIconResolver.resolveDrawableId("msg_delete", "msg_clear");
        if (id != 0) return id;
        if (existingIcons != null) {
            for (Integer iconId : existingIcons) {
                if (iconId != null && iconId >= 0x01000000) return iconId;
            }
        }
        return SettingsIconResolver.getIconSettings();
    }

    private static Object firstNonNull(ArrayList<?> list) {
        for (Object item : list) {
            if (item != null) return item;
        }
        return null;
    }

    private static boolean hasResourceId(ArrayList<Integer> list) {
        for (Integer val : list) {
            if (val != null && val >= 0x01000000) return true;
        }
        return false;
    }

    private static String resolveMappedField(Object obj, String tlClass, String rawField) {
        if (obj == null) return rawField;
        String mapped = Obfuscate.getFieldName(tlClass, rawField);
        if (mapped != null && !mapped.equals(rawField)
                && ReflectHelper.findFieldIfExists(obj.getClass(), mapped) != null) {
            return mapped;
        }
        return rawField;
    }

    private static boolean getMappedBooleanField(Object obj, String tlClass, String rawField) {
        try {
            return ReflectHelper.getBooleanField(obj, resolveMappedField(obj, tlClass, rawField));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object getMappedObjectField(Object obj, String tlClass, String rawField) {
        try {
            return ReflectHelper.getObjectField(obj, resolveMappedField(obj, tlClass, rawField));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long getMappedLongField(Object obj, String tlClass, String rawField) {
        try {
            return ReflectHelper.getLongField(obj, resolveMappedField(obj, tlClass, rawField));
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}