package com.magiii.televipnext.Database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.utils.Utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Independent WAL-enabled SQLite archive for deleted messages ({@code TeleVip/deletedMessages.db}).
 * Stores text/media snapshots, sender metadata, exact deletion timestamps, and raw serialized
 * {@code TLRPC$Message} blobs so deleted messages survive Telegram cache clears and support
 * in-chat deletion details, archive browsing, JSON backup/import, and {@code messages_v2} restoration.
 */
public class DeletedMessageDatabase extends SQLiteOpenHelper {

    private static final int DB_VERSION = 2;
    private static final String DB_NAME = "deletedMessages.db";
    private static final String TABLE = "deleted_messages";
    private static final int MAX_EXPORT_RAW_BYTES = 64 * 1024;
    private static final int MAX_CACHE_ENTRIES = 8192;

    private static volatile DeletedMessageDatabase instance;
    private static volatile boolean cacheWarmed = false;

    // Lock-free UI-thread lookup: "account:dialogId:msgId" and "account:0:msgId" -> deletedAtMs
    private static final ConcurrentHashMap<String, Long> DELETED_AT_CACHE = new ConcurrentHashMap<>();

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
            this.senderName = senderName != null ? senderName : "";
            this.dialogTitle = dialogTitle != null ? dialogTitle : "";
            this.messageText = messageText != null ? messageText : "";
            this.mediaSummary = mediaSummary != null ? mediaSummary : "";
            this.sentAtSec = sentAtSec;
            this.deletedAtMs = deletedAtMs;
            this.isChannel = isChannel;
            this.rawData = rawData;
            this.mediaPath = mediaPath != null ? mediaPath : "";
        }
    }

    public static final class DialogSummary {
        public final long dialogId;
        public final String dialogTitle;
        public final int count;
        public final long latestDeletedAtMs;

        public DialogSummary(long dialogId, String dialogTitle, int count, long latestDeletedAtMs) {
            this.dialogId = dialogId;
            this.dialogTitle = dialogTitle != null ? dialogTitle : "";
            this.count = count;
            this.latestDeletedAtMs = latestDeletedAtMs;
        }
    }

    public static final class ArchiveStats {
        public final int totalMessages;
        public final int dialogCount;
        public final long dbSizeBytes;

        public ArchiveStats(int totalMessages, int dialogCount, long dbSizeBytes) {
            this.totalMessages = totalMessages;
            this.dialogCount = dialogCount;
            this.dbSizeBytes = dbSizeBytes;
        }
    }

    public DeletedMessageDatabase(Context context) {
        super(context, getDatabasePath(), null, DB_VERSION);
        try {
            setWriteAheadLoggingEnabled(true);
        } catch (Throwable ignored) {}
    }

    public static String getDatabasePath() {
        return new File(MessageStorage.getStorageFile(), DB_NAME).getAbsolutePath();
    }

    public static DeletedMessageDatabase getInstance() {
        DeletedMessageDatabase db = instance;
        if (db != null) return db;
        synchronized (DeletedMessageDatabase.class) {
            db = instance;
            if (db == null) {
                Context ctx = ApplicationLoaderHook.getApplicationContext();
                if (ctx == null) {
                    ctx = Utils.getCurrentActivity();
                }
                if (ctx != null) {
                    db = new DeletedMessageDatabase(ctx);
                    instance = db;
                }
            }
            return db;
        }
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                + "account INTEGER NOT NULL, "
                + "dialog_id INTEGER NOT NULL, "
                + "msg_id INTEGER NOT NULL, "
                + "sender_id INTEGER DEFAULT 0, "
                + "sender_name TEXT DEFAULT '', "
                + "dialog_title TEXT DEFAULT '', "
                + "message_text TEXT DEFAULT '', "
                + "media_summary TEXT DEFAULT '', "
                + "sent_at INTEGER DEFAULT 0, "
                + "deleted_at INTEGER NOT NULL, "
                + "is_channel INTEGER DEFAULT 0, "
                + "raw_data BLOB, "
                + "media_path TEXT DEFAULT '', "
                + "PRIMARY KEY (account, dialog_id, msg_id)"
                + ");");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_del_deleted_at ON " + TABLE + " (deleted_at DESC);");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_del_acc_dialog ON " + TABLE + " (account, dialog_id, deleted_at DESC);");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        onCreate(db);
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN media_path TEXT DEFAULT '';");
            } catch (Throwable ignored) {}
        }
    }

    public static void warmCacheAsync() {
        if (cacheWarmed) return;
        cacheWarmed = true;
        try {
            MessageStorage.getStorage().post(() -> {
                DeletedMessageDatabase db = getInstance();
                if (db == null) return;
                db.loadRecentTimestampsIntoCache();
            });
        } catch (Throwable ignored) {}
    }

    private void loadRecentTimestampsIntoCache() {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT account, dialog_id, msg_id, deleted_at, is_channel FROM " + TABLE
                    + " ORDER BY deleted_at DESC LIMIT " + MAX_CACHE_ENTRIES, null);
            while (c.moveToNext()) {
                putTimestampCache(c.getInt(0), c.getLong(1), c.getInt(2), c.getLong(3), c.getInt(4) != 0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
    }

    public static long getCachedDeletedAtMs(int account, long dialogId, int msgId, boolean isChannel) {
        if (msgId <= 0) return 0L;
        if (dialogId != 0L) {
            Long exact = DELETED_AT_CACHE.get(cacheKey(account, dialogId, msgId));
            if (exact != null) return exact;
        }
        if (!isChannel) {
            Long byMsg = DELETED_AT_CACHE.get(cacheKey(account, 0L, msgId));
            if (byMsg != null) return byMsg;
        }
        return 0L;
    }

    public static void putTimestampCache(int account, long dialogId, int msgId, long deletedAtMs, boolean isChannel) {
        if (msgId <= 0 || deletedAtMs <= 0L) return;
        if (DELETED_AT_CACHE.size() > MAX_CACHE_ENTRIES * 2) {
            DELETED_AT_CACHE.clear();
        }
        if (dialogId != 0L) {
            DELETED_AT_CACHE.putIfAbsent(cacheKey(account, dialogId, msgId), deletedAtMs);
        }
        if (!isChannel) {
            DELETED_AT_CACHE.putIfAbsent(cacheKey(account, 0L, msgId), deletedAtMs);
        }
    }

    private static void removeTimestampCache(int account, long dialogId, int msgId, boolean isChannel) {
        if (dialogId != 0L) {
            DELETED_AT_CACHE.remove(cacheKey(account, dialogId, msgId));
        }
        if (!isChannel) {
            DELETED_AT_CACHE.remove(cacheKey(account, 0L, msgId));
        }
    }

    private static String cacheKey(int account, long dialogId, int msgId) {
        return account + ":" + dialogId + ":" + msgId;
    }

    public void saveEntrySync(DeletedEntry entry) {
        if (entry == null || entry.msgId <= 0) return;
        putTimestampCache(entry.account, entry.dialogId, entry.msgId, entry.deletedAtMs, entry.isChannel);
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("account", entry.account);
            cv.put("dialog_id", entry.dialogId);
            cv.put("msg_id", entry.msgId);
            cv.put("sender_id", entry.senderId);
            cv.put("sender_name", entry.senderName);
            cv.put("dialog_title", entry.dialogTitle);
            cv.put("message_text", entry.messageText);
            cv.put("media_summary", entry.mediaSummary);
            cv.put("sent_at", entry.sentAtSec);
            cv.put("deleted_at", entry.deletedAtMs);
            cv.put("is_channel", entry.isChannel ? 1 : 0);
            if (entry.rawData != null && entry.rawData.length > 0) {
                cv.put("raw_data", entry.rawData);
            }
            cv.put("media_path", entry.mediaPath);
            long inserted = db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_IGNORE);
            if (inserted == -1L) {
                // Keep original deleted_at, only enrich empty fields or missing raw_data/media_path
                ContentValues patch = new ContentValues();
                if (!entry.messageText.isEmpty()) patch.put("message_text", entry.messageText);
                if (!entry.mediaSummary.isEmpty()) patch.put("media_summary", entry.mediaSummary);
                if (!entry.senderName.isEmpty()) patch.put("sender_name", entry.senderName);
                if (!entry.dialogTitle.isEmpty()) patch.put("dialog_title", entry.dialogTitle);
                if (entry.senderId != 0L) patch.put("sender_id", entry.senderId);
                if (entry.sentAtSec > 0L) patch.put("sent_at", entry.sentAtSec);
                if (entry.rawData != null && entry.rawData.length > 0) patch.put("raw_data", entry.rawData);
                if (!entry.mediaPath.isEmpty()) patch.put("media_path", entry.mediaPath);
                if (patch.size() > 0) {
                    db.update(TABLE, patch, "account = ? AND dialog_id = ? AND msg_id = ?",
                            new String[]{String.valueOf(entry.account), String.valueOf(entry.dialogId), String.valueOf(entry.msgId)});
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    public DeletedEntry getEntry(int account, long dialogId, int msgId, boolean isChannel) {
        if (msgId <= 0) return null;
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            if (dialogId != 0L) {
                c = db.rawQuery("SELECT account, dialog_id, msg_id, sender_id, sender_name, dialog_title, "
                                + "message_text, media_summary, sent_at, deleted_at, is_channel, media_path, raw_data FROM " + TABLE
                                + " WHERE account = ? AND dialog_id = ? AND msg_id = ? LIMIT 1",
                        new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msgId)});
                if (c.moveToFirst()) return readEntry(c, true);
                c.close();
                c = null;
            }
            if (!isChannel) {
                c = db.rawQuery("SELECT account, dialog_id, msg_id, sender_id, sender_name, dialog_title, "
                                + "message_text, media_summary, sent_at, deleted_at, is_channel, media_path, raw_data FROM " + TABLE
                                + " WHERE account = ? AND is_channel = 0 AND msg_id = ? ORDER BY deleted_at DESC LIMIT 1",
                        new String[]{String.valueOf(account), String.valueOf(msgId)});
                if (c.moveToFirst()) return readEntry(c, true);
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    public List<DeletedEntry> listEntries(int account, long filterDialogId, String searchQuery, int limit, int offset) {
        List<DeletedEntry> out = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            StringBuilder sql = new StringBuilder(
                    "SELECT account, dialog_id, msg_id, sender_id, sender_name, dialog_title, "
                            + "message_text, media_summary, sent_at, deleted_at, is_channel, media_path FROM " + TABLE
                            + " WHERE account = ?");
            List<String> args = new ArrayList<>();
            args.add(String.valueOf(account));
            if (filterDialogId != 0L) {
                sql.append(" AND dialog_id = ?");
                args.add(String.valueOf(filterDialogId));
            }
            String q = searchQuery != null ? searchQuery.trim() : "";
            if (!q.isEmpty()) {
                sql.append(" AND (message_text LIKE ? OR sender_name LIKE ? OR dialog_title LIKE ? OR media_summary LIKE ?)");
                String like = "%" + q + "%";
                args.add(like);
                args.add(like);
                args.add(like);
                args.add(like);
            }
            sql.append(" ORDER BY deleted_at DESC LIMIT ? OFFSET ?");
            args.add(String.valueOf(Math.max(1, limit)));
            args.add(String.valueOf(Math.max(0, offset)));

            c = db.rawQuery(sql.toString(), args.toArray(new String[0]));
            while (c.moveToNext()) {
                out.add(readEntry(c, false));
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    public List<DeletedEntry> listEntriesWithRawData(int account, long filterDialogId, int limit) {
        List<DeletedEntry> out = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            StringBuilder sql = new StringBuilder(
                    "SELECT account, dialog_id, msg_id, sender_id, sender_name, dialog_title, "
                            + "message_text, media_summary, sent_at, deleted_at, is_channel, media_path, raw_data FROM " + TABLE
                            + " WHERE account = ?");
            List<String> args = new ArrayList<>();
            args.add(String.valueOf(account));
            if (filterDialogId != 0L) {
                sql.append(" AND dialog_id = ?");
                args.add(String.valueOf(filterDialogId));
            }
            sql.append(" ORDER BY deleted_at DESC LIMIT ?");
            args.add(String.valueOf(Math.max(1, limit)));
            c = db.rawQuery(sql.toString(), args.toArray(new String[0]));
            while (c.moveToNext()) {
                out.add(readEntry(c, true));
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    public List<DialogSummary> listDialogsWithCounts(int account) {
        List<DialogSummary> out = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT dialog_id, MAX(dialog_title), COUNT(*), MAX(deleted_at) FROM " + TABLE
                            + " WHERE account = ? GROUP BY dialog_id ORDER BY MAX(deleted_at) DESC LIMIT 60",
                    new String[]{String.valueOf(account)});
            while (c.moveToNext()) {
                out.add(new DialogSummary(c.getLong(0), c.getString(1), c.getInt(2), c.getLong(3)));
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    public ArchiveStats getStats(int account) {
        int total = 0;
        int dialogs = 0;
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT COUNT(*), COUNT(DISTINCT dialog_id) FROM " + TABLE + " WHERE account = ?",
                    new String[]{String.valueOf(account)});
            if (c.moveToFirst()) {
                total = c.getInt(0);
                dialogs = c.getInt(1);
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        long size = 0L;
        try {
            File f = new File(getDatabasePath());
            if (f.exists()) size = f.length();
            size += DeletedMediaVault.getTotalMediaBytes();
        } catch (Throwable ignored) {}
        return new ArchiveStats(total, dialogs, size);
    }

    private static List<String> queryMediaPaths(SQLiteDatabase db, String where, String[] args) {
        List<String> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT media_path FROM " + TABLE + " WHERE " + where
                    + " AND media_path IS NOT NULL AND media_path != ''", args);
            while (c.moveToNext()) {
                String p = c.getString(0);
                if (p != null && !p.isEmpty()) out.add(p);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    public int deleteEntry(int account, long dialogId, int msgId, boolean isChannel) {
        removeTimestampCache(account, dialogId, msgId, isChannel);
        try {
            SQLiteDatabase db = getWritableDatabase();
            String where;
            String[] args;
            if (dialogId != 0L) {
                where = "account = ? AND dialog_id = ? AND msg_id = ?";
                args = new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msgId)};
            } else if (!isChannel) {
                where = "account = ? AND is_channel = 0 AND msg_id = ?";
                args = new String[]{String.valueOf(account), String.valueOf(msgId)};
            } else {
                return 0;
            }
            List<String> mediaPaths = queryMediaPaths(db, where, args);
            int removed = db.delete(TABLE, where, args);
            DeletedMediaVault.deleteFilesSafe(mediaPaths);
            return removed;
        } catch (Throwable t) {
            Logger.e(t);
            return 0;
        }
    }

    public int deleteDialogEntries(int account, long dialogId) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            String where = "account = ? AND dialog_id = ?";
            String[] args = new String[]{String.valueOf(account), String.valueOf(dialogId)};
            List<String> mediaPaths = queryMediaPaths(db, where, args);
            int removed = db.delete(TABLE, where, args);
            if (removed > 0) {
                String prefix = account + ":" + dialogId + ":";
                DELETED_AT_CACHE.keySet().removeIf(k -> k.startsWith(prefix));
            }
            DeletedMediaVault.deleteFilesSafe(mediaPaths);
            return removed;
        } catch (Throwable t) {
            Logger.e(t);
            return 0;
        }
    }

    public int clearAccount(int account) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            String where = "account = ?";
            String[] args = new String[]{String.valueOf(account)};
            List<String> mediaPaths = queryMediaPaths(db, where, args);
            int removed = db.delete(TABLE, where, args);
            String prefix = account + ":";
            DELETED_AT_CACHE.keySet().removeIf(k -> k.startsWith(prefix));
            DeletedMediaVault.deleteFilesSafe(mediaPaths);
            return removed;
        } catch (Throwable t) {
            Logger.e(t);
            return 0;
        }
    }

    public int pruneExpired(int ttlDays) {
        if (ttlDays <= 0) return 0;
        long cutoff = System.currentTimeMillis() - ttlDays * 24L * 60L * 60L * 1000L;
        try {
            SQLiteDatabase db = getWritableDatabase();
            String where = "deleted_at < ?";
            String[] args = new String[]{String.valueOf(cutoff)};
            List<String> mediaPaths = queryMediaPaths(db, where, args);
            int removed = db.delete(TABLE, where, args);
            if (removed > 0) {
                DELETED_AT_CACHE.entrySet().removeIf(e -> e.getValue() < cutoff);
            }
            DeletedMediaVault.deleteFilesSafe(mediaPaths);
            return removed;
        } catch (Throwable t) {
            Logger.e(t);
            return 0;
        }
    }

    private static DeletedEntry readEntry(Cursor c, boolean includeRaw) {
        String mediaPath = c.getString(11);
        byte[] raw = includeRaw ? c.getBlob(12) : null;
        return new DeletedEntry(
                c.getInt(0),
                c.getLong(1),
                c.getInt(2),
                c.getLong(3),
                c.getString(4),
                c.getString(5),
                c.getString(6),
                c.getString(7),
                c.getLong(8),
                c.getLong(9),
                c.getInt(10) != 0,
                raw,
                mediaPath
        );
    }

    // -------------------------------------------------------------------------
    // Pure-Java JSON Backup Export / Import (zero org.json stub dependency)
    // -------------------------------------------------------------------------

    public static String exportEntriesToJson(List<DeletedEntry> entries) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\n  \"version\": 1,\n  \"exported_at\": ")
                .append(System.currentTimeMillis())
                .append(",\n  \"entries\": [");
        if (entries != null && !entries.isEmpty()) {
            boolean wroteAny = false;
            for (DeletedEntry e : entries) {
                if (e == null) continue;
                if (wroteAny) sb.append(',');
                wroteAny = true;
                sb.append("\n    {");
                sb.append("\"account\":").append(e.account);
                sb.append(",\"dialog_id\":").append(e.dialogId);
                sb.append(",\"msg_id\":").append(e.msgId);
                sb.append(",\"sender_id\":").append(e.senderId);
                sb.append(",\"sender_name\":\"").append(escapeJson(e.senderName)).append('"');
                sb.append(",\"dialog_title\":\"").append(escapeJson(e.dialogTitle)).append('"');
                sb.append(",\"message_text\":\"").append(escapeJson(e.messageText)).append('"');
                sb.append(",\"media_summary\":\"").append(escapeJson(e.mediaSummary)).append('"');
                sb.append(",\"sent_at\":").append(e.sentAtSec);
                sb.append(",\"deleted_at\":").append(e.deletedAtMs);
                sb.append(",\"is_channel\":").append(e.isChannel);
                if (e.rawData != null && e.rawData.length > 0 && e.rawData.length <= MAX_EXPORT_RAW_BYTES) {
                    sb.append(",\"raw_b64\":\"").append(Base64.getEncoder().encodeToString(e.rawData)).append('"');
                }
                sb.append('}');
            }
            sb.append("\n  ");
        }
        sb.append("]\n}\n");
        return sb.toString();
    }

    /**
     * Reads UTF-8 text from {@code in} up to {@code maxBytes}. Returns {@code null} if the
     * stream exceeds {@code maxBytes} so accidentally selecting a huge non-JSON file never OOMs.
     */
    public static String readUtf8Stream(InputStream in, int maxBytes) throws IOException {
        if (in == null || maxBytes <= 0) return null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                return null;
            }
            baos.write(buf, 0, n);
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    public static List<DeletedEntry> parseEntriesFromJson(String json, int overrideAccount) {
        List<DeletedEntry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        int entriesIdx = json.indexOf("\"entries\"");
        int arrStart = entriesIdx >= 0 ? json.indexOf('[', entriesIdx) : json.indexOf('[');
        if (arrStart < 0) return out;

        int i = arrStart + 1;
        int len = json.length();
        while (i < len) {
            char ch = json.charAt(i);
            if (ch == ']') break;
            if (ch == '{') {
                int objEnd = findMatchingBrace(json, i);
                if (objEnd < 0) break;
                DeletedEntry parsed = parseSingleObject(json.substring(i + 1, objEnd), overrideAccount);
                if (parsed != null && parsed.msgId > 0) {
                    out.add(parsed);
                }
                i = objEnd + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    private static int findMatchingBrace(String s, int openIdx) {
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
            } else {
                if (c == '"') {
                    inStr = true;
                } else if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) return i;
                }
            }
        }
        return -1;
    }

    private static DeletedEntry parseSingleObject(String body, int overrideAccount) {
        Map<String, String> fields = new LinkedHashMap<>();
        int i = 0;
        int len = body.length();
        while (i < len) {
            while (i < len && (body.charAt(i) <= ' ' || body.charAt(i) == ',')) i++;
            if (i >= len || body.charAt(i) != '"') break;
            int[] keyEnd = new int[1];
            String key = readJsonString(body, i, keyEnd);
            i = keyEnd[0];
            while (i < len && (body.charAt(i) <= ' ' || body.charAt(i) == ':')) i++;
            if (i >= len) break;
            if (body.charAt(i) == '"') {
                int[] valEnd = new int[1];
                String val = readJsonString(body, i, valEnd);
                fields.put(key, val);
                i = valEnd[0];
            } else {
                int start = i;
                while (i < len && body.charAt(i) != ',' && body.charAt(i) != '}') i++;
                fields.put(key, body.substring(start, i).trim());
            }
        }
        int msgId = (int) parseLongSafe(fields.get("msg_id"), 0L);
        if (msgId <= 0) return null;
        int account = overrideAccount >= 0 ? overrideAccount : (int) parseLongSafe(fields.get("account"), 0L);
        long dialogId = parseLongSafe(fields.get("dialog_id"), 0L);
        long senderId = parseLongSafe(fields.get("sender_id"), 0L);
        long sentAt = parseLongSafe(fields.get("sent_at"), 0L);
        long deletedAt = parseLongSafe(fields.get("deleted_at"), System.currentTimeMillis());
        boolean isChannel = "true".equalsIgnoreCase(fields.get("is_channel"))
                || "1".equals(fields.get("is_channel"));
        byte[] raw = null;
        String b64 = fields.get("raw_b64");
        if (b64 != null && !b64.isEmpty()) {
            try {
                raw = Base64.getDecoder().decode(b64);
            } catch (Throwable ignored) {}
        }
        return new DeletedEntry(
                account,
                dialogId,
                msgId,
                senderId,
                fields.get("sender_name"),
                fields.get("dialog_title"),
                fields.get("message_text"),
                fields.get("media_summary"),
                sentAt,
                deletedAt,
                isChannel,
                raw
        );
    }

    private static String readJsonString(String s, int quoteStart, int[] outNextIndex) {
        StringBuilder sb = new StringBuilder();
        int i = quoteStart + 1;
        int len = s.length();
        while (i < len) {
            char c = s.charAt(i++);
            if (c == '"') break;
            if (c == '\\' && i < len) {
                char esc = s.charAt(i++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (i + 4 <= len) {
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                                i += 4;
                            } catch (NumberFormatException ignored) {}
                        }
                        break;
                    default:
                        sb.append(esc);
                        break;
                }
            } else {
                sb.append(c);
            }
        }
        outNextIndex[0] = i;
        return sb.toString();
    }

    private static String escapeJson(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }

    private static long parseLongSafe(String raw, long def) {
        if (raw == null || raw.isEmpty()) return def;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
