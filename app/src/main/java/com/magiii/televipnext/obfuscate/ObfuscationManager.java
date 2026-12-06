package com.magiii.televipnext.obfuscate;

import android.content.Context;

import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.obfuscate.auto.AutoMappingResolver;
import com.magiii.televipnext.obfuscate.struct.ClientObfuscationData;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

public class ObfuscationManager {

    private static volatile ClientObfuscationData currentClientData;
    private static volatile boolean attemptedLoad = false;

    public static void initRuntimeResolver() {
        initRuntimeResolver(null);
    }

    public static void initRuntimeResolver(Context appContext) {
        if (currentClientData != null) return;
        synchronized (ObfuscationManager.class) {
            if (currentClientData != null) return;
            attemptedLoad = false;
        }
        resolveCurrent(appContext);
    }

    public static ClientObfuscationData current() {
        return resolveCurrent(null);
    }

    private static ClientObfuscationData resolveCurrent(Context appContext) {
        if (currentClientData != null) return currentClientData;
        if (attemptedLoad) return null;

        synchronized (ObfuscationManager.class) {
            if (currentClientData != null) return currentClientData;
            if (attemptedLoad) return null;

            Context ctx = Utils.getCurrentActivity();
            if (ctx == null) {
                ctx = appContext;
            }
            // Defer runtime auto-resolution until a Context (Application or LaunchActivity) is available
            if (ctx == null || Utils.sourceDir == null) {
                return null;
            }

            attemptedLoad = true;
            // Scan DEX if the client is fully or partially obfuscated
            if (needsAutoMapping(Utils.classLoader)) {
                currentClientData = AutoMappingResolver.resolveOrLoadCache(
                        ctx,
                        Utils.sourceDir,
                        Utils.classLoader
                );
            }
            return currentClientData;
        }
    }

    private static boolean needsAutoMapping(ClassLoader cl) {
        if (ReflectHelper.findClassIfExists(ClassNames.MESSAGES_CONTROLLER, cl) == null) return true;
        if (ReflectHelper.findClassIfExists(ClassNames.CHAT_ACTIVITY, cl) == null) return true;
        if (ReflectHelper.findClassIfExists(ClassNames.CHAT_MESSAGE_CELL, cl) == null) return true;
        if (ReflectHelper.findClassIfExists(ClassNames.LONG_SPARES_ARRAY, cl) == null) return true;
        boolean hasFactory = ReflectHelper.findClassIfExists("org.telegram.ui.SettingsActivity$SettingCell$Factory", cl) != null;
        boolean hasDrawer = ReflectHelper.findClassIfExists(ClassNames.DRAWER_LAYOUT_ADAPTER, cl) != null;
        if (!hasFactory && !hasDrawer) return true;
        boolean hasSettings = ReflectHelper.findClassIfExists("org.telegram.ui.SettingsActivity", cl) != null;
        return hasSettings && !hasFactory;
    }

}