package com.magiii.televipnext.vault;

import android.content.Context;

import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.utils.Utils;

import java.io.File;

/**
 * Centralized storage layout for the TeleVip Next Vault:
 * <ul>
 *     <li>{@code TeleVip/vault/} — root vault directory</li>
 *     <li>{@code TeleVip/vault/vault.db} — unified WAL SQLite database</li>
 *     <li>{@code TeleVip/vault/media/} — bounded local media backup store</li>
 * </ul>
 */
public final class VaultPaths {

    public static final String ROOT_DIR_NAME = "TeleVip";
    public static final String VAULT_DIR_NAME = "vault";
    public static final String DB_FILE_NAME = "vault.db";
    public static final String MEDIA_DIR_NAME = "media";

    private VaultPaths() {}

    public static File getVaultDir() {
        Context ctx = resolveContextSafe();
        if (ctx == null) return null;
        File baseParent = ctx.getFilesDir() != null ? ctx.getFilesDir().getParentFile() : null;
        if (baseParent == null) baseParent = ctx.getFilesDir();
        if (baseParent == null) return null;

        File vaultDir = new File(new File(baseParent, ROOT_DIR_NAME), VAULT_DIR_NAME);
        if (!vaultDir.exists() && !vaultDir.mkdirs()) {
            Logger.w("Cannot create Vault directory: " + vaultDir.getAbsolutePath());
        }
        return vaultDir;
    }

    public static File getDatabaseFile() {
        File dir = getVaultDir();
        return dir != null ? new File(dir, DB_FILE_NAME) : null;
    }

    public static String getDatabasePath() {
        File db = getDatabaseFile();
        return db != null ? db.getAbsolutePath() : DB_FILE_NAME;
    }

    public static File getMediaDir() {
        File vaultDir = getVaultDir();
        if (vaultDir == null) return null;
        File mediaDir = new File(vaultDir, MEDIA_DIR_NAME);
        if (!mediaDir.exists() && !mediaDir.mkdirs()) {
            Logger.w("Cannot create Vault media directory: " + mediaDir.getAbsolutePath());
        }
        return mediaDir;
    }

    /**
     * Returns the on-disk footprint of {@code vault.db} (including WAL/SHM sidecar files when present).
     */
    public static long getDatabaseFootprintBytes() {
        File db = getDatabaseFile();
        if (db == null) return 0L;
        long total = db.isFile() ? db.length() : 0L;
        File wal = new File(db.getPath() + "-wal");
        if (wal.isFile()) total += wal.length();
        File shm = new File(db.getPath() + "-shm");
        if (shm.isFile()) total += shm.length();
        return total;
    }

    static Context resolveContextSafe() {
        Context ctx = ApplicationLoaderHook.peekApplicationContext();
        if (ctx != null) return ctx;
        try {
            ctx = Utils.getCurrentActivity();
            if (ctx != null) return ctx.getApplicationContext();
        } catch (Throwable ignored) {}
        try {
            return ApplicationLoaderHook.getApplicationContext();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
