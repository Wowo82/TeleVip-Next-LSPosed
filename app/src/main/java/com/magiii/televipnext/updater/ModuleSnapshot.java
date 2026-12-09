package com.magiii.televipnext.updater;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import com.magiii.televipnext.BuildConfig;

import java.io.File;

/**
 * Immutable snapshot of the TeleVip Next module APK as observed from inside a host Telegram process.
 * Compares a startup baseline against current state to detect real APK replacements
 * (in-app updates and {@code adb install -r} dev rebuilds) without false positives when
 * the user cancels the system installer.
 */
public final class ModuleSnapshot {

    public static final class ChangeResult {
        public final boolean changed;
        public final String reason;
        public final String detectedVersionName;

        private ChangeResult(boolean changed, String reason, String detectedVersionName) {
            this.changed = changed;
            this.reason = reason;
            this.detectedVersionName = detectedVersionName;
        }

        public static ChangeResult unchanged() {
            return new ChangeResult(false, "", null);
        }

        public static ChangeResult changed(String reason, String detectedVersionName) {
            return new ChangeResult(true, reason, detectedVersionName);
        }
    }

    public final boolean pmVisible;
    public final long pmVersionCode;
    public final String pmVersionName;
    public final long pmLastUpdateTime;
    public final String pmSourceDir;

    public final String modulePath;
    public final boolean moduleFileExists;
    public final long moduleFileSize;
    public final long moduleFileLastModified;

    public final long loadedVersionCode;
    public final String loadedVersionName;
    public final long capturedAtWallMs;

    public ModuleSnapshot(
            boolean pmVisible,
            long pmVersionCode,
            String pmVersionName,
            long pmLastUpdateTime,
            String pmSourceDir,
            String modulePath,
            boolean moduleFileExists,
            long moduleFileSize,
            long moduleFileLastModified,
            long loadedVersionCode,
            String loadedVersionName,
            long capturedAtWallMs) {
        this.pmVisible = pmVisible;
        this.pmVersionCode = pmVersionCode;
        this.pmVersionName = pmVersionName;
        this.pmLastUpdateTime = pmLastUpdateTime;
        this.pmSourceDir = pmSourceDir;
        this.modulePath = modulePath;
        this.moduleFileExists = moduleFileExists;
        this.moduleFileSize = moduleFileSize;
        this.moduleFileLastModified = moduleFileLastModified;
        this.loadedVersionCode = loadedVersionCode;
        this.loadedVersionName = loadedVersionName;
        this.capturedAtWallMs = capturedAtWallMs;
    }

    /**
     * Captures the live state of {@code modulePackage} and {@code modulePath} from Android.
     */
    public static ModuleSnapshot capture(Context context, String modulePackage, String modulePath) {
        boolean pmVisible = false;
        long pmVersionCode = 0L;
        String pmVersionName = null;
        long pmLastUpdateTime = 0L;
        String pmSourceDir = null;

        if (context != null && modulePackage != null) {
            try {
                PackageManager pm = context.getPackageManager();
                PackageInfo info = pm.getPackageInfo(modulePackage, 0);
                if (info != null) {
                    pmVisible = true;
                    pmVersionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                            ? info.getLongVersionCode()
                            : info.versionCode;
                    pmVersionName = info.versionName;
                    pmLastUpdateTime = info.lastUpdateTime;
                    pmSourceDir = info.applicationInfo != null ? info.applicationInfo.sourceDir : null;
                }
            } catch (Throwable ignored) {}
        }

        boolean fileExists = false;
        long fileSize = 0L;
        long fileMtime = 0L;
        if (nonEmpty(modulePath)) {
            try {
                File f = new File(modulePath);
                if (f.isFile()) {
                    fileExists = true;
                    fileSize = f.length();
                    fileMtime = f.lastModified();
                }
            } catch (Throwable ignored) {}
        }

        return new ModuleSnapshot(
                pmVisible,
                pmVersionCode,
                pmVersionName,
                pmLastUpdateTime,
                pmSourceDir,
                modulePath,
                fileExists,
                fileSize,
                fileMtime,
                BuildConfig.VERSION_CODE,
                BuildConfig.VERSION_NAME,
                System.currentTimeMillis());
    }

    /**
     * Returns a copy of this baseline enriched with {@link PackageInfo} fields once Android 11+
     * implicit package visibility is granted without any actual module change having occurred.
     */
    public ModuleSnapshot withAdoptedPmInfo(ModuleSnapshot current) {
        if (current == null || !current.pmVisible || this.pmVisible) {
            return this;
        }
        return new ModuleSnapshot(
                true,
                current.pmVersionCode,
                current.pmVersionName,
                current.pmLastUpdateTime,
                current.pmSourceDir,
                this.modulePath,
                this.moduleFileExists,
                this.moduleFileSize,
                this.moduleFileLastModified,
                this.loadedVersionCode,
                this.loadedVersionName,
                this.capturedAtWallMs);
    }

    /**
     * Compares a startup {@code baseline} snapshot against a freshly probed {@code current} snapshot.
     * Never infers a change from an unreadable {@code modulePath} that was already unreadable at startup.
     */
    public static ChangeResult detectChange(ModuleSnapshot baseline, ModuleSnapshot current) {
        if (baseline == null || current == null) {
            return ChangeResult.unchanged();
        }

        if (baseline.pmVisible && current.pmVisible) {
            if (baseline.pmVersionCode > 0 && current.pmVersionCode > 0
                    && current.pmVersionCode != baseline.pmVersionCode) {
                return ChangeResult.changed("pm_version_code", current.pmVersionName);
            }
            if (nonEmpty(baseline.pmVersionName) && nonEmpty(current.pmVersionName)
                    && !current.pmVersionName.equals(baseline.pmVersionName)) {
                return ChangeResult.changed("pm_version_name", current.pmVersionName);
            }
            if (baseline.pmLastUpdateTime > 0 && current.pmLastUpdateTime > 0
                    && current.pmLastUpdateTime != baseline.pmLastUpdateTime) {
                return ChangeResult.changed("pm_update_time", current.pmVersionName);
            }
            if (nonEmpty(baseline.pmSourceDir) && nonEmpty(current.pmSourceDir)
                    && !current.pmSourceDir.equals(baseline.pmSourceDir)) {
                return ChangeResult.changed("pm_source_dir", current.pmVersionName);
            }
        } else if (!baseline.pmVisible && current.pmVisible) {
            if (baseline.loadedVersionCode > 0 && current.pmVersionCode > 0
                    && current.pmVersionCode != baseline.loadedVersionCode) {
                return ChangeResult.changed("pm_late_version_code", current.pmVersionName);
            }
            if (nonEmpty(baseline.loadedVersionName) && nonEmpty(current.pmVersionName)
                    && !current.pmVersionName.equals(baseline.loadedVersionName)) {
                return ChangeResult.changed("pm_late_version_name", current.pmVersionName);
            }
            if (nonEmpty(current.pmSourceDir) && isDataAppApkPath(baseline.modulePath)
                    && !current.pmSourceDir.equals(baseline.modulePath)) {
                return ChangeResult.changed("pm_late_source_dir", current.pmVersionName);
            }
            if (current.pmLastUpdateTime > 0 && baseline.capturedAtWallMs > 0
                    && current.pmLastUpdateTime > baseline.capturedAtWallMs + 1_000L) {
                return ChangeResult.changed("pm_late_update_time", current.pmVersionName);
            }
        }

        if (baseline.moduleFileExists && nonEmpty(baseline.modulePath)) {
            if (!current.moduleFileExists) {
                return ChangeResult.changed("module_file_removed", current.pmVisible ? current.pmVersionName : null);
            }
            if (baseline.moduleFileSize > 0 && current.moduleFileSize > 0
                    && current.moduleFileSize != baseline.moduleFileSize) {
                return ChangeResult.changed("module_file_size", current.pmVisible ? current.pmVersionName : null);
            }
            if (baseline.moduleFileLastModified > 0 && current.moduleFileLastModified > 0
                    && current.moduleFileLastModified != baseline.moduleFileLastModified) {
                return ChangeResult.changed("module_file_mtime", current.pmVisible ? current.pmVersionName : null);
            }
        }

        return ChangeResult.unchanged();
    }

    /**
     * Validates a live replacement signal emitted by {@link ModuleReplacedReceiver}
     * after verifying on disk that {@code newSourceDir} is a valid {@code com.magiii.televipnext}
     * APK under {@code /data/app/}.
     */
    public static boolean isVerifiedBroadcastReplacement(
            ModuleSnapshot baseline,
            String newSourceDir,
            long newLastUpdateTime,
            long newVersionCode,
            String newVersionName,
            long newFileSize,
            long newFileMtime,
            boolean archiveMatchesModulePkg) {
        if (baseline == null || !archiveMatchesModulePkg || !isDataAppApkPath(newSourceDir)) {
            return false;
        }
        if (baseline.pmVisible) {
            if (nonEmpty(baseline.pmSourceDir) && !newSourceDir.equals(baseline.pmSourceDir)) {
                return true;
            }
            if (baseline.pmLastUpdateTime > 0 && newLastUpdateTime > 0
                    && newLastUpdateTime != baseline.pmLastUpdateTime) {
                return true;
            }
            if (baseline.pmVersionCode > 0 && newVersionCode > 0
                    && newVersionCode != baseline.pmVersionCode) {
                return true;
            }
            if (nonEmpty(baseline.pmVersionName) && nonEmpty(newVersionName)
                    && !newVersionName.equals(baseline.pmVersionName)) {
                return true;
            }
            return false;
        }
        if (isDataAppApkPath(baseline.modulePath)) {
            if (!newSourceDir.equals(baseline.modulePath)) {
                return true;
            }
            if (baseline.moduleFileExists) {
                if (baseline.moduleFileSize > 0 && newFileSize > 0 && newFileSize != baseline.moduleFileSize) {
                    return true;
                }
                if (baseline.moduleFileLastModified > 0 && newFileMtime > 0
                        && newFileMtime != baseline.moduleFileLastModified) {
                    return true;
                }
            }
        }
        if (baseline.loadedVersionCode > 0 && newVersionCode > 0
                && newVersionCode != baseline.loadedVersionCode) {
            return true;
        }
        if (nonEmpty(baseline.loadedVersionName) && nonEmpty(newVersionName)
                && !newVersionName.equals(baseline.loadedVersionName)) {
            return true;
        }
        return newLastUpdateTime > 0 && baseline.capturedAtWallMs > 0
                && newLastUpdateTime > baseline.capturedAtWallMs - 2_000L;
    }

    public static boolean isDataAppApkPath(String path) {
        return nonEmpty(path) && path.startsWith("/data/app/") && path.endsWith(".apk");
    }

    private static boolean nonEmpty(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
