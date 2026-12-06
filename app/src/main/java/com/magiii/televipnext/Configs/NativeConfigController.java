package com.magiii.televipnext.Configs;

import android.content.Context;
import android.content.SharedPreferences;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unified runtime bridge to read and update client-native settings across supported
 * client config architectures (static accessors, per-account static accessors, Neko
 * ConfigItems, InuConfig items, Kotlin property delegates, SharedPreferences with
 * optional static caches, and read-and-disable int/enum multi-option bindings), including
 * polarity inversion when native boolean naming is negated.
 */
public final class NativeConfigController {

    private static final ConcurrentHashMap<String, Object> NEKO_ITEM_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> INU_ITEM_CACHE = new ConcurrentHashMap<>();

    private NativeConfigController() {}

    static void clearCaches() {
        NEKO_ITEM_CACHE.clear();
        INU_ITEM_CACHE.clear();
    }

    public static Boolean getNativeEnabled(Context context, NativeFeatureTarget target) {
        if (target == null || target.nativeConfigBinding == null) {
            return null;
        }
        return readBinding(context, target.nativeConfigBinding, Utils.classLoader);
    }

    public static boolean disableNative(Context context, NativeFeatureTarget target) {
        return setNativeEnabled(context, target, false);
    }

    public static boolean setNativeEnabled(
            Context context, NativeFeatureTarget target, boolean enabled) {
        if (target == null || target.nativeConfigBinding == null) {
            return false;
        }
        return writeBinding(context, target.nativeConfigBinding, enabled, Utils.classLoader);
    }

    interface PrefsLookup {
        SharedPreferences get(String prefsName);
    }

    static Boolean readBinding(Context context, NativeConfigBinding binding, ClassLoader loader) {
        return readBinding(context, binding, loader, -1);
    }

    static Boolean readBinding(
            Context context, NativeConfigBinding binding, ClassLoader loader, int accountOverride) {
        return readBinding(prefsLookup(context), binding, loader, accountOverride);
    }

    static Boolean readBinding(
            PrefsLookup prefsLookup, NativeConfigBinding binding, ClassLoader loader) {
        return readBinding(prefsLookup, binding, loader, -1);
    }

    static Boolean readBinding(
            PrefsLookup prefsLookup, NativeConfigBinding binding,
            ClassLoader loader, int accountOverride) {
        if (binding == null) return null;
        try {
            Boolean raw;
            switch (binding.kind) {
                case STATIC_ACCESSOR:
                    raw = readStaticAccessor(binding, loader);
                    break;
                case ACCOUNT_STATIC_ACCESSOR:
                    raw = readAccountStaticAccessor(binding, loader, accountOverride);
                    break;
                case NEKO_CONFIG_ITEM:
                    raw = readNekoConfigItem(binding, loader);
                    break;
                case CHERRYGRAM_DELEGATE:
                    raw = readCherrygramDelegate(binding, loader);
                    break;
                case SHARED_PREFS_BOOL:
                    raw = readSharedPrefsBool(prefsLookup, binding, loader);
                    break;
                case INU_CONFIG_ITEM:
                    raw = readInuConfigItem(binding, loader);
                    break;
                case STATIC_INT_DISABLE:
                    raw = readStaticIntDisable(binding, loader);
                    break;
                case SHARED_PREFS_INT_DISABLE:
                    raw = readSharedPrefsIntDisable(prefsLookup, binding, loader);
                    break;
                case INU_INT_DISABLE:
                    raw = readInuIntDisable(binding, loader);
                    break;
                case IME_ACCOUNT_ENUM_DISABLE:
                    raw = readIMeAccountEnumDisable(binding, loader, accountOverride);
                    break;
                default:
                    raw = null;
                    break;
            }
            if (raw == null) return null;
            return binding.inverted ? !raw : raw;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    static boolean writeBinding(
            Context context, NativeConfigBinding binding, boolean value, ClassLoader loader) {
        return writeBinding(context, binding, value, loader, -1);
    }

    static boolean writeBinding(
            Context context, NativeConfigBinding binding, boolean value,
            ClassLoader loader, int accountOverride) {
        return writeBinding(prefsLookup(context), binding, value, loader, accountOverride);
    }

    static boolean writeBinding(
            PrefsLookup prefsLookup, NativeConfigBinding binding, boolean value, ClassLoader loader) {
        return writeBinding(prefsLookup, binding, value, loader, -1);
    }

    static boolean writeBinding(
            PrefsLookup prefsLookup, NativeConfigBinding binding, boolean value,
            ClassLoader loader, int accountOverride) {
        if (binding == null) return false;
        if (value && !binding.supportsEnable()) {
            return false;
        }
        boolean effectiveValue = binding.inverted ? !value : value;
        try {
            switch (binding.kind) {
                case STATIC_ACCESSOR:
                    return writeStaticAccessor(binding, effectiveValue, loader);
                case ACCOUNT_STATIC_ACCESSOR:
                    return writeAccountStaticAccessor(binding, effectiveValue, loader, accountOverride);
                case NEKO_CONFIG_ITEM:
                    return writeNekoConfigItem(binding, effectiveValue, loader);
                case CHERRYGRAM_DELEGATE:
                    return writeCherrygramDelegate(binding, effectiveValue, loader);
                case SHARED_PREFS_BOOL:
                    return writeSharedPrefsBool(prefsLookup, binding, effectiveValue, loader);
                case INU_CONFIG_ITEM:
                    return writeInuConfigItem(binding, effectiveValue, loader);
                case STATIC_INT_DISABLE:
                    return writeStaticIntDisable(binding, loader);
                case SHARED_PREFS_INT_DISABLE:
                    return writeSharedPrefsIntDisable(prefsLookup, binding, loader);
                case INU_INT_DISABLE:
                    return writeInuIntDisable(binding, loader);
                case IME_ACCOUNT_ENUM_DISABLE:
                    return writeIMeAccountEnumDisable(binding, loader, accountOverride);
                default:
                    return false;
            }
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    private static PrefsLookup prefsLookup(Context context) {
        if (context == null) return null;
        return prefsName -> !isEmpty(prefsName)
                ? context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                : null;
    }

    private static void logWarn(String message) {
        try {
            Logger.w(message);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    private static Boolean readStaticAccessor(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Class<?> cls = resolveClass(b.className, loader);
        if (cls == null || isEmpty(b.getterMethod)) return null;
        Method getter = ReflectHelper.findMethodInHierarchy(cls, b.getterMethod, true);
        if (getter == null) return null;
        Object res = getter.invoke(null);
        return (res instanceof Boolean) ? (Boolean) res : null;
    }

    private static boolean writeStaticAccessor(
            NativeConfigBinding b, boolean value, ClassLoader loader) throws Throwable {
        Class<?> cls = resolveClass(b.className, loader);
        if (cls == null || isEmpty(b.setterMethod)) return false;
        Method setter = ReflectHelper.findMethodInHierarchy(cls, b.setterMethod, true, boolean.class);
        if (setter == null) return false;
        setter.invoke(null, value);
        return true;
    }

    private static Boolean readStaticIntDisable(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Class<?> cls = resolveClass(b.className, loader);
        if (cls == null || isEmpty(b.getterMethod)) return null;
        Method getter = ReflectHelper.findMethodInHierarchy(cls, b.getterMethod, true);
        if (getter == null) return null;
        Object res = getter.invoke(null);
        return (res instanceof Integer) ? Boolean.valueOf(((Integer) res).intValue() != b.offIntValue) : null;
    }

    private static boolean writeStaticIntDisable(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Class<?> cls = resolveClass(b.className, loader);
        if (cls == null || isEmpty(b.setterMethod)) return false;
        Method setter = ReflectHelper.findMethodInHierarchy(cls, b.setterMethod, true, int.class);
        if (setter == null) return false;
        setter.invoke(null, b.offIntValue);
        return true;
    }

    private static Boolean readAccountStaticAccessor(
            NativeConfigBinding b, ClassLoader loader, int accountOverride) throws Throwable {
        Class<?> cls = resolveClass(b.className, loader);
        if (cls == null || isEmpty(b.getterMethod)) return null;
        Method getter = ReflectHelper.findMethodInHierarchy(cls, b.getterMethod, true, int.class);
        if (getter == null) return null;
        Integer account = accountOverride >= 0 ? Integer.valueOf(accountOverride) : resolveCurrentAccount(loader);
        if (account == null) return null;
        Object res = getter.invoke(null, account.intValue());
        return (res instanceof Boolean) ? (Boolean) res : null;
    }

    private static boolean writeAccountStaticAccessor(
            NativeConfigBinding b, boolean value, ClassLoader loader, int accountOverride) throws Throwable {
        Class<?> cls = resolveClass(b.className, loader);
        if (cls == null || isEmpty(b.setterMethod)) return false;
        Method setter = ReflectHelper.findMethodInHierarchy(cls, b.setterMethod, true, int.class, boolean.class);
        if (setter == null) return false;
        Integer account = accountOverride >= 0 ? Integer.valueOf(accountOverride) : resolveCurrentAccount(loader);
        if (account == null) return false;
        setter.invoke(null, account.intValue(), value);
        return true;
    }

    private static Integer resolveCurrentAccount(ClassLoader loader) {
        try {
            Class<?> userConfigCls = resolveClass(ClassNames.USER_CONFIG, loader);
            if (userConfigCls == null) return null;
            String selectedAccountField = Obfuscate.getFieldName("UserConfig", "selectedAccount");
            if (isEmpty(selectedAccountField)) return null;
            Field f = ReflectHelper.findFieldIfExists(userConfigCls, selectedAccountField);
            if (f == null || !Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) {
                return null;
            }
            int acc = f.getInt(null);
            return acc >= 0 ? Integer.valueOf(acc) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Boolean readNekoConfigItem(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Object item = findNekoConfigItem(b, loader);
        if (item == null) return null;
        Class<?> itemCls = item.getClass();
        Method boolMethod = findInstanceMethodInHierarchy(itemCls, "Bool");
        if (boolMethod == null) {
            String mapped = Obfuscate.getMethodName(NativeMappingKeys.NEKO_CONFIG_ITEM, "Bool");
            if (!isEmpty(mapped) && !"Bool".equals(mapped)) {
                boolMethod = findInstanceMethodInHierarchy(itemCls, mapped);
            }
        }
        if (boolMethod == null) {
            return null;
        }
        Object res = boolMethod.invoke(item);
        return (res instanceof Boolean) ? (Boolean) res : null;
    }

    private static boolean writeNekoConfigItem(
            NativeConfigBinding b, boolean value, ClassLoader loader) throws Throwable {
        Object item = findNekoConfigItem(b, loader);
        if (item == null) return false;
        Class<?> itemCls = item.getClass();
        Method setMethod = findInstanceMethodInHierarchy(itemCls, "setConfigBool", boolean.class);
        if (setMethod == null) {
            String mapped = Obfuscate.getMethodName(NativeMappingKeys.NEKO_CONFIG_ITEM, "setConfigBool");
            if (!isEmpty(mapped) && !"setConfigBool".equals(mapped)) {
                setMethod = findInstanceMethodInHierarchy(itemCls, mapped, boolean.class);
            }
        }
        if (setMethod == null) {
            Method unique = null;
            boolean ambiguous = false;
            Set<String> seenNames = new HashSet<>();
            for (Class<?> cur = itemCls; cur != null && cur != Object.class && !ambiguous; cur = cur.getSuperclass()) {
                for (Method m : cur.getDeclaredMethods()) {
                    if (Modifier.isStatic(m.getModifiers())
                            || m.isSynthetic()
                            || m.isBridge()
                            || m.getReturnType() != void.class) {
                        continue;
                    }
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 1 && params[0] == boolean.class) {
                        if (!seenNames.add(m.getName())) {
                            continue;
                        }
                        if (unique != null) {
                            unique = null;
                            ambiguous = true;
                            break;
                        }
                        unique = m;
                    }
                }
            }
            if (!ambiguous && unique != null) {
                unique.setAccessible(true);
                setMethod = unique;
            }
        }
        if (setMethod == null || Modifier.isStatic(setMethod.getModifiers())) return false;
        setMethod.invoke(item, value);
        return true;
    }

    private static Object findNekoConfigItem(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Class<?> cfgCls = resolveClass(b.className, loader);
        if (cfgCls == null || isEmpty(b.prefKey)) return null;
        String cacheKey = cfgCls.getName() + "#" + b.prefKey;
        Object cached = NEKO_ITEM_CACHE.get(cacheKey);
        if (cached != null) return cached;

        Field[] fields = cfgCls.getDeclaredFields();
        for (Field f : fields) {
            if (!Modifier.isStatic(f.getModifiers()) || !Collection.class.isAssignableFrom(f.getType())) {
                continue;
            }
            f.setAccessible(true);
            Object val = f.get(null);
            if (!(val instanceof Collection<?>)) continue;
            Object[] snapshot;
            try {
                snapshot = ((Collection<?>) val).toArray();
            } catch (Throwable ignored) {
                continue;
            }
            for (Object item : snapshot) {
                if (item != null && hasMatchingStringField(item, b.prefKey)) {
                    NEKO_ITEM_CACHE.putIfAbsent(cacheKey, item);
                    return item;
                }
            }
        }
        for (Field f : fields) {
            Class<?> ft = f.getType();
            if (!Modifier.isStatic(f.getModifiers())
                    || ft.isPrimitive()
                    || ft == String.class
                    || ft.isArray()
                    || Collection.class.isAssignableFrom(ft)) {
                continue;
            }
            f.setAccessible(true);
            Object val = f.get(null);
            if (val != null && hasMatchingStringField(val, b.prefKey)) {
                NEKO_ITEM_CACHE.putIfAbsent(cacheKey, val);
                return val;
            }
        }
        return null;
    }

    private static boolean hasMatchingStringField(Object obj, String expected) {
        for (Class<?> cur = obj.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    if (expected.equals(f.get(obj))) {
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    private static Boolean readCherrygramDelegate(
            NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Class<?> cls = resolveMappedOnlyClass(b.mappingKey, loader);
        if (cls == null) return null;
        Object instance = findSingletonInstance(cls);
        if (instance == null) return null;
        String getterName = Obfuscate.getMethodName(b.mappingKey, "get");
        if (isEmpty(getterName) || "get".equals(getterName)) return null;
        Method getter = findInstanceMethodInHierarchy(cls, getterName);
        if (getter == null) return null;
        Object res = getter.invoke(instance);
        return (res instanceof Boolean) ? (Boolean) res : null;
    }

    private static boolean writeCherrygramDelegate(
            NativeConfigBinding b, boolean value, ClassLoader loader) throws Throwable {
        Class<?> cls = resolveMappedOnlyClass(b.mappingKey, loader);
        if (cls == null) return false;
        Object instance = findSingletonInstance(cls);
        if (instance == null) return false;
        String setterName = Obfuscate.getMethodName(b.mappingKey, "set");
        if (isEmpty(setterName) || "set".equals(setterName)) return false;
        Method setter = findInstanceMethodInHierarchy(cls, setterName, boolean.class);
        if (setter == null) return false;
        setter.invoke(instance, value);
        return true;
    }

    private static Object findSingletonInstance(Class<?> cls) {
        Field[] fields = cls.getDeclaredFields();
        for (Field f : fields) {
            if (Modifier.isStatic(f.getModifiers())
                    && f.getType() == cls
                    && "INSTANCE".equals(f.getName())) {
                Object inst = readStaticField(f);
                if (inst != null) return inst;
            }
        }
        for (Field f : fields) {
            if (Modifier.isStatic(f.getModifiers())
                    && f.getType() == cls
                    && !"INSTANCE".equals(f.getName())) {
                Object inst = readStaticField(f);
                if (inst != null) return inst;
            }
        }
        return null;
    }

    private static Object readStaticField(Field f) {
        try {
            f.setAccessible(true);
            return f.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Boolean readInuConfigItem(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        if (!isEmpty(b.gateKey)) {
            Object gateItem = findInuConfigItem(b.className, b.gateKey, loader);
            Boolean gate = readInuBoolValue(gateItem);
            if (gate == null) return null;
            if (!gate) return Boolean.FALSE;
        }
        Object item = findInuConfigItem(b.className, b.prefKey, loader);
        return readInuBoolValue(item);
    }

    private static boolean writeInuConfigItem(
            NativeConfigBinding b, boolean value, ClassLoader loader) throws Throwable {
        Object item = findInuConfigItem(b.className, b.prefKey, loader);
        if (item == null || !writeInuBoolValue(item, value)) {
            return false;
        }
        if (value && !isEmpty(b.gateKey)) {
            Object gateItem = findInuConfigItem(b.className, b.gateKey, loader);
            if (gateItem != null) {
                writeInuBoolValue(gateItem, true);
            }
        }
        return true;
    }

    private static Object findInuConfigItem(String configClassName, String key, ClassLoader loader) throws Throwable {
        Class<?> cfgCls = resolveClass(configClassName, loader);
        if (cfgCls == null || isEmpty(key)) return null;
        String cacheKey = cfgCls.getName() + "#" + key;
        Object cached = INU_ITEM_CACHE.get(cacheKey);
        if (cached != null) return cached;

        Object instance = findSingletonInstance(cfgCls);
        Method getItemsMethod = instance != null
                ? findInstanceMethodInHierarchy(cfgCls, "getItems")
                : null;
        if (getItemsMethod == null) {
            getItemsMethod = ReflectHelper.findMethodInHierarchy(cfgCls, "getItems", true);
        }
        if (getItemsMethod != null) {
            Object itemsObj = getItemsMethod.invoke(instance);
            if (itemsObj instanceof Collection<?>) {
                Object[] snapshot = null;
                try {
                    snapshot = ((Collection<?>) itemsObj).toArray();
                } catch (Throwable ignored) {
                }
                if (snapshot != null) {
                    for (Object item : snapshot) {
                        if (item != null && key.equals(getInuItemKey(item))) {
                            INU_ITEM_CACHE.putIfAbsent(cacheKey, item);
                            return item;
                        }
                    }
                }
            }
        }

        for (Field f : cfgCls.getDeclaredFields()) {
            Class<?> ft = f.getType();
            if (!Modifier.isStatic(f.getModifiers())
                    || ft.isPrimitive()
                    || ft == String.class
                    || ft.isArray()
                    || Collection.class.isAssignableFrom(ft)) {
                continue;
            }
            Object val = readStaticField(f);
            if (val != null && key.equals(getInuItemKey(val))) {
                INU_ITEM_CACHE.putIfAbsent(cacheKey, val);
                return val;
            }
        }
        return null;
    }

    private static String getInuItemKey(Object item) {
        Method getKeyMethod = findInstanceMethodInHierarchy(item.getClass(), "getKey");
        if (getKeyMethod != null) {
            try {
                Object res = getKeyMethod.invoke(item);
                if (res instanceof String) {
                    return (String) res;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Class<?> cur = item.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Field f = cur.getDeclaredField("key");
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == String.class) {
                    f.setAccessible(true);
                    Object val = f.get(item);
                    if (val instanceof String) {
                        return (String) val;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Boolean readInuBoolValue(Object item) throws Throwable {
        Object res = readInuRawValue(item);
        return (res instanceof Boolean) ? (Boolean) res : null;
    }

    private static boolean writeInuBoolValue(Object item, boolean value) throws Throwable {
        return writeInuRawValue(item, Boolean.valueOf(value), boolean.class);
    }

    private static Boolean readInuIntDisable(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Object item = findInuConfigItem(b.className, b.prefKey, loader);
        Object res = readInuRawValue(item);
        return (res instanceof Integer) ? Boolean.valueOf(((Integer) res).intValue() != b.offIntValue) : null;
    }

    private static boolean writeInuIntDisable(NativeConfigBinding b, ClassLoader loader) throws Throwable {
        Object item = findInuConfigItem(b.className, b.prefKey, loader);
        return writeInuRawValue(item, Integer.valueOf(b.offIntValue), int.class);
    }

    private static Object readInuRawValue(Object item) throws Throwable {
        if (item == null) return null;
        Method getMethod = findInstanceMethodInHierarchy(item.getClass(), "getValue");
        return getMethod != null ? getMethod.invoke(item) : null;
    }

    private static boolean writeInuRawValue(
            Object item, Object boxedValue, Class<?> primitiveType) throws Throwable {
        if (item == null) return false;
        Class<?> itemCls = item.getClass();
        Method setMethod = findInstanceMethodInHierarchy(itemCls, "setValue", Object.class);
        if (setMethod == null) {
            setMethod = findInstanceMethodInHierarchy(itemCls, "setValue", primitiveType);
        }
        if (setMethod == null) return false;
        setMethod.invoke(item, boxedValue);
        return true;
    }

    private static Boolean readIMeAccountEnumDisable(
            NativeConfigBinding b, ClassLoader loader, int accountOverride) throws Throwable {
        Object accountInstance = resolveIMeAccountInstance(b, loader, accountOverride);
        if (accountInstance == null || isEmpty(b.getterMethod) || isEmpty(b.prefKey)) return null;
        Method getSettings = findInstanceMethodInHierarchy(accountInstance.getClass(), b.getterMethod);
        if (getSettings == null) return null;
        Object settings = getSettings.invoke(accountInstance);
        if (settings == null) return null;
        Field enumField = findUniqueMatchingEnumField(settings.getClass(), b.prefKey);
        if (enumField == null) return null;
        Object current = enumField.get(settings);
        if (!(current instanceof Enum<?>)) return null;
        return Boolean.valueOf(!b.prefKey.equals(((Enum<?>) current).name()));
    }

    private static boolean writeIMeAccountEnumDisable(
            NativeConfigBinding b, ClassLoader loader, int accountOverride) throws Throwable {
        Object accountInstance = resolveIMeAccountInstance(b, loader, accountOverride);
        if (accountInstance == null || isEmpty(b.getterMethod) || isEmpty(b.setterMethod) || isEmpty(b.prefKey)) {
            return false;
        }
        Method getSettings = findInstanceMethodInHierarchy(accountInstance.getClass(), b.getterMethod);
        Method getManager = findInstanceMethodInHierarchy(accountInstance.getClass(), b.setterMethod);
        if (getSettings == null || getManager == null) return false;
        Object settings = getSettings.invoke(accountInstance);
        Object manager = getManager.invoke(accountInstance);
        if (settings == null || manager == null) return false;

        Field enumField = findUniqueMatchingEnumField(settings.getClass(), b.prefKey);
        if (enumField == null) return false;
        Object current = enumField.get(settings);
        if (current instanceof Enum<?> && b.prefKey.equals(((Enum<?>) current).name())) {
            return true;
        }
        Object offEnum = findEnumConstantByName(enumField.getType(), b.prefKey);
        if (offEnum == null) return false;

        Object updatedSettings = copyKotlinDataWithEnum(settings, enumField.getType(), offEnum);
        if (updatedSettings == null) return false;
        return invokeIMeSetSettings(manager, updatedSettings);
    }

    private static Object resolveIMeAccountInstance(
            NativeConfigBinding b, ClassLoader loader, int accountOverride) throws Throwable {
        Class<?> accCls = resolveClass(b.className, loader);
        if (accCls == null) return null;
        Method getInstance = ReflectHelper.findMethodInHierarchy(accCls, "getInstance", true, int.class);
        if (getInstance == null) return null;
        Integer account = accountOverride >= 0 ? Integer.valueOf(accountOverride) : resolveCurrentAccount(loader);
        if (account == null) return null;
        return getInstance.invoke(null, account.intValue());
    }

    private static Field findUniqueMatchingEnumField(Class<?> settingsCls, String enumName) {
        Field unique = null;
        for (Class<?> cur = settingsCls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                if (!ft.isEnum() || findEnumConstantByName(ft, enumName) == null) continue;
                if (unique != null) {
                    return null;
                }
                f.setAccessible(true);
                unique = f;
            }
        }
        return unique;
    }

    private static Object findEnumConstantByName(Class<?> enumCls, String name) {
        if (enumCls == null || !enumCls.isEnum() || isEmpty(name)) return null;
        Object[] constants = enumCls.getEnumConstants();
        if (constants == null) return null;
        for (Object c : constants) {
            if (c instanceof Enum<?> && name.equals(((Enum<?>) c).name())) {
                return c;
            }
        }
        return null;
    }

    private static Object copyKotlinDataWithEnum(
            Object settings, Class<?> enumType, Object newEnumValue) throws Throwable {
        Class<?> settingsCls = settings.getClass();
        Method matched = null;
        int matchedFieldCount = -1;
        int matchedEnumIdx = -1;

        for (Method m : settingsCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.isBridge()) continue;
            if (m.getReturnType() != settingsCls) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length < 3 || params[0] != settingsCls) continue;

            int fieldCount = resolveKotlinCopyFieldCount(params);
            if (fieldCount <= 0 || fieldCount > 30) continue;

            int enumIdx = findUniqueParamIndex(params, 1, fieldCount, enumType);
            if (enumIdx < 0) continue;

            if (matched != null) {
                return null;
            }
            matched = m;
            matchedFieldCount = fieldCount;
            matchedEnumIdx = enumIdx;
        }
        if (matched == null) return null;

        Class<?>[] params = matched.getParameterTypes();
        Object[] args = new Object[params.length];
        args[0] = settings;
        for (int i = 0; i < matchedFieldCount; i++) {
            args[1 + i] = (i == matchedEnumIdx) ? newEnumValue : defaultArgValue(params[1 + i]);
        }
        int mask = ((1 << matchedFieldCount) - 1) & ~(1 << matchedEnumIdx);
        args[1 + matchedFieldCount] = Integer.valueOf(mask);
        if (params.length == matchedFieldCount + 3) {
            args[matchedFieldCount + 2] = null;
        }
        matched.setAccessible(true);
        return matched.invoke(null, args);
    }

    private static int resolveKotlinCopyFieldCount(Class<?>[] params) {
        int len = params.length;
        if (params[len - 1] == int.class) {
            return len - 2;
        }
        if (len >= 4 && params[len - 2] == int.class && params[len - 1] == Object.class) {
            return len - 3;
        }
        return -1;
    }

    private static int findUniqueParamIndex(
            Class<?>[] params, int start, int count, Class<?> targetType) {
        int found = -1;
        for (int i = 0; i < count; i++) {
            if (params[start + i] == targetType) {
                if (found >= 0) {
                    return -1;
                }
                found = i;
            }
        }
        return found;
    }

    private static boolean invokeIMeSetSettings(Object manager, Object newSettings) throws Throwable {
        Class<?> managerCls = manager.getClass();
        Class<?> settingsCls = newSettings.getClass();

        Method uniqueInstance = null;
        boolean ambiguousInstance = false;
        Set<String> seenInstanceNames = new HashSet<>();
        for (Class<?> cur = managerCls; cur != null && cur != Object.class && !ambiguousInstance; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod)
                        || Modifier.isAbstract(mod)
                        || m.isSynthetic()
                        || m.isBridge()
                        || m.getReturnType() != void.class) {
                    continue;
                }
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 1 && params[0] != Object.class && params[0].isAssignableFrom(settingsCls)) {
                    if (!seenInstanceNames.add(m.getName())) continue;
                    if (uniqueInstance != null) {
                        uniqueInstance = null;
                        ambiguousInstance = true;
                        break;
                    }
                    uniqueInstance = m;
                }
            }
        }
        if (ambiguousInstance) {
            return false;
        }
        if (uniqueInstance != null) {
            uniqueInstance.setAccessible(true);
            uniqueInstance.invoke(manager, newSettings);
            return true;
        }

        Method uniqueStatic = null;
        boolean ambiguousStatic = false;
        for (Class<?> cur = managerCls; cur != null && cur != Object.class && !ambiguousStatic; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        || m.isBridge()
                        || m.getReturnType() != void.class) {
                    continue;
                }
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 2
                        && params[0] != Object.class
                        && params[1] != Object.class
                        && params[0].isAssignableFrom(managerCls)
                        && params[1].isAssignableFrom(settingsCls)) {
                    if (uniqueStatic != null) {
                        uniqueStatic = null;
                        ambiguousStatic = true;
                        break;
                    }
                    uniqueStatic = m;
                }
            }
        }
        if (!ambiguousStatic && uniqueStatic != null) {
            uniqueStatic.setAccessible(true);
            uniqueStatic.invoke(null, manager, newSettings);
            return true;
        }
        return false;
    }

    private static Object defaultArgValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == byte.class) return Byte.valueOf((byte) 0);
        if (type == short.class) return Short.valueOf((short) 0);
        if (type == char.class) return Character.valueOf('\0');
        if (type == int.class) return Integer.valueOf(0);
        if (type == long.class) return Long.valueOf(0L);
        if (type == float.class) return Float.valueOf(0f);
        if (type == double.class) return Double.valueOf(0d);
        return null;
    }

    private static SharedPreferences resolvePrefs(PrefsLookup prefsLookup, NativeConfigBinding b) {
        return (prefsLookup != null && b != null && !isEmpty(b.prefsName))
                ? prefsLookup.get(b.prefsName)
                : null;
    }

    private static Boolean readSharedPrefsBool(
            PrefsLookup prefsLookup, NativeConfigBinding b, ClassLoader loader) {
        return readSharedPrefsBool(resolvePrefs(prefsLookup, b), b, loader);
    }

    static Boolean readSharedPrefsBool(
            SharedPreferences prefs, NativeConfigBinding b, ClassLoader loader) {
        if (b == null || isEmpty(b.prefKey)) {
            return null;
        }
        if (prefs != null) {
            if (b.gateKey != null && !prefs.getBoolean(b.gateKey, b.gateDefault)) {
                return Boolean.FALSE;
            }
            return prefs.getBoolean(b.prefKey, b.defaultValue);
        }
        if (b.gateKey == null && !isEmpty(b.cacheMappingKey)) {
            return readStaticBooleanCache(b.cacheMappingKey, loader);
        }
        return null;
    }

    private static boolean writeSharedPrefsBool(
            PrefsLookup prefsLookup, NativeConfigBinding b, boolean value, ClassLoader loader) {
        return writeSharedPrefsBool(resolvePrefs(prefsLookup, b), b, value, loader);
    }

    static boolean writeSharedPrefsBool(
            SharedPreferences prefs, NativeConfigBinding b, boolean value, ClassLoader loader) {
        if (prefs == null || b == null || isEmpty(b.prefKey)) {
            return false;
        }
        SharedPreferences.Editor editor = prefs.edit().putBoolean(b.prefKey, value);
        if (value && !isEmpty(b.gateKey)) {
            editor.putBoolean(b.gateKey, true);
        }
        editor.apply();
        if (!isEmpty(b.cacheMappingKey)) {
            if (!writeStaticBooleanCache(b.cacheMappingKey, value, loader)) {
                logWarn("NativeConfigController: failed to update static cache " + b.cacheMappingKey);
            }
        }
        return true;
    }

    private static Boolean readSharedPrefsIntDisable(
            PrefsLookup prefsLookup, NativeConfigBinding b, ClassLoader loader) {
        if (b == null || isEmpty(b.prefKey)) {
            return null;
        }
        SharedPreferences prefs = resolvePrefs(prefsLookup, b);
        if (prefs != null) {
            return Boolean.valueOf(prefs.getInt(b.prefKey, b.defaultIntValue) != b.offIntValue);
        }
        if (!isEmpty(b.cacheMappingKey)) {
            Integer cached = readStaticIntCache(b.cacheMappingKey, loader);
            return cached != null ? Boolean.valueOf(cached.intValue() != b.offIntValue) : null;
        }
        return null;
    }

    private static boolean writeSharedPrefsIntDisable(
            PrefsLookup prefsLookup, NativeConfigBinding b, ClassLoader loader) {
        SharedPreferences prefs = resolvePrefs(prefsLookup, b);
        if (prefs == null || b == null || isEmpty(b.prefKey)) {
            return false;
        }
        prefs.edit().putInt(b.prefKey, b.offIntValue).apply();
        if (!isEmpty(b.cacheMappingKey)) {
            if (!writeStaticIntCache(b.cacheMappingKey, b.offIntValue, loader)) {
                logWarn("NativeConfigController: failed to update static int cache " + b.cacheMappingKey);
            }
        }
        return true;
    }

    private static Boolean readStaticBooleanCache(String cacheSpec, ClassLoader loader) {
        try {
            Field f = resolveStaticCacheField(cacheSpec, boolean.class, loader);
            if (f != null) {
                return f.getBoolean(null);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean writeStaticBooleanCache(String cacheSpec, boolean value, ClassLoader loader) {
        try {
            Field f = resolveStaticCacheField(cacheSpec, boolean.class, loader);
            if (f != null) {
                f.setBoolean(null, value);
                return true;
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        return false;
    }

    private static Integer readStaticIntCache(String cacheSpec, ClassLoader loader) {
        try {
            Field f = resolveStaticCacheField(cacheSpec, int.class, loader);
            if (f != null) {
                return Integer.valueOf(f.getInt(null));
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean writeStaticIntCache(String cacheSpec, int value, ClassLoader loader) {
        try {
            Field f = resolveStaticCacheField(cacheSpec, int.class, loader);
            if (f != null) {
                f.setInt(null, value);
                return true;
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        return false;
    }

    private static Field resolveStaticCacheField(
            String cacheSpec, Class<?> expectedType, ClassLoader loader) {
        if (isEmpty(cacheSpec)) return null;
        Class<?> cls;
        String fieldName;
        int hashIdx = cacheSpec.indexOf('#');
        if (hashIdx > 0 && hashIdx < cacheSpec.length() - 1) {
            cls = resolveClass(cacheSpec.substring(0, hashIdx), loader);
            fieldName = cacheSpec.substring(hashIdx + 1);
        } else {
            cls = resolveMappedOnlyClass(cacheSpec, loader);
            fieldName = Obfuscate.getFieldName(cacheSpec, "field");
            if ("field".equals(fieldName)) {
                return null;
            }
        }
        if (cls == null || isEmpty(fieldName)) return null;
        Field f = ReflectHelper.findFieldIfExists(cls, fieldName);
        if (f != null && Modifier.isStatic(f.getModifiers()) && f.getType() == expectedType) {
            return f;
        }
        return null;
    }

    private static Method findInstanceMethodInHierarchy(
            Class<?> clazz, String methodName, Class<?>... parameterTypes) {
        if (clazz == null || isEmpty(methodName)) return null;
        for (Class<?> cur = clazz; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Method m = cur.getDeclaredMethod(methodName, parameterTypes);
                if (!Modifier.isStatic(m.getModifiers())) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    private static Class<?> resolveMappedOnlyClass(String mappingKey, ClassLoader loader) {
        if (isEmpty(mappingKey)) return null;
        String mapped = Obfuscate.getClassName(mappingKey);
        if (isEmpty(mapped) || mappingKey.equals(mapped)) {
            return null;
        }
        try {
            return Class.forName(mapped, false, loader != null ? loader : NativeConfigController.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> resolveClass(String name, ClassLoader loader) {
        if (isEmpty(name)) return null;
        Class<?> cls = ClassLoad.getClass(name, loader, false);
        if (cls != null) return cls;
        try {
            return Class.forName(name, false, loader != null ? loader : NativeConfigController.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }
}
