package com.magiii.televipnext.features.other;

import android.app.Activity;
import android.content.Context;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;
import com.magiii.televipnext.xposed.XposedCompat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Suppresses Telegram's built-in client update checks, prompts, and downloads across
 * standard/web builds ({@code LaunchActivity}, {@code SharedConfig}), Beta builds
 * ({@code BetaUpdater}), and ExteraGram's {@code UpdaterUtils}.
 */
public class HideUpdateApp {

    public static volatile boolean isEnable = false;

    private static final BaseMethodHook SUPPRESS_HOOK = new BaseMethodHook() {
        @Override
        protected void beforeMethod(MethodHookParam param) {
            if (isHideUpdateEnabled()) {
                param.setResult(null);
            }
        }
    };

    public static void init() {
        try {
            if (isHideUpdateEnabled()) {
                clearCachedUpdates();
            }
            if (isEnable) return;
            isEnable = true;

            hookLaunchActivity();
            hookBetaUpdater();
            hookSharedConfig();
            hookExteraUpdater();
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isHideUpdateEnabled() {
        return ConfigManager.hideUpdateApp != null && ConfigManager.hideUpdateApp.isEnable();
    }

    private static void clearCachedUpdates() {
        Context ctx = ApplicationLoaderHook.getApplicationContext();
        if (ctx != null) {
            ctx.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE).edit()
                    .remove("appUpdate")
                    .remove("appUpdateCheckTime")
                    .remove("appUpdateBuild")
                    .apply();

            ctx.getSharedPreferences("beta", Activity.MODE_PRIVATE).edit()
                    .remove("version")
                    .remove("versionCode")
                    .remove("changelog")
                    .remove("path")
                    .remove("lastCheck")
                    .apply();
        }

        Class<?> sharedConfigCls = ClassLoad.getClass(ClassNames.SHARED_CONFIG);
        if (sharedConfigCls != null) {
            String pendingField = Obfuscate.getFieldName("SharedConfig", "pendingAppUpdate");
            Field f = ReflectHelper.findFieldIfExists(sharedConfigCls, pendingField);
            if (f != null) {
                try {
                    f.set(null, null);
                } catch (Throwable ignored) {
                }
            }
        }

        Class<?> betaCls = ClassLoad.getClass(ClassNames.BETA_UPDATER, Utils.classLoader, false);
        if (betaCls != null) {
            String instField = Obfuscate.getFieldName("BetaUpdater", "instance");
            if (ReflectHelper.findFieldIfExists(betaCls, instField) != null) {
                Object inst = ReflectHelper.getStaticObjectField(betaCls, instField);
                clearBetaVersionCode(betaCls, inst);
            }
        }
    }

    private static void clearBetaVersionCode(Class<?> betaCls, Object instance) {
        if (betaCls == null || instance == null) return;
        String verCodeField = Obfuscate.getFieldName("BetaUpdater", "versionCode");
        if (ReflectHelper.findFieldIfExists(betaCls, verCodeField) != null) {
            ReflectHelper.setIntField(instance, verCodeField, 0);
        }
    }

    private static void hookLaunchActivity() {
        Class<?> launchCls = ClassLoad.getClass(ClassNames.LAUNCH_ACTIVITY);
        if (launchCls == null) return;

        Method checkMethod = findCheckAppUpdateMethod(
                launchCls, Obfuscate.getMethodName("LaunchActivity", "checkAppUpdate"));
        if (checkMethod != null) {
            HMethod.hookMethod(checkMethod, SUPPRESS_HOOK);
        }

        Class<?> tlAppUpdateCls = ClassLoad.getClass(ClassNames.TL_HELP_APP_UPDATE, Utils.classLoader, false);
        if (tlAppUpdateCls != null) {
            String showName = Obfuscate.getMethodName("LaunchActivity", "showUpdateActivity");
            Method showMethod = null;
            for (String name : new String[]{showName, "showUpdateActivity"}) {
                if (name == null || name.isEmpty()) continue;
                showMethod = ReflectHelper.findMethodInHierarchy(
                        launchCls, name, int.class, tlAppUpdateCls, boolean.class);
                if (showMethod != null) break;
            }
            if (showMethod != null) {
                HMethod.hookMethod(showMethod, SUPPRESS_HOOK);
            }
        }
    }

    private static void hookBetaUpdater() {
        Class<?> betaCls = ClassLoad.getClass(ClassNames.BETA_UPDATER, Utils.classLoader, false);
        if (betaCls == null) return;

        Method checkMethod = findBetaCheckForUpdateMethod(
                betaCls, Obfuscate.getMethodName("BetaUpdater", "checkForUpdate"));
        if (checkMethod != null) {
            HMethod.hookMethod(checkMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!isHideUpdateEnabled()) return;
                    clearBetaVersionCode(betaCls, param.thisObject);
                    if (param.args != null) {
                        for (Object arg : param.args) {
                            if (arg instanceof Runnable) {
                                ((Runnable) arg).run();
                            }
                        }
                    }
                    param.setResult(null);
                }
            });
        }

        Method downloadMethod = findBetaDownloadUpdateMethod(
                betaCls, Obfuscate.getMethodName("BetaUpdater", "downloadUpdate"));
        if (downloadMethod != null) {
            HMethod.hookMethod(downloadMethod, SUPPRESS_HOOK);
        }
    }

    private static void hookSharedConfig() {
        Class<?> sharedConfigClass = ClassLoad.getClass(ClassNames.SHARED_CONFIG);
        if (sharedConfigClass == null) return;

        BaseMethodHook hideUpdateHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (isHideUpdateEnabled()) {
                    boolean isVoid = param.method instanceof Method
                            && ((Method) param.method).getReturnType() == void.class;
                    param.setResult(isVoid ? null : false);
                }
            }
        };

        Class<?> tlAppUpdateClass = ClassLoad.getClass(ClassNames.TL_HELP_APP_UPDATE, Utils.classLoader, false);
        if (tlAppUpdateClass != null) {
            String setNewVer = Obfuscate.getMethodName("SharedConfig", "setNewAppVersionAvailable");
            Class<?>[] setParams = ArgsResolver.resolveObject(
                    "setNewAppVersionAvailable", new Class[]{tlAppUpdateClass});
            if (setParams != null && setParams.length > 0 && setParams[0] != null
                    && ReflectHelper.findMethodExactIfExists(sharedConfigClass, setNewVer, (Object[]) setParams) != null) {
                HMethod.hookMethod(sharedConfigClass, setNewVer,
                        ArgsResolver.merge("setNewAppVersionAvailable", new Class[]{tlAppUpdateClass}, hideUpdateHook));
            } else {
                Method m = findVoidOrBoolUpdateSetter(sharedConfigClass, setNewVer, tlAppUpdateClass);
                if (m != null) {
                    HMethod.hookMethod(m, hideUpdateHook);
                }
            }
        }

        String isAvail = Obfuscate.getMethodName("SharedConfig", "isAppUpdateAvailable");
        if (ReflectHelper.findMethodExactIfExists(sharedConfigClass, isAvail) != null) {
            HMethod.hookMethod(sharedConfigClass, isAvail, hideUpdateHook);
        }
    }

    private static void hookExteraUpdater() {
        Class<?> exteraUpdater = ReflectHelper.findClassIfExists(
                "com.exteragram.messenger.updater.UpdaterUtils", Utils.classLoader);
        if (exteraUpdater != null) {
            XposedCompat.hookAllMethods(exteraUpdater, "getAppUpdate", SUPPRESS_HOOK);
        }
    }

    private static Method findVoidOrBoolUpdateSetter(Class<?> cls, String mappedName, Class<?> tlAppUpdateCls) {
        for (String name : new String[]{mappedName, "setNewAppVersionAvailable"}) {
            if (name == null || name.isEmpty()) continue;
            Method m = ReflectHelper.findMethodInHierarchy(cls, name, tlAppUpdateCls);
            if (m != null) return m;
            m = ReflectHelper.findMethodInHierarchy(cls, name, tlAppUpdateCls, boolean.class);
            if (m != null) return m;
        }
        return null;
    }

    static Method findCheckAppUpdateMethod(Class<?> launchCls, String mappedName) {
        if (launchCls == null) return null;
        for (String name : new String[]{mappedName, "checkAppUpdate"}) {
            if (name == null || name.isEmpty()) continue;
            Method oneArg = ReflectHelper.findMethodInHierarchy(launchCls, name, boolean.class);
            if (oneArg != null && oneArg.getReturnType() == void.class) {
                return oneArg;
            }
            for (Class<?> c = launchCls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (!m.getName().equals(name) || m.getReturnType() != void.class) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length == 2 && pt[0] == boolean.class && !pt[1].isPrimitive()) {
                        m.setAccessible(true);
                        return m;
                    }
                }
            }
        }
        return null;
    }

    static Method findBetaCheckForUpdateMethod(Class<?> betaCls, String mappedName) {
        if (betaCls == null) return null;
        for (String name : new String[]{mappedName, "checkForUpdate"}) {
            if (name == null || name.isEmpty()) continue;
            Method m = ReflectHelper.findMethodInHierarchy(betaCls, name, Runnable.class, boolean.class);
            if (m != null) return m;
            m = ReflectHelper.findMethodInHierarchy(betaCls, name, boolean.class, Runnable.class);
            if (m != null) return m;
        }
        return null;
    }

    static Method findBetaDownloadUpdateMethod(Class<?> betaCls, String mappedName) {
        if (betaCls == null) return null;
        for (String name : new String[]{mappedName, "downloadUpdate"}) {
            if (name == null || name.isEmpty()) continue;
            Method m = ReflectHelper.findMethodInHierarchy(betaCls, name, boolean.class);
            if (m != null) return m;
            m = ReflectHelper.findMethodInHierarchy(betaCls, name);
            if (m != null) return m;
        }
        return null;
    }
}
