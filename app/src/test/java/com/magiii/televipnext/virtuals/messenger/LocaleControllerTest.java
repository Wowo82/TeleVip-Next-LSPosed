package com.magiii.televipnext.virtuals.messenger;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LocaleControllerTest {

    private static final class MockR8LocaleController {
        static String currentSettings = "Налаштування";

        public static String L0(int resId) {
            return M0(resId, null);
        }

        public static String M0(int resId, String key) {
            if ("Settings".equals(key)) {
                return currentSettings;
            }
            if (resId == 0x7f0fd9b7) {
                return currentSettings;
            }
            return "LOC_ERR:" + key;
        }
    }

    private static final class MockPlainOrderLocaleController {
        public static String getString(int resId) {
            return getString(null, resId);
        }

        public static String getString(String key, int resId) {
            if ("Settings".equals(key)) {
                return "Cài đặt";
            }
            if (resId == 0x7f0f1234) {
                return "Cài đặt";
            }
            return "LOC_ERR:" + key;
        }
    }

    private static final class MockCherrygramUnicodeLocaleController {
        public static String 㙊(int resId) {
            return 㲤(null, resId);
        }

        public static String 㲤(String key, int resId) {
            if ("Settings".equals(key)) {
                return "Настройки";
            }
            return "LOC_ERR:" + key;
        }
    }

    private static final class MockOneArgStringLocaleController {
        public static String getString(String key) {
            if ("Settings".equals(key)) {
                return "设置";
            }
            return "LOC_ERR:" + key;
        }
    }

    private static final class MockResIdOnlyLocaleController {
        public static String L0(int resId) {
            if (resId == 0x7f0fd9b7) {
                return "Налаштування";
            }
            return "LOC_ERR:null";
        }
    }

    private static final class MockLegacyEnglishFallbackLocaleController {
        public static String getString(String key, int resId) {
            if (resId == 0) {
                return "LOC_ERR:" + key;
            }
            if (resId == 0x7f0f5555) {
                return "Settings";
            }
            return "LOC_ERR:" + key;
        }
    }

    @Test
    public void getStringFromLocaleClass_resolvesR8IntStringOrderWithoutResId() {
        MockR8LocaleController.currentSettings = "Налаштування";
        assertEquals(
                "Налаштування",
                LocaleController.getStringFromLocaleClass(
                        MockR8LocaleController.class, "M0", "L0", "Settings", 0));

        // Live language switch must take effect immediately without stale string caching.
        MockR8LocaleController.currentSettings = "Налаштуваннячка";
        assertEquals(
                "Налаштуваннячка",
                LocaleController.getStringFromLocaleClass(
                        MockR8LocaleController.class, "M0", "L0", "Settings", 0));
    }

    @Test
    public void getStringFromLocaleClass_resolvesStringIntOrderAndUnicodeNames() {
        assertEquals(
                "Cài đặt",
                LocaleController.getStringFromLocaleClass(
                        MockPlainOrderLocaleController.class, "getString", "getString", "Settings", 0));
        assertEquals(
                "Настройки",
                LocaleController.getStringFromLocaleClass(
                        MockCherrygramUnicodeLocaleController.class, "㲤", "㙊", "Settings", 0));
    }

    @Test
    public void getStringFromLocaleClass_fallsBackToPlainOneArgAndIntResId() {
        assertEquals(
                "设置",
                LocaleController.getStringFromLocaleClass(
                        MockOneArgStringLocaleController.class, "getStringByKey", "getString", "Settings", 0));

        assertNull(LocaleController.getStringFromLocaleClass(
                MockResIdOnlyLocaleController.class, "getStringByKey", "L0", "Settings", 0));
        assertEquals(
                "Налаштування",
                LocaleController.getStringFromLocaleClass(
                        MockResIdOnlyLocaleController.class, "getStringByKey", "L0", "Settings", 0x7f0fd9b7));
    }

    @Test
    public void getStringFromLocaleClass_rejectsLocErrAndAllowsResIdRetry() {
        assertNull(LocaleController.getStringFromLocaleClass(
                MockLegacyEnglishFallbackLocaleController.class, "getString", "getString", "Settings", 0));
        assertEquals(
                "Settings",
                LocaleController.getStringFromLocaleClass(
                        MockLegacyEnglishFallbackLocaleController.class, "getString", "getString", "Settings", 0x7f0f5555));
        assertNull(LocaleController.getStringFromLocaleClass(
                MockR8LocaleController.class, "M0", "L0", "UnknownKey", 0));
    }

    @Test
    public void isValidLocalizedString_rejectsNullEmptyAndLocErr() {
        assertFalse(LocaleController.isValidLocalizedString(null));
        assertFalse(LocaleController.isValidLocalizedString(""));
        assertFalse(LocaleController.isValidLocalizedString("LOC_ERR"));
        assertFalse(LocaleController.isValidLocalizedString("LOC_ERR:Settings"));
        assertTrue(LocaleController.isValidLocalizedString("Settings"));
        assertTrue(LocaleController.isValidLocalizedString("Налаштування"));
    }

    @Test
    public void parseStringResourceIdTable_readsLittleEndianPairsAndRejectsInvalidStreams() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        writeLeInt(dos, 2);
        writeLeInt(dos, 0x7f0fd9b7);
        writeLeInt(dos, "Settings".hashCode());
        writeLeInt(dos, 0x7f0ff339);
        writeLeInt(dos, "Contacts".hashCode());
        dos.flush();

        Map<Integer, Integer> table = LocaleController.parseStringResourceIdTable(
                new ByteArrayInputStream(baos.toByteArray()));
        assertNotNull(table);
        assertEquals(Integer.valueOf(0x7f0fd9b7), table.get("Settings".hashCode()));
        assertEquals(Integer.valueOf(0x7f0ff339), table.get("Contacts".hashCode()));

        assertNull(LocaleController.parseStringResourceIdTable(null));
        assertNull(LocaleController.parseStringResourceIdTable(new ByteArrayInputStream(new byte[]{0, 0, 0, 0})));
        assertNull(LocaleController.parseStringResourceIdTable(new ByteArrayInputStream(new byte[]{1, 0, 0, 0, 1, 2})));
    }

    private static void writeLeInt(DataOutputStream dos, int value) throws IOException {
        dos.writeInt(Integer.reverseBytes(value));
    }
}
