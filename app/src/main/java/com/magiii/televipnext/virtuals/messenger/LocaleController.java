package com.magiii.televipnext.virtuals.messenger;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;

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
