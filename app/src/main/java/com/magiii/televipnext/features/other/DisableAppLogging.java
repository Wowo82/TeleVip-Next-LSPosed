package com.magiii.televipnext.features.other;

import android.content.Context;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.ApplicationLoaderHook;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.obfuscate.ObfuscationManager;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Suppresses Telegram client debug, network, and MTProto file logging at the source
 * ({@code systemConfig.logsEnabled}, {@code BuildVars.LOGS_ENABLED}, {@code FileLog},
 * and {@code ConnectionsManager.native_init}).
 */
public class DisableAppLogging {

    private static final String TELEVIP_PREFS = "TeleVip";
    private static final String SYSTEM_CONFIG_PREFS = "systemConfig";
    private static final String SYSTEM_LOGS_KEY = "logsEnabled";

    private static volatile boolean earlyInitDone = false;
    private static volatile boolean fileLogHooksInstalled = false;
    private static volatile boolean nativeInitHooksInstalled = false;
    private static volatile Context cachedAppContext = null;

    public static void initEarly(Context appContext) {
        if (appContext != null) {
            cachedAppContext = appContext;
        }
        if (earlyInitDone) return;
        earlyInitDone = true;
        try {
            if (!isDisableLoggingEnabled(appContext)) {
                return;
            }
            ObfuscationManager.initRuntimeResolver(appContext);
            installAndApply(appContext, false, true);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    public static void init() {
        try {
            Context ctx = ApplicationLoaderHook.getApplicationContext();
            if (!isDisableLoggingEnabled(ctx)) {
                return;
            }
            installAndApply(ctx, true, false);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void installAndApply(
            Context appContext, boolean applyLoadedClassesNow, boolean fromEarlyInit) {
        clearSystemConfigPref(appContext);
        if (applyLoadedClassesNow || ApplicationLoaderHook.getApplicationContext() != null) {
            applyBuildVarsDisabled();
            closeActiveFileLogWriters();
        }

        if (!fileLogHooksInstalled) {
            fileLogHooksInstalled = true;
            try {
                hookFileLog();
            } catch (Throwable t) {
                fileLogHooksInstalled = false;
                Logger.e(t);
            }
        }

        // Only hook JNI ConnectionsManager.native_init during early startup (before ConnectionsManager
        // initializes). Avoids hooking static native methods live mid-session on toggle (restartRequired=true).
        if (shouldHookNativeInit(fromEarlyInit) && !nativeInitHooksInstalled) {
            nativeInitHooksInstalled = true;
            try {
                hookConnectionsManagerNativeInit();
            } catch (Throwable t) {
                nativeInitHooksInstalled = false;
                Logger.e(t);
            }
        }
    }

    static boolean shouldHookNativeInit(boolean fromEarlyInit) {
        return fromEarlyInit;
    }

    private static Context resolveContext(Context appContext) {
        if (appContext != null) return appContext;
        if (cachedAppContext != null) return cachedAppContext;
        return ApplicationLoaderHook.getApplicationContext();
    }

    private static boolean isDisableLoggingEnabled(Context appContext) {
        if (ConfigManager.disableAppLogging != null) {
            return ConfigManager.disableAppLogging.isEnable();
        }
        Context ctx = resolveContext(appContext);
        if (ctx != null) {
            return ctx.getSharedPreferences(TELEVIP_PREFS, Context.MODE_PRIVATE)
                    .getBoolean(Keys.DisableAppLogging, false);
        }
        return false;
    }

    private static void clearSystemConfigPref(Context appContext) {
        Context ctx = resolveContext(appContext);
        if (ctx != null) {
            ctx.getSharedPreferences(SYSTEM_CONFIG_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(SYSTEM_LOGS_KEY, false)
                    .apply();
        }
    }

    private static void applyBuildVarsDisabled() {
        Class<?> buildVarsCls = ClassLoad.getClass(
                Obfuscate.getClassName(ClassNames.BUILD_VARS), Utils.classLoader, false);
        if (buildVarsCls == null) return;
        String logsFieldName = Obfuscate.getFieldName("BuildVars", "LOGS_ENABLED");
        Field f = ReflectHelper.findFieldIfExists(buildVarsCls, logsFieldName);
        if (f != null && f.getType() == boolean.class) {
            try {
                f.setAccessible(true);
                f.setBoolean(null, false);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void closeActiveFileLogWriters() {
        Class<?> fileLogCls = ClassLoad.getClass(
                Obfuscate.getClassName(ClassNames.FILE_LOG), Utils.classLoader, false);
        if (fileLogCls == null) return;

        String instFieldName = Obfuscate.getFieldName("FileLog", "Instance");
        Field instField = ReflectHelper.findFieldIfExists(fileLogCls, instFieldName);
        if (instField == null) return;

        Object instance = null;
        try {
            instField.setAccessible(true);
            instance = instField.get(null);
        } catch (Throwable ignored) {
        }
        if (instance == null) return;
        // Serialize writer teardown on FileLog's own DispatchQueue to avoid racing with background writes.
        dispatchCloseWritersOnInstance(instance);
    }

    static boolean dispatchCloseWritersOnInstance(Object instance) {
        if (instance == null) return false;
        String postName = resolvePostRunnableName();
        for (Field f : instance.getClass().getDeclaredFields()) {
            Class<?> ft = f.getType();
            if (ft.isPrimitive() || ft == String.class || Writer.class.isAssignableFrom(ft)) continue;
            try {
                f.setAccessible(true);
                Object candidate = f.get(instance);
                if (candidate == null) continue;
                Method postM = ReflectHelper.findMethodExactIfExists(candidate.getClass(), postName, Runnable.class);
                if (postM == null && !"postRunnable".equals(postName)) {
                    postM = ReflectHelper.findMethodExactIfExists(candidate.getClass(), "postRunnable", Runnable.class);
                }
                if (postM != null) {
                    postM.setAccessible(true);
                    postM.invoke(candidate, (Runnable) () -> closeWritersOnInstance(instance));
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static String resolvePostRunnableName() {
        try {
            String mapped = Obfuscate.getMethodName("DispatchQueue", "postRunnable");
            return (mapped != null && !mapped.isEmpty()) ? mapped : "postRunnable";
        } catch (Throwable ignored) {
            return "postRunnable";
        }
    }

    static void closeWritersOnInstance(Object instance) {
        if (instance == null) return;
        for (Field f : instance.getClass().getDeclaredFields()) {
            if (!Writer.class.isAssignableFrom(f.getType())) continue;
            try {
                f.setAccessible(true);
                Object writerObj = f.get(instance);
                if (writerObj instanceof Writer) {
                    try {
                        ((Writer) writerObj).flush();
                    } catch (Throwable ignored) {
                    }
                    try {
                        ((Writer) writerObj).close();
                    } catch (Throwable ignored) {
                    }
                    f.set(instance, null);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void hookFileLog() {
        Class<?> fileLogCls = ClassLoad.getClass(
                Obfuscate.getClassName(ClassNames.FILE_LOG), Utils.classLoader, false);
        if (fileLogCls == null) return;

        String getInstanceName = Obfuscate.getMethodName("FileLog", "getInstance");
        Method getInstanceMethod = ReflectHelper.findMethodExactIfExists(fileLogCls, getInstanceName);
        if (getInstanceMethod != null) {
            HMethod.hookMethod(getInstanceMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (isDisableLoggingEnabled(null)) {
                        applyBuildVarsDisabled();
                    }
                }
            });
        }

        String initName = Obfuscate.getMethodName("FileLog", "init");
        Method initMethod = ReflectHelper.findMethodExactIfExists(fileLogCls, initName);
        if (initMethod != null) {
            HMethod.hookMethod(initMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (isDisableLoggingEnabled(null)) {
                        applyBuildVarsDisabled();
                        param.setResult(null);
                    }
                }
            });
        }

        BaseMethodHook emptyPathHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (isDisableLoggingEnabled(null)) {
                    param.setResult("");
                }
            }
        };
        Method netPathMethod = ReflectHelper.findMethodExactIfExists(fileLogCls, "getNetworkLogPath");
        if (netPathMethod != null) {
            HMethod.hookMethod(netPathMethod, emptyPathHook);
        }
        Method tonPathMethod = ReflectHelper.findMethodExactIfExists(fileLogCls, "getTonlibLogPath");
        if (tonPathMethod != null) {
            HMethod.hookMethod(tonPathMethod, emptyPathHook);
        }
    }

    private static void hookConnectionsManagerNativeInit() {
        Class<?> cmCls = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
        if (cmCls == null) return;

        BaseMethodHook nativeInitHook = new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (isDisableLoggingEnabled(null)) {
                    applyBuildVarsDisabled();
                    sanitizeNativeInitArgs(param.args);
                }
            }
        };
        for (Method m : cmCls.getDeclaredMethods()) {
            if ("native_init".equals(m.getName())) {
                HMethod.hookMethod(m, nativeInitHook);
            }
        }
    }

    public static boolean isLogPathArg(String arg) {
        if (arg == null || arg.isEmpty()) return false;
        return arg.endsWith("_net.txt") || (arg.contains("/logs/") && arg.endsWith(".txt"));
    }

    public static void sanitizeNativeInitArgs(Object[] args) {
        if (args == null) return;
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof String && isLogPathArg((String) args[i])) {
                args[i] = "";
            }
        }
    }
}
