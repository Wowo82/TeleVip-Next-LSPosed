package com.magiii.televipnext.features.otherFeatures;

import android.text.TextUtils;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.virtuals.ActionBar.SimpleTextView;
import com.magiii.televipnext.virtuals.messenger.LocaleController;
import com.magiii.televipnext.virtuals.messenger.MessagesController;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.virtuals.ui.ProfileActivity;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

public class EditOnlineTextView {
    public static boolean isEnable = false;

    static final int STATUS_USE_DATE_ONLINE = 1;
    static final int STATUS_USE_FORMAT_USER_STATUS = 2;
    static final int STATUS_USE_OFFLINE_FALLBACK = 3;

    private static final ThreadLocal<Boolean> IN_APPLY = new ThreadLocal<>();

    private static volatile boolean mcMethodSearched;
    private static Method cachedGetMessagesControllerMethod;
    private static Field cachedUserStatusField;
    private static Field cachedStatusExpiresField;

    public static void init() {
        try {
            if (!isEnable) {
                isEnable = true;
                Class<?> profileClass = ClassLoad.getClass(ClassNames.PROFILE_ACTIVITY);
                if (profileClass == null) return;

                HMethod.hookMethod(profileClass,
                        Obfuscate.getMethodName("ProfileActivity", "updateProfileData"),
                        ArgsResolver.merge("updateProfileData", new Class[]{boolean.class},
                                new BaseMethodHook() {
                                    @Override
                                    protected void afterMethod(MethodHookParam param) {
                                        applyToProfile(param.thisObject);
                                    }
                                })
                );

                String updateOnline = Obfuscate.getMethodName("ProfileActivity", "updateOnlineTextView");
                if (ReflectHelper.findMethodExactIfExists(profileClass, updateOnline) != null) {
                    HMethod.hookMethod(profileClass, updateOnline, new BaseMethodHook() {
                        @Override
                        protected void afterMethod(MethodHookParam param) {
                            applyToProfile(param.thisObject);
                        }
                    });
                } else if (ReflectHelper.findMethodExactIfExists(profileClass, updateOnline, boolean.class) != null) {
                    HMethod.hookMethod(profileClass, updateOnline, boolean.class, new BaseMethodHook() {
                        @Override
                        protected void afterMethod(MethodHookParam param) {
                            applyToProfile(param.thisObject);
                        }
                    });
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void applyToProfile(Object profileObj) {
        if (profileObj == null || Boolean.TRUE.equals(IN_APPLY.get())) return;
        IN_APPLY.set(Boolean.TRUE);
        try {
            if (ConfigManager.hideOnline == null || !ConfigManager.hideOnline.isEnable()) {
                return;
            }
            final ProfileActivity profileActivity = new ProfileActivity(profileObj);
            Object[] onlineTextViewArray = profileActivity.getOnlineTextView();
            if (onlineTextViewArray == null || onlineTextViewArray.length == 0) return;

            boolean legacyArray = onlineTextViewArray.length > 2;
            Object hideTarget = legacyArray ? onlineTextViewArray[1]
                    : (onlineTextViewArray.length > 1 ? onlineTextViewArray[1] : onlineTextViewArray[0]);
            if (hideTarget == null) return;

            SimpleTextView primaryStv = new SimpleTextView(hideTarget);
            View primaryView = primaryStv.getSimpleTextView();
            if (primaryView == null) return;

            long uid = profileActivity.getUserId();
            UserConfig userConfig = profileActivity.getBaseFragment().getUserConfig();
            if (uid == 0 || uid != userConfig.getClientUserId()) {
                return;
            }

            CharSequence originalText = safeGetText(primaryStv);
            String targetText = resolveOwnOfflineStatusText(profileObj, userConfig, uid);
            if (targetText == null || targetText.isEmpty()) {
                return;
            }

            boolean changed = applyTextToView(primaryStv, primaryView, targetText);
            if (onlineTextViewArray.length > 1 && onlineTextViewArray[0] != null && onlineTextViewArray[0] != hideTarget) {
                SimpleTextView collapsedStv = new SimpleTextView(onlineTextViewArray[0]);
                View collapsedView = collapsedStv.getSimpleTextView();
                if (collapsedView != null) {
                    CharSequence collapsedCur = safeGetText(collapsedStv);
                    if (originalText != null && TextUtils.equals(collapsedCur, originalText)) {
                        if (applyTextToView(collapsedStv, collapsedView, targetText)) {
                            changed = true;
                        }
                    }
                }
            }

            if (changed) {
                profileActivity.needLayout(false);
            }
        } finally {
            IN_APPLY.remove();
        }
    }

    private static boolean applyTextToView(SimpleTextView stv, View view, String targetText) {
        CharSequence current = safeGetText(stv);
        if (TextUtils.equals(current, targetText)) {
            return false;
        }
        stv.setText(targetText);
        view.requestLayout();
        view.invalidate();
        return true;
    }

    private static CharSequence safeGetText(SimpleTextView stv) {
        try {
            return stv.getText();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String resolveOwnOfflineStatusText(Object profileObj, UserConfig userConfig, long uid) {
        long nowSec = System.currentTimeMillis() / 1000L;
        int currentAccount = UserConfig.getSelectedAccount();

        Object mcUser = null;
        MessagesController mc = resolveMessagesController(profileObj);
        if (mc != null) {
            try {
                mcUser = mc.getUser(uid);
            } catch (Throwable ignored) {
            }
        }
        Object ucUser = null;
        try {
            TLRPC.User cur = userConfig.getCurrentUser();
            if (cur != null) ucUser = cur.getUser();
        } catch (Throwable ignored) {
        }

        String formatted = tryFormatLastSeenForUser(currentAccount, mcUser, nowSec);
        if (formatted != null) return formatted;

        if (ucUser != null && ucUser != mcUser) {
            formatted = tryFormatLastSeenForUser(currentAccount, ucUser, nowSec);
            if (formatted != null) return formatted;
        }

        return Translator.get(Keys.UserOffline);
    }

    private static String tryFormatLastSeenForUser(int currentAccount, Object tlUser, long nowSec) {
        if (tlUser == null) return null;
        Object status = readUserStatus(tlUser);
        if (status == null) return null;

        String simpleName = status.getClass().getSimpleName();
        int expires = readStatusExpires(status);
        int action = decideStatusResolution(simpleName, expires, nowSec);

        if (action == STATUS_USE_DATE_ONLINE) {
            String formatted = LocaleController.formatDateOnline(expires);
            if (formatted != null && !formatted.isEmpty()) {
                return formatted;
            }
        } else if (action == STATUS_USE_FORMAT_USER_STATUS) {
            boolean[] isOnline = new boolean[1];
            String formatted = LocaleController.formatUserStatus(currentAccount, tlUser, isOnline);
            if (!isOnline[0] && formatted != null && !formatted.isEmpty()) {
                return formatted;
            }
        }
        return null;
    }

    static int decideStatusResolution(String statusSimpleName, int expiresSec, long nowSec) {
        if (statusSimpleName == null || statusSimpleName.isEmpty()) {
            return STATUS_USE_OFFLINE_FALLBACK;
        }
        if (statusSimpleName.contains("Offline")) {
            return expiresSec > 0 ? STATUS_USE_DATE_ONLINE : STATUS_USE_OFFLINE_FALLBACK;
        }
        if (statusSimpleName.contains("Online")) {
            return (expiresSec > 0 && expiresSec <= nowSec)
                    ? STATUS_USE_DATE_ONLINE
                    : STATUS_USE_OFFLINE_FALLBACK;
        }
        if (statusSimpleName.contains("Recently")
                || statusSimpleName.contains("LastWeek")
                || statusSimpleName.contains("LastMonth")
                || statusSimpleName.contains("Empty")) {
            return STATUS_USE_FORMAT_USER_STATUS;
        }
        return STATUS_USE_OFFLINE_FALLBACK;
    }

    private static Object readUserStatus(Object tlUser) {
        try {
            Field f = cachedUserStatusField;
            if (f == null) {
                f = ReflectHelper.findFieldIfExists(tlUser.getClass(), "status");
                if (f != null) {
                    f.setAccessible(true);
                    cachedUserStatusField = f;
                }
            }
            return f != null ? f.get(tlUser) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readStatusExpires(Object status) {
        try {
            Field f = cachedStatusExpiresField;
            if (f == null) {
                f = ReflectHelper.findFieldIfExists(status.getClass(), "expires");
                if (f != null) {
                    f.setAccessible(true);
                    cachedStatusExpiresField = f;
                }
            }
            return f != null ? f.getInt(status) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static MessagesController resolveMessagesController(Object profileObj) {
        try {
            Method m = cachedGetMessagesControllerMethod;
            if (m == null && !mcMethodSearched && profileObj != null) {
                mcMethodSearched = true;
                Class<?> mcClass = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER);
                if (mcClass != null) {
                    m = findZeroArgMethodReturning(profileObj.getClass(), mcClass);
                    if (m != null) {
                        cachedGetMessagesControllerMethod = m;
                    }
                }
            }
            if (m != null && profileObj != null) {
                Object mcObj = m.invoke(profileObj);
                if (mcObj != null) {
                    return new MessagesController(mcObj);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Method findZeroArgMethodReturning(Class<?> startCls, Class<?> retType) {
        for (Class<?> cur = startCls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getParameterTypes().length == 0
                        && retType.isAssignableFrom(m.getReturnType())) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }
}
