package com.magiii.televipnext.features.other;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.media.EnableSavingStories;
import com.magiii.televipnext.features.ui.EnableNewsFeed;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

public class TelePremium {

    private static volatile boolean userConfigHookInstalled = false;
    private static volatile boolean forkPremiumHookInstalled = false;

    public static void ensureUserConfigHookInstalled() {
        if (userConfigHookInstalled) return;
        try {
            Class<?> userConfigCls = ClassLoad.getClass(ClassNames.USER_CONFIG);
            if (userConfigCls == null) return;

            String isPremMethod = Obfuscate.getMethodName("UserConfig", "isPremium");
            if (ReflectHelper.findMethodExactIfExists(userConfigCls, isPremMethod) == null) return;

            userConfigHookInstalled = true;
            HMethod.hookMethod(userConfigCls, isPremMethod, new BaseMethodHook() {
                @Override
                public void beforeMethod(MethodHookParam param) {
                    if ((isLocalPremiumEnabled() && !EnableNewsFeed.isInNewsFeedCheck())
                            || (LocalFolderOrder.isEnabled() && LocalFolderOrder.isFolderReorderContextActive())
                            || EnableSavingStories.isStorySaveMenuContextActive()) {
                        param.setResult(true);
                    }
                }
            });
        } catch (Throwable t) {
            userConfigHookInstalled = false;
            Logger.e(t);
        }
    }

    private static boolean isLocalPremiumEnabled() {
        return ConfigManager.localPremiumStatus != null
                && ConfigManager.localPremiumStatus.isEnable();
    }

    public static void init() {
        ensureUserConfigHookInstalled();
        if (forkPremiumHookInstalled) return;
        try {
            if (ClientManager.is(ClientManager.Client.iMe) || ClientManager.is(ClientManager.Client.iMeWeb)) {
                Class<?> forkPremiumPrefCls = ReflectHelper.findClassIfExists(
                        "com.iMe.storage.data.locale.prefs.impl.ForkPremiumPreference", Utils.classLoader);
                if (forkPremiumPrefCls != null
                        && ReflectHelper.findMethodExactIfExists(forkPremiumPrefCls, "isPremium") != null) {
                    forkPremiumHookInstalled = true;
                    HMethod.hookMethod(forkPremiumPrefCls, "isPremium", new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            if (isLocalPremiumEnabled()) {
                                param.setResult(true);
                            }
                        }
                    });
                }
            }
        } catch (Throwable t) {
            forkPremiumHookInstalled = false;
            Logger.e(t);
        }
    }

}
