package com.magiii.televipnext.updater;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.magiii.televipnext.Clients.ClientManager;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Receives Android's {@link Intent#ACTION_MY_PACKAGE_REPLACED} immediately whenever
 * {@code com.magiii.televipnext} is updated (in-app installer or {@code adb install -r})
 * and notifies running host Telegram clients with the new APK path and build identity.
 */
public class ModuleReplacedReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;

        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageInfo(context.getPackageName(), 0);
            if (info == null) return;

            String sourceDir = info.applicationInfo != null ? info.applicationInfo.sourceDir : null;
            if (!ModuleSnapshot.isDataAppApkPath(sourceDir)) return;

            Intent base = new Intent(UpdateManager.ACTION_MODULE_UPDATED);
            base.putExtra(UpdateManager.EXTRA_MODULE_SOURCE_DIR, sourceDir);
            base.putExtra(UpdateManager.EXTRA_MODULE_LAST_UPDATE_TIME, info.lastUpdateTime);
            base.putExtra(UpdateManager.EXTRA_MODULE_DISPLAY_TAG, BuildIdentity.getDisplayVersionTag());

            Set<String> targetPackages = new LinkedHashSet<>();
            for (ClientManager.Client c : ClientManager.Client.values()) {
                String pkg = c.getPackageName();
                if (pkg != null && !pkg.isEmpty()) {
                    targetPackages.add(pkg);
                }
            }

            for (String pkg : targetPackages) {
                try {
                    if (pm.getLaunchIntentForPackage(pkg) == null) continue;
                    Intent targeted = new Intent(base);
                    targeted.setPackage(pkg);
                    context.sendBroadcast(targeted);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }
}
