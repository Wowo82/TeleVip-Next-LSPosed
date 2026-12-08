package com.magiii.televipnext.features.ghostMode;

import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.features.otherFeatures.ShowProfileIdDc;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;
import com.magiii.televipnext.xposed.XposedCompat;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hides or spoilers the signed-in user's own phone number across SettingsActivity
 * and ProfileActivity (updateRowsIds / TextDetailCell) without mutating TLRPC$User#phone.
 */
public class HidePhone {

    public static final int MODE_OFF = 0;
    public static final int MODE_HIDE = 1;
    public static final int MODE_SPOILER = 2;

    /** Returns true when {@code view} carries a phone spoiler managed by TeleVip's HidePhone feature. */
    public static boolean isSpoilerView(View view) {
        return view instanceof TextView && SpoilerRenderer.isModifiedByHidePhone((TextView) view);
    }

    private static final String BULLET_SEP = " \u2022 ";
    private static final String EXTRA_RESTORE_CG_HIDE = "tv_restore_cg_hide";
    private static final String EXTRA_FALLBACK_BLUR = "tv_fallback_blur";

    private static final class MainHandlerHolder {
        static final Handler INSTANCE = new Handler(Looper.getMainLooper());
    }

    private static volatile boolean loaded;

    private static final Map<Object, WeakReference<Object>> SETTINGS_ACTIVITIES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Boolean> PROFILE_ACTIVITIES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ConcurrentHashMap<Class<?>, Optional<Field>> TEXT_DETAIL_TEXT_VIEW_FIELDS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Field> SETTINGS_SUBTITLE_FALLBACK_FIELDS =
            new ConcurrentHashMap<>();

    private static volatile Method profileUpdateRowsMethod;
    private static volatile Field profilePhoneRowField;
    private static volatile Field profileRowCountField;
    private static volatile Field profileListAdapterField;
    private static volatile Field[] profileRowFields = new Field[0];
    private static volatile Field settingsNativeHidePhoneField;
    private static volatile boolean settingsNativeHidePhoneSearched;

    public static int getMode() {
        if (ConfigManager.hidePhone == null || ConfigManager.hidePhone.isNativeBuiltIn()) {
            return MODE_OFF;
        }
        return ConfigManager.hidePhone.getIntValue();
    }

    public static void init() {
        if (!loaded) {
            synchronized (HidePhone.class) {
                if (!loaded) {
                    loaded = true;
                    hookSettingsHeader();
                    hookProfilePhoneRow();
                    hookProfilePhoneCell();
                }
            }
        }
        refreshAll();
    }

    public static void refreshAll() {
        boolean hasSettings;
        synchronized (SETTINGS_ACTIVITIES) {
            hasSettings = !SETTINGS_ACTIVITIES.isEmpty();
        }
        boolean hasProfiles;
        synchronized (PROFILE_ACTIVITIES) {
            hasProfiles = !PROFILE_ACTIVITIES.isEmpty();
        }
        if (!hasSettings && !hasProfiles) {
            return;
        }

        MainHandlerHolder.INSTANCE.post(() -> {
            List<Object> settingsActivities;
            List<Object> settingsUsers;
            synchronized (SETTINGS_ACTIVITIES) {
                settingsActivities = new ArrayList<>(SETTINGS_ACTIVITIES.size());
                settingsUsers = new ArrayList<>(SETTINGS_ACTIVITIES.size());
                for (Map.Entry<Object, WeakReference<Object>> entry : SETTINGS_ACTIVITIES.entrySet()) {
                    Object sa = entry.getKey();
                    if (sa == null) continue;
                    WeakReference<Object> userRef = entry.getValue();
                    Object user = userRef != null ? userRef.get() : null;
                    settingsActivities.add(sa);
                    settingsUsers.add(user);
                }
            }

            for (int i = 0; i < settingsActivities.size(); i++) {
                Object sa = settingsActivities.get(i);
                Object user = settingsUsers.get(i);
                try {
                    String m0 = Obfuscate.getMethodName("SettingsActivity", "setInfo0");
                    if (!TextUtils.isEmpty(m0) && ReflectHelper.findMethodExactIfExists(sa.getClass(), m0) != null) {
                        ReflectHelper.callMethod(sa, m0);
                    } else if (user != null) {
                        String m1 = Obfuscate.getMethodName("SettingsActivity", "setInfo");
                        Class<?> userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
                        if (!TextUtils.isEmpty(m1) && userCls != null
                                && ReflectHelper.findMethodExactIfExists(sa.getClass(), m1, userCls) != null) {
                            ReflectHelper.callMethod(sa, m1, user);
                        }
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }

            Method updateRows = profileUpdateRowsMethod;
            if (updateRows != null) {
                List<Object> profileSnapshot;
                synchronized (PROFILE_ACTIVITIES) {
                    profileSnapshot = new ArrayList<>(PROFILE_ACTIVITIES.keySet());
                }
                for (Object pa : profileSnapshot) {
                    if (pa == null) continue;
                    try {
                        updateRows.invoke(pa);
                        Field adapterField = profileListAdapterField;
                        if (adapterField != null) {
                            notifyAdapterDataSetChanged(adapterField.get(pa));
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            }
        });
    }

    private static void notifyAdapterDataSetChanged(Object adapter) {
        if (adapter == null) return;
        try {
            String mapped = Obfuscate.getMethodName("RecyclerView$Adapter", "notifyDataSetChanged");
            Method m = !TextUtils.isEmpty(mapped)
                    ? ReflectHelper.findMethodInHierarchy(adapter.getClass(), mapped, false)
                    : null;
            if (m == null && !"notifyDataSetChanged".equals(mapped)) {
                m = ReflectHelper.findMethodInHierarchy(adapter.getClass(), "notifyDataSetChanged", false);
            }
            if (m != null) {
                m.invoke(adapter);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void hookSettingsHeader() {
        try {
            Class<?> settingsCls = ClassLoad.getClass(ClassNames.SETTINGS_ACTIVITY, Utils.classLoader, false);
            Class<?> userCls = ClassLoad.getClass(ClassNames.TLRPC_USER, Utils.classLoader, false);
            String setInfoName = Obfuscate.getMethodName("SettingsActivity", "setInfo");
            if (settingsCls == null || userCls == null || TextUtils.isEmpty(setInfoName)) {
                return;
            }
            if (ReflectHelper.findMethodExactIfExists(settingsCls, setInfoName, userCls) == null) {
                return;
            }
            HMethod.hookMethod(settingsCls, setInfoName, userCls, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (param.thisObject == null || getMode() == MODE_OFF) {
                        return;
                    }
                    Field cgHideField = resolveSettingsNativeHidePhoneField(param.thisObject.getClass());
                    if (cgHideField == null) return;
                    try {
                        if (cgHideField.getBoolean(param.thisObject)) {
                            cgHideField.setBoolean(param.thisObject, false);
                            param.setObjectExtra(EXTRA_RESTORE_CG_HIDE, cgHideField);
                        }
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    Object restoreExtra = param.getObjectExtra(EXTRA_RESTORE_CG_HIDE);
                    try {
                        if (param.hasThrowable() || param.thisObject == null
                                || param.args == null || param.args.length == 0) {
                            return;
                        }
                        Object user = param.args[0];
                        SETTINGS_ACTIVITIES.put(param.thisObject, new WeakReference<>(user));
                        applySettingsHeader(param.thisObject, user);
                    } catch (Throwable t) {
                        Logger.e(t);
                    } finally {
                        if (restoreExtra instanceof Field && param.thisObject != null) {
                            try {
                                ((Field) restoreExtra).setBoolean(param.thisObject, true);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            });
            hookSettingsLifecycle(settingsCls);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void hookSettingsLifecycle(Class<?> settingsCls) {
        Class<?> baseFragmentCls = ClassLoad.getClass(ClassNames.BASE_FRAGMENT, Utils.classLoader, false);
        hookSettingsLifecycleMethod(settingsCls, baseFragmentCls, Obfuscate.getMethodName("BaseFragment", "onResume"));
        String onPauseName = Obfuscate.getMethodName("BaseFragment", "onPause");
        hookSettingsLifecycleMethod(settingsCls, baseFragmentCls,
                !TextUtils.isEmpty(onPauseName) ? onPauseName : "onPause");
    }

    private static void hookSettingsLifecycleMethod(
            Class<?> settingsCls, Class<?> baseFragmentCls, String methodName) {
        if (TextUtils.isEmpty(methodName)) return;
        Method m = ReflectHelper.findMethodExactIfExists(settingsCls, methodName);
        if (m != null) {
            HMethod.hookMethod(m, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    recoverSettingsSpoiler(param.thisObject);
                }
            });
            return;
        }
        if (baseFragmentCls == null) return;
        Method bm = ReflectHelper.findMethodExactIfExists(baseFragmentCls, methodName);
        if (bm != null) {
            HMethod.hookMethod(bm, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (settingsCls.isInstance(param.thisObject)) {
                        recoverSettingsSpoiler(param.thisObject);
                    }
                }
            });
        }
    }

    private static void recoverSettingsSpoiler(Object settingsActivity) {
        if (settingsActivity == null || getMode() != MODE_SPOILER) {
            return;
        }
        Field subtitleField = resolveSettingsSubtitleField(settingsActivity.getClass());
        TextView subtitleView = readSettingsSubtitleView(settingsActivity, subtitleField);
        if (subtitleView != null && SpoilerRenderer.isModifiedByHidePhone(subtitleView)) {
            SpoilerRenderer.recoverSpoilerView(subtitleView);
            return;
        }
        Field fallbackField = SETTINGS_SUBTITLE_FALLBACK_FIELDS.get(settingsActivity.getClass());
        if (fallbackField != null && !fallbackField.equals(subtitleField)) {
            TextView fallbackView = readSettingsSubtitleView(settingsActivity, fallbackField);
            if (fallbackView != null) {
                SpoilerRenderer.recoverSpoilerView(fallbackView);
                return;
            }
        }
        if (subtitleView != null) {
            SpoilerRenderer.recoverSpoilerView(subtitleView);
        }
    }

    private static Field resolveSettingsSubtitleField(Class<?> cls) {
        Field mapped = findFieldWithFallback(cls, "SettingsActivity", "subtitleView", "subtitleView");
        if (mapped != null && TextView.class.isAssignableFrom(mapped.getType())) {
            return mapped;
        }
        return cls != null ? SETTINGS_SUBTITLE_FALLBACK_FIELDS.get(cls) : null;
    }

    static final class SettingsSubtitleParts {
        final String phonePart;
        final String restPart;
        final String suffixOnly;

        SettingsSubtitleParts(String phonePart, String restPart, String suffixOnly) {
            this.phonePart = phonePart;
            this.restPart = restPart;
            this.suffixOnly = suffixOnly;
        }
    }

    static SettingsSubtitleParts parseSettingsSubtitle(String raw) {
        String safe = raw != null ? raw : "";
        int sepIdx = safe.indexOf(BULLET_SEP);
        String phonePart = sepIdx >= 0 ? safe.substring(0, sepIdx) : safe;
        String restPart = sepIdx >= 0 ? safe.substring(sepIdx) : "";
        String suffixOnly = sepIdx >= 0 ? safe.substring(sepIdx + BULLET_SEP.length()) : "";
        return new SettingsSubtitleParts(phonePart, restPart, suffixOnly);
    }

    interface FieldTextMatcher {
        boolean matches(Field field, Object value);
    }

    static Field findMatchingInstanceField(
            Object owner, Class<?> requiredType, Field skipField, FieldTextMatcher matcher) {
        if (owner == null || requiredType == null || matcher == null) {
            return null;
        }
        for (Class<?> cur = owner.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!requiredType.isAssignableFrom(f.getType())) continue;
                if (skipField != null && f.equals(skipField)) continue;
                try {
                    f.setAccessible(true);
                    Object val = f.get(owner);
                    if (val != null && matcher.matches(f, val)) {
                        return f;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static Field findSettingsSubtitleFallbackField(
            Object settingsActivity, Field skipField, Object user, boolean matchModifiedOnly) {
        Field cached = SETTINGS_SUBTITLE_FALLBACK_FIELDS.get(settingsActivity.getClass());
        if (cached != null && !cached.equals(skipField)) {
            TextView tv = readSettingsSubtitleView(settingsActivity, cached);
            if (tv != null) {
                if (SpoilerRenderer.isModifiedByHidePhone(tv)) {
                    return cached;
                }
                if (!matchModifiedOnly) {
                    CharSequence cs = tv.getText();
                    SettingsSubtitleParts parts = parseSettingsSubtitle(cs != null ? cs.toString() : "");
                    if (AccountPhoneMatcher.isPhoneForUser(parts.phonePart, user)) {
                        return cached;
                    }
                }
            }
        }
        Field found = findMatchingInstanceField(settingsActivity, TextView.class, skipField, (f, val) -> {
            TextView tv = (TextView) val;
            if (SpoilerRenderer.isModifiedByHidePhone(tv)) {
                return true;
            }
            if (matchModifiedOnly) {
                return false;
            }
            CharSequence cs = tv.getText();
            if (cs == null || cs.length() == 0) {
                return false;
            }
            SettingsSubtitleParts parts = parseSettingsSubtitle(cs.toString());
            return AccountPhoneMatcher.isPhoneForUser(parts.phonePart, user);
        });
        if (found != null) {
            SETTINGS_SUBTITLE_FALLBACK_FIELDS.put(settingsActivity.getClass(), found);
        }
        return found;
    }

    private static TextView readSettingsSubtitleView(Object settingsActivity, Field subtitleField) {
        if (settingsActivity == null || subtitleField == null) {
            return null;
        }
        try {
            Object viewObj = subtitleField.get(settingsActivity);
            return viewObj instanceof TextView ? (TextView) viewObj : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field resolveSettingsNativeHidePhoneField(Class<?> cls) {
        if (!settingsNativeHidePhoneSearched) {
            Field found = ReflectHelper.findFieldIfExists(cls, "hidePhoneNumber");
            if (found != null && found.getType() == boolean.class) {
                settingsNativeHidePhoneField = found;
            }
            settingsNativeHidePhoneSearched = true;
        }
        return settingsNativeHidePhoneField;
    }

    private static void hookProfilePhoneRow() {
        try {
            Class<?> profileCls = ClassLoad.getClass(ClassNames.PROFILE_ACTIVITY, Utils.classLoader, false);
            if (profileCls == null) return;

            String updRowsName = Obfuscate.getMethodName("ProfileActivity", "updateRowsIds");
            String rowFieldsStr = Obfuscate.getFieldName("ProfileActivity", "rowFields");

            Method updRowsMethod = ReflectHelper.findMethodExactIfExists(profileCls, updRowsName);
            Field phoneField = findFieldWithFallback(profileCls, "ProfileActivity", "phoneRow", "phoneRow");
            Field rowCountFld = findFieldWithFallback(profileCls, "ProfileActivity", "rowCount", "rowCount");
            Field listAdapterFld = findFieldWithFallback(profileCls, "ProfileActivity", "listAdapter", "listAdapter");

            List<Field> resolvedRows = new ArrayList<>();
            if (!TextUtils.isEmpty(rowFieldsStr) && !"rowFields".equals(rowFieldsStr)) {
                for (String name : rowFieldsStr.split(",")) {
                    String trimmed = name.trim();
                    if (trimmed.isEmpty()) continue;
                    Field rf = ReflectHelper.findFieldIfExists(profileCls, trimmed);
                    if (rf != null && rf.getType() == int.class) {
                        resolvedRows.add(rf);
                    }
                }
            }
            if (resolvedRows.isEmpty()) {
                Collections.addAll(resolvedRows, ShowProfileIdDc.resolveUnobfuscatedProfileRowFields(profileCls));
            }

            if (updRowsMethod == null || phoneField == null || rowCountFld == null || resolvedRows.isEmpty()) {
                return;
            }
            if (phoneField.getType() != int.class || rowCountFld.getType() != int.class) {
                return;
            }

            profileUpdateRowsMethod = updRowsMethod;
            profilePhoneRowField = phoneField;
            profileRowCountField = rowCountFld;
            profileListAdapterField = listAdapterFld;
            profileRowFields = resolvedRows.toArray(new Field[0]);

            HMethod.hookMethod(updRowsMethod, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    onAfterProfileUpdateRowsIds(param.thisObject);
                }
            });
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void onAfterProfileUpdateRowsIds(Object profileObj) {
        if (profileObj == null) return;
        PROFILE_ACTIVITIES.put(profileObj, Boolean.TRUE);
        if (getMode() != MODE_HIDE) return;
        if (!AccountPhoneMatcher.isOwnProfile(profileObj)) return;

        try {
            int removedPos = profilePhoneRowField.getInt(profileObj);
            int rc = profileRowCountField.getInt(profileObj);
            if (removedPos < 0 || removedPos >= rc) return;

            profilePhoneRowField.setInt(profileObj, -1);
            for (Field f : profileRowFields) {
                if (f.equals(profilePhoneRowField)) continue;
                int val = f.getInt(profileObj);
                if (val > removedPos) {
                    f.setInt(profileObj, val - 1);
                }
            }
            profileRowCountField.setInt(profileObj, rc - 1);
            ShowProfileIdDc.onRowRemoved(profileObj, removedPos);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static void hookProfilePhoneCell() {
        try {
            Class<?> tdcCls = ClassLoad.getClass(ClassNames.TEXT_DETAIL_CELL, Utils.classLoader, false);
            String setTextName = Obfuscate.getMethodName("TextDetailCell", "setTextAndValue");
            if (tdcCls == null || TextUtils.isEmpty(setTextName)) {
                return;
            }
            BaseMethodHook hook = new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    int mode = getMode();
                    if (mode == MODE_OFF) return;
                    if (param.args == null || param.args.length < 3 || !(param.args[0] instanceof CharSequence)) {
                        return;
                    }
                    CharSequence text = (CharSequence) param.args[0];
                    if (!AccountPhoneMatcher.isCurrentUserPhone(text)) {
                        return;
                    }
                    if (mode == MODE_HIDE) {
                        param.args[0] = "";
                        return;
                    }
                    if (SpoilerRenderer.hasSpoilerSpan(text)) {
                        return;
                    }
                    TextView tv = findTextDetailTextView(param.thisObject);
                    Object spoilerSpan = SpoilerRenderer.isSpoilersTextView(tv)
                            ? SpoilerRenderer.createTelegramSpoilerSpan()
                            : null;
                    if (spoilerSpan != null) {
                        SpannableString sp = new SpannableString(text);
                        sp.setSpan(spoilerSpan, 0, sp.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        param.args[0] = sp;
                    } else {
                        param.setObjectExtra(EXTRA_FALLBACK_BLUR, Boolean.TRUE);
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    try {
                        if (param.thisObject == null) return;
                        boolean needFallbackBlur = Boolean.TRUE.equals(param.getObjectExtra(EXTRA_FALLBACK_BLUR));
                        if (!needFallbackBlur && !SpoilerRenderer.hasAnyFallbackBlurApplied()) {
                            return;
                        }
                        TextView tv = findTextDetailTextView(param.thisObject);
                        if (tv == null) return;
                        if (needFallbackBlur) {
                            CharSequence current = tv.getText();
                            if (!TextUtils.isEmpty(current)) {
                                SpoilerRenderer.applyFallbackBlur(tv, current.toString(), "");
                            }
                        } else if (SpoilerRenderer.hasActiveFallbackBlur(tv)) {
                            SpoilerRenderer.clearFallbackBlur(tv);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            };
            int hooked = 0;
            for (Method m : tdcCls.getDeclaredMethods()) {
                if (!isProfileSetTextMethod(m)) continue;
                try {
                    XposedCompat.hookMethod(m, hook);
                    hooked++;
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
            if (hooked == 0) {
                try {
                    XposedCompat.hookAllMethods(tdcCls, setTextName, hook);
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static boolean isProfileSetTextMethod(Method m) {
        if (m.isBridge() || m.isSynthetic()
                || Modifier.isStatic(m.getModifiers())
                || m.getReturnType() != void.class) {
            return false;
        }
        Class<?>[] params = m.getParameterTypes();
        if (params.length == 3) {
            if (params[0] != CharSequence.class) return false;
            return (params[1] == CharSequence.class && params[2] == boolean.class)
                    || (params[1] == String.class && params[2] == String.class);
        }
        if (params.length == 4) {
            return params[0] == CharSequence.class
                    && params[1] == CharSequence.class
                    && params[2] == CharSequence.class
                    && params[3] == boolean.class;
        }
        return false;
    }

    private static void applySettingsHeader(Object settingsActivity, Object user) {
        Field subtitleField = resolveSettingsSubtitleField(settingsActivity.getClass());
        TextView subtitleView = readSettingsSubtitleView(settingsActivity, subtitleField);

        int mode = getMode();
        if (mode == MODE_OFF) {
            if (subtitleView == null || !SpoilerRenderer.isModifiedByHidePhone(subtitleView)) {
                Field fallbackField = findSettingsSubtitleFallbackField(settingsActivity, subtitleField, user, true);
                if (fallbackField == null) {
                    return;
                }
                subtitleField = fallbackField;
                subtitleView = readSettingsSubtitleView(settingsActivity, subtitleField);
                if (subtitleView == null || !SpoilerRenderer.isModifiedByHidePhone(subtitleView)) {
                    return;
                }
            }
            CharSequence rawCs = subtitleView.getText();
            String raw = rawCs != null ? rawCs.toString() : "";
            TextView restored = SpoilerRenderer.clearAllAndRestoreIfSwapped(
                    settingsActivity, subtitleField, subtitleView, raw);
            restored.setVisibility(TextUtils.isEmpty(raw) ? View.GONE : View.VISIBLE);
            return;
        }

        String raw = "";
        SettingsSubtitleParts parts = null;
        boolean hasPhonePart = false;
        if (subtitleView != null) {
            CharSequence rawCs = subtitleView.getText();
            raw = rawCs != null ? rawCs.toString() : "";
            parts = parseSettingsSubtitle(raw);
            hasPhonePart = AccountPhoneMatcher.isPhoneForUser(parts.phonePart, user);
        }

        if (!hasPhonePart && (subtitleView == null || !SpoilerRenderer.isModifiedByHidePhone(subtitleView))) {
            Field fallbackField = findSettingsSubtitleFallbackField(settingsActivity, subtitleField, user, false);
            if (fallbackField != null) {
                TextView fallbackView = readSettingsSubtitleView(settingsActivity, fallbackField);
                if (fallbackView != null) {
                    subtitleField = fallbackField;
                    subtitleView = fallbackView;
                    CharSequence fbCs = subtitleView.getText();
                    raw = fbCs != null ? fbCs.toString() : "";
                    parts = parseSettingsSubtitle(raw);
                    hasPhonePart = AccountPhoneMatcher.isPhoneForUser(parts.phonePart, user);
                }
            }
        }

        if (subtitleView == null) return;
        if (!hasPhonePart) {
            if (!SpoilerRenderer.isModifiedByHidePhone(subtitleView)) {
                return;
            }
            TextView restored = SpoilerRenderer.clearAllAndRestoreIfSwapped(
                    settingsActivity, subtitleField, subtitleView, raw);
            restored.setVisibility(TextUtils.isEmpty(raw) ? View.GONE : View.VISIBLE);
            return;
        }

        if (mode == MODE_HIDE) {
            TextView target = SpoilerRenderer.clearAllAndRestoreIfSwapped(
                    settingsActivity, subtitleField, subtitleView, null);
            SpoilerRenderer.markModifiedByHidePhone(target);
            if (!parts.suffixOnly.isEmpty()) {
                target.setText(parts.suffixOnly);
                target.setVisibility(View.VISIBLE);
            } else {
                target.setText("");
                target.setVisibility(View.GONE);
            }
            return;
        }

        // MODE_SPOILER
        SpoilerRenderer.applySpoilerOrBlurToView(
                settingsActivity, subtitleField, subtitleView, parts.phonePart, parts.restPart);
    }

    private static TextView findTextDetailTextView(Object container) {
        if (container == null) return null;
        Field field = resolveTextDetailTextViewField(container.getClass());
        if (field == null) return null;
        try {
            Object v = field.get(container);
            return v instanceof TextView ? (TextView) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field resolveTextDetailTextViewField(Class<?> cls) {
        if (cls == null) return null;
        Optional<Field> cached = TEXT_DETAIL_TEXT_VIEW_FIELDS.get(cls);
        if (cached != null) {
            return cached.orElse(null);
        }
        Field resolved = findTextDetailTextViewFieldUncached(cls);
        TEXT_DETAIL_TEXT_VIEW_FIELDS.putIfAbsent(cls, Optional.ofNullable(resolved));
        return resolved;
    }

    private static Field findTextDetailTextViewFieldUncached(Class<?> cls) {
        Field mapped = findFieldWithFallback(cls, "TextDetailCell", "textView", "textView");
        if (mapped != null && TextView.class.isAssignableFrom(mapped.getType())) {
            return mapped;
        }
        Class<?> spoilersCls = SpoilerRenderer.getSpoilersTextViewClass();
        if (spoilersCls != null) {
            for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
                for (Field cand : cur.getDeclaredFields()) {
                    if (Modifier.isStatic(cand.getModifiers())) continue;
                    if (spoilersCls.isAssignableFrom(cand.getType())) {
                        cand.setAccessible(true);
                        return cand;
                    }
                }
            }
        }
        Field valueTextViewField = findFieldWithFallback(cls, "TextDetailCell", "valueTextView", "valueTextView");
        Field fallback = null;
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field cand : cur.getDeclaredFields()) {
                if (Modifier.isStatic(cand.getModifiers())) continue;
                if (!TextView.class.isAssignableFrom(cand.getType())) continue;
                cand.setAccessible(true);
                if (valueTextViewField != null && cand.equals(valueTextViewField)) {
                    continue;
                }
                if ("valueTextView".equals(cand.getName())) {
                    continue;
                }
                if (fallback == null) {
                    fallback = cand;
                }
            }
        }
        return fallback;
    }

    static Field findFieldWithFallback(Class<?> cls, String mapClass, String mapKey, String fallbackName) {
        if (cls == null) return null;
        String mapped = Obfuscate.getFieldName(mapClass, mapKey);
        Field f = ReflectHelper.findFieldIfExists(cls, mapped);
        if (f == null && fallbackName != null && !fallbackName.equals(mapped)) {
            f = ReflectHelper.findFieldIfExists(cls, fallbackName);
        }
        return f;
    }
}
