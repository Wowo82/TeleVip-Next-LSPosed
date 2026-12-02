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
 * Controls Telegram 13.4+ optional bottom-bar tab gates ({@code newsFeedAllowed} and
 * {@code callsTabShown}) and isolates {@code newsFeedAllowed} from {@code LocalPremiumStatus}
 * when Slot 2 is set to Auto.
 */
public class EnableNewsFeed {

    private static final String KEY_NEWS_FEED_AVAILABLE = "isNewsFeedAvailable";
    private static final String KEY_CALLS_TAB_SHOWN = "callsTabShown";

    private static final ThreadLocal<Boolean> IN_NEWS_FEED_CHECK = new ThreadLocal<>();

    private static volatile boolean loaded = false;

    public static boolean isInNewsFeedCheck() {
        return Boolean.TRUE.equals(IN_NEWS_FEED_CHECK.get());
    }

    public static boolean isSupported() {
        Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
        return mcCls != null && findGateMethod(mcCls, KEY_NEWS_FEED_AVAILABLE) != null;
    }

    public static boolean isCallsTabSupported() {
        Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
        return mcCls != null && findGateMethod(mcCls, KEY_CALLS_TAB_SHOWN) != null;
    }

    private static boolean isNativeLocked() {
        return ConfigManager.hideBottomBarTabs != null && ConfigManager.hideBottomBarTabs.isNativeBuiltIn();
    }

    public static void init() {
        try {
            if (loaded) return;
            loaded = true;

            Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
            if (mcCls == null) {
                loaded = false;
                return;
            }

            Method newsAvailMethod = findGateMethod(mcCls, KEY_NEWS_FEED_AVAILABLE);
            if (newsAvailMethod != null) {
                HMethod.hookMethod(newsAvailMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (!isNativeLocked()) {
                            int mode = BottomBarTabsConfig.getSlot2Mode();
                            if (mode == BottomBarTabsConfig.SLOT2_NEWS) {
                                param.setResult(true);
                                return;
                            }
                            if (mode == BottomBarTabsConfig.SLOT2_CONTACTS
                                    || mode == BottomBarTabsConfig.SLOT2_HIDE) {
                                param.setResult(false);
                                return;
                            }
                        }
                        IN_NEWS_FEED_CHECK.set(Boolean.TRUE);
                    }

                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        IN_NEWS_FEED_CHECK.remove();
                    }
                });
            }

            Method callsShownMethod = findGateMethod(mcCls, KEY_CALLS_TAB_SHOWN);
            if (callsShownMethod != null) {
                HMethod.hookMethod(callsShownMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (isNativeLocked()) return;
                        int mode = BottomBarTabsConfig.getSlot3Mode();
                        if (mode == BottomBarTabsConfig.SLOT3_CALLS) {
                            param.setResult(true);
                        } else if (mode == BottomBarTabsConfig.SLOT3_SETTINGS
                                || mode == BottomBarTabsConfig.SLOT3_HIDE) {
                            param.setResult(false);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            loaded = false;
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
