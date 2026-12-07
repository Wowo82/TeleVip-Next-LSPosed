package com.magiii.televipnext.messages;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.text.TextUtils;
import android.util.SparseArray;

import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.vault.VaultMediaStore;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.messages.MessageTimeModifier;
import com.magiii.televipnext.features.messages.ShowDeletedMessages;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.virtuals.SQLite.SQLiteCursor;
import com.magiii.televipnext.virtuals.SQLite.SQLiteDatabase;
import com.magiii.televipnext.virtuals.SQLite.SQLitePreparedStatement;
import com.magiii.televipnext.virtuals.androidx.LongSparseArray;
import com.magiii.televipnext.virtuals.messenger.DispatchQueue;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.NotificationCenter;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.NativeByteBuffer;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MessageStorage {

    public interface ClearCallback {
        void onComplete(int count);
    }

    private static final class Handlers {
        static final Handler STORAGE = new Handler(makeLooper("Storage"));
        static final Handler MAIN = new Handler(Looper.getMainLooper());
    }

    public static File getStorageFile() {
        File dir = new File(
                ApplicationLoaderHook.getApplicationContext()
                        .getFilesDir().getParentFile(),
                "TeleVip"
        );
        if (!dir.exists() && !dir.mkdir()) {
            Logger.w("Cannot create " + dir.getAbsolutePath());
        }
        return dir;
    }

    public static Looper makeLooper(String str) {
        HandlerThread handlerThread = new HandlerThread("TeleVip - " + str, Process.THREAD_PRIORITY_DISPLAY);
        handlerThread.start();
        return handlerThread.getLooper();
    }

    public static void markMessagesDeleted(MessagesStorage messagesStorage, final long dialogId, ArrayList<Integer> delMsg) {
        markMessagesDeleted(messagesStorage, dialogId, delMsg, true, true);
    }

    public static void markMessagesDeleted(MessagesStorage messagesStorage, final long dialogId, ArrayList<Integer> delMsg, boolean allowPrivate, boolean allowGroups) {
        if (messagesStorage == null || delMsg == null || delMsg.isEmpty()) return;
        if (dialogId == 0 && !allowPrivate && !allowGroups) return;

        final int account = messagesStorage.getCurrentAccount();
        final boolean splitNonChannelScope = (dialogId == 0 && allowPrivate != allowGroups);
        final DeletedMessagesConfig.Snapshot cfg = DeletedMessagesConfig.load();
        final ArrayList<Integer> idsCopy = new ArrayList<>(delMsg);
        final long nowMs = System.currentTimeMillis();

        postToStorage(messagesStorage, () -> {
            Map<Long, ArrayList<Integer>> disallowedByDialog = null;
            Set<Long> disallowedChannels = null;
            Map<Long, ArrayList<Integer>> markedByDialog = new HashMap<>();
            List<PendingArchive> entriesToArchive = cfg.archiveEnabled ? new ArrayList<>() : null;
            Set<String> archivedKeys = cfg.archiveEnabled ? new HashSet<>() : null;
            final boolean needDeserialize = cfg.archiveEnabled || cfg.ignoreBots;

            try {
                SQLiteDatabase db = messagesStorage.getDatabase();
                if (db == null) return;
                String joinedIds = TextUtils.join(",", idsCopy);
                for (int i = 0; i < 2; ++i) {
                    final String table = i == 0 ? "messages_v2" : "messages_topics";
                    final boolean isTopics = (i == 1);
                    String query;
                    if (isTopics) {
                        query = "SELECT data,mid,uid FROM messages_topics WHERE "
                                + (dialogId == 0 ? "uid > 0" : ("uid = " + dialogId))
                                + " AND mid IN (" + joinedIds + ");";
                    } else {
                        query = "SELECT data,mid,uid,is_channel FROM messages_v2 WHERE "
                                + (dialogId == 0 ? "is_channel = 0" : ("uid = " + dialogId))
                                + " AND mid IN (" + joinedIds + ");";
                    }
                    String update = "UPDATE " + table + " SET data = ? WHERE uid = ? AND mid = ?";
                    List<long[]> disallowedRows = null;

                    SQLiteCursor cursor = null;
                    SQLitePreparedStatement state = null;
                    try {
                        cursor = db.queryFinalized(query, new Object[]{});
                        state = db.executeFast(update);
                        if (cursor == null || state == null) continue;

                        while (cursor.next()) {
                            NativeByteBuffer data = cursor.byteBufferValue(0);
                            if (data == null || data.nativeByteBuffer == null) continue;
                            try {
                                int mid = cursor.intValue(1);
                                long lastDialogId = cursor.longValue(2);
                                boolean isChannelRow = isTopics ? (lastDialogId < 0L) : (cursor.intValue(3) != 0);

                                boolean disallowed = false;
                                if (splitNonChannelScope
                                        && !ShowDeletedMessages.shouldKeepNonChannelUid(lastDialogId, allowPrivate, allowGroups)) {
                                    disallowed = true;
                                } else if (cfg.isDialogExcluded(lastDialogId)) {
                                    disallowed = true;
                                }

                                data.position(4);
                                int flags = data.readInt32(true);
                                if (!disallowed && (flags & ShowDeletedMessages.FLAG_DELETED) != 0) {
                                    continue;
                                }
                                if (!disallowed && cfg.ignoreOwnMessages && ShowDeletedMessages.isOutgoingFlags(flags)) {
                                    disallowed = true;
                                }

                                Object rawTlMsg = null;
                                if (!disallowed && needDeserialize) {
                                    rawTlMsg = tryDeserializeMessage(data);
                                    if (cfg.ignoreBots && isBotMessage(account, lastDialogId, flags, rawTlMsg)) {
                                        disallowed = true;
                                    }
                                }

                                if (disallowed) {
                                    if (disallowedRows == null) disallowedRows = new ArrayList<>();
                                    if (disallowedByDialog == null) disallowedByDialog = new HashMap<>();
                                    disallowedRows.add(new long[]{lastDialogId, mid});
                                    ArrayList<Integer> disList = disallowedByDialog
                                            .computeIfAbsent(lastDialogId, k -> new ArrayList<>());
                                    if (!disList.contains(mid)) disList.add(mid);
                                    if (isChannelRow && lastDialogId < 0L) {
                                        if (disallowedChannels == null) disallowedChannels = new HashSet<>();
                                        disallowedChannels.add(lastDialogId);
                                    }
                                    continue;
                                }

                                flags |= ShowDeletedMessages.FLAG_DELETED;
                                data.position(4);
                                data.writeInt32(flags);
                                data.position(0);

                                byte[] rawBytes = null;
                                boolean shouldArchiveRow = entriesToArchive != null
                                        && archivedKeys.add(lastDialogId + "#" + mid);
                                if (shouldArchiveRow) {
                                    rawBytes = data.readAllBytes();
                                }

                                state.requery();
                                state.bindByteBuffer(1, data);
                                state.bindLong(2, lastDialogId);
                                state.bindInteger(3, mid);
                                state.step();

                                VaultDatabase.putTimestampCache(account, lastDialogId, mid, nowMs, isChannelRow);
                                ArrayList<Integer> mkList = markedByDialog
                                        .computeIfAbsent(lastDialogId, k -> new ArrayList<>());
                                if (!mkList.contains(mid)) mkList.add(mid);

                                if (shouldArchiveRow) {
                                    VaultModels.DeletedEntry entry = buildArchiveEntry(
                                            account, lastDialogId, mid, flags, isChannelRow, nowMs, rawTlMsg, rawBytes);
                                    if (entry != null) {
                                        entriesToArchive.add(new PendingArchive(entry, cfg.saveMediaFiles ? rawTlMsg : null));
                                    }
                                }
                            } finally {
                                data.reuse();
                            }
                        }
                    } catch (Throwable e) {
                        if (!isTopics) Logger.e(e);
                    } finally {
                        if (cursor != null) {
                            try { cursor.dispose(); } catch (Throwable ignored) {}
                        }
                        if (state != null) {
                            try { state.dispose(); } catch (Throwable ignored) {}
                        }
                    }

                    if (disallowedRows != null && !disallowedRows.isEmpty()) {
                        SQLitePreparedStatement delState = null;
                        try {
                            delState = db.executeFast("DELETE FROM " + table + " WHERE uid = ? AND mid = ?");
                            if (delState != null) {
                                for (long[] row : disallowedRows) {
                                    delState.requery();
                                    delState.bindLong(1, row[0]);
                                    delState.bindInteger(2, (int) row[1]);
                                    delState.step();
                                }
                            }
                        } catch (Throwable e) {
                            Logger.e(e);
                        } finally {
                            if (delState != null) {
                                try { delState.dispose(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                Logger.e(e);
            }

            if (entriesToArchive != null && !entriesToArchive.isEmpty()) {
                persistPendingArchivesAsync(entriesToArchive);
            }

            if (!markedByDialog.isEmpty()) {
                final Map<Long, ArrayList<Integer>> liveRefreshMap = markedByDialog;
                Handlers.MAIN.post(() -> {
                    for (Map.Entry<Long, ArrayList<Integer>> e : liveRefreshMap.entrySet()) {
                        MessageTimeModifier.refreshVisibleDeletedMessages(account, e.getKey(), e.getValue());
                    }
                });
            }

            if (disallowedByDialog != null && !disallowedByDialog.isEmpty()) {
                final Map<Long, ArrayList<Integer>> finalDisallowed = disallowedByDialog;
                final Set<Long> finalChans = disallowedChannels;
                Map<Long, ArrayList<Integer>> notifyByChannel = new HashMap<>();
                for (Map.Entry<Long, ArrayList<Integer>> e : finalDisallowed.entrySet()) {
                    long uid = e.getKey();
                    long chId = (dialogId < 0L || (finalChans != null && finalChans.contains(uid)))
                            ? Math.abs(uid) : 0L;
                    ShowDeletedMessages.allowLocalDeleteIds(e.getValue(), 3000L);
                    notifyByChannel.computeIfAbsent(chId, k -> new ArrayList<>()).addAll(e.getValue());
                }
                Handlers.MAIN.post(() -> {
                    for (Map.Entry<Long, ArrayList<Integer>> e : finalDisallowed.entrySet()) {
                        long uid = e.getKey();
                        long chId = (dialogId < 0L || (finalChans != null && finalChans.contains(uid)))
                                ? Math.abs(uid) : 0L;
                        pruneInMemoryMessages(account, uid, chId, e.getValue());
                    }
                    for (Map.Entry<Long, ArrayList<Integer>> e : notifyByChannel.entrySet()) {
                        NotificationCenter.postMessagesDeleted(account, e.getValue(), e.getKey());
                    }
                });
            }
        });
    }

    private static final int MAX_REMOTE_WIPE_MARK_LIMIT = 500;

    /**
     * Marks up to {@value #MAX_REMOTE_WIPE_MARK_LIMIT} most-recent cached messages in {@code dialogId}
     * (with {@code mid <= maxId} when {@code maxId > 0}) as {@code FLAG_DELETED} and archives them
     * to the Vault when a remote 2-way Clear History / Delete Chat wipe is intercepted.
     */
    public static void markDialogMessagesDeletedUpTo(MessagesStorage messagesStorage, final long dialogId, final int maxId) {
        if (messagesStorage == null || dialogId == 0L) return;

        final int account = messagesStorage.getCurrentAccount();
        final DeletedMessagesConfig.Snapshot cfg = DeletedMessagesConfig.load();
        if (cfg.isDialogExcluded(dialogId)) return;
        final long nowMs = System.currentTimeMillis();

        postToStorage(messagesStorage, () -> {
            ArrayList<Integer> markedIds = new ArrayList<>();
            ArrayList<Integer> disallowedIds = null;
            boolean sawChannelRow = false;
            List<PendingArchive> entriesToArchive = cfg.archiveEnabled ? new ArrayList<>() : null;
            Set<Integer> archivedMids = cfg.archiveEnabled ? new HashSet<>() : null;
            final boolean needDeserialize = cfg.archiveEnabled || cfg.ignoreBots;
            final String maxClause = maxId > 0 ? (" AND mid <= " + maxId) : "";

            try {
                SQLiteDatabase db = messagesStorage.getDatabase();
                if (db == null) return;

                for (int i = 0; i < 2; ++i) {
                    final String table = i == 0 ? "messages_v2" : "messages_topics";
                    final boolean isTopics = (i == 1);
                    String query = (isTopics
                            ? "SELECT data,mid FROM messages_topics WHERE uid = "
                            : "SELECT data,mid,is_channel FROM messages_v2 WHERE uid = ")
                            + dialogId + " AND mid > 0" + maxClause
                            + " ORDER BY mid DESC LIMIT " + MAX_REMOTE_WIPE_MARK_LIMIT + ";";
                    String update = "UPDATE " + table + " SET data = ? WHERE uid = ? AND mid = ?";
                    List<Integer> disallowedMidsInTable = null;

                    SQLiteCursor cursor = null;
                    SQLitePreparedStatement state = null;
                    try {
                        cursor = db.queryFinalized(query, new Object[]{});
                        state = db.executeFast(update);
                        if (cursor == null || state == null) continue;

                        while (cursor.next()) {
                            NativeByteBuffer data = cursor.byteBufferValue(0);
                            if (data == null || data.nativeByteBuffer == null) continue;
                            try {
                                int mid = cursor.intValue(1);
                                boolean isChannelRow = isTopics ? (dialogId < 0L) : (cursor.intValue(2) != 0);
                                if (isChannelRow) sawChannelRow = true;

                                data.position(4);
                                int flags = data.readInt32(true);
                                if ((flags & ShowDeletedMessages.FLAG_DELETED) != 0) {
                                    continue;
                                }

                                boolean disallowed = cfg.ignoreOwnMessages && ShowDeletedMessages.isOutgoingFlags(flags);
                                Object rawTlMsg = null;
                                if (!disallowed && needDeserialize) {
                                    rawTlMsg = tryDeserializeMessage(data);
                                    if (cfg.ignoreBots && isBotMessage(account, dialogId, flags, rawTlMsg)) {
                                        disallowed = true;
                                    }
                                }

                                if (disallowed) {
                                    if (disallowedMidsInTable == null) disallowedMidsInTable = new ArrayList<>();
                                    disallowedMidsInTable.add(mid);
                                    if (disallowedIds == null) disallowedIds = new ArrayList<>();
                                    if (!disallowedIds.contains(mid)) disallowedIds.add(mid);
                                    continue;
                                }

                                flags |= ShowDeletedMessages.FLAG_DELETED;
                                data.position(4);
                                data.writeInt32(flags);
                                data.position(0);

                                byte[] rawBytes = null;
                                boolean shouldArchiveRow = entriesToArchive != null && archivedMids.add(mid);
                                if (shouldArchiveRow) {
                                    rawBytes = data.readAllBytes();
                                }

                                state.requery();
                                state.bindByteBuffer(1, data);
                                state.bindLong(2, dialogId);
                                state.bindInteger(3, mid);
                                state.step();

                                VaultDatabase.putTimestampCache(account, dialogId, mid, nowMs, isChannelRow);
                                if (!markedIds.contains(mid)) markedIds.add(mid);

                                if (shouldArchiveRow) {
                                    VaultModels.DeletedEntry entry = buildArchiveEntry(
                                            account, dialogId, mid, flags, isChannelRow, nowMs, rawTlMsg, rawBytes);
                                    if (entry != null) {
                                        entriesToArchive.add(new PendingArchive(entry, cfg.saveMediaFiles ? rawTlMsg : null));
                                    }
                                }
                            } finally {
                                data.reuse();
                            }
                        }
                    } catch (Throwable e) {
                        if (!isTopics) Logger.e(e);
                    } finally {
                        if (cursor != null) {
                            try { cursor.dispose(); } catch (Throwable ignored) {}
                        }
                        if (state != null) {
                            try { state.dispose(); } catch (Throwable ignored) {}
                        }
                    }

                    if (disallowedMidsInTable != null && !disallowedMidsInTable.isEmpty()) {
                        SQLitePreparedStatement delState = null;
                        try {
                            delState = db.executeFast("DELETE FROM " + table + " WHERE uid = ? AND mid = ?");
                            if (delState != null) {
                                for (int mid : disallowedMidsInTable) {
                                    delState.requery();
                                    delState.bindLong(1, dialogId);
                                    delState.bindInteger(2, mid);
                                    delState.step();
                                }
                            }
                        } catch (Throwable e) {
                            Logger.e(e);
                        } finally {
                            if (delState != null) {
                                try { delState.dispose(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                Logger.e(e);
            }

            if (entriesToArchive != null && !entriesToArchive.isEmpty()) {
                persistPendingArchivesAsync(entriesToArchive);
            }

            final long resolvedChannelId = (sawChannelRow && dialogId < 0L) ? -dialogId : 0L;
            if (!markedIds.isEmpty()) {
                final ArrayList<Integer> finalMarked = markedIds;
                Handlers.MAIN.post(() -> {
                    markInMemoryDialogMessages(account, dialogId, resolvedChannelId, finalMarked);
                    MessageTimeModifier.refreshVisibleDeletedMessages(account, dialogId, finalMarked);
                });
            }

            if (disallowedIds != null && !disallowedIds.isEmpty()) {
                final ArrayList<Integer> finalDisallowed = disallowedIds;
                ShowDeletedMessages.allowLocalDeleteIds(finalDisallowed, 3000L);
                Handlers.MAIN.post(() -> {
                    pruneInMemoryMessages(account, dialogId, resolvedChannelId, finalDisallowed);
                    NotificationCenter.postMessagesDeleted(account, finalDisallowed, resolvedChannelId);
                });
            }
        });
    }

    /**
     * Deletes a single deleted message from Telegram's local SQLite cache, TeleVip's archive DB, and open chats.
     */
    public static void deleteLocalMessage(MessagesStorage messagesStorage, final long dialogId, final long channelId, final int msgId, final Runnable onComplete) {
        if (messagesStorage == null || msgId <= 0) {
            if (onComplete != null) Handlers.MAIN.post(onComplete);
            return;
        }

        final int account = messagesStorage.getCurrentAccount();
        final boolean isChannel = channelId > 0L;
        Handlers.STORAGE.post(() -> {
            VaultDatabase vaultDb = VaultDatabase.getInstance();
            if (vaultDb != null) {
                vaultDb.deleteDeletedEntry(account, dialogId, msgId, isChannel);
            }
        });

        postToStorage(messagesStorage, () -> {
            try {
                SQLiteDatabase db = messagesStorage.getDatabase();
                if (db != null) {
                    for (int i = 0; i < 2; ++i) {
                        final String table = i == 0 ? "messages_v2" : "messages_topics";
                        if (dialogId == 0L && i == 1) continue;
                        String sql = dialogId != 0L
                                ? ("DELETE FROM " + table + " WHERE uid = ? AND mid = ?")
                                : "DELETE FROM messages_v2 WHERE is_channel = 0 AND mid = ?";
                        SQLitePreparedStatement state = null;
                        try {
                            state = db.executeFast(sql);
                            if (state != null) {
                                state.requery();
                                if (dialogId != 0L) {
                                    state.bindLong(1, dialogId);
                                    state.bindInteger(2, msgId);
                                } else {
                                    state.bindInteger(1, msgId);
                                }
                                state.step();
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            if (state != null) {
                                try { state.dispose(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                Logger.e(e);
            } finally {
                ArrayList<Integer> ids = new ArrayList<>(1);
                ids.add(msgId);
                ShowDeletedMessages.allowLocalDeleteIds(ids, 3000L);
                Handlers.MAIN.post(() -> {
                    pruneInMemoryMessages(account, dialogId, channelId, ids);
                    NotificationCenter.postMessagesDeleted(account, ids, channelId);
                    if (onComplete != null) onComplete.run();
                });
            }
        });
    }

    /**
     * Clears every locally preserved deleted message for a specific dialog from both Telegram's
     * SQLite cache and TeleVip's archive DB.
     */
    public static void clearDialogDeletedMessages(MessagesStorage messagesStorage, final long dialogId, final ClearCallback callback) {
        if (messagesStorage == null || dialogId == 0L) {
            if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(0));
            return;
        }
        final int account = messagesStorage.getCurrentAccount();
        postToStorage(messagesStorage, () -> {
            Set<Integer> clearedMids = new HashSet<>();
            long resolvedChannelId = 0L;
            try {
                SQLiteDatabase db = messagesStorage.getDatabase();
                if (db != null) {
                    for (int i = 0; i < 2; ++i) {
                        final String table = i == 0 ? "messages_v2" : "messages_topics";
                        final boolean isTopics = (i == 1);
                        List<Integer> midsToDelete = new ArrayList<>();
                        SQLiteCursor cursor = null;
                        try {
                            String query = isTopics
                                    ? ("SELECT data, mid FROM messages_topics WHERE uid = " + dialogId)
                                    : ("SELECT data, mid, is_channel FROM messages_v2 WHERE uid = " + dialogId);
                            cursor = db.queryFinalized(query, new Object[]{});
                            if (cursor != null) {
                                while (cursor.next()) {
                                    NativeByteBuffer data = cursor.byteBufferValue(0);
                                    if (data == null || data.nativeByteBuffer == null) continue;
                                    int flags = 0;
                                    try {
                                        data.position(4);
                                        flags = data.readInt32(true);
                                    } finally {
                                        data.reuse();
                                    }
                                    if ((flags & ShowDeletedMessages.FLAG_DELETED) != 0) {
                                        int mid = cursor.intValue(1);
                                        midsToDelete.add(mid);
                                        clearedMids.add(mid);
                                        if (!isTopics && cursor.intValue(2) != 0 && dialogId < 0L) {
                                            resolvedChannelId = -dialogId;
                                        }
                                    }
                                }
                            }
                        } catch (Throwable e) {
                            if (!isTopics) Logger.e(e);
                        } finally {
                            if (cursor != null) try { cursor.dispose(); } catch (Throwable ignored) {}
                        }
                        if (!midsToDelete.isEmpty()) {
                            SQLitePreparedStatement state = null;
                            try {
                                state = db.executeFast("DELETE FROM " + table + " WHERE uid = ? AND mid = ?");
                                if (state != null) {
                                    for (int mid : midsToDelete) {
                                        state.requery();
                                        state.bindLong(1, dialogId);
                                        state.bindInteger(2, mid);
                                        state.step();
                                    }
                                }
                            } catch (Throwable e) {
                                Logger.e(e);
                            } finally {
                                if (state != null) try { state.dispose(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                Logger.e(e);
            }

            int archiveRemoved = 0;
            try {
                VaultDatabase vaultDb = VaultDatabase.getInstance();
                if (vaultDb != null) {
                    archiveRemoved = vaultDb.deleteDeletedDialogEntries(account, dialogId);
                }
            } catch (Throwable ignored) {}

            final int finalCount = Math.max(clearedMids.size(), archiveRemoved);
            final long chId = resolvedChannelId;
            final ArrayList<Integer> notifyIds = new ArrayList<>(clearedMids);
            if (!notifyIds.isEmpty()) {
                ShowDeletedMessages.allowLocalDeleteIds(notifyIds, 3000L);
            }
            Handlers.MAIN.post(() -> {
                if (!notifyIds.isEmpty()) {
                    pruneInMemoryMessages(account, dialogId, chId, notifyIds);
                    NotificationCenter.postMessagesDeleted(account, notifyIds, chId);
                }
                if (callback != null) callback.onComplete(finalCount);
            });
        });
    }

    /**
     * Clears every locally preserved deleted message (with FLAG_DELETED) across SQLite tables,
     * TeleVip's Vault DB, and active UI.
     */
    public static void clearAllDeletedMessages(MessagesStorage messagesStorage, final ClearCallback callback) {
        if (messagesStorage == null) {
            if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(0));
            return;
        }

        final int account = messagesStorage.getCurrentAccount();
        postToStorage(messagesStorage, () -> {
            Set<String> uniqueKeys = new HashSet<>();
            Map<Long, ArrayList<Integer>> notifyByChannel = new HashMap<>();
            Map<Long, ArrayList<Integer>> pruneByDialog = new HashMap<>();
            Map<Long, Long> dialogToChannel = new HashMap<>();

            try {
                SQLiteDatabase db = messagesStorage.getDatabase();
                if (db != null) {
                    for (int i = 0; i < 2; ++i) {
                        final String table = i == 0 ? "messages_v2" : "messages_topics";
                        final boolean isTopics = (i == 1);
                        List<long[]> rowsToDelete = new ArrayList<>();

                        SQLiteCursor cursor = null;
                        try {
                            String query = isTopics
                                    ? "SELECT data, mid, uid FROM messages_topics"
                                    : "SELECT data, mid, uid, is_channel FROM messages_v2";
                            cursor = db.queryFinalized(query, new Object[]{});
                            if (cursor != null) {
                                while (cursor.next()) {
                                    NativeByteBuffer data = cursor.byteBufferValue(0);
                                    if (data == null || data.nativeByteBuffer == null) continue;
                                    int flags = 0;
                                    try {
                                        data.position(4);
                                        flags = data.readInt32(true);
                                    } finally {
                                        data.reuse();
                                    }
                                    if ((flags & ShowDeletedMessages.FLAG_DELETED) != 0) {
                                        int mid = cursor.intValue(1);
                                        long uid = cursor.longValue(2);
                                        long channelId = (!isTopics && cursor.intValue(3) != 0 && uid < 0) ? -uid : 0L;
                                        rowsToDelete.add(new long[]{uid, mid});
                                        if (channelId != 0L) {
                                            dialogToChannel.put(uid, channelId);
                                        }
                                        if (uniqueKeys.add(uid + "#" + mid)) {
                                            notifyByChannel.computeIfAbsent(channelId, k -> new ArrayList<>()).add(mid);
                                            pruneByDialog.computeIfAbsent(uid, k -> new ArrayList<>()).add(mid);
                                        }
                                    }
                                }
                            }
                        } catch (Throwable e) {
                            if (!isTopics) Logger.e(e);
                        } finally {
                            if (cursor != null) {
                                try { cursor.dispose(); } catch (Throwable ignored) {}
                            }
                        }

                        if (!rowsToDelete.isEmpty()) {
                            SQLitePreparedStatement state = null;
                            try {
                                state = db.executeFast("DELETE FROM " + table + " WHERE uid = ? AND mid = ?");
                                if (state != null) {
                                    for (long[] row : rowsToDelete) {
                                        state.requery();
                                        state.bindLong(1, row[0]);
                                        state.bindInteger(2, (int) row[1]);
                                        state.step();
                                    }
                                }
                            } catch (Throwable e) {
                                Logger.e(e);
                            } finally {
                                if (state != null) {
                                    try { state.dispose(); } catch (Throwable ignored) {}
                                }
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                Logger.e(e);
            }

            int archiveCleared = 0;
            try {
                VaultDatabase vaultDb = VaultDatabase.getInstance();
                if (vaultDb != null) {
                    archiveCleared = vaultDb.clearDeletedForAccount(account);
                }
            } catch (Throwable ignored) {}

            final int clearedCount = Math.max(uniqueKeys.size(), archiveCleared);
            if (!notifyByChannel.isEmpty()) {
                ShowDeletedMessages.allowLocalDeleteFor(3000L);
            }
            Handlers.MAIN.post(() -> {
                for (Map.Entry<Long, ArrayList<Integer>> e : pruneByDialog.entrySet()) {
                    long uid = e.getKey();
                    long chId = dialogToChannel.getOrDefault(uid, 0L);
                    pruneInMemoryMessages(account, uid, chId, e.getValue());
                }
                for (Map.Entry<Long, ArrayList<Integer>> e : notifyByChannel.entrySet()) {
                    NotificationCenter.postMessagesDeleted(account, e.getValue(), e.getKey());
                }
                if (callback != null) {
                    callback.onComplete(clearedCount);
                }
            });
        });
    }

    /**
     * Re-inserts archived deleted messages (that have raw serialized {@code TLRPC$Message} blobs)
     * back into Telegram's {@code messages_v2} table when they are missing (e.g. after cache clear
     * or JSON backup import).
     */
    public static void restoreArchivedMessagesToStorage(MessagesStorage messagesStorage, final long filterDialogId, final ClearCallback callback) {
        if (messagesStorage == null) {
            if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(0));
            return;
        }
        final int account = messagesStorage.getCurrentAccount();
        Handlers.STORAGE.post(() -> {
            VaultDatabase vaultDb = VaultDatabase.getInstance();
            final List<VaultModels.DeletedEntry> entries = vaultDb != null
                    ? vaultDb.listDeletedEntriesWithRawData(account, filterDialogId, 2000)
                    : null;
            if (entries == null || entries.isEmpty()) {
                if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(0));
                return;
            }
            postToStorage(messagesStorage, () -> {
                int restored = 0;
                SQLitePreparedStatement insertStmt = null;
                try {
                    SQLiteDatabase db = messagesStorage.getDatabase();
                    if (db == null) {
                        if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(0));
                        return;
                    }
                    insertStmt = db.executeFast(
                            "INSERT OR IGNORE INTO messages_v2 "
                                    + "(mid, uid, read_state, send_state, date, data, out, ttl, media, imp, mention, forwards, is_channel) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                    if (insertStmt == null) {
                        if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(0));
                        return;
                    }
                    for (VaultModels.DeletedEntry entry : entries) {
                        if (entry == null || entry.rawData == null || entry.rawData.length < 8
                                || entry.dialogId == 0L || entry.msgId <= 0) {
                            continue;
                        }
                        if (rowExistsInMessagesV2(db, entry.dialogId, entry.msgId)) {
                            continue;
                        }
                        byte[] copy = entry.rawData.clone();
                        int flags = readLittleEndianInt(copy, 4) | ShowDeletedMessages.FLAG_DELETED;
                        writeLittleEndianInt(copy, 4, flags);
                        int out = (flags & 2) != 0 ? 1 : 0;
                        int dateSec = entry.sentAtSec > 0L
                                ? (int) entry.sentAtSec
                                : (int) (entry.deletedAtMs / 1000L);

                        NativeByteBuffer nbb = NativeByteBuffer.fromBytes(copy);
                        if (nbb == null) continue;
                        try {
                            insertStmt.requery();
                            insertStmt.bindInteger(1, entry.msgId);
                            insertStmt.bindLong(2, entry.dialogId);
                            insertStmt.bindInteger(3, 3);
                            insertStmt.bindInteger(4, 0);
                            insertStmt.bindInteger(5, dateSec);
                            insertStmt.bindByteBuffer(6, nbb);
                            insertStmt.bindInteger(7, out);
                            insertStmt.bindInteger(8, 0);
                            insertStmt.bindInteger(9, 0);
                            insertStmt.bindInteger(10, 0);
                            insertStmt.bindInteger(11, 0);
                            insertStmt.bindInteger(12, 0);
                            insertStmt.bindInteger(13, entry.isChannel ? 1 : 0);
                            insertStmt.step();
                            restored++;
                        } catch (Throwable e) {
                            Logger.e(e);
                        } finally {
                            try { nbb.reuse(); } catch (Throwable ignored) {}
                        }
                    }
                } catch (Throwable e) {
                    Logger.e(e);
                } finally {
                    if (insertStmt != null) try { insertStmt.dispose(); } catch (Throwable ignored) {}
                }
                final int count = restored;
                if (callback != null) Handlers.MAIN.post(() -> callback.onComplete(count));
            });
        });
    }

    private static boolean rowExistsInMessagesV2(SQLiteDatabase db, long uid, int mid) {
        SQLiteCursor c = null;
        try {
            c = db.queryFinalized("SELECT 1 FROM messages_v2 WHERE uid = " + uid + " AND mid = " + mid + " LIMIT 1", new Object[]{});
            return c != null && c.next();
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (c != null) try { c.dispose(); } catch (Throwable ignored) {}
        }
    }

    private static int readLittleEndianInt(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static void writeLittleEndianInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
        b[off + 2] = (byte) ((v >>> 16) & 0xFF);
        b[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    private static Object tryDeserializeMessage(NativeByteBuffer data) {
        try {
            data.position(0);
            int ctor = data.readInt32(false);
            TLRPC.Message msg = TLRPC.Message.TLdeserialize(data, ctor, false);
            return msg != null ? msg.get_Message() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long resolveSenderId(int account, long dialogId, int flags, Object rawTlMsg) {
        if (rawTlMsg != null) {
            try {
                Object fromPeer = readMappedObject(rawTlMsg, "TLRPC$Message", "from_id");
                if (fromPeer != null) {
                    long uid = readMappedLong(fromPeer, "TLRPC$Peer", "user_id");
                    if (uid != 0L) return uid;
                    long cid = readMappedLong(fromPeer, "TLRPC$Peer", "channel_id");
                    if (cid != 0L) return -cid;
                    long gid = readMappedLong(fromPeer, "TLRPC$Peer", "chat_id");
                    if (gid != 0L) return -gid;
                }
            } catch (Throwable ignored) {}
        }
        boolean isOutgoing = (flags & 2) != 0;
        if (isOutgoing) {
            try {
                UserConfig uc = UserConfig.getInstance(account);
                if (uc != null && uc.get_UserConfig() != null) {
                    return uc.getClientUserId();
                }
            } catch (Throwable ignored) {}
        }
        return dialogId > 0L ? dialogId : 0L;
    }

    private static boolean isBotMessage(int account, long dialogId, int flags, Object rawTlMsg) {
        if (rawTlMsg != null && readMappedLong(rawTlMsg, "TLRPC$Message", "via_bot_id") != 0L) {
            return true;
        }
        long senderId = resolveSenderId(account, dialogId, flags, rawTlMsg);
        if (senderId <= 0L) return false;
        try {
            MessagesController mc = MessagesController.getInstance(account);
            if (mc == null || mc.getMessagesControllerObject() == null) return false;
            Object user = mc.getUser(senderId);
            if (user == null) return false;
            return readMappedBoolean(user, "TLRPC$User", "bot");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class PendingArchive {
        final VaultModels.DeletedEntry entry;
        final Object rawTlMsgForMedia;

        PendingArchive(VaultModels.DeletedEntry entry, Object rawTlMsgForMedia) {
            this.entry = entry;
            this.rawTlMsgForMedia = rawTlMsgForMedia;
        }
    }

    private static void persistPendingArchivesAsync(final List<PendingArchive> items) {
        if (items == null || items.isEmpty()) return;
        Handlers.STORAGE.post(() -> {
            VaultDatabase vaultDb = VaultDatabase.getInstance();
            if (vaultDb == null) return;
            List<VaultModels.DeletedEntry> resolved = new ArrayList<>(items.size());
            for (PendingArchive item : items) {
                if (item == null || item.entry == null) continue;
                VaultModels.DeletedEntry toSave = item.entry;
                if (item.rawTlMsgForMedia != null) {
                    String mediaPath = VaultMediaStore.backupMediaForMessage(
                            toSave.account, toSave.dialogId, toSave.msgId, item.rawTlMsgForMedia);
                    if (mediaPath != null && !mediaPath.isEmpty()) {
                        toSave = toSave.withMediaPath(mediaPath);
                    }
                }
                resolved.add(toSave);
            }
            vaultDb.saveDeletedEntriesBatchSync(resolved);
        });
    }

    private static VaultModels.DeletedEntry buildArchiveEntry(
            int account,
            long dialogId,
            int mid,
            int flags,
            boolean isChannel,
            long deletedAtMs,
            Object rawTlMsg,
            byte[] rawBytes) {
        long senderId = resolveSenderId(account, dialogId, flags, rawTlMsg);
        String senderName = resolvePeerTitleForAccount(account, senderId);
        String dialogTitle = resolvePeerTitleForAccount(account, dialogId);
        String text = "";
        String mediaSummary = "";
        long sentAtSec = 0L;

        if (rawTlMsg != null) {
            try {
                TLRPC.Message wrap = new TLRPC.Message(rawTlMsg);
                String rawText = wrap.getMessage();
                if (rawText != null) text = rawText.trim();
                int date = wrap.getDate();
                if (date > 0) sentAtSec = date;
            } catch (Throwable ignored) {}
            mediaSummary = describeMessageMedia(rawTlMsg);
        }

        return new VaultModels.DeletedEntry(
                account,
                dialogId,
                mid,
                senderId,
                senderName,
                dialogTitle,
                text,
                mediaSummary,
                sentAtSec,
                deletedAtMs,
                isChannel,
                rawBytes,
                "");
    }

    /**
     * Resolves a human-readable title/name for a user, group, or channel on a specific account.
     */
    public static String resolvePeerTitleForAccount(int account, long peerId) {
        if (peerId == 0L) return "";
        try {
            MessagesController mc = MessagesController.getInstance(account);
            if (mc == null || mc.getMessagesControllerObject() == null) return "";
            if (peerId > 0L) {
                Object user = mc.getUser(peerId);
                if (user != null) {
                    String name = formatUserName(user);
                    if (!name.isEmpty()) return name;
                }
            } else {
                Object chat = mc.getChat(-peerId);
                if (chat != null) {
                    Object title = readMappedObject(chat, "TLRPC$Chat", "title");
                    if (title instanceof String && !((String) title).trim().isEmpty()) {
                        return ((String) title).trim();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String formatUserName(Object user) {
        String first = readMappedString(user, "TLRPC$User", "first_name");
        String last = readMappedString(user, "TLRPC$User", "last_name");
        String joined = ((first != null ? first.trim() : "") + " " + (last != null ? last.trim() : "")).trim();
        if (!joined.isEmpty()) return joined;
        String username = readMappedString(user, "TLRPC$User", "username");
        if (username != null && !username.trim().isEmpty()) return "@" + username.trim();
        return "";
    }

    /**
     * Extracts a compact, human-readable media descriptor from a raw {@code TLRPC$Message}
     * (e.g. {@code [Photo]}, {@code [Voice]}, {@code [Document: report.pdf]}), supporting both
     * unobfuscated clients and R8-obfuscated TL classes.
     */
    public static String describeMessageMedia(Object rawTlMsg) {
        if (rawTlMsg == null) return "";
        try {
            Object media = readMappedObject(rawTlMsg, "TLRPC$Message", "media");
            if (media == null) return "";
            String clsName = media.getClass().getSimpleName().toLowerCase(Locale.US);
            if (clsName.contains("empty") || isMappedTlClass(media, "org.telegram.tgnet.TLRPC$TL_messageMediaEmpty")) {
                return "";
            }
            if (clsName.contains("photo") || readMappedObject(media, "TLRPC$MessageMedia", "photo") != null) {
                return "[Photo]";
            }
            if (clsName.contains("poll") || isMappedTlClass(media, "org.telegram.tgnet.TLRPC$TL_messageMediaPoll")) {
                return "[Poll]";
            }
            if (clsName.contains("geo") || clsName.contains("venue")
                    || readMappedObject(media, "TLRPC$MessageMedia", "geo") != null) {
                return "[Location]";
            }
            String contactPhone = readMappedString(media, "TLRPC$MessageMedia", "phone_number");
            if (clsName.contains("contact") || (contactPhone != null && !contactPhone.trim().isEmpty())) {
                return "[Contact]";
            }
            if (clsName.contains("dice") || isMappedTlClass(media, "org.telegram.tgnet.TLRPC$TL_messageMediaDice")) {
                return "[Dice]";
            }
            Object wp = readMappedObject(media, "TLRPC$MessageMedia", "webpage");
            if (clsName.contains("webpage") || wp != null) {
                String title = wp != null ? readStringField(wp, "title") : null;
                if (title != null && !title.trim().isEmpty()) {
                    return "[Link: " + trimTo(title.trim(), 40) + "]";
                }
                return "[Link]";
            }
            Object doc = readMappedObject(media, "TLRPC$MessageMedia", "document");
            if (clsName.contains("document") || doc != null) {
                String mime = doc != null ? readMappedString(doc, "TLRPC$Document", "mime_type") : null;
                String fileName = null;
                boolean isSticker = false;
                boolean isGif = false;
                boolean isVoice = readMappedBoolean(media, "TLRPC$MessageMedia", "voice");
                boolean isRound = readMappedBoolean(media, "TLRPC$MessageMedia", "round");
                boolean isAudio = false;
                boolean isVideo = readMappedBoolean(media, "TLRPC$MessageMedia", "video");

                if (mime != null) {
                    String lm = mime.toLowerCase(Locale.US);
                    if (lm.contains("sticker") || lm.contains("webp") || lm.contains("tgsticker")) isSticker = true;
                    else if (lm.equals("image/gif")) isGif = true;
                    else if (lm.startsWith("video/")) isVideo = true;
                    else if (lm.startsWith("audio/")) isAudio = true;
                }
                Object attrs = doc != null ? readMappedObject(doc, "TLRPC$Document", "attributes") : null;
                if (attrs instanceof List) {
                    for (Object attr : (List<?>) attrs) {
                        if (attr == null) continue;
                        String an = attr.getClass().getSimpleName().toLowerCase(Locale.US);
                        if (an.contains("sticker")) isSticker = true;
                        else if (an.contains("animated")) isGif = true;
                        else if (an.contains("audio")) {
                            if (readBooleanField(attr, "voice")) isVoice = true;
                            else isAudio = true;
                        } else if (an.contains("video")) {
                            if (readBooleanField(attr, "round_message")) isRound = true;
                            else isVideo = true;
                        } else if (an.contains("filename")) {
                            String fn = readStringField(attr, "file_name");
                            if (fn != null && !fn.trim().isEmpty()) fileName = fn.trim();
                        }
                    }
                }
                if (isSticker) return "[Sticker]";
                if (isVoice) return "[Voice]";
                if (isRound) return "[Video Note]";
                if (isGif) return "[GIF]";
                if (isVideo) return "[Video]";
                if (isAudio) return fileName != null ? "[Audio: " + trimTo(fileName, 40) + "]" : "[Audio]";
                return fileName != null ? "[File: " + trimTo(fileName, 40) + "]" : "[Document]";
            }
            if (clsName.contains("story") || readMappedObject(media, "TLRPC$MessageMedia", "storyItem") != null) {
                return "[Story]";
            }
            if (clsName.contains("giveaway")) return "[Giveaway]";
            return "[Media]";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isMappedTlClass(Object obj, String tlClass) {
        if (obj == null) return false;
        String resolved = Obfuscate.getClassName(tlClass);
        return resolved != null && resolved.equals(obj.getClass().getName());
    }

    private static String trimTo(String s, int max) {
        return s.length() <= max ? s : (s.substring(0, max - 1) + "\u2026");
    }

    private static Object readMappedObject(Object obj, String tlOwner, String field) {
        if (obj == null) return null;
        String mapped = Obfuscate.getFieldName(tlOwner, field);
        Field f = mapped != null ? ReflectHelper.findFieldIfExists(obj.getClass(), mapped) : null;
        if (f == null && !field.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), field);
        }
        if (f == null) return null;
        try {
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readMappedString(Object obj, String tlOwner, String field) {
        Object v = readMappedObject(obj, tlOwner, field);
        return v instanceof String ? (String) v : null;
    }

    private static long readMappedLong(Object obj, String tlOwner, String field) {
        if (obj == null) return 0L;
        String mapped = Obfuscate.getFieldName(tlOwner, field);
        Field f = mapped != null ? ReflectHelper.findFieldIfExists(obj.getClass(), mapped) : null;
        if (f == null && !field.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), field);
        }
        if (f == null || f.getType() != long.class) return 0L;
        try {
            f.setAccessible(true);
            return f.getLong(obj);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean readMappedBoolean(Object obj, String tlOwner, String field) {
        if (obj == null) return false;
        String mapped = Obfuscate.getFieldName(tlOwner, field);
        Field f = mapped != null ? ReflectHelper.findFieldIfExists(obj.getClass(), mapped) : null;
        if (f == null && !field.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(obj.getClass(), field);
        }
        if (f == null || f.getType() != boolean.class) return false;
        try {
            f.setAccessible(true);
            return f.getBoolean(obj);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object readObjectField(Object obj, String name) {
        Field f = obj != null ? ReflectHelper.findFieldIfExists(obj.getClass(), name) : null;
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

    private static boolean readBooleanField(Object obj, String name) {
        Field f = obj != null ? ReflectHelper.findFieldIfExists(obj.getClass(), name) : null;
        if (f == null || f.getType() != boolean.class) return false;
        try {
            f.setAccessible(true);
            return f.getBoolean(obj);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void markInMemoryDialogMessages(int account, long dialogId, long channelId, ArrayList<Integer> msgIds) {
        if (msgIds == null || msgIds.isEmpty()) return;
        try {
            MessagesController mc = MessagesController.getInstance(account);
            if (mc == null || mc.getMessagesControllerObject() == null) return;
            Set<Integer> targetIds = new HashSet<>(msgIds);
            if (channelId == 0L) {
                SparseArray<Object> byIds = mc.getDialogMessagesByIds();
                if (byIds != null) {
                    for (int id : msgIds) {
                        Object msgObj = byIds.get(id);
                        if (msgObj != null) {
                            TLRPC.Message owner = new MessageObject(msgObj).getMessageOwner();
                            if (owner != null && owner.get_Message() != null) {
                                owner.setFlags(owner.getFlags() | ShowDeletedMessages.FLAG_DELETED);
                            }
                        }
                    }
                }
            }
            if (dialogId != 0L) {
                LongSparseArray dialogMessage = mc.getDialogMessage();
                ArrayList<Object> list = dialogMessage != null ? dialogMessage.get(dialogId) : null;
                if (list != null && !list.isEmpty()) {
                    for (Object msgObj : list) {
                        try {
                            TLRPC.Message owner = new MessageObject(msgObj).getMessageOwner();
                            if (owner != null && owner.get_Message() != null && targetIds.contains(owner.getId())) {
                                owner.setFlags(owner.getFlags() | ShowDeletedMessages.FLAG_DELETED);
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void pruneInMemoryMessages(int account, long dialogId, long channelId, ArrayList<Integer> msgIds) {
        if (msgIds == null || msgIds.isEmpty()) return;
        try {
            MessagesController mc = MessagesController.getInstance(account);
            if (mc == null || mc.getMessagesControllerObject() == null) return;

            if (channelId == 0) {
                SparseArray<Object> byIds = mc.getDialogMessagesByIds();
                if (byIds != null) {
                    for (int id : msgIds) {
                        byIds.remove(id);
                    }
                }
            }
            if (dialogId != 0) {
                LongSparseArray dialogMessage = mc.getDialogMessage();
                ArrayList<Object> list = dialogMessage != null ? dialogMessage.get(dialogId) : null;
                if (list != null && !list.isEmpty()) {
                    Set<Integer> targetIds = new HashSet<>(msgIds);
                    for (int i = list.size() - 1; i >= 0; i--) {
                        try {
                            int ownerId = new MessageObject(list.get(i)).getMessageOwner().getId();
                            if (targetIds.contains(ownerId)) {
                                list.remove(i);
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void postToStorage(MessagesStorage messagesStorage, Runnable task) {
        try {
            DispatchQueue queue = messagesStorage.getStorageQueue();
            if (queue != null) {
                queue.postRunnable(task);
                return;
            }
        } catch (Throwable ignored) {}

        try {
            Handlers.STORAGE.post(task);
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    public static Handler getStorage() {
        return Handlers.STORAGE;
    }

}
