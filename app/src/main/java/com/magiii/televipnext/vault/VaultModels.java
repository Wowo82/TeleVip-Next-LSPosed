package com.magiii.televipnext.vault;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable domain models shared across {@link VaultDatabase}, {@link VaultBackupCodec},
 * message hooks, and Vault UI screens.
 */
public final class VaultModels {

    private VaultModels() {}

    public static final class DeletedEntry {
        public final int account;
        public final long dialogId;
        public final int msgId;
        public final long senderId;
        public final String senderName;
        public final String dialogTitle;
        public final String messageText;
        public final String mediaSummary;
        public final long sentAtSec;
        public final long deletedAtMs;
        public final boolean isChannel;
        public final byte[] rawData;
        public final String mediaPath;

        public DeletedEntry(
                int account,
                long dialogId,
                int msgId,
                long senderId,
                String senderName,
                String dialogTitle,
                String messageText,
                String mediaSummary,
                long sentAtSec,
                long deletedAtMs,
                boolean isChannel,
                byte[] rawData) {
            this(account, dialogId, msgId, senderId, senderName, dialogTitle,
                    messageText, mediaSummary, sentAtSec, deletedAtMs, isChannel, rawData, "");
        }

        public DeletedEntry(
                int account,
                long dialogId,
                int msgId,
                long senderId,
                String senderName,
                String dialogTitle,
                String messageText,
                String mediaSummary,
                long sentAtSec,
                long deletedAtMs,
                boolean isChannel,
                byte[] rawData,
                String mediaPath) {
            this.account = account;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.senderId = senderId;
            this.senderName = safe(senderName);
            this.dialogTitle = safe(dialogTitle);
            this.messageText = safe(messageText);
            this.mediaSummary = safe(mediaSummary);
            this.sentAtSec = sentAtSec;
            this.deletedAtMs = deletedAtMs;
            this.isChannel = isChannel;
            this.rawData = rawData;
            this.mediaPath = safe(mediaPath);
        }

        public DeletedEntry withMediaPath(String newMediaPath) {
            return new DeletedEntry(
                    account, dialogId, msgId, senderId, senderName, dialogTitle,
                    messageText, mediaSummary, sentAtSec, deletedAtMs, isChannel,
                    rawData, newMediaPath);
        }
    }

    /**
     * Single edit transition recorded for a message: {@code oldText -> currentText} at {@code editedAtMs}.
     */
    public static final class EditedRecord {
        public final int account;
        public final long dialogId;
        public final int msgId;
        public final int version;
        public final long senderId;
        public final String senderName;
        public final String dialogTitle;
        public final String oldText;
        public final String currentText;
        public final long editedAtMs;
        public final boolean isChannel;

        public EditedRecord(
                int account,
                long dialogId,
                int msgId,
                int version,
                long senderId,
                String senderName,
                String dialogTitle,
                String oldText,
                String currentText,
                long editedAtMs,
                boolean isChannel) {
            this.account = account;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.version = version;
            this.senderId = senderId;
            this.senderName = safe(senderName);
            this.dialogTitle = safe(dialogTitle);
            this.oldText = safe(oldText);
            this.currentText = safe(currentText);
            this.editedAtMs = editedAtMs;
            this.isChannel = isChannel;
        }
    }

    /**
     * Grouped summary of an edited message for list browsing in the Vault UI.
     */
    public static final class EditedMessageSummary {
        public final int account;
        public final long dialogId;
        public final int msgId;
        public final long senderId;
        public final String senderName;
        public final String dialogTitle;
        public final String previousText;
        public final String latestText;
        public final int editCount;
        public final long latestEditedAtMs;
        public final boolean isChannel;

        public EditedMessageSummary(
                int account,
                long dialogId,
                int msgId,
                long senderId,
                String senderName,
                String dialogTitle,
                String previousText,
                String latestText,
                int editCount,
                long latestEditedAtMs,
                boolean isChannel) {
            this.account = account;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.senderId = senderId;
            this.senderName = safe(senderName);
            this.dialogTitle = safe(dialogTitle);
            this.previousText = safe(previousText);
            this.latestText = safe(latestText);
            this.editCount = editCount;
            this.latestEditedAtMs = latestEditedAtMs;
            this.isChannel = isChannel;
        }
    }

    public static final class DialogSummary {
        public final long dialogId;
        public final String dialogTitle;
        public final int count;
        public final long latestAtMs;

        public DialogSummary(long dialogId, String dialogTitle, int count, long latestAtMs) {
            this.dialogId = dialogId;
            this.dialogTitle = safe(dialogTitle);
            this.count = count;
            this.latestAtMs = latestAtMs;
        }
    }

    public static final class VaultStats {
        public final int deletedCount;
        public final int deletedDialogs;
        public final int editedMessageCount;
        public final int editedVersionCount;
        public final int editedDialogs;
        public final long dbBytes;
        public final long mediaBytes;

        public VaultStats(
                int deletedCount,
                int deletedDialogs,
                int editedMessageCount,
                int editedVersionCount,
                int editedDialogs,
                long dbBytes,
                long mediaBytes) {
            this.deletedCount = deletedCount;
            this.deletedDialogs = deletedDialogs;
            this.editedMessageCount = editedMessageCount;
            this.editedVersionCount = editedVersionCount;
            this.editedDialogs = editedDialogs;
            this.dbBytes = Math.max(0L, dbBytes);
            this.mediaBytes = Math.max(0L, mediaBytes);
        }

        public long totalBytes() {
            return dbBytes + mediaBytes;
        }

        public int totalItems() {
            return deletedCount + editedMessageCount;
        }
    }

    /**
     * Pure value record for a shadow-banned Telegram peer stored in account-scoped Vault backups.
     */
    public static final class ShadowBanItem {
        public final long peerId;
        public final String username;
        public final String displayName;

        public ShadowBanItem(long peerId, String username, String displayName) {
            this.peerId = peerId;
            this.username = safe(username);
            this.displayName = safe(displayName);
        }
    }

    /**
     * Pure value record for an account-scoped Telegram chat reference (dialog ID + label).
     */
    public static final class ChatRefItem {
        public final long dialogId;
        public final String title;

        public ChatRefItem(long dialogId, String title) {
            this.dialogId = dialogId;
            this.title = safe(title);
        }
    }

    /**
     * Account-scoped personal state tied strictly to one Telegram account
     * ({@code dialog_id}s, {@code peer_id}s, and per-account folder slot).
     * Never exported inside portable app-wide Settings backups.
     */
    public static final class AccountState {
        public final List<Long> localPinnedDialogs;
        /** Custom position of the "All" folder tab for this account, or {@code -1} if unset. */
        public final int localAllChatsIndex;
        public final Map<Long, String> deletedExcludedChats;
        public final List<ShadowBanItem> filterShadowBans;
        public final List<ChatRefItem> filterWhitelistedChats;

        public AccountState(
                List<Long> localPinnedDialogs,
                int localAllChatsIndex,
                Map<Long, String> deletedExcludedChats,
                List<ShadowBanItem> filterShadowBans,
                List<ChatRefItem> filterWhitelistedChats) {
            this.localPinnedDialogs = localPinnedDialogs != null
                    ? Collections.unmodifiableList(new ArrayList<>(localPinnedDialogs))
                    : Collections.emptyList();
            this.localAllChatsIndex = localAllChatsIndex > 0 ? localAllChatsIndex : -1;
            this.deletedExcludedChats = deletedExcludedChats != null
                    ? Collections.unmodifiableMap(new LinkedHashMap<>(deletedExcludedChats))
                    : Collections.emptyMap();
            this.filterShadowBans = filterShadowBans != null
                    ? Collections.unmodifiableList(new ArrayList<>(filterShadowBans))
                    : Collections.emptyList();
            this.filterWhitelistedChats = filterWhitelistedChats != null
                    ? Collections.unmodifiableList(new ArrayList<>(filterWhitelistedChats))
                    : Collections.emptyList();
        }

        public static AccountState empty() {
            return new AccountState(null, -1, null, null, null);
        }

        public boolean isEmpty() {
            return totalItemCount() == 0;
        }

        public int totalItemCount() {
            return localPinnedDialogs.size()
                    + (localAllChatsIndex > 0 ? 1 : 0)
                    + deletedExcludedChats.size()
                    + filterShadowBans.size()
                    + filterWhitelistedChats.size();
        }
    }

    private static String safe(String s) {
        return s != null ? s : "";
    }
}
