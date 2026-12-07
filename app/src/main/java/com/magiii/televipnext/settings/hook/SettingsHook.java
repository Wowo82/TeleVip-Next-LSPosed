package com.magiii.televipnext.settings.hook;


import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Drawable.GhostDrawable;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.settings.controller.SettingsController;
import com.magiii.televipnext.settings.ui.ChristmasDecor;
import com.magiii.televipnext.settings.ui.ChristmasTheme;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.Adapters.DrawerLayoutAdapter;
import com.magiii.televipnext.virtuals.SettingsIconResolver;
import com.magiii.televipnext.virtuals.messenger.LocaleController;
import com.magiii.televipnext.virtuals.ui.Components.UItem;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.magiii.televipnext.xposed.XposedCompat;
import com.magiii.televipnext.xposed.ReflectHelper;

public class SettingsHook {

    static final int MAX_BUILTIN_VIEW_TYPE = 1000;
    private static final int TELEVIP_ITEM_ID = 8353847;
    private static final String TAG_CHRISTMAS_TRAIL = "televip_xmas_trail";

    private Constructor<?> itemConstructor;

    public void newSettings(Class<?> SettingsActivityClass, Class<?> SettingsActivity$SettingCell$FactoryClass, SettingsController settingsController){
        try {

            GhostDrawable ghostDrawable = new GhostDrawable();

            // Hook Factory#bindView directly and pass transparent icon resource so R8-inlined SettingCell#set
            // can never crash with Resources.NotFoundException (works across Telegram 13.4+ & all clients with SettingCell$Factory).
            String bindName = Obfuscate.getMethodName("SettingsActivity$SettingCell$Factory", "bindView");
            List<Method> factoryBindMethods = findFactoryBindViewMethods(SettingsActivity$SettingCell$FactoryClass, bindName);
            if (!factoryBindMethods.isEmpty() && XposedCompat.getBackend() != null) {
                BaseMethodHook bindHook = new BaseMethodHook() {
                    @Override
                    protected void afterMethod(MethodHookParam param) {
                        if (param.args != null && param.args.length >= 2
                                && param.args[0] instanceof View && param.args[1] != null) {
                            UItem uItem = new UItem(param.args[1]);
                            boolean isTeleVip = uItem.getID() == TELEVIP_ITEM_ID;
                            if (isTeleVip) {
                                ImageView iconView = findSettingCellIconView(param.args[0]);
                                if (iconView != null) {
                                    iconView.setImageDrawable(ghostDrawable);
                                }
                            }
                            syncFestiveEntryDecor(param.args[0], isTeleVip);
                        }
                    }
                };
                try {
                    for (Method bindMethod : factoryBindMethods) {
                        XposedCompat.hookMethod(bindMethod, bindHook);
                    }
                } catch (Throwable t) {
                    Logger.e(t);
                }
            }

            final Class<?> UItemClass = ClassLoad.getClass(ClassNames.UITEM);

            final String ofName = Obfuscate.getMethodName("SettingsActivity$SettingCell$Factory", "of");
            Class<?> fillTargetClass = ReflectHelper.findClassIfExists(
                    Obfuscate.getClassName("org.telegram.ui.SettingsActivity$FillItemsLambda"), Utils.classLoader);
            if (fillTargetClass == null) {
                fillTargetClass = SettingsActivityClass;
            }
            XposedCompat.hookAllMethods(fillTargetClass, Obfuscate.getMethodName("SettingsActivity", "fillItems"),
                    new BaseMethodHook() {
                        @Override
                        @SuppressWarnings("unchecked")
                        protected void afterMethod(final MethodHookParam param) {
                            ArrayList<Object> arrayList = null;
                            Object adapter = null;
                            for (Object arg : param.args) {
                                if (arg instanceof ArrayList && arrayList == null) {
                                    arrayList = (ArrayList<Object>) arg;
                                } else if (arg != null && !SettingsActivityClass.isInstance(arg) && adapter == null) {
                                    adapter = arg;
                                }
                            }
                            if (arrayList != null) {
                                boolean christmas = ChristmasTheme.isActive();
                                int color1 = christmas ? 0xFF22A06B : 0xFFF46F6F;
                                int color2 = christmas ? 0xFF13734E : 0xFFDF5555;

                                Object uItem = null;
                                try {
                                    String entryTitle = formatEntryTitle("TeleVip Next", LocaleController.isRTL());
                                    int iconArg = android.R.color.transparent;
                                    Method m6 = ReflectHelper.findMethodExactIfExists(SettingsActivity$SettingCell$FactoryClass, ofName,
                                            int.class, int.class, int.class, int.class, CharSequence.class, CharSequence.class);
                                    if (m6 != null) {
                                        uItem = m6.invoke(null, TELEVIP_ITEM_ID, color1, color2, iconArg,
                                                entryTitle, null);
                                    } else {
                                        for (Method fm : SettingsActivity$SettingCell$FactoryClass.getDeclaredMethods()) {
                                            Class<?>[] pt = fm.getParameterTypes();
                                            if (Modifier.isStatic(fm.getModifiers()) && fm.getName().equals(ofName) && pt.length == 7
                                                    && pt[0] == int.class && pt[1] == int.class
                                                    && pt[2] == int.class && pt[3] == int.class
                                                    && pt[4] == CharSequence.class && pt[5] == CharSequence.class) {
                                                fm.setAccessible(true);
                                                Object arg6 = pt[6] == boolean.class ? Boolean.FALSE
                                                        : (pt[6] == int.class ? Integer.valueOf(0) : null);
                                                uItem = fm.invoke(null, TELEVIP_ITEM_ID, color1, color2, iconArg,
                                                        entryTitle, null, arg6);
                                                break;
                                            }
                                        }
                                    }
                                } catch (Throwable t) {
                                    Logger.e(t);
                                }
                                if (uItem == null) return;

                                for (Object existing : arrayList) {
                                    if (existing != null && UItemClass != null && UItemClass.isInstance(existing)) {
                                        if (new UItem(existing).getID() == 8353847) return;
                                    }
                                }

                                int targetIdx = -1;
                                for (int i = 0; i < arrayList.size(); i++) {
                                    Object rawElem = arrayList.get(i);
                                    if (rawElem == null || (UItemClass != null && !UItemClass.isInstance(rawElem))) continue;
                                    UItem item = new UItem(rawElem);
                                    if (item.getText() != null && item.getSubtext() != null) {
                                        targetIdx = i;
                                        break;
                                    }
                                }
                                if (targetIdx < 0) {
                                    for (int i = 0; i < arrayList.size(); i++) {
                                        Object rawElem = arrayList.get(i);
                                        if (rawElem == null || (UItemClass != null && !UItemClass.isInstance(rawElem))) continue;
                                        UItem item = new UItem(rawElem);
                                        if (item.getText() != null) {
                                            targetIdx = i;
                                            break;
                                        }
                                    }
                                }
                                if (targetIdx < 0) return;

                                int insertPos = snapToCardStart(arrayList, UItemClass, adapter, targetIdx);
                                arrayList.add(insertPos, uItem);
                                Object shadowItem = createShadowItem(arrayList, UItemClass, insertPos);
                                int insertedCount = 1;
                                if (shadowItem != null) {
                                    arrayList.add(insertPos + 1, shadowItem);
                                    insertedCount = 2;
                                }
                                adjustAdapterSections(adapter, insertPos, insertedCount);
                            }
                        }
                    });

            String onClickName = Obfuscate.getMethodName("SettingsActivity", "onClick");
            Class<?> clickTargetClass = ReflectHelper.findClassIfExists(
                    Obfuscate.getClassName("org.telegram.ui.SettingsActivity$OnClickLambda"), Utils.classLoader);
            if (clickTargetClass == null) {
                clickTargetClass = SettingsActivityClass;
            }
            XposedCompat.hookAllMethods(
                    clickTargetClass,
                    onClickName, new BaseMethodHook() {
                        @Override
                        protected void afterMethod(final MethodHookParam param) {
                            if (param.args == null || param.args.length < 1 || param.args.length > 5) return;
                            Object rawItem = null;
                            for (Object arg : param.args) {
                                if (arg != null && UItemClass != null && UItemClass.isInstance(arg)) {
                                    rawItem = arg;
                                    break;
                                }
                            }
                            if (rawItem != null) {
                                UItem uItem = new UItem(rawItem);
                                if (uItem.getID() == 8353847) {
                                    Logger.w("SettingsHook: opening TeleVip Settings via " + param.method.getName());
                                    settingsController.openView();
                                }
                            }
                        }
                    });
        } catch (Throwable t){
            Logger.e(t);
        }
    }

    private static List<Method> findFactoryBindViewMethods(Class<?> factoryClass, String bindMethodName) {
        List<Method> matches = new ArrayList<>();
        if (factoryClass == null || bindMethodName == null || bindMethodName.isEmpty()) {
            return matches;
        }
        try {
            for (Method m : factoryClass.getDeclaredMethods()) {
                int mods = m.getModifiers();
                if (Modifier.isStatic(mods) || Modifier.isAbstract(mods)) continue;
                if (!bindMethodName.equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (m.getReturnType() == void.class && pt.length >= 2
                        && View.class.isAssignableFrom(pt[0])) {
                    matches.add(m);
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
            matches.clear();
        }
        return matches;
    }

    private static String formatEntryTitle(String title, boolean telegramRtl) {
        if (!telegramRtl || title == null || title.isEmpty()) return title;
        return "\u200F\u2066" + title + "\u2069";
    }

    private static Object createShadowItem(ArrayList<Object> arrayList, Class<?> uItemClass, int insertPos) {
        if (uItemClass == null) return null;
        String idFieldName = Obfuscate.getFieldName("UItem", "id");
        try {
            Method asShadow = ReflectHelper.findMethodExactIfExists(uItemClass, "asShadow", CharSequence.class);
            if (asShadow != null && Modifier.isStatic(asShadow.getModifiers())) {
                asShadow.setAccessible(true);
                Object shadow = asShadow.invoke(null, (CharSequence) null);
                if (shadow != null) {
                    setShadowId(uItemClass, shadow, idFieldName);
                    return shadow;
                }
            }
        } catch (Throwable ignored) {}

        try {
            Field viewTypeField = findViewTypeField(uItemClass, idFieldName);
            if (viewTypeField == null) return null;

            Integer shadowViewType = findShadowViewType(arrayList, uItemClass, viewTypeField, insertPos);
            if (shadowViewType == null) return null;

            Object shadow;
            try {
                Constructor<?> ctor2 = uItemClass.getDeclaredConstructor(int.class, boolean.class);
                ctor2.setAccessible(true);
                shadow = ctor2.newInstance(shadowViewType, false);
            } catch (NoSuchMethodException e) {
                Constructor<?> ctor1 = uItemClass.getDeclaredConstructor(int.class);
                ctor1.setAccessible(true);
                shadow = ctor1.newInstance(shadowViewType);
            }
            if (shadow != null) {
                setShadowId(uItemClass, shadow, idFieldName);
            }
            return shadow;
        } catch (Throwable t) {
            Logger.e(t);
            return null;
        }
    }

    private static Field findViewTypeField(Class<?> uItemClass, String idFieldName) {
        Field firstNonStaticInt = null;
        for (Class<?> c = uItemClass.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
                f.setAccessible(true);
                if (Modifier.isFinal(f.getModifiers())) {
                    return f;
                }
                if (firstNonStaticInt == null) {
                    firstNonStaticInt = f;
                }
            }
        }
        if (firstNonStaticInt != null) return firstNonStaticInt;

        for (Field f : uItemClass.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
            if (idFieldName != null && idFieldName.equals(f.getName())) continue;
            f.setAccessible(true);
            if (Modifier.isFinal(f.getModifiers())) {
                return f;
            }
            if (firstNonStaticInt == null) {
                firstNonStaticInt = f;
            }
        }
        return firstNonStaticInt;
    }

    private static Integer findShadowViewType(
            ArrayList<Object> arrayList, Class<?> uItemClass, Field viewTypeField, int insertPos) {
        if (arrayList == null) return null;
        Integer precedingViewType = null;
        if (insertPos > 0 && insertPos - 1 < arrayList.size()) {
            Object rawPrev = arrayList.get(insertPos - 1);
            if (rawPrev != null && uItemClass.isInstance(rawPrev)) {
                try {
                    UItem prev = new UItem(rawPrev);
                    if (prev.getText() == null && prev.getSubtext() == null && prev.getID() == 0) {
                        int vt = viewTypeField.getInt(rawPrev);
                        if (vt > 0 && vt < MAX_BUILTIN_VIEW_TYPE) {
                            precedingViewType = vt;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }

        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < arrayList.size(); i++) {
            if (i == insertPos) continue;
            Object raw = arrayList.get(i);
            if (raw == null || !uItemClass.isInstance(raw)) continue;
            UItem item = new UItem(raw);
            if (item.getText() == null && item.getSubtext() == null) {
                try {
                    candidates.add(viewTypeField.getInt(raw));
                } catch (Throwable ignored) {}
            }
        }
        return pickShadowViewType(candidates, precedingViewType);
    }

    static Integer pickShadowViewType(List<Integer> candidateViewTypes, Integer precedingViewType) {
        if (candidateViewTypes == null) return null;
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (Integer vt : candidateViewTypes) {
            if (vt == null || vt <= 0 || vt >= MAX_BUILTIN_VIEW_TYPE) continue;
            Integer prev = counts.get(vt);
            counts.put(vt, prev == null ? 1 : prev + 1);
        }
        if (counts.isEmpty()) return null;

        boolean validPreceding = precedingViewType != null
                && precedingViewType > 0
                && precedingViewType < MAX_BUILTIN_VIEW_TYPE;
        Integer bestVt = null;
        int bestCount = 0;
        for (Map.Entry<Integer, Integer> entry : counts.entrySet()) {
            int vt = entry.getKey();
            int count = entry.getValue();
            if (bestVt == null || count > bestCount) {
                bestVt = vt;
                bestCount = count;
            } else if (count == bestCount) {
                boolean vtIsPreceding = validPreceding && vt == precedingViewType;
                boolean bestIsPreceding = validPreceding && bestVt.equals(precedingViewType);
                if (vtIsPreceding && !bestIsPreceding) {
                    bestVt = vt;
                } else if (!bestIsPreceding && vt < bestVt) {
                    bestVt = vt;
                }
            }
        }
        return bestVt;
    }

    private static final class SectionListInfo {
        final ArrayList<Object> list;
        final Class<?> secClass;
        final Field startField;
        final Field endField;

        SectionListInfo(ArrayList<Object> list, Class<?> secClass, Field startField, Field endField) {
            this.list = list;
            this.secClass = secClass;
            this.startField = startField;
            this.endField = endField;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<SectionListInfo> findSectionLists(Object adapter) {
        List<SectionListInfo> result = new ArrayList<>();
        if (adapter == null) return result;
        try {
            for (Class<?> c = adapter.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    if (!ArrayList.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    Object val = f.get(adapter);
                    if (!(val instanceof ArrayList<?>)) continue;
                    ArrayList<?> rawList = (ArrayList<?>) val;
                    if (rawList.isEmpty()) continue;

                    Object sample = null;
                    for (Object elem : rawList) {
                        if (elem != null) {
                            sample = elem;
                            break;
                        }
                    }
                    if (sample == null) continue;
                    Class<?> secClass = sample.getClass();
                    if (secClass.getSuperclass() != Object.class) continue;

                    List<Field> intFields = new ArrayList<>(2);
                    boolean hasOtherFields = false;
                    for (Field sf : secClass.getDeclaredFields()) {
                        if (Modifier.isStatic(sf.getModifiers())) continue;
                        if (sf.getType() == int.class) {
                            sf.setAccessible(true);
                            intFields.add(sf);
                        } else {
                            hasOtherFields = true;
                            break;
                        }
                    }
                    if (!hasOtherFields && intFields.size() == 2) {
                        Field[] ordered = orderSectionFields(intFields.get(0), intFields.get(1), rawList, secClass);
                        result.add(new SectionListInfo((ArrayList<Object>) rawList, secClass, ordered[0], ordered[1]));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /**
     * Resolves {@code (startField, endField)} on {@code UniversalAdapter$Section} reliably across
     * both unobfuscated builds (where DEX alphabetical order places {@code "end"} before {@code "start"})
     * and R8-obfuscated builds (via live invariant {@code start <= end} or open trailing {@code end == -1}).
     */
    private static Field[] orderSectionFields(Field f0, Field f1, List<?> rawList, Class<?> secClass) {
        String n0 = f0.getName();
        String n1 = f1.getName();
        if ("start".equals(n0) || "end".equals(n1)) {
            return new Field[]{f0, f1};
        }
        if ("start".equals(n1) || "end".equals(n0)) {
            return new Field[]{f1, f0};
        }
        int f0IsStartVotes = 0;
        int f1IsStartVotes = 0;
        for (Object elem : rawList) {
            if (elem == null || !secClass.isInstance(elem)) continue;
            try {
                int v0 = f0.getInt(elem);
                int v1 = f1.getInt(elem);
                if (v0 >= 0 && v1 == -1) {
                    f0IsStartVotes += 2;
                } else if (v1 >= 0 && v0 == -1) {
                    f1IsStartVotes += 2;
                } else if (v0 >= 0 && v1 >= 0 && v0 != v1) {
                    if (v0 < v1) f0IsStartVotes++;
                    else f1IsStartVotes++;
                }
            } catch (Throwable ignored) {}
        }
        return f1IsStartVotes > f0IsStartVotes ? new Field[]{f1, f0} : new Field[]{f0, f1};
    }

    private static int snapToCardStart(
            ArrayList<Object> arrayList, Class<?> uItemClass, Object adapter, int targetIdx) {
        int insertPos = targetIdx;
        try {
            for (SectionListInfo info : findSectionLists(adapter)) {
                for (Object sec : info.list) {
                    if (sec == null || !info.secClass.isInstance(sec)) continue;
                    int start = info.startField.getInt(sec);
                    int end = info.endField.getInt(sec);
                    if (start >= 0 && start <= insertPos && (end < 0 || insertPos <= end)) {
                        insertPos = Math.min(insertPos, start);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        while (insertPos > 0) {
            Object prevRaw = arrayList.get(insertPos - 1);
            if (prevRaw == null || (uItemClass != null && !uItemClass.isInstance(prevRaw))) {
                break;
            }
            UItem prev = new UItem(prevRaw);
            if (prev.getText() == null && prev.getSubtext() == null) {
                break;
            }
            insertPos--;
        }
        return insertPos;
    }

    private static void adjustAdapterSections(Object adapter, int insertPos, int insertedCount) {
        if (adapter == null || insertedCount <= 0) return;
        try {
            for (SectionListInfo info : findSectionLists(adapter)) {
                boolean hasSectionStartingAtInsertPos = false;
                int newSecIdx = -1;
                for (int i = 0; i < info.list.size(); i++) {
                    Object sec = info.list.get(i);
                    if (sec == null || !info.secClass.isInstance(sec)) continue;
                    int oldStart = info.startField.getInt(sec);
                    int oldEnd = info.endField.getInt(sec);
                    if (oldStart == insertPos && !hasSectionStartingAtInsertPos) {
                        hasSectionStartingAtInsertPos = true;
                        newSecIdx = i;
                    }
                    if (oldStart >= insertPos) {
                        info.startField.setInt(sec, oldStart + insertedCount);
                        if (oldEnd >= 0) {
                            info.endField.setInt(sec, oldEnd + insertedCount);
                        }
                    } else if (oldEnd >= insertPos) {
                        info.endField.setInt(sec, oldEnd + insertedCount);
                    }
                }
                if (hasSectionStartingAtInsertPos && newSecIdx >= 0) {
                    Constructor<?> ctor = info.secClass.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    Object newSec = ctor.newInstance();
                    info.startField.setInt(newSec, insertPos);
                    info.endField.setInt(newSec, insertPos);
                    info.list.add(newSecIdx, newSec);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void setShadowId(Class<?> uItemClass, Object shadow, String idFieldName) {
        if (shadow == null || idFieldName == null) return;
        try {
            Field idField = ReflectHelper.findFieldIfExists(uItemClass, idFieldName);
            if (idField != null) {
                idField.setAccessible(true);
                idField.setInt(shadow, 8353848);
            }
        } catch (Throwable ignored) {}
    }

    private static void syncFestiveEntryDecor(Object cellObj, boolean isTeleVipRow) {
        if (!(cellObj instanceof ViewGroup)) return;
        try {
            ViewGroup cell = (ViewGroup) cellObj;
            View existing = cell.findViewWithTag(TAG_CHRISTMAS_TRAIL);
            boolean show = isTeleVipRow && ChristmasTheme.isActive();
            if (!show) {
                if (existing != null) {
                    existing.setVisibility(View.GONE);
                }
                return;
            }
            if (existing != null) {
                if (existing instanceof ChristmasDecor.SettingsTrailDecorView) {
                    ((ChristmasDecor.SettingsTrailDecorView) existing).setLightTheme(Theme.isLight());
                }
                existing.setVisibility(View.VISIBLE);
                existing.bringToFront();
                existing.invalidate();
                return;
            }
            float d = cell.getResources().getDisplayMetrics().density;
            int w = Math.round(96f * d);
            int h = Math.round(32f * d);
            int endMargin = Math.round(16f * d);
            boolean rtl = LocaleController.isRTL();

            ChristmasDecor.SettingsTrailDecorView trail =
                    new ChristmasDecor.SettingsTrailDecorView(cell.getContext(), Theme.isLight());
            trail.setTag(TAG_CHRISTMAS_TRAIL);

            if (cell instanceof LinearLayout) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
                lp.gravity = Gravity.CENTER_VERTICAL;
                lp.setMarginStart(Math.round(8f * d));
                lp.setMarginEnd(endMargin);
                if (rtl && cell.getLayoutDirection() != View.LAYOUT_DIRECTION_RTL) {
                    lp.leftMargin = endMargin;
                    lp.rightMargin = Math.round(8f * d);
                    cell.addView(trail, 0, lp);
                } else {
                    cell.addView(trail, lp);
                }
            } else if (cell instanceof FrameLayout) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        w, h, (rtl ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL);
                if (rtl) lp.leftMargin = endMargin;
                else lp.rightMargin = endMargin;
                cell.addView(trail, lp);
            } else {
                ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(w, h);
                if (rtl) lp.leftMargin = endMargin;
                else lp.rightMargin = endMargin;
                cell.addView(trail, lp);
            }
        } catch (Throwable ignored) {}
    }

    private static ImageView findSettingCellIconView(Object cell) {
        if (cell == null) return null;
        try {
            Field iconField = ReflectHelper.findFieldIfExists(
                    cell.getClass(), Obfuscate.getFieldName("SettingsActivity$SettingCell", "iconView"));
            if (iconField != null) {
                iconField.setAccessible(true);
                Object v = iconField.get(cell);
                if (v instanceof ImageView) return (ImageView) v;
            }
        } catch (Throwable ignored) {}

        if (cell instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) cell;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View child = vg.getChildAt(i);
                if (child instanceof FrameLayout) {
                    FrameLayout fl = (FrameLayout) child;
                    for (int j = 0; j < fl.getChildCount(); j++) {
                        View inner = fl.getChildAt(j);
                        if (inner instanceof ImageView) {
                            return (ImageView) inner;
                        }
                    }
                }
            }
        }

        for (Field f : cell.getClass().getDeclaredFields()) {
            if (ImageView.class.isAssignableFrom(f.getType())) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(cell);
                    if (v instanceof ImageView) return (ImageView) v;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    public void oldSettings(SettingsController settingsController){
        final Class<?> itemClass = ReflectHelper.findClassIfExists(Obfuscate.getClassName("org.telegram.ui.Adapters.DrawerLayoutAdapter$Item"), Utils.classLoader);

        if (itemClass != null) {
            HMethod.hookMethod(
                    ClassLoad.getClass(ClassNames.DRAWER_LAYOUT_ADAPTER),
                    Obfuscate.getMethodName("DrawerLayoutAdapter", "resetItems"),
                    new BaseMethodHook() {
                        @Override
                        protected void afterMethod(MethodHookParam param) throws Throwable {

                            DrawerLayoutAdapter drawerLayoutAdapter = new DrawerLayoutAdapter(param.thisObject);

                            ArrayList<?> items = drawerLayoutAdapter.getItems();

                            if (itemConstructor == null) {
                                itemConstructor = itemClass.getDeclaredConstructor(ArgsResolver.resolveObject("item", new Class[]{int.class, CharSequence.class, int.class}));
                                itemConstructor.setAccessible(true);
                            }

                            Object newItem = itemConstructor.newInstance(
                                    8353847,
                                    formatEntryTitle("TeleVip Next", LocaleController.isRTL()),
                                    SettingsIconResolver.getIconSettings());

                            if (items instanceof ArrayList<?>) {
                                ArrayList<Object> typedItems = (ArrayList<Object>) items;
                                typedItems.add(newItem);
                            }
                        }
                    }
            );

            BaseMethodHook onCreateHook = new BaseMethodHook() {
                @Override
                protected void afterMethod(final MethodHookParam param) {

                    Object Launch = param.thisObject;

                    Object drawerLayoutAdapter = ReflectHelper.getObjectField(Launch, Obfuscate.getFieldName("LaunchActivity", "drawerLayoutAdapter"));
                    if (drawerLayoutAdapter != null) {
                        Object args = param.args[1];

                        int id = (int) ReflectHelper.callMethod(drawerLayoutAdapter, Obfuscate.getMethodName("DrawerLayoutAdapter", "getId"), args);
                        if (id == 8353847) {

                            Object drawerLayoutContainer = ReflectHelper.getObjectField(Launch, Obfuscate.getFieldName("LaunchActivity", "drawerLayoutContainer"));
                            if (drawerLayoutContainer != null) {
                                String closeMethod = Obfuscate.getMethodName("DrawerLayoutContainer", "closeDrawer");
                                Class<?> dlcClass = drawerLayoutContainer.getClass();
                                if (ReflectHelper.findMethodExactIfExists(dlcClass, closeMethod) != null) {
                                    ReflectHelper.callMethod(drawerLayoutContainer, closeMethod);
                                } else if (ReflectHelper.findMethodExactIfExists(dlcClass, closeMethod, boolean.class) != null) {
                                    ReflectHelper.callMethod(drawerLayoutContainer, closeMethod, true);
                                } else if (ReflectHelper.findMethodExactIfExists(dlcClass, closeMethod) != null) {
                                    ReflectHelper.callMethod(drawerLayoutContainer, closeMethod);
                                }
                            }

                            settingsController.openView();
                        }

                    }
                }
            };

            if (ClassLoad.getClass(ClassNames.LAUNCH_ACTIVITY) != null) {

                Method onCreateMethod = null;
                for (Method method : ClassLoad.getClass(ClassNames.LAUNCH_ACTIVITY).getDeclaredMethods()) {
                    if (Arrays.equals(method.getParameterTypes(), ArgsResolver.resolveObject("onCreateMethod", new Class[]{android.view.View.class, int.class, float.class, float.class}))) {
                        onCreateMethod = method;
                        break;
                    }
                }

                if (onCreateMethod == null) {
                    Logger.w("Failed to hook onCreateMethod! Reason: No method found, " + Utils.issue);
                    return;
                }

                XposedCompat.hookMethod(onCreateMethod, onCreateHook);
            }
        }

    }
}

