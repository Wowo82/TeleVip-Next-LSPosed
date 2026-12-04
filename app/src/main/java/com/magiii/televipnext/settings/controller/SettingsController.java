package com.magiii.televipnext.settings.controller;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;

import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.settings.NativeFeatureNavigator;
import com.magiii.televipnext.settings.host.TeleVipFragmentFactory;
import com.magiii.televipnext.settings.ui.SettingsActivity;
import com.magiii.televipnext.settings.ui.UiDialog;
import com.magiii.televipnext.settings.ui.UpdateBanner;
import com.magiii.televipnext.ui.RestartTrampolineActivity;
import com.magiii.televipnext.updater.UpdateManager;
import com.magiii.televipnext.utils.Utils;

import java.lang.ref.WeakReference;

/**
 * Presents TeleVip Next Settings as a native Telegram {@code BaseFragment}
 * inside {@code ActionBarLayout} using {@link TeleVipFragmentFactory}.
 */
public class SettingsController {

    private WeakReference<SettingsActivity> activeUiRef;
    private Dialog restartPromptDialog;

    public SettingsController() {}

    public void openView() {
        try {
            Activity act = Utils.getCurrentActivity();
            if (act == null) return;

            SettingsActivity current = activeUiRef != null ? activeUiRef.get() : null;
            if (current != null && current.isViewAttached()) {
                return;
            }

            final SettingsActivity ui = new SettingsActivity(act);
            final Object[] fragHolder = new Object[1];
            ui.setOnWelcomeUnlocked(() -> {
                Activity a = Utils.getCurrentActivity();
                if (a != null) {
                    UpdateManager.onTeleVipOpened(a);
                    UpdateBanner.bringToFrontIfShown(a);
                }
            });

            TeleVipFragmentFactory.Callbacks callbacks = new TeleVipFragmentFactory.Callbacks(
                    ctx -> {
                        View v = ui.createView(() -> requestClose(fragHolder[0], ui));
                        TeleVipFragmentFactory.setFragmentView(fragHolder[0], v);
                        activeUiRef = new WeakReference<>(ui);
                        if (!ui.isWelcomeGateActive()) {
                            UpdateManager.onTeleVipOpened(act);
                            UpdateBanner.bringToFrontIfShown(act);
                        }
                        return v;
                    },
                    invokedInt -> handleBackRequest(fragHolder[0], ui, invokedInt != 0),
                    ev -> canSwipeBack(ui, ev, fragHolder[0]),
                    () -> {
                        activeUiRef = new WeakReference<>(ui);
                        ui.onHostResume();
                        if (!ui.isWelcomeGateActive()) {
                            UpdateBanner.bringToFrontIfShown(Utils.getCurrentActivity());
                        }
                    },
                    () -> {
                        dismissRestartPrompt();
                        ui.onHostDestroy();
                        SettingsActivity active = activeUiRef != null ? activeUiRef.get() : null;
                        if (active == ui) {
                            activeUiRef = null;
                        }
                    }
            );

            Object fragment = TeleVipFragmentFactory.createFragment(callbacks);
            if (fragment == null) {
                Logger.w("SettingsController.openView(): TeleVipFragmentFactory returned null");
                return;
            }
            fragHolder[0] = fragment;

            if (!NativeFeatureNavigator.presentFragment(act, fragment, false, false)) {
                Logger.w("SettingsController.openView(): presentFragment returned false");
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private boolean canSwipeBack(SettingsActivity ui, MotionEvent ev, Object fragment) {
        if (ui != null && ui.isWelcomeGateActive()) {
            return true;
        }
        if (restartPromptDialog != null && restartPromptDialog.isShowing()) {
            return false;
        }
        if (!ui.canSwipeBack(ev)) {
            return false;
        }
        if (ui.hasPendingRestartChanges()) {
            handleBackRequest(fragment, ui, true);
            return false;
        }
        return true;
    }

    private boolean handleBackRequest(Object fragment, SettingsActivity ui, boolean invoked) {
        if (ui != null && ui.isWelcomeGateActive()) {
            return true;
        }
        if (ui != null && ui.handleBackPress(invoked)) {
            return false;
        }
        if (restartPromptDialog != null && restartPromptDialog.isShowing()) {
            return false;
        }
        if (ui != null && ui.hasPendingRestartChanges()) {
            if (!invoked) {
                return false;
            }
            Context ctx = getContext();
            if (ctx != null) {
                Dialog dlg = new UiDialog.Builder(ctx)
                        .setTitle(Translator.get(Keys.RestartRequired))
                        .setMessage(Translator.get(Keys.RestartRequiredPromptMessage))
                        .setPositiveButton(Translator.get(Keys.UpdateRestartAction), () -> {
                            restartPromptDialog = null;
                            RestartTrampolineActivity.restartHost(Utils.getCurrentActivity());
                        })
                        .setNegativeButton(Translator.get(Keys.RestartLater), () -> {
                            restartPromptDialog = null;
                            TeleVipFragmentFactory.finishFragment(fragment);
                        })
                        .show();
                if (dlg != null) {
                    restartPromptDialog = dlg;
                    dlg.setOnDismissListener(d -> {
                        if (restartPromptDialog == d) {
                            restartPromptDialog = null;
                        }
                    });
                    return false;
                }
            }
        }
        return true;
    }

    private void requestClose(Object fragment, SettingsActivity ui) {
        if (handleBackRequest(fragment, ui, true)) {
            TeleVipFragmentFactory.finishFragment(fragment);
        }
    }

    private void dismissRestartPrompt() {
        if (restartPromptDialog != null) {
            Dialog d = restartPromptDialog;
            restartPromptDialog = null;
            try {
                if (d.isShowing()) d.dismiss();
            } catch (Throwable ignored) {}
        }
    }

    public Context getContext() {
        return Utils.getCurrentActivity();
    }
}
