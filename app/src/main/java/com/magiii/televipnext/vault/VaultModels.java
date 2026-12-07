package com.magiii.televipnext.vault;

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

    private static String safe(String s) {
        return s != null ? s : "";
    }
}
