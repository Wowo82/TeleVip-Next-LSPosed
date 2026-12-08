package com.magiii.televipnext.utils;

import com.magiii.televipnext.language.Translator;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class JsonAssetReaderTest {

    private static File resolveAssetsDir() {
        File direct = new File("src/main/assets");
        if (direct.isDirectory()) return direct;
        File fromRoot = new File("app/src/main/assets");
        if (fromRoot.isDirectory()) return fromRoot;
        throw new AssertionError("Could not locate src/main/assets directory");
    }

    @Test
    public void readsAllBundledLangsAndCreditsEvenWhenModulePathIsDeletedOrNull() throws Exception {
        String prevModulePath = Utils.modulePath;
        try {
            // Simulate Android 11-15 stale APK path after hot update (directory deleted by PackageManager
            // and PackageManager visibility blocked inside Telegram).
            Utils.modulePath = "/data/app/~~deleted_stale_dir~~/com.magiii.televipnext-dead/base.apk";
            JsonAssetReader.clearCacheForTests();

            List<String> langFiles = JsonAssetReader.listFiles("assets/lang/", ".json");
            int expectedLangCount = Translator.SUPPORTED_LANGS.length - 1; // exclude "auto"
            assertEquals("All supported language JSON files must be bundled in DEX",
                    expectedLangCount, langFiles.size());

            File assetsDir = resolveAssetsDir();
            Set<String> langSet = new HashSet<>(langFiles);
            for (String code : Translator.SUPPORTED_LANGS) {
                if (Translator.LANG_AUTO.equals(code)) continue;
                String fileName = code + ".json";
                assertTrue("Missing bundled lang: " + fileName, langSet.contains(fileName));
                String expected = new String(
                        Files.readAllBytes(new File(assetsDir, "lang/" + fileName).toPath()),
                        StandardCharsets.UTF_8);
                String actual = JsonAssetReader.readRaw("assets/lang/" + fileName, true);
                assertNotNull("Bundled read returned null for " + fileName, actual);
                assertEquals("Bundled content mismatch for " + fileName, expected, actual);
            }

            // Also verify credits.json & leading-slash normalization with modulePath == null
            Utils.modulePath = null;
            JsonAssetReader.clearCacheForTests();
            String expectedCredits = new String(
                    Files.readAllBytes(new File(assetsDir, "credits.json").toPath()),
                    StandardCharsets.UTF_8);
            assertEquals(expectedCredits, JsonAssetReader.readRaw("/assets/credits.json", true));
            assertNotNull(JsonAssetReader.readRaw("/assets/lang/en.json", true));
        } finally {
            Utils.modulePath = prevModulePath;
            JsonAssetReader.clearCacheForTests();
        }
    }

    @Test
    public void handlesMissingOrInvalidPathsCleanlyWithoutDiskAccess() {
        JsonAssetReader.clearCacheForTests();
        assertNull(JsonAssetReader.readRaw(null, false));
        assertNull(JsonAssetReader.readRaw("", false));
        assertNull(JsonAssetReader.readRaw("assets/does_not_exist.json", false));
        assertTrue(JsonAssetReader.listFiles(null, ".json").isEmpty());
        assertTrue(JsonAssetReader.listFiles("assets/lang", null).isEmpty());
        assertTrue(JsonAssetReader.listFiles("assets/unknown", ".json").isEmpty());
        assertEquals(
                JsonAssetReader.listFiles("assets/lang/", ".json"),
                JsonAssetReader.listFiles("/assets/lang", ".json"));
    }
}
