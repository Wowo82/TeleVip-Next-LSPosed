package com.magiii.televipnext.features.messages;

import android.content.Context;
import android.text.format.DateFormat;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.calendar.CalendarDate;
import com.magiii.televipnext.calendar.ConverterCalendar;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.LocaleController;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Displays the original send date and time in Telegram's "Forwarded from" message header,
 * inspired by Telegram X's forward timestamp.
 */
public class ForwardedMessageDate {

    public static volatile boolean loaded;

    private static volatile boolean reflectionInitialized;
    private static Field hasPsaHintField;
    private static Field cachedFwdFromField;
    private static Field cachedFwdDateField;

    public static boolean isEnabled() {
        return ConfigManager.showForwardedDate != null
                && ConfigManager.showForwardedDate.isEnable();
    }

    public static void init() {
        if (loaded) return;
        try {
            Class<?> cellCls = ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL);
            Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
            if (cellCls == null || msgObjCls == null) return;

            Method target = findGetForwardedMessageTextMethod(cellCls, msgObjCls);
            if (target == null) return;

            loaded = true;
            HMethod.hookMethod(target, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    try {
                        applyForwardedDate(param);
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void applyForwardedDate(BaseMethodHook.MethodHookParam param) {
        Object resObj = param.getResult();
        if (!(resObj instanceof String)) return;
        String baseTitle = (String) resObj;
        if (baseTitle.trim().isEmpty()) return;

        if (param.args == null || param.args.length == 0 || param.args[0] == null) return;
        Object cell = param.thisObject;
        if (cell == null) return;

        ensureCellReflection(cell.getClass());
        if (hasPsaHintField != null) {
            try {
                if (hasPsaHintField.getBoolean(cell)) {
                    return;
                }
            } catch (Throwable ignored) {}
        }

        MessageObject msgObj = new MessageObject(param.args[0]);
        TLRPC.Message owner = msgObj.getMessageOwner();
        if (owner == null || owner.get_Message() == null) return;

        long fwdEpochSec = extractForwardDate(owner);
        if (fwdEpochSec <= 0L) return;

        Context ctx = null;
        if (cell instanceof View) {
            ctx = ((View) cell).getContext();
        }
        if (ctx == null) {
            ctx = Utils.getCurrentActivity();
        }
        boolean is24Hour = ctx == null || DateFormat.is24HourFormat(ctx);

        Locale locale = null;
        try {
            locale = new LocaleController().getCurrentLocale();
        } catch (Throwable ignored) {}
        if (locale == null) {
            locale = Locale.getDefault();
        }

        long nowMillis = System.currentTimeMillis();
        String yesterdayPrefix = null;
        try {
            yesterdayPrefix = Translator.getOrDefault(Keys.YesterdayAt, "Yesterday at ");
        } catch (Throwable ignored) {}

        ForwardedMessageDateFormatter.CustomDay customDate = null;
        ForwardedMessageDateFormatter.CustomDay customNow = null;
        try {
            if (ConfigManager.customCalendar != null && ConfigManager.customCalendar.getCustomCalendar() != 0) {
                CalendarDate cd = ConverterCalendar.toCalendar(fwdEpochSec * 1000L);
                CalendarDate cn = ConverterCalendar.toCalendar(nowMillis);
                if (cd != null && cn != null) {
                    customDate = new ForwardedMessageDateFormatter.CustomDay(
                            cd.getYear(), cd.getDay(), cd.getMonthName());
                    customNow = new ForwardedMessageDateFormatter.CustomDay(
                            cn.getYear(), cn.getDay(), cn.getMonthName());
                }
            }
        } catch (Throwable ignored) {}

        String formatted = ForwardedMessageDateFormatter.formatDate(
                fwdEpochSec,
                nowMillis,
                is24Hour,
                locale,
                TimeZone.getDefault(),
                yesterdayPrefix,
                customDate,
                customNow);
        if (formatted == null || formatted.isEmpty()) return;

        param.setResult(ForwardedMessageDateFormatter.formatHeader(baseTitle, formatted));
    }

    private static long extractForwardDate(TLRPC.Message owner) {
        TLRPC.MessageFwdHeader fwdHeader = owner.getFwd_from();
        if (fwdHeader != null) {
            int date = fwdHeader.getDate();
            if (date > 0) return date;
        }

        // Structural reflection fallback if Obfuscate returned an unresolved literal name
        Object rawOwner = owner.get_Message();
        Object rawFwd = resolveRawFwdHeaderFallback(rawOwner);
        if (rawFwd == null) return 0L;

        return resolveRawFwdDateFallback(rawFwd);
    }

    private static Object resolveRawFwdHeaderFallback(Object rawOwner) {
        if (rawOwner == null) return null;
        if (cachedFwdFromField != null) {
            try {
                return cachedFwdFromField.get(rawOwner);
            } catch (Throwable ignored) {}
        }
        try {
            Class<?> fwdCls = ClassLoad.getClass(ClassNames.MESSAGE_FWD_HEADER, Utils.classLoader, false);
            if (fwdCls != null) {
                for (Field f : rawOwner.getClass().getFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && fwdCls.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        cachedFwdFromField = f;
                        return f.get(rawOwner);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static int resolveRawFwdDateFallback(Object rawFwd) {
        if (cachedFwdDateField != null) {
            try {
                return cachedFwdDateField.getInt(rawFwd);
            } catch (Throwable ignored) {}
        }
        String mapped = Obfuscate.getFieldName("TLRPC$MessageFwdHeader", "date");
        Field f = ReflectHelper.findFieldIfExists(rawFwd.getClass(), mapped);
        if (f == null && !"date".equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(rawFwd.getClass(), "date");
        }
        if (f != null && f.getType() == int.class) {
            f.setAccessible(true);
            cachedFwdDateField = f;
            try {
                return f.getInt(rawFwd);
            } catch (Throwable ignored) {}
        }
        return 0;
    }

    private static void ensureCellReflection(Class<?> cellCls) {
        if (reflectionInitialized) return;
        synchronized (ForwardedMessageDate.class) {
            if (reflectionInitialized) return;
            String psaFieldName = Obfuscate.getFieldName("ChatMessageCell", "hasPsaHint");
            Field f = ReflectHelper.findFieldIfExists(cellCls, psaFieldName);
            if (f == null && !"hasPsaHint".equals(psaFieldName)) {
                f = ReflectHelper.findFieldIfExists(cellCls, "hasPsaHint");
            }
            if (f != null && f.getType() == boolean.class) {
                f.setAccessible(true);
                hasPsaHintField = f;
            }
            reflectionInitialized = true;
        }
    }

    private static Method findGetForwardedMessageTextMethod(Class<?> cellCls, Class<?> msgObjCls) {
        String mapped = Obfuscate.getMethodName("ChatMessageCell", "getForwardedMessageText");
        Method direct = findSingleMsgObjStringMethod(cellCls, mapped, msgObjCls);
        if (direct != null) return direct;

        if (!"getForwardedMessageText".equals(mapped)) {
            direct = findSingleMsgObjStringMethod(cellCls, "getForwardedMessageText", msgObjCls);
            if (direct != null) return direct;
        }

        Method uniqueCandidate = null;
        int matches = 0;
        for (Method m : cellCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            if (m.getReturnType() != String.class) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 1 && params[0].equals(msgObjCls)) {
                uniqueCandidate = m;
                matches++;
            }
        }
        if (matches == 1 && uniqueCandidate != null) {
            uniqueCandidate.setAccessible(true);
            return uniqueCandidate;
        }
        return null;
    }

    private static Method findSingleMsgObjStringMethod(Class<?> cellCls, String name, Class<?> msgObjCls) {
        if (name == null || name.isEmpty()) return null;
        Method m = ReflectHelper.findMethodExactIfExists(cellCls, name, msgObjCls);
        if (m != null && !Modifier.isStatic(m.getModifiers()) && m.getReturnType() == String.class) {
            m.setAccessible(true);
            return m;
        }
        return null;
    }
}
