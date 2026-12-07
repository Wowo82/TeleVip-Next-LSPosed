package com.magiii.televipnext.features.ui;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.application.AndroidUtilities;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Controls Telegram's built-in Liquid Glass flag, blur gating, live AGSL optics/tint/chromatic
 * uniforms, translucent message bubbles, and surface expansion on Android 13+.
 */
public class LiquidGlass {

    public static final int MODE_DEFAULT = 0;
    public static final int MODE_ON = 1;
    public static final int MODE_OFF = 2;
    public static final int MODE_NO_BLUR = 3;

    public static final int FLAG_CHAT_BLUR = 256;
    public static final int FLAG_LIQUID_GLASS = 1 << 18;

    public static final int PRESET_CUSTOM = -1;
    public static final int PRESET_DEFAULT = 0;
    public static final int PRESET_IOS26 = 1;
    public static final int PRESET_CRYSTAL = 2;
    public static final int PRESET_SUBTLE = 3;

    public static final int OPACITY_MIN = 15;
    public static final int OPACITY_MAX = 100;
    public static final int DEFAULT_OPACITY = 100;

    public static final int INTENSITY_MIN = 0;
    public static final int INTENSITY_MAX = 200;
    public static final int DEFAULT_INTENSITY = 100;

    public static final int THICKNESS_MIN = 50;
    public static final int THICKNESS_MAX = 200;
    public static final int DEFAULT_THICKNESS = 100;

    public static final int REFRACT_INDEX_MIN = 110;
    public static final int REFRACT_INDEX_MAX = 240;
    public static final int DEFAULT_REFRACT_INDEX = 150;

    public static final int CHROMATIC_MIN = 0;
    public static final int CHROMATIC_MAX = 100;
    public static final int DEFAULT_CHROMATIC = 0;

    public static final int BUBBLE_OPACITY_MIN = 40;
    public static final int BUBBLE_OPACITY_MAX = 100;
    public static final int DEFAULT_BUBBLE_OPACITY = 100;

    private static final String PREF_MODE = Keys.LiquidGlass + "Int";
    private static final String PREF_OPACITY = "LiquidGlassOpacityInt";
    private static final String PREF_BUBBLE_OPACITY = "LiquidGlassBubbleOpacityInt";
    private static final String PREF_INTENSITY = "LiquidGlassIntensityInt";
    private static final String PREF_THICKNESS = "LiquidGlassThicknessInt";
    private static final String PREF_REFRACT_INDEX = "LiquidGlassRefractIndexInt";
    private static final String PREF_CHROMATIC = "LiquidGlassChromaticInt";
    private static final String PREF_EXPAND_ALL = "LiquidGlassExpandAll";

    private static final String UNIFORM_FG = "uniform float4 foreground_color_premultiplied;";
    private static final String UNIFORM_CHROMATIC = "uniform float chromatic;";
    private static final String RETURN_LINE = "return srcOver(half4(foreground_color_premultiplied), img.eval(uv));";
    private static final String RETURN_CHROMATIC =
            "if (chromatic > 0.001) {\n"
                    + "    float2 refr = float2(uv) - float2(fragCoord);\n"
                    + "    float2 uvG = float2(fragCoord) + refr * (1.0 - 0.32 * chromatic);\n"
                    + "    float2 uvB = float2(fragCoord) + refr * (1.0 - 0.64 * chromatic);\n"
                    + "    half4 cR = img.eval(uv);\n"
                    + "    half4 cG = img.eval(uvG);\n"
                    + "    half4 cB = img.eval(uvB);\n"
                    + "    half4 refracted = half4(cR.r, cG.g, cB.b, max(max(cR.a, cG.a), cB.a));\n"
                    + "    return srcOver(half4(foreground_color_premultiplied), refracted);\n"
                    + "  }\n"
                    + "  return srcOver(half4(foreground_color_premultiplied), img.eval(uv));";

    private static volatile boolean loaded;
    private static volatile int configGeneration = 1;
    private static final AtomicBoolean refreshScheduled = new AtomicBoolean(false);

    private static final Map<Object, Boolean> PATCHED_SHADERS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Integer> EFFECT_APPLIED_GEN =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Boolean> BBD_ORIG_ALLOWED =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Integer> BBD_APPLIED_GEN =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final ThreadLocal<Boolean> IN_SHADER_VALIDATION = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IN_BUBBLE_DRAW = new ThreadLocal<>();
    private static volatile int shaderPatchSupport = 0; // 0 = unknown, 1 = supported, -1 = disabled

    // --- Pure-Java unit-testable optical & flag helpers ---

    public static Boolean resolveFlagOverride(int mode, int flag) {
        if (mode == MODE_ON && (flag == FLAG_LIQUID_GLASS || flag == FLAG_CHAT_BLUR)) {
            return Boolean.TRUE;
        }
        if (mode == MODE_OFF && flag == FLAG_LIQUID_GLASS) {
            return Boolean.FALSE;
        }
        if (mode == MODE_NO_BLUR && (flag == FLAG_LIQUID_GLASS || flag == FLAG_CHAT_BLUR)) {
            return Boolean.FALSE;
        }
        return null;
    }

    public static Boolean resolveCanBlurChatOverride(int mode) {
        if (mode == MODE_ON) return Boolean.TRUE;
        if (mode == MODE_NO_BLUR) return Boolean.FALSE;
        return null;
    }

    public static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static int scaleTintAlpha(int argbColor, int opacityPercent) {
        int clamped = clamp(opacityPercent, OPACITY_MIN, OPACITY_MAX);
        if (clamped == DEFAULT_OPACITY) {
            return argbColor;
        }
        int alpha = (argbColor >>> 24) & 0xFF;
        int scaledAlpha = clamp(Math.round(alpha * (clamped / 100f)), 0, 255);
        return (scaledAlpha << 24) | (argbColor & 0x00FFFFFF);
    }

    public static int computeBubbleAlpha(int originalAlpha, int bubbleOpacityPercent) {
        int clamped = clamp(bubbleOpacityPercent, BUBBLE_OPACITY_MIN, BUBBLE_OPACITY_MAX);
        int safeOrig = clamp(originalAlpha, 0, 255);
        if (clamped == DEFAULT_BUBBLE_OPACITY) {
            return safeOrig;
        }
        return clamp(Math.round(safeOrig * (clamped / 100f)), 0, 255);
    }

    public static float computeThickness(float originalThickness, float width, float height, int thicknessPercent) {
        int clamped = clamp(thicknessPercent, THICKNESS_MIN, THICKNESS_MAX);
        if (clamped == DEFAULT_THICKNESS) {
            return originalThickness;
        }
        float maxThickness = Math.max(1f, Math.min(width, height) * 0.45f);
        float scaled = originalThickness * (clamped / 100f);
        return Math.max(1f, Math.min(maxThickness, scaled));
    }

    public static float computeIntensity(float originalIntensity, int intensityPercent) {
        int clamped = clamp(intensityPercent, INTENSITY_MIN, INTENSITY_MAX);
        if (clamped == DEFAULT_INTENSITY) {
            return originalIntensity;
        }
        return originalIntensity * (clamped / 100f);
    }

    public static float computeRefractIndex(float originalIndex, int refractIndexX100) {
        int clamped = clamp(refractIndexX100, REFRACT_INDEX_MIN, REFRACT_INDEX_MAX);
        if (clamped == DEFAULT_REFRACT_INDEX) {
            return originalIndex;
        }
        return clamped / 100f;
    }

    public static String patchAgslShader(String source) {
        if (source == null || source.contains(UNIFORM_CHROMATIC)) {
            return null;
        }
        if (!source.contains(UNIFORM_FG)
                || !source.contains("refract_vec")
                || !source.contains("refract_length")
                || !source.contains("refract_intensity")
                || !source.contains("center")
                || !source.contains("size")
                || !source.contains(RETURN_LINE)) {
            return null;
        }
        String withUniform = source.replace(UNIFORM_FG, UNIFORM_FG + "\n" + UNIFORM_CHROMATIC);
        return withUniform.replace(RETURN_LINE, RETURN_CHROMATIC);
    }

    public static int detectActivePreset(
            int opacity, int intensity, int thickness, int refractIndex, int chromatic, int bubbleOpacity) {
        if (opacity == 100 && intensity == 100 && thickness == 100
                && refractIndex == 150 && chromatic == 0 && bubbleOpacity == 100) {
            return PRESET_DEFAULT;
        }
        if (opacity == 55 && intensity == 120 && thickness == 140
                && refractIndex == 165 && chromatic == 35 && bubbleOpacity == 80) {
            return PRESET_IOS26;
        }
        if (opacity == 40 && intensity == 155 && thickness == 175
                && refractIndex == 200 && chromatic == 70 && bubbleOpacity == 70) {
            return PRESET_CRYSTAL;
        }
        if (opacity == 75 && intensity == 90 && thickness == 115
                && refractIndex == 145 && chromatic == 15 && bubbleOpacity == 90) {
            return PRESET_SUBTLE;
        }
        return PRESET_CUSTOM;
    }

    public static boolean isDefaultTuning(
            int opacity, int intensity, int thickness, int refractIndex,
            int chromatic, int bubbleOpacity, boolean expandAll) {
        return !expandAll
                && detectActivePreset(opacity, intensity, thickness, refractIndex, chromatic, bubbleOpacity) == PRESET_DEFAULT;
    }

    // --- Preferences accessors ---

    public static int getMode() {
        if (ConfigManager.liquidGlass != null) {
            return ConfigManager.liquidGlass.getIntValue();
        }
        return ConfigPreferences.isInitialized() ? ConfigPreferences.getInt(PREF_MODE) : MODE_DEFAULT;
    }

    public static void setMode(int mode) {
        int normalized = clamp(mode, MODE_DEFAULT, MODE_NO_BLUR);
        if (ConfigManager.liquidGlass != null) {
            ConfigManager.liquidGlass.setIntValue(normalized);
        } else if (ConfigPreferences.isInitialized()) {
            ConfigPreferences.putInt(PREF_MODE, normalized);
        }
        if (!loaded) {
            init();
        } else {
            bumpAndRefresh();
        }
    }

    private static int readIntPref(String key, int defaultValue, int min, int max) {
        if (!ConfigPreferences.isInitialized() || !ConfigPreferences.contains(key)) {
            return defaultValue;
        }
        return clamp(ConfigPreferences.getInt(key), min, max);
    }

    public static int getOpacity() {
        return readIntPref(PREF_OPACITY, DEFAULT_OPACITY, OPACITY_MIN, OPACITY_MAX);
    }

    public static void setOpacity(int opacity) {
        int val = clamp(opacity, OPACITY_MIN, OPACITY_MAX);
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putInt(PREF_OPACITY, val);
        bumpAndRefresh();
    }

    public static int getIntensity() {
        return readIntPref(PREF_INTENSITY, DEFAULT_INTENSITY, INTENSITY_MIN, INTENSITY_MAX);
    }

    public static void setIntensity(int intensity) {
        int val = clamp(intensity, INTENSITY_MIN, INTENSITY_MAX);
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putInt(PREF_INTENSITY, val);
        bumpAndRefresh();
    }

    public static int getThickness() {
        return readIntPref(PREF_THICKNESS, DEFAULT_THICKNESS, THICKNESS_MIN, THICKNESS_MAX);
    }

    public static void setThickness(int thickness) {
        int val = clamp(thickness, THICKNESS_MIN, THICKNESS_MAX);
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putInt(PREF_THICKNESS, val);
        bumpAndRefresh();
    }

    public static int getRefractIndex() {
        return readIntPref(PREF_REFRACT_INDEX, DEFAULT_REFRACT_INDEX, REFRACT_INDEX_MIN, REFRACT_INDEX_MAX);
    }

    public static void setRefractIndex(int refractIndexX100) {
        int val = clamp(refractIndexX100, REFRACT_INDEX_MIN, REFRACT_INDEX_MAX);
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putInt(PREF_REFRACT_INDEX, val);
        bumpAndRefresh();
    }

    public static int getChromatic() {
        return readIntPref(PREF_CHROMATIC, DEFAULT_CHROMATIC, CHROMATIC_MIN, CHROMATIC_MAX);
    }

    public static void setChromatic(int chromatic) {
        int val = clamp(chromatic, CHROMATIC_MIN, CHROMATIC_MAX);
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putInt(PREF_CHROMATIC, val);
        bumpAndRefresh();
    }

    public static int getBubbleOpacity() {
        return readIntPref(PREF_BUBBLE_OPACITY, DEFAULT_BUBBLE_OPACITY, BUBBLE_OPACITY_MIN, BUBBLE_OPACITY_MAX);
    }

    public static void setBubbleOpacity(int bubbleOpacity) {
        int val = clamp(bubbleOpacity, BUBBLE_OPACITY_MIN, BUBBLE_OPACITY_MAX);
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putInt(PREF_BUBBLE_OPACITY, val);
        bumpAndRefresh();
    }

    public static boolean isExpandAll() {
        return ConfigPreferences.isInitialized() && ConfigPreferences.getBoolean(PREF_EXPAND_ALL);
    }

    public static void setExpandAll(boolean expand) {
        if (ConfigPreferences.isInitialized()) ConfigPreferences.putBoolean(PREF_EXPAND_ALL, expand);
        bumpAndRefresh();
    }

    public static void applyPreset(int presetId) {
        int opacity = DEFAULT_OPACITY;
        int intensity = DEFAULT_INTENSITY;
        int thickness = DEFAULT_THICKNESS;
        int refractIndex = DEFAULT_REFRACT_INDEX;
        int chromatic = DEFAULT_CHROMATIC;
        int bubbleOpacity = DEFAULT_BUBBLE_OPACITY;

        if (presetId == PRESET_IOS26) {
            opacity = 55;
            intensity = 120;
            thickness = 140;
            refractIndex = 165;
            chromatic = 35;
            bubbleOpacity = 80;
        } else if (presetId == PRESET_CRYSTAL) {
            opacity = 40;
            intensity = 155;
            thickness = 175;
            refractIndex = 200;
            chromatic = 70;
            bubbleOpacity = 70;
        } else if (presetId == PRESET_SUBTLE) {
            opacity = 75;
            intensity = 90;
            thickness = 115;
            refractIndex = 145;
            chromatic = 15;
            bubbleOpacity = 90;
        }

        if (ConfigPreferences.isInitialized()) {
            ConfigPreferences.putInt(PREF_OPACITY, opacity);
            ConfigPreferences.putInt(PREF_INTENSITY, intensity);
            ConfigPreferences.putInt(PREF_THICKNESS, thickness);
            ConfigPreferences.putInt(PREF_REFRACT_INDEX, refractIndex);
            ConfigPreferences.putInt(PREF_CHROMATIC, chromatic);
            ConfigPreferences.putInt(PREF_BUBBLE_OPACITY, bubbleOpacity);
        }
        if (presetId != PRESET_DEFAULT && getMode() == MODE_DEFAULT) {
            if (ConfigManager.liquidGlass != null) {
                ConfigManager.liquidGlass.setIntValue(MODE_ON);
            } else if (ConfigPreferences.isInitialized()) {
                ConfigPreferences.putInt(PREF_MODE, MODE_ON);
            }
        }
        bumpAndRefresh();
    }

    public static void resetTuning() {
        if (ConfigPreferences.isInitialized()) {
            ConfigPreferences.putInt(PREF_OPACITY, DEFAULT_OPACITY);
            ConfigPreferences.putInt(PREF_INTENSITY, DEFAULT_INTENSITY);
            ConfigPreferences.putInt(PREF_THICKNESS, DEFAULT_THICKNESS);
            ConfigPreferences.putInt(PREF_REFRACT_INDEX, DEFAULT_REFRACT_INDEX);
            ConfigPreferences.putInt(PREF_CHROMATIC, DEFAULT_CHROMATIC);
            ConfigPreferences.putInt(PREF_BUBBLE_OPACITY, DEFAULT_BUBBLE_OPACITY);
            ConfigPreferences.putBoolean(PREF_EXPAND_ALL, false);
        }
        bumpAndRefresh();
    }

    public static int detectActivePreset() {
        return detectActivePreset(
                getOpacity(), getIntensity(), getThickness(), getRefractIndex(), getChromatic(), getBubbleOpacity());
    }

    public static boolean isDefaultTuning() {
        return isDefaultTuning(
                getOpacity(), getIntensity(), getThickness(), getRefractIndex(),
                getChromatic(), getBubbleOpacity(), isExpandAll());
    }

    public static void reloadFromPrefs() {
        if (isSupported()) {
            bumpAndRefresh();
        }
    }

    private static void bumpAndRefresh() {
        configGeneration++;
        refreshAll();
    }

    // --- Support & lifecycle ---

    public static boolean isSupported() {
        if (Build.VERSION.SDK_INT < 33) {
            return false;
        }
        Class<?> liteModeCls = ClassLoad.getClass(ClassNames.LITE_MODE, Utils.classLoader, false);
        if (liteModeCls == null) {
            return false;
        }
        if (ClassLoad.getClass(ClassNames.GLASS_ENGINE, Utils.classLoader, false) != null) {
            return true;
        }
        return hasLiquidGlassConstant(liteModeCls);
    }

    private static boolean hasLiquidGlassConstant(Class<?> liteModeCls) {
        try {
            for (Field f : liteModeCls.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class) {
                    f.setAccessible(true);
                    if (f.getInt(null) == FLAG_LIQUID_GLASS) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void init() {
        if (!loaded) {
            loaded = true;
            installHooks();
        }
        refreshAll();
    }

    private static void installHooks() {
        try {
            String hookedLiteMode = hookLiteMode();
            String hookedCanBlurChat = hookSharedConfig();
            boolean hookedShader = hookRuntimeShaderCtor();
            String hookedEffect = hookLiquidGlassEffect();
            String hookedBbd = hookBlurredBackgroundDrawable();
            String hookedBubble = hookMessageDrawable();

            Logger.w("LiquidGlass: hooks mode=" + getMode()
                    + " liteMode=" + hookedLiteMode
                    + " canBlurChat=" + hookedCanBlurChat
                    + " shader=" + hookedShader
                    + " effect=" + hookedEffect
                    + " bbd=" + hookedBbd
                    + " bubble=" + hookedBubble);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    private static String hookLiteMode() {
        Class<?> liteModeCls = ClassLoad.getClass(ClassNames.LITE_MODE, Utils.classLoader, false);
        if (liteModeCls == null) return null;
        Method isEnabledMethod = findStaticMethod(
                liteModeCls,
                Obfuscate.getMethodName("LiteMode", "isEnabled"),
                "isEnabled",
                int.class);
        if (isEnabledMethod == null) {
            Logger.w("LiquidGlass: LiteMode.isEnabled not found");
            return null;
        }
        isEnabledMethod.setAccessible(true);
        HMethod.hookMethod(isEnabledMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) {
                    return;
                }
                Boolean override = resolveFlagOverride(getMode(), (Integer) param.args[0]);
                if (override != null) {
                    param.setResult(override);
                }
            }
        });
        return liteModeCls.getName() + "#" + isEnabledMethod.getName();
    }

    private static String hookSharedConfig() {
        Class<?> sharedConfigCls = ClassLoad.getClass(ClassNames.SHARED_CONFIG, Utils.classLoader, false);
        if (sharedConfigCls == null) return null;
        Method canBlurChatMethod = findStaticMethod(
                sharedConfigCls,
                Obfuscate.getMethodName("SharedConfig", "canBlurChat"),
                "canBlurChat");
        if (canBlurChatMethod == null) {
            Logger.w("LiquidGlass: SharedConfig.canBlurChat not found");
            return null;
        }
        canBlurChatMethod.setAccessible(true);
        HMethod.hookMethod(canBlurChatMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Boolean override = resolveCanBlurChatOverride(getMode());
                if (override != null) {
                    param.setResult(override);
                }
            }
        });
        return sharedConfigCls.getName() + "#" + canBlurChatMethod.getName();
    }

    private static boolean hookRuntimeShaderCtor() {
        if (Build.VERSION.SDK_INT < 33) return false;
        try {
            Constructor<RuntimeShader> ctor = RuntimeShader.class.getDeclaredConstructor(String.class);
            ctor.setAccessible(true);
            HMethod.hookConstructor(ctor, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(IN_SHADER_VALIDATION.get()) || shaderPatchSupport < 0) {
                        return;
                    }
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof String)) {
                        return;
                    }
                    String patched = patchAgslShader((String) param.args[0]);
                    if (patched == null) {
                        return;
                    }
                    if (shaderPatchSupport == 0) {
                        IN_SHADER_VALIDATION.set(Boolean.TRUE);
                        try {
                            new RuntimeShader(patched);
                            shaderPatchSupport = 1;
                        } catch (Throwable t) {
                            shaderPatchSupport = -1;
                            Logger.w("LiquidGlass: AGSL chromatic patch rejected by device: " + t.getMessage());
                        } finally {
                            IN_SHADER_VALIDATION.remove();
                        }
                    }
                    if (shaderPatchSupport == 1) {
                        param.args[0] = patched;
                        param.setObjectExtra("lgJustPatchedShader", Boolean.TRUE);
                    }
                }

                @Override
                protected void afterMethod(MethodHookParam param) {
                    if (!Boolean.TRUE.equals(param.getObjectExtra("lgJustPatchedShader"))) {
                        return;
                    }
                    if (param.thisObject instanceof RuntimeShader && !param.hasThrowable()) {
                        RuntimeShader shader = (RuntimeShader) param.thisObject;
                        PATCHED_SHADERS.put(shader, Boolean.TRUE);
                        try {
                            shader.setFloatUniform("chromatic", getChromatic() / 100f);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            Logger.w("LiquidGlass: failed to hook RuntimeShader ctor: " + t.getMessage());
            return false;
        }
    }

    private static String hookLiquidGlassEffect() {
        if (Build.VERSION.SDK_INT < 33) return null;
        Class<?> lgeCls = ClassLoad.getClass(ClassNames.LIQUID_GLASS_EFFECT, Utils.classLoader, false);
        if (lgeCls == null) return null;

        String updateName = Obfuscate.getMethodName("LiquidGlassEffect", "update");
        Method updateMethod = findInstanceMethod(
                lgeCls, updateName, "update",
                float.class, float.class, float.class, float.class,
                float.class, float.class, float.class, float.class,
                float.class, float.class, float.class, int.class,
                float.class, float.class, int.class);
        if (updateMethod == null) {
            Logger.w("LiquidGlass: LiquidGlassEffect.update not found on " + lgeCls.getName());
            return null;
        }

        Field effectPoolField = null;
        Field effectField = null;
        Field uniqueBoolField = null;
        int boolFieldCount = 0;
        List<Field> shaderFields = new ArrayList<>();
        for (Field f : lgeCls.getDeclaredFields()) {
            f.setAccessible(true);
            Class<?> ft = f.getType();
            if (ft == RenderEffect[].class) {
                effectPoolField = f;
            } else if (ft == RenderEffect.class) {
                effectField = f;
            } else if (ft == RuntimeShader.class) {
                shaderFields.add(f);
            } else if (!Modifier.isStatic(f.getModifiers()) && ft == boolean.class) {
                uniqueBoolField = f;
                boolFieldCount++;
            }
        }
        final Field poolF = effectPoolField;
        final Field effectF = effectField;
        final Field arrowChangedF = (boolFieldCount == 1) ? uniqueBoolField : null;
        final List<Field> sFields = shaderFields;

        updateMethod.setAccessible(true);
        HMethod.hookMethod(updateMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 12) return;
                int mode = getMode();
                if (mode != MODE_OFF && mode != MODE_NO_BLUR) {
                    if (param.args[0] instanceof Float && param.args[1] instanceof Float
                            && param.args[8] instanceof Float) {
                        param.args[8] = computeThickness(
                                (Float) param.args[8],
                                (Float) param.args[0],
                                (Float) param.args[1],
                                getThickness());
                    }
                    if (param.args[9] instanceof Float) {
                        param.args[9] = computeIntensity((Float) param.args[9], getIntensity());
                    }
                    if (param.args[10] instanceof Float) {
                        param.args[10] = computeRefractIndex((Float) param.args[10], getRefractIndex());
                    }
                    if (param.args[11] instanceof Integer) {
                        param.args[11] = scaleTintAlpha((Integer) param.args[11], getOpacity());
                    }
                }

                Object target = param.thisObject;
                if (target != null) {
                    int gen = configGeneration;
                    Integer lastGen = EFFECT_APPLIED_GEN.get(target);
                    if (lastGen == null || lastGen != gen) {
                        EFFECT_APPLIED_GEN.put(target, gen);
                        try {
                            if (arrowChangedF != null) {
                                arrowChangedF.setBoolean(target, true);
                            }
                            if (poolF != null) {
                                Object poolObj = poolF.get(target);
                                if (poolObj instanceof RenderEffect[]) {
                                    Arrays.fill((RenderEffect[]) poolObj, null);
                                }
                            }
                            if (effectF != null) effectF.set(target, null);
                            float chrom = getChromatic() / 100f;
                            for (Field sf : sFields) {
                                Object shaderObj = sf.get(target);
                                if (shaderObj instanceof RuntimeShader && PATCHED_SHADERS.containsKey(shaderObj)) {
                                    ((RuntimeShader) shaderObj).setFloatUniform("chromatic", chrom);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        });
        return lgeCls.getName() + "#" + updateMethod.getName();
    }

    private static String hookBlurredBackgroundDrawable() {
        Class<?> bbdCls = ClassLoad.getClass(ClassNames.BLURRED_BACKGROUND_DRAWABLE, Utils.classLoader, false);
        if (bbdCls == null) return null;

        String resolveImplName = Obfuscate.getMethodName("BlurredBackgroundDrawable", "resolveImpl");
        Method resolveImplMethod = findInstanceMethod(bbdCls, resolveImplName, "resolveImpl");
        String allowedFieldName = Obfuscate.getFieldName("BlurredBackgroundDrawable", "liquidGlassEffectAllowed");
        Field allowedField = ReflectHelper.findFieldIfExists(bbdCls, allowedFieldName);
        if (allowedField == null && !"liquidGlassEffectAllowed".equals(allowedFieldName)) {
            allowedField = ReflectHelper.findFieldIfExists(bbdCls, "liquidGlassEffectAllowed");
        }
        if (resolveImplMethod == null || allowedField == null || allowedField.getType() != boolean.class) {
            Logger.w("LiquidGlass: BlurredBackgroundDrawable symbols missing on " + bbdCls.getName());
            return null;
        }
        String implInvName = Obfuscate.getFieldName("BlurredBackgroundDrawable", "implInvalidated");
        Field implInvField = ReflectHelper.findFieldIfExists(bbdCls, implInvName);
        if (implInvField == null && !"implInvalidated".equals(implInvName)) {
            implInvField = ReflectHelper.findFieldIfExists(bbdCls, "implInvalidated");
        }
        if (implInvField != null && (Modifier.isStatic(implInvField.getModifiers()) || implInvField.getType() != boolean.class)) {
            implInvField = null;
        }
        if (implInvField != null) {
            implInvField.setAccessible(true);
        }

        Class<?> bbdImplCls = ClassLoad.getClass(ClassNames.BLURRED_BACKGROUND_DRAWABLE_IMPL, Utils.classLoader, false);
        Field implDirtyField = null;
        if (bbdImplCls != null) {
            String implDirtyName = Obfuscate.getFieldName("BlurredBackgroundDrawable$ImplRenderNode", "invalidated");
            implDirtyField = ReflectHelper.findFieldIfExists(bbdImplCls, implDirtyName);
            if (implDirtyField == null && !"invalidated".equals(implDirtyName)) {
                implDirtyField = ReflectHelper.findFieldIfExists(bbdImplCls, "invalidated");
            }
            if (implDirtyField != null && (Modifier.isStatic(implDirtyField.getModifiers()) || implDirtyField.getType() != boolean.class)) {
                implDirtyField = null;
            }
            if (implDirtyField != null) {
                implDirtyField.setAccessible(true);
            }
        }

        resolveImplMethod.setAccessible(true);
        allowedField.setAccessible(true);
        final Field fAllowed = allowedField;
        final Field fImplInvalidated = implInvField;
        final Class<?> bbdImplClsFinal = bbdImplCls;
        final Field fImplDirty = implDirtyField;

        HMethod.hookMethod(resolveImplMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Object target = param.thisObject;
                if (target == null) return;
                try {
                    Boolean orig = BBD_ORIG_ALLOWED.get(target);
                    boolean currentVal = fAllowed.getBoolean(target);
                    if (orig == null) {
                        orig = currentVal;
                        BBD_ORIG_ALLOWED.put(target, orig);
                    }
                    int mode = getMode();
                    boolean forceExpand = isExpandAll() && mode != MODE_OFF && mode != MODE_NO_BLUR;
                    boolean desired = forceExpand || orig;
                    boolean allowedChanged = currentVal != desired;
                    if (allowedChanged) {
                        fAllowed.setBoolean(target, desired);
                    }

                    int gen = configGeneration;
                    Integer lastGen = BBD_APPLIED_GEN.get(target);
                    boolean genChanged = lastGen == null || lastGen != gen;
                    if (genChanged || allowedChanged) {
                        BBD_APPLIED_GEN.put(target, gen);
                        if (fImplInvalidated != null) {
                            fImplInvalidated.setBoolean(target, true);
                        }
                        param.setObjectExtra("lgNeedsImplInvalidate", Boolean.TRUE);
                    }
                } catch (Throwable ignored) {
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!Boolean.TRUE.equals(param.getObjectExtra("lgNeedsImplInvalidate"))) {
                    return;
                }
                try {
                    Object implObj = param.getResult();
                    if (implObj != null && fImplDirty != null
                            && bbdImplClsFinal != null && bbdImplClsFinal.isInstance(implObj)) {
                        fImplDirty.setBoolean(implObj, true);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        return bbdCls.getName() + "#" + resolveImplMethod.getName()
                + "(" + allowedField.getName()
                + ",inv=" + (fImplInvalidated != null ? fImplInvalidated.getName() : "null")
                + ",implDirty=" + (fImplDirty != null ? fImplDirty.getName() : "null") + ")";
    }

    private static String hookMessageDrawable() {
        Class<?> mdCls = ClassLoad.getClass(ClassNames.MESSAGE_DRAWABLE, Utils.classLoader, false);
        if (mdCls == null) return null;

        String drawName = Obfuscate.getMethodName("MessageDrawable", "drawWithPaint");
        Method drawMethod = findInstanceMethod(mdCls, drawName, "draw", Canvas.class, Paint.class);
        if (drawMethod == null) {
            Logger.w("LiquidGlass: MessageDrawable.draw(Canvas, Paint) not found on " + mdCls.getName());
            return null;
        }

        String alphaFieldName = Obfuscate.getFieldName("MessageDrawable", "alpha");
        Field alphaField = ReflectHelper.findFieldIfExists(mdCls, alphaFieldName);
        if (alphaField == null && !"alpha".equals(alphaFieldName)) {
            alphaField = ReflectHelper.findFieldIfExists(mdCls, "alpha");
        }
        if (alphaField != null && (Modifier.isStatic(alphaField.getModifiers()) || alphaField.getType() != int.class)) {
            alphaField = null;
        }
        if (alphaField != null) {
            alphaField.setAccessible(true);
        }
        final Field fAlpha = alphaField;

        drawMethod.setAccessible(true);
        HMethod.hookMethod(drawMethod, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_BUBBLE_DRAW.get())) return;
                int mode = getMode();
                if (mode == MODE_OFF || mode == MODE_NO_BLUR) return;
                int bubbleOpacity = getBubbleOpacity();
                if (bubbleOpacity >= DEFAULT_BUBBLE_OPACITY) return;

                boolean acquiredGuard = false;
                Object target = param.thisObject;
                if (target instanceof Drawable && fAlpha != null) {
                    try {
                        int origAlpha = fAlpha.getInt(target);
                        int scaledAlpha = computeBubbleAlpha(origAlpha, bubbleOpacity);
                        if (scaledAlpha != origAlpha) {
                            IN_BUBBLE_DRAW.set(Boolean.TRUE);
                            acquiredGuard = true;
                            param.setObjectExtra("lgBubbleGuard", Boolean.TRUE);
                            param.setObjectExtra("lgOrigBubbleAlpha", origAlpha);
                            ((Drawable) target).setAlpha(scaledAlpha);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (param.args != null && param.args.length > 1 && param.args[1] instanceof Paint) {
                    Paint paint = (Paint) param.args[1];
                    int origPaintAlpha = paint.getAlpha();
                    int scaledPaint = computeBubbleAlpha(origPaintAlpha, bubbleOpacity);
                    if (scaledPaint != origPaintAlpha) {
                        if (!acquiredGuard) {
                            IN_BUBBLE_DRAW.set(Boolean.TRUE);
                            acquiredGuard = true;
                            param.setObjectExtra("lgBubbleGuard", Boolean.TRUE);
                        }
                        param.setObjectExtra("lgOrigPaintAlpha", origPaintAlpha);
                        paint.setAlpha(scaledPaint);
                    }
                }
            }

            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!Boolean.TRUE.equals(param.getObjectExtra("lgBubbleGuard"))) {
                    return;
                }
                try {
                    Object origBubble = param.getObjectExtra("lgOrigBubbleAlpha");
                    if (origBubble instanceof Integer && param.thisObject instanceof Drawable) {
                        ((Drawable) param.thisObject).setAlpha((Integer) origBubble);
                    }
                    Object origPaint = param.getObjectExtra("lgOrigPaintAlpha");
                    if (origPaint instanceof Integer && param.args != null
                            && param.args.length > 1 && param.args[1] instanceof Paint) {
                        ((Paint) param.args[1]).setAlpha((Integer) origPaint);
                    }
                } catch (Throwable ignored) {
                } finally {
                    IN_BUBBLE_DRAW.remove();
                }
            }
        });
        return mdCls.getName() + "#" + drawMethod.getName()
                + "(" + (fAlpha != null ? fAlpha.getName() : "noAlpha") + ")";
    }

    private static Method findStaticMethod(Class<?> cls, String resolvedName, String fallbackName, Class<?>... params) {
        if (cls == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(cls, resolvedName, (Object[]) params);
        if (m == null && !fallbackName.equals(resolvedName)) {
            m = ReflectHelper.findMethodExactIfExists(cls, fallbackName, (Object[]) params);
        }
        return (m != null && Modifier.isStatic(m.getModifiers())) ? m : null;
    }

    private static Method findInstanceMethod(Class<?> cls, String resolvedName, String fallbackName, Class<?>... params) {
        if (cls == null) return null;
        Method m = ReflectHelper.findMethodExactIfExists(cls, resolvedName, (Object[]) params);
        if (m == null && !fallbackName.equals(resolvedName)) {
            m = ReflectHelper.findMethodExactIfExists(cls, fallbackName, (Object[]) params);
        }
        return (m != null && !Modifier.isStatic(m.getModifiers())) ? m : null;
    }

    public static void refreshAll() {
        if (!refreshScheduled.compareAndSet(false, true)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            refreshScheduled.set(false);
            try {
                Class<?> glassEngineCls = ClassLoad.getClass(ClassNames.GLASS_ENGINE, Utils.classLoader, false);
                if (glassEngineCls != null) {
                    Method getSettings = findStaticMethod(
                            glassEngineCls,
                            Obfuscate.getMethodName("GlassEngine", "getCurrentGlassSettings"),
                            "getCurrentGlassSettings");
                    if (getSettings != null) {
                        getSettings.setAccessible(true);
                        getSettings.invoke(null);
                    }
                    // Bump glassSettingsGenerationId so BlurredBackgroundDrawable & GlassEngine re-record uniforms immediately.
                    String genFieldName = Obfuscate.getFieldName("GlassEngine", "glassSettingsGenerationId");
                    Field genField = ReflectHelper.findFieldIfExists(glassEngineCls, genFieldName);
                    if (genField == null && !"glassSettingsGenerationId".equals(genFieldName)) {
                        genField = ReflectHelper.findFieldIfExists(glassEngineCls, "glassSettingsGenerationId");
                    }
                    if (genField != null && Modifier.isStatic(genField.getModifiers()) && genField.getType() == int.class) {
                        genField.setAccessible(true);
                        genField.setInt(null, genField.getInt(null) + 1);
                    }
                }
            } catch (Throwable t) {
                Logger.e(t);
            }

            try {
                Activity act = Utils.getCurrentActivity();
                if (act != null && act.getWindow() != null) {
                    View decor = act.getWindow().getDecorView();
                    invalidateTree(decor);
                    decor.postDelayed(() -> {
                        if (decor.isAttachedToWindow()) {
                            invalidateTree(decor);
                        }
                    }, 32L);
                }
            } catch (Throwable t) {
                Logger.e(t);
            }
        });
    }

    private static void invalidateTree(View view) {
        if (view == null) return;
        view.invalidate();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                invalidateTree(group.getChildAt(i));
            }
        }
    }
}
