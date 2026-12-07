package com.magiii.televipnext.logging;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.DisplayMetrics;

import com.magiii.televipnext.BuildConfig;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.Database.DeletedMediaVault;
import com.magiii.televipnext.Database.DeletedMessageDatabase;
import com.magiii.televipnext.Database.MessageDatabase;
import com.magiii.televipnext.features.connections.DownloadSpeed;
import com.magiii.televipnext.features.connections.ProxyScraperConfig;
import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.ghostMode.HidePhone;
import com.magiii.televipnext.features.media.MediaFileSizeConfig;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.other.CopyAttributionConfig;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.features.ui.AlwaysShowProxy;
import com.magiii.televipnext.features.ui.BottomBarTabsConfig;
import com.magiii.televipnext.features.ui.LiquidGlass;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.obfuscate.ObfuscationManager;
import com.magiii.televipnext.obfuscate.struct.ClientObfuscationData;
import com.magiii.televipnext.obfuscate.struct.ResolverRegistry;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.xposed.XposedCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Builds privacy-safe environment diagnostics, mapping/UI/storage health summaries, and recent
 * error/crash reports for direct bug reporting. Never includes API keys, chat names/IDs,
 * message contents, phone numbers, or custom filter keywords.
 */
public final class DiagnosticReportBuilder {

    public static final String DEFAULT_SUPPORT_BOT = "@televipnext_bot";
    private static final String REPORTS_DIR_NAME = "reports";
    private static final int MAX_CACHED_REPORTS = 5;

    public static final class ExportedReport {
        public final Uri contentUri;
        public final String displayPath;

        public ExportedReport(Uri contentUri, String displayPath) {
            this.contentUri = contentUri;
            this.displayPath = displayPath;
        }
    }

    public static final class EnvironmentSnapshot {
        public final String moduleVersion;
        public final String xposedBackend;
        public final String uptimeSummary;
        public final String clientName;
        public final String clientPackage;
        public final String clientVersion;
        public final String clientCompatSummary;
        public final String mappingSummary;
        public final String androidVersion;
        public final String abi;
        public final String memorySummary;
        public final String displaySummary;
        public final String uiSummary;
        public final String uiLanguage;
        public final boolean allowNativeClientFeatures;
        public final String storageSummary;
        public final List<String> activeFeatures;
        public final List<String> nativeFeatures;
        public final List<String> breadcrumbs;
        public final List<String> recentLogs;

        public EnvironmentSnapshot(
                String moduleVersion,
                String xposedBackend,
                String uptimeSummary,
                String clientName,
                String clientPackage,
                String clientVersion,
                String clientCompatSummary,
                String mappingSummary,
                String androidVersion,
                String abi,
                String memorySummary,
                String displaySummary,
                String uiSummary,
                String uiLanguage,
                boolean allowNativeClientFeatures,
                String storageSummary,
                List<String> activeFeatures,
                List<String> nativeFeatures,
                List<String> breadcrumbs,
                List<String> recentLogs) {
            this.moduleVersion = safe(moduleVersion);
            this.xposedBackend = safe(xposedBackend);
            this.uptimeSummary = safe(uptimeSummary);
            this.clientName = safe(clientName);
            this.clientPackage = safe(clientPackage);
            this.clientVersion = safe(clientVersion);
            this.clientCompatSummary = safe(clientCompatSummary);
            this.mappingSummary = safe(mappingSummary);
            this.androidVersion = safe(androidVersion);
            this.abi = safe(abi);
            this.memorySummary = safe(memorySummary);
            this.displaySummary = safe(displaySummary);
            this.uiSummary = safe(uiSummary);
            this.uiLanguage = safe(uiLanguage);
            this.allowNativeClientFeatures = allowNativeClientFeatures;
            this.storageSummary = safe(storageSummary);
            this.activeFeatures = unmodifiableCopy(activeFeatures);
            this.nativeFeatures = unmodifiableCopy(nativeFeatures);
            this.breadcrumbs = unmodifiableCopy(breadcrumbs);
            this.recentLogs = unmodifiableCopy(recentLogs);
        }

        public String formatSystemSummary() {
            StringBuilder sb = new StringBuilder();
            if (!androidVersion.isEmpty()) sb.append(androidVersion);
            if (!abi.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(abi);
            }
            return sb.length() > 0 ? sb.toString() : "Unknown";
        }
    }

    private DiagnosticReportBuilder() {}

    /**
     * Collects live runtime diagnostics from the host Telegram process without reading any
     * user messages, chat lists, contacts, phone numbers, or API credentials.
     */
    public static EnvironmentSnapshot collect(Context ctx) {
        String modVer = resolveModuleVersion(ctx);
        String backend = resolveBackendLabel();
        String uptime = formatDuration(Math.max(0L, System.currentTimeMillis() - DiagnosticLogBuffer.getSessionStartMs()));

        String clientName = ClientManager.getCurrentDisplayName(ctx);
        String pkg = (Utils.pkgName != null && !Utils.pkgName.isEmpty())
                ? Utils.pkgName
                : (ctx != null ? ctx.getPackageName() : "");
        String[] clientVerPair = resolveClientVersionPair(ctx, pkg);
        String rawClientVer = clientVerPair[0];
        String clientVer = clientVerPair[1];
        String compatSummary = resolveClientCompatSummary(rawClientVer);
        String mappingSummary = resolveMappingSummary();

        String androidVer = "Android " + safe(Build.VERSION.RELEASE) + " (API " + Build.VERSION.SDK_INT + ")";
        String abi = "";
        try {
            if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
                abi = safe(Build.SUPPORTED_ABIS[0]);
            }
        } catch (Throwable ignored) {}

        String memorySummary = resolveMemorySummary();
        String displaySummary = resolveDisplaySummary(ctx);

        String lang = "auto";
        try {
            lang = safe(Translator.getSelectedLanguage());
            if (lang.isEmpty()) lang = "auto";
        } catch (Throwable ignored) {}
        String uiSummary = resolveUiSummary(lang);

        boolean allowNative = false;
        try {
            allowNative = ConfigManager.isAllowNativeClientFeatures();
        } catch (Throwable ignored) {}

        String storageSummary = resolveStorageSummary();

        List<String> activeFeatures = new ArrayList<>();
        List<String> nativeFeatures = new ArrayList<>();
        collectSanitizedFeatures(activeFeatures, nativeFeatures);

        DiagnosticLogBuffer buf = DiagnosticLogBuffer.getDefault();
        List<String> breadcrumbs = buf.getBreadcrumbs();
        List<String> logs = buf.getEntries();

        return new EnvironmentSnapshot(
                modVer, backend, uptime,
                clientName, pkg, clientVer, compatSummary,
                mappingSummary,
                androidVer, abi, memorySummary, displaySummary,
                uiSummary, lang, allowNative, storageSummary,
                activeFeatures, nativeFeatures, breadcrumbs, logs);
    }

    /**
     * Builds the complete human-readable diagnostic report for in-sheet preview, full clipboard
     * copy, and {@code .txt} attachment/export.
     */
    public static String buildFullReport(
            EnvironmentSnapshot snap,
            boolean includeFeatures,
            boolean includeLogs) {
        if (snap == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("==========================================\n");
        sb.append("  TeleVip Next — Diagnostic Report\n");
        sb.append("==========================================\n");
        appendAlignedLine(sb, "Generated",
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date()));

        sb.append("\n[Environment]\n");
        String modLine = snap.uptimeSummary.isEmpty()
                ? snap.moduleVersion
                : (snap.moduleVersion + "  (uptime " + snap.uptimeSummary + ")");
        appendAlignedLine(sb, "Module", modLine);
        appendAlignedLine(sb, "Framework", snap.xposedBackend.isEmpty() ? "Unknown" : snap.xposedBackend);

        StringBuilder clientLine = new StringBuilder();
        if (!snap.clientName.isEmpty()) clientLine.append(snap.clientName);
        if (!snap.clientVersion.isEmpty()) {
            if (clientLine.length() > 0) clientLine.append(' ');
            clientLine.append(snap.clientVersion);
        }
        if (!snap.clientPackage.isEmpty()) {
            if (clientLine.length() > 0) clientLine.append(' ');
            clientLine.append('(').append(snap.clientPackage).append(')');
        }
        appendAlignedLine(sb, "Client", clientLine.length() > 0 ? clientLine.toString() : "Unknown");
        if (!snap.clientCompatSummary.isEmpty()) {
            appendAlignedLine(sb, "Compat", snap.clientCompatSummary);
        }
        appendAlignedLine(sb, "Mapping", snap.mappingSummary.isEmpty() ? "Unknown" : snap.mappingSummary);
        appendAlignedLine(sb, "System", snap.formatSystemSummary());
        if (!snap.displaySummary.isEmpty()) {
            appendAlignedLine(sb, "Display", snap.displaySummary);
        }
        if (!snap.memorySummary.isEmpty()) {
            appendAlignedLine(sb, "Memory", snap.memorySummary);
        }
        appendAlignedLine(sb, "UI", !snap.uiSummary.isEmpty()
                ? snap.uiSummary
                : ("Lang: " + (snap.uiLanguage.isEmpty() ? "auto" : snap.uiLanguage)));
        String nativeLine = (snap.allowNativeClientFeatures ? "Override ON" : "Override OFF")
                + (!snap.nativeFeatures.isEmpty() ? (" (" + snap.nativeFeatures.size() + " built-in)") : "");
        appendAlignedLine(sb, "Native", nativeLine);
        if (!snap.storageSummary.isEmpty()) {
            appendAlignedLine(sb, "Storage", snap.storageSummary);
        }

        if (!snap.breadcrumbs.isEmpty()) {
            sb.append("\n[Session Breadcrumbs (").append(snap.breadcrumbs.size()).append(")]\n");
            for (String crumb : snap.breadcrumbs) {
                sb.append("  • ").append(crumb).append('\n');
            }
        }

        if (includeFeatures) {
            sb.append("\n[Active Features (").append(snap.activeFeatures.size()).append(")]\n");
            if (snap.activeFeatures.isEmpty()) {
                sb.append("  (none)\n");
            } else {
                for (String feat : snap.activeFeatures) {
                    sb.append("  • ").append(feat).append('\n');
                }
            }
            if (!snap.nativeFeatures.isEmpty()) {
                sb.append("\n[Native Built-in Features (").append(snap.nativeFeatures.size()).append(")]\n");
                for (String nat : snap.nativeFeatures) {
                    sb.append("  • ").append(nat).append('\n');
                }
            }
        }

        if (includeLogs) {
            sb.append("\n[Recent Warnings, Errors & Crashes (").append(snap.recentLogs.size()).append(")]\n");
            if (snap.recentLogs.isEmpty()) {
                sb.append("  (no recent errors recorded)\n");
            } else {
                for (int i = 0; i < snap.recentLogs.size(); i++) {
                    if (i > 0) sb.append('\n');
                    sb.append("  #").append(i + 1).append(" ────────────────────────────────────\n");
                    String[] lines = snap.recentLogs.get(i).split("\n");
                    for (String line : lines) {
                        sb.append("  ").append(line).append('\n');
                    }
                }
            }
        }
        return sb.toString();
    }

    private static void appendAlignedLine(StringBuilder sb, String label, String value) {
        sb.append("  ").append(label);
        int pad = Math.max(1, 10 - label.length());
        for (int i = 0; i < pad; i++) sb.append(' ');
        sb.append(": ").append(value).append('\n');
    }

    /**
     * Builds a Telegram deep link ({@code https://t.me/<handle>}) to open the support bot chat.
     */
    public static String buildTelegramBotUrl(String botHandle) {
        return "https://t.me/" + normalizeBotHandle(botHandle);
    }

    public static String normalizeBotHandle(String botHandle) {
        String raw = botHandle != null ? botHandle.trim() : "";
        if (raw.startsWith("https://t.me/")) {
            raw = raw.substring("https://t.me/".length());
        } else if (raw.startsWith("http://t.me/")) {
            raw = raw.substring("http://t.me/".length());
        } else if (raw.startsWith("t.me/")) {
            raw = raw.substring("t.me/".length());
        }
        int slash = raw.indexOf('/');
        if (slash >= 0) raw = raw.substring(0, slash);
        int q = raw.indexOf('?');
        if (q >= 0) raw = raw.substring(0, q);
        while (raw.startsWith("@")) {
            raw = raw.substring(1);
        }
        raw = raw.trim();
        if (raw.isEmpty()) {
            return DEFAULT_SUPPORT_BOT.substring(1);
        }
        return raw;
    }

    public static String formatDisplayHandle(String botHandle) {
        return "@" + normalizeBotHandle(botHandle);
    }

    /**
     * Compares dotted/dashed numeric version strings (e.g. {@code "13.4.5"} vs {@code "13.4.4"}).
     * Returns positive when {@code a > b}, negative when {@code a < b}, or {@code 0} if equal.
     */
    public static int compareVersions(String a, String b) {
        int[] pa = parseVersionParts(a);
        int[] pb = parseVersionParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    static String formatClientCompat(String installedVer, String maxTestedVer) {
        String max = ClientManager.normalizeVersion(maxTestedVer);
        String cur = ClientManager.normalizeVersion(installedVer);
        if (max.isEmpty()) return "";
        if (cur.isEmpty()) return "Tested <= v" + max;
        int cmp = compareVersions(cur, max);
        if (cmp > 0) {
            return "NEWER than tested v" + max;
        }
        return "Tested <= v" + max + " (OK)";
    }

    static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    static String formatDuration(long elapsedMs) {
        if (elapsedMs < 1000L) return "<1s";
        long sec = elapsedMs / 1000L;
        if (sec < 60L) return sec + "s";
        long min = sec / 60L;
        long remSec = sec % 60L;
        if (min < 60L) return min + "m " + remSec + "s";
        long hrs = min / 60L;
        long remMin = min % 60L;
        return hrs + "h " + remMin + "m";
    }

    /**
     * Builds a clean, scannable multi-line caption displayed directly under the attached
     * {@code .txt} report bubble inside Telegram while full details and stack traces live in the file.
     */
    public static String buildAttachmentCaption(
            EnvironmentSnapshot snap,
            boolean includeFeatures,
            boolean includeLogs) {
        if (snap == null) return "🐞 TeleVip Next — Bug Report";
        StringBuilder sb = new StringBuilder();
        sb.append("🐞 TeleVip Next — Bug Report\n\n");
        sb.append("• Module: ").append(snap.moduleVersion).append('\n');
        if (!snap.xposedBackend.isEmpty()) {
            sb.append("• Framework: ").append(snap.xposedBackend).append('\n');
        }
        if (!snap.clientName.isEmpty()) {
            sb.append("• Client: ").append(snap.clientName);
            if (!snap.clientVersion.isEmpty()) sb.append(' ').append(snap.clientVersion);
            if (snap.clientCompatSummary.startsWith("NEWER")) {
                sb.append(" ⚠ ").append(snap.clientCompatSummary);
            }
            sb.append('\n');
        }
        if (!snap.mappingSummary.isEmpty()) {
            sb.append("• Mapping: ").append(snap.mappingSummary).append('\n');
        }
        sb.append("• System: ").append(snap.formatSystemSummary());
        if (includeFeatures) {
            sb.append("\n• Features: ").append(snap.activeFeatures.size()).append(" active");
        }
        if (includeLogs) {
            sb.append("\n• Logs: ").append(snap.recentLogs.size()).append(" recorded");
        }
        return sb.toString();
    }

    /**
     * Writes the full diagnostic report to a timestamped {@code .txt} file inside the host app's
     * external cache ({@code Android/data/<pkg>/cache/televip_reports/}) so Telegram's
     * {@code SendMessagesHelper} allows attaching it without triggering internal-storage security
     * blocks. Keeps at most the 5 newest report files.
     */
    public static File writeTempReportFile(Context ctx, String reportText) {
        File baseDir = null;
        try {
            if (ctx != null) {
                File extCache = ctx.getExternalCacheDir();
                if (extCache != null) {
                    baseDir = new File(extCache, "televip_reports");
                }
            }
        } catch (Throwable ignored) {}
        if (baseDir == null) {
            baseDir = new File(MessageStorage.getStorageFile(), REPORTS_DIR_NAME);
        }
        return writeTempReportFileToDir(baseDir, reportText);
    }

    /** Pure-Java helper for unit testing report file creation and rotation. */
    public static File writeTempReportFileToDir(File dir, String reportText) {
        if (dir == null || reportText == null || reportText.isEmpty()) return null;
        try {
            if (!dir.exists() && !dir.mkdirs()) return null;
            String fileName = "TeleVip_BugReport_"
                    + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".txt";
            File outFile = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(reportText.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            pruneOldReports(dir);
            return outFile;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void pruneOldReports(File dir) {
        try {
            File[] files = dir.listFiles((d, name) -> name != null && name.startsWith("TeleVip_BugReport_") && name.endsWith(".txt"));
            if (files == null || files.length <= MAX_CACHED_REPORTS) return;
            Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (int i = MAX_CACHED_REPORTS; i < files.length; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Saves the full diagnostic report as a plain-text file in the user's Downloads folder
     * (API 29+ via MediaStore, returning a shareable {@code content://} URI) or TeleVip's
     * internal storage fallback on API 27–28.
     */
    public static ExportedReport exportReportToDownloadsWithUri(Context ctx, String reportText) {
        if (ctx == null || reportText == null || reportText.isEmpty()) return null;
        String fileName = "TeleVip_BugReport_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".txt";
        byte[] bytes = reportText.getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                ContentResolver cr = ctx.getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    boolean wrote = false;
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            os.write(bytes);
                            os.flush();
                            wrote = true;
                            return new ExportedReport(uri, "Downloads/" + fileName);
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
            File outFile = new File(MessageStorage.getStorageFile(), fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(bytes);
                fos.flush();
            }
            return new ExportedReport(null, outFile.getName());
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String exportReportToDownloads(Context ctx, String reportText) {
        ExportedReport res = exportReportToDownloadsWithUri(ctx, reportText);
        return res != null ? res.displayPath : null;
    }

    private static int[] parseVersionParts(String raw) {
        String clean = ClientManager.normalizeVersion(raw);
        if (clean.isEmpty()) return new int[0];
        String[] tokens = clean.split("[^0-9]+");
        List<Integer> nums = new ArrayList<>();
        for (String t : tokens) {
            if (t == null || t.isEmpty()) continue;
            try {
                nums.add(Integer.parseInt(t));
            } catch (NumberFormatException ignored) {}
        }
        int[] out = new int[nums.size()];
        for (int i = 0; i < nums.size(); i++) out[i] = nums.get(i);
        return out;
    }

    private static String resolveClientCompatSummary(String installedVersionName) {
        try {
            ClientManager.Client current = ClientManager.getCurrent();
            if (current == null) return "Custom/Unknown client";
            return formatClientCompat(installedVersionName, current.getMaxTestedVersion());
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String resolveMappingSummary() {
        try {
            ClientObfuscationData data = ObfuscationManager.current();
            if (data != null) {
                StringBuilder sb = new StringBuilder("AutoMapping (C:")
                        .append(data.getClassCount())
                        .append(", M:").append(data.getMethodCount())
                        .append(", F:").append(data.getFieldCount());
                int tl = data.getTlDiscriminatorCount();
                if (tl > 0) sb.append(", TL:").append(tl);
                sb.append(')');
                return sb.toString();
            }
        } catch (Throwable ignored) {}

        try {
            Class<?> resolverCls = ResolverRegistry.getResolverClass();
            if (resolverCls != null) {
                return "Static (" + resolverCls.getSimpleName() + ")";
            }
        } catch (Throwable ignored) {}

        return "Direct (unobfuscated)";
    }

    private static String resolveMemorySummary() {
        try {
            Runtime rt = Runtime.getRuntime();
            long usedMb = Math.max(0L, (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L));
            long maxMb = Math.max(1L, rt.maxMemory() / (1024L * 1024L));
            return "Heap " + usedMb + "/" + maxMb + " MB";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String resolveDisplaySummary(Context ctx) {
        if (ctx == null) return "";
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            if (dm == null || dm.density <= 0f) return "";
            int wDp = Math.round(dm.widthPixels / dm.density);
            int hDp = Math.round(dm.heightPixels / dm.density);
            return String.format(Locale.US, "%dx%d dp @%.2fx", wDp, hDp, dm.density);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String resolveUiSummary(String lang) {
        String styleName = "Clean";
        boolean christmas = false;
        try {
            if (ConfigPreferences.isInitialized()) {
                int styleId = ConfigPreferences.getInt(Keys.UiStyle);
                if (styleId == 1) styleName = "LiquidGlass";
                else if (styleId == 2) styleName = "NeonAurora";
                christmas = ConfigPreferences.getBoolean(Keys.ChristmasMode);
            }
        } catch (Throwable ignored) {}

        String themeName = "Unknown";
        try {
            themeName = Theme.isLight() ? "Light" : "Dark";
        } catch (Throwable ignored) {}

        StringBuilder sb = new StringBuilder();
        sb.append(styleName).append(" · ").append(themeName);
        if (christmas) sb.append(" · Holiday");
        sb.append(" · Lang: ").append(lang.isEmpty() ? "auto" : lang);
        try {
            if (Translator.isRtl()) sb.append(" (RTL)");
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    private static String resolveStorageSummary() {
        List<String> parts = new ArrayList<>();
        try {
            File delDb = new File(DeletedMessageDatabase.getDatabasePath());
            if (delDb.isFile() && delDb.length() > 0L) {
                parts.add("DeletedDB " + formatBytes(delDb.length()));
            }
        } catch (Throwable ignored) {}
        try {
            long mediaBytes = DeletedMediaVault.getTotalMediaBytes();
            if (mediaBytes > 0L) {
                parts.add("MediaVault " + formatBytes(mediaBytes));
            }
        } catch (Throwable ignored) {}
        try {
            File editDb = new File(MessageDatabase.getDataBasePath());
            if (editDb.isFile() && editDb.length() > 0L) {
                parts.add("EditsDB " + formatBytes(editDb.length()));
            }
        } catch (Throwable ignored) {}
        try {
            File errLog = DiagnosticLogBuffer.getDefault().getResolvedLogFile();
            if (errLog != null && errLog.isFile() && errLog.length() > 0L) {
                parts.add("ErrorLog " + formatBytes(errLog.length()));
            }
        } catch (Throwable ignored) {}

        if (parts.isEmpty()) return "Empty";
        return String.join(" · ", parts);
    }

    private static void collectSanitizedFeatures(List<String> activeOut, List<String> nativeOut) {
        Set<String> active = new LinkedHashSet<>();
        Set<String> nativeSet = new LinkedHashSet<>();
        try {
            List<ConfigItem> items = ConfigManager.getItems();
            if (items != null) {
                for (ConfigItem item : items) {
                    if (item == null) continue;
                    String key = item.getKey();
                    if (key == null || key.isEmpty()) continue;

                    if (item.getType() == ConfigItem.EXPANDABLE_SWITCH && item.getChildren() != null) {
                        for (ConfigItem child : item.getChildren()) {
                            if (child == null || child.getKey() == null) continue;
                            if (child.isNativeBuiltIn()) {
                                nativeSet.add(child.getKey());
                            } else if (child.getType() == ConfigItem.SWITCH && child.isEnable()) {
                                active.add(child.getKey());
                            }
                        }
                        continue;
                    }

                    if (item.isNativeBuiltIn()) {
                        nativeSet.add(key);
                        continue;
                    }

                    if (item.getType() == ConfigItem.SWITCH && item.isEnable()) {
                        active.add(key);
                        continue;
                    }

                    if (item.getType() == ConfigItem.TEXT) {
                        addComplexFeatureSummary(active, item, key);
                    }
                }
            }
        } catch (Throwable ignored) {}
        activeOut.addAll(active);
        nativeOut.addAll(nativeSet);
    }

    private static void addComplexFeatureSummary(Set<String> active, ConfigItem item, String key) {
        try {
            if (Keys.ShowDeletedMessages.equals(key)) {
                if (ConfigManager.isShowDeletedAnyEnabled()) {
                    List<String> scopes = new ArrayList<>();
                    if (ConfigManager.showDeletedPrivate != null && ConfigManager.showDeletedPrivate.isEnable()) scopes.add("P");
                    if (ConfigManager.showDeletedGroups != null && ConfigManager.showDeletedGroups.isEnable()) scopes.add("G");
                    if (ConfigManager.showDeletedChannels != null && ConfigManager.showDeletedChannels.isEnable()) scopes.add("C");
                    DeletedMessagesConfig.Snapshot snap = DeletedMessagesConfig.load();
                    String suffix = String.join("+", scopes);
                    if (snap.archiveEnabled) suffix += ",Vault";
                    if (snap.saveMediaFiles) suffix += ",Media";
                    active.add(key + " (" + suffix + ")");
                }
            } else if (Keys.HidePhone.equals(key)) {
                int mode = item.getIntValue();
                if (mode == HidePhone.MODE_HIDE) active.add(key + " (Hide)");
                else if (mode == HidePhone.MODE_SPOILER) active.add(key + " (Spoiler)");
            } else if (Keys.DownloadSpeed.equals(key)) {
                int mode = item.getIntValue();
                if (mode == DownloadSpeed.MODE_FAST) active.add(key + " (Fast)");
                else if (mode == DownloadSpeed.MODE_ULTRA) active.add(key + " (Ultra)");
            } else if (Keys.AlwaysShowProxy.equals(key)) {
                int mode = item.getIntValue();
                if (mode == AlwaysShowProxy.MODE_MENU) active.add(key + " (Menu)");
                else if (mode == AlwaysShowProxy.MODE_TOP_BAR) active.add(key + " (TopBar)");
            } else if (Keys.Calendar.equals(key)) {
                int mode = item.getIntValue();
                if (mode > 0) active.add(key + " (" + mode + ")");
            } else if (Keys.MessageFilters.equals(key)) {
                if (MessageFilterConfig.isEnabled()) {
                    MessageFilterConfig.State st = MessageFilterConfig.getState();
                    int ruleCount = st != null && st.rules != null ? st.rules.size() : 0;
                    active.add(key + " (" + ruleCount + " rules)");
                }
            } else if (Keys.TranslatorProvider.equals(key)) {
                if (TranslatorConfig.isEnabled()) {
                    TranslatorConfig.State st = TranslatorConfig.getState();
                    String prov = (st != null && st.provider != null && !st.provider.isEmpty())
                            ? st.provider : "google";
                    active.add(key + " (" + prov + ")");
                }
            } else if (Keys.ProxyScraper.equals(key)) {
                if (ProxyScraperConfig.isEnabled()) active.add(key);
            } else if (Keys.ShowMediaFileSize.equals(key)) {
                if (MediaFileSizeConfig.isEnabled()) active.add(key);
            } else if (Keys.HideBottomBarTabs.equals(key)) {
                if (BottomBarTabsConfig.isCustomized()) active.add(key);
            } else if (Keys.LiquidGlass.equals(key)) {
                int mode = LiquidGlass.getMode();
                if (mode == LiquidGlass.MODE_ON) active.add(key + " (On)");
                else if (mode == LiquidGlass.MODE_OFF) active.add(key + " (Off)");
                else if (mode == LiquidGlass.MODE_NO_BLUR) active.add(key + " (NoBlur)");
            } else if (Keys.SayWhereCopyCameFrom.equals(key)) {
                if (CopyAttributionConfig.isEnabled()) active.add(key);
            }
        } catch (Throwable ignored) {}
    }

    private static String resolveBackendLabel() {
        return XposedCompat.getFrameworkSummary();
    }

    private static String resolveModuleVersion(Context ctx) {
        try {
            if (ctx != null && Utils.modulePath != null) {
                PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(Utils.modulePath, 0);
                if (pi != null && pi.versionName != null) {
                    long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                            ? pi.getLongVersionCode() : pi.versionCode;
                    return "v" + pi.versionName + " (" + code + ")";
                }
            }
        } catch (Throwable ignored) {}
        return "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
    }

    private static String[] resolveClientVersionPair(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return new String[]{"", ""};
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            if (pi == null || pi.versionName == null) return new String[]{"", ""};
            String vn = ClientManager.normalizeVersion(pi.versionName);
            if (vn.isEmpty()) return new String[]{"", ""};
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pi.getLongVersionCode() : pi.versionCode;
            String display = code > 0 ? ("v" + vn + " (" + code + ")") : ("v" + vn);
            return new String[]{vn, display};
        } catch (Throwable ignored) {
            return new String[]{"", ""};
        }
    }

    private static List<String> unmodifiableCopy(List<String> src) {
        return src != null
                ? Collections.unmodifiableList(new ArrayList<>(src))
                : Collections.emptyList();
    }

    private static String safe(String s) {
        return s != null ? s : "";
    }
}
