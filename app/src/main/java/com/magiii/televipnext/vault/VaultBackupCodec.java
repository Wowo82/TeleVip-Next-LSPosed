package com.magiii.televipnext.vault;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magiii.televipnext.vault.VaultModels.DeletedEntry;
import com.magiii.televipnext.vault.VaultModels.EditedRecord;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Pure-Java portable export/import codec for TeleVip Next Vault backups.
 * <p>
 * Supports:
 * <ul>
 *     <li><b>Unified {@code .zip} bundle</b>: {@code vault.json} + optional {@code media/<file>} entries</li>
 *     <li><b>Standalone {@code .json}</b>: portable schema ({@code format = "televip_vault", version = 1})</li>
 * </ul>
 * Uses Gson + {@code java.util.zip} with zero Android stub dependencies so the entire codec is
 * strictly verified by JVM unit tests.
 */
public final class VaultBackupCodec {

    public static final String FORMAT_ID = "televip_vault";
    public static final int SCHEMA_VERSION = 1;
    public static final String ZIP_MANIFEST_ENTRY = "vault.json";
    public static final String ZIP_MEDIA_PREFIX = "media/";

    public static final int MAX_JSON_BYTES = 16 * 1024 * 1024;
    public static final int MAX_EXPORT_RAW_BYTES = 64 * 1024;
    public static final int MAX_ZIP_ENTRIES = 5000;
    private static final int COPY_BUF_BYTES = 16 * 1024;

    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static final class ExportResult {
        public final int deletedCount;
        public final int editedCount;
        public final int mediaFilesPacked;

        public ExportResult(int deletedCount, int editedCount, int mediaFilesPacked) {
            this.deletedCount = deletedCount;
            this.editedCount = editedCount;
            this.mediaFilesPacked = mediaFilesPacked;
        }
    }

    public static final class ImportBundle {
        public final boolean validFormat;
        public final List<DeletedEntry> deletedEntries;
        public final List<EditedRecord> editedRecords;
        public final int mediaRestoredCount;

        public ImportBundle(
                boolean validFormat,
                List<DeletedEntry> deletedEntries,
                List<EditedRecord> editedRecords,
                int mediaRestoredCount) {
            this.validFormat = validFormat;
            this.deletedEntries = deletedEntries != null ? deletedEntries : Collections.emptyList();
            this.editedRecords = editedRecords != null ? editedRecords : Collections.emptyList();
            this.mediaRestoredCount = mediaRestoredCount;
        }

        public static ImportBundle invalid() {
            return new ImportBundle(false, Collections.emptyList(), Collections.emptyList(), 0);
        }

        public int totalEntries() {
            return deletedEntries.size() + editedRecords.size();
        }
    }

    private VaultBackupCodec() {}

    // =========================================================================
    // EXPORT
    // =========================================================================

    /**
     * Serializes the selected Vault modules to canonical UTF-8 JSON.
     * Only sanitized media basenames (never absolute paths) are written when {@code includeMediaRefs} is true.
     */
    public static String serializeToJson(
            List<DeletedEntry> deletedEntries,
            List<EditedRecord> editedRecords,
            boolean includeMediaRefs) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT_ID);
        root.addProperty("version", SCHEMA_VERSION);
        root.addProperty("exported_at", System.currentTimeMillis());

        JsonObject modules = new JsonObject();

        JsonArray delArr = new JsonArray();
        if (deletedEntries != null) {
            for (DeletedEntry e : deletedEntries) {
                if (e == null || e.msgId <= 0) continue;
                JsonObject obj = new JsonObject();
                obj.addProperty("account", e.account);
                obj.addProperty("dialog_id", e.dialogId);
                obj.addProperty("msg_id", e.msgId);
                obj.addProperty("sender_id", e.senderId);
                obj.addProperty("sender_name", e.senderName);
                obj.addProperty("dialog_title", e.dialogTitle);
                obj.addProperty("message_text", e.messageText);
                obj.addProperty("media_summary", e.mediaSummary);
                obj.addProperty("sent_at", e.sentAtSec);
                obj.addProperty("deleted_at", e.deletedAtMs);
                obj.addProperty("is_channel", e.isChannel);
                if (e.rawData != null && e.rawData.length > 0 && e.rawData.length <= MAX_EXPORT_RAW_BYTES) {
                    obj.addProperty("raw_b64", Base64.getEncoder().encodeToString(e.rawData));
                }
                if (includeMediaRefs && !e.mediaPath.isEmpty()) {
                    File mf = new File(e.mediaPath);
                    if (mf.isFile() && mf.length() > 0L && mf.length() <= VaultMediaStore.MAX_FILE_BYTES) {
                        String safeName = VaultMediaStore.sanitizeMediaBasename(mf.getName());
                        if (safeName != null) {
                            obj.addProperty("media_file", safeName);
                        }
                    }
                }
                delArr.add(obj);
            }
        }
        modules.add("deleted_messages", delArr);

        JsonArray editArr = new JsonArray();
        if (editedRecords != null) {
            for (EditedRecord r : editedRecords) {
                if (r == null || r.dialogId == 0L || r.msgId <= 0 || r.oldText.isEmpty()) continue;
                JsonObject obj = new JsonObject();
                obj.addProperty("account", r.account);
                obj.addProperty("dialog_id", r.dialogId);
                obj.addProperty("msg_id", r.msgId);
                obj.addProperty("version", Math.max(1, r.version));
                obj.addProperty("sender_id", r.senderId);
                obj.addProperty("sender_name", r.senderName);
                obj.addProperty("dialog_title", r.dialogTitle);
                obj.addProperty("old_text", r.oldText);
                obj.addProperty("current_text", r.currentText);
                obj.addProperty("edited_at", r.editedAtMs);
                obj.addProperty("is_channel", r.isChannel);
                editArr.add(obj);
            }
        }
        modules.add("edited_messages", editArr);

        root.add("modules", modules);
        return PRETTY_GSON.toJson(root) + "\n";
    }

    /**
     * Writes a unified {@code .zip} Vault bundle ({@code vault.json} + optional {@code media/<file>}
     * attachments) directly to {@code out}.
     */
    public static ExportResult exportToZip(
            OutputStream out,
            List<DeletedEntry> deletedEntries,
            List<EditedRecord> editedRecords,
            boolean includeMedia) throws IOException {
        if (out == null) throw new IOException("Output stream is null");

        List<DeletedEntry> safeDel = new ArrayList<>();
        if (deletedEntries != null) {
            for (DeletedEntry e : deletedEntries) {
                if (e != null && e.msgId > 0) safeDel.add(e);
            }
        }
        List<EditedRecord> safeEdit = new ArrayList<>();
        if (editedRecords != null) {
            for (EditedRecord r : editedRecords) {
                if (r != null && r.dialogId != 0L && r.msgId > 0 && !r.oldText.isEmpty()) safeEdit.add(r);
            }
        }

        String manifestJson = serializeToJson(safeDel, safeEdit, includeMedia);
        byte[] manifestBytes = manifestJson.getBytes(StandardCharsets.UTF_8);

        int packedMedia = 0;
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            ZipEntry manifestEntry = new ZipEntry(ZIP_MANIFEST_ENTRY);
            zos.putNextEntry(manifestEntry);
            zos.write(manifestBytes);
            zos.closeEntry();

            if (includeMedia) {
                Set<String> packedNames = new HashSet<>();
                long totalPackedBytes = 0L;
                byte[] buf = new byte[COPY_BUF_BYTES];

                for (DeletedEntry e : safeDel) {
                    if (e == null || e.mediaPath.isEmpty()) continue;
                    File mf = new File(e.mediaPath);
                    if (!mf.isFile()) continue;
                    long len = mf.length();
                    if (len <= 0L || len > VaultMediaStore.MAX_FILE_BYTES) continue;
                    if (totalPackedBytes + len > VaultMediaStore.MAX_TOTAL_MEDIA_BYTES) continue;

                    String safeName = VaultMediaStore.sanitizeMediaBasename(mf.getName());
                    if (safeName == null || !packedNames.add(safeName)) continue;

                    ZipEntry mediaEntry = new ZipEntry(ZIP_MEDIA_PREFIX + safeName);
                    zos.putNextEntry(mediaEntry);
                    try (InputStream fis = new FileInputStream(mf)) {
                        int n;
                        while ((n = fis.read(buf)) != -1) {
                            zos.write(buf, 0, n);
                        }
                    }
                    zos.closeEntry();
                    totalPackedBytes += len;
                    packedMedia++;
                }
            }
            zos.finish();
        }

        return new ExportResult(safeDel.size(), safeEdit.size(), packedMedia);
    }

    // =========================================================================
    // IMPORT (AUTO-DETECTS .ZIP AND .JSON)
    // =========================================================================

    /**
     * Imports a Vault backup from {@code in}, automatically detecting whether the stream is a
     * {@code .zip} bundle ({@code PK\x03\x04}) or plain UTF-8 {@code .json}.
     * When {@code mediaDir} is non-null, any referenced {@code media/<file>} entries in a ZIP bundle
     * are safely restored inside {@code mediaDir} and linked onto the imported {@link DeletedEntry} rows.
     */
    public static ImportBundle importFromStream(
            InputStream in,
            int targetAccount,
            File mediaDir) throws IOException {
        if (in == null) return ImportBundle.invalid();
        BufferedInputStream bis = new BufferedInputStream(in, 8192);
        bis.mark(8);
        byte[] header = new byte[4];
        int read = readFully(bis, header);
        bis.reset();

        if (read >= 4
                && (header[0] & 0xFF) == 0x50
                && (header[1] & 0xFF) == 0x4B
                && (header[2] & 0xFF) == 0x03
                && (header[3] & 0xFF) == 0x04) {
            return importFromZipStream(bis, targetAccount, mediaDir);
        }

        String json = readUtf8StreamBounded(bis, MAX_JSON_BYTES);
        if (json == null || json.trim().isEmpty()) {
            return ImportBundle.invalid();
        }
        return parseFromJson(json, targetAccount, Collections.emptyMap());
    }

    private static ImportBundle importFromZipStream(
            InputStream in,
            int targetAccount,
            File mediaDir) throws IOException {
        String manifestJson = null;
        Map<String, File> stagedMedia = new HashMap<>();
        File stagingDir = null;
        if (mediaDir != null) {
            if (!mediaDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                mediaDir.mkdirs();
            }
            stagingDir = new File(mediaDir, ".vault_import_" + System.nanoTime());
            if (!stagingDir.mkdirs()) {
                stagingDir = null;
            }
        }
        int entryCount = 0;

        try {
            try (ZipInputStream zis = new ZipInputStream(in)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    entryCount++;
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        return ImportBundle.invalid();
                    }
                    if (entry.isDirectory()) {
                        zis.closeEntry();
                        continue;
                    }
                    String name = entry.getName();
                    if (!isSafeZipEntryPath(name)) {
                        zis.closeEntry();
                        continue;
                    }
                    if (ZIP_MANIFEST_ENTRY.equals(name)) {
                        manifestJson = readUtf8StreamBounded(zis, MAX_JSON_BYTES);
                    } else if (stagingDir != null && name.startsWith(ZIP_MEDIA_PREFIX)) {
                        String baseName = name.substring(ZIP_MEDIA_PREFIX.length());
                        String safeName = VaultMediaStore.sanitizeMediaBasename(baseName);
                        if (safeName != null && !stagedMedia.containsKey(safeName)) {
                            File staged = VaultMediaStore.restoreStreamToDir(
                                    stagingDir, safeName, zis,
                                    VaultMediaStore.MAX_FILE_BYTES,
                                    VaultMediaStore.MAX_TOTAL_MEDIA_BYTES);
                            if (staged != null) {
                                stagedMedia.put(safeName, staged);
                            }
                        }
                    }
                    zis.closeEntry();
                }
            } catch (Throwable t) {
                return ImportBundle.invalid();
            }

            if (manifestJson == null || manifestJson.trim().isEmpty()) {
                return ImportBundle.invalid();
            }

            // First validate manifest against staged files so invalid zips never mutate mediaDir
            ImportBundle parsed = parseFromJson(manifestJson, targetAccount, stagedMedia);
            if (!parsed.validFormat) {
                return ImportBundle.invalid();
            }

            if (mediaDir == null || stagedMedia.isEmpty()) {
                return new ImportBundle(true, parsed.deletedEntries, parsed.editedRecords, 0);
            }

            // Atomically commit only referenced media files into mediaDir (respecting total cap)
            Map<String, String> committedByStagedPath = new HashMap<>();
            List<DeletedEntry> committedDeleted = new ArrayList<>(parsed.deletedEntries.size());
            long currentMediaBytes = VaultMediaStore.computeDirBytes(mediaDir);

            for (DeletedEntry e : parsed.deletedEntries) {
                if (e.mediaPath.isEmpty()) {
                    committedDeleted.add(e);
                    continue;
                }
                String alreadyMoved = committedByStagedPath.get(e.mediaPath);
                if (alreadyMoved != null) {
                    committedDeleted.add(e.withMediaPath(alreadyMoved));
                    continue;
                }
                File stagedFile = new File(e.mediaPath);
                if (!stagedFile.isFile()) {
                    committedDeleted.add(e.withMediaPath(""));
                    continue;
                }
                File finalDst = new File(mediaDir, stagedFile.getName());
                long existingDstBytes = finalDst.isFile() ? finalDst.length() : 0L;
                long incomingBytes = stagedFile.length();
                if (currentMediaBytes - existingDstBytes + incomingBytes > VaultMediaStore.MAX_TOTAL_MEDIA_BYTES) {
                    committedDeleted.add(e.withMediaPath(""));
                    continue;
                }
                if (finalDst.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    finalDst.delete();
                }
                if (stagedFile.renameTo(finalDst)) {
                    currentMediaBytes = currentMediaBytes - existingDstBytes + incomingBytes;
                    committedByStagedPath.put(e.mediaPath, finalDst.getAbsolutePath());
                    committedDeleted.add(e.withMediaPath(finalDst.getAbsolutePath()));
                } else {
                    committedDeleted.add(e.withMediaPath(""));
                }
            }

            return new ImportBundle(true, committedDeleted, parsed.editedRecords, committedByStagedPath.size());
        } finally {
            if (stagingDir != null) {
                deleteDirRecursively(stagingDir);
            }
        }
    }

    /**
     * Parses a canonical {@code televip_vault} JSON payload.
     */
    public static ImportBundle parseFromJson(
            String json,
            int targetAccount,
            Map<String, File> extractedMediaByBasename) {
        if (json == null || json.trim().isEmpty()) return ImportBundle.invalid();
        String trimmed = stripUtf8Bom(json).trim();
        if (!trimmed.startsWith("{")) return ImportBundle.invalid();

        final JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(trimmed);
            if (!el.isJsonObject()) return ImportBundle.invalid();
            root = el.getAsJsonObject();
        } catch (Throwable ignored) {
            return ImportBundle.invalid();
        }

        String format = getString(root, "format", "");
        if (!FORMAT_ID.equals(format)) {
            return ImportBundle.invalid();
        }
        JsonElement modulesEl = root.get("modules");
        if (modulesEl == null || !modulesEl.isJsonObject()) {
            return ImportBundle.invalid();
        }
        JsonObject modules = modulesEl.getAsJsonObject();
        Map<String, File> mediaMap = extractedMediaByBasename != null
                ? extractedMediaByBasename : Collections.emptyMap();

        List<DeletedEntry> deletedOut = new ArrayList<>();
        JsonElement delEl = modules.get("deleted_messages");
        if (delEl != null && delEl.isJsonArray()) {
            for (JsonElement item : delEl.getAsJsonArray()) {
                if (!item.isJsonObject()) continue;
                JsonObject obj = item.getAsJsonObject();
                int msgId = getInt(obj, "msg_id", 0);
                if (msgId <= 0) continue;

                byte[] rawData = null;
                String rawB64 = getString(obj, "raw_b64", "");
                if (!rawB64.isEmpty()) {
                    try {
                        byte[] decoded = Base64.getDecoder().decode(rawB64);
                        if (decoded.length <= MAX_EXPORT_RAW_BYTES) {
                            rawData = decoded;
                        }
                    } catch (Throwable ignored) {}
                }

                String mediaPath = "";
                String mediaFile = VaultMediaStore.sanitizeMediaBasename(getString(obj, "media_file", ""));
                if (mediaFile != null) {
                    File restored = mediaMap.get(mediaFile);
                    if (restored != null && restored.isFile()) {
                        mediaPath = restored.getAbsolutePath();
                    }
                }

                deletedOut.add(new DeletedEntry(
                        targetAccount,
                        getLong(obj, "dialog_id", 0L),
                        msgId,
                        getLong(obj, "sender_id", 0L),
                        getString(obj, "sender_name", ""),
                        getString(obj, "dialog_title", ""),
                        getString(obj, "message_text", ""),
                        getString(obj, "media_summary", ""),
                        getLong(obj, "sent_at", 0L),
                        getLong(obj, "deleted_at", System.currentTimeMillis()),
                        getBoolean(obj, "is_channel", false),
                        rawData,
                        mediaPath));
            }
        }

        List<EditedRecord> editedOut = new ArrayList<>();
        JsonElement editEl = modules.get("edited_messages");
        if (editEl != null && editEl.isJsonArray()) {
            for (JsonElement item : editEl.getAsJsonArray()) {
                if (!item.isJsonObject()) continue;
                JsonObject obj = item.getAsJsonObject();
                long dialogId = getLong(obj, "dialog_id", 0L);
                int msgId = getInt(obj, "msg_id", 0);
                String oldText = getString(obj, "old_text", "");
                if (dialogId == 0L || msgId <= 0 || oldText.isEmpty()) continue;

                editedOut.add(new EditedRecord(
                        targetAccount,
                        dialogId,
                        msgId,
                        Math.max(1, getInt(obj, "version", 1)),
                        getLong(obj, "sender_id", 0L),
                        getString(obj, "sender_name", ""),
                        getString(obj, "dialog_title", ""),
                        oldText,
                        getString(obj, "current_text", ""),
                        getLong(obj, "edited_at", System.currentTimeMillis()),
                        getBoolean(obj, "is_channel", false)));
            }
        }

        return new ImportBundle(true, deletedOut, editedOut, 0);
    }

    /**
     * Reads UTF-8 text from {@code in} up to {@code maxBytes}. Returns {@code null} if the
     * stream exceeds {@code maxBytes}.
     */
    public static String readUtf8StreamBounded(InputStream in, int maxBytes) throws IOException {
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

    public static boolean isSafeZipEntryPath(String name) {
        if (name == null || name.isEmpty() || name.length() > 256) return false;
        if (name.startsWith("/") || name.startsWith("\\")) return false;
        if (name.contains("\\") || name.contains("..") || name.indexOf('\0') >= 0) return false;
        return true;
    }

    private static int readFully(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int n = in.read(dst, off, dst.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static void deleteDirRecursively(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    deleteDirRecursively(child);
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    child.delete();
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    private static String stripUtf8Bom(String s) {
        return (!s.isEmpty() && s.charAt(0) == '\uFEFF') ? s.substring(1) : s;
    }

    private static String getString(JsonObject obj, String key, String def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return def;
        try {
            return el.getAsString();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static int getInt(JsonObject obj, String key, int def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return def;
        try {
            return el.getAsInt();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static long getLong(JsonObject obj, String key, long def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return def;
        try {
            return el.getAsLong();
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean def) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return def;
        try {
            return el.getAsBoolean();
        } catch (Throwable ignored) {
            return def;
        }
    }
}
