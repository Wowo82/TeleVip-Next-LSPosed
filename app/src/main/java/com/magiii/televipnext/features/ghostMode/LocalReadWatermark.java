package com.magiii.televipnext.features.ghostMode;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.application.AndroidUtilities;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.SQLite.SQLiteCursor;
import com.magiii.televipnext.virtuals.SQLite.SQLiteDatabase;
import com.magiii.televipnext.virtuals.SQLite.SQLitePreparedStatement;
import com.magiii.televipnext.virtuals.messenger.DispatchQueue;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Preserves local read positions ({@code read_inbox_max_id}) and unread counts for dialogs
 * read while Ghost Mode's Hide Seen is active, preventing server sync responses
 * ({@code getDialogs}, {@code getPinnedDialogs}, {@code getPeerDialogs},
 * {@code getChannelDifference}, {@code getFullChannel}) and stale cross-device read updates
 * ({@code TL_updateReadHistoryInbox}, {@code TL_updateReadChannelInbox}) from dragging
 * this client back to an older server read position.
 */
public final class LocalReadWatermark {

    private static final String PREF_KEY_PREFIX = "ghost_local_read_wm_";
    static final int MAX_ENTRIES_PER_ACCOUNT = 1024;
    static final int MAX_VALID_MSG_ID = Integer.MAX_VALUE - 1000;
    private static final int MSG_FLAG_OUT = 2;

    private static final Object LOCK = new Object();
    private static final Map<Integer, Map<Long, WatermarkEntry>> CACHE = new ConcurrentHashMap<>();

    private static volatile boolean loaded = false;
    private static volatile int cachedDialogsNeedReloadId = Integer.MIN_VALUE;

    static final class WatermarkEntry {
        int readMaxId;
        int clearedMentionsAtId;
        int clearedReactionsAtId;
        int clearedPollVotesAtId;
        int lastKnownTopId;
        int cachedServerReadId;
        int cachedReadMaxId;
        int cachedLocallyReadCount = -1;
        long updatedAtMs;

        boolean isEmpty() {
            return readMaxId <= 0
                    && clearedMentionsAtId <= 0
                    && clearedReactionsAtId <= 0
                    && clearedPollVotesAtId <= 0;
        }
    }

    static final class DialogReconcileResult {
        final boolean modified;
        final boolean pruned;
        final int newReadInboxMaxId;
        final int newUnreadCount;
        final int newUnreadMentions;
        final int newUnreadReactions;
        final int newUnreadPollVotes;
        final boolean needsAsyncUnreadRefinement;

        DialogReconcileResult(
                boolean modified,
                boolean pruned,
                int newReadInboxMaxId,
                int newUnreadCount,
                int newUnreadMentions,
                int newUnreadReactions,
                int newUnreadPollVotes,
                boolean needsAsyncUnreadRefinement) {
            this.modified = modified;
            this.pruned = pruned;
            this.newReadInboxMaxId = newReadInboxMaxId;
            this.newUnreadCount = newUnreadCount;
            this.newUnreadMentions = newUnreadMentions;
            this.newUnreadReactions = newUnreadReactions;
            this.newUnreadPollVotes = newUnreadPollVotes;
            this.needsAsyncUnreadRefinement = needsAsyncUnreadRefinement;
        }
    }

    static final class ReadUpdateReconcileResult {
        final boolean modified;
        final boolean pruned;
        final int newMaxId;
        final int newStillUnreadCount;

        ReadUpdateReconcileResult(boolean modified, boolean pruned, int newMaxId, int newStillUnreadCount) {
            this.modified = modified;
            this.pruned = pruned;
            this.newMaxId = newMaxId;
            this.newStillUnreadCount = newStillUnreadCount;
        }
    }

    private LocalReadWatermark() {}

    public static void init() {
        if (loaded) return;
        loaded = true;
        try {
            hookMessagesStoragePutDialogs();
            hookProcessUpdateArray();
            scheduleStartupRepair();
        } catch (Throwable t) {
            loaded = false;
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Pure logic helpers (JVM unit-tested)
    // -------------------------------------------------------------------------

    static boolean isEncryptedDialog(long did) {
        return (did & 0x4000000000000000L) != 0L && (did & 0x8000000000000000L) == 0L;
    }

    static boolean isScopeHidden(long dialogId, boolean privateHide, boolean channelHide) {
        if (dialogId == 0L || isEncryptedDialog(dialogId)) return false;
        return HideSeen.shouldHidePeerScopedRead(privateHide, channelHide, dialogId < 0L);
    }

    static boolean isDialogScopeHidden(long dialogId) {
        boolean privateHide = ConfigManager.hideSeenPrivateChat != null && ConfigManager.hideSeenPrivateChat.isEnable();
        boolean channelHide = ConfigManager.hideSeenChannel != null && ConfigManager.hideSeenChannel.isEnable();
        return isScopeHidden(dialogId, privateHide, channelHide);
    }

    static String serializeEntries(Map<Long, WatermarkEntry> entries) {
        if (entries == null || entries.isEmpty()) return "";
        List<Map.Entry<Long, WatermarkEntry>> valid = new ArrayList<>();
        for (Map.Entry<Long, WatermarkEntry> e : entries.entrySet()) {
            Long did = e.getKey();
            WatermarkEntry wm = e.getValue();
            if (did == null || did == 0L || wm == null || wm.isEmpty()) continue;
            valid.add(e);
        }
        if (valid.isEmpty()) return "";
        if (valid.size() > MAX_ENTRIES_PER_ACCOUNT) {
            valid.sort(Comparator.comparingLong((Map.Entry<Long, WatermarkEntry> e) -> e.getValue().updatedAtMs)
                    .reversed());
            valid = valid.subList(0, MAX_ENTRIES_PER_ACCOUNT);
        }
        StringBuilder sb = new StringBuilder(valid.size() * 32);
        for (Map.Entry<Long, WatermarkEntry> e : valid) {
            WatermarkEntry wm = e.getValue();
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append(':')
                    .append(Math.max(0, wm.readMaxId)).append(':')
                    .append(Math.max(0, wm.clearedMentionsAtId)).append(':')
                    .append(Math.max(0, wm.clearedReactionsAtId)).append(':')
                    .append(Math.max(0, wm.clearedPollVotesAtId)).append(':')
                    .append(Math.max(0, wm.lastKnownTopId)).append(':')
                    .append(Math.max(0L, wm.updatedAtMs));
        }
        return sb.toString();
    }

    static Map<Long, WatermarkEntry> parseEntries(String raw) {
        Map<Long, WatermarkEntry> out = new HashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        String[] rows = raw.split(";");
        for (String row : rows) {
            if (row == null || row.isEmpty()) continue;
            String[] p = row.split(":");
            if (p.length < 2) continue;
            try {
                long did = Long.parseLong(p[0].trim());
                if (did == 0L || isEncryptedDialog(did)) continue;
                WatermarkEntry wm = new WatermarkEntry();
                wm.readMaxId = parseNonNegInt(p, 1);
                wm.clearedMentionsAtId = parseNonNegInt(p, 2);
                wm.clearedReactionsAtId = parseNonNegInt(p, 3);
                wm.clearedPollVotesAtId = parseNonNegInt(p, 4);
                wm.lastKnownTopId = parseNonNegInt(p, 5);
                wm.updatedAtMs = parseNonNegLong(p, 6);
                if (!wm.isEmpty()) {
                    out.put(did, wm);
                }
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    private static int parseNonNegInt(String[] parts, int idx) {
        if (idx >= parts.length) return 0;
        try {
            return Math.max(0, Integer.parseInt(parts[idx].trim()));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static long parseNonNegLong(String[] parts, int idx) {
        if (idx >= parts.length) return 0L;
        try {
            return Math.max(0L, Long.parseLong(parts[idx].trim()));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    static DialogReconcileResult reconcileDialogState(
            WatermarkEntry wm,
            int serverReadId,
            int serverTopId,
            int serverUnread,
            int serverMentions,
            int serverReactions,
            int serverPollVotes,
            boolean allowPrune,
            Boolean topMsgOutgoing,
            int exactNewUnreadFromResponse) {
        if (wm == null) {
            return new DialogReconcileResult(false, false,
                    serverReadId, serverUnread, serverMentions, serverReactions, serverPollVotes, false);
        }
        if (serverTopId > wm.lastKnownTopId) {
            wm.lastKnownTopId = serverTopId;
        }

        int outRead = serverReadId;
        int outUnread = serverUnread;
        int outMentions = serverMentions;
        int outReactions = serverReactions;
        int outPolls = serverPollVotes;
        boolean modified = false;
        boolean pruned = false;
        boolean needsAsync = false;

        if (wm.readMaxId > 0) {
            if (allowPrune && serverReadId >= wm.readMaxId) {
                wm.readMaxId = 0;
                wm.cachedServerReadId = 0;
                wm.cachedReadMaxId = 0;
                wm.cachedLocallyReadCount = -1;
                pruned = true;
            } else if (wm.readMaxId > serverReadId) {
                outRead = wm.readMaxId;
                modified = true;
                if (serverUnread <= 0 || (serverTopId > 0 && serverTopId <= wm.readMaxId)) {
                    if (outUnread != 0) {
                        outUnread = 0;
                        modified = true;
                    }
                } else {
                    int minFloor = Boolean.TRUE.equals(topMsgOutgoing) ? 0 : 1;
                    if (exactNewUnreadFromResponse >= 0) {
                        int exact = Math.min(serverUnread, Math.max(minFloor, exactNewUnreadFromResponse));
                        if (outUnread != exact) {
                            outUnread = exact;
                            modified = true;
                        }
                    } else if (wm.cachedServerReadId == serverReadId
                            && wm.cachedReadMaxId == wm.readMaxId
                            && wm.cachedLocallyReadCount >= 0) {
                        int exact = Math.min(serverUnread, Math.max(minFloor, serverUnread - wm.cachedLocallyReadCount));
                        if (outUnread != exact) {
                            outUnread = exact;
                            modified = true;
                        }
                    } else if (serverTopId > wm.readMaxId) {
                        long diff = (long) serverTopId - (long) wm.readMaxId;
                        int upper = diff > Integer.MAX_VALUE ? serverUnread : (int) diff;
                        int est = Math.min(serverUnread, Math.max(minFloor, upper));
                        if (outUnread != est) {
                            outUnread = est;
                            modified = true;
                        }
                        needsAsync = true;
                    }
                }
            }
        }

        if (wm.clearedMentionsAtId > 0) {
            if (allowPrune && serverMentions <= 0 && serverReadId >= wm.clearedMentionsAtId) {
                wm.clearedMentionsAtId = 0;
                pruned = true;
            } else if (serverMentions > 0 && serverTopId > 0 && serverTopId <= wm.clearedMentionsAtId) {
                outMentions = 0;
                modified = true;
            }
        }
        if (wm.clearedReactionsAtId > 0) {
            if (allowPrune && serverReactions <= 0 && serverReadId >= wm.clearedReactionsAtId) {
                wm.clearedReactionsAtId = 0;
                pruned = true;
            } else if (serverReactions > 0 && serverTopId > 0 && serverTopId <= wm.clearedReactionsAtId) {
                outReactions = 0;
                modified = true;
            }
        }
        if (wm.clearedPollVotesAtId > 0) {
            if (allowPrune && serverPollVotes <= 0 && serverReadId >= wm.clearedPollVotesAtId) {
                wm.clearedPollVotesAtId = 0;
                pruned = true;
            } else if (serverPollVotes > 0 && serverTopId > 0 && serverTopId <= wm.clearedPollVotesAtId) {
                outPolls = 0;
                modified = true;
            }
        }

        return new DialogReconcileResult(
                modified, pruned, outRead, outUnread, outMentions, outReactions, outPolls, needsAsync);
    }

    static ReadUpdateReconcileResult reconcileReadUpdate(
            WatermarkEntry wm,
            int updateMaxId,
            int updateStillUnread,
            int currentLocalUnread) {
        if (wm == null || wm.readMaxId <= 0) {
            return new ReadUpdateReconcileResult(false, false, updateMaxId, updateStillUnread);
        }
        // Strictly greater means another device genuinely read past our local watermark.
        // Equality can come from our own patched dialog feeding reloadDialogsReadValue/loadFullChat.
        if (updateMaxId > wm.readMaxId) {
            wm.readMaxId = 0;
            wm.cachedServerReadId = 0;
            wm.cachedReadMaxId = 0;
            wm.cachedLocallyReadCount = -1;
            return new ReadUpdateReconcileResult(false, true, updateMaxId, updateStillUnread);
        }
        if (updateMaxId < wm.readMaxId) {
            int newStill = updateStillUnread;
            if (updateStillUnread > 0) {
                if (currentLocalUnread >= 0) {
                    newStill = Math.min(updateStillUnread, currentLocalUnread);
                } else if (wm.lastKnownTopId > 0 && wm.lastKnownTopId <= wm.readMaxId) {
                    newStill = 0;
                } else if (wm.cachedServerReadId == updateMaxId
                        && wm.cachedReadMaxId == wm.readMaxId
                        && wm.cachedLocallyReadCount >= 0) {
                    newStill = Math.max(0, updateStillUnread - wm.cachedLocallyReadCount);
                }
            }
            return new ReadUpdateReconcileResult(true, false, wm.readMaxId, newStill);
        }
        return new ReadUpdateReconcileResult(false, false, updateMaxId, updateStillUnread);
    }

    // -------------------------------------------------------------------------
    // Storage management
    // -------------------------------------------------------------------------

    static void recordLocalRead(int account, long dialogId, int maxId) {
        if (dialogId == 0L || isEncryptedDialog(dialogId) || maxId <= 0 || maxId >= MAX_VALID_MSG_ID) {
            return;
        }
        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            WatermarkEntry wm = map.get(dialogId);
            if (wm == null) {
                wm = new WatermarkEntry();
                map.put(dialogId, wm);
            }
            boolean changed = false;
            if (maxId > wm.readMaxId) {
                wm.readMaxId = maxId;
                wm.cachedLocallyReadCount = -1;
                changed = true;
            }
            if (maxId > wm.lastKnownTopId) {
                wm.lastKnownTopId = maxId;
            }
            if (changed) {
                wm.updatedAtMs = System.currentTimeMillis();
                trimAndSaveLocked(account, map);
            }
        }
    }

    static void recordClearedSubCounter(int account, long dialogId, int atMsgId, int kind) {
        if (dialogId == 0L || isEncryptedDialog(dialogId) || atMsgId <= 0 || atMsgId >= MAX_VALID_MSG_ID) {
            return;
        }
        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            WatermarkEntry wm = map.get(dialogId);
            if (wm == null) {
                wm = new WatermarkEntry();
                map.put(dialogId, wm);
            }
            boolean changed = false;
            if (kind == 1 && atMsgId > wm.clearedMentionsAtId) {
                wm.clearedMentionsAtId = atMsgId;
                changed = true;
            } else if (kind == 2 && atMsgId > wm.clearedReactionsAtId) {
                wm.clearedReactionsAtId = atMsgId;
                changed = true;
            } else if (kind == 3 && atMsgId > wm.clearedPollVotesAtId) {
                wm.clearedPollVotesAtId = atMsgId;
                changed = true;
            }
            if (changed) {
                wm.updatedAtMs = System.currentTimeMillis();
                trimAndSaveLocked(account, map);
            }
        }
    }

    public static void onServerCaughtUp(int account, long dialogId, int serverMaxId) {
        if (dialogId == 0L || serverMaxId <= 0) return;
        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            WatermarkEntry wm = map.get(dialogId);
            if (wm == null) return;
            boolean changed = false;
            if (wm.readMaxId > 0 && serverMaxId >= wm.readMaxId) {
                wm.readMaxId = 0;
                wm.cachedServerReadId = 0;
                wm.cachedReadMaxId = 0;
                wm.cachedLocallyReadCount = -1;
                changed = true;
            }
            if (wm.isEmpty()) {
                map.remove(dialogId);
                changed = true;
            }
            if (changed) {
                trimAndSaveLocked(account, map);
            }
        }
    }

    public static void removeWatermark(int account, long dialogId) {
        if (dialogId == 0L) return;
        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            if (map.remove(dialogId) != null) {
                trimAndSaveLocked(account, map);
            }
        }
    }

    static WatermarkEntry getWatermarkSnapshot(int account, long dialogId) {
        synchronized (LOCK) {
            return getAccountMapLocked(account).get(dialogId);
        }
    }

    static void clearCacheForTest() {
        synchronized (LOCK) {
            CACHE.clear();
        }
    }

    private static Map<Long, WatermarkEntry> getAccountMapLocked(int account) {
        Map<Long, WatermarkEntry> map = CACHE.get(account);
        if (map != null) return map;
        String raw = ConfigPreferences.isInitialized()
                ? ConfigPreferences.getString(PREF_KEY_PREFIX + account)
                : "";
        map = parseEntries(raw);
        CACHE.put(account, map);
        return map;
    }

    private static void trimAndSaveLocked(int account, Map<Long, WatermarkEntry> map) {
        if (map.size() > MAX_ENTRIES_PER_ACCOUNT) {
            List<Map.Entry<Long, WatermarkEntry>> list = new ArrayList<>(map.entrySet());
            list.sort(Comparator.comparingLong((Map.Entry<Long, WatermarkEntry> e) -> e.getValue().updatedAtMs));
            int toRemove = map.size() - MAX_ENTRIES_PER_ACCOUNT;
            for (int i = 0; i < toRemove && i < list.size(); i++) {
                map.remove(list.get(i).getKey());
            }
        }
        if (ConfigPreferences.isInitialized()) {
            ConfigPreferences.putString(PREF_KEY_PREFIX + account, serializeEntries(map));
        }
    }

    // -------------------------------------------------------------------------
    // Outbound RPC interception (called from GhostMode)
    // -------------------------------------------------------------------------

    static void recordBlockedReadRequest(Object connectionsManagerObj, Object request) {
        if (request == null) return;
        try {
            int account = resolveAccount(connectionsManagerObj);
            if (HideSeen.isTLMessagesReadHistoryRequest(request)) {
                Object peer = readMappedObject(request, "TLRPC$TL_messages_readHistory", "peer");
                long did = extractInputPeerDialogId(peer);
                int maxId = readMappedInt(request, "TLRPC$TL_messages_readHistory", "max_id");
                recordReadOrResolveTop(account, did, maxId);
                return;
            }
            if (HideSeen.isTLChannelsReadHistoryRequest(request)) {
                Object ch = readMappedObject(request, "TLRPC$TL_channels_readHistory", "channel");
                long chId = readMappedLong(ch, "TLRPC$InputChannel", "channel_id");
                long did = chId > 0L ? -chId : 0L;
                int maxId = readMappedInt(request, "TLRPC$TL_channels_readHistory", "max_id");
                recordReadOrResolveTop(account, did, maxId);
                return;
            }
            int subKind = 0;
            String classKey = null;
            if (ClassLoad.isTlInstance(request, ClassNames.TL_MESSAGES_READ_MENTIONS, "TL_messages_readMentions")) {
                subKind = 1;
                classKey = "TLRPC$TL_messages_readMentions";
            } else if (ClassLoad.isTlInstance(request, ClassNames.TL_MESSAGES_READ_REACTIONS, "TL_messages_readReactions")) {
                subKind = 2;
                classKey = "TLRPC$TL_messages_readReactions";
            } else if (ClassLoad.isTlInstance(request, ClassNames.TL_MESSAGES_READ_POLL_VOTES, "TL_messages_readPollVotes")) {
                subKind = 3;
                classKey = "TLRPC$TL_messages_readPollVotes";
            }
            if (subKind != 0) {
                Object peer = readMappedObject(request, classKey, "peer");
                long did = extractInputPeerDialogId(peer);
                if (did != 0L && !isEncryptedDialog(did)) {
                    final int finalKind = subKind;
                    int knownTop = getInMemoryDialogTopMessage(account, did);
                    if (knownTop > 0) {
                        recordClearedSubCounter(account, did, knownTop, finalKind);
                    } else {
                        resolveMaxMidAsync(account, did, maxMid -> {
                            if (maxMid > 0) {
                                recordClearedSubCounter(account, did, maxMid, finalKind);
                            }
                        });
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void recordReadOrResolveTop(int account, long did, int maxId) {
        if (did == 0L || isEncryptedDialog(did)) return;
        if (maxId > 0 && maxId < MAX_VALID_MSG_ID) {
            recordLocalRead(account, did, maxId);
            return;
        }
        int inMemTop = getInMemoryDialogTopMessage(account, did);
        if (inMemTop > 0 && inMemTop < MAX_VALID_MSG_ID) {
            recordLocalRead(account, did, inMemTop);
            return;
        }
        resolveMaxMidAsync(account, did, resolved -> {
            if (resolved > 0 && resolved < MAX_VALID_MSG_ID) {
                recordLocalRead(account, did, resolved);
            }
        });
    }

    static void onAllowedOutgoingRequest(Object connectionsManagerObj, Object[] args) {
        if (args == null || args.length == 0 || args[0] == null) return;
        try {
            Object req = args[0];
            int account = resolveAccount(connectionsManagerObj);

            // Cleanup watermarks when user deletes history or leaves channel
            if (ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_DELETE_HISTORY, "TL_messages_deleteHistory")) {
                Object peer = readMappedObject(req, "TLRPC$TL_messages_deleteHistory", "peer");
                long did = extractInputPeerDialogId(peer);
                if (did != 0L) removeWatermark(account, did);
                return;
            }
            if (ClassLoad.isTlInstance(req, ClassNames.TL_CHANNELS_LEAVE_CHANNEL, "TL_channels_leaveChannel")) {
                Object ch = readMappedObject(req, "TLRPC$TL_channels_leaveChannel", "channel");
                long chId = readMappedLong(ch, "TLRPC$InputChannel", "channel_id");
                if (chId > 0L) removeWatermark(account, -chId);
                return;
            }

            if (!HideSeen.isHideSeenEnabled() || args.length < 2 || args[1] == null) {
                return;
            }
            if (!isDialogSyncRequest(req)) {
                return;
            }
            Object wrapped = wrapSyncDelegate(args[1], account);
            if (wrapped != null) {
                args[1] = wrapped;
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isDialogSyncRequest(Object req) {
        return ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_GET_DIALOGS, "TL_messages_getDialogs")
                || ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_GET_PINNED_DIALOGS, "TL_messages_getPinnedDialogs")
                || ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_GET_PEER_DIALOGS, "TL_messages_getPeerDialogs")
                || ClassLoad.isTlInstance(req, ClassNames.TL_UPDATES_GET_CHANNEL_DIFFERENCE, "TL_updates_getChannelDifference")
                || ClassLoad.isTlInstance(req, ClassNames.TL_CHANNELS_GET_FULL_CHANNEL, "TL_channels_getFullChannel");
    }

    private static Object wrapSyncDelegate(Object origDelegate, int account) {
        Class<?> delegateIface = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
        if (delegateIface == null || !delegateIface.isInterface() || !delegateIface.isInstance(origDelegate)) {
            return null;
        }
        String runName = Obfuscate.getMethodName("RequestDelegate", "run");
        return Proxy.newProxyInstance(
                delegateIface.getClassLoader(),
                new Class<?>[]{delegateIface},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return method.invoke(origDelegate, args);
                    }
                    if (args != null && args.length == 2
                            && (runName == null || runName.equals(method.getName()))) {
                        if (args[0] != null && args[1] == null && HideSeen.isHideSeenEnabled()) {
                            try {
                                applyToSyncResponse(account, args[0]);
                            } catch (Throwable t) {
                                Logger.e(t);
                            }
                        }
                    }
                    return method.invoke(origDelegate, args);
                });
    }

    // -------------------------------------------------------------------------
    // Inbound sync response reconciliation
    // -------------------------------------------------------------------------

    private static void applyToSyncResponse(int account, Object response) {
        if (response == null) return;

        // 1. TLRPC$messages_Dialogs (TL_messages_dialogs / TL_messages_dialogsSlice)
        Class<?> dlgsCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_DIALOGS, Utils.classLoader, false);
        if (dlgsCls != null && dlgsCls.isInstance(response)) {
            Object dlgsObj = readMappedObject(response, "TLRPC$messages_Dialogs", "dialogs");
            Object msgsObj = readMappedObject(response, "TLRPC$messages_Dialogs", "messages");
            if (dlgsObj instanceof List<?>) {
                reconcileDialogList(account, (List<?>) dlgsObj, msgsObj instanceof List<?> ? (List<?>) msgsObj : null, true, false);
            }
            return;
        }

        // 2. TLRPC$TL_messages_peerDialogs (getPinnedDialogs & getPeerDialogs)
        if (ClassLoad.isTlInstance(response, ClassNames.TL_MESSAGES_PEER_DIALOGS, "TL_messages_peerDialogs")) {
            Object dlgsObj = readMappedObject(response, "TLRPC$TL_messages_peerDialogs", "dialogs");
            Object msgsObj = readMappedObject(response, "TLRPC$TL_messages_peerDialogs", "messages");
            if (dlgsObj instanceof List<?>) {
                reconcileDialogList(account, (List<?>) dlgsObj, msgsObj instanceof List<?> ? (List<?>) msgsObj : null, true, false);
            }
            return;
        }

        // 3. TLRPC$TL_updates_channelDifferenceTooLong (getChannelDifference)
        if (ClassLoad.isTlInstance(response, ClassNames.TL_UPDATES_CHANNEL_DIFFERENCE_TOO_LONG, "TL_updates_channelDifferenceTooLong")) {
            Object dialog = readMappedObject(response, "TLRPC$updates_ChannelDifference", "dialog");
            Object msgsObj = readMappedObject(response, "TLRPC$updates_ChannelDifference", "messages");
            if (dialog != null) {
                List<Object> single = new ArrayList<>(1);
                single.add(dialog);
                reconcileDialogList(account, single, msgsObj instanceof List<?> ? (List<?>) msgsObj : null, true, true);
            }
            return;
        }

        // 4. TLRPC$TL_messages_chatFull (getFullChannel)
        if (ClassLoad.isTlInstance(response, ClassNames.TL_MESSAGES_CHAT_FULL, "TL_messages_chatFull")) {
            Object fullChat = readMappedObject(response, "TLRPC$TL_messages_chatFull", "full_chat");
            if (fullChat != null) {
                reconcileChatFull(account, fullChat);
            }
        }
    }

    private static void reconcileDialogList(
            int account,
            List<?> dialogs,
            List<?> messages,
            boolean allowPrune,
            boolean fullRecentMessagesInResponse) {
        if (dialogs == null || dialogs.isEmpty()) return;

        Map<Long, List<Object>> msgsByDialog = null;
        if (messages != null && !messages.isEmpty()) {
            msgsByDialog = indexMessagesByDialog(messages);
        }

        List<AsyncUnreadJob> asyncJobs = null;
        boolean needSave = false;

        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            if (map.isEmpty()) return;

            for (Object d : dialogs) {
                if (d == null || isFolderDialog(d)) continue;
                long did = extractDialogId(d);
                if (!isDialogScopeHidden(did)) continue;
                WatermarkEntry wm = map.get(did);
                if (wm == null || wm.isEmpty()) continue;

                int serverReadId = readMappedInt(d, "TLRPC$Dialog", "read_inbox_max_id");
                int serverTopId = readMappedInt(d, "TLRPC$Dialog", "top_message");
                int serverUnread = readMappedInt(d, "TLRPC$Dialog", "unread_count");
                int serverMentions = readMappedInt(d, "TLRPC$Dialog", "unread_mentions_count");
                int serverReactions = readMappedInt(d, "TLRPC$Dialog", "unread_reactions_count");
                int serverPolls = readMappedIntIfExists(d, "TLRPC$Dialog", "unread_poll_votes_count");

                Boolean topOutgoing = null;
                int exactNewFromResp = -1;
                if (msgsByDialog != null && serverTopId > wm.readMaxId && wm.readMaxId > serverReadId) {
                    List<Object> dlgMsgs = msgsByDialog.get(did);
                    if (dlgMsgs != null && !dlgMsgs.isEmpty()) {
                        topOutgoing = findTopMessageOutgoing(dlgMsgs, serverTopId);
                        if (fullRecentMessagesInResponse) {
                            exactNewFromResp = countIncomingAfterWatermarkIfCovered(dlgMsgs, wm.readMaxId);
                        }
                    }
                }

                DialogReconcileResult res = reconcileDialogState(
                        wm, serverReadId, serverTopId, serverUnread,
                        serverMentions, serverReactions, serverPolls,
                        allowPrune, topOutgoing, exactNewFromResp);

                if (res.modified) {
                    if (res.newReadInboxMaxId != serverReadId) {
                        writeMappedInt(d, "TLRPC$Dialog", "read_inbox_max_id", res.newReadInboxMaxId);
                    }
                    if (res.newUnreadCount != serverUnread) {
                        writeMappedInt(d, "TLRPC$Dialog", "unread_count", res.newUnreadCount);
                    }
                    if (res.newUnreadMentions != serverMentions) {
                        writeMappedInt(d, "TLRPC$Dialog", "unread_mentions_count", res.newUnreadMentions);
                    }
                    if (res.newUnreadReactions != serverReactions) {
                        writeMappedInt(d, "TLRPC$Dialog", "unread_reactions_count", res.newUnreadReactions);
                    }
                    if (res.newUnreadPollVotes != serverPolls) {
                        writeMappedIntIfExists(d, "TLRPC$Dialog", "unread_poll_votes_count", res.newUnreadPollVotes);
                    }
                }
                if (res.pruned) {
                    if (wm.isEmpty()) {
                        map.remove(did);
                    }
                    needSave = true;
                }
                if (res.needsAsyncUnreadRefinement) {
                    if (asyncJobs == null) asyncJobs = new ArrayList<>();
                    asyncJobs.add(new AsyncUnreadJob(
                            did, serverReadId, wm.readMaxId, serverUnread,
                            res.newUnreadCount, Boolean.TRUE.equals(topOutgoing)));
                }
            }

            if (needSave) {
                trimAndSaveLocked(account, map);
            }
        }

        if (asyncJobs != null) {
            scheduleAsyncUnreadRefinements(account, asyncJobs);
        }
    }

    private static void reconcileChatFull(int account, Object fullChat) {
        long chatId = readMappedLong(fullChat, "TLRPC$ChatFull", "id");
        if (chatId <= 0L) return;
        long did = -chatId;
        if (!isDialogScopeHidden(did)) return;

        int serverReadId = readMappedInt(fullChat, "TLRPC$ChatFull", "read_inbox_max_id");
        int serverUnread = readMappedInt(fullChat, "TLRPC$ChatFull", "unread_count");

        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            WatermarkEntry wm = map.get(did);
            if (wm == null || wm.readMaxId <= 0) return;

            if (serverReadId >= wm.readMaxId) {
                wm.readMaxId = 0;
                wm.cachedServerReadId = 0;
                wm.cachedReadMaxId = 0;
                wm.cachedLocallyReadCount = -1;
                if (wm.isEmpty()) map.remove(did);
                trimAndSaveLocked(account, map);
                return;
            }

            writeMappedInt(fullChat, "TLRPC$ChatFull", "read_inbox_max_id", wm.readMaxId);
            if (serverUnread > 0) {
                int knownTop = getInMemoryDialogTopMessage(account, did);
                if (knownTop <= 0) knownTop = wm.lastKnownTopId;
                if (knownTop > 0 && knownTop <= wm.readMaxId) {
                    writeMappedInt(fullChat, "TLRPC$ChatFull", "unread_count", 0);
                } else if (wm.cachedServerReadId == serverReadId
                        && wm.cachedReadMaxId == wm.readMaxId
                        && wm.cachedLocallyReadCount >= 0) {
                    int exact = Math.max(0, serverUnread - wm.cachedLocallyReadCount);
                    writeMappedInt(fullChat, "TLRPC$ChatFull", "unread_count", exact);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // MessagesStorage#putDialogsInternal & MessagesController#processUpdateArray hooks
    // -------------------------------------------------------------------------

    private static void hookMessagesStoragePutDialogs() {
        Class<?> msCls = ClassLoad.getClass(ClassNames.MESSAGES_STORAGE, Utils.classLoader, false);
        Class<?> tlDlgsCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_DIALOGS, Utils.classLoader, false);
        if (msCls == null || tlDlgsCls == null) return;
        String putName = Obfuscate.getMethodName("MessagesStorage", "putDialogsInternal");
        if (putName == null) return;

        for (Method m : msCls.getDeclaredMethods()) {
            if (!putName.equals(m.getName()) || Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) {
                continue;
            }
            Class<?>[] pt = m.getParameterTypes();
            int dlgIdx = -1;
            for (int i = 0; i < pt.length; i++) {
                if (pt[i] == tlDlgsCls) {
                    dlgIdx = i;
                    break;
                }
            }
            if (dlgIdx < 0) continue;
            final int finalDlgIdx = dlgIdx;
            HMethod.hookMethod(m, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!HideSeen.isHideSeenEnabled() || param.args == null || param.args.length <= finalDlgIdx) {
                        return;
                    }
                    Object tlDialogs = param.args[finalDlgIdx];
                    if (tlDialogs == null) return;
                    try {
                        int account = resolveAccount(param.thisObject);
                        Object dlgsObj = readMappedObject(tlDialogs, "TLRPC$messages_Dialogs", "dialogs");
                        Object msgsObj = readMappedObject(tlDialogs, "TLRPC$messages_Dialogs", "messages");
                        if (dlgsObj instanceof List<?>) {
                            // Never prune on storage put (objects may already have been patched by RequestDelegate)
                            reconcileDialogList(account, (List<?>) dlgsObj,
                                    msgsObj instanceof List<?> ? (List<?>) msgsObj : null, false, false);
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });
        }
    }

    private static void hookProcessUpdateArray() {
        Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
        if (mcCls == null) return;
        String methodName = Obfuscate.getMethodName("MessagesController", "processUpdateArray");
        if (methodName == null) return;
        HMethod.hookMethod(
                mcCls,
                methodName,
                ArgsResolver.merge("processUpdateArray",
                        new Class[]{ArrayList.class, ArrayList.class, ArrayList.class, boolean.class, int.class},
                        new BaseMethodHook() {
                            @Override
                            protected void beforeMethod(MethodHookParam param) {
                                if (!HideSeen.isHideSeenEnabled() || param.args == null || param.args.length == 0) {
                                    return;
                                }
                                Object updatesObj = param.args[0];
                                if (!(updatesObj instanceof List<?>)) return;
                                List<?> updates = (List<?>) updatesObj;
                                if (updates.isEmpty()) return;
                                try {
                                    int account = resolveAccount(param.thisObject);
                                    reconcileIncomingReadUpdates(account, param.thisObject, updates);
                                } catch (Throwable t) {
                                    Logger.e(t);
                                }
                            }
                        }));
    }

    private static void reconcileIncomingReadUpdates(int account, Object mcObj, List<?> updates) {
        boolean needSave = false;
        synchronized (LOCK) {
            Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
            if (map.isEmpty()) return;

            for (Object u : updates) {
                if (u == null) continue;
                boolean isCh = ClassLoad.isTlInstance(u, ClassNames.TL_UPDATE_READ_CHANNEL_INBOX, "TL_updateReadChannelInbox");
                boolean isHist = !isCh && ClassLoad.isTlInstance(u, ClassNames.TL_UPDATE_READ_HISTORY_INBOX, "TL_updateReadHistoryInbox");
                if (!isCh && !isHist) continue;

                long did;
                String clsKey;
                if (isCh) {
                    clsKey = "TL_update$TL_updateReadChannelInbox";
                    long chId = readMappedLong(u, clsKey, "channel_id");
                    did = chId > 0L ? -chId : 0L;
                } else {
                    clsKey = "TL_update$TL_updateReadHistoryInbox";
                    Object peer = readMappedObject(u, clsKey, "peer");
                    did = extractPeerDialogId(peer);
                }
                if (!isDialogScopeHidden(did)) continue;
                WatermarkEntry wm = map.get(did);
                if (wm == null || wm.readMaxId <= 0) continue;

                int updMaxId = readMappedInt(u, clsKey, "max_id");
                int updStill = readMappedIntIfExists(u, clsKey, "still_unread_count");
                int localUnread = getInMemoryDialogUnreadCount(mcObj, did);

                ReadUpdateReconcileResult res = reconcileReadUpdate(wm, updMaxId, updStill, localUnread);
                if (res.modified) {
                    writeMappedInt(u, clsKey, "max_id", res.newMaxId);
                    if (res.newStillUnreadCount != updStill) {
                        writeMappedIntIfExists(u, clsKey, "still_unread_count", res.newStillUnreadCount);
                    }
                }
                if (res.pruned) {
                    if (wm.isEmpty()) map.remove(did);
                    needSave = true;
                }
            }

            if (needSave) {
                trimAndSaveLocked(account, map);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Async SQLite refinement & startup repair (always runs on storageQueue)
    // -------------------------------------------------------------------------

    private static final class AsyncUnreadJob {
        final long dialogId;
        final int serverReadId;
        final int localReadMaxId;
        final int serverUnread;
        final int estimatedUnread;
        final boolean topMsgOutgoing;

        AsyncUnreadJob(
                long dialogId,
                int serverReadId,
                int localReadMaxId,
                int serverUnread,
                int estimatedUnread,
                boolean topMsgOutgoing) {
            this.dialogId = dialogId;
            this.serverReadId = serverReadId;
            this.localReadMaxId = localReadMaxId;
            this.serverUnread = serverUnread;
            this.estimatedUnread = estimatedUnread;
            this.topMsgOutgoing = topMsgOutgoing;
        }
    }

    private static void scheduleAsyncUnreadRefinements(int account, List<AsyncUnreadJob> jobs) {
        if (jobs == null || jobs.isEmpty()) return;
        try {
            MessagesStorage ms = MessagesStorage.getInstance(account);
            if (ms == null) return;
            DispatchQueue q = ms.getStorageQueue();
            if (q == null) return;
            q.postRunnable(() -> {
                SQLiteDatabase db = ms.getDatabase();
                if (db == null) return;
                List<long[]> unreadUpdates = null;
                for (AsyncUnreadJob job : jobs) {
                    int locallyRead = queryIncomingCountBetween(db, job.dialogId, job.serverReadId, job.localReadMaxId);
                    if (locallyRead < 0) continue;
                    synchronized (LOCK) {
                        WatermarkEntry wm = getAccountMapLocked(account).get(job.dialogId);
                        if (wm != null && wm.readMaxId == job.localReadMaxId) {
                            wm.cachedServerReadId = job.serverReadId;
                            wm.cachedReadMaxId = job.localReadMaxId;
                            wm.cachedLocallyReadCount = locallyRead;
                        }
                    }
                    int minFloor = job.topMsgOutgoing ? 0 : 1;
                    int exactUnread = Math.min(job.serverUnread, Math.max(minFloor, job.serverUnread - locallyRead));
                    if (exactUnread != job.estimatedUnread) {
                        updateDialogUnreadInSql(db, job.dialogId, exactUnread);
                        if (unreadUpdates == null) unreadUpdates = new ArrayList<>();
                        unreadUpdates.add(new long[]{job.dialogId, exactUnread});
                    }
                }
                if (unreadUpdates != null && !unreadUpdates.isEmpty()) {
                    final List<long[]> updatesToApply = unreadUpdates;
                    AndroidUtilities.runOnUIThread(() -> applyInMemoryUnreadUpdates(account, updatesToApply));
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void scheduleStartupRepair() {
        try {
            if (!HideSeen.isHideSeenEnabled()) return;
            int account = UserConfig.getSelectedAccount();
            Map<Long, Integer> targets = new HashMap<>();
            synchronized (LOCK) {
                Map<Long, WatermarkEntry> map = getAccountMapLocked(account);
                for (Map.Entry<Long, WatermarkEntry> e : map.entrySet()) {
                    if (e.getValue() != null && e.getValue().readMaxId > 0 && isDialogScopeHidden(e.getKey())) {
                        targets.put(e.getKey(), e.getValue().readMaxId);
                    }
                }
            }
            if (targets.isEmpty()) return;
            MessagesStorage ms = MessagesStorage.getInstance(account);
            if (ms == null) return;
            DispatchQueue q = ms.getStorageQueue();
            if (q == null) return;
            q.postRunnable(() -> {
                SQLiteDatabase db = ms.getDatabase();
                if (db == null) return;
                List<long[]> repaired = null;
                for (Map.Entry<Long, Integer> e : targets.entrySet()) {
                    long did = e.getKey();
                    int wmRead = e.getValue();
                    int[] row = queryDialogRow(db, did);
                    if (row == null) continue;
                    int dbInboxMax = row[0];
                    int dbLastMid = row[1];
                    int dbUnread = row[2];
                    if (dbInboxMax < wmRead) {
                        int newUnread = dbUnread;
                        if (dbLastMid <= wmRead) {
                            newUnread = 0;
                        } else if (dbUnread > 0) {
                            int locallyRead = queryIncomingCountBetween(db, did, dbInboxMax, wmRead);
                            if (locallyRead > 0) {
                                newUnread = Math.max(1, dbUnread - locallyRead);
                            }
                        }
                        updateDialogReadAndUnreadInSql(db, did, wmRead, newUnread);
                        if (repaired == null) repaired = new ArrayList<>();
                        repaired.add(new long[]{did, wmRead, newUnread});
                    }
                }
                if (repaired != null && !repaired.isEmpty()) {
                    final List<long[]> repairedFinal = repaired;
                    AndroidUtilities.runOnUIThread(() -> applyInMemoryRepair(account, repairedFinal));
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static int queryIncomingCountBetween(SQLiteDatabase db, long dialogId, int afterId, int upToId) {
        if (upToId <= afterId) return 0;
        SQLiteCursor cursor = null;
        try {
            cursor = db.queryFinalized(
                    "SELECT COUNT(*) FROM messages_v2 WHERE uid = " + dialogId
                            + " AND mid > " + afterId + " AND mid <= " + upToId + " AND out = 0",
                    new Object[]{});
            if (cursor != null && cursor.next()) {
                return Math.max(0, cursor.intValue(0));
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (cursor != null) {
                try { cursor.dispose(); } catch (Throwable ignored) {}
            }
        }
        return -1;
    }

    private static int[] queryDialogRow(SQLiteDatabase db, long dialogId) {
        SQLiteCursor cursor = null;
        try {
            cursor = db.queryFinalized(
                    "SELECT inbox_max, last_mid, unread_count FROM dialogs WHERE did = " + dialogId,
                    new Object[]{});
            if (cursor != null && cursor.next()) {
                return new int[]{cursor.intValue(0), cursor.intValue(1), cursor.intValue(2)};
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (cursor != null) {
                try { cursor.dispose(); } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static void updateDialogUnreadInSql(SQLiteDatabase db, long did, int unread) {
        SQLitePreparedStatement stmt = null;
        try {
            stmt = db.executeFast("UPDATE dialogs SET unread_count = ? WHERE did = ?");
            if (stmt == null) return;
            stmt.requery();
            stmt.bindInteger(1, unread);
            stmt.bindLong(2, did);
            stmt.step();
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (stmt != null) {
                try { stmt.dispose(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void updateDialogReadAndUnreadInSql(SQLiteDatabase db, long did, int inboxMax, int unread) {
        SQLitePreparedStatement stmt = null;
        try {
            stmt = db.executeFast("UPDATE dialogs SET inbox_max = ?, unread_count = ? WHERE did = ?");
            if (stmt == null) return;
            stmt.requery();
            stmt.bindInteger(1, inboxMax);
            stmt.bindInteger(2, unread);
            stmt.bindLong(3, did);
            stmt.step();
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (stmt != null) {
                try { stmt.dispose(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void resolveMaxMidAsync(int account, long dialogId, com.magiii.televipnext.Callback.IntCallback cb) {
        try {
            MessagesStorage ms = MessagesStorage.getInstance(account);
            if (ms == null) return;
            HideSeen.getDialogMaxMessageId(ms, dialogId, cb);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void applyInMemoryUnreadUpdates(int account, List<long[]> updates) {
        try {
            Object mc = getMessagesControllerInstance(account);
            if (mc == null) return;
            boolean changed = false;
            for (long[] pair : updates) {
                Object d = lookupInMemoryDialog(mc, pair[0]);
                if (d != null) {
                    int target = (int) pair[1];
                    int cur = readMappedInt(d, "TLRPC$Dialog", "unread_count");
                    if (cur != target) {
                        writeMappedInt(d, "TLRPC$Dialog", "unread_count", target);
                        changed = true;
                    }
                }
            }
            if (changed) {
                postDialogsNeedReload(account);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void applyInMemoryRepair(int account, List<long[]> repaired) {
        try {
            Object mc = getMessagesControllerInstance(account);
            if (mc == null) return;
            boolean changed = false;
            for (long[] triple : repaired) {
                long did = triple[0];
                int wmRead = (int) triple[1];
                int newUnread = (int) triple[2];
                Object d = lookupInMemoryDialog(mc, did);
                if (d != null) {
                    int curRead = readMappedInt(d, "TLRPC$Dialog", "read_inbox_max_id");
                    if (curRead < wmRead) {
                        writeMappedInt(d, "TLRPC$Dialog", "read_inbox_max_id", wmRead);
                        writeMappedInt(d, "TLRPC$Dialog", "unread_count", newUnread);
                        changed = true;
                    }
                }
            }
            if (changed) {
                postDialogsNeedReload(account);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Message inspection & reflection helpers
    // -------------------------------------------------------------------------

    private static Map<Long, List<Object>> indexMessagesByDialog(List<?> messages) {
        Map<Long, List<Object>> byDialog = new HashMap<>();
        for (Object msg : messages) {
            if (msg == null) continue;
            Object peer = readMappedObject(msg, "TLRPC$Message", "peer_id");
            long did = extractPeerDialogId(peer);
            if (did == 0L) continue;
            byDialog.computeIfAbsent(did, k -> new ArrayList<>(2)).add(msg);
        }
        return byDialog;
    }

    private static Boolean findTopMessageOutgoing(List<Object> dlgMsgs, int topMessageId) {
        for (Object msg : dlgMsgs) {
            if (msg == null) continue;
            int id = readMappedInt(msg, "TLRPC$Message", "id");
            if (id == topMessageId) {
                int flags = readMappedInt(msg, "TLRPC$Message", "flags");
                return (flags & MSG_FLAG_OUT) != 0;
            }
        }
        return null;
    }

    private static int countIncomingAfterWatermarkIfCovered(List<Object> dlgMsgs, int readMaxId) {
        int minId = Integer.MAX_VALUE;
        int incomingAfter = 0;
        for (Object msg : dlgMsgs) {
            if (msg == null) continue;
            int id = readMappedInt(msg, "TLRPC$Message", "id");
            if (id <= 0) continue;
            if (id < minId) minId = id;
            if (id > readMaxId) {
                int flags = readMappedInt(msg, "TLRPC$Message", "flags");
                if ((flags & MSG_FLAG_OUT) == 0) {
                    incomingAfter++;
                }
            }
        }
        // Only treat response messages as complete coverage if the slice reaches at or below readMaxId
        return minId <= readMaxId ? incomingAfter : -1;
    }

    private static boolean isFolderDialog(Object dialog) {
        if (dialog == null) return true;
        if (ClassLoad.isTlInstance(dialog, ClassNames.TLRPC_TL_DIALOG_FOLDER, "TL_dialogFolder")) {
            return true;
        }
        Field f = ReflectHelper.findFieldIfExists(dialog.getClass(), "isFolder");
        if (f != null && f.getType() == boolean.class) {
            try {
                return f.getBoolean(dialog);
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private static long extractDialogId(Object dialog) {
        if (dialog == null) return 0L;
        Field idF = ReflectHelper.findFieldIfExists(dialog.getClass(), "id");
        if (idF != null && idF.getType() == long.class) {
            try {
                long v = idF.getLong(dialog);
                if (v != 0L) return v;
            } catch (Throwable ignored) {}
        }
        Object peer = readMappedObject(dialog, "TLRPC$Dialog", "peer");
        return extractPeerDialogId(peer);
    }

    private static long extractPeerDialogId(Object peer) {
        if (peer == null) return 0L;
        long ch = readMappedLong(peer, "TLRPC$Peer", "channel_id");
        if (ch > 0L) return -ch;
        long chat = readMappedLong(peer, "TLRPC$Peer", "chat_id");
        if (chat > 0L) return -chat;
        long user = readMappedLong(peer, "TLRPC$Peer", "user_id");
        if (user > 0L) return user;
        return 0L;
    }

    private static long extractInputPeerDialogId(Object rawInputPeer) {
        if (rawInputPeer == null) return 0L;
        long ch = readMappedLong(rawInputPeer, "TLRPC$InputPeer", "channel_id");
        if (ch > 0L) return -ch;
        long chat = readMappedLong(rawInputPeer, "TLRPC$InputPeer", "chat_id");
        if (chat > 0L) return -chat;
        long user = readMappedLong(rawInputPeer, "TLRPC$InputPeer", "user_id");
        if (user > 0L) return user;
        try {
            Long id = HideSeen.getDialogId(new TLRPC.InputPeer(rawInputPeer));
            return id != null ? id : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static int resolveAccount(Object controllerObj) {
        int acc = MessagesStorage.resolveAccountFromController(controllerObj);
        return acc >= 0 ? acc : UserConfig.getSelectedAccount();
    }

    private static Object getMessagesControllerInstance(int account) {
        try {
            Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
            if (mcCls == null) return null;
            String getInst = Obfuscate.getMethodName("MessagesController", "getInstance");
            if (getInst == null) return null;
            Method m = ReflectHelper.findMethodExactIfExists(mcCls, getInst, int.class);
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(null, account);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object lookupInMemoryDialog(Object mc, long dialogId) {
        if (mc == null || dialogId == 0L) return null;
        try {
            String dictField = Obfuscate.getFieldName("MessagesController", "dialogs_dict");
            Field f = ReflectHelper.findFieldIfExists(mc.getClass(), dictField);
            if (f == null && !"dialogs_dict".equals(dictField)) {
                f = ReflectHelper.findFieldIfExists(mc.getClass(), "dialogs_dict");
            }
            if (f == null) return null;
            f.setAccessible(true);
            Object dict = f.get(mc);
            if (dict == null) return null;
            Method getM = findLsaGetMethod(dict.getClass());
            if (getM == null) return null;
            return getM.invoke(dict, dialogId);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findLsaGetMethod(Class<?> lsaCls) {
        Method named = ReflectHelper.findMethodExactIfExists(lsaCls, "get", long.class);
        if (named != null) {
            named.setAccessible(true);
            return named;
        }
        for (Method m : lsaCls.getMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == long.class
                    && m.getReturnType() == Object.class) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static int getInMemoryDialogTopMessage(int account, long dialogId) {
        Object mc = getMessagesControllerInstance(account);
        Object d = lookupInMemoryDialog(mc, dialogId);
        return d != null ? readMappedInt(d, "TLRPC$Dialog", "top_message") : 0;
    }

    private static int getInMemoryDialogUnreadCount(Object mc, long dialogId) {
        Object d = lookupInMemoryDialog(mc, dialogId);
        return d != null ? readMappedInt(d, "TLRPC$Dialog", "unread_count") : -1;
    }

    private static void postDialogsNeedReload(int account) {
        try {
            int notifId = getDialogsNeedReloadId();
            if (notifId < 0) return;
            Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATION_CENTER, Utils.classLoader, false);
            if (ncCls == null) return;
            String getInst = Obfuscate.getMethodName("NotificationCenter", "getInstance");
            if (ReflectHelper.findMethodExactIfExists(ncCls, getInst, int.class) == null) return;
            Object instance = ReflectHelper.callStaticMethod(ncCls, getInst, account);
            if (instance == null) return;
            String postName = Obfuscate.getMethodName("NotificationCenter", "postNotificationName");
            Method postMethod = postName != null
                    ? ReflectHelper.findMethodExactIfExists(ncCls, postName, int.class, Object[].class)
                    : null;
            boolean reversed = false;
            if (postMethod == null && postName != null) {
                postMethod = ReflectHelper.findMethodExactIfExists(ncCls, postName, Object[].class, int.class);
                if (postMethod != null) reversed = true;
            }
            if (postMethod == null && !"postNotificationName".equals(postName)) {
                postMethod = ReflectHelper.findMethodExactIfExists(ncCls, "postNotificationName", int.class, Object[].class);
            }
            if (postMethod == null) return;
            postMethod.setAccessible(true);
            if (reversed) {
                postMethod.invoke(instance, (Object) new Object[0], notifId);
            } else {
                postMethod.invoke(instance, notifId, (Object) new Object[0]);
            }
        } catch (Throwable ignored) {}
    }

    private static int getDialogsNeedReloadId() {
        if (cachedDialogsNeedReloadId == Integer.MIN_VALUE) {
            try {
                Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATION_CENTER, Utils.classLoader, false);
                String fName = Obfuscate.getFieldName("NotificationCenter", "dialogsNeedReload");
                if (ncCls != null && ReflectHelper.findFieldIfExists(ncCls, fName) != null) {
                    cachedDialogsNeedReloadId = ReflectHelper.getStaticIntField(ncCls, fName);
                } else {
                    cachedDialogsNeedReloadId = -1;
                }
            } catch (Throwable ignored) {
                cachedDialogsNeedReloadId = -1;
            }
        }
        return cachedDialogsNeedReloadId;
    }

    private static Field resolveMappedField(Object obj, String classKey, String rawName) {
        if (obj == null) return null;
        Class<?> cls = obj.getClass();
        String mapped = Obfuscate.getFieldName(classKey, rawName);
        Field f = mapped != null ? ReflectHelper.findFieldIfExists(cls, mapped) : null;
        if (f == null && !rawName.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, rawName);
        }
        if (f != null) {
            f.setAccessible(true);
        }
        return f;
    }

    private static Object readMappedObject(Object obj, String classKey, String rawName) {
        Field f = resolveMappedField(obj, classKey, rawName);
        if (f == null) return null;
        try {
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readMappedInt(Object obj, String classKey, String rawName) {
        Field f = resolveMappedField(obj, classKey, rawName);
        if (f == null || f.getType() != int.class) return 0;
        try {
            return f.getInt(obj);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int readMappedIntIfExists(Object obj, String classKey, String rawName) {
        return readMappedInt(obj, classKey, rawName);
    }

    private static long readMappedLong(Object obj, String classKey, String rawName) {
        Field f = resolveMappedField(obj, classKey, rawName);
        if (f == null || f.getType() != long.class) return 0L;
        try {
            return f.getLong(obj);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static void writeMappedInt(Object obj, String classKey, String rawName, int value) {
        Field f = resolveMappedField(obj, classKey, rawName);
        if (f == null || f.getType() != int.class) return;
        try {
            f.setInt(obj, value);
        } catch (Throwable ignored) {}
    }

    private static void writeMappedIntIfExists(Object obj, String classKey, String rawName, int value) {
        writeMappedInt(obj, classKey, rawName, value);
    }
}
