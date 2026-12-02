package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;

/**
 * Pluggable visual skin for all TeleVip-rendered surfaces (Settings, sheets, dialogs, banners).
 * Controls surface material (flat vs specular translucent glass), header/tab chrome, section
 * headers, and icon badge personality without duplicating any feature or state logic.
 */
public enum UiStyle {
    CLEAN(0, Keys.UiStyleClean),
    LIQUID_GLASS(1, Keys.UiStyleLiquidGlass),
    NEON_AURORA(2, Keys.UiStyleNeonAurora);

    public final int id;
    public final String labelKey;

    UiStyle(int id, String labelKey) {
        this.id = id;
        this.labelKey = labelKey;
    }

    public boolean usesFloatingChrome() {
        return this != CLEAN;
    }

    public boolean usesInsideSectionHeaders() {
        return this != CLEAN;
    }

    public boolean usesSolidBadges() {
        return this != CLEAN;
    }

    public float cardRadiusDp() {
        return usesFloatingChrome() ? 22f : 16f;
    }

    public float dialogRadiusDp() {
        return usesFloatingChrome() ? 24f : 18f;
    }

    public float sheetTopRadiusDp() {
        return usesFloatingChrome() ? 28f : 24f;
    }

    public float pillRadiusDp() {
        return usesFloatingChrome() ? 16f : 10f;
    }

    public static UiStyle fromId(int id) {
        for (UiStyle style : values()) {
            if (style.id == id) {
                return style;
            }
        }
        return CLEAN;
    }

    public static UiStyle current() {
        if (!ConfigPreferences.isInitialized()) {
            return CLEAN;
        }
        return fromId(ConfigPreferences.getInt(Keys.UiStyle));
    }

    public static void setCurrent(UiStyle style) {
        if (style != null && ConfigPreferences.isInitialized()) {
            ConfigPreferences.putInt(Keys.UiStyle, style.id);
        }
    }
}
