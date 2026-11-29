package com.magiii.televipnext.settings.controller;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.settings.ui.GlassDialog;
import com.magiii.televipnext.settings.ui.SettingsActivity;
import com.magiii.televipnext.settings.ui.UpdateBanner;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.ui.RestartTrampolineActivity;
import com.magiii.televipnext.updater.UpdateManager;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.browser.Browser;
import com.magiii.televipnext.virtuals.ui.LaunchActivity;

public class SettingsController {

    public FrameLayout settingsView;

    public SettingsActivity settingsActivity;
    private Object backCallback;
    private java.lang.ref.WeakReference<Activity> backCallbackActivity;
    private Dialog restartPromptDialog;
    private int openGeneration = 0;

    public SettingsController() {}

    public void openView(){
        try {
            Activity act = Utils.getCurrentActivity();
            if (act == null) return;
            if (settingsView != null && settingsView.getContext() != act) {
                if (settingsView.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) settingsView.getParent()).removeView(settingsView);
                }
                settingsView = null;
                SettingsActivity.isSettings = false;
            }
            if (SettingsActivity.isSettings && settingsView != null && settingsView.getParent() != null) {
                return;
            }
            if (settingsView == null) {
                final float density = act.getResources().getDisplayMetrics().density;
                final float edgeSlop = 32 * density;
                final float touchSlop = 12 * density;
                settingsView = new FrameLayout(act) {
                    private float downX, downY;
                    private boolean trackingSwipe;
                    private boolean isDragging;

                    @Override
                    public boolean onInterceptTouchEvent(android.view.MotionEvent ev) {
                        if (!SettingsActivity.isSettings) {
                            trackingSwipe = false;
                            isDragging = false;
                            return false;
                        }
                        int action = ev.getActionMasked();
                        if (action == android.view.MotionEvent.ACTION_DOWN) {
                            downX = ev.getX();
                            downY = ev.getY();
                            trackingSwipe = downX <= edgeSlop;
                            isDragging = false;
                        } else if (action == android.view.MotionEvent.ACTION_MOVE && trackingSwipe) {
                            float dx = ev.getX() - downX;
                            float dy = Math.abs(ev.getY() - downY);
                            if (dx > touchSlop && dx > dy * 1.5f) {
                                isDragging = true;
                                return true;
                            }
                        } else if (action == android.view.MotionEvent.ACTION_CANCEL || action == android.view.MotionEvent.ACTION_UP) {
                            trackingSwipe = false;
                            isDragging = false;
                        }
                        return super.onInterceptTouchEvent(ev);
                    }

                    @Override
                    public boolean onTouchEvent(android.view.MotionEvent ev) {
                        if (!SettingsActivity.isSettings) {
                            trackingSwipe = false;
                            isDragging = false;
                            return super.onTouchEvent(ev);
                        }
                        if (trackingSwipe) {
                            int action = ev.getActionMasked();
                            if (action == android.view.MotionEvent.ACTION_MOVE) {
                                float dx = ev.getX() - downX;
                                float dy = Math.abs(ev.getY() - downY);
                                if (!isDragging && dx > touchSlop && dx > dy * 1.5f) {
                                    isDragging = true;
                                }
                                if (isDragging) {
                                    setTranslationX(Math.max(0f, dx));
                                }
                                return true;
                            } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                                boolean wasDragging = isDragging;
                                trackingSwipe = false;
                                isDragging = false;
                                float dx = ev.getX() - downX;
                                if (wasDragging && dx > getWidth() * 0.25f) {
                                    requestClose();
                                } else if (wasDragging) {
                                    animate().translationX(0f).setDuration(150).start();
                                }
                                return true;
                            }
                        }
                        return super.onTouchEvent(ev);
                    }
                };
                settingsView.setClickable(true);
                settingsView.setFocusable(true);
                settingsView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override
                    public void onViewAttachedToWindow(View v) {}

                    @Override
                    public void onViewDetachedFromWindow(View v) {
                        SettingsActivity.isSettings = false;
                    }
                });
            }

            settingsView.removeAllViews();
            settingsActivity = new SettingsActivity(act);
            showJoinTeleVip();

            settingsView.addView(settingsActivity.createView(this), new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
            ));

            show(settingsView);
            UpdateManager.onTeleVipOpened(act);
            UpdateBanner.bringToFrontIfShown(act);
            Logger.w("SettingsController.openView() displayed TeleVip Settings");
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private void showJoinTeleVip() {
        try {
            if (!ConfigPreferences.getBoolean("JTV")) {
                new GlassDialog.Builder(getContext())
                        .setShowBrandEmblem(true)
                        .setTitle("TeleVip Next")
                        .setMessage(Translator.get(Keys.JoinTeleVip))
                        .setPositiveButton(Translator.get(Keys.Join), () -> {
                            Context ctx = getContext();
                            if (ctx != null) {
                                try {
                                    Browser.openUrl(ctx, "https://t.me/televipnext");
                                } catch (Throwable t) {
                                    Logger.e(t);
                                }
                            }
                            hide();
                        })
                        .setNegativeButton(Translator.get(Keys.Cancel), null)
                        .setNeutralButton(Translator.get(Keys.DontShowAgain), () -> ConfigPreferences.putBoolean("JTV", true))
                        .show();
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    public void show(View target) {
        Activity act = Utils.getCurrentActivity();
        if (act == null) return;
        android.view.ViewGroup root = act.findViewById(android.R.id.content);
        if (root == null) return;

        openGeneration++;
        target.animate().withEndAction(null).cancel();

        if (target.getParent() != null) {
            ((android.view.ViewGroup) target.getParent()).removeView(target);
        }
        root.addView(target, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
        ));
        target.setVisibility(View.VISIBLE);
        target.bringToFront();
        SettingsActivity.isSettings = true;

        int width = root.getWidth();
        if (width <= 0) width = act.getResources().getDisplayMetrics().widthPixels;
        target.setTranslationX(width);
        target.animate()
                .translationX(0f)
                .setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f))
                .start();

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (backCallback != null) {
                    Activity prevAct = backCallbackActivity != null ? backCallbackActivity.get() : null;
                    if (prevAct != null) {
                        prevAct.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                                (OnBackInvokedCallback) backCallback);
                    }
                    backCallback = null;
                }
                OnBackInvokedCallback cb = this::requestClose;
                backCallback = cb;
                backCallbackActivity = new java.lang.ref.WeakReference<>(act);
                act.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
            } catch (Throwable ignored) {}
        }
    }

    public void requestClose() {
        if (!SettingsActivity.isSettings) return;
        if (restartPromptDialog != null && restartPromptDialog.isShowing()) return;
        if (settingsActivity != null && settingsActivity.hasPendingRestartChanges()) {
            if (settingsView != null && settingsView.getTranslationX() != 0f) {
                settingsView.animate().translationX(0f).setDuration(150).start();
            }
            Dialog dlg = new GlassDialog.Builder(getContext())
                    .setTitle(Translator.get(Keys.RestartRequired))
                    .setMessage(Translator.get(Keys.RestartRequiredPromptMessage))
                    .setPositiveButton(Translator.get(Keys.UpdateRestartAction), () -> {
                        restartPromptDialog = null;
                        RestartTrampolineActivity.restartHost(Utils.getCurrentActivity());
                    })
                    .setNegativeButton(Translator.get(Keys.RestartLater), () -> {
                        restartPromptDialog = null;
                        hide();
                    })
                    .show();
            if (dlg != null) {
                restartPromptDialog = dlg;
                dlg.setOnDismissListener(d -> {
                    if (restartPromptDialog == d) {
                        restartPromptDialog = null;
                    }
                });
                return;
            }
        }
        hide();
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

    public void hide() {
        dismissRestartPrompt();
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            try {
                Activity prevAct = backCallbackActivity != null ? backCallbackActivity.get() : Utils.getCurrentActivity();
                if (prevAct != null) {
                    prevAct.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                            (OnBackInvokedCallback) backCallback);
                }
            } catch (Throwable ignored) {}
            backCallback = null;
            backCallbackActivity = null;
        }
        SettingsActivity.isSettings = false;
        final int hideGen = ++openGeneration;
        if (settingsView != null && settingsView.getParent() instanceof android.view.ViewGroup) {
            final View viewToRemove = settingsView;
            final android.view.ViewGroup parent = (android.view.ViewGroup) settingsView.getParent();
            int width = parent.getWidth();
            if (width <= 0) width = viewToRemove.getResources().getDisplayMetrics().widthPixels;
            viewToRemove.animate()
                    .withEndAction(null)
                    .translationX(width)
                    .setDuration(180)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator(1.5f))
                    .withEndAction(() -> {
                        if (openGeneration == hideGen && viewToRemove.getParent() == parent) {
                            parent.removeView(viewToRemove);
                            viewToRemove.setTranslationX(0f);
                        }
                    })
                    .start();
        }
    }

    public Context getContext() {
        return Utils.getCurrentActivity();
    }

}
