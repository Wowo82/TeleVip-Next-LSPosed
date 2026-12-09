package com.magiii.televipnext.features.other;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.SQLite.SQLiteDatabase;
import com.magiii.televipnext.virtuals.SQLite.SQLitePreparedStatement;
import com.magiii.televipnext.virtuals.messenger.DispatchQueue;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unlocks Telegram's 5-chat main list pin cap locally while preserving Cloud Pin sync:
 * the top N pinned dialogs (5 for non-Premium, 10 for real server Premium) remain synced with
 * Telegram's servers, and overflow pins (#6+ / #11+) persist locally across restarts and updates.
 */
public final class LocalPinnedChats {

    static final int UNLOCKED_PIN_LIMIT = 1000;
    static final int CLOUD_PIN_BASE = 100_000;
    static final int DEFAULT_SERVER_PIN_LIMIT = 5;
    static final int PREMIUM_SERVER_PIN_LIMIT = 10;

    private static final String PREF_KEY_PREFIX = "LocalPinnedDialogIds_";
    private static final String EXTRA_PIN_PLAN = "tv_local_pin_plan";
    private static final String EXTRA_REORDER_PLAN = "tv_local_reorder_plan";
    private static final String EXTRA_FROM_USER = "tv_local_pin_from_user";
    private static final String EXTRA_DID = "tv_local_pin_did";
    private static final String EXTRA_CALLER_KIND = "tv_local_pin_caller_kind";

    private static final Object LOCK = new Object();
    private static final ThreadLocal<Boolean> SUPPRESS_TOGGLE_PIN_RPC = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SUPPRESS_REORDER_PIN_RPC = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IN_INTERNAL_SORT = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IN_USER_PIN_DIALOG = new ThreadLocal<>();

    private static final Map<Integer, List<Long>> LAST_CLOUD_ORDER = new ConcurrentHashMap<>();
    private static final Set<Integer> CLOUD_DIRTY_ACCOUNTS = ConcurrentHashMap.newKeySet();
    private static final Map<Object, Boolean> APP_CONFIG_MATCH_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, int[]> LEGACY_ORIGINAL_LIMITS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static volatile boolean loaded = false;
    private static volatile int cachedDialogsNeedReloadId = Integer.MIN_VALUE;
    private static volatile Method cachedReorderMethod;
    private static volatile Method cachedSortDialogsMethod;
    private static volatile Method cachedGetDialogsMethod;
    private static volatile Method cachedLsaGetMethod;
    private static volatile Method cachedLsaSizeMethod;
    private static volatile Method cachedLsaValueAtMethod;
    private static volatile Method cachedSetDialogsPinnedMethod;
    private static volatile Class<?> cachedMsgCtrlClass;
    private static volatile Class<?> cachedMsgStorageClass;
    private static volatile Class<?> cachedGetPinnedClass;
    private static volatile Class<?> cachedGetDialogsClass;
    private static volatile Class<?> cachedLeaveChannelClass;
    private static volatile Class<?> cachedDeleteHistoryClass;
    private static volatile Class<?> cachedDialogFolderClass;
    private static volatile boolean dialogFolderClassResolved = false;

    enum PinCallerKind {
        USER_DIRECT,
        USER_BATCHED_UI,
        SERVER_OR_REPLAY
    }

    enum RpcAction {
        NORMAL_RPC,
        SUPPRESS_RPC,
        REORDER_CLOUD_RPC
    }

    static final class PinActionPlan {
        final RpcAction action;
        final List<Long> cloudIds;
        final List<Long> localIds;

        PinActionPlan(RpcAction action, List<Long> cloudIds, List<Long> localIds) {
            this.action = action;
            this.cloudIds = cloudIds;
            this.localIds = localIds;
        }
    }

    static final class UnpinActionPlan {
        final RpcAction action;
        final List<Long> cloudIds;
        final List<Long> localIds;

        UnpinActionPlan(RpcAction action, List<Long> cloudIds, List<Long> localIds) {
            this.action = action;
            this.cloudIds = cloudIds;
            this.localIds = localIds;
        }
    }

    static final class ReorderPlan {
        final List<Long> newCloud;
        final List<Long> newLocal;
        final boolean shouldSendCloudRpc;

        ReorderPlan(List<Long> newCloud, List<Long> newLocal, boolean shouldSendCloudRpc) {
            this.newCloud = newCloud;
            this.newLocal = newLocal;
            this.shouldSendCloudRpc = shouldSendCloudRpc;
        }
    }

    private LocalPinnedChats() {}

    public static boolean isEnabled() {
        return ConfigManager.unlimitedPinnedChats != null
                && ConfigManager.unlimitedPinnedChats.isEnable();
    }

    public static void init() {
        if (!loaded) {
            loaded = true;
            try {
                hookPinLimits();
                hookPinDialog();
                hookReorderPinnedDialogs();
                hookSortDialogs();
                hookDeleteDialog();
                hookMessagesStorage();
                hookConnectionsManager();
            } catch (Throwable t) {
                loaded = false;
                Logger.e(t);
            }
        }
        applyLiveLimits();
    }

    // -------------------------------------------------------------------------
    // Pure logic helpers (unit-tested on JVM)
    // -------------------------------------------------------------------------

    static boolean isEncryptedDialog(long did) {
        return (did & 0x4000000000000000L) != 0L && (did & 0x8000000000000000L) == 0L;
    }

    static boolean isMainPinLimitKey(String key) {
        if (key == null) return false;
        switch (key) {
            case "maxPinnedDialogsCountDefault":
            case "maxPinnedDialogsCountPremium":
            case "pinned_dialogs_count_max_default":
            case "pinned_dialogs_count_max_premium":
            // Telegram's DialogsActivity also reads dialogFiltersPinnedLimit* (default 5/10)
            // when checking the pin cap in folderId == 0 && dialogFilter == null (main chat list).
            case "dialogFiltersPinnedLimitDefault":
            case "dialogFiltersPinnedLimitPremium":
            case "dialog_filters_pinned_limit_default":
            case "dialog_filters_pinned_limit_premium":
                return true;
            default:
                return false;
        }
    }

    static List<Long> parseDialogIdList(String raw) {
        List<Long> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        Set<Long> seen = new HashSet<>();
        String[] parts = raw.split(",");
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            try {
                long id = Long.parseLong(trimmed);
                if (id != 0L && seen.add(id)) {
                    out.add(id);
                }
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    static String serializeDialogIdList(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        Set<Long> seen = new HashSet<>();
        for (Long idObj : ids) {
            if (idObj == null) continue;
            long id = idObj;
            if (id == 0L || !seen.add(id)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    static PinActionPlan planPin(
            List<Long> currentCloudIds, List<Long> currentLocalExtraIds, long did, int serverLimit) {
        List<Long> cloud = copyDeduplicated(currentCloudIds);
        List<Long> local = copyDeduplicated(currentLocalExtraIds);
        if (cloud.contains(did)) {
            local.remove(did);
            return new PinActionPlan(RpcAction.NORMAL_RPC, cloud, local);
        }
        if (cloud.size() < serverLimit) {
            local.remove(did);
            return new PinActionPlan(RpcAction.NORMAL_RPC, cloud, local);
        }
        if (!local.contains(did)) {
            local.add(did);
        }
        return new PinActionPlan(RpcAction.SUPPRESS_RPC, cloud, local);
    }

    static UnpinActionPlan planUnpin(
            List<Long> currentCloudIds, List<Long> currentLocalExtraIds, long did, int serverLimit) {
        List<Long> cloud = copyDeduplicated(currentCloudIds);
        List<Long> local = copyDeduplicated(currentLocalExtraIds);
        if (local.remove(did)) {
            return new UnpinActionPlan(RpcAction.SUPPRESS_RPC, cloud, local);
        }
        cloud.remove(did);
        boolean promoted = false;
        while (cloud.size() < serverLimit && !local.isEmpty()) {
            long nextLocal = local.remove(0);
            if (!cloud.contains(nextLocal)) {
                cloud.add(nextLocal);
                promoted = true;
            }
        }
        return new UnpinActionPlan(
                promoted ? RpcAction.REORDER_CLOUD_RPC : RpcAction.NORMAL_RPC, cloud, local);
    }

    static ReorderPlan planReorder(
            List<Long> visualPinnedIds, List<Long> lastKnownCloudIds, int serverLimit) {
        List<Long> deduped = copyDeduplicated(visualPinnedIds);
        int cap = Math.max(0, Math.min(deduped.size(), serverLimit));
        List<Long> newCloud = new ArrayList<>(deduped.subList(0, cap));
        List<Long> newLocal = new ArrayList<>(deduped.subList(cap, deduped.size()));
        boolean sendRpc = lastKnownCloudIds == null || !newCloud.equals(lastKnownCloudIds);
        return new ReorderPlan(newCloud, newLocal, sendRpc);
    }

    static Map<Long, Integer> computeCanonicalPinnedNums(
            List<Long> cloudIds, List<Long> localExtraIds) {
        Map<Long, Integer> result = new HashMap<>();
        List<Long> cloud = copyDeduplicated(cloudIds);
        List<Long> local = copyDeduplicated(localExtraIds);
        local.removeAll(cloud);

        for (int i = 0; i < cloud.size(); i++) {
            result.put(cloud.get(i), CLOUD_PIN_BASE + (cloud.size() - i));
        }
        for (int j = 0; j < local.size(); j++) {
            result.put(local.get(j), local.size() - j);
        }
        return result;
    }

    static List<Long> reconcileRemoteCloudPins(
            List<Long> serverCloudIds, List<Long> currentLocalExtraIds) {
        List<Long> local = copyDeduplicated(currentLocalExtraIds);
        if (serverCloudIds != null && !serverCloudIds.isEmpty()) {
            Set<Long> remote = new HashSet<>(serverCloudIds);
            local.removeAll(remote);
        }
        return local;
    }

    static List<Long> mergeUnpinExclusionList(
            List<Long> serverPinnedIds, List<Long> localExtraIds) {
        LinkedHashSet<Long> merged = new LinkedHashSet<>();
        if (serverPinnedIds != null) {
            for (Long id : serverPinnedIds) {
                if (id != null && id != 0L) merged.add(id);
            }
        }
        if (localExtraIds != null) {
            for (Long id : localExtraIds) {
                if (id != null && id != 0L) merged.add(id);
            }
        }
        return new ArrayList<>(merged);
    }

    static <T> boolean trimListToLimit(List<T> list, int limit) {
        if (list == null || limit < 0 || list.size() <= limit) return false;
        list.subList(limit, list.size()).clear();
        return true;
    }

    static PinCallerKind classifyPinDialogCaller(long taskId, boolean calledFromMessagesController) {
        if (taskId == 0L) return PinCallerKind.USER_DIRECT;
        if (taskId == -1L && !calledFromMessagesController) return PinCallerKind.USER_BATCHED_UI;
        return PinCallerKind.SERVER_OR_REPLAY;
    }

    static boolean isPinnedOrderClean(
            List<Long> nonFolderIds, List<Boolean> nonFolderPinned, List<Long> expectedPinnedIds) {
        if (nonFolderIds == null || nonFolderPinned == null || expectedPinnedIds == null) return false;
        if (nonFolderIds.size() != nonFolderPinned.size() || nonFolderIds.size() < expectedPinnedIds.size()) {
            return false;
        }
        for (int i = 0; i < expectedPinnedIds.size(); i++) {
            if (!Boolean.TRUE.equals(nonFolderPinned.get(i))) return false;
            Long expectedId = expectedPinnedIds.get(i);
            if (expectedId == null || !expectedId.equals(nonFolderIds.get(i))) return false;
        }
        if (nonFolderIds.size() > expectedPinnedIds.size()
                && Boolean.TRUE.equals(nonFolderPinned.get(expectedPinnedIds.size()))) {
            return false;
        }
        return true;
    }

    static boolean detectPinnedNumCollision(List<Integer> cloudPinnedNums, int localCount) {
        if (cloudPinnedNums == null || cloudPinnedNums.isEmpty() || localCount <= 0) return false;
        boolean hasHighCloud = false;
        boolean hasLowCloud = false;
        for (Integer numObj : cloudPinnedNums) {
            if (numObj == null) continue;
            int pNum = numObj;
            if (pNum >= CLOUD_PIN_BASE) {
                hasHighCloud = true;
            } else if (pNum <= localCount) {
                hasLowCloud = true;
            }
        }
        return !hasHighCloud && hasLowCloud;
    }

    private static List<Long> copyDeduplicated(List<Long> input) {
        if (input == null || input.isEmpty()) return new ArrayList<>();
        LinkedHashSet<Long> set = new LinkedHashSet<>();
        for (Long id : input) {
            if (id != null && id != 0L) set.add(id);
        }
        return new ArrayList<>(set);
    }

    // -------------------------------------------------------------------------
    // UI Pin Limit Hooks
    // -------------------------------------------------------------------------

    private static void hookPinLimits() {
        // Telegram 13.4+ R8 IntConfig wrapper
        Class<?> intCfgCls = ClassLoad.getClass(ClassNames.APP_CONFIG_INT, Utils.classLoader, false);
        String getMeth = Obfuscate.getMethodName("AppConfigInt", "get");
        String getKeyMeth = Obfuscate.getMethodName("AppConfigInt", "getKey");
        if (intCfgCls != null && getMeth != null) {
            Method m = findZeroArgIntMethod(intCfgCls, getMeth);
            if (m != null) {
                HMethod.hookMethod(m, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (!isEnabled() || param.thisObject == null) return;
                        if (isMainPinConfigInstance(param.thisObject, getKeyMeth)) {
                            param.setResult(UNLOCKED_PIN_LIMIT);
                        }
                    }
                });
            }
        }

        // Legacy MessagesController int fields (Telegram <= 13.3 & forks)
        Class<?> mcCls = getMessagesControllerClass();
        if (mcCls == null) return;
        if (hasAnyLegacyLimitField(mcCls)) {
            for (Constructor<?> ctor : mcCls.getDeclaredConstructors()) {
                HMethod.hookConstructor(ctor, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        applyLimitFieldsToInstance(param.thisObject);
                    }
                });
            }
            String applyAppCfg = Obfuscate.getMethodName("MessagesController", "applyAppConfig");
            for (Method m : findApplyAppConfigMethods(mcCls, applyAppCfg)) {
                HMethod.hookMethod(m, new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        applyLimitFieldsToInstance(param.thisObject);
                    }
                });
            }
        }
    }

    private static void applyLiveLimits() {
        Class<?> mcCls = getMessagesControllerClass();
        if (mcCls == null || !hasAnyLegacyLimitField(mcCls)) return;

        String getInstName = Obfuscate.getMethodName("MessagesController", "getInstance");
        Method getInst = ReflectHelper.findMethodExactIfExists(mcCls, getInstName, int.class);
        if (getInst == null) return;
        int maxAccounts = getMaxAccountCount();
        for (int account = 0; account < maxAccounts; account++) {
            try {
                Object mc = getInst.invoke(null, account);
                if (mc != null) {
                    applyLimitFieldsToInstance(mc);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static int getMaxAccountCount() {
        try {
            Class<?> ucCls = ClassLoad.getClass(ClassNames.USER_CONFIG, Utils.classLoader, false);
            if (ucCls != null && ReflectHelper.findFieldIfExists(ucCls, "MAX_ACCOUNT_COUNT") != null) {
                int count = ReflectHelper.getStaticIntField(ucCls, "MAX_ACCOUNT_COUNT");
                return Math.max(4, Math.min(32, count));
            }
        } catch (Throwable ignored) {}
        return 4;
    }

    private static final String[] LEGACY_LIMIT_FIELD_KEYS = {
            "maxPinnedDialogsCountDefault",
            "maxPinnedDialogsCountPremium",
            "dialogFiltersPinnedLimitDefault",
            "dialogFiltersPinnedLimitPremium"
    };

    private static boolean hasAnyLegacyLimitField(Class<?> mcCls) {
        if (mcCls == null) return false;
        for (String key : LEGACY_LIMIT_FIELD_KEYS) {
            String fName = Obfuscate.getFieldName("MessagesController", key);
            if (ReflectHelper.findFieldIfExists(mcCls, fName) != null) {
                return true;
            }
        }
        return false;
    }

    static List<Method> findApplyAppConfigMethods(Class<?> mcCls, String name) {
        List<Method> result = new ArrayList<>();
        if (mcCls == null || name == null || name.isEmpty()) return result;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class || !name.equals(m.getName())) {
                continue;
            }
            int pc = m.getParameterCount();
            if (pc == 0 || (pc == 1 && !m.getParameterTypes()[0].isPrimitive())) {
                result.add(m);
            }
        }
        return result;
    }

    private static void applyLimitFieldsToInstance(Object mc) {
        if (mc == null) return;
        String[] fieldKeys = LEGACY_LIMIT_FIELD_KEYS;
        int[] saved = LEGACY_ORIGINAL_LIMITS.get(mc);
        boolean enabled = isEnabled();
        if (enabled) {
            if (saved == null) {
                saved = new int[]{5, 10, 5, 10};
                for (int i = 0; i < fieldKeys.length; i++) {
                    String fName = Obfuscate.getFieldName("MessagesController", fieldKeys[i]);
                    if (ReflectHelper.findFieldIfExists(mc.getClass(), fName) != null) {
                        int cur = ReflectHelper.getIntField(mc, fName);
                        if (cur > 0 && cur < UNLOCKED_PIN_LIMIT) {
                            saved[i] = cur;
                        }
                    }
                }
                LEGACY_ORIGINAL_LIMITS.put(mc, saved);
            }
            for (String key : fieldKeys) {
                String fName = Obfuscate.getFieldName("MessagesController", key);
                if (ReflectHelper.findFieldIfExists(mc.getClass(), fName) != null) {
                    ReflectHelper.setIntField(mc, fName, UNLOCKED_PIN_LIMIT);
                }
            }
        } else if (saved != null) {
            for (int i = 0; i < fieldKeys.length; i++) {
                String fName = Obfuscate.getFieldName("MessagesController", fieldKeys[i]);
                if (ReflectHelper.findFieldIfExists(mc.getClass(), fName) != null) {
                    ReflectHelper.setIntField(mc, fName, saved[i]);
                }
            }
        }
    }

    private static boolean isMainPinConfigInstance(Object instance, String getKeyMeth) {
        Boolean cached = APP_CONFIG_MATCH_CACHE.get(instance);
        if (cached != null) return cached;

        boolean match = false;
        boolean keyResolved = false;
        try {
            if (getKeyMeth != null) {
                Object keyObj = ReflectHelper.callMethod(instance, getKeyMeth);
                if (keyObj instanceof String) {
                    keyResolved = true;
                    match = isMainPinLimitKey((String) keyObj);
                }
            }
            if (!keyResolved) {
                for (Class<?> c = instance.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field f : c.getDeclaredFields()) {
                        if (!Modifier.isStatic(f.getModifiers()) && f.getType() == String.class) {
                            f.setAccessible(true);
                            Object val = f.get(instance);
                            if (val instanceof String && isMainPinLimitKey((String) val)) {
                                match = true;
                                break;
                            }
                        }
                    }
                    if (match) break;
                }
            }
        } catch (Throwable ignored) {}
        APP_CONFIG_MATCH_CACHE.put(instance, match);
        return match;
    }

    // -------------------------------------------------------------------------
    // MessagesController Hooks (pinDialog, reorderPinnedDialogs, sortDialogs, deleteDialog)
    // -------------------------------------------------------------------------

    private static void hookPinDialog() {
        Class<?> mcCls = getMessagesControllerClass();
        if (mcCls == null) return;
        String pinName = Obfuscate.getMethodName("MessagesController", "pinDialog");
        Method target = findPinDialogMethod(mcCls, pinName);
        if (target == null) return;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!isEnabled() || param.thisObject == null || param.args == null || param.args.length < 4) {
                    return;
                }
                long did = (Long) param.args[0];
                boolean pin = (Boolean) param.args[1];
                long taskId = (Long) param.args[3];
                if (isEncryptedDialog(did)) return;

                Object dialog = lookupDialog(param.thisObject, did);
                if (dialog == null || getDialogFolderId(dialog) != 0) return;
                if (isDialogPinned(dialog) == pin) return;

                param.setObjectExtra(EXTRA_DID, did);

                boolean fromMsgCtrl = taskId == -1L && isCalledFromMessagesController(
                        param.thisObject.getClass(), target.getName());
                PinCallerKind kind = classifyPinDialogCaller(taskId, fromMsgCtrl);
                param.setObjectExtra(EXTRA_CALLER_KIND, kind);

                if (kind == PinCallerKind.SERVER_OR_REPLAY) {
                    param.setObjectExtra(EXTRA_FROM_USER, Boolean.FALSE);
                    return;
                }
                param.setObjectExtra(EXTRA_FROM_USER, Boolean.TRUE);
                IN_USER_PIN_DIALOG.set(Boolean.TRUE);

                int account = getAccountIndex(param.thisObject);
                int serverLimit = getRealServerPinLimit(account);
                synchronized (LOCK) {
                    List<Long> localIds = loadLocalExtraPinsLocked(account);
                    List<Long> cloudIds = collectCloudPinnedIds(param.thisObject, localIds);
                    if (pin) {
                        PinActionPlan plan = planPin(cloudIds, localIds, did, serverLimit);
                        saveLocalExtraPinsLocked(account, plan.localIds);
                        param.setObjectExtra(EXTRA_PIN_PLAN, plan);
                        if (plan.action == RpcAction.SUPPRESS_RPC) {
                            SUPPRESS_TOGGLE_PIN_RPC.set(Boolean.TRUE);
                        }
                    } else {
                        UnpinActionPlan plan = planUnpin(cloudIds, localIds, did, serverLimit);
                        saveLocalExtraPinsLocked(account, plan.localIds);
                        param.setObjectExtra(EXTRA_PIN_PLAN, plan);
                        if (plan.action != RpcAction.NORMAL_RPC) {
                            SUPPRESS_TOGGLE_PIN_RPC.set(Boolean.TRUE);
                        }
                    }
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                try {
                    if (!isEnabled() || param.thisObject == null || param.args == null || param.args.length < 4) {
                        return;
                    }
                    Object didObj = param.getObjectExtra(EXTRA_DID);
                    if (!(didObj instanceof Long)) return;
                    long did = (Long) didObj;
                    boolean fromUser = Boolean.TRUE.equals(param.getObjectExtra(EXTRA_FROM_USER));
                    PinCallerKind kind = param.getObjectExtra(EXTRA_CALLER_KIND) instanceof PinCallerKind
                            ? (PinCallerKind) param.getObjectExtra(EXTRA_CALLER_KIND)
                            : PinCallerKind.SERVER_OR_REPLAY;
                    int account = getAccountIndex(param.thisObject);

                    if (!fromUser) {
                        synchronized (LOCK) {
                            List<Long> localIds = loadLocalExtraPinsLocked(account);
                            boolean changed = localIds.remove(did);
                            if (changed) {
                                saveLocalExtraPinsLocked(account, localIds);
                            }
                            if (!localIds.isEmpty()) {
                                List<Long> cloudIds = collectCloudPinnedIds(param.thisObject, localIds);
                                if (!cloudIds.isEmpty() && !CLOUD_DIRTY_ACCOUNTS.contains(account)) {
                                    LAST_CLOUD_ORDER.put(account, cloudIds);
                                }
                                applyCanonicalOrderAndSort(param.thisObject, account, cloudIds, localIds);
                            }
                        }
                        return;
                    }

                    Object planObj = param.getObjectExtra(EXTRA_PIN_PLAN);
                    if (planObj instanceof PinActionPlan) {
                        PinActionPlan plan = (PinActionPlan) planObj;
                        List<Long> cloudIds;
                        List<Long> localIds;
                        synchronized (LOCK) {
                            localIds = loadLocalExtraPinsLocked(account);
                            cloudIds = collectCloudPinnedIds(param.thisObject, localIds);
                            if (kind == PinCallerKind.USER_BATCHED_UI) {
                                if (plan.action == RpcAction.NORMAL_RPC) {
                                    CLOUD_DIRTY_ACCOUNTS.add(account);
                                } else if (!CLOUD_DIRTY_ACCOUNTS.contains(account)
                                        && LAST_CLOUD_ORDER.get(account) == null
                                        && !cloudIds.isEmpty()) {
                                    LAST_CLOUD_ORDER.put(account, new ArrayList<>(cloudIds));
                                }
                            } else if (!cloudIds.isEmpty()) {
                                LAST_CLOUD_ORDER.put(account, new ArrayList<>(cloudIds));
                            }
                        }
                        if (!localIds.isEmpty() || !cloudIds.isEmpty()) {
                            applyCanonicalOrderAndSort(param.thisObject, account, cloudIds, localIds);
                        }
                    } else if (planObj instanceof UnpinActionPlan) {
                        UnpinActionPlan plan = (UnpinActionPlan) planObj;
                        applyCanonicalOrderAndSort(param.thisObject, account, plan.cloudIds, plan.localIds);
                        synchronized (LOCK) {
                            if (plan.action == RpcAction.REORDER_CLOUD_RPC) {
                                CLOUD_DIRTY_ACCOUNTS.add(account);
                                LAST_CLOUD_ORDER.remove(account);
                            } else if (kind == PinCallerKind.USER_BATCHED_UI && plan.action == RpcAction.NORMAL_RPC) {
                                CLOUD_DIRTY_ACCOUNTS.add(account);
                            } else if (plan.action == RpcAction.SUPPRESS_RPC) {
                                if (!CLOUD_DIRTY_ACCOUNTS.contains(account)
                                        && LAST_CLOUD_ORDER.get(account) == null
                                        && !plan.cloudIds.isEmpty()) {
                                    LAST_CLOUD_ORDER.put(account, new ArrayList<>(plan.cloudIds));
                                }
                            } else {
                                LAST_CLOUD_ORDER.put(account, new ArrayList<>(plan.cloudIds));
                            }
                        }
                        if (plan.action == RpcAction.REORDER_CLOUD_RPC && kind == PinCallerKind.USER_DIRECT) {
                            invokeReorderPinnedDialogs(param.thisObject, 0);
                        }
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                } finally {
                    IN_USER_PIN_DIALOG.remove();
                    SUPPRESS_TOGGLE_PIN_RPC.remove();
                }
            }
        });
    }

    private static void hookReorderPinnedDialogs() {
        Class<?> mcCls = getMessagesControllerClass();
        if (mcCls == null) return;
        Method target = getReorderPinnedDialogsMethod(mcCls);
        if (target == null) return;

        Class<?>[] pTypes = target.getParameterTypes();
        final int taskIdx = (pTypes.length == 3 && pTypes[1] == long.class) ? 1 : 2;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!isEnabled() || param.thisObject == null || param.args == null || param.args.length < 3) {
                    return;
                }
                int folderId = (Integer) param.args[0];
                long taskId = (Long) param.args[taskIdx];
                if (folderId != 0 || taskId != 0L) return;

                int account = getAccountIndex(param.thisObject);
                int serverLimit = getRealServerPinLimit(account);
                List<Long> visualPinnedIds = collectAllPinnedIdsInDisplayOrder(param.thisObject);

                ReorderPlan plan;
                synchronized (LOCK) {
                    boolean dirty = CLOUD_DIRTY_ACCOUNTS.remove(account);
                    List<Long> lastCloud = dirty ? null : LAST_CLOUD_ORDER.get(account);
                    plan = planReorder(visualPinnedIds, lastCloud, serverLimit);
                    saveLocalExtraPinsLocked(account, plan.newLocal);
                    if (plan.shouldSendCloudRpc || LAST_CLOUD_ORDER.get(account) == null) {
                        LAST_CLOUD_ORDER.put(account, new ArrayList<>(plan.newCloud));
                    }
                }
                param.setObjectExtra(EXTRA_REORDER_PLAN, plan);
                applyCanonicalOrderInMemory(param.thisObject, plan.newCloud, plan.newLocal);
                if (!plan.shouldSendCloudRpc) {
                    SUPPRESS_REORDER_PIN_RPC.set(Boolean.TRUE);
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                try {
                    if (param.getObjectExtra(EXTRA_REORDER_PLAN) instanceof ReorderPlan) {
                        ReorderPlan plan = (ReorderPlan) param.getObjectExtra(EXTRA_REORDER_PLAN);
                        int account = getAccountIndex(param.thisObject);
                        if (!plan.newLocal.isEmpty()) {
                            persistPinnedState(account, plan.newCloud, plan.newLocal);
                        }
                    }
                } finally {
                    SUPPRESS_REORDER_PIN_RPC.remove();
                }
            }
        });
    }

    private static void hookSortDialogs() {
        Class<?> mcCls = getMessagesControllerClass();
        if (mcCls == null) return;
        Method target = getSortDialogsMethod(mcCls);
        if (target == null) return;

        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (!isEnabled() || param.thisObject == null || Boolean.TRUE.equals(IN_INTERNAL_SORT.get())) {
                    return;
                }
                int account = getAccountIndex(param.thisObject);
                List<Long> localIds;
                synchronized (LOCK) {
                    localIds = loadLocalExtraPinsLocked(account);
                }
                if (localIds.isEmpty()) return;

                boolean listChanged = false;
                boolean needsRepair = false;
                boolean inUserPin = Boolean.TRUE.equals(IN_USER_PIN_DIALOG.get());
                Set<Long> localSet = new HashSet<>(localIds);

                for (int i = localIds.size() - 1; i >= 0; i--) {
                    long did = localIds.get(i);
                    Object d = lookupDialog(param.thisObject, did);
                    if (d == null) continue;
                    if (getDialogFolderId(d) != 0) {
                        localIds.remove(i);
                        listChanged = true;
                    } else if (!isDialogPinned(d) || getDialogPinnedNum(d) <= 0
                            || (inUserPin && getDialogPinnedNum(d) > localIds.size())) {
                        needsRepair = true;
                    }
                }

                if (listChanged) {
                    synchronized (LOCK) {
                        saveLocalExtraPinsLocked(account, localIds);
                    }
                    if (localIds.isEmpty()) return;
                    localSet = new HashSet<>(localIds);
                }

                boolean collision = !needsRepair && hasPinnedNumCollision(param.thisObject, localSet, localIds.size());
                if (collision) {
                    needsRepair = true;
                }
                if (!needsRepair) return;

                List<Long> cloudIds = collectCloudPinnedIds(param.thisObject, localIds);
                synchronized (LOCK) {
                    if (!cloudIds.isEmpty() && !CLOUD_DIRTY_ACCOUNTS.contains(account)) {
                        LAST_CLOUD_ORDER.put(account, new ArrayList<>(cloudIds));
                    }
                }
                applyCanonicalOrderInMemory(param.thisObject, cloudIds, localIds);
                if (!inUserPin) {
                    persistPinnedState(account, cloudIds, localIds);
                }
            }
        });
    }

    private static void hookDeleteDialog() {
        Class<?> mcCls = getMessagesControllerClass();
        if (mcCls == null) return;
        String delName = Obfuscate.getMethodName("MessagesController", "deleteDialog");
        if (delName == null) return;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && delName.equals(m.getName())) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length >= 2 && p[0] == long.class) {
                    HMethod.hookMethod(m, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            if (!isEnabled() || param.args == null || param.args.length == 0) return;
                            if (param.args[0] instanceof Long) {
                                int account = getAccountIndex(param.thisObject);
                                removeLocalExtraPin(account, (Long) param.args[0]);
                            }
                        }
                    });
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // MessagesStorage Hooks (putDialogsInternal, unpinAllDialogsExceptNew)
    // -------------------------------------------------------------------------

    private static void hookMessagesStorage() {
        Class<?> msCls = getMessagesStorageClass();
        if (msCls == null) return;

        // putDialogsInternal(TLRPC$messages_Dialogs, int) or (int, TLRPC$messages_Dialogs)
        String putName = Obfuscate.getMethodName("MessagesStorage", "putDialogsInternal");
        Class<?> tlDlgsCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_DIALOGS, Utils.classLoader, false);
        if (putName != null && tlDlgsCls != null) {
            Method putMethod = findTwoArgMethodMatching(msCls, putName, tlDlgsCls, int.class);
            if (putMethod != null) {
                HMethod.hookMethod(putMethod, new BaseMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        if (!isEnabled() || param.args == null || param.args.length < 2) return;
                        Object tlDialogs = tlDlgsCls.isInstance(param.args[0]) ? param.args[0] : param.args[1];
                        if (tlDialogs == null) return;
                        int account = getAccountIndex(param.thisObject);
                        restoreLocalPinsInDialogsResponse(account, tlDialogs, true);
                    }
                });
            }
        }

        // unpinAllDialogsExceptNew(ArrayList<Long>, int) or (int, ArrayList<Long>)
        String unpinName = Obfuscate.getMethodName("MessagesStorage", "unpinAllDialogsExceptNew");
        Method unpinMethod = unpinName != null
                ? findTwoArgMethodMatching(msCls, unpinName, ArrayList.class, int.class)
                : null;
        if (unpinMethod != null) {
            final int listIdx = unpinMethod.getParameterTypes()[0] == ArrayList.class ? 0 : 1;
            final int folderIdx = 1 - listIdx;
            HMethod.hookMethod(unpinMethod, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (!isEnabled() || param.args == null || param.args.length < 2) return;
                    mergeLocalPinsIntoUnpinArgs(param.thisObject, param.args, folderIdx, listIdx);
                }
            });
            return;
        }

        // Official Telegram 13.4+ R8 merges the unpin runnable into a synthetic Runnable whose
        // 3-arg <init>(MessagesStorage, ArrayList, int) is called directly by R8-inlined caller.
        Class<?> unpinRunCls = ClassLoad.getClass(ClassNames.UNPIN_DIALOGS_RUNNABLE, Utils.classLoader, false);
        if (unpinRunCls != null) {
            for (Constructor<?> ctor : unpinRunCls.getDeclaredConstructors()) {
                Class<?>[] p = ctor.getParameterTypes();
                if (p.length != 3) continue;
                int msIdx = -1, listIdx = -1, folderIdx = -1;
                for (int i = 0; i < 3; i++) {
                    if (msCls.isAssignableFrom(p[i])) msIdx = i;
                    else if (p[i] == ArrayList.class) listIdx = i;
                    else if (p[i] == int.class) folderIdx = i;
                }
                if (msIdx >= 0 && listIdx >= 0 && folderIdx >= 0) {
                    final int fMsIdx = msIdx;
                    final int fListIdx = listIdx;
                    final int fFolderIdx = folderIdx;
                    HMethod.hookConstructor(ctor, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            if (!isEnabled() || param.args == null || param.args.length < 3) return;
                            mergeLocalPinsIntoUnpinArgs(param.args[fMsIdx], param.args, fFolderIdx, fListIdx);
                        }
                    });
                }
            }
        }
    }

    private static void mergeLocalPinsIntoUnpinArgs(
            Object msgStorageObj, Object[] args, int folderIdx, int listIdx) {
        if (!(args[folderIdx] instanceof Integer) || (Integer) args[folderIdx] != 0) return;
        int account = getAccountIndex(msgStorageObj);
        List<Long> localIds;
        synchronized (LOCK) {
            localIds = loadLocalExtraPinsLocked(account);
        }
        if (localIds.isEmpty()) return;

        Object rawList = args[listIdx];
        List<Long> serverIds = rawList instanceof List<?>
                ? castLongList((List<?>) rawList)
                : Collections.emptyList();
        List<Long> merged = mergeUnpinExclusionList(serverIds, localIds);
        args[listIdx] = new ArrayList<>(merged);
    }

    // -------------------------------------------------------------------------
    // ConnectionsManager Hook
    // -------------------------------------------------------------------------

    private static void hookConnectionsManager() {
        Class<?> cmCls = ClassLoad.getClass(ClassNames.CONNECTIONS_MANAGER, Utils.classLoader, false);
        if (cmCls == null) return;

        Class<?> tlObjCls = ClassLoad.getClass(ClassNames.TL_OBJECT, Utils.classLoader, false);
        Class<?> reqDelCls = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
        if (tlObjCls == null || reqDelCls == null) return;

        // Hook the synchronous 9-arg sendRequest hub on caller's thread so SUPPRESS_* ThreadLocals
        // intercept pin/reorder RPCs before they are posted to Utilities.stageQueue.
        Method hubMethod = findSendRequestHubMethod(cmCls, tlObjCls, reqDelCls);
        if (hubMethod == null) return;
        cachedGetPinnedClass = ClassLoad.getClass(ClassNames.TL_MESSAGES_GET_PINNED_DIALOGS, Utils.classLoader, false);
        cachedGetDialogsClass = ClassLoad.getClass(ClassNames.TL_MESSAGES_GET_DIALOGS, Utils.classLoader, false);
        cachedLeaveChannelClass = ClassLoad.getClass(ClassNames.TL_CHANNELS_LEAVE_CHANNEL, Utils.classLoader, false);
        cachedDeleteHistoryClass = ClassLoad.getClass(ClassNames.TL_MESSAGES_DELETE_HISTORY, Utils.classLoader, false);
        HMethod.hookMethod(hubMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                handleOutgoingRpc(param);
            }
        });
    }

    private static Method findSendRequestHubMethod(
            Class<?> cmCls, Class<?> tlObjCls, Class<?> reqDelCls) {
        Method firstMatch = null;
        for (Method m : cmCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && m.getReturnType() == int.class && m.getParameterCount() == 9) {
                Class<?>[] p = m.getParameterTypes();
                if (p[0] == tlObjCls && p[1] == reqDelCls
                        && p[5] == int.class && p[6] == int.class
                        && p[7] == int.class && p[8] == boolean.class) {
                    m.setAccessible(true);
                    if ("sendRequest".equals(m.getName())) {
                        return m;
                    }
                    if (firstMatch == null) {
                        firstMatch = m;
                    }
                }
            }
        }
        return firstMatch;
    }

    private static void handleOutgoingRpc(BaseMethodHook.MethodHookParam param) {
        try {
            if (!isEnabled() || param.args == null || param.args.length < 2) return;
            Object req = param.args[0];
            Object origDelegate = param.args[1];
            if (req == null) return;
            int account = getAccountIndex(param.thisObject);

            // 1. Toggle dialog pin RPC
            if (ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_TOGGLE_DIALOG_PIN, "TL_messages_toggleDialogPin")) {
                if (Boolean.TRUE.equals(SUPPRESS_TOGGLE_PIN_RPC.get())) {
                    param.setResult(0);
                    invokeDelegateWithBoolTrue(origDelegate);
                }
                return;
            }

            // 2. Reorder pinned dialogs RPC (folder_id == 0)
            if (ClassLoad.isTlInstance(req, ClassNames.TL_MESSAGES_REORDER_PINNED_DIALOGS, "TL_messages_reorderPinnedDialogs")) {
                if (getIntFieldSafe(req, "folder_id") != 0) return;
                if (Boolean.TRUE.equals(SUPPRESS_REORDER_PIN_RPC.get())) {
                    param.setResult(0);
                    invokeDelegateWithBoolTrue(origDelegate);
                    return;
                }
                Object orderObj = ReflectHelper.getObjectField(req, "order");
                if (orderObj instanceof List<?>) {
                    int limit = getRealServerPinLimit(account);
                    trimListToLimit((List<?>) orderObj, limit);
                }
                return;
            }

            // 3. Get pinned dialogs RPC (folder_id == 0)
            if (cachedGetPinnedClass != null && cachedGetPinnedClass.isInstance(req) && origDelegate != null) {
                if (getIntFieldSafe(req, "folder_id") == 0) {
                    Object wrapped = wrapGetPinnedDelegate(origDelegate, account);
                    if (wrapped != null) param.args[1] = wrapped;
                }
                return;
            }

            // 4. Get dialogs RPC (folder_id == 0)
            if (cachedGetDialogsClass != null && cachedGetDialogsClass.isInstance(req) && origDelegate != null) {
                if (getIntFieldSafe(req, "folder_id") == 0) {
                    Object wrapped = wrapGetDialogsDelegate(origDelegate, account);
                    if (wrapped != null) param.args[1] = wrapped;
                }
                return;
            }

            // 5. Leave channel / delete history cleanup
            if (cachedLeaveChannelClass != null && cachedLeaveChannelClass.isInstance(req)) {
                Object channelObj = ReflectHelper.getObjectField(req, "channel");
                long chId = getLongFieldSafe(channelObj, "channel_id");
                if (chId > 0L) removeLocalExtraPin(account, -chId);
                return;
            }

            if (cachedDeleteHistoryClass != null && cachedDeleteHistoryClass.isInstance(req)) {
                Object peerObj = ReflectHelper.getObjectField(req, "peer");
                long did = extractPeerDialogId(peerObj);
                if (did != 0L) removeLocalExtraPin(account, did);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static Object wrapGetPinnedDelegate(Object origDelegate, int account) {
        Class<?> peerDialogsCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_PEER_DIALOGS, Utils.classLoader, false);
        return createDelegateProxy(origDelegate, (response, error) -> {
            if (response != null && isEnabled() && peerDialogsCls != null && peerDialogsCls.isInstance(response)) {
                Object dlgsObj = ReflectHelper.getObjectField(response, "dialogs");
                if (dlgsObj instanceof List<?>) {
                    List<Long> serverCloudIds = extractNonFolderDialogIds((List<?>) dlgsObj);
                    synchronized (LOCK) {
                        LAST_CLOUD_ORDER.put(account, serverCloudIds);
                        List<Long> curLocal = loadLocalExtraPinsLocked(account);
                        List<Long> reconciled = reconcileRemoteCloudPins(serverCloudIds, curLocal);
                        if (!reconciled.equals(curLocal)) {
                            saveLocalExtraPinsLocked(account, reconciled);
                        }
                    }
                }
            }
        });
    }

    private static Object wrapGetDialogsDelegate(Object origDelegate, int account) {
        Class<?> tlDlgsCls = ClassLoad.getClass(ClassNames.TL_MESSAGES_DIALOGS, Utils.classLoader, false);
        return createDelegateProxy(origDelegate, (response, error) -> {
            if (response != null && isEnabled() && tlDlgsCls != null && tlDlgsCls.isInstance(response)) {
                restoreLocalPinsInDialogsResponse(account, response, false);
            }
        });
    }

    private interface DelegateInterceptor {
        void onResponse(Object response, Object error);
    }

    private static Object createDelegateProxy(Object origDelegate, DelegateInterceptor interceptor) {
        if (origDelegate == null || interceptor == null) return null;
        Class<?> delegateIface = ClassLoad.getClass(ClassNames.REQUEST_DELEGATE, Utils.classLoader, false);
        if (delegateIface == null || !delegateIface.isInterface() || !delegateIface.isInstance(origDelegate)) {
            return null;
        }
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
                        try {
                            interceptor.onResponse(args[0], args[1]);
                        } catch (Throwable t) {
                            Logger.e(t);
                        }
                    }
                    return method.invoke(origDelegate, args);
                });
    }

    private static void invokeDelegateWithBoolTrue(Object origDelegate) {
        if (origDelegate == null) return;
        try {
            Class<?> boolTrueCls = ClassLoad.getClass(ClassNames.TL_BOOL_TRUE, Utils.classLoader, false);
            if (boolTrueCls == null) return;
            Object resp = boolTrueCls.getDeclaredConstructor().newInstance();
            String runName = Obfuscate.getMethodName("RequestDelegate", "run");
            for (Method m : origDelegate.getClass().getMethods()) {
                if ((runName == null || runName.equals(m.getName())) && m.getParameterCount() == 2) {
                    m.invoke(origDelegate, resp, null);
                    return;
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    // -------------------------------------------------------------------------
    // Dialog / Storage Reconciliation & Helpers
    // -------------------------------------------------------------------------

    private static void restoreLocalPinsInDialogsResponse(
            int account, Object tlDialogs, boolean fromStoragePut) {
        Object listObj = ReflectHelper.getObjectField(tlDialogs, "dialogs");
        if (!(listObj instanceof List<?>)) return;
        List<?> dialogs = (List<?>) listObj;
        if (dialogs.isEmpty()) return;

        List<Long> localIds;
        synchronized (LOCK) {
            localIds = loadLocalExtraPinsLocked(account);
            if (localIds.isEmpty()) return;

            boolean changed = false;
            Set<Long> localSet = new HashSet<>(localIds);
            for (Object d : dialogs) {
                if (d == null || isFolderDialog(d)) continue;
                long did = extractDialogId(d);
                if (did == 0L) continue;
                if (localSet.contains(did)) {
                    if (getDialogFolderId(d) != 0) {
                        if (localIds.remove(did)) changed = true;
                    } else if (!fromStoragePut && isDialogPinned(d)) {
                        // Server returned this chat as genuinely pinned
                        if (localIds.remove(did)) changed = true;
                    }
                }
            }
            if (changed) {
                saveLocalExtraPinsLocked(account, localIds);
            }
            if (localIds.isEmpty()) return;
        }

        Map<Long, Integer> canonical = computeCanonicalPinnedNums(Collections.emptyList(), localIds);
        for (Object d : dialogs) {
            if (d == null || isFolderDialog(d) || getDialogFolderId(d) != 0) continue;
            long did = extractDialogId(d);
            Integer pNum = canonical.get(did);
            if (pNum != null) {
                setDialogPinnedState(d, true, pNum);
            }
        }
    }

    private static void applyCanonicalOrderAndSort(
            Object mc, int account, List<Long> cloudIds, List<Long> localIds) {
        boolean changed = applyCanonicalOrderInMemory(mc, cloudIds, localIds);
        boolean needSort = changed || !isPinnedPrefixSorted(mc, cloudIds, localIds);
        if (needSort) {
            invokeSortDialogs(mc);
        }
        persistPinnedState(account, cloudIds, localIds);
        if (changed) {
            postDialogsNeedReload(account);
        }
    }

    private static boolean isPinnedPrefixSorted(
            Object mc, List<Long> cloudIds, List<Long> localIds) {
        List<Long> expected = copyDeduplicated(cloudIds);
        for (Long id : copyDeduplicated(localIds)) {
            if (!expected.contains(id)) {
                expected.add(id);
            }
        }
        List<?> dialogs = getFolderZeroDialogs(mc);
        if (dialogs == null) return false;
        int limit = expected.size() + 1;
        List<Long> ids = new ArrayList<>(limit);
        List<Boolean> pinnedFlags = new ArrayList<>(limit);
        for (Object d : dialogs) {
            if (d == null || isFolderDialog(d)) continue;
            long did = extractDialogId(d);
            if (did == 0L || isEncryptedDialog(did)) continue;
            ids.add(did);
            pinnedFlags.add(isDialogPinned(d));
            if (ids.size() >= limit) break;
        }
        return isPinnedOrderClean(ids, pinnedFlags, expected);
    }

    private static boolean applyCanonicalOrderInMemory(
            Object mc, List<Long> cloudIds, List<Long> localIds) {
        boolean changed = false;
        Map<Long, Integer> map = computeCanonicalPinnedNums(cloudIds, localIds);
        for (Map.Entry<Long, Integer> e : map.entrySet()) {
            Object d = lookupDialog(mc, e.getKey());
            if (d != null && getDialogFolderId(d) == 0) {
                int targetNum = e.getValue();
                if (!isDialogPinned(d) || getDialogPinnedNum(d) != targetNum) {
                    setDialogPinnedState(d, true, targetNum);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static void postDialogsNeedReload(int account) {
        try {
            int notifId = getDialogsNeedReloadId();
            if (notifId < 0) return;
            Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATION_CENTER, Utils.classLoader, false);
            if (ncCls == null) return;
            String getInst = Obfuscate.getMethodName("NotificationCenter", "getInstance");
            if (ReflectHelper.findMethodExactIfExists(ncCls, getInst, int.class) == null) return;
            Object instance = ReflectHelper.callStaticMethod(ncCls, getInst, account);
            if (instance == null) return;
            String postName = Obfuscate.getMethodName("NotificationCenter", "postNotificationName");
            Method postMethod = postName != null
                    ? ReflectHelper.findMethodExactIfExists(ncCls, postName, int.class, Object[].class)
                    : null;
            boolean reversed = false;
            if (postMethod == null && postName != null) {
                postMethod = ReflectHelper.findMethodExactIfExists(ncCls, postName, Object[].class, int.class);
                if (postMethod != null) {
                    reversed = true;
                }
            }
            if (postMethod == null && !"postNotificationName".equals(postName)) {
                postMethod = ReflectHelper.findMethodExactIfExists(ncCls, "postNotificationName", int.class, Object[].class);
            }
            if (postMethod == null) return;
            postMethod.setAccessible(true);
            if (reversed) {
                postMethod.invoke(instance, (Object) new Object[0], notifId);
            } else {
                postMethod.invoke(instance, notifId, (Object) new Object[0]);
            }
        } catch (Throwable ignored) {}
    }

    private static int getDialogsNeedReloadId() {
        if (cachedDialogsNeedReloadId == Integer.MIN_VALUE) {
            try {
                Class<?> ncCls = ClassLoad.getClass(ClassNames.NOTIFICATION_CENTER, Utils.classLoader, false);
                String fName = Obfuscate.getFieldName("NotificationCenter", "dialogsNeedReload");
                if (ncCls != null && ReflectHelper.findFieldIfExists(ncCls, fName) != null) {
                    cachedDialogsNeedReloadId = ReflectHelper.getStaticIntField(ncCls, fName);
                } else {
                    cachedDialogsNeedReloadId = -1;
                }
            } catch (Throwable ignored) {
                cachedDialogsNeedReloadId = -1;
            }
        }
        return cachedDialogsNeedReloadId;
    }

    private static void persistPinnedState(int account, List<Long> cloudIds, List<Long> localIds) {
        Map<Long, Integer> map = computeCanonicalPinnedNums(cloudIds, localIds);
        if (map.isEmpty()) return;
        ArrayList<Long> dids = new ArrayList<>(map.size());
        ArrayList<Integer> nums = new ArrayList<>(map.size());
        for (Map.Entry<Long, Integer> e : map.entrySet()) {
            dids.add(e.getKey());
            nums.add(e.getValue());
        }
        try {
            MessagesStorage msWrap = MessagesStorage.getInstance(account);
            Object rawMs = getRawStorageObject(msWrap);
            if (rawMs != null) {
                Method setPinnedM = getSetDialogsPinnedMethod(rawMs.getClass());
                if (setPinnedM != null) {
                    setPinnedM.invoke(rawMs, dids, nums);
                    return;
                }
            }
            // Official Telegram 13.4+ R8 inlines MessagesStorage.setDialogsPinned into a synthetic
            // merged Runnable, so update the dialogs table directly on MessagesStorage's queue.
            if (msWrap == null) return;
            DispatchQueue q = msWrap.getStorageQueue();
            Runnable task = () -> {
                SQLitePreparedStatement stmt = null;
                try {
                    SQLiteDatabase db = msWrap.getDatabase();
                    if (db == null) return;
                    stmt = db.executeFast("UPDATE dialogs SET pinned = ? WHERE did = ?");
                    if (stmt == null) return;
                    for (int i = 0; i < dids.size(); i++) {
                        stmt.requery();
                        stmt.bindInteger(1, nums.get(i));
                        stmt.bindLong(2, dids.get(i));
                        stmt.step();
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                } finally {
                    if (stmt != null) {
                        try { stmt.dispose(); } catch (Throwable ignored) {}
                    }
                }
            };
            if (q != null) {
                q.postRunnable(task);
            } else {
                task.run();
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isCalledFromMessagesController(Class<?> mcCls, String pinMethodName) {
        if (mcCls == null || pinMethodName == null) return false;
        String mcName = mcCls.getName();
        String selfName = LocalPinnedChats.class.getName();
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        int checked = 0;
        for (StackTraceElement ste : stack) {
            if (ste == null) continue;
            String clsName = ste.getClassName();
            if (clsName.startsWith(selfName)
                    || "dalvik.system.VMStack".equals(clsName)
                    || "java.lang.Thread".equals(clsName)
                    || clsName.startsWith("de.robv.android.xposed")
                    || clsName.startsWith("io.github.libxposed")
                    || clsName.startsWith("LSPHooker_")) {
                continue;
            }
            if (mcName.equals(clsName) && pinMethodName.equals(ste.getMethodName())) {
                continue;
            }
            if (mcName.equals(clsName)) {
                return true;
            }
            if (++checked >= 12) {
                break;
            }
        }
        return false;
    }

    private static boolean hasPinnedNumCollision(Object mc, Set<Long> localSet, int localCount) {
        List<?> dialogs = getFolderZeroDialogsOrDict(mc);
        if (dialogs == null || localCount <= 0) return false;
        List<Integer> cloudPinnedNums = new ArrayList<>();
        for (Object d : dialogs) {
            if (d == null || isFolderDialog(d) || !isDialogPinned(d)) continue;
            long did = extractDialogId(d);
            if (did == 0L || isEncryptedDialog(did) || localSet.contains(did)) continue;
            cloudPinnedNums.add(getDialogPinnedNum(d));
        }
        return detectPinnedNumCollision(cloudPinnedNums, localCount);
    }

    private static List<Long> collectCloudPinnedIds(Object mc, List<Long> localIds) {
        Set<Long> localSet = new HashSet<>(localIds);
        List<Long> all = collectAllPinnedIdsInDisplayOrder(mc);
        List<Long> cloud = new ArrayList<>();
        for (Long id : all) {
            if (!localSet.contains(id)) {
                cloud.add(id);
            }
        }
        return cloud;
    }

    private static List<Long> collectAllPinnedIdsInDisplayOrder(Object mc) {
        List<?> dialogs = getFolderZeroDialogsOrDict(mc);
        if (dialogs == null || dialogs.isEmpty()) return new ArrayList<>();
        List<Object> pinned = new ArrayList<>();
        for (Object d : dialogs) {
            if (d == null || isFolderDialog(d)) continue;
            if (!isDialogPinned(d)) continue;
            long did = extractDialogId(d);
            if (did == 0L || isEncryptedDialog(did)) continue;
            pinned.add(d);
        }
        pinned.sort((a, b) -> Integer.compare(getDialogPinnedNum(b), getDialogPinnedNum(a)));
        List<Long> ids = new ArrayList<>(pinned.size());
        for (Object d : pinned) {
            long did = extractDialogId(d);
            if (did != 0L && !ids.contains(did)) ids.add(did);
        }
        return ids;
    }

    private static List<?> getFolderZeroDialogsOrDict(Object mc) {
        List<?> dialogs = getFolderZeroDialogs(mc);
        if (dialogs != null && !dialogs.isEmpty()) {
            return dialogs;
        }
        try {
            Object dict = getDialogsDict(mc);
            if (dict == null) return dialogs;
            Method sizeM = getLsaSizeMethod(dict.getClass());
            Method valAtM = getLsaValueAtMethod(dict.getClass());
            if (sizeM == null || valAtM == null) return dialogs;
            int size = (Integer) sizeM.invoke(dict);
            if (size <= 0) return dialogs;
            List<Object> out = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                Object d = valAtM.invoke(dict, i);
                if (d != null && getDialogFolderId(d) == 0) {
                    out.add(d);
                }
            }
            return out;
        } catch (Throwable ignored) {}
        return dialogs;
    }

    private static Object getDialogsDict(Object mc) {
        if (mc == null) return null;
        try {
            String dictField = Obfuscate.getFieldName("MessagesController", "dialogs_dict");
            Field f = ReflectHelper.findFieldIfExists(mc.getClass(), dictField);
            return f != null ? f.get(mc) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<?> getFolderZeroDialogs(Object mc) {
        try {
            Method m = getGetDialogsMethod(mc.getClass());
            if (m == null) return null;
            Object res = m.invoke(mc, 0);
            return res instanceof List<?> ? (List<?>) res : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void invokeSortDialogs(Object mc) {
        try {
            Method m = getSortDialogsMethod(mc.getClass());
            if (m == null) return;
            Object emptyChats = null;
            try {
                Class<?> lsaCls = ClassLoad.getClass(ClassNames.LONG_SPARES_ARRAY, Utils.classLoader, false);
                if (lsaCls != null) {
                    emptyChats = lsaCls.getDeclaredConstructor().newInstance();
                }
            } catch (Throwable ignored) {}
            IN_INTERNAL_SORT.set(Boolean.TRUE);
            m.invoke(mc, new Object[]{emptyChats});
        } catch (Throwable t) {
            Logger.e(t);
        } finally {
            IN_INTERNAL_SORT.remove();
        }
    }

    private static void invokeReorderPinnedDialogs(Object mc, int folderId) {
        try {
            Method m = getReorderPinnedDialogsMethod(mc.getClass());
            if (m == null) return;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && p[1] == long.class) {
                m.invoke(mc, folderId, 0L, null);
            } else if (p.length == 3) {
                m.invoke(mc, folderId, null, 0L);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static Object lookupDialog(Object mc, long did) {
        try {
            Object dict = getDialogsDict(mc);
            if (dict == null) return null;
            Method getM = getLsaGetMethod(dict.getClass());
            return getM != null ? getM.invoke(dict, did) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static List<Long> extractNonFolderDialogIds(List<?> dialogs) {
        List<Long> ids = new ArrayList<>(dialogs.size());
        for (Object d : dialogs) {
            if (d == null || isFolderDialog(d)) continue;
            long did = extractDialogId(d);
            if (did != 0L && !isEncryptedDialog(did) && !ids.contains(did)) {
                ids.add(did);
            }
        }
        return ids;
    }

    private static boolean isFolderDialog(Object d) {
        if (!dialogFolderClassResolved) {
            cachedDialogFolderClass = ClassLoad.getClass(ClassNames.TLRPC_TL_DIALOG_FOLDER, Utils.classLoader, false);
            dialogFolderClassResolved = true;
        }
        return cachedDialogFolderClass != null && cachedDialogFolderClass.isInstance(d);
    }

    private static long extractDialogId(Object dialog) {
        long did = getLongFieldSafe(dialog, "id");
        if (did != 0L) return did;
        Object peer = ReflectHelper.getObjectField(dialog, "peer");
        return extractPeerDialogId(peer);
    }

    private static long extractPeerDialogId(Object peer) {
        if (peer == null) return 0L;
        long uid = getLongFieldSafe(peer, "user_id");
        if (uid != 0L) return uid;
        long cid = getLongFieldSafe(peer, "chat_id");
        if (cid != 0L) return -cid;
        long chId = getLongFieldSafe(peer, "channel_id");
        return chId != 0L ? -chId : 0L;
    }

    private static int getDialogFolderId(Object d) {
        return getIntFieldSafe(d, "folder_id");
    }

    private static boolean isDialogPinned(Object d) {
        if (d == null) return false;
        try {
            Field f = ReflectHelper.findFieldIfExists(d.getClass(), "pinned");
            return f != null && f.getBoolean(d);
        } catch (Throwable ignored) {}
        return false;
    }

    private static int getDialogPinnedNum(Object d) {
        return getIntFieldSafe(d, "pinnedNum");
    }

    private static void setDialogPinnedState(Object d, boolean pinned, int pinnedNum) {
        if (d == null) return;
        try {
            Class<?> cls = d.getClass();
            Field pinnedF = ReflectHelper.findFieldIfExists(cls, "pinned");
            if (pinnedF != null) {
                pinnedF.setBoolean(d, pinned);
            }
            Field pinnedNumF = ReflectHelper.findFieldIfExists(cls, "pinnedNum");
            if (pinnedNumF != null) {
                pinnedNumF.setInt(d, pinnedNum);
            }
        } catch (Throwable ignored) {}
    }

    private static int getRealServerPinLimit(int account) {
        try {
            TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
            Object rawUser = user != null ? user.getUser() : null;
            if (rawUser != null && ReflectHelper.findFieldIfExists(rawUser.getClass(), "premium") != null) {
                if (ReflectHelper.getBooleanField(rawUser, "premium")) {
                    return PREMIUM_SERVER_PIN_LIMIT;
                }
            }
        } catch (Throwable ignored) {}
        return DEFAULT_SERVER_PIN_LIMIT;
    }

    private static int getAccountIndex(Object baseController) {
        return getIntFieldSafe(baseController, "currentAccount");
    }

    public static List<Long> getLocalPinnedDialogIds(int account) {
        synchronized (LOCK) {
            return loadLocalExtraPinsLocked(account);
        }
    }

    public static void setLocalPinnedDialogIds(int account, List<Long> ids) {
        synchronized (LOCK) {
            saveLocalExtraPinsLocked(account, copyDeduplicated(ids));
        }
    }

    private static List<Long> loadLocalExtraPinsLocked(int account) {
        if (!ConfigPreferences.isInitialized()) return new ArrayList<>();
        return parseDialogIdList(ConfigPreferences.getString(PREF_KEY_PREFIX + account));
    }

    private static void saveLocalExtraPinsLocked(int account, List<Long> ids) {
        if (!ConfigPreferences.isInitialized()) return;
        String serialized = serializeDialogIdList(ids);
        if (serialized.isEmpty()) {
            ConfigPreferences.remove(PREF_KEY_PREFIX + account);
        } else {
            ConfigPreferences.putString(PREF_KEY_PREFIX + account, serialized);
        }
    }

    private static void removeLocalExtraPin(int account, long did) {
        if (did == 0L) return;
        synchronized (LOCK) {
            List<Long> ids = loadLocalExtraPinsLocked(account);
            if (ids.remove(did)) {
                saveLocalExtraPinsLocked(account, ids);
            }
        }
    }

    private static List<Long> castLongList(List<?> raw) {
        List<Long> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof Long) out.add((Long) item);
        }
        return out;
    }

    private static int getIntFieldSafe(Object obj, String field) {
        if (obj == null) return 0;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), field);
            if (f != null) {
                return f.getInt(obj);
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static long getLongFieldSafe(Object obj, String field) {
        if (obj == null) return 0L;
        try {
            Field f = ReflectHelper.findFieldIfExists(obj.getClass(), field);
            if (f != null) {
                return f.getLong(obj);
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static Object getRawStorageObject(MessagesStorage wrapper) {
        if (wrapper == null) return null;
        try {
            Field f = MessagesStorage.class.getDeclaredField("messagesStorage");
            f.setAccessible(true);
            return f.get(wrapper);
        } catch (Throwable t) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Method Lookup Helpers
    // -------------------------------------------------------------------------

    private static Class<?> getMessagesControllerClass() {
        if (cachedMsgCtrlClass == null) {
            cachedMsgCtrlClass = ClassLoad.getClass(ClassNames.MESSAGES_CONTROLLER, Utils.classLoader, false);
        }
        return cachedMsgCtrlClass;
    }

    private static Class<?> getMessagesStorageClass() {
        if (cachedMsgStorageClass == null) {
            cachedMsgStorageClass = ClassLoad.getClass(ClassNames.MESSAGES_STORAGE, Utils.classLoader, false);
        }
        return cachedMsgStorageClass;
    }

    private static Method findZeroArgIntMethod(Class<?> cls, String name) {
        for (Method m : cls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && m.getName().equals(name)
                    && m.getParameterCount() == 0 && m.getReturnType() == int.class) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Method findPinDialogMethod(Class<?> mcCls, String name) {
        if (name == null) return null;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && name.equals(m.getName())
                    && m.getReturnType() == boolean.class) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 4 && p[0] == long.class && p[1] == boolean.class && p[3] == long.class) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Method getReorderPinnedDialogsMethod(Class<?> mcCls) {
        if (cachedReorderMethod != null) return cachedReorderMethod;
        String name = Obfuscate.getMethodName("MessagesController", "reorderPinnedDialogs");
        if (name == null) return null;
        for (Method m : mcCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && name.equals(m.getName())
                    && m.getReturnType() == void.class) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 3 && p[0] == int.class
                        && ((p[1] == ArrayList.class && p[2] == long.class)
                        || (p[1] == long.class && p[2] == ArrayList.class))) {
                    m.setAccessible(true);
                    cachedReorderMethod = m;
                    return m;
                }
            }
        }
        return null;
    }

    private static Method getSortDialogsMethod(Class<?> mcCls) {
        if (cachedSortDialogsMethod != null) return cachedSortDialogsMethod;
        String name = Obfuscate.getMethodName("MessagesController", "sortDialogs");
        Class<?> lsaCls = ClassLoad.getClass(ClassNames.LONG_SPARES_ARRAY, Utils.classLoader, false);
        if (name == null || lsaCls == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(mcCls, name, lsaCls);
        if (m != null) {
            m.setAccessible(true);
            cachedSortDialogsMethod = m;
        }
        return m;
    }

    private static Method getGetDialogsMethod(Class<?> mcCls) {
        if (cachedGetDialogsMethod != null) return cachedGetDialogsMethod;
        String name = Obfuscate.getMethodName("MessagesController", "getDialogs");
        if (name == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(mcCls, name, int.class);
        if (m != null && ArrayList.class.isAssignableFrom(m.getReturnType())) {
            m.setAccessible(true);
            cachedGetDialogsMethod = m;
            return m;
        }
        return null;
    }

    private static Method getLsaGetMethod(Class<?> lsaCls) {
        if (cachedLsaGetMethod != null) return cachedLsaGetMethod;
        String name = Obfuscate.getMethodName("LongSparseArray", "get");
        if (name != null) {
            Method m = ReflectHelper.findMethodExactIfExists(lsaCls, name, long.class);
            if (m != null) {
                m.setAccessible(true);
                cachedLsaGetMethod = m;
                return m;
            }
        }
        for (Method m : lsaCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == Object.class
                    && m.getParameterCount() == 1 && m.getParameterTypes()[0] == long.class) {
                m.setAccessible(true);
                cachedLsaGetMethod = m;
                return m;
            }
        }
        return null;
    }

    private static Method getLsaSizeMethod(Class<?> lsaCls) {
        if (cachedLsaSizeMethod != null) return cachedLsaSizeMethod;
        Method exact = ReflectHelper.findMethodExactIfExists(lsaCls, "size");
        if (exact != null && exact.getReturnType() == int.class) {
            exact.setAccessible(true);
            cachedLsaSizeMethod = exact;
            return exact;
        }
        for (Method m : lsaCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == int.class
                    && m.getParameterCount() == 0 && !"hashCode".equals(m.getName())) {
                m.setAccessible(true);
                cachedLsaSizeMethod = m;
                return m;
            }
        }
        return null;
    }

    private static Method getLsaValueAtMethod(Class<?> lsaCls) {
        if (cachedLsaValueAtMethod != null) return cachedLsaValueAtMethod;
        Method exact = ReflectHelper.findMethodExactIfExists(lsaCls, "valueAt", int.class);
        if (exact != null && exact.getReturnType() == Object.class) {
            exact.setAccessible(true);
            cachedLsaValueAtMethod = exact;
            return exact;
        }
        for (Method m : lsaCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == Object.class
                    && m.getParameterCount() == 1 && m.getParameterTypes()[0] == int.class) {
                m.setAccessible(true);
                cachedLsaValueAtMethod = m;
                return m;
            }
        }
        return null;
    }

    private static Method getSetDialogsPinnedMethod(Class<?> msCls) {
        if (cachedSetDialogsPinnedMethod != null) return cachedSetDialogsPinnedMethod;
        String name = Obfuscate.getMethodName("MessagesStorage", "setDialogsPinned");
        if (name == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(msCls, name, ArrayList.class, ArrayList.class);
        if (m != null) {
            m.setAccessible(true);
            cachedSetDialogsPinnedMethod = m;
        }
        return m;
    }

    private static Method findTwoArgMethodMatching(
            Class<?> cls, String name, Class<?> typeA, Class<?> typeB) {
        for (Method m : cls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) && name.equals(m.getName())
                    && m.getReturnType() == void.class && m.getParameterCount() == 2) {
                Class<?>[] p = m.getParameterTypes();
                if ((p[0] == typeA && p[1] == typeB) || (p[0] == typeB && p[1] == typeA)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }
}
