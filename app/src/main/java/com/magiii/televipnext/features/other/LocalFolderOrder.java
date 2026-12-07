package com.magiii.televipnext.features.other;

import android.content.Context;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/**
 * Allows reordering any chat folder before "All" (setting a custom default folder)
 * and preserves only the local position of "All" across app restarts so other folders
 * continue syncing normally with Telegram's servers and other devices.
 */
public final class LocalFolderOrder {

    private static final String PREF_KEY_PREFIX = "LocalAllChatsIndex_";

    private static final Map<Object, Boolean> ACTIVE_FILTERS_SETUP =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Boolean> ACTIVE_TAB_BAR_EDITING =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static volatile boolean loaded = false;

    private LocalFolderOrder() {}

    public static boolean isEnabled() {
        return ConfigManager.customDefaultFolder != null
                && ConfigManager.customDefaultFolder.isEnable();
    }

    public static boolean isFolderReorderContextActive() {
        return !ACTIVE_FILTERS_SETUP.isEmpty() || !ACTIVE_TAB_BAR_EDITING.isEmpty();
    }

    public static void init() {
        TelePremium.ensureUserConfigHookInstalled();
        if (loaded) return;
        loaded = true;
        try {
            hookFiltersSetupLifecycle();
            hookFilterTabsEditing();
            hookSendRequestInternal();
        } catch (Throwable t) {
            loaded = false;
            Logger.e(t);
        }
    }

    private static void hookFiltersSetupLifecycle() {
        Class<?> filtersSetupCls = ClassLoad.getClass(
                ClassNames.FILTERS_SETUP_ACTIVITY, Utils.classLoader, false);
        if (filtersSetupCls == null) return;

        Method createView = findMethodWithFallback(
                filtersSetupCls, Obfuscate.getMethodName("BaseFragment", "createView"), "createView", Context.class);
        if (createView != null) {
            HMethod.hookMethod(createView, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (param.thisObject != null) {
                        ACTIVE_FILTERS_SETUP.put(param.thisObject, Boolean.TRUE);
                    }
                }
            });
        }

        Method onResume = findMethodWithFallback(
                filtersSetupCls, Obfuscate.getMethodName("BaseFragment", "onResume"), "onResume");
        if (onResume != null) {
            HMethod.hookMethod(onResume, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (param.thisObject != null) {
                        ACTIVE_FILTERS_SETUP.put(param.thisObject, Boolean.TRUE);
                    }
                }
            });
        }

        Method onDestroy = ReflectHelper.findMethodExactIfExists(filtersSetupCls, "onFragmentDestroy");
        if (onDestroy != null) {
            HMethod.hookMethod(onDestroy, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    ACTIVE_FILTERS_SETUP.remove(param.thisObject);
                }
            });
        }

        Class<?> baseFragCls = ClassLoad.getClass(
                ClassNames.BASE_FRAGMENT, Utils.classLoader, false);
        Method onPause = baseFragCls != null
                ? ReflectHelper.findMethodExactIfExists(baseFragCls, "onPause")
                : null;
        if (onPause != null) {
            HMethod.hookMethod(onPause, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (filtersSetupCls.isInstance(param.thisObject)) {
                        ACTIVE_FILTERS_SETUP.remove(param.thisObject);
                    }
                }
            });
        }
    }

    private static void hookFilterTabsEditing() {
        Class<?> filterTabsCls = ClassLoad.getClass(
                ClassNames.FILTER_TABS_VIEW, Utils.classLoader, false);
        if (filterTabsCls == null) return;

        Method setIsEditing = ReflectHelper.findMethodExactIfExists(filterTabsCls, "setIsEditing", boolean.class);
        if (setIsEditing == null) return;

        HMethod.hookMethod(setIsEditing, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.thisObject == null || param.args == null || param.args.length == 0) return;
                if (Boolean.TRUE.equals(param.args[0])) {
                    ACTIVE_TAB_BAR_EDITING.put(param.thisObject, Boolean.TRUE);
                } else {
                    ACTIVE_TAB_BAR_EDITING.remove(param.thisObject);
                }
            }
        });
    }

    private static void hookSendRequestInternal() {
        Class<?> cmClass = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
        if (cmClass == null) return;

        Class<?> tlObjCls = ClassLoad.getClass(ClassNames.TL_OBJECT, Utils.classLoader, false);
        Class<?> reqDelCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
        Class<?> reqDelTsCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE_TIMESTAMP, Utils.classLoader, false);
        Class<?> quickAckCls = ClassLoad.getClass(ClassNames.QUICK_ACK_DELEGATE, Utils.classLoader, false);
        Class<?> writeSockCls = ClassLoad.getClass(ClassNames.WRITE_TO_SOCKET_DELEGATE, Utils.classLoader, false);
        if (tlObjCls == null || reqDelCls == null) return;

        String methodName = Obfuscate.getMethodName("ConnectionsManager", "sendRequestInternal");
        Object[] paramsAndHook = ArgsResolver.merge(
                "sendRequestInternal",
                new Class[]{tlObjCls, reqDelCls, reqDelTsCls, quickAckCls, writeSockCls,
                        int.class, int.class, int.class, boolean.class, int.class},
                new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        handleOutgoingRequest(param);
                    }
                });
        if (paramsAndHook == null) return;

        HMethod.hookMethod(cmClass, methodName, paramsAndHook);
    }

    private static void handleOutgoingRequest(BaseMethodHook.MethodHookParam param) {
        try {
            if (!isEnabled() || param.args == null || param.args.length == 0) return;
            Object req = param.args[0];
            if (req == null) return;

            Class<?> updateOrderCls = ClassLoad.getClass(
                    ClassNames.TL_MESSAGES_UPDATE_DIALOG_FILTERS_ORDER, Utils.classLoader, false);
            if (updateOrderCls != null && updateOrderCls.isInstance(req)) {
                recordUpdatedOrder(param.thisObject, req);
                return;
            }

            Class<?> getFiltersCls = ClassLoad.getClass(
                    ClassNames.TL_MESSAGES_GET_DIALOG_FILTERS, Utils.classLoader, false);
            if (getFiltersCls != null && getFiltersCls.isInstance(req) && param.args.length > 1) {
                Object origDelegate = param.args[1];
                int account = getAccountIndex(param.thisObject);
                if (origDelegate != null && loadAllChatsIndex(account) > 0 && !isRealServerPremium(account)) {
                    Object wrapped = wrapDialogFiltersDelegate(origDelegate, account);
                    if (wrapped != null) {
                        param.args[1] = wrapped;
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    @SuppressWarnings("unchecked")
    private static void recordUpdatedOrder(Object connectionsManager, Object req) {
        Object orderObj = ReflectHelper.getObjectField(req, "order");
        if (!(orderObj instanceof List<?>)) return;

        int idx = findAllChatsIndex((List<?>) orderObj);
        if (idx < 0) return;

        int account = getAccountIndex(connectionsManager);
        saveAllChatsIndex(account, idx);

        // Put "All" (0) back at index 0 in the outgoing RPC for non-Premium accounts so
        // Telegram's server still accepts and syncs the relative order of all other folders.
        if (idx > 0 && !isRealServerPremium(account)) {
            normalizeOutgoingOrderForServer((List<Integer>) orderObj);
        }
    }

    private static boolean isRealServerPremium(int account) {
        try {
            TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
            Object rawUser = user != null ? user.getUser() : null;
            if (rawUser != null && ReflectHelper.findFieldIfExists(rawUser.getClass(), "premium") != null) {
                return ReflectHelper.getBooleanField(rawUser, "premium");
            }
        } catch (Throwable ignored) {}
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Object wrapDialogFiltersDelegate(Object origDelegate, int account) {
        Class<?> delegateIface = ClassLoad.getClass(
                ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
        if (delegateIface == null || !delegateIface.isInterface() || !delegateIface.isInstance(origDelegate)) {
            return null;
        }
        Class<?> dialogFiltersRespCls = ClassLoad.getClass(
                ClassNames.TL_MESSAGES_DIALOG_FILTERS, Utils.classLoader, false);
        if (dialogFiltersRespCls == null) return null;

        String runMethodName = Obfuscate.getMethodName("RequestDelegate", "run");
        return Proxy.newProxyInstance(
                delegateIface.getClassLoader(),
                new Class<?>[]{delegateIface},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return method.invoke(origDelegate, args);
                    }
                    if (args != null && args.length == 2
                            && (runMethodName == null || runMethodName.equals(method.getName()))) {
                        Object response = args[0];
                        int savedIndex = loadAllChatsIndex(account);
                        if (response != null && isEnabled() && savedIndex > 0
                                && !isRealServerPremium(account)
                                && dialogFiltersRespCls.isInstance(response)) {
                            Object filtersObj = ReflectHelper.getObjectField(response, "filters");
                            if (filtersObj instanceof List<?>) {
                                applyAllChatsIndex(
                                        (List<Object>) filtersObj,
                                        savedIndex,
                                        LocalFolderOrder::isDefaultFilter);
                            }
                        }
                    }
                    return method.invoke(origDelegate, args);
                });
    }

    private static boolean isDefaultFilter(Object filter) {
        if (filter == null) return false;
        Class<?> defaultFilterCls = ClassLoad.getClass(
                ClassNames.TL_DIALOG_FILTER_DEFAULT, Utils.classLoader, false);
        return defaultFilterCls != null && defaultFilterCls.isInstance(filter);
    }

    private static int getAccountIndex(Object connectionsManager) {
        if (connectionsManager == null) return 0;
        try {
            return ReflectHelper.getIntField(connectionsManager, "currentAccount");
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Method findMethodWithFallback(
            Class<?> cls, String mappedName, String fallbackName, Class<?>... paramTypes) {
        Method m = mappedName != null
                ? ReflectHelper.findMethodExactIfExists(cls, mappedName, (Object[]) paramTypes)
                : null;
        if (m == null && !fallbackName.equals(mappedName)) {
            m = ReflectHelper.findMethodExactIfExists(cls, fallbackName, (Object[]) paramTypes);
        }
        return m;
    }

    public static int getLocalAllChatsIndex(int account) {
        return loadAllChatsIndex(account);
    }

    public static void setLocalAllChatsIndex(int account, int index) {
        saveAllChatsIndex(account, index);
    }

    private static void saveAllChatsIndex(int account, int index) {
        if (!ConfigPreferences.isInitialized()) return;
        ConfigPreferences.putInt(PREF_KEY_PREFIX + account, Math.max(0, index));
    }

    private static int loadAllChatsIndex(int account) {
        if (!ConfigPreferences.isInitialized()) return 0;
        return Math.max(0, ConfigPreferences.getInt(PREF_KEY_PREFIX + account));
    }

    static int findAllChatsIndex(List<?> order) {
        if (order == null || order.isEmpty()) return -1;
        for (int i = 0; i < order.size(); i++) {
            Object item = order.get(i);
            if (item instanceof Integer && ((Integer) item) == 0) {
                return i;
            }
        }
        return -1;
    }

    static boolean normalizeOutgoingOrderForServer(List<Integer> order) {
        if (order == null || order.size() < 2) return false;
        int idx = order.indexOf(0);
        if (idx <= 0) return false;
        order.add(0, order.remove(idx));
        return true;
    }

    static <T> boolean applyAllChatsIndex(
            List<T> filters, int allChatsIndex, Predicate<T> isDefault) {
        if (filters == null || filters.size() < 2 || allChatsIndex <= 0 || isDefault == null) {
            return false;
        }
        int curIdx = -1;
        for (int i = 0; i < filters.size(); i++) {
            T item = filters.get(i);
            if (item != null && isDefault.test(item)) {
                curIdx = i;
                break;
            }
        }
        if (curIdx < 0) return false;

        int targetIdx = Math.min(allChatsIndex, filters.size() - 1);
        if (curIdx == targetIdx) return false;

        filters.add(targetIdx, filters.remove(curIdx));
        return true;
    }
}
