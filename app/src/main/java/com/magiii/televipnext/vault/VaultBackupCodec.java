package com.magiii.televipnext.vault;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magiii.televipnext.vault.VaultModels.AccountState;
import com.magiii.televipnext.vault.VaultModels.ChatRefItem;
import com.magiii.televipnext.vault.VaultModels.DeletedEntry;
import com.magiii.televipnext.vault.VaultModels.EditedRecord;
import com.magiii.televipnext.vault.VaultModels.ShadowBanItem;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
        public final int accountStateCount;

        public ExportResult(int deletedCount, int editedCount, int mediaFilesPacked) {
            this(deletedCount, editedCount, mediaFilesPacked, 0);
        }

        public ExportResult(int deletedCount, int editedCount, int mediaFilesPacked, int accountStateCount) {
            this.deletedCount = deletedCount;
            this.editedCount = editedCount;
            this.mediaFilesPacked = mediaFilesPacked;
            this.accountStateCount = accountStateCount;
        }
    }

    /**
     * Lightweight read-only inspection summary returned by {@link #inspectFromStream(InputStream)}
     * without extracting or modifying any media files on disk.
     */
    public static final class BackupSummary {
        public final boolean validFormat;
        public final boolean isSettingsBackup;
        public final long ownerUserId;
        public final String ownerLabel;
        public final long exportedAtMs;
        public final int deletedCount;
        public final int editedCount;
        public final int accountStateCount;

        public BackupSummary(
                boolean validFormat,
                boolean isSettingsBackup,
                long ownerUserId,
                String ownerLabel,
                long exportedAtMs,
                int deletedCount,
                int editedCount,
                int accountStateCount) {
            this.validFormat = validFormat;
            this.isSettingsBackup = isSettingsBackup;
            this.ownerUserId = Math.max(0L, ownerUserId);
            this.ownerLabel = ownerLabel != null ? ownerLabel : "";
            this.exportedAtMs = Math.max(0L, exportedAtMs);
            this.deletedCount = deletedCount;
            this.editedCount = editedCount;
            this.accountStateCount = accountStateCount;
        }

        public static BackupSummary invalid(boolean isSettingsBackup) {
            return new BackupSummary(false, isSettingsBackup, 0L, "", 0L, 0, 0, 0);
        }

        public int totalEntries() {
            return deletedCount + editedCount + accountStateCount;
        }
    }

    public static final class ImportBundle {
        public final boolean validFormat;
        public final List<DeletedEntry> deletedEntries;
        public final List<EditedRecord> editedRecords;
        public final int mediaRestoredCount;
        public final long ownerUserId;
        public final String ownerLabel;
        public final AccountState accountState;

        public ImportBundle(
                boolean validFormat,
                List<DeletedEntry> deletedEntries,
                List<EditedRecord> editedRecords,
                int mediaRestoredCount) {
            this(validFormat, deletedEntries, editedRecords, mediaRestoredCount, 0L, "", AccountState.empty());
        }

        public ImportBundle(
                boolean validFormat,
                List<DeletedEntry> deletedEntries,
                List<EditedRecord> editedRecords,
                int mediaRestoredCount,
                long ownerUserId,
                String ownerLabel,
                AccountState accountState) {
            this.validFormat = validFormat;
            this.deletedEntries = deletedEntries != null ? deletedEntries : Collections.emptyList();
            this.editedRecords = editedRecords != null ? editedRecords : Collections.emptyList();
            this.mediaRestoredCount = mediaRestoredCount;
            this.ownerUserId = Math.max(0L, ownerUserId);
            this.ownerLabel = ownerLabel != null ? ownerLabel : "";
            this.accountState = accountState != null ? accountState : AccountState.empty();
        }

        public static ImportBundle invalid() {
            return new ImportBundle(false, Collections.emptyList(), Collections.emptyList(), 0);
        }

        public int totalEntries() {
            return deletedEntries.size() + editedRecords.size() + accountState.totalItemCount();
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
        return serializeToJson(deletedEntries, editedRecords, includeMediaRefs, null, 0L, null);
    }

    /**
     * Serializes the selected Vault modules (including optional account-scoped state and owner metadata)
     * to canonical UTF-8 JSON. Only sanitized media basenames (never absolute paths) are written when
     * {@code includeMediaRefs} is true.
     */
    public static String serializeToJson(
            List<DeletedEntry> deletedEntries,
            List<EditedRecord> editedRecords,
            boolean includeMediaRefs,
            AccountState accountState,
            long ownerUserId,
            String ownerLabel) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT_ID);
        root.addProperty("version", SCHEMA_VERSION);
        root.addProperty("exported_at", System.currentTimeMillis());
        if (ownerUserId > 0L) {
            root.addProperty("owner_user_id", ownerUserId);
        }
        String cleanOwner = ownerLabel != null ? ownerLabel.trim() : "";
        if (!cleanOwner.isEmpty()) {
            root.addProperty("owner_label", cleanOwner);
        }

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

        AccountState cleanState = sanitizeAccountState(accountState);
        if (!cleanState.isEmpty()) {
            modules.add("account_state", serializeAccountState(cleanState));
        }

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
        return exportToZip(out, deletedEntries, editedRecords, includeMedia, null, 0L, null);
    }

    /**
     * Writes a unified {@code .zip} Vault bundle including optional account-scoped state and owner metadata.
     */
    public static ExportResult exportToZip(
            OutputStream out,
            List<DeletedEntry> deletedEntries,
            List<EditedRecord> editedRecords,
            boolean includeMedia,
            AccountState accountState,
            long ownerUserId,
            String ownerLabel) throws IOException {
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
        AccountState safeState = sanitizeAccountState(accountState);

        String manifestJson = serializeToJson(
                safeDel, safeEdit, includeMedia, safeState, ownerUserId, ownerLabel);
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
                    if (packedMedia + 1 >= MAX_ZIP_ENTRIES) break;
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

        return new ExportResult(safeDel.size(), safeEdit.size(), packedMedia, safeState.totalItemCount());
    }

    // =========================================================================
    // INSPECT & IMPORT (AUTO-DETECTS .ZIP AND .JSON)
    // =========================================================================

    /**
     * Inspects a Vault {@code .zip} or {@code .json} stream without writing any media files to disk,
     * allowing UI layers to validate format and warn on Telegram account mismatch before importing.
     */
    public static BackupSummary inspectFromStream(InputStream in) throws IOException {
        if (in == null) return BackupSummary.invalid(false);
        BufferedInputStream bis = new BufferedInputStream(in, 8192);
        bis.mark(8);
        byte[] header = new byte[4];
        int read = readFully(bis, header);
        bis.reset();

        String manifestJson = null;
        if (read >= 4
                && (header[0] & 0xFF) == 0x50
                && (header[1] & 0xFF) == 0x4B
                && (header[2] & 0xFF) == 0x03
                && (header[3] & 0xFF) == 0x04) {
            int entryCount = 0;
            try (ZipInputStream zis = new ZipInputStream(bis)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    entryCount++;
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        return BackupSummary.invalid(false);
                    }
                    if (!entry.isDirectory()
                            && isSafeZipEntryPath(entry.getName())
                            && ZIP_MANIFEST_ENTRY.equals(entry.getName())) {
                        manifestJson = readUtf8StreamBounded(zis, MAX_JSON_BYTES);
                        if (manifestJson == null) {
                            // Exceeded MAX_JSON_BYTES: abort immediately without closeEntry() draining the stream
                            return BackupSummary.invalid(false);
                        }
                        break;
                    }
                    // Bound skip budget so a malformed/zip-bomb entry before vault.json cannot stall forever
                    if (!skipEntryBounded(zis, VaultMediaStore.MAX_FILE_BYTES)) {
                        return BackupSummary.invalid(false);
                    }
                    zis.closeEntry();
                }
            } catch (Throwable ignored) {
                return BackupSummary.invalid(false);
            }
        } else {
            manifestJson = readUtf8StreamBounded(bis, MAX_JSON_BYTES);
        }

        if (manifestJson == null || manifestJson.trim().isEmpty()) {
            return BackupSummary.invalid(false);
        }
        String trimmed = stripUtf8Bom(manifestJson).trim();
        if (!trimmed.startsWith("{")) return BackupSummary.invalid(false);

        final JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(trimmed);
            if (!el.isJsonObject()) return BackupSummary.invalid(false);
            root = el.getAsJsonObject();
        } catch (Throwable ignored) {
            return BackupSummary.invalid(false);
        }

        String format = getString(root, "format", "");
        if ("televip_settings".equals(format)) {
            return BackupSummary.invalid(true);
        }
        if (!FORMAT_ID.equals(format)) {
            return BackupSummary.invalid(false);
        }
        ImportBundle parsed = parseFromJson(trimmed, 0, Collections.emptyMap());
        if (!parsed.validFormat) {
            return BackupSummary.invalid(false);
        }
        long exportedAt = getLong(root, "exported_at", 0L);
        return new BackupSummary(
                true,
                false,
                parsed.ownerUserId,
                parsed.ownerLabel,
                exportedAt,
                parsed.deletedEntries.size(),
                parsed.editedRecords.size(),
                parsed.accountState.totalItemCount());
    }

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
                        return ImportBundle.invalid();
                    }
                    if (ZIP_MANIFEST_ENTRY.equals(name)) {
                        manifestJson = readUtf8StreamBounded(zis, MAX_JSON_BYTES);
                        if (manifestJson == null) {
                            // Abort without closeEntry() so an oversized manifest is never drained
                            return ImportBundle.invalid();
                        }
                    } else if (stagingDir != null && name.startsWith(ZIP_MEDIA_PREFIX)) {
                        String baseName = name.substring(ZIP_MEDIA_PREFIX.length());
                        String safeName = VaultMediaStore.sanitizeMediaBasename(baseName);
                        if (safeName != null && !stagedMedia.containsKey(safeName)) {
                            File staged = VaultMediaStore.restoreStreamToDir(
                                    stagingDir, safeName, zis,
                                    VaultMediaStore.MAX_FILE_BYTES,
                                    VaultMediaStore.MAX_TOTAL_MEDIA_BYTES);
                            if (staged == null) {
                                // Cap exceeded or invalid media entry: abort without draining zip-bomb stream
                                return ImportBundle.invalid();
                            }
                            stagedMedia.put(safeName, staged);
                        } else if (!skipEntryBounded(zis, VaultMediaStore.MAX_FILE_BYTES)) {
                            return ImportBundle.invalid();
                        }
                    } else if (!skipEntryBounded(zis, VaultMediaStore.MAX_FILE_BYTES)) {
                        return ImportBundle.invalid();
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
                return new ImportBundle(
                        true,
                        parsed.deletedEntries,
                        parsed.editedRecords,
                        0,
                        parsed.ownerUserId,
                        parsed.ownerLabel,
                        parsed.accountState);
            }

            // Atomically commit only referenced media files into mediaDir, namespaced strictly to
            // targetAccount (so importing Account 0's backup into Account 1 never overwrites or shares
            // Account 0's physical files on disk).
            Map<String, File> committedSourceByStagedPath = new HashMap<>();
            List<DeletedEntry> committedDeleted = new ArrayList<>(parsed.deletedEntries.size());
            long currentMediaBytes = VaultMediaStore.computeDirBytes(mediaDir);
            int committedCount = 0;

            for (DeletedEntry e : parsed.deletedEntries) {
                if (e.mediaPath.isEmpty()) {
                    committedDeleted.add(e);
                    continue;
                }
                File stagedFile = new File(e.mediaPath);
                File priorCommitted = committedSourceByStagedPath.get(e.mediaPath);
                File srcFile = stagedFile.isFile() ? stagedFile : priorCommitted;
                if (srcFile == null || !srcFile.isFile()) {
                    committedDeleted.add(e.withMediaPath(""));
                    continue;
                }

                String targetName = buildTargetMediaBasename(
                        targetAccount, e.dialogId, e.msgId, srcFile.getName());
                if (targetName == null) {
                    committedDeleted.add(e.withMediaPath(""));
                    continue;
                }
                File finalDst = new File(mediaDir, targetName);
                long existingDstBytes = finalDst.isFile() ? finalDst.length() : 0L;
                long incomingBytes = srcFile.length();
                if (currentMediaBytes - existingDstBytes + incomingBytes > VaultMediaStore.MAX_TOTAL_MEDIA_BYTES) {
                    committedDeleted.add(e.withMediaPath(""));
                    continue;
                }

                boolean placed;
                if (priorCommitted == null && srcFile == stagedFile) {
                    placed = moveAtomically(stagedFile, finalDst);
                    if (placed) {
                        committedSourceByStagedPath.put(e.mediaPath, finalDst);
                    }
                } else if (finalDst.equals(priorCommitted)) {
                    placed = true;
                } else {
                    placed = copyFileAtomically(srcFile, finalDst);
                }

                if (placed) {
                    currentMediaBytes = currentMediaBytes - existingDstBytes + incomingBytes;
                    committedCount++;
                    committedDeleted.add(e.withMediaPath(finalDst.getAbsolutePath()));
                } else {
                    committedDeleted.add(e.withMediaPath(""));
                }
            }

            return new ImportBundle(
                    true,
                    committedDeleted,
                    parsed.editedRecords,
                    committedCount,
                    parsed.ownerUserId,
                    parsed.ownerLabel,
                    parsed.accountState);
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
        int version = getInt(root, "version", 0);
        if (version <= 0 || version > SCHEMA_VERSION) {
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

        long ownerUserId = Math.max(0L, getLong(root, "owner_user_id", 0L));
        String ownerLabel = getString(root, "owner_label", "");
        AccountState accountState = parseAccountState(modules.get("account_state"));

        return new ImportBundle(true, deletedOut, editedOut, 0, ownerUserId, ownerLabel, accountState);
    }

    private static AccountState sanitizeAccountState(AccountState state) {
        if (state == null) return AccountState.empty();

        Set<Long> seenPins = new LinkedHashSet<>();
        List<Long> cleanPins = new ArrayList<>();
        if (state.localPinnedDialogs != null) {
            for (Long id : state.localPinnedDialogs) {
                if (id != null && id != 0L && seenPins.add(id)) {
                    cleanPins.add(id);
                }
            }
        }

        int cleanAllIdx = state.localAllChatsIndex > 0 ? state.localAllChatsIndex : -1;

        LinkedHashMap<Long, String> cleanExcluded = new LinkedHashMap<>();
        if (state.deletedExcludedChats != null) {
            for (Map.Entry<Long, String> e : state.deletedExcludedChats.entrySet()) {
                if (e.getKey() == null || e.getKey() == 0L) continue;
                String title = e.getValue() != null ? e.getValue().trim() : "";
                cleanExcluded.put(e.getKey(), title.isEmpty() ? String.valueOf(e.getKey()) : title);
            }
        }

        Set<Long> seenBans = new LinkedHashSet<>();
        List<ShadowBanItem> cleanBans = new ArrayList<>();
        if (state.filterShadowBans != null) {
            for (ShadowBanItem b : state.filterShadowBans) {
                if (b == null) continue;
                long pid = Math.abs(b.peerId);
                if (pid <= 0L || !seenBans.add(pid)) continue;
                cleanBans.add(new ShadowBanItem(pid, b.username.trim(), b.displayName.trim()));
            }
        }

        LinkedHashMap<Long, ChatRefItem> cleanWhitelist = new LinkedHashMap<>();
        if (state.filterWhitelistedChats != null) {
            for (ChatRefItem c : state.filterWhitelistedChats) {
                if (c == null || c.dialogId == 0L) continue;
                cleanWhitelist.put(c.dialogId, new ChatRefItem(c.dialogId, c.title.trim()));
            }
        }

        return new AccountState(
                cleanPins,
                cleanAllIdx,
                cleanExcluded,
                cleanBans,
                new ArrayList<>(cleanWhitelist.values()));
    }

    private static JsonObject serializeAccountState(AccountState state) {
        JsonObject obj = new JsonObject();
        if (!state.localPinnedDialogs.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (Long id : state.localPinnedDialogs) {
                arr.add(id);
            }
            obj.add("local_pinned_dialogs", arr);
        }
        if (state.localAllChatsIndex > 0) {
            obj.addProperty("local_all_chats_index", state.localAllChatsIndex);
        }
        if (!state.deletedExcludedChats.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (Map.Entry<Long, String> e : state.deletedExcludedChats.entrySet()) {
                JsonObject item = new JsonObject();
                item.addProperty("dialog_id", e.getKey());
                item.addProperty("title", e.getValue());
                arr.add(item);
            }
            obj.add("deleted_excluded_chats", arr);
        }
        if (!state.filterShadowBans.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (ShadowBanItem b : state.filterShadowBans) {
                JsonObject item = new JsonObject();
                item.addProperty("peer_id", b.peerId);
                if (!b.username.isEmpty()) item.addProperty("username", b.username);
                if (!b.displayName.isEmpty()) item.addProperty("display_name", b.displayName);
                arr.add(item);
            }
            obj.add("filter_shadow_bans", arr);
        }
        if (!state.filterWhitelistedChats.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (ChatRefItem c : state.filterWhitelistedChats) {
                JsonObject item = new JsonObject();
                item.addProperty("dialog_id", c.dialogId);
                if (!c.title.isEmpty()) item.addProperty("title", c.title);
                arr.add(item);
            }
            obj.add("filter_whitelisted_chats", arr);
        }
        return obj;
    }

    private static AccountState parseAccountState(JsonElement el) {
        if (el == null || !el.isJsonObject()) return AccountState.empty();
        JsonObject obj = el.getAsJsonObject();

        List<Long> pins = new ArrayList<>();
        JsonElement pinsEl = obj.get("local_pinned_dialogs");
        if (pinsEl != null && pinsEl.isJsonArray()) {
            for (JsonElement item : pinsEl.getAsJsonArray()) {
                if (item != null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isNumber()) {
                    try {
                        long id = item.getAsLong();
                        if (id != 0L) pins.add(id);
                    } catch (Throwable ignored) {}
                }
            }
        }

        int allIdx = getInt(obj, "local_all_chats_index", -1);

        LinkedHashMap<Long, String> excluded = new LinkedHashMap<>();
        JsonElement excEl = obj.get("deleted_excluded_chats");
        if (excEl != null && excEl.isJsonArray()) {
            for (JsonElement item : excEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) continue;
                JsonObject jo = item.getAsJsonObject();
                long did = getLong(jo, "dialog_id", 0L);
                if (did == 0L) continue;
                String title = getString(jo, "title", "");
                excluded.put(did, title.isEmpty() ? String.valueOf(did) : title);
            }
        }

        List<ShadowBanItem> bans = new ArrayList<>();
        JsonElement bansEl = obj.get("filter_shadow_bans");
        if (bansEl != null && bansEl.isJsonArray()) {
            for (JsonElement item : bansEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) continue;
                JsonObject jo = item.getAsJsonObject();
                long pid = Math.abs(getLong(jo, "peer_id", 0L));
                if (pid <= 0L) continue;
                bans.add(new ShadowBanItem(
                        pid,
                        getString(jo, "username", ""),
                        getString(jo, "display_name", "")));
            }
        }

        List<ChatRefItem> whitelist = new ArrayList<>();
        JsonElement wlEl = obj.get("filter_whitelisted_chats");
        if (wlEl != null && wlEl.isJsonArray()) {
            for (JsonElement item : wlEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) continue;
                JsonObject jo = item.getAsJsonObject();
                long did = getLong(jo, "dialog_id", 0L);
                if (did == 0L) continue;
                whitelist.add(new ChatRefItem(did, getString(jo, "title", "")));
            }
        }

        return sanitizeAccountState(new AccountState(pins, allIdx, excluded, bans, whitelist));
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

    static String buildTargetMediaBasename(int targetAccount, long dialogId, int msgId, String sourceName) {
        String ext = VaultMediaStore.extractSafeExtension(sourceName);
        if (dialogId != 0L && msgId > 0) {
            return VaultMediaStore.sanitizeMediaBasename("acc" + targetAccount + "_" + dialogId + "_" + msgId + ext);
        }
        String safe = VaultMediaStore.sanitizeMediaBasename(sourceName);
        if (safe == null) return null;
        String stripped = safe.replaceFirst("^acc\\d+_", "");
        return VaultMediaStore.sanitizeMediaBasename("acc" + targetAccount + "_" + stripped);
    }

    private static boolean moveAtomically(File src, File dst) {
        if (src.renameTo(dst)) return true;
        if (dst.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
        }
        return src.renameTo(dst);
    }

    private static boolean copyFileAtomically(File src, File dst) {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".copy.tmp");
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[COPY_BUF_BYTES];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (Throwable ignored) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        if (moveAtomically(tmp, dst)) return true;
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        return false;
    }

    private static boolean skipEntryBounded(InputStream in, long maxBytes) throws IOException {
        byte[] buf = new byte[8192];
        long skipped = 0L;
        int n;
        while ((n = in.read(buf)) != -1) {
            skipped += n;
            if (skipped > maxBytes) {
                return false;
            }
        }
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
