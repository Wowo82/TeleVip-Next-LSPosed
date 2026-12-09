package com.magiii.televipnext.features.other;

import android.app.Activity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;

public class RemovesContentSaving {

    static final int FLAG_SECURE_MASK = WindowManager.LayoutParams.FLAG_SECURE;

    public static boolean isEnable = false;

    public static void init() {
        try {
            if (isFeatureEnabled()) {
                clearCurrentActivityFlagSecure();
            }
            if (!isEnable) {
                isEnable = true;

                BaseMethodHook returnFalseWhenEnabled = new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (isFeatureEnabled()) {
                            param.setResult(false);
                        }
                    }
                };

                Class<?> mcCls = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER);
                if (mcCls != null) {
                    String chatNfMethod = Obfuscate.getMethodName("MessagesController", "isChatNoForwards");
                    Class<?> chatCls = ClassLoad.getClass(ClassNames.TLRPC_CHAT);
                    if (chatCls != null && chatNfMethod != null) {
                        HMethod.hookMethod(mcCls, chatNfMethod,
                                ArgsResolver.merge("isChatNoForwards", new Class[]{chatCls}, returnFalseWhenEnabled));
                    }
                    if ("isChatNoForwards".equals(chatNfMethod)) {
                        hookBooleanLongMethod(mcCls, chatNfMethod, returnFalseWhenEnabled);
                    }

                    Class<?> userFullCls = ClassLoad.getClass(ClassNames.TLRPC_USER_FULL, Utils.classLoader, false);
                    String userNfMethod = Obfuscate.getMethodName("MessagesController", "isUserNoForwards");
                    Method userNf = (userFullCls != null && userNfMethod != null)
                            ? ReflectHelper.findMethodExactIfExists(mcCls, userNfMethod, userFullCls)
                            : null;
                    if (userNf != null) {
                        HMethod.hookMethod(userNf, returnFalseWhenEnabled);
                    }
                    if ("isUserNoForwards".equals(userNfMethod)) {
                        hookBooleanLongMethod(mcCls, userNfMethod, returnFalseWhenEnabled);
                    }

                    String peerNfMethod = Obfuscate.getMethodName("MessagesController", "isPeerNoForwards");
                    if (peerNfMethod != null) {
                        hookBooleanLongMethod(mcCls, peerNfMethod, returnFalseWhenEnabled);
                    }
                }

                Class<?> chatActCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY);
                if (chatActCls != null && !ClientManager.is(ClientManager.Client.NagramXF)) {
                    String hasNfMethod = Obfuscate.getMethodName("ChatActivity", "hasSelectedNoforwardsMessage");
                    if (hasNfMethod != null) {
                        HMethod.hookMethod(chatActCls, hasNfMethod, returnFalseWhenEnabled);
                    }
                }

                Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
                if (msgObjCls != null) {
                    String canFwdMethod = Obfuscate.getMethodName("MessageObject", "canForwardMessage");
                    if (canFwdMethod != null) {
                        HMethod.hookMethod(msgObjCls, canFwdMethod, new BaseMethodHook() {
                            @Override
                            protected void beforeMethod(MethodHookParam param) {
                                if (isFeatureEnabled()) {
                                    param.setResult(true);
                                }
                            }
                        });
                    }
                }

                initFlagSecureBypass();
                ForwardAsCopyHelper.init();
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isFeatureEnabled() {
        return ConfigManager.removesContentSaving != null && ConfigManager.removesContentSaving.isEnable();
    }

    private static void hookBooleanLongMethod(Class<?> cls, String methodName, BaseMethodHook hook) {
        Method m = ReflectHelper.findMethodExactIfExists(cls, methodName, long.class);
        if (m != null && m.getReturnType() == boolean.class) {
            HMethod.hookMethod(m, hook);
        }
    }

    private static void initFlagSecureBypass() {
        try {
            Method setFlags = ReflectHelper.findMethodExactIfExists(Window.class, "setFlags", int.class, int.class);
            if (setFlags != null) {
                HMethod.hookMethod(setFlags, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (isFeatureEnabled() && param.args != null && param.args.length >= 1
                                && param.args[0] instanceof Integer) {
                            param.args[0] = stripFlagSecure((Integer) param.args[0]);
                        }
                    }
                });
            }

            Method setAttrs = ReflectHelper.findMethodExactIfExists(
                    Window.class, "setAttributes", WindowManager.LayoutParams.class);
            if (setAttrs != null) {
                HMethod.hookMethod(setAttrs, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (isFeatureEnabled() && param.args != null && param.args.length >= 1
                                && param.args[0] instanceof WindowManager.LayoutParams) {
                            stripFlagSecureFromParams((WindowManager.LayoutParams) param.args[0]);
                        }
                    }
                });
            }

            Class<?> wmImplCls = ReflectHelper.findClassIfExists("android.view.WindowManagerImpl", null);
            if (wmImplCls != null) {
                BaseMethodHook wmHook = new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (isFeatureEnabled() && param.args != null && param.args.length >= 2
                                && param.args[1] instanceof WindowManager.LayoutParams) {
                            stripFlagSecureFromParams((WindowManager.LayoutParams) param.args[1]);
                        }
                    }
                };
                Method addView = ReflectHelper.findMethodExactIfExists(
                        wmImplCls, "addView", View.class, ViewGroup.LayoutParams.class);
                if (addView != null) {
                    HMethod.hookMethod(addView, wmHook);
                }
                Method updateLayout = ReflectHelper.findMethodExactIfExists(
                        wmImplCls, "updateViewLayout", View.class, ViewGroup.LayoutParams.class);
                if (updateLayout != null) {
                    HMethod.hookMethod(updateLayout, wmHook);
                }
            }

            Method setSecure = ReflectHelper.findMethodExactIfExists(SurfaceView.class, "setSecure", boolean.class);
            if (setSecure != null) {
                HMethod.hookMethod(setSecure, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (isFeatureEnabled() && param.args != null && param.args.length >= 1
                                && Boolean.TRUE.equals(param.args[0])) {
                            param.args[0] = Boolean.FALSE;
                        }
                    }
                });
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void clearCurrentActivityFlagSecure() {
        try {
            Activity act = Utils.getCurrentActivity();
            if (act == null) return;
            act.runOnUiThread(() -> {
                try {
                    Window w = act.getWindow();
                    if (w != null) {
                        w.clearFlags(FLAG_SECURE_MASK);
                    }
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    static int stripFlagSecure(int flags) {
        return flags & ~FLAG_SECURE_MASK;
    }

    static boolean stripFlagSecureFromParams(WindowManager.LayoutParams params) {
        if (params == null) return false;
        int stripped = stripFlagSecure(params.flags);
        if (stripped != params.flags) {
            params.flags = stripped;
            return true;
        }
        return false;
    }
}
