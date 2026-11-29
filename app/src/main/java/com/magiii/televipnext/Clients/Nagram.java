package com.magiii.televipnext.Clients;

import android.content.Context;
import android.content.SharedPreferences;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.logging.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

public class Nagram {

    private static final String PREFS_NA_CONFIG = "nkmrcfg";
    private static final String KEY_SHOW_HIDDEN_FEATURE = "ShowHiddenFeature";
    private static final String CLASS_NA_CONFIG = "xyz.nextalone.nagram.NaConfig";

    public static boolean isHiddenFeatureEnabled(Context context) {
        if (context == null) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NA_CONFIG, Context.MODE_PRIVATE);
            return prefs != null && prefs.getBoolean(KEY_SHOW_HIDDEN_FEATURE, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean enableHiddenFeatures() {
        return enableHiddenFeatureOnConfigClass(ClassLoad.getClass(CLASS_NA_CONFIG));
    }

    static boolean enableHiddenFeatureOnConfigClass(Class<?> naConfigCls) {
        if (naConfigCls == null) return false;
        try {
            Field[] fields = naConfigCls.getDeclaredFields();
            // Pass 1: inspect collection fields (e.g. NaConfig.configs) holding all ConfigItems.
            for (Field f : fields) {
                if (!Modifier.isStatic(f.getModifiers())
                        || !Collection.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                f.setAccessible(true);
                Object val = f.get(null);
                if (!(val instanceof Collection<?>)) continue;
                for (Object item : (Collection<?>) val) {
                    if (item != null && isShowHiddenFeatureConfigItem(item)) {
                        return invokeSetConfigBoolTrue(item);
                    }
                }
            }
            // Pass 2: inspect direct static ConfigItem fields if no collection was found.
            for (Field f : fields) {
                if (!Modifier.isStatic(f.getModifiers())
                        || f.getType().isPrimitive()
                        || Collection.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                f.setAccessible(true);
                Object val = f.get(null);
                if (val != null && isShowHiddenFeatureConfigItem(val)) {
                    return invokeSetConfigBoolTrue(val);
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        return false;
    }

    private static boolean isShowHiddenFeatureConfigItem(Object obj) {
        for (Class<?> cur = obj.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    if (KEY_SHOW_HIDDEN_FEATURE.equals(f.get(obj))) {
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    private static boolean invokeSetConfigBoolTrue(Object configItem) {
        Method unique = null;
        int hits = 0;
        for (Class<?> cur = configItem.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers())) continue;
                if (m.getReturnType() != void.class) continue;
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 1 && params[0] == boolean.class) {
                    unique = m;
                    hits++;
                }
            }
            if (hits > 0) break;
        }
        if (hits != 1 || unique == null) return false;
        try {
            unique.setAccessible(true);
            unique.invoke(configItem, Boolean.TRUE);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    public static class ParameterResolver {
        static Map<String, Class<?>[]> objectList = new HashMap<>();

        public static void register(String name, Class<?>[] classes) {
            objectList.put(name, classes);
        }

        public static Class<?>[] resolve(String name) {
            return objectList.get(name);
        }

        public static boolean has(String name) {
            return objectList.get(name) != null;
        }
    }

    public static void loadParameter() {
        // Nagram v13.1.1+ uses standard Telegram hook signatures; obsolete overrides removed.
    }

}
