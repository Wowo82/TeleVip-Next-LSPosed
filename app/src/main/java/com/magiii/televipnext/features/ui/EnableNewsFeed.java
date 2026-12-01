package com.magiii.televipnext.features.ui;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;

/**
 * Forces Telegram's client-side {@code news_feed} gates to return {@code true} so the hidden
 * News Feed bottom tab in Telegram 13.4+ can be tested on-device.
 */
public class EnableNewsFeed {

    private static final String[] GATE_METHOD_KEYS = {"isNewsFeedAvailable", "isNewsFeedEnabled"};

    public static boolean isEnable = false;

    public static boolean isSupported() {
        Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
        if (mcCls == null) return false;
        for (String key : GATE_METHOD_KEYS) {
            if (findGateMethod(mcCls, key) != null) {
                return true;
            }
        }
        return false;
    }

    public static void init() {
        try {
            if (isEnable) return;
            isEnable = true;

            Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
            if (mcCls == null) return;

            for (String key : GATE_METHOD_KEYS) {
                Method m = findGateMethod(mcCls, key);
                if (m == null) continue;
                HMethod.hookMethod(m, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (ConfigManager.enableNewsFeed != null && ConfigManager.enableNewsFeed.isEnable()) {
                            param.setResult(true);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static Method findGateMethod(Class<?> mcCls, String methodKey) {
        String mapped = Obfuscate.getMethodName("MessagesController", methodKey);
        if (mapped == null || mapped.isEmpty()) return null;
        Method m = ReflectHelper.findMethodExactIfExists(mcCls, mapped);
        return (m != null && m.getReturnType() == boolean.class) ? m : null;
    }
}
