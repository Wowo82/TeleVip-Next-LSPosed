package com.magiii.televipnext;

import static com.magiii.televipnext.obfuscate.ArgsResolver.resolverRegistry;

import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.AndroidUtilities;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.DiagnosticLogBuffer;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ObfuscationManager;
import com.magiii.televipnext.settings.SettingsManager;
import com.magiii.televipnext.settings.controller.SettingsController;

public class TeleVip {
    
    public static void startHook() {
        long t0 = System.currentTimeMillis();
        DiagnosticLogBuffer.installCrashHandler();

        int failed = 0;
        if (!runSafe("ObfuscationManager.initRuntimeResolver", ObfuscationManager::initRuntimeResolver)) failed++;
        if (!runSafe("ResolverRegistry.loadParameter", () -> resolverRegistry.loadParameter())) failed++;
        if (!runSafe("Translator.init", Translator::init)) failed++;
        if (!runSafe("AndroidUtilities.init", AndroidUtilities::init)) failed++;

        SettingsController settingsController = new SettingsController();

        if (!runSafe("ConfigManager.loadAndRead", ConfigManager::loadAndRead)) failed++;
        if (!runSafe("SettingsManager.init", () -> SettingsManager.init(settingsController))) failed++;

        long elapsedMs = Math.max(0L, System.currentTimeMillis() - t0);
        DiagnosticLogBuffer.recordBreadcrumbDefault(
                "Startup",
                "Completed in " + elapsedMs + "ms (" + (6 - failed) + "/6 steps OK)");
    }

    private static boolean runSafe(String name, Runnable task) {
        try {
            task.run();
            return true;
        } catch (Throwable e) {
            DiagnosticLogBuffer.recordBreadcrumbDefault("StartupFail", name + " -> " + e.getClass().getSimpleName());
            Logger.w("TeleVip startup step failed: " + name);
            Logger.e(e);
            return false;
        }
    }

}
