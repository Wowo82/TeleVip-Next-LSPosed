package com.magiii.televipnext.utils;

import com.magiii.televipnext.logging.Logger;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

/**
 * Reads JSON assets shipped with the module.
 * <p>
 * All module JSON assets ({@code assets/credits.json} and {@code assets/lang/*.json}) are
 * embedded into the compile-time generated {@link BundledJsonAssets} class inside module DEX,
 * making them 100% version-matched, zero-disk-I/O, and immune to stale {@link Utils#modulePath}
 * paths after hot APK updates, {@code InMemoryDexClassLoader}, and Android 11+ Package Visibility.
 */
public class JsonAssetReader {

    private static final Map<String, String> rawCache = new ConcurrentHashMap<>();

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
        if (assetPath == null || assetPath.isEmpty()) return null;
        String normalized = normalize(assetPath);

        String cached = rawCache.get(normalized);
        if (cached != null) return cached;

        String b64 = BundledJsonAssets.getGzipBase64(normalized);
        if (b64 != null) {
            String decoded = decodeGzipBase64(b64);
            if (decoded != null) {
                rawCache.put(normalized, decoded);
                return decoded;
            }
        }

        if (errorLog) Logger.w("JsonAssetReader: bundled asset not found -> " + normalized);
        return null;
    }

    public static List<String> listFiles(String dirPath, String extension) {
        List<String> result = new ArrayList<>();
        if (dirPath == null || extension == null) return result;
        String normalizedDir = normalize(dirPath);
        if (!normalizedDir.endsWith("/")) normalizedDir += "/";

        for (String name : BundledJsonAssets.PATHS) {
            if (name.startsWith(normalizedDir) && name.endsWith(extension)) {
                result.add(name.substring(name.lastIndexOf('/') + 1));
            }
        }
        return result;
    }

    static void clearCacheForTests() {
        rawCache.clear();
    }

    private static String decodeGzipBase64(String b64) {
        try {
            byte[] compressed = Base64.getDecoder().decode(b64);
            try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(compressed.length * 4);
                byte[] buf = new byte[4096];
                int n;
                while ((n = gis.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Throwable e) {
            Logger.e(e);
            return null;
        }
    }

    private static String normalize(String path) {
        return path.startsWith("/") ? path.substring(1) : path;
    }
}
