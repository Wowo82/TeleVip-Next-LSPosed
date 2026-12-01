package com.magiii.televipnext.Class;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import com.magiii.televipnext.xposed.ReflectHelper;

public class ClassLoad {

    private static final Map<ClassLoader, Map<String, Class<?>>> cache =
            Collections.synchronizedMap(new WeakHashMap<>());

    public static Class<?> getClass(String name) {
        return getClass(name, Utils.classLoader, true);
    }

    public static Class<?> getClass(String name, ClassLoader classLoader) {
        return getClass(name, classLoader, true);
    }

    public static Class<?> getClass(String name, ClassLoader classLoader, boolean log) {
        if (name == null) return null;
        String resolved = Obfuscate.getClassName(name);
        if (resolved == null) return null;

        Map<String, Class<?>> loaderCache = cache.get(classLoader);
        if (loaderCache == null) {
            synchronized (cache) {
                loaderCache = cache.get(classLoader);
                if (loaderCache == null) {
                    loaderCache = new ConcurrentHashMap<>();
                    cache.put(classLoader, loaderCache);
                }
            }
        }

        if (loaderCache.containsKey(resolved)) {
            return loaderCache.get(resolved);
        }

        try {
            Class<?> cls = ReflectHelper.findClassIfExists(
                    resolved,
                    classLoader
            );

            if (cls != null) {
                loaderCache.put(resolved, cls);
            } else {
                if (log) {
                    if ((ClientManager.is(ClientManager.Client.Nagram) || ClientManager.is(ClientManager.Client.Momogram) || ClientManager.is(ClientManager.Client.Nekogram)) && name.equals(ClassNames.DRAWABLE))
                        return null;

                    if (name.equals(resolved)) {
                        Logger.w("Not found " + name + " " + Utils.issue);
                    } else {
                        Logger.w("Not found " + name + ", " + resolved + " " + Utils.issue);
                    }
                }
            }

            return cls;

        } catch (Throwable e) {
            Logger.e(e);
            return null;
        }
    }

    public static boolean isTlInstance(Object obj, String className, String rawSubstring) {
        if (obj == null) return false;
        Class<?> cls = obj.getClass();
        Class<?> mapped = getClass(className, Utils.classLoader, false);
        if (mapped != null && cls.equals(mapped)) {
            String disc = Obfuscate.getTlDiscriminator(className);
            if (disc == null) {
                return true;
            }
            return matchesTlDiscriminator(obj, cls, disc);
        }
        return !ClientManager.isTgnetObfuscated() && rawSubstring != null && cls.getName().contains(rawSubstring);
    }

    private static final class TlDiscriminator {
        final String fieldName;
        final int value;

        TlDiscriminator(String fieldName, int value) {
            this.fieldName = fieldName;
            this.value = value;
        }
    }

    private static TlDiscriminator parseTlDiscriminator(String disc) {
        if (disc == null) return null;
        int colon = disc.indexOf(':');
        if (colon <= 0 || colon >= disc.length() - 1) return null;
        try {
            return new TlDiscriminator(disc.substring(0, colon), Integer.parseInt(disc.substring(colon + 1)));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static boolean matchesTlDiscriminator(Object obj, Class<?> cls, String disc) {
        if (obj == null || cls == null) return false;
        TlDiscriminator parsed = parseTlDiscriminator(disc);
        if (parsed == null) return false;
        Field f = ReflectHelper.findFieldIfExists(cls, parsed.fieldName);
        if (f == null) return false;
        try {
            Object val = f.get(obj);
            return val instanceof Number && ((Number) val).intValue() == parsed.value;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Object newTlInstance(String className) {
        Class<?> cls = getClass(className);
        if (cls == null) return null;
        return instantiateTlClass(cls, Obfuscate.getTlDiscriminator(className));
    }

    public static Object instantiateTlClass(Class<?> cls, String disc) {
        if (cls == null) return null;
        if (disc == null) {
            return ReflectHelper.newInstance(cls);
        }
        TlDiscriminator parsed = parseTlDiscriminator(disc);
        if (parsed == null) return null;

        Object inst = tryConstructWithArg(cls, byte.class, (byte) parsed.value);
        if (inst != null && matchesTlDiscriminator(inst, cls, disc)) return inst;
        inst = tryConstructWithArg(cls, int.class, parsed.value);
        if (inst != null && matchesTlDiscriminator(inst, cls, disc)) return inst;

        try {
            inst = ReflectHelper.newInstance(cls);
            Field f = ReflectHelper.findFieldIfExists(cls, parsed.fieldName);
            if (inst != null && f != null) {
                if (f.getType() == byte.class) {
                    f.setByte(inst, (byte) parsed.value);
                    return inst;
                } else if (f.getType() == int.class) {
                    f.setInt(inst, parsed.value);
                    return inst;
                }
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
        return null;
    }

    private static Object tryConstructWithArg(Class<?> cls, Class<?> paramType, Object arg) {
        try {
            Constructor<?> c = cls.getDeclaredConstructor(paramType);
            c.setAccessible(true);
            return c.newInstance(arg);
        } catch (Throwable ignored) {
            return null;
        }
    }

}
