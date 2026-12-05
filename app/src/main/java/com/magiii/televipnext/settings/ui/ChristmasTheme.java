package com.magiii.televipnext.settings.ui;

import android.content.Context;
import android.provider.Settings;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;

import java.util.Calendar;

/**
 * Central seasonal controller for TeleVip Next's Christmas atmosphere.
 * Defaults to {@link #MODE_AUTO} (active December 1 through January 5), while allowing users
 * to force it always on ({@link #MODE_ON}) or disable it completely ({@link #MODE_OFF}).
 */
public final class ChristmasTheme {

    public static final int MODE_AUTO = 0;
    public static final int MODE_ON = 1;
    public static final int MODE_OFF = 2;

    private ChristmasTheme() {}

    public static int getMode() {
        if (!ConfigPreferences.isInitialized()) {
            return MODE_AUTO;
        }
        return clampMode(ConfigPreferences.getInt(Keys.ChristmasMode));
    }

    public static void setMode(int mode) {
        if (ConfigPreferences.isInitialized()) {
            ConfigPreferences.putInt(Keys.ChristmasMode, clampMode(mode));
        }
    }

    static int clampMode(int mode) {
        if (mode == MODE_ON || mode == MODE_OFF) {
            return mode;
        }
        return MODE_AUTO;
    }

    /**
     * Returns {@code true} during the winter holiday season (December 1 through January 5).
     *
     * @param month1Based 1 = January .. 12 = December
     * @param dayOfMonth  1..31
     */
    public static boolean isChristmasSeason(int month1Based, int dayOfMonth) {
        if (month1Based == 12) {
            return dayOfMonth >= 1 && dayOfMonth <= 31;
        }
        return month1Based == 1 && dayOfMonth >= 1 && dayOfMonth <= 5;
    }

    static boolean isActive(int mode, int month1Based, int dayOfMonth) {
        int clean = clampMode(mode);
        if (clean == MODE_ON) return true;
        if (clean == MODE_OFF) return false;
        return isChristmasSeason(month1Based, dayOfMonth);
    }

    public static boolean isActive() {
        Calendar cal = Calendar.getInstance();
        int month1Based = cal.get(Calendar.MONTH) + 1;
        int dayOfMonth = cal.get(Calendar.DAY_OF_MONTH);
        return isActive(getMode(), month1Based, dayOfMonth);
    }

    public static String getModeLabelKey(int mode) {
        int clean = clampMode(mode);
        if (clean == MODE_ON) return Keys.ChristmasModeOn;
        if (clean == MODE_OFF) return Keys.ChristmasModeOff;
        return Keys.ChristmasModeAuto;
    }

    public static boolean isReducedMotion(Context context) {
        if (context == null) return false;
        try {
            float scale = Settings.Global.getFloat(
                    context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f);
            return scale <= 0.01f;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
