package com.magiii.televipnext.Configs;

import android.content.SharedPreferences;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.obfuscate.ObfuscationManager;
import com.magiii.televipnext.obfuscate.struct.ClientObfuscationData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class NativeConfigControllerTest {

    private ClientObfuscationData savedClientData;
    private boolean savedAttemptedLoad;
    private Map<String, String> testClassMap;
    private Map<String, String> testMethodMap;
    private Map<String, String> testFieldMap;

    @Before
    public void saveObfuscateMaps() throws Exception {
        NativeConfigController.clearCaches();

        Field curField = ObfuscationManager.class.getDeclaredField("currentClientData");
        curField.setAccessible(true);
        savedClientData = (ClientObfuscationData) curField.get(null);

        Field attField = ObfuscationManager.class.getDeclaredField("attemptedLoad");
        attField.setAccessible(true);
        savedAttemptedLoad = attField.getBoolean(null);

        ClientObfuscationData fakeData = new ClientObfuscationData();
        curField.set(null, fakeData);
        attField.setBoolean(null, true);

        testClassMap = getObfMap(fakeData, "classMap");
        testMethodMap = getObfMap(fakeData, "methodMap");
        testFieldMap = getObfMap(fakeData, "fieldMap");
    }

    @After
    public void restoreObfuscateMaps() throws Exception {
        NativeConfigController.clearCaches();

        Field curField = ObfuscationManager.class.getDeclaredField("currentClientData");
        curField.setAccessible(true);
        curField.set(null, savedClientData);

        Field attField = ObfuscationManager.class.getDeclaredField("attemptedLoad");
        attField.setAccessible(true);
        attField.setBoolean(null, savedAttemptedLoad);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> getObfMap(ClientObfuscationData data, String fieldName) throws Exception {
        Field f = ClientObfuscationData.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        return (Map<String, String>) f.get(data);
    }

    private Map<String, String> getObfMap(String fieldName) {
        if ("classMap".equals(fieldName)) return testClassMap;
        if ("methodMap".equals(fieldName)) return testMethodMap;
        return testFieldMap;
    }

    // --- Fakes matching the real client config architectures ---

    @SuppressWarnings("unused")
    public static final class FakeStaticConfig {
        static boolean enabled = true;

        public static boolean getHidePhoneNumber() {
            return enabled;
        }

        public static void setHidePhoneNumber(boolean value) {
            enabled = value;
        }
    }

    @SuppressWarnings("unused")
    public static class FakeObfNekoItem {
        private final String a; // key
        boolean d; // value
        int toggleCalls = 0;

        FakeObfNekoItem(String key, boolean value) {
            this.a = key;
            this.d = value;
        }

        public boolean a() { // obfuscated Bool()
            return d;
        }

        public boolean i() { // obfuscated toggleConfigBool() — must NEVER be invoked on read!
            toggleCalls++;
            d = !d;
            return d;
        }

        public void f(boolean v) { // obfuscated setConfigBool(Z)
            d = v;
        }
    }

    @SuppressWarnings("unused")
    public static final class FakeSubclassedNekoItem extends FakeObfNekoItem {
        FakeSubclassedNekoItem(String key, boolean value) {
            super(key, value);
        }
    }

    @SuppressWarnings("unused")
    public static final class FakeAmbiguousSetterNekoItem {
        private final String key;
        boolean value;

        FakeAmbiguousSetterNekoItem(String key, boolean value) {
            this.key = key;
            this.value = value;
        }

        public boolean Bool() {
            return value;
        }

        public void x(boolean v) {
            value = v;
        }

        public void y(boolean v) {
            value = !v;
        }
    }

    @SuppressWarnings("unused")
    public static final class FakeNekoConfig {
        static final FakeObfNekoItem HIDE_PHONE = new FakeObfNekoItem("HidePhone", true);
        static final FakeObfNekoItem OTHER = new FakeObfNekoItem("Other", false);
        static final List<FakeObfNekoItem> ITEMS = new ArrayList<>(Arrays.asList(OTHER, HIDE_PHONE));
    }

    @SuppressWarnings("unused")
    public static final class FakeDirectFieldNekoConfig {
        // No Collection field: exercises direct static-field lookup + subclassed hierarchy + fallback setter
        static final FakeSubclassedNekoItem SUB_ITEM = new FakeSubclassedNekoItem("DirectKey", true);
        static final FakeAmbiguousSetterNekoItem AMBIG_ITEM = new FakeAmbiguousSetterNekoItem("AmbigKey", true);
    }

    @SuppressWarnings("unused")
    public static final class FakeCherrygramDelegateConfig {
        public static final FakeCherrygramDelegateConfig OTHER = new FakeCherrygramDelegateConfig(false);
        public static final FakeCherrygramDelegateConfig INSTANCE = new FakeCherrygramDelegateConfig(true);
        boolean val;

        FakeCherrygramDelegateConfig(boolean initial) {
            this.val = initial;
        }

        public boolean getHidden() {
            return val;
        }

        public void setHidden(boolean v) {
            val = v;
        }

        // Literal "get"/"set" methods to verify identity-fallback does NOT accidentally call them
        public boolean get() {
            throw new AssertionError("Unmapped identity fallback 'get' must not be called");
        }

        public void set(boolean v) {
            throw new AssertionError("Unmapped identity fallback 'set' must not be called");
        }
    }

    @SuppressWarnings("unused")
    public static final class FakeTelegraphCache {
        public static boolean scratchFlag = true;
        public static boolean showShortMember = false;
        public static boolean field = true; // must NOT be read/written when unmapped
    }

    @SuppressWarnings("unused")
    public static final class FakeAccountGhostConfig {
        static final boolean[] sendReadPackets = new boolean[]{true, true, true};

        public static boolean isSendReadMessagePackets(int account) {
            return sendReadPackets[account];
        }

        public static void setSendReadMessagePackets(int account, boolean value) {
            sendReadPackets[account] = value;
        }
    }

    @SuppressWarnings("unused")
    public static final class FakeMomoNekoXConfig {
        public static boolean disableStatusUpdate = false;
    }

    @SuppressWarnings("unused")
    public static final class FakeInuBoolItem {
        private final String key;
        private Object value;

        FakeInuBoolItem(String key, boolean value) {
            this.key = key;
            this.value = Boolean.valueOf(value);
        }

        public String getKey() {
            return key;
        }

        public Object getValue() {
            return value;
        }

        public void setValue(Object value) {
            this.value = value;
        }
    }

    @SuppressWarnings("unused")
    public static final class FakeInuConfig {
        public static final FakeInuConfig INSTANCE = new FakeInuConfig();
        static final FakeInuBoolItem GHOST_MASTER = new FakeInuBoolItem("ghost_mode_enabled", false);
        static final FakeInuBoolItem GHOST_HIDE_READ = new FakeInuBoolItem("ghost_hide_read", true);
        static final FakeInuBoolItem UPDATES_ENABLED = new FakeInuBoolItem("updates_enabled", true);
        private static final List<FakeInuBoolItem> ITEMS =
                Arrays.asList(GHOST_MASTER, GHOST_HIDE_READ, UPDATES_ENABLED);

        public List<FakeInuBoolItem> getItems() {
            return ITEMS;
        }
    }

    private static SharedPreferences fakeSharedPrefs(Map<String, Object> data) {
        return (SharedPreferences) Proxy.newProxyInstance(
                NativeConfigControllerTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getBoolean": {
                            String k = (String) args[0];
                            boolean def = (Boolean) args[1];
                            Object v = data.get(k);
                            return v instanceof Boolean ? (Boolean) v : def;
                        }
                        case "edit":
                            return fakeEditor(data);
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private static SharedPreferences.Editor fakeEditor(Map<String, Object> data) {
        Map<String, Object> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(
                NativeConfigControllerTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "putBoolean":
                            pending.put((String) args[0], args[1]);
                            return proxy;
                        case "apply":
                            data.putAll(pending);
                            return null;
                        case "commit":
                            data.putAll(pending);
                            return true;
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private static NativeConfigController.PrefsLookup singlePrefs(String expectedName, SharedPreferences prefs) {
        return name -> expectedName.equals(name) ? prefs : null;
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    @Test
    public void staticAccessorReadsAndWrites() {
        FakeStaticConfig.enabled = true;
        NativeConfigBinding b = NativeConfigBinding.staticAccessor(
                FakeStaticConfig.class.getName(), "getHidePhoneNumber", "setHidePhoneNumber");
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertFalse(FakeStaticConfig.enabled);

        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, true, cl));
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(FakeStaticConfig.enabled);
    }

    @Test
    public void obfuscatedNekoItemReadsSafelyWithoutCallingToggleAndWrites() {
        FakeNekoConfig.HIDE_PHONE.d = true;
        FakeNekoConfig.HIDE_PHONE.toggleCalls = 0;

        getObfMap("classMap").put("tw.nekomimi.nekogram.NekoConfig", FakeNekoConfig.class.getName());
        getObfMap("methodMap").put("NekoConfigItem#Bool", "a");
        getObfMap("methodMap").put("NekoConfigItem#setConfigBool", "f");

        NativeConfigBinding b = NativeConfigBinding.nekoConfigItem(
                "tw.nekomimi.nekogram.NekoConfig", "HidePhone");
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertEquals(0, FakeNekoConfig.HIDE_PHONE.toggleCalls);

        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertFalse(FakeNekoConfig.HIDE_PHONE.d);
        assertEquals(0, FakeNekoConfig.HIDE_PHONE.toggleCalls);

        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, true, cl));
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(FakeNekoConfig.HIDE_PHONE.d);
        assertEquals(0, FakeNekoConfig.HIDE_PHONE.toggleCalls);
    }

    @Test
    public void obfuscatedNekoItemReturnsNullInsteadOfTogglingWhenBoolUnresolved() {
        FakeNekoConfig.HIDE_PHONE.d = true;
        FakeNekoConfig.HIDE_PHONE.toggleCalls = 0;

        getObfMap("classMap").put("tw.nekomimi.nekogram.NekoConfig", FakeNekoConfig.class.getName());
        getObfMap("methodMap").remove("NekoConfigItem#Bool");

        NativeConfigBinding b = NativeConfigBinding.nekoConfigItem(
                "tw.nekomimi.nekogram.NekoConfig", "HidePhone");
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertNull(NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertEquals(0, FakeNekoConfig.HIDE_PHONE.toggleCalls);
        assertTrue(FakeNekoConfig.HIDE_PHONE.d);
    }

    @Test
    public void nekoItemDirectFieldLookupHierarchyAndFallbackSetter() {
        FakeDirectFieldNekoConfig.SUB_ITEM.d = true;
        FakeDirectFieldNekoConfig.SUB_ITEM.toggleCalls = 0;

        getObfMap("methodMap").put("NekoConfigItem#Bool", "a");
        // Omit NekoConfigItem#setConfigBool so unique (boolean)->void fallback on superclass is used
        getObfMap("methodMap").remove("NekoConfigItem#setConfigBool");

        NativeConfigBinding b = NativeConfigBinding.nekoConfigItem(
                FakeDirectFieldNekoConfig.class.getName(), "DirectKey");
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));
        assertFalse(FakeDirectFieldNekoConfig.SUB_ITEM.d);
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertEquals(0, FakeDirectFieldNekoConfig.SUB_ITEM.toggleCalls);
    }

    @Test
    public void nekoItemRejectsAmbiguousFallbackSetter() {
        FakeDirectFieldNekoConfig.AMBIG_ITEM.value = true;
        getObfMap("methodMap").remove("NekoConfigItem#setConfigBool");

        NativeConfigBinding b = NativeConfigBinding.nekoConfigItem(
                FakeDirectFieldNekoConfig.class.getName(), "AmbigKey");
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertFalse(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));
        assertTrue(FakeDirectFieldNekoConfig.AMBIG_ITEM.value);
    }

    @Test
    public void cherrygramDelegatePrefersInstanceAndRejectsUnmappedIdentityFallback() {
        FakeCherrygramDelegateConfig.INSTANCE.val = true;
        FakeCherrygramDelegateConfig.OTHER.val = false;
        String mapKey = "native.cg.TestHidePhone";
        getObfMap("classMap").put(mapKey, FakeCherrygramDelegateConfig.class.getName());

        NativeConfigBinding b = NativeConfigBinding.cherrygramDelegate(mapKey);
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        // Without method mappings, identity fallback ("get"/"set") must be treated as unmapped
        assertNull(NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertFalse(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));

        getObfMap("methodMap").put(mapKey + "#get", "getHidden");
        getObfMap("methodMap").put(mapKey + "#set", "setHidden");

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertFalse(FakeCherrygramDelegateConfig.INSTANCE.val);
        assertFalse(FakeCherrygramDelegateConfig.OTHER.val);

        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, true, cl));
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(FakeCherrygramDelegateConfig.INSTANCE.val);
    }

    @Test
    public void sharedPrefsRespectsGateKeyViaReadAndWriteBinding() {
        Map<String, Object> mainconfig = new HashMap<>();
        mainconfig.put("hideSensitiveData", true);
        mainconfig.put("hideSensitivePhone", true);
        SharedPreferences prefs = fakeSharedPrefs(mainconfig);
        NativeConfigController.PrefsLookup lookup = singlePrefs("mainconfig", prefs);

        NativeConfigBinding b = NativeConfigBinding.sharedPrefsBool("mainconfig", "hideSensitivePhone", true)
                .withGate("hideSensitiveData", false);
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));
        assertTrue(NativeConfigController.writeBinding(lookup, b, false, cl));
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding(lookup, b, cl));
        assertEquals(Boolean.TRUE, mainconfig.get("hideSensitiveData"));
        assertEquals(Boolean.FALSE, mainconfig.get("hideSensitivePhone"));

        // When master gate is off, reading reports false even if child key is true
        mainconfig.put("hideSensitiveData", false);
        mainconfig.put("hideSensitivePhone", true);
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding(lookup, b, cl));

        // Enabling child when master gate is off must enable both master gate and child
        mainconfig.put("hideSensitivePhone", false);
        assertTrue(NativeConfigController.writeBinding(lookup, b, true, cl));
        assertEquals(Boolean.TRUE, mainconfig.get("hideSensitiveData"));
        assertEquals(Boolean.TRUE, mainconfig.get("hideSensitivePhone"));
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));
    }

    @Test
    public void sharedPrefsInvertedWorksViaReadAndWriteBindingWithStaticCache() {
        Map<String, Object> telegraphPrefs = new HashMap<>();
        // Untouched pref with defaultValue=false, inverted() -> DisableNumberRounding = true
        SharedPreferences prefs = fakeSharedPrefs(telegraphPrefs);
        NativeConfigController.PrefsLookup lookup = singlePrefs("telegraph", prefs);

        // Even if static cache is stale (true), SharedPreferences is source of truth when prefs != null
        FakeTelegraphCache.showShortMember = true;
        String mapKey = "native.tg.TestShowShortMember";
        getObfMap("classMap").put(mapKey, FakeTelegraphCache.class.getName());
        getObfMap("fieldMap").put(mapKey + "#field", "showShortMember");

        NativeConfigBinding b = NativeConfigBinding.sharedPrefsBool("telegraph", "show_short_member", false)
                .withStaticCache(mapKey)
                .inverted();
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));

        // Disabling TeleVip feature (false) -> writes effectiveValue=true to prefs AND static cache
        assertTrue(NativeConfigController.writeBinding(lookup, b, false, cl));
        assertEquals(Boolean.TRUE, telegraphPrefs.get("show_short_member"));
        assertTrue(FakeTelegraphCache.showShortMember);
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding(lookup, b, cl));

        // Enabling TeleVip feature (true) -> writes effectiveValue=false to prefs AND static cache
        assertTrue(NativeConfigController.writeBinding(lookup, b, true, cl));
        assertEquals(Boolean.FALSE, telegraphPrefs.get("show_short_member"));
        assertFalse(FakeTelegraphCache.showShortMember);
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));

        // When prefs == null, falls back to static cache (still respecting inverted())
        FakeTelegraphCache.showShortMember = true;
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((NativeConfigController.PrefsLookup) null, b, cl));
    }

    @Test
    public void sharedPrefsUpdatesStaticBooleanCacheImmediately() {
        Map<String, Object> telegraphPrefs = new HashMap<>();
        telegraphPrefs.put("scratch_number", true);
        SharedPreferences prefs = fakeSharedPrefs(telegraphPrefs);
        NativeConfigController.PrefsLookup lookup = singlePrefs("telegraph", prefs);

        FakeTelegraphCache.scratchFlag = false; // intentionally out of sync with disk
        String mapKey = "native.tg.TestScratchNumber";
        getObfMap("classMap").put(mapKey, FakeTelegraphCache.class.getName());
        getObfMap("fieldMap").put(mapKey + "#field", "scratchFlag");

        NativeConfigBinding b = NativeConfigBinding.sharedPrefsBool("telegraph", "scratch_number", false)
                .withStaticCache(mapKey);
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        // Prefs wins over stale static cache
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));
        assertTrue(NativeConfigController.writeBinding(lookup, b, false, cl));
        assertFalse(FakeTelegraphCache.scratchFlag);
        assertEquals(Boolean.FALSE, telegraphPrefs.get("scratch_number"));
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding(lookup, b, cl));

        assertTrue(NativeConfigController.writeBinding(lookup, b, true, cl));
        assertTrue(FakeTelegraphCache.scratchFlag);
        assertEquals(Boolean.TRUE, telegraphPrefs.get("scratch_number"));
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));
    }

    @Test
    public void gateKeyCombinedWithInvertedThrowsIllegalStateExceptionInEitherOrder() {
        try {
            NativeConfigBinding.sharedPrefsBool("mainconfig", "child", true)
                    .withGate("master", false)
                    .inverted();
            fail("Expected IllegalStateException when calling inverted() after withGate()");
        } catch (IllegalStateException expected) {
            // expected
        }

        try {
            NativeConfigBinding.sharedPrefsBool("mainconfig", "child", true)
                    .inverted()
                    .withGate("master", false);
            fail("Expected IllegalStateException when calling withGate() after inverted()");
        } catch (IllegalStateException expected) {
            // expected
        }
    }

    @Test
    public void targetBuilderStoresNativeConfigBindingAndEqualsHashCodeWork() {
        NativeConfigBinding b1 = NativeConfigBinding.sharedPrefsBool("telegraph", "scratch_number", false)
                .withStaticCache(NativeMappingKeys.TG_SCRATCH_NUMBER);
        NativeConfigBinding b2 = NativeConfigBinding.sharedPrefsBool("telegraph", "scratch_number", false)
                .withStaticCache(NativeMappingKeys.TG_SCRATCH_NUMBER);
        NativeConfigBinding b3 = b1.inverted();

        assertEquals(b1, b2);
        assertEquals(b1.hashCode(), b2.hashCode());
        assertNotEquals(b1, b3);

        NativeFeatureTarget target = NativeFeatureTarget.fragment("com.example.Settings")
                .nativeConfig(b1)
                .build();
        assertNotNull(target.nativeConfigBinding);
        assertSame(b1, target.nativeConfigBinding);
    }

    @Test
    public void invertedStaticAccessorFlipsReadAndWritePolarity() {
        FakeStaticConfig.enabled = true; // e.g. native show_stories = true -> HideStories = false
        NativeConfigBinding b = NativeConfigBinding.staticAccessor(
                FakeStaticConfig.class.getName(), "getHidePhoneNumber", "setHidePhoneNumber")
                .inverted();
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, true, cl));
        assertFalse(FakeStaticConfig.enabled);
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl));
    }

    @Test
    public void accountStaticAccessorReadsAndWritesPerAccountWithInversion() {
        FakeAccountGhostConfig.sendReadPackets[0] = true;
        FakeAccountGhostConfig.sendReadPackets[1] = true;
        NativeConfigBinding b = NativeConfigBinding.accountStaticAccessor(
                FakeAccountGhostConfig.class.getName(),
                "isSendReadMessagePackets",
                "setSendReadMessagePackets").inverted();
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        // HideSeen = !sendReadPackets
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, b, cl, 1));
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, b, true, cl, 1));
        assertFalse(FakeAccountGhostConfig.sendReadPackets[1]);
        assertTrue(FakeAccountGhostConfig.sendReadPackets[0]);
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, b, cl, 1));
    }

    @Test
    public void accountStaticAccessorFailsSafelyWhenAccountUnresolved() {
        FakeAccountGhostConfig.sendReadPackets[0] = true;
        NativeConfigBinding b = NativeConfigBinding.accountStaticAccessor(
                FakeAccountGhostConfig.class.getName(),
                "isSendReadMessagePackets",
                "setSendReadMessagePackets");
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        // UserConfig is not on unit-test classpath -> resolveCurrentAccount returns null
        assertNull(NativeConfigController.readBinding((android.content.Context) null, b, cl));
        assertFalse(NativeConfigController.writeBinding((android.content.Context) null, b, false, cl));
        // Account 0 must NOT be silently mutated
        assertTrue(FakeAccountGhostConfig.sendReadPackets[0]);
    }

    @Test
    public void sharedPrefsSupportsDirectClassHashFieldCacheSpec() {
        Map<String, Object> nekoXPrefs = new HashMap<>();
        nekoXPrefs.put("disable_status_update", false);
        SharedPreferences prefs = fakeSharedPrefs(nekoXPrefs);
        NativeConfigController.PrefsLookup lookup = singlePrefs("nekox_cfg", prefs);

        FakeMomoNekoXConfig.disableStatusUpdate = false;
        String directSpec = FakeMomoNekoXConfig.class.getName() + "#disableStatusUpdate";
        NativeConfigBinding b = NativeConfigBinding.sharedPrefsBool("nekox_cfg", "disable_status_update", false)
                .withStaticCache(directSpec);
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();

        assertEquals(Boolean.FALSE, NativeConfigController.readBinding(lookup, b, cl));
        assertTrue(NativeConfigController.writeBinding(lookup, b, true, cl));
        assertTrue(FakeMomoNekoXConfig.disableStatusUpdate);
        assertEquals(Boolean.TRUE, nekoXPrefs.get("disable_status_update"));
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding(lookup, b, cl));
    }

    @Test
    public void inuConfigItemReadsWritesInvertsAndRespectsGate() {
        ClassLoader cl = NativeConfigControllerTest.class.getClassLoader();
        String cls = FakeInuConfig.class.getName();

        FakeInuConfig.GHOST_MASTER.setValue(false);
        FakeInuConfig.GHOST_HIDE_READ.setValue(true);
        FakeInuConfig.UPDATES_ENABLED.setValue(true);

        // Un-gated inverted binding (like HideUpdateApp -> !updates_enabled)
        NativeConfigBinding invertedUpdates = NativeConfigBinding.inuConfigItem(cls, "updates_enabled")
                .inverted();
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, invertedUpdates, cl));
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, invertedUpdates, true, cl));
        assertEquals(Boolean.FALSE, FakeInuConfig.UPDATES_ENABLED.getValue());
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, invertedUpdates, cl));

        // Gated binding: returns FALSE when ghost_mode_enabled gate is off even if item is true
        NativeConfigBinding gatedRead = NativeConfigBinding.inuConfigItem(cls, "ghost_hide_read")
                .withGate("ghost_mode_enabled", false);
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, gatedRead, cl));

        // Writing true enables both item and gate
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, gatedRead, true, cl));
        assertEquals(Boolean.TRUE, FakeInuConfig.GHOST_HIDE_READ.getValue());
        assertEquals(Boolean.TRUE, FakeInuConfig.GHOST_MASTER.getValue());
        assertEquals(Boolean.TRUE, NativeConfigController.readBinding((android.content.Context) null, gatedRead, cl));

        // Writing false turns off only the item while preserving the gate for siblings
        assertTrue(NativeConfigController.writeBinding((android.content.Context) null, gatedRead, false, cl));
        assertEquals(Boolean.FALSE, FakeInuConfig.GHOST_HIDE_READ.getValue());
        assertEquals(Boolean.TRUE, FakeInuConfig.GHOST_MASTER.getValue());
        assertEquals(Boolean.FALSE, NativeConfigController.readBinding((android.content.Context) null, gatedRead, cl));

        // Missing key returns null on read and false on write
        NativeConfigBinding missing = NativeConfigBinding.inuConfigItem(cls, "non_existent_key");
        assertNull(NativeConfigController.readBinding((android.content.Context) null, missing, cl));
        assertFalse(NativeConfigController.writeBinding((android.content.Context) null, missing, true, cl));
    }

    @Test
    public void registryBindingsHaveValidNonNullKeysAndImmutableClientMaps() {
        Map<ClientManager.Client, Map<String, NativeFeatureTarget>> all = NativeFeatureRegistry.allEntries();
        assertFalse(all.isEmpty());
        int bindingCount = 0;

        for (Map.Entry<ClientManager.Client, Map<String, NativeFeatureTarget>> clientEntry : all.entrySet()) {
            Map<String, NativeFeatureTarget> features = clientEntry.getValue();
            try {
                features.put("__immutable_check__", NativeFeatureTarget.infoOnly("x"));
                fail("Registry map for " + clientEntry.getKey() + " must be unmodifiable");
            } catch (UnsupportedOperationException expected) {
                // expected
            }

            for (Map.Entry<String, NativeFeatureTarget> featEntry : features.entrySet()) {
                assertNotNull(featEntry.getKey());
                assertFalse(featEntry.getKey().isEmpty());
                NativeFeatureTarget target = featEntry.getValue();
                assertNotNull(target);
                if ((clientEntry.getKey() == ClientManager.Client.ExteraGram
                        || clientEntry.getKey() == ClientManager.Client.EntinyGram)
                        && target.fallbackTarget != null) {
                    assertEquals(target.nativeConfigBinding, target.fallbackTarget.nativeConfigBinding);
                }
                NativeConfigBinding b = target.nativeConfigBinding;
                if (b == null) continue;
                bindingCount++;
                assertNotNull(b.kind);
                switch (b.kind) {
                    case STATIC_ACCESSOR:
                    case ACCOUNT_STATIC_ACCESSOR:
                        assertNonEmpty(b.className);
                        assertNonEmpty(b.getterMethod);
                        assertNonEmpty(b.setterMethod);
                        break;
                    case NEKO_CONFIG_ITEM:
                        assertNonEmpty(b.className);
                        assertNonEmpty(b.prefKey);
                        break;
                    case CHERRYGRAM_DELEGATE:
                        assertNonEmpty(b.mappingKey);
                        break;
                    case SHARED_PREFS_BOOL:
                        assertNonEmpty(b.prefsName);
                        assertNonEmpty(b.prefKey);
                        assertFalse("gateKey + inverted must not coexist", b.gateKey != null && b.inverted);
                        break;
                    case INU_CONFIG_ITEM:
                        assertNonEmpty(b.className);
                        assertNonEmpty(b.prefKey);
                        assertFalse("gateKey + inverted must not coexist", b.gateKey != null && b.inverted);
                        break;
                }
            }
        }
        assertTrue("Expected registered native config bindings", bindingCount > 30);
    }

    private static void assertNonEmpty(String s) {
        assertNotNull(s);
        assertFalse(s.isEmpty());
    }
}
