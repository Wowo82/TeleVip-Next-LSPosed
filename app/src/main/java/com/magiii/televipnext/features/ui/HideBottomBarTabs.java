package com.magiii.televipnext.features.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.application.AndroidUtilities;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.settings.SettingsManager;
import com.magiii.televipnext.settings.controller.SettingsController;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public class HideBottomBarTabs {

    private static final int TABS_COUNT = 4;
    private static final int POSITION_CHATS = 0;
    private static final int POSITION_CONTACTS = 1;
    private static final int POSITION_CALLS_OR_SETTINGS = 2;
    private static final int POSITION_PROFILE = 3;

    private static final int INDEX_CHATS = 0;
    private static final int INDEX_CONTACTS = 1;
    private static final int INDEX_SETTINGS = 2;
    private static final int INDEX_CALLS = 3;
    private static final int INDEX_PROFILE = 4;
    private static final int INDEX_FEED = 5;

    private static final int PILL_MAX_WIDTH_4_TABS_DP = 344;
    private static final int PILL_MAX_WIDTH_3_TABS_DP = 312;
    private static final int PILL_MAX_WIDTH_2_TABS_DP = 224;

    private static boolean loaded;
    private static volatile boolean hasAppliedHiddenState;

    static final class TabLayout {
        final int idxSettingsSlide;
        final int idxChats;
        final int idxFeed;
        final int idxContacts;
        final int idxSettings;
        final int idxCalls;
        final int idxProfile;
        final int posChats;
        final int posContacts;
        final int posCallsOrSettings;
        final int posProfile;
        final int tabsCount;
        final boolean feedFirstLayout;
        final boolean nagramSettingsSlide;

        TabLayout(
                int idxSettingsSlide,
                int idxChats,
                int idxFeed,
                int idxContacts,
                int idxSettings,
                int idxCalls,
                int idxProfile,
                int posChats,
                int posContacts,
                int posCallsOrSettings,
                int posProfile,
                int tabsCount,
                boolean feedFirstLayout,
                boolean nagramSettingsSlide) {
            this.idxSettingsSlide = idxSettingsSlide;
            this.idxChats = idxChats;
            this.idxFeed = idxFeed;
            this.idxContacts = idxContacts;
            this.idxSettings = idxSettings;
            this.idxCalls = idxCalls;
            this.idxProfile = idxProfile;
            this.posChats = posChats;
            this.posContacts = posContacts;
            this.posCallsOrSettings = posCallsOrSettings;
            this.posProfile = posProfile;
            this.tabsCount = tabsCount;
            this.feedFirstLayout = feedFirstLayout;
            this.nagramSettingsSlide = nagramSettingsSlide;
        }
    }

    private static final Map<Object, Boolean> ACTIVE_MAIN_TABS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Object> VIEWPAGER_TO_MAIN_TABS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final ThreadLocal<Boolean> IN_APPLY = new ThreadLocal<>();
    private static final ThreadLocal<Object> TEMP_SHOW_CALLS_UC = new ThreadLocal<>();
    private static final ThreadLocal<Object> CURRENT_OVERFLOW_DIALOGS = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SETTINGS_ADDED_IN_MENU = new ThreadLocal<>();

    private static String tabsField;
    private static String tabsViewField;
    private static String tabsViewWrapperField;
    private static String fadeViewField;
    private static String mainTabsShowFeedTabField;
    private static String mainTabsShowCallsTabField;
    private static String checkOptionalTabsMethod;
    private static String checkUiCallTabVisibleMethod;
    private static String selectTabMethod;
    private static String indexToPositionMethod;
    private static String checkUiTabsPositionMethod;
    private static String checkUiFadeViewMethod;
    private static String setViewVisibleMethod;

    private static String viewPagerField;
    private static String canScrollBackwardMethod;
    private static String canScrollForwardMethod;
    private static String getCurrentPositionMethod;
    private static String scrollToPositionMethod;

    private static String getUserConfigMethod;
    private static String showCallsTabField;
    private static String showOverflowMenuMethod;

    private static Class<?> itemOptionsCls;
    private static String itemOptionsAddIconMethod;
    private static String itemOptionsAddGapMethod;
    private static String itemOptionsShowMethod;
    private static Method addIconItemMethodObj;

    private static String presentFragmentMethod;
    private static Class<?> settingsActivityCls;

    private static boolean symbolsResolved;

    private static Method setViewVisibleMethodObj;
    private static boolean setViewVisibleChecked;
    private static Method setMaxWidthMethodObj;
    private static boolean setMaxWidthChecked;
    private static Method getCurrentPositionMethodObj;
    private static boolean getCurrentPositionChecked;
    private static Method scrollToPositionMethodObj;
    private static boolean scrollToPositionChecked;
    private static Method setPositionMethodObj;
    private static boolean setPositionChecked;
    private static Method selectTabMethodObj;
    private static boolean selectTabChecked;
    private static Method indexToPositionMethodObj;
    private static boolean indexToPositionChecked;

    private static Set<Integer> settingsIconResIds;
    private static int settingsLabelResId = -1;

    private static boolean isNativeLocked() {
        return ConfigManager.hideBottomBarTabs != null && ConfigManager.hideBottomBarTabs.isNativeBuiltIn();
    }

    public static boolean isHideContacts() {
        return !isNativeLocked() && BottomBarTabsConfig.isSlot2Hidden();
    }

    public static boolean isHideSettingsOrCalls() {
        return !isNativeLocked() && BottomBarTabsConfig.isSlot3Hidden();
    }

    public static boolean isHideProfile() {
        return !isNativeLocked() && BottomBarTabsConfig.isSlot4Hidden();
    }

    public static boolean isAnyTabHidden() {
        return !isNativeLocked() && BottomBarTabsConfig.isAnyTabHidden();
    }

    public static boolean isHideEntireBar() {
        return !isNativeLocked() && BottomBarTabsConfig.isHideEntireBar();
    }

    public static boolean shouldEnsureSettingsInOverflow() {
        return !isNativeLocked() && BottomBarTabsConfig.shouldEnsureSettingsInOverflow();
    }

    static TabLayout resolveTabLayout(
            int tabsLength,
            boolean hasFeedFlagField,
            boolean isNagram,
            int hostTabsCount,
            int hostPosCallsOrSettings,
            int hostPosProfile) {
        if (isNagram && !hasFeedFlagField && tabsLength == 6) {
            return new TabLayout(
                    0, 1, -1, 2, 3, 4, 5,
                    1, 2, 3, 4, 5,
                    false, true);
        }
        if (tabsLength >= 6 && hasFeedFlagField) {
            return new TabLayout(
                    -1, 0, 1, 2, 3, 4, 5,
                    POSITION_CHATS, POSITION_CONTACTS, hostPosCallsOrSettings, hostPosProfile, hostTabsCount,
                    true, false);
        }
        return new TabLayout(
                -1, INDEX_CHATS, INDEX_FEED, INDEX_CONTACTS, INDEX_SETTINGS, INDEX_CALLS, INDEX_PROFILE,
                POSITION_CHATS, POSITION_CONTACTS, hostPosCallsOrSettings, hostPosProfile, hostTabsCount,
                false, false);
    }

    static TabLayout resolveDynamicPositions(
            TabLayout base,
            int posChats,
            int posContacts,
            int posCallsOrSettings,
            int posProfile) {
        if (base == null || base.nagramSettingsSlide) {
            return base;
        }
        if (posChats < 0 || posChats >= base.tabsCount
                || posContacts < 0 || posContacts >= base.tabsCount
                || posChats == posContacts
                || posCallsOrSettings < 0 || posCallsOrSettings >= base.tabsCount
                || posChats == posCallsOrSettings
                || posProfile < 0 || posProfile >= base.tabsCount
                || posChats == posProfile) {
            return base;
        }
        return new TabLayout(
                base.idxSettingsSlide,
                base.idxChats,
                base.idxFeed,
                base.idxContacts,
                base.idxSettings,
                base.idxCalls,
                base.idxProfile,
                posChats,
                posContacts,
                posCallsOrSettings,
                posProfile,
                base.tabsCount,
                base.feedFirstLayout,
                base.nagramSettingsSlide);
    }

    private static TabLayout resolveTabLayout(Object mainTabs) {
        Object tabsArrObj = getFieldSafe(mainTabs, tabsField);
        Object[] tabs = tabsArrObj instanceof Object[] ? (Object[]) tabsArrObj : null;
        return resolveTabLayout(mainTabs, tabs);
    }

    private static TabLayout resolveTabLayout(Object mainTabs, Object[] tabs) {
        int tabsLength = tabs != null ? tabs.length : 0;
        boolean hasFeedFlagField = mainTabsShowFeedTabField != null
                && mainTabs != null
                && ReflectHelper.findFieldIfExists(mainTabs.getClass(), mainTabsShowFeedTabField) != null;
        TabLayout base = resolveTabLayout(
                tabsLength,
                hasFeedFlagField,
                ClientManager.is(ClientManager.Client.Nagram),
                getTabsCount(mainTabs),
                getPositionCallsOrSettings(mainTabs),
                getPositionProfile(mainTabs));
        if (mainTabs == null || base.nagramSettingsSlide) {
            return base;
        }
        int posChats = invokeIndexToPosition(mainTabs, base.idxChats, base.posChats);
        int posContacts = invokeIndexToPosition(mainTabs, base.idxContacts, base.posContacts);
        int posCallsOrSettings = invokeIndexToPosition(mainTabs, base.idxSettings, base.posCallsOrSettings);
        int posProfile = invokeIndexToPosition(mainTabs, base.idxProfile, base.posProfile);
        return resolveDynamicPositions(base, posChats, posContacts, posCallsOrSettings, posProfile);
    }

    private static boolean isPositionHidden(Object mainTabs, int pos) {
        return isPositionHidden(mainTabs, resolveTabLayout(mainTabs), pos);
    }

    private static boolean isPositionHidden(Object mainTabs, TabLayout layout, int pos) {
        if (layout == null) return false;
        if (hasContactsOrFeedTab(mainTabs) && pos == layout.posContacts) {
            return isHideContacts();
        }
        if (pos == layout.posCallsOrSettings) {
            return isHideSettingsOrCalls();
        }
        if (pos == layout.posProfile) {
            return isHideProfile();
        }
        return false;
    }

    public static boolean isSupported() {
        return ClassLoad.getClass(ClassNames.MAIN_TABS_ACTIVITY, Utils.classLoader, false) != null;
    }

    /**
     * Hooks MainTabsActivity, ViewPagerActivityPagerLayout, and DialogsActivity's 3-dot ItemOptions
     * menu to hide selected bottom navigation tabs without locking out Settings or TeleVip Next.
     */
    public static void init() {
        EnableNewsFeed.init();
        if (!loaded) {
            loaded = true;
            installHooks();
        }
        refreshAll();
    }

    public static void refreshAll() {
        resolveSymbols();
        if (checkOptionalTabsMethod == null && !isAnyTabHidden() && !hasAppliedHiddenState) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            List<Object> snapshot;
            synchronized (ACTIVE_MAIN_TABS) {
                snapshot = new ArrayList<>(ACTIVE_MAIN_TABS.keySet());
            }
            for (Object mainTabs : snapshot) {
                if (mainTabs == null) continue;
                try {
                    if (checkOptionalTabsMethod != null) {
                        invokeNoArgIfExists(mainTabs, checkOptionalTabsMethod);
                    }
                    if (isAnyTabHidden() || hasAppliedHiddenState) {
                        applyToInstance(mainTabs, false);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
            hasAppliedHiddenState = isAnyTabHidden();
        });
    }

    private static void installHooks() {
        try {
            Class<?> mainTabsCls = ClassLoad.getClass(ClassNames.MAIN_TABS_ACTIVITY, Utils.classLoader, false);
            if (mainTabsCls == null) return;

            resolveSymbols();

            String mtCreateView = Obfuscate.getMethodName("MainTabsActivity", "createView");
            if (mtCreateView == null || "createView".equals(mtCreateView)) {
                String bfCreate = Obfuscate.getMethodName("BaseFragment", "createView");
                if (bfCreate != null && !"createView".equals(bfCreate)) mtCreateView = bfCreate;
            }
            Method createViewM = ReflectHelper.findMethodInHierarchy(mainTabsCls, mtCreateView, Context.class);
            if (createViewM == null && !"createView".equals(mtCreateView)) {
                createViewM = ReflectHelper.findMethodInHierarchy(mainTabsCls, "createView", Context.class);
            }
            if (createViewM != null) {
                HMethod.hookMethod(createViewM, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        registerInstance(param.thisObject);
                        if (isAnyTabHidden()) applyToInstance(param.thisObject, false);
                    }
                });
            }

            String mtOnResume = Obfuscate.getMethodName("MainTabsActivity", "onResume");
            if (mtOnResume == null || "onResume".equals(mtOnResume)) {
                String bfResume = Obfuscate.getMethodName("BaseFragment", "onResume");
                if (bfResume != null && !"onResume".equals(bfResume)) mtOnResume = bfResume;
            }
            Method onResumeM = ReflectHelper.findMethodInHierarchy(mainTabsCls, mtOnResume);
            if (onResumeM == null && !"onResume".equals(mtOnResume)) {
                onResumeM = ReflectHelper.findMethodInHierarchy(mainTabsCls, "onResume");
            }
            if (onResumeM != null) {
                HMethod.hookMethod(onResumeM, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        registerInstance(param.thisObject);
                        if (isAnyTabHidden() || hasAppliedHiddenState) applyToInstance(param.thisObject, false);
                    }
                });
            }

            if (ReflectHelper.findMethodExactIfExists(mainTabsCls, checkUiCallTabVisibleMethod, boolean.class, boolean.class) != null) {
                HMethod.hookMethod(mainTabsCls, checkUiCallTabVisibleMethod, boolean.class, boolean.class, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (Boolean.TRUE.equals(IN_APPLY.get())) return;
                        registerInstance(param.thisObject);
                        if (!isAnyTabHidden()) return;
                        boolean animated = param.args.length > 1 && Boolean.TRUE.equals(param.args[1]);
                        applyToInstance(param.thisObject, animated);
                    }
                });
            } else if (ReflectHelper.findMethodExactIfExists(mainTabsCls, checkUiCallTabVisibleMethod, boolean.class) != null) {
                HMethod.hookMethod(mainTabsCls, checkUiCallTabVisibleMethod, boolean.class, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (Boolean.TRUE.equals(IN_APPLY.get())) return;
                        registerInstance(param.thisObject);
                        if (!isAnyTabHidden()) return;
                        boolean animated = param.args.length > 0 && Boolean.TRUE.equals(param.args[0]);
                        applyToInstance(param.thisObject, animated);
                    }
                });
            }

            if (ReflectHelper.findMethodExactIfExists(mainTabsCls, "checkUi_contactsOrFeedTabVisible", boolean.class) != null) {
                HMethod.hookMethod(mainTabsCls, "checkUi_contactsOrFeedTabVisible", boolean.class, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (Boolean.TRUE.equals(IN_APPLY.get())) return;
                        registerInstance(param.thisObject);
                        if (!isAnyTabHidden()) return;
                        boolean animated = param.args.length > 0 && Boolean.TRUE.equals(param.args[0]);
                        applyToInstance(param.thisObject, animated);
                    }
                });
            }

            if (hasNoArgMethod(mainTabsCls, checkUiTabsPositionMethod)) {
                HMethod.hookMethod(mainTabsCls, checkUiTabsPositionMethod, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (!isHideEntireBar()) return;
                        setViewGoneIfPresent(getFieldSafe(param.thisObject, tabsViewWrapperField));
                        setViewGoneIfPresent(getFieldSafe(param.thisObject, tabsViewField));
                    }
                });
            }

            if (hasNoArgMethod(mainTabsCls, checkUiFadeViewMethod)) {
                HMethod.hookMethod(mainTabsCls, checkUiFadeViewMethod, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (!isHideEntireBar()) return;
                        setViewGoneIfPresent(getFieldSafe(param.thisObject, fadeViewField));
                    }
                });
            }

            Class<?> vpLayoutCls = ClassLoad.getClass(ClassNames.VIEW_PAGER_ACTIVITY_PAGER_LAYOUT, Utils.classLoader, false);
            if (vpLayoutCls != null) {
                if (ReflectHelper.findMethodExactIfExists(vpLayoutCls, canScrollBackwardMethod, MotionEvent.class) != null) {
                    HMethod.hookMethod(vpLayoutCls, canScrollBackwardMethod, MotionEvent.class, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            Object mainTabs = VIEWPAGER_TO_MAIN_TABS.get(param.thisObject);
                            if (!isAnyTabHidden() || mainTabs == null) return;
                            int cur = getCurrentPosition(param.thisObject);
                            if (cur >= 0 && (cur - 1 < 0 || isPositionHidden(mainTabs, cur - 1))) {
                                param.setResult(false);
                            }
                        }
                    });
                }

                if (ReflectHelper.findMethodExactIfExists(vpLayoutCls, canScrollForwardMethod, MotionEvent.class) != null) {
                    HMethod.hookMethod(vpLayoutCls, canScrollForwardMethod, MotionEvent.class, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            Object mainTabs = VIEWPAGER_TO_MAIN_TABS.get(param.thisObject);
                            if (!isAnyTabHidden() || mainTabs == null) return;
                            int cur = getCurrentPosition(param.thisObject);
                            if (cur >= 0 && (cur + 1 >= resolveTabLayout(mainTabs).tabsCount || isPositionHidden(mainTabs, cur + 1))) {
                                param.setResult(false);
                            }
                        }
                    });
                }
            }

            Class<?> dialogsCls = ClassLoad.getClass(ClassNames.DIALOGS_ACTIVITY, Utils.classLoader, false);
            if (dialogsCls != null) {
                installOverflowSafetyNet(dialogsCls);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void installOverflowSafetyNet(Class<?> dialogsCls) {
        if (showOverflowMenuMethod == null || !hasNoArgMethod(dialogsCls, showOverflowMenuMethod)) {
            return;
        }

        boolean canHookShow = itemOptionsCls != null
                && itemOptionsShowMethod != null
                && !itemOptionsShowMethod.equals(itemOptionsAddGapMethod)
                && hasNoArgMethod(itemOptionsCls, itemOptionsShowMethod);

        addIconItemMethodObj = canHookShow ? findAddIconItemMethod() : null;
        if (addIconItemMethodObj == null && showCallsTabField == null) {
            return;
        }

        HMethod.hookMethod(dialogsCls, showOverflowMenuMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!shouldEnsureSettingsInOverflow()) return;
                CURRENT_OVERFLOW_DIALOGS.set(param.thisObject);
                SETTINGS_ADDED_IN_MENU.set(Boolean.FALSE);
                if (showCallsTabField != null) {
                    Object uc = resolveUserConfig(param.thisObject);
                    if (uc != null) {
                        try {
                            if (!ReflectHelper.getBooleanField(uc, showCallsTabField)) {
                                ReflectHelper.setBooleanField(uc, showCallsTabField, true);
                                TEMP_SHOW_CALLS_UC.set(uc);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                CURRENT_OVERFLOW_DIALOGS.remove();
                SETTINGS_ADDED_IN_MENU.remove();
                Object uc = TEMP_SHOW_CALLS_UC.get();
                if (uc != null) {
                    TEMP_SHOW_CALLS_UC.remove();
                    try {
                        ReflectHelper.setBooleanField(uc, showCallsTabField, false);
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        if (addIconItemMethodObj == null) {
            return;
        }

        BaseMethodHook unconditionalTracker = createSettingsTracker(-1, 0, 1);
        BaseMethodHook r8AddIfTracker = createSettingsTracker(3, 0, 1);
        BaseMethodHook plainAddIfTracker = createSettingsTracker(0, 1, 2);

        Set<Method> hooked = new HashSet<>();
        HMethod.hookMethod(addIconItemMethodObj, unconditionalTracker);
        hooked.add(addIconItemMethodObj);

        for (Method m : itemOptionsCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || hooked.contains(m)) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length != 4) continue;
            BaseMethodHook tracker = null;
            if (pt[0] == int.class && pt[1] == CharSequence.class
                    && pt[2] == Runnable.class && pt[3] == boolean.class) {
                tracker = r8AddIfTracker;
            } else if (pt[0] == boolean.class && pt[1] == int.class
                    && pt[2] == CharSequence.class && pt[3] == Runnable.class) {
                tracker = plainAddIfTracker;
            } else if (pt[0] == int.class && pt[1] == CharSequence.class
                    && pt[2] == boolean.class && pt[3] == Runnable.class) {
                tracker = unconditionalTracker;
            }
            if (tracker != null) {
                m.setAccessible(true);
                HMethod.hookMethod(m, tracker);
                hooked.add(m);
            }
        }

        HMethod.hookMethod(itemOptionsCls, itemOptionsShowMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Object dialogs = CURRENT_OVERFLOW_DIALOGS.get();
                if (dialogs == null || Boolean.TRUE.equals(SETTINGS_ADDED_IN_MENU.get())) return;
                SETTINGS_ADDED_IN_MENU.set(Boolean.TRUE);
                try {
                    Context ctx = Utils.getCurrentActivity();
                    Set<Integer> iconIds = getSettingsIconResIds(ctx);
                    int iconRes = iconIds.isEmpty() ? 0 : iconIds.iterator().next();
                    invokeAddIconItem(param.thisObject, iconRes, resolveSettingsLabel(ctx), () -> openSettings(dialogs));
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        });
    }

    private static BaseMethodHook createSettingsTracker(int condArgIdx, int iconArgIdx, int labelArgIdx) {
        return new BaseMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (CURRENT_OVERFLOW_DIALOGS.get() == null
                        || Boolean.TRUE.equals(SETTINGS_ADDED_IN_MENU.get())) {
                    return;
                }
                if (condArgIdx >= 0 && (param.args.length <= condArgIdx
                        || !Boolean.TRUE.equals(param.args[condArgIdx]))) {
                    return;
                }
                if (param.args.length > Math.max(iconArgIdx, labelArgIdx)
                        && isSettingsMenuEntry(param.args[iconArgIdx], param.args[labelArgIdx])) {
                    SETTINGS_ADDED_IN_MENU.set(Boolean.TRUE);
                }
            }
        };
    }

    private static Method findAddIconItemMethod() {
        if (itemOptionsCls == null || itemOptionsAddIconMethod == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(
                itemOptionsCls, itemOptionsAddIconMethod, int.class, CharSequence.class, Runnable.class);
        if (m != null) return m;
        m = ReflectHelper.findMethodExactIfExists(
                itemOptionsCls, itemOptionsAddIconMethod, int.class, CharSequence.class, Runnable.class, boolean.class);
        if (m != null) return m;
        return ReflectHelper.findMethodExactIfExists(
                itemOptionsCls, itemOptionsAddIconMethod, int.class, CharSequence.class, boolean.class, Runnable.class);
    }

    private static void invokeAddIconItem(Object io, int iconRes, String label, Runnable action) throws Throwable {
        Class<?>[] pt = addIconItemMethodObj.getParameterTypes();
        if (pt.length == 3) {
            addIconItemMethodObj.invoke(io, iconRes, label, action);
        } else if (pt[2] == Runnable.class) {
            addIconItemMethodObj.invoke(io, iconRes, label, action, false);
        } else {
            addIconItemMethodObj.invoke(io, iconRes, label, false, action);
        }
    }

    private static void resolveSymbols() {
        if (symbolsResolved) return;
        symbolsResolved = true;

        tabsField = Obfuscate.getFieldName("MainTabsActivity", "tabs");
        tabsViewField = Obfuscate.getFieldName("MainTabsActivity", "tabsView");
        tabsViewWrapperField = Obfuscate.getFieldName("MainTabsActivity", "tabsViewWrapper");
        fadeViewField = Obfuscate.getFieldName("MainTabsActivity", "fadeView");
        mainTabsShowFeedTabField = Obfuscate.getFieldName("MainTabsActivity", "showFeedTab");
        mainTabsShowCallsTabField = Obfuscate.getFieldName("MainTabsActivity", "showCallsTab");
        checkOptionalTabsMethod = Obfuscate.getMethodName("MainTabsActivity", "checkOptionalTabs");

        checkUiCallTabVisibleMethod = Obfuscate.getMethodName("MainTabsActivity", "checkUi_callTabVisible");
        selectTabMethod = Obfuscate.getMethodName("MainTabsActivity", "selectTab");
        indexToPositionMethod = Obfuscate.getMethodName("MainTabsActivity", "indexToPosition");
        checkUiTabsPositionMethod = Obfuscate.getMethodName("MainTabsActivity", "checkUi_tabsPosition");
        checkUiFadeViewMethod = Obfuscate.getMethodName("MainTabsActivity", "checkUi_fadeView");
        setViewVisibleMethod = Obfuscate.getMethodName("AnimatedLinearLayout", "setViewVisible");

        viewPagerField = Obfuscate.getFieldName("ViewPagerActivity", "viewPager");
        canScrollBackwardMethod = Obfuscate.getMethodName("ViewPagerActivityPagerLayout", "canScrollBackward");
        canScrollForwardMethod = Obfuscate.getMethodName("ViewPagerActivityPagerLayout", "canScrollForward");
        getCurrentPositionMethod = Obfuscate.getMethodName("ViewPagerFixed", "getCurrentPosition");
        scrollToPositionMethod = Obfuscate.getMethodName("ViewPagerFixed", "scrollToPosition");

        getUserConfigMethod = Obfuscate.getMethodName("BaseFragment", "getUserConfig");
        showCallsTabField = Obfuscate.getFieldName("UserConfig", "showCallsTab");
        showOverflowMenuMethod = Obfuscate.getMethodName("DialogsActivity", "showOverflowMenu");

        itemOptionsCls = ClassLoad.getClass(ClassNames.ITEM_OPTIONS, Utils.classLoader, false);
        itemOptionsAddIconMethod = Obfuscate.getMethodName("ItemOptions", "addIconItem");
        itemOptionsAddGapMethod = Obfuscate.getMethodName("ItemOptions", "addGap");
        itemOptionsShowMethod = Obfuscate.getMethodName("ItemOptions", "show");

        presentFragmentMethod = Obfuscate.getMethodName("BaseFragment", "presentFragment");
        settingsActivityCls = ReflectHelper.findClassIfExists(
                Obfuscate.getClassName("org.telegram.ui.SettingsActivity"), Utils.classLoader);
    }

    private static void openSettings(Object dialogsActivity) {
        if (dialogsActivity != null && settingsActivityCls != null) {
            try {
                Object fragment = ReflectHelper.newInstance(settingsActivityCls);
                if (fragment != null) {
                    Method pf = findPresentFragmentMethod(dialogsActivity.getClass(), fragment.getClass());
                    if (pf != null) {
                        pf.invoke(dialogsActivity, fragment);
                        return;
                    }
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
        }
        SettingsController controller = SettingsManager.getSettingsController();
        if (controller != null) {
            AndroidUtilities.runOnUIThread(controller::openView);
        }
    }

    private static Method findPresentFragmentMethod(Class<?> dialogsCls, Class<?> fragmentCls) {
        for (String name : new String[]{presentFragmentMethod, "presentFragment"}) {
            if (name == null) continue;
            for (Class<?> c = dialogsCls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers()) && name.equals(m.getName())
                            && m.getParameterCount() == 1
                            && m.getParameterTypes()[0].isAssignableFrom(fragmentCls)) {
                        m.setAccessible(true);
                        return m;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isSettingsMenuEntry(Object iconArg, Object labelArg) {
        Context ctx = Utils.getCurrentActivity();
        if (iconArg instanceof Integer) {
            int iconRes = (Integer) iconArg;
            if (iconRes != 0 && getSettingsIconResIds(ctx).contains(iconRes)) return true;
        }
        if (labelArg instanceof CharSequence) {
            return resolveSettingsLabel(ctx).equalsIgnoreCase(labelArg.toString().trim());
        }
        return false;
    }

    private static Set<Integer> getSettingsIconResIds(Context ctx) {
        if (settingsIconResIds != null) return settingsIconResIds;
        Set<Integer> ids = new LinkedHashSet<>();
        String[] names = {"msg_settings", "msg_settings_old", "msg_settings_ny", "msg_settings_14", "msg_settings_hw"};
        Class<?> rDrawable = ClassLoad.getClass(ClassNames.DRAWABLE, Utils.classLoader, false);
        for (String name : names) {
            if (ctx != null && ctx.getResources() != null) {
                int val = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
                if (val != 0) ids.add(val);
            }
            if (rDrawable != null) {
                try {
                    int val = ReflectHelper.getStaticIntField(rDrawable, name);
                    if (val != 0) ids.add(val);
                } catch (Throwable ignored) {
                }
            }
        }
        if (!ids.isEmpty()) settingsIconResIds = ids;
        return ids;
    }

    private static String resolveSettingsLabel(Context ctx) {
        if (ctx != null && ctx.getResources() != null) {
            if (settingsLabelResId == -1) {
                int resId = ctx.getResources().getIdentifier("Settings", "string", ctx.getPackageName());
                if (resId == 0) {
                    Class<?> rString = ClassLoad.getClass("org.telegram.messenger.R$string", Utils.classLoader, false);
                    if (rString != null) {
                        try {
                            resId = ReflectHelper.getStaticIntField(rString, "Settings");
                        } catch (Throwable ignored) {
                        }
                    }
                }
                settingsLabelResId = resId;
            }
            if (settingsLabelResId > 0) {
                String localized = getTelegramLocalizedString(settingsLabelResId);
                if (localized != null && !localized.isEmpty()) {
                    return localized;
                }
                try {
                    String s = ctx.getString(settingsLabelResId);
                    if (s != null && !s.isEmpty()) return s;
                } catch (Throwable ignored) {
                }
            }
        }
        return "Settings";
    }

    private static String getTelegramLocalizedString(int resId) {
        try {
            Class<?> localeCls = ClassLoad.getClass(ClassNames.LOCALE_CONTROLLER, Utils.classLoader, false);
            if (localeCls == null) return null;
            String mapped = Obfuscate.getMethodName("LocaleController", "getString");
            Method m = mapped != null
                    ? ReflectHelper.findMethodInHierarchy(localeCls, mapped, true, int.class)
                    : null;
            if (m == null && !"getString".equals(mapped)) {
                m = ReflectHelper.findMethodInHierarchy(localeCls, "getString", true, int.class);
            }
            if (m != null && m.getReturnType() == String.class) {
                Object res = m.invoke(null, resId);
                return res instanceof String ? (String) res : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void registerInstance(Object mainTabs) {
        if (mainTabs == null) return;
        ACTIVE_MAIN_TABS.put(mainTabs, Boolean.TRUE);
        Object vp = getFieldSafe(mainTabs, viewPagerField);
        if (vp != null) {
            VIEWPAGER_TO_MAIN_TABS.put(vp, mainTabs);
        }
    }

    private static void applyToInstance(Object mainTabs, boolean animated) {
        if (mainTabs == null || Boolean.TRUE.equals(IN_APPLY.get())) return;
        resolveSymbols();
        IN_APPLY.set(Boolean.TRUE);
        try {
            Object tabsViewObj = getFieldSafe(mainTabs, tabsViewField);
            Object tabsArrObj = getFieldSafe(mainTabs, tabsField);
            if (!(tabsViewObj instanceof View) || !(tabsArrObj instanceof Object[])) {
                return;
            }
            View tabsView = (View) tabsViewObj;
            Object[] tabs = (Object[]) tabsArrObj;
            if (isAnyTabHidden()) {
                hasAppliedHiddenState = true;
            }

            TabLayout layout = resolveTabLayout(mainTabs, tabs);
            if (tabs.length <= layout.idxProfile) {
                return;
            }

            if (!setViewVisibleChecked) {
                setViewVisibleChecked = true;
                setViewVisibleMethodObj = ReflectHelper.findMethodInHierarchy(
                        tabsView.getClass(), setViewVisibleMethod, View.class, boolean.class, boolean.class);
            }
            if (!setMaxWidthChecked) {
                setMaxWidthChecked = true;
                setMaxWidthMethodObj = ReflectHelper.findMethodInHierarchy(
                        tabsView.getClass(), "setMaxWidth", int.class);
            }

            boolean showCallsTab = false;
            if (layout.feedFirstLayout && mainTabsShowCallsTabField != null
                    && ReflectHelper.findFieldIfExists(mainTabs.getClass(), mainTabsShowCallsTabField) != null) {
                try {
                    showCallsTab = ReflectHelper.getBooleanField(mainTabs, mainTabsShowCallsTabField);
                } catch (Throwable ignored) {
                }
            } else {
                Object uc = resolveUserConfig(mainTabs);
                if (uc != null && showCallsTabField != null) {
                    try {
                        showCallsTab = ReflectHelper.getBooleanField(uc, showCallsTabField);
                    } catch (Throwable ignored) {
                    }
                }
            }

            boolean hasContactsOrFeed = hasContactsOrFeedTab(mainTabs);
            boolean feedTabEnabled;
            if (layout.idxFeed < 0) {
                feedTabEnabled = false;
            } else if (layout.feedFirstLayout) {
                boolean enabled = false;
                try {
                    enabled = ReflectHelper.getBooleanField(mainTabs, mainTabsShowFeedTabField);
                } catch (Throwable ignored) {
                }
                feedTabEnabled = enabled;
            } else {
                feedTabEnabled = tabs.length > layout.idxFeed && isFeedTabEnabled(mainTabs);
            }
            boolean visContacts = hasContactsOrFeed && !feedTabEnabled && !isHideContacts();
            boolean visFeed = hasContactsOrFeed && feedTabEnabled && !isHideContacts();
            boolean visSettings = !showCallsTab && !isHideSettingsOrCalls();
            boolean visCalls = showCallsTab && !isHideSettingsOrCalls();
            boolean visProfile = !isHideProfile();

            if (setViewVisibleMethodObj != null) {
                if (layout.idxSettingsSlide >= 0 && layout.idxSettingsSlide < tabs.length) {
                    setTabVisible(tabsView, tabs[layout.idxSettingsSlide], false, animated);
                }
                setTabVisible(tabsView, tabs[layout.idxChats], true, animated);
                setTabVisible(tabsView, tabs[layout.idxContacts], visContacts, animated);
                setTabVisible(tabsView, tabs[layout.idxSettings], visSettings, animated);
                setTabVisible(tabsView, tabs[layout.idxCalls], visCalls, animated);
                setTabVisible(tabsView, tabs[layout.idxProfile], visProfile, animated);
                if (layout.idxFeed >= 0 && tabs.length > layout.idxFeed) {
                    setTabVisible(tabsView, tabs[layout.idxFeed], visFeed, animated);
                }
            } else {
                if (layout.idxSettingsSlide >= 0 && layout.idxSettingsSlide < tabs.length) {
                    setViewVisibility(tabs[layout.idxSettingsSlide], false);
                }
                setViewVisibility(tabs[layout.idxContacts], visContacts);
                setViewVisibility(tabs[layout.idxSettings], visSettings);
                setViewVisibility(tabs[layout.idxCalls], visCalls);
                setViewVisibility(tabs[layout.idxProfile], visProfile);
                if (layout.idxFeed >= 0 && tabs.length > layout.idxFeed) {
                    setViewVisibility(tabs[layout.idxFeed], visFeed);
                }
            }

            int visibleCount = 1 + ((visContacts || visFeed) ? 1 : 0) + ((visSettings || visCalls) ? 1 : 0) + (visProfile ? 1 : 0);
            if (setMaxWidthMethodObj != null) {
                int maxWidthDp = visibleCount >= 4 ? PILL_MAX_WIDTH_4_TABS_DP
                        : (visibleCount == 3 ? PILL_MAX_WIDTH_3_TABS_DP : PILL_MAX_WIDTH_2_TABS_DP);
                setMaxWidthMethodObj.invoke(tabsView, AndroidUtilities.dp(maxWidthDp));
            }

            Object wrapperObj = getFieldSafe(mainTabs, tabsViewWrapperField);
            Object fadeObj = getFieldSafe(mainTabs, fadeViewField);
            boolean hideAll = isHideEntireBar();
            if (hideAll) {
                setViewGoneIfPresent(wrapperObj);
                setViewGoneIfPresent(tabsView);
                setViewGoneIfPresent(fadeObj);
            } else {
                if (wrapperObj instanceof View && ((View) wrapperObj).getVisibility() != View.VISIBLE) {
                    ((View) wrapperObj).setVisibility(View.VISIBLE);
                }
                if (!invokeNoArgIfExists(mainTabs, checkUiTabsPositionMethod)) {
                    tabsView.setVisibility(View.VISIBLE);
                }
                if (!invokeNoArgIfExists(mainTabs, checkUiFadeViewMethod) && fadeObj instanceof View) {
                    ((View) fadeObj).setVisibility(View.VISIBLE);
                }
            }

            Object vp = getFieldSafe(mainTabs, viewPagerField);
            if (vp != null) {
                int curPos = getCurrentPosition(vp);
                if (curPos >= 0 && isPositionHidden(mainTabs, layout, curPos)) {
                    if (!selectTabChecked) {
                        selectTabChecked = true;
                        selectTabMethodObj = ReflectHelper.findMethodInHierarchy(
                                mainTabs.getClass(), selectTabMethod, int.class, boolean.class);
                    }
                    if (selectTabMethodObj != null) {
                        selectTabMethodObj.invoke(mainTabs, layout.posChats, animated);
                    }
                    scrollToPosition(vp, layout.posChats);
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            IN_APPLY.remove();
        }
    }

    private static void setTabVisible(View tabsView, Object tabObj, boolean visible, boolean animated) {
        if (tabObj instanceof View && setViewVisibleMethodObj != null) {
            try {
                setViewVisibleMethodObj.invoke(tabsView, (View) tabObj, visible, animated);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void setViewVisibility(Object obj, boolean visible) {
        if (obj instanceof View) {
            ((View) obj).setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private static void setViewGoneIfPresent(Object obj) {
        if (obj instanceof View && ((View) obj).getVisibility() != View.GONE) {
            ((View) obj).setVisibility(View.GONE);
        }
    }

    private static int invokeIndexToPosition(Object mainTabs, int index, int fallback) {
        if (mainTabs == null || index < 0) return fallback;
        if (!indexToPositionChecked) {
            indexToPositionChecked = true;
            Method m = indexToPositionMethod != null
                    ? ReflectHelper.findMethodInHierarchy(mainTabs.getClass(), indexToPositionMethod, int.class)
                    : null;
            if (m == null && !"indexToPosition".equals(indexToPositionMethod)) {
                m = ReflectHelper.findMethodInHierarchy(mainTabs.getClass(), "indexToPosition", int.class);
            }
            if (m != null && m.getReturnType() == int.class) {
                indexToPositionMethodObj = m;
            }
        }
        if (indexToPositionMethodObj == null) return fallback;
        try {
            Object target = Modifier.isStatic(indexToPositionMethodObj.getModifiers()) ? null : mainTabs;
            Object res = indexToPositionMethodObj.invoke(target, index);
            return res instanceof Integer ? (Integer) res : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int getCurrentPosition(Object vp) {
        if (vp == null || getCurrentPositionMethod == null) return -1;
        if (!getCurrentPositionChecked) {
            getCurrentPositionChecked = true;
            getCurrentPositionMethodObj = ReflectHelper.findMethodInHierarchy(vp.getClass(), getCurrentPositionMethod);
        }
        if (getCurrentPositionMethodObj == null) return -1;
        try {
            Object res = getCurrentPositionMethodObj.invoke(vp);
            return res instanceof Integer ? (Integer) res : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void scrollToPosition(Object vp, int pos) {
        if (vp == null) return;
        boolean scrolled = false;
        if (scrollToPositionMethod != null) {
            if (!scrollToPositionChecked) {
                scrollToPositionChecked = true;
                scrollToPositionMethodObj = ReflectHelper.findMethodInHierarchy(vp.getClass(), scrollToPositionMethod, int.class);
            }
            if (scrollToPositionMethodObj != null) {
                try {
                    Object res = scrollToPositionMethodObj.invoke(vp, pos);
                    scrolled = !(res instanceof Boolean) || (Boolean) res;
                } catch (Throwable ignored) {
                }
            }
        }
        if (!scrolled) {
            if (!setPositionChecked) {
                setPositionChecked = true;
                setPositionMethodObj = ReflectHelper.findMethodInHierarchy(vp.getClass(), "setPosition", int.class);
            }
            if (setPositionMethodObj != null) {
                try {
                    setPositionMethodObj.invoke(vp, pos);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Object resolveUserConfig(Object fragmentObj) {
        if (fragmentObj != null && getUserConfigMethod != null) {
            try {
                Object uc = ReflectHelper.callMethod(fragmentObj, getUserConfigMethod);
                if (uc != null) return uc;
            } catch (Throwable ignored) {
            }
        }
        try {
            return UserConfig.getUserConfig().get_UserConfig();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object getFieldSafe(Object target, String fieldName) {
        if (target == null || fieldName == null) return null;
        if (ReflectHelper.findFieldIfExists(target.getClass(), fieldName) == null) return null;
        return ReflectHelper.getObjectField(target, fieldName);
    }

    private static boolean hasNoArgMethod(Class<?> cls, String name) {
        return ReflectHelper.findMethodInHierarchy(cls, name) != null;
    }

    private static boolean hasContactsOrFeedTab(Object mainTabs) {
        return invokeBoolMethodOrDefault(mainTabs, "hasContactsOrFeedTab", true);
    }

    private static boolean isFeedTabEnabled(Object mainTabs) {
        return invokeBoolMethodOrDefault(mainTabs, "isFeedTabEnabled", false);
    }

    private static int getTabsCount(Object mainTabs) {
        return invokeIntMethodOrDefault(mainTabs, "getTabsCount", TABS_COUNT);
    }

    private static int getPositionCallsOrSettings(Object mainTabs) {
        return invokeIntMethodOrDefault(mainTabs, "getPositionCallsOrSettings", POSITION_CALLS_OR_SETTINGS);
    }

    private static int getPositionProfile(Object mainTabs) {
        return invokeIntMethodOrDefault(mainTabs, "getPositionProfile", POSITION_PROFILE);
    }

    private static boolean invokeBoolMethodOrDefault(Object target, String name, boolean fallback) {
        if (target == null || name == null) return fallback;
        Method m = ReflectHelper.findMethodInHierarchy(target.getClass(), name);
        if (m == null) return fallback;
        try {
            Object res = m.invoke(target);
            return res instanceof Boolean ? (Boolean) res : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int invokeIntMethodOrDefault(Object target, String name, int fallback) {
        if (target == null || name == null) return fallback;
        Method m = ReflectHelper.findMethodInHierarchy(target.getClass(), name);
        if (m == null) return fallback;
        try {
            Object res = m.invoke(target);
            return res instanceof Integer ? (Integer) res : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static boolean invokeNoArgIfExists(Object target, String name) {
        if (target == null || name == null) return false;
        Method m = ReflectHelper.findMethodInHierarchy(target.getClass(), name);
        if (m == null) return false;
        try {
            m.invoke(target);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
