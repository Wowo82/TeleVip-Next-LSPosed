package com.magiii.televipnext.features.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LiquidGlassTest {

    private static final int OTHER_FLAG = 64;

    private static final String SAMPLE_PLAIN_AGSL = ""
            + "uniform shader img;\n"
            + "uniform float2 center;\n"
            + "uniform float2 size;\n"
            + "uniform float4 radius;\n"
            + "uniform float thickness;\n"
            + "uniform float refract_index;\n"
            + "uniform float refract_intensity;\n"
            + "uniform float4 foreground_color_premultiplied;\n"
            + "half4 main(in float2 fragCoord) {\n"
            + "  half2 uv = fragCoord;\n"
            + "  half3 refract_vec = half3(0.0, 0.0, -1.0);\n"
            + "  half refract_length = 1.0;\n"
            + "  uv += refract_vec.xy * refract_length * refract_intensity;\n"
            + "  return srcOver(half4(foreground_color_premultiplied), img.eval(uv));\n"
            + "}\n";

    private static final String SAMPLE_ARROW_AGSL = ""
            + "uniform shader img;\n"
            + "uniform float2 center;\n"
            + "uniform float2 size;\n"
            + "uniform float4 radius;\n"
            + "uniform float thickness;\n"
            + "uniform float refract_index;\n"
            + "uniform float refract_intensity;\n"
            + "uniform float4 foreground_color_premultiplied;\n"
            + "uniform float4 arrow;\n"
            + "uniform float4 arrow_axis;\n"
            + "half4 main(in float2 fragCoord) {\n"
            + "  float2 uv = fragCoord;\n"
            + "  half3 refract_vec = half3(0.0, 0.0, -1.0);\n"
            + "  half refract_length = 1.0;\n"
            + "  uv += refract_vec.xy * refract_length * refract_intensity;\n"
            + "  return srcOver(half4(foreground_color_premultiplied), img.eval(uv));\n"
            + "}\n";

    @Test
    public void defaultModeLeavesAllFlagsUntouched() {
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_DEFAULT, LiquidGlass.FLAG_LIQUID_GLASS));
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_DEFAULT, LiquidGlass.FLAG_CHAT_BLUR));
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_DEFAULT, OTHER_FLAG));
        assertNull(LiquidGlass.resolveCanBlurChatOverride(LiquidGlass.MODE_DEFAULT));
    }

    @Test
    public void onModeForcesLiquidGlassAndChatBlur() {
        assertEquals(Boolean.TRUE, LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_ON, LiquidGlass.FLAG_LIQUID_GLASS));
        assertEquals(Boolean.TRUE, LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_ON, LiquidGlass.FLAG_CHAT_BLUR));
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_ON, OTHER_FLAG));
        assertEquals(Boolean.TRUE, LiquidGlass.resolveCanBlurChatOverride(LiquidGlass.MODE_ON));
    }

    @Test
    public void offModeDisablesLiquidGlassOnly() {
        assertEquals(Boolean.FALSE, LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_OFF, LiquidGlass.FLAG_LIQUID_GLASS));
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_OFF, LiquidGlass.FLAG_CHAT_BLUR));
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_OFF, OTHER_FLAG));
        assertNull(LiquidGlass.resolveCanBlurChatOverride(LiquidGlass.MODE_OFF));
    }

    @Test
    public void noBlurModeDisablesBothLiquidGlassAndBlur() {
        assertEquals(Boolean.FALSE, LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_NO_BLUR, LiquidGlass.FLAG_LIQUID_GLASS));
        assertEquals(Boolean.FALSE, LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_NO_BLUR, LiquidGlass.FLAG_CHAT_BLUR));
        assertNull(LiquidGlass.resolveFlagOverride(LiquidGlass.MODE_NO_BLUR, OTHER_FLAG));
        assertEquals(Boolean.FALSE, LiquidGlass.resolveCanBlurChatOverride(LiquidGlass.MODE_NO_BLUR));
    }

    @Test
    public void unknownModesBehaveLikeDefault() {
        for (int mode : new int[]{-1, 4, 99}) {
            assertNull(LiquidGlass.resolveFlagOverride(mode, LiquidGlass.FLAG_LIQUID_GLASS));
            assertNull(LiquidGlass.resolveFlagOverride(mode, LiquidGlass.FLAG_CHAT_BLUR));
            assertNull(LiquidGlass.resolveFlagOverride(mode, OTHER_FLAG));
            assertNull(LiquidGlass.resolveCanBlurChatOverride(mode));
        }
    }

    @Test
    public void tintOpacityScalesAlphaAndPreservesRgb() {
        int argb = 0xD8123456; // alpha = 216
        assertEquals(argb, LiquidGlass.scaleTintAlpha(argb, 100));
        int half = LiquidGlass.scaleTintAlpha(argb, 50);
        assertEquals(108, (half >>> 24) & 0xFF);
        assertEquals(0x123456, half & 0x00FFFFFF);
        int clampedMin = LiquidGlass.scaleTintAlpha(0xFFABCDEF, 1);
        assertEquals(38, (clampedMin >>> 24) & 0xFF); // round(255 * 0.15) = 38
    }

    @Test
    public void bubbleOpacityScalesAlphaAndClampsSafely() {
        assertEquals(255, LiquidGlass.computeBubbleAlpha(255, 100));
        assertEquals(204, LiquidGlass.computeBubbleAlpha(255, 80));
        assertEquals(102, LiquidGlass.computeBubbleAlpha(255, 10)); // clamped to 40%
        assertEquals(96, LiquidGlass.computeBubbleAlpha(128, 75));
    }

    @Test
    public void opticalComputationsScaleAndClampSafely() {
        assertEquals(30f, LiquidGlass.computeThickness(30f, 300f, 120f, 100), 0.001f);
        assertEquals(45f, LiquidGlass.computeThickness(30f, 300f, 120f, 150), 0.001f);
        // 30 * 2.0 = 60 clamped to 120 * 0.45 = 54
        assertEquals(54f, LiquidGlass.computeThickness(30f, 300f, 120f, 200), 0.001f);

        assertEquals(0.75f, LiquidGlass.computeIntensity(0.75f, 100), 0.001f);
        assertEquals(1.50f, LiquidGlass.computeIntensity(0.75f, 200), 0.001f);
        assertEquals(0.0f, LiquidGlass.computeIntensity(0.75f, -50), 0.001f);

        assertEquals(1.50f, LiquidGlass.computeRefractIndex(1.50f, 150), 0.001f);
        assertEquals(2.00f, LiquidGlass.computeRefractIndex(1.50f, 200), 0.001f);
        assertEquals(1.10f, LiquidGlass.computeRefractIndex(1.50f, 50), 0.001f);
        assertEquals(2.40f, LiquidGlass.computeRefractIndex(1.50f, 999), 0.001f);
    }

    @Test
    public void patchAgslShaderInjectsChromaticUniformIntoPlainAndArrowShaders() {
        String patchedPlain = LiquidGlass.patchAgslShader(SAMPLE_PLAIN_AGSL);
        assertNotNull(patchedPlain);
        assertTrue(patchedPlain.contains("uniform float chromatic;"));
        assertTrue(patchedPlain.contains("float2 refr = float2(uv) - float2(fragCoord);"));
        assertNull(LiquidGlass.patchAgslShader(patchedPlain));

        String patchedArrow = LiquidGlass.patchAgslShader(SAMPLE_ARROW_AGSL);
        assertNotNull(patchedArrow);
        assertTrue(patchedArrow.contains("uniform float chromatic;"));
        assertNull(LiquidGlass.patchAgslShader(patchedArrow));

        assertNull(LiquidGlass.patchAgslShader(null));
        assertNull(LiquidGlass.patchAgslShader("half4 main(float2 c) { return half4(1.0); }"));
    }

    @Test
    public void presetsMatchExactConfigurations() {
        assertEquals(LiquidGlass.PRESET_DEFAULT, LiquidGlass.detectActivePreset(100, 100, 100, 150, 0, 100));
        assertEquals(LiquidGlass.PRESET_IOS26, LiquidGlass.detectActivePreset(55, 120, 140, 165, 35, 80));
        assertEquals(LiquidGlass.PRESET_CRYSTAL, LiquidGlass.detectActivePreset(40, 155, 175, 200, 70, 70));
        assertEquals(LiquidGlass.PRESET_SUBTLE, LiquidGlass.detectActivePreset(75, 90, 115, 145, 15, 90));
        assertEquals(LiquidGlass.PRESET_CUSTOM, LiquidGlass.detectActivePreset(60, 120, 140, 165, 35, 80));
        assertEquals(LiquidGlass.PRESET_CUSTOM, LiquidGlass.detectActivePreset(55, 120, 140, 165, 35, 75));

        assertTrue(LiquidGlass.isDefaultTuning(100, 100, 100, 150, 0, 100, false));
        assertFalse(LiquidGlass.isDefaultTuning(100, 100, 100, 150, 0, 100, true));
        assertFalse(LiquidGlass.isDefaultTuning(100, 100, 100, 150, 0, 80, false));
        assertFalse(LiquidGlass.isDefaultTuning(55, 120, 140, 165, 35, 80, false));
    }

    @Test
    public void resumeRefreshPolicyTriggersOnColdStartOverrideAndConfigChangesOnly() {
        assertFalse(LiquidGlass.hasActiveOverride(LiquidGlass.MODE_DEFAULT, true));
        assertTrue(LiquidGlass.hasActiveOverride(LiquidGlass.MODE_DEFAULT, false));
        assertTrue(LiquidGlass.hasActiveOverride(LiquidGlass.MODE_ON, true));
        assertTrue(LiquidGlass.hasActiveOverride(LiquidGlass.MODE_OFF, true));
        assertTrue(LiquidGlass.hasActiveOverride(LiquidGlass.MODE_NO_BLUR, true));

        // Cold start without any override: no redundant refresh
        assertFalse(LiquidGlass.shouldRefreshOnResume(false, null, 1));
        // Cold start with active override: refresh on first resume after views attach
        assertTrue(LiquidGlass.shouldRefreshOnResume(true, null, 1));
        // Subsequent resume with unchanged generation: skip
        assertFalse(LiquidGlass.shouldRefreshOnResume(true, 2, 2));
        // Resume after live settings change (including reverting back to default): refresh once
        assertTrue(LiquidGlass.shouldRefreshOnResume(true, 2, 3));
        assertTrue(LiquidGlass.shouldRefreshOnResume(false, 2, 3));
        // Unseen fragment resuming after a live toggle from default -> custom: refresh once
        assertTrue(LiquidGlass.shouldRefreshOnResume(true, null, 2));
        assertTrue(LiquidGlass.shouldRefreshOnResume(false, null, 2));
        // Invalid generation
        assertFalse(LiquidGlass.shouldRefreshOnResume(true, null, 0));
    }
}
