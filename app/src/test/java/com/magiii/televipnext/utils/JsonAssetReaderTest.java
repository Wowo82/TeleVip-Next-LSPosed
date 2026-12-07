package com.magiii.televipnext.utils;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class JsonAssetReaderTest {

    @Test
    public void selectsPrimaryWhenPresentAndFallsBackToLiveApkWhenDeleted() throws Exception {
        File tmpDir = Files.createTempDirectory("televip_asset_path_test").toFile();
        File oldApk = new File(tmpDir, "old_base.apk");
        File newApk = new File(tmpDir, "new_base.apk");
        File newerApk = new File(tmpDir, "newer_base.apk");
        try {
            Files.write(oldApk.toPath(), new byte[]{1});
            Files.write(newApk.toPath(), new byte[]{2});
            Files.write(newerApk.toPath(), new byte[]{3});

            AtomicInteger resolverCalls = new AtomicInteger(0);

            // 1. Primary exists -> uses primary immediately without touching live resolver
            String r1 = JsonAssetReader.selectReadableApkPath(
                    oldApk.getAbsolutePath(),
                    null,
                    () -> {
                        resolverCalls.incrementAndGet();
                        return newApk.getAbsolutePath();
                    });
            assertEquals(oldApk.getAbsolutePath(), r1);
            assertEquals(0, resolverCalls.get());

            // 2. Hot APK replacement deletes oldApk -> queries live resolver and returns newApk
            //noinspection ResultOfMethodCallIgnored
            oldApk.delete();
            String r2 = JsonAssetReader.selectReadableApkPath(
                    oldApk.getAbsolutePath(),
                    null,
                    () -> {
                        resolverCalls.incrementAndGet();
                        return newApk.getAbsolutePath();
                    });
            assertEquals(newApk.getAbsolutePath(), r2);
            assertEquals(1, resolverCalls.get());

            // 3. Cached fallback still exists -> reuses cached fallback without querying PackageManager again
            String r3 = JsonAssetReader.selectReadableApkPath(
                    oldApk.getAbsolutePath(),
                    newApk.getAbsolutePath(),
                    () -> {
                        resolverCalls.incrementAndGet();
                        return newerApk.getAbsolutePath();
                    });
            assertEquals(newApk.getAbsolutePath(), r3);
            assertEquals(1, resolverCalls.get());

            // 4. Second hot update deletes cached fallback too -> re-resolves to newerApk
            //noinspection ResultOfMethodCallIgnored
            newApk.delete();
            String r4 = JsonAssetReader.selectReadableApkPath(
                    oldApk.getAbsolutePath(),
                    newApk.getAbsolutePath(),
                    () -> {
                        resolverCalls.incrementAndGet();
                        return newerApk.getAbsolutePath();
                    });
            assertEquals(newerApk.getAbsolutePath(), r4);
            assertEquals(2, resolverCalls.get());

            // 5. All paths missing -> returns primary cleanly (null when null)
            //noinspection ResultOfMethodCallIgnored
            newerApk.delete();
            assertEquals(oldApk.getAbsolutePath(),
                    JsonAssetReader.selectReadableApkPath(oldApk.getAbsolutePath(), null, () -> null));
            assertNull(JsonAssetReader.selectReadableApkPath(null, null, () -> null));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            oldApk.delete();
            //noinspection ResultOfMethodCallIgnored
            newApk.delete();
            //noinspection ResultOfMethodCallIgnored
            newerApk.delete();
            //noinspection ResultOfMethodCallIgnored
            tmpDir.delete();
        }
    }
}
