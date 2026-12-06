package com.magiii.televipnext.virtuals.messenger;

import android.content.Context;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.magiii.televipnext.xposed.ReflectHelper;

public class LocaleController {

    Object localeController;

    public LocaleController() {
        ensureInstance();
    }

    private void ensureInstance() {
        if (localeController != null) return;
        try {
            Class<?> cls = ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER, Utils.classLoader, false);
            if (cls != null) {
                String method = Obfuscate.getMethodName("LocaleController", "getInstance");
                if (ReflectHelper.findMethodExactIfExists(cls, method) != null) {
                    localeController = ReflectHelper.callStaticMethod(cls, method);
                }
            }
        } catch (Throwable ignored) {}
    }

    public Locale getCurrentLocale() {
        ensureInstance();
        if (localeController != null) {
            Class<?> cls = localeController.getClass();
            try {
                String mappedMethod = Obfuscate.getMethodName("LocaleController", "getCurrentLocale");
                if (ReflectHelper.findMethodExactIfExists(cls, mappedMethod) != null) {
                    Object val = ReflectHelper.callMethod(localeController, mappedMethod);
                    if (val instanceof Locale) return (Locale) val;
                }
                if (!"getCurrentLocale".equals(mappedMethod)
                        && ReflectHelper.findMethodExactIfExists(cls, "getCurrentLocale") != null) {
                    Object val = ReflectHelper.callMethod(localeController, "getCurrentLocale");
                    if (val instanceof Locale) return (Locale) val;
                }
                Method singleGetter = null;
                int count = 0;
                for (Method m : cls.getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers())
                            && m.getParameterTypes().length == 0
                            && m.getReturnType() == Locale.class) {
                        singleGetter = m;
                        count++;
                    }
                }
                if (count == 1 && singleGetter != null) {
                    singleGetter.setAccessible(true);
                    Object val = singleGetter.invoke(localeController);
                    if (val instanceof Locale) return (Locale) val;
                }
            } catch (Throwable ignored) {}

            try {
                String mappedField = Obfuscate.getFieldName("LocaleController", "currentLocale");
                Object val = ReflectHelper.getObjectField(localeController, mappedField);
                if (val instanceof Locale) return (Locale) val;
            } catch (Throwable ignored) {}

            try {
                for (Field f : cls.getDeclaredFields()) {
                    if (f.getType() == Locale.class && !Modifier.isStatic(f.getModifiers())) {
                        f.setAccessible(true);
                        Object val = f.get(localeController);
                        if (val instanceof Locale) return (Locale) val;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return Locale.getDefault();
    }

    public static boolean isRTL() {
        try {
            return ReflectHelper.getStaticBooleanField(ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER), Obfuscate.getFieldName("LocaleController", "isRTL"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static volatile boolean statusFormattersResolved;
    private static Method formatDateOnlineMethod;
    private static Method formatUserStatus4Method;
    private static Method formatUserStatus3Method;
    private static Method formatUserStatus2Method;

    private static final String STRING_RESOURCE_IDS_ASSET = "string_resource_ids.bin";
    private static final int MAX_BINARY_STRING_ENTRIES = 200_000;
    private static final ConcurrentHashMap<String, Integer> KEY_RES_ID_CACHE = new ConcurrentHashMap<>();
    private static volatile boolean binaryResIdsLoaded;
    private static volatile Map<Integer, Integer> binaryHashToResId;

    static boolean isValidLocalizedString(String value) {
        return value != null && !value.isEmpty() && !value.startsWith("LOC_ERR");
    }

    /**
     * Resolves a Telegram localized string by resource ID using {@code LocaleController.getString(int)}.
     */
    public static String getString(int resId) {
        if (resId <= 0) return null;
        Class<?> localeCls = ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER, Utils.classLoader, false);
        return getStringByRes(localeCls, Obfuscate.getMethodName("LocaleController", "getString"), resId);
    }

    /**
     * Resolves a Telegram localized string by string key (e.g. {@code "Settings"}) directly through
     * Telegram's {@code LocaleController}, independent of Android {@code R$string} or
     * {@code resources.arsc} entry names.
     */
    public static String getString(String key) {
        return getString((Context) null, key);
    }

    /**
     * Resolves a Telegram localized string by string key, falling back to resource ID lookup
     * ({@code Resources.getIdentifier}, {@code R$string}, and {@code assets/string_resource_ids.bin})
     * and Android resources when needed. Never caches the localized text itself so live language
     * switches in Telegram take effect immediately.
     */
    public static String getString(Context ctx, String key) {
        if (key == null || key.isEmpty()) return null;
        Class<?> localeCls = ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER, Utils.classLoader, false);
        String mappedByKey = Obfuscate.getMethodName("LocaleController", "getStringByKey");
        String mappedByInt = Obfuscate.getMethodName("LocaleController", "getString");

        String direct = getStringFromLocaleClass(localeCls, mappedByKey, mappedByInt, key, 0);
        if (isValidLocalizedString(direct)) {
            return direct;
        }

        int resId = resolveStringResId(ctx, key);
        if (resId > 0) {
            String localized = getStringFromLocaleClass(localeCls, mappedByKey, mappedByInt, key, resId);
            if (isValidLocalizedString(localized)) {
                return localized;
            }
            if (ctx != null) {
                try {
                    String s = ctx.getString(resId);
                    if (isValidLocalizedString(s)) return s;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    static String getStringFromLocaleClass(
            Class<?> localeCls,
            String mappedByKey,
            String mappedByInt,
            String key,
            int resId) {
        if (localeCls == null) return null;
        if (key != null && !key.isEmpty()) {
            String byMapped = invokeTwoArgGetString(localeCls, mappedByKey, key, resId);
            if (isValidLocalizedString(byMapped)) return byMapped;

            if (!"getString".equals(mappedByKey)) {
                String byPlainTwoArg = invokeTwoArgGetString(localeCls, "getString", key, resId);
                if (isValidLocalizedString(byPlainTwoArg)) return byPlainTwoArg;
            }

            String byPlainOneArg = invokeOneArgStringGetString(localeCls, "getString", key);
            if (isValidLocalizedString(byPlainOneArg)) return byPlainOneArg;
        }
        if (resId > 0) {
            return getStringByRes(localeCls, mappedByInt, resId);
        }
        return null;
    }

    private static String invokeTwoArgGetString(Class<?> localeCls, String methodName, String key, int resId) {
        if (methodName == null || methodName.isEmpty()) return null;
        try {
            Method strInt = ReflectHelper.findMethodInHierarchy(
                    localeCls, methodName, true, String.class, int.class);
            if (strInt != null && strInt.getReturnType() == String.class) {
                Object res = strInt.invoke(null, key, resId);
                if (res instanceof String && isValidLocalizedString((String) res)) {
                    return (String) res;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Method intStr = ReflectHelper.findMethodInHierarchy(
                    localeCls, methodName, true, int.class, String.class);
            if (intStr != null && intStr.getReturnType() == String.class) {
                Object res = intStr.invoke(null, resId, key);
                if (res instanceof String && isValidLocalizedString((String) res)) {
                    return (String) res;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String invokeOneArgStringGetString(Class<?> localeCls, String methodName, String key) {
        if (methodName == null || methodName.isEmpty()) return null;
        try {
            Method m = ReflectHelper.findMethodInHierarchy(localeCls, methodName, true, String.class);
            if (m != null && m.getReturnType() == String.class) {
                Object res = m.invoke(null, key);
                if (res instanceof String && isValidLocalizedString((String) res)) {
                    return (String) res;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String getStringByRes(Class<?> localeCls, String mappedByInt, int resId) {
        if (localeCls == null || resId <= 0) return null;
        try {
            Method m = mappedByInt != null
                    ? ReflectHelper.findMethodInHierarchy(localeCls, mappedByInt, true, int.class)
                    : null;
            if (m == null && !"getString".equals(mappedByInt)) {
                m = ReflectHelper.findMethodInHierarchy(localeCls, "getString", true, int.class);
            }
            if (m != null && m.getReturnType() == String.class) {
                Object res = m.invoke(null, resId);
                if (res instanceof String && isValidLocalizedString((String) res)) {
                    return (String) res;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int resolveStringResId(Context ctx, String key) {
        Integer cached = KEY_RES_ID_CACHE.get(key);
        if (cached != null) return cached;

        int resId = 0;
        if (ctx != null && ctx.getResources() != null) {
            try {
                resId = ctx.getResources().getIdentifier(key, "string", ctx.getPackageName());
            } catch (Throwable ignored) {
            }
        }
        if (resId == 0) {
            Class<?> rString = ClassLoad.getClass("org.telegram.messenger.R$string", Utils.classLoader, false);
            if (rString != null) {
                try {
                    resId = ReflectHelper.getStaticIntField(rString, key);
                } catch (Throwable ignored) {
                }
            }
        }
        if (resId == 0 && ctx != null) {
            Map<Integer, Integer> table = loadBinaryStringResourceIds(ctx);
            if (table != null) {
                Integer fromTable = table.get(key.hashCode());
                if (fromTable != null) {
                    resId = fromTable;
                }
            }
        }
        if (resId != 0 || (ctx != null && ctx.getResources() != null)) {
            KEY_RES_ID_CACHE.put(key, resId);
        }
        return resId;
    }

    private static Map<Integer, Integer> loadBinaryStringResourceIds(Context ctx) {
        if (binaryResIdsLoaded) return binaryHashToResId;
        synchronized (LocaleController.class) {
            if (binaryResIdsLoaded) return binaryHashToResId;
            try {
                if (ctx != null && ctx.getAssets() != null) {
                    try (InputStream in = ctx.getAssets().open(STRING_RESOURCE_IDS_ASSET)) {
                        binaryHashToResId = parseStringResourceIdTable(in);
                    }
                }
            } catch (Throwable ignored) {
            }
            binaryResIdsLoaded = true;
            return binaryHashToResId;
        }
    }

    static Map<Integer, Integer> parseStringResourceIdTable(InputStream in) {
        if (in == null) return null;
        try {
            DataInputStream dis = new DataInputStream(new BufferedInputStream(in));
            int count = Integer.reverseBytes(dis.readInt());
            if (count <= 0 || count > MAX_BINARY_STRING_ENTRIES) {
                return null;
            }
            Map<Integer, Integer> hashToResId = new HashMap<>(count);
            for (int i = 0; i < count; i++) {
                int resId = Integer.reverseBytes(dis.readInt());
                int keyHash = Integer.reverseBytes(dis.readInt());
                if (resId != 0) {
                    hashToResId.putIfAbsent(keyHash, resId);
                }
            }
            return hashToResId;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void ensureStatusFormatters() {
        if (statusFormattersResolved) return;
        synchronized (LocaleController.class) {
            if (statusFormattersResolved) return;
            try {
                Class<?> lcCls = ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER, Utils.classLoader, false);
                Class<?> userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
                if (lcCls != null) {
                    formatDateOnlineMethod = findUniqueStaticMethod(
                            lcCls, "formatDateOnline", String.class, long.class, boolean[].class);
                    if (userCls != null) {
                        formatUserStatus4Method = findUniqueStaticMethod(
                                lcCls, "formatUserStatus", String.class,
                                int.class, userCls, boolean[].class, boolean[].class);
                        formatUserStatus3Method = findUniqueStaticMethod(
                                lcCls, "formatUserStatus", String.class,
                                int.class, userCls, boolean[].class);
                        formatUserStatus2Method = findUniqueStaticMethod(
                                lcCls, "formatUserStatus", String.class,
                                int.class, userCls);
                    }
                }
            } catch (Throwable ignored) {
            }
            statusFormattersResolved = true;
        }
    }

    private static Method findUniqueStaticMethod(
            Class<?> cls, String preferredName, Class<?> retType, Class<?>... paramTypes) {
        Method direct = ReflectHelper.findMethodExactIfExists(cls, preferredName, (Object[]) paramTypes);
        if (direct != null && Modifier.isStatic(direct.getModifiers()) && direct.getReturnType() == retType) {
            direct.setAccessible(true);
            return direct;
        }
        Method match = null;
        int count = 0;
        for (Method m : cls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != retType) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length != paramTypes.length) continue;
            boolean ok = true;
            for (int i = 0; i < pts.length; i++) {
                if (pts[i] != paramTypes[i]) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                match = m;
                count++;
            }
        }
        if (count == 1 && match != null) {
            match.setAccessible(true);
            return match;
        }
        return null;
    }

    /**
     * Formats a unix-seconds {@code was_online} timestamp into Telegram's localized
     * {@code "last seen ..."} string using {@code LocaleController.formatDateOnline(long, boolean[])}.
     */
    public static String formatDateOnline(long unixSeconds) {
        if (unixSeconds <= 0L) return null;
        ensureStatusFormatters();
        Method m = formatDateOnlineMethod;
        if (m == null) return null;
        try {
            Object res = m.invoke(null, unixSeconds, new boolean[1]);
            return res instanceof String ? (String) res : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Formats a {@code TLRPC$User}'s status into Telegram's localized status label.
     * When {@code isOnlineOut} is provided (length >= 1), it receives Telegram's online flag.
     */
    public static String formatUserStatus(int currentAccount, Object tlUser, boolean[] isOnlineOut) {
        if (tlUser == null) return null;
        ensureStatusFormatters();
        boolean[] onlineFlag = (isOnlineOut != null && isOnlineOut.length > 0) ? isOnlineOut : new boolean[1];
        try {
            if (formatUserStatus4Method != null) {
                Object res = formatUserStatus4Method.invoke(null, currentAccount, tlUser, onlineFlag, null);
                return res instanceof String ? (String) res : null;
            }
            if (formatUserStatus3Method != null) {
                Object res = formatUserStatus3Method.invoke(null, currentAccount, tlUser, onlineFlag);
                return res instanceof String ? (String) res : null;
            }
            if (formatUserStatus2Method != null) {
                Object res = formatUserStatus2Method.invoke(null, currentAccount, tlUser);
                return res instanceof String ? (String) res : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

}
