package com.magiii.televipnext.Configs;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.magiii.televipnext.BuildConfig;
import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.filters.MessageFilterHooks;
import com.magiii.televipnext.features.ghostMode.HidePhone;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.messages.MessageTimeModifier;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.features.ui.AlwaysShowDownloads;
import com.magiii.televipnext.features.ui.AlwaysShowProxy;
import com.magiii.televipnext.features.ui.HideBottomBarTabs;
import com.magiii.televipnext.features.ui.HideNewChatButton;
import com.magiii.televipnext.features.ui.LiquidGlass;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Runtime coordinator for exporting, saving, and atomically restoring portable TeleVip Next
 * app-wide Settings configurations via {@link SettingsBackupCodec} and {@link ConfigPreferences}.
 */
public final class SettingsBackupManager {

    public static final class RestoreResult {
        public final boolean success;
        public final int appliedSettingCount;

        public RestoreResult(boolean success, int appliedSettingCount) {
            this.success = success;
            this.appliedSettingCount = appliedSettingCount;
        }
    }

    private SettingsBackupManager() {}

    public static SettingsBackupCodec.ExportOutcome exportCurrentSettings(boolean includeApiKeys) {
        Map<String, Object> snapshot = ConfigPreferences.getAllSnapshot();
        return SettingsBackupCodec.exportToJson(snapshot, BuildConfig.VERSION_NAME, includeApiKeys);
    }

    /**
     * Atomically applies a validated {@link SettingsBackupCodec.ParseResult} to {@link ConfigPreferences},
     * preserves all account-scoped Vault state, and reloads every in-memory config cache.
     */
    public static RestoreResult applyParsedSettings(
            SettingsBackupCodec.ParseResult parsed,
            boolean resetFirst) {
        if (parsed == null || !parsed.validFormat || !ConfigPreferences.isInitialized()) {
            return new RestoreResult(false, 0);
        }
        Map<String, Object> current = ConfigPreferences.getAllSnapshot();
        SettingsBackupCodec.ApplyPlan plan = SettingsBackupCodec.buildApplyPlan(parsed, current, resetFirst);
        boolean written = ConfigPreferences.applyBatch(plan.valuesToWrite, plan.keysToRemove);
        if (!written) {
            return new RestoreResult(false, 0);
        }

        reloadAllInMemoryConfigs();
        return new RestoreResult(true, plan.appliedSettingCount);
    }

    /**
     * Writes UTF-8 JSON to the user's {@code Downloads/} folder via {@link MediaStore.Downloads} on
     * Android 10+, falling back to {@code TeleVip/} app-private external storage on Android 8.1–9.
     *
     * @return user-facing saved target label (e.g. {@code "Downloads/TeleVip_Settings_....json"}), or {@code null} on failure.
     */
    public static String writeJsonToDownloads(Context ctx, String fileName, String json) {
        if (ctx == null || fileName == null || json == null) return null;
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver cr = ctx.getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    boolean wrote = false;
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            os.write(bytes);
                            os.flush();
                            wrote = true;
                            ContentValues done = new ContentValues();
                            done.put(MediaStore.Downloads.IS_PENDING, 0);
                            try { cr.update(uri, done, null, null); } catch (Throwable ignored) {}
                            return "Downloads/" + fileName;
                        }
                    } finally {
                        if (!wrote) {
                            try { cr.delete(uri, null, null); } catch (Throwable ignored) {}
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        try {
            File baseDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (baseDir == null) baseDir = ctx.getExternalFilesDir(null);
            if (baseDir == null) return null;
            if (!baseDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                baseDir.mkdirs();
            }
            File outFile = new File(baseDir, fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(bytes);
                fos.flush();
            }
            return "Downloads/" + outFile.getName();
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static void reloadAllInMemoryConfigs() {
        safeRun(DeletedMessagesConfig::invalidateCache);
        safeRun(MessageTimeModifier::refreshAllVisibleDeletedCells);
        safeRun(MessageFilterConfig::reloadFromPrefs);
        safeRun(TranslatorConfig::reloadFromPrefs);
        safeRun(Translator::reloadFromPrefs);
        safeRun(ConfigManager::load);
        safeRun(LiquidGlass::reloadFromPrefs);
        safeRun(HidePhone::refreshAll);
        safeRun(AlwaysShowProxy::refreshAll);
        safeRun(AlwaysShowDownloads::refreshAll);
        safeRun(HideNewChatButton::refreshAll);
        safeRun(() -> {
            if (HideBottomBarTabs.isSupported()) {
                HideBottomBarTabs.refreshAll();
            }
        });
        safeRun(MessageFilterHooks::refreshVisibleViews);
    }

    private static void safeRun(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }
}
