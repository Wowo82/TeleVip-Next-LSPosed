package com.magiii.televipnext.utils;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import com.magiii.televipnext.BuildConfig;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.logging.Logger;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class JsonAssetReader {

    private static final Map<String, String> rawCache = new ConcurrentHashMap<>();
    private static volatile String cachedFallbackApkPath = null;

    public static JSONObject readObject(String assetPath) {
        String raw = readRaw(assetPath, true);
        if (raw == null) return null;
        try {
            return new JSONObject(raw);
        } catch (Throwable e) {
            Logger.e(e);
            return null;
        }
    }

    public static String readRaw(String assetPath, boolean errorLog) {
        String normalized = normalize(assetPath);

        String cached = rawCache.get(normalized);
        if (cached != null) return cached;

        String apkPath = resolveReadableApkPath();
        if (apkPath == null) {
            if (errorLog) Logger.w("JsonAssetReader: module APK path unavailable -> " + normalized);
            return null;
        }

        try (ZipFile zipFile = new ZipFile(apkPath)) {
            ZipEntry entry = zipFile.getEntry(normalized);
            if (entry == null) {
                if (errorLog) Logger.w("JsonAssetReader: entry not found -> " + normalized);
                return null;
            }

            try (InputStream is = zipFile.getInputStream(entry)) {
                String content = readFully(is);
                rawCache.put(normalized, content);
                return content;
            }
        } catch (Throwable e) {
            Logger.e(e);
            return null;
        }
    }

    public static List<String> listFiles(String dirPath, String extension) {
        List<String> result = new ArrayList<>();
        String normalizedDir = normalize(dirPath);
        if (!normalizedDir.endsWith("/")) normalizedDir += "/";

        String apkPath = resolveReadableApkPath();
        if (apkPath == null) return result;

        try (ZipFile zipFile = new ZipFile(apkPath)) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();

                if (name.startsWith(normalizedDir) && name.endsWith(extension)) {
                    String fileName = name.substring(name.lastIndexOf('/') + 1);
                    result.add(fileName);
                }
            }
        } catch (Throwable e) {
            Logger.e(e);
        }

        return result;
    }

    /**
     * Resolves an existing on-disk path to the module APK without mutating {@link Utils#modulePath}
     * (which {@code UpdateManager} intentionally checks to detect hot module replacements).
     */
    private static String resolveReadableApkPath() {
        String resolved = selectReadableApkPath(
                Utils.modulePath,
                cachedFallbackApkPath,
                JsonAssetReader::queryInstalledModuleSourceDir);
        if (resolved != null && !resolved.equals(Utils.modulePath)) {
            cachedFallbackApkPath = resolved;
        }
        return resolved;
    }

    static String selectReadableApkPath(
            String primaryPath,
            String cachedFallback,
            Supplier<String> liveResolver) {
        if (isExistingFile(primaryPath)) return primaryPath;
        if (isExistingFile(cachedFallback)) return cachedFallback;
        if (liveResolver != null) {
            try {
                String live = liveResolver.get();
                if (isExistingFile(live)) return live;
            } catch (Throwable ignored) {}
        }
        return primaryPath;
    }

    private static boolean isExistingFile(String path) {
        if (path == null || path.isEmpty()) return false;
        try {
            return new File(path).isFile();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String queryInstalledModuleSourceDir() {
        try {
            Context ctx = ApplicationLoaderHook.getApplicationContext();
            if (ctx == null) ctx = Utils.getCurrentActivity();
            if (ctx == null) return null;
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(BuildConfig.APPLICATION_ID, 0);
            return ai != null ? ai.sourceDir : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String normalize(String path) {
        return path.startsWith("/") ? path.substring(1) : path;
    }

    private static String readFully(InputStream is) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int bytesRead;
        while ((bytesRead = is.read(buffer)) != -1) {
            baos.write(buffer, 0, bytesRead);
        }
        return baos.toString("UTF-8");
    }
}