package com.magiii.televipnext.settings.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Self-contained multi-style UI primitives, programmatic icons, segmented tab bar,
 * and iOS-inspired pill switch drawn directly on Canvas so it works cleanly inside any
 * hooked Telegram client Context without relying on module R.drawable resources.
 */
public final class UiDesign {

    public static final int ICON_GHOST = 1;
    public static final int ICON_MESSAGES = 2;
    public static final int ICON_MEDIA = 3;
    public static final int ICON_CONNECTIONS = 4;
    public static final int ICON_UI = 5;
    public static final int ICON_STORIES = 6;
    public static final int ICON_SPARKLES = 7;
    public static final int ICON_TELEGRAM = 8;
    public static final int ICON_RESTART = 9;
    public static final int ICON_CODE = 10;
    public static final int ICON_UPDATE = 11;
    public static final int ICON_LANGUAGE = 12;
    public static final int ICON_GLASS = 13;
    public static final int ICON_EXPERIMENTAL = 14;
    public static final int ICON_PREMIUM = 15;
    public static final int ICON_DEVICES = 16;
    public static final int ICON_BUG = 17;
    public static final int ICON_VAULT = 18;
    public static final int ICON_BACKUP = 19;

    private UiDesign() {}

    public static final class Palette {
        public final UiStyle style;
        public final boolean light;
        public final float cardRadiusDp;
        public final float dialogRadiusDp;
        public final float sheetTopRadiusDp;
        public final float pillRadiusDp;
        public final boolean usesFloatingChrome;
        public final boolean usesInsideSectionHeaders;
        public final boolean usesSolidBadges;

        public final int baseBg;
        public final int glowTopLeft;
        public final int glowMidRight;
        public final int glowBottomLeft;
        public final int scrimTop;
        public final int scrimMid;

        public final int cardFillTop;
        public final int cardFillBottom;
        public final int cardBorderTop;
        public final int cardBorderBottom;
        public final int dialogFillTop;
        public final int dialogFillBottom;

        public final int pillFillTop;
        public final int pillFillBottom;
        public final int pillBorderTop;
        public final int pillBorderBottom;
        public final int tabThumbFill;
        public final int tabThumbBorder;

        public final int textPrimary;
        public final int textSecondary;
        public final int textMuted;
        public final int textDisabled;
        public final int textDisabledSub;
        public final int accentBlue;
        public final int accentSoft;
        public final int nativeChipBg;
        public final int nativeChipBorder;
        public final int nativeChipText;
        public final int nativeChipOnBg;
        public final int nativeChipOnBorder;
        public final int nativeChipOnText;
        public final int nativeChipConflictBg;
        public final int nativeChipConflictBorder;
        public final int nativeChipConflictText;
        public final int nativeChipOffBg;
        public final int nativeChipOffBorder;
        public final int nativeChipOffText;
        public final int nativeMutedPillBg;
        public final int restartBadgeBg;
        public final int restartBadgeBorder;
        public final int restartBadgeText;
        public final int divider;
        public final int ripple;

        public final int switchOnStart;
        public final int switchOnEnd;
        public final int switchOff;
        public final int switchDisabledTrack;
        public final int switchDisabledThumb;

        private Palette(boolean light, UiStyle style) {
            this.style = style != null ? style : UiStyle.CLEAN;
            this.light = light;
            this.usesFloatingChrome = this.style.usesFloatingChrome();
            this.usesInsideSectionHeaders = this.style.usesInsideSectionHeaders();
            this.usesSolidBadges = this.style.usesSolidBadges();
            this.cardRadiusDp = this.style.cardRadiusDp();
            this.dialogRadiusDp = this.style.dialogRadiusDp();
            this.sheetTopRadiusDp = this.style.sheetTopRadiusDp();
            this.pillRadiusDp = this.style.pillRadiusDp();

            if (this.style == UiStyle.LIQUID_GLASS) {
                if (light) {
                    baseBg = Color.rgb(238, 243, 250);
                    glowTopLeft = Color.argb(175, 198, 229, 255);
                    glowMidRight = Color.argb(165, 221, 214, 252);
                    glowBottomLeft = Color.argb(150, 206, 240, 246);
                    scrimTop = Color.argb(235, 238, 243, 250);
                    scrimMid = Color.argb(170, 238, 243, 250);

                    cardFillTop = Color.argb(232, 255, 255, 255);
                    cardFillBottom = Color.argb(214, 248, 251, 255);
                    cardBorderTop = Color.argb(255, 255, 255, 255);
                    cardBorderBottom = Color.argb(30, 15, 30, 60);
                    dialogFillTop = Color.argb(252, 252, 253, 255);
                    dialogFillBottom = Color.argb(250, 241, 246, 252);

                    pillFillTop = Color.argb(210, 255, 255, 255);
                    pillFillBottom = Color.argb(175, 238, 243, 250);
                    pillBorderTop = Color.argb(255, 255, 255, 255);
                    pillBorderBottom = Color.argb(32, 15, 30, 60);
                    tabThumbFill = Color.argb(245, 255, 255, 255);
                    tabThumbBorder = Color.argb(26, 0, 20, 50);

                    textPrimary = Color.rgb(18, 24, 34);
                    textSecondary = Color.rgb(100, 112, 128);
                    textMuted = Color.rgb(130, 140, 155);
                    textDisabled = Color.argb(122, 18, 24, 34);
                    textDisabledSub = Color.argb(128, 100, 112, 128);
                    accentBlue = Color.rgb(28, 128, 232);
                    accentSoft = Color.argb(26, 28, 128, 232);
                    nativeChipBg = Color.argb(20, 28, 128, 232);
                    nativeChipBorder = Color.argb(34, 28, 128, 232);
                    nativeChipText = Color.rgb(24, 98, 182);
                    nativeChipOnBg = Color.argb(28, 22, 163, 74);
                    nativeChipOnBorder = Color.argb(72, 22, 163, 74);
                    nativeChipOnText = Color.rgb(16, 108, 52);
                    nativeChipConflictBg = Color.argb(28, 220, 38, 38);
                    nativeChipConflictBorder = Color.argb(76, 220, 38, 38);
                    nativeChipConflictText = Color.rgb(200, 30, 30);
                    nativeChipOffBg = Color.argb(20, 100, 116, 139);
                    nativeChipOffBorder = Color.argb(44, 100, 116, 139);
                    nativeChipOffText = Color.rgb(88, 100, 116);
                    nativeMutedPillBg = Color.argb(26, 120, 130, 145);
                    restartBadgeBg = Color.argb(36, 235, 138, 24);
                    restartBadgeBorder = Color.argb(82, 235, 138, 24);
                    restartBadgeText = Color.rgb(176, 92, 12);
                    divider = Color.argb(18, 15, 25, 45);
                    ripple = Color.argb(20, 0, 0, 0);

                    switchOnStart = Color.rgb(42, 148, 245);
                    switchOnEnd = Color.rgb(74, 174, 255);
                    switchOff = Color.argb(56, 120, 130, 145);
                    switchDisabledTrack = Color.argb(30, 120, 130, 145);
                    switchDisabledThumb = Color.argb(170, 255, 255, 255);
                } else {
                    baseBg = Color.rgb(14, 21, 31);
                    glowTopLeft = Color.argb(165, 21, 56, 74);
                    glowMidRight = Color.argb(150, 38, 32, 78);
                    glowBottomLeft = Color.argb(145, 16, 52, 60);
                    scrimTop = Color.argb(236, 15, 23, 34);
                    scrimMid = Color.argb(175, 15, 23, 34);

                    cardFillTop = Color.argb(192, 27, 36, 48);
                    cardFillBottom = Color.argb(172, 21, 29, 39);
                    cardBorderTop = Color.argb(56, 255, 255, 255);
                    cardBorderBottom = Color.argb(18, 255, 255, 255);
                    dialogFillTop = Color.argb(252, 26, 35, 48);
                    dialogFillBottom = Color.argb(250, 20, 28, 39);

                    pillFillTop = Color.argb(172, 46, 56, 70);
                    pillFillBottom = Color.argb(142, 34, 43, 55);
                    pillBorderTop = Color.argb(72, 255, 255, 255);
                    pillBorderBottom = Color.argb(22, 255, 255, 255);
                    tabThumbFill = Color.argb(155, 84, 96, 112);
                    tabThumbBorder = Color.argb(74, 255, 255, 255);

                    textPrimary = Color.rgb(242, 246, 252);
                    textSecondary = Color.rgb(154, 167, 184);
                    textMuted = Color.rgb(122, 135, 152);
                    textDisabled = Color.argb(122, 242, 246, 252);
                    textDisabledSub = Color.argb(128, 154, 167, 184);
                    accentBlue = Color.rgb(88, 178, 255);
                    accentSoft = Color.argb(36, 88, 178, 255);
                    nativeChipBg = Color.argb(30, 88, 178, 255);
                    nativeChipBorder = Color.argb(46, 88, 178, 255);
                    nativeChipText = Color.rgb(122, 190, 252);
                    nativeChipOnBg = Color.argb(42, 52, 211, 153);
                    nativeChipOnBorder = Color.argb(90, 52, 211, 153);
                    nativeChipOnText = Color.rgb(74, 222, 128);
                    nativeChipConflictBg = Color.argb(46, 248, 113, 113);
                    nativeChipConflictBorder = Color.argb(96, 248, 113, 113);
                    nativeChipConflictText = Color.rgb(252, 129, 129);
                    nativeChipOffBg = Color.argb(30, 148, 163, 184);
                    nativeChipOffBorder = Color.argb(54, 148, 163, 184);
                    nativeChipOffText = Color.rgb(154, 167, 184);
                    nativeMutedPillBg = Color.argb(30, 160, 175, 195);
                    restartBadgeBg = Color.argb(46, 255, 179, 64);
                    restartBadgeBorder = Color.argb(105, 255, 179, 64);
                    restartBadgeText = Color.rgb(255, 200, 92);
                    divider = Color.argb(22, 255, 255, 255);
                    ripple = Color.argb(28, 255, 255, 255);

                    switchOnStart = Color.rgb(54, 156, 246);
                    switchOnEnd = Color.rgb(92, 184, 255);
                    switchOff = Color.argb(66, 160, 175, 195);
                    switchDisabledTrack = Color.argb(34, 160, 175, 195);
                    switchDisabledThumb = Color.argb(125, 230, 238, 248);
                }
            } else if (this.style == UiStyle.NEON_AURORA) {
                if (light) {
                    baseBg = Color.rgb(245, 241, 252);
                    glowTopLeft = Color.argb(175, 218, 192, 255);
                    glowMidRight = Color.argb(160, 255, 198, 232);
                    glowBottomLeft = Color.argb(150, 186, 236, 255);
                    scrimTop = Color.argb(236, 245, 241, 252);
                    scrimMid = Color.argb(172, 245, 241, 252);

                    cardFillTop = Color.argb(236, 255, 255, 255);
                    cardFillBottom = Color.argb(218, 250, 245, 255);
                    cardBorderTop = Color.argb(255, 255, 255, 255);
                    cardBorderBottom = Color.argb(38, 124, 58, 237);
                    dialogFillTop = Color.argb(252, 254, 252, 255);
                    dialogFillBottom = Color.argb(250, 245, 240, 255);

                    pillFillTop = Color.argb(215, 255, 255, 255);
                    pillFillBottom = Color.argb(182, 243, 236, 254);
                    pillBorderTop = Color.argb(255, 255, 255, 255);
                    pillBorderBottom = Color.argb(38, 124, 58, 237);
                    tabThumbFill = Color.argb(248, 255, 255, 255);
                    tabThumbBorder = Color.argb(34, 124, 58, 237);

                    textPrimary = Color.rgb(24, 16, 42);
                    textSecondary = Color.rgb(104, 92, 130);
                    textMuted = Color.rgb(138, 126, 162);
                    textDisabled = Color.argb(122, 24, 16, 42);
                    textDisabledSub = Color.argb(128, 104, 92, 130);
                    accentBlue = Color.rgb(124, 58, 237);
                    accentSoft = Color.argb(26, 124, 58, 237);
                    nativeChipBg = Color.argb(20, 124, 58, 237);
                    nativeChipBorder = Color.argb(36, 124, 58, 237);
                    nativeChipText = Color.rgb(109, 40, 217);
                    nativeChipOnBg = Color.argb(28, 22, 163, 74);
                    nativeChipOnBorder = Color.argb(72, 22, 163, 74);
                    nativeChipOnText = Color.rgb(16, 108, 52);
                    nativeChipConflictBg = Color.argb(28, 220, 38, 38);
                    nativeChipConflictBorder = Color.argb(76, 220, 38, 38);
                    nativeChipConflictText = Color.rgb(200, 30, 30);
                    nativeChipOffBg = Color.argb(20, 104, 92, 130);
                    nativeChipOffBorder = Color.argb(44, 104, 92, 130);
                    nativeChipOffText = Color.rgb(92, 80, 118);
                    nativeMutedPillBg = Color.argb(26, 124, 58, 237);
                    restartBadgeBg = Color.argb(34, 236, 72, 153);
                    restartBadgeBorder = Color.argb(76, 236, 72, 153);
                    restartBadgeText = Color.rgb(190, 24, 93);
                    divider = Color.argb(20, 76, 29, 149);
                    ripple = Color.argb(20, 124, 58, 237);

                    switchOnStart = Color.rgb(124, 58, 237);
                    switchOnEnd = Color.rgb(236, 72, 153);
                    switchOff = Color.argb(56, 120, 112, 145);
                    switchDisabledTrack = Color.argb(30, 120, 112, 145);
                    switchDisabledThumb = Color.argb(170, 255, 255, 255);
                } else {
                    baseBg = Color.rgb(5, 6, 11);
                    glowTopLeft = Color.argb(155, 98, 36, 180);
                    glowMidRight = Color.argb(130, 170, 32, 118);
                    glowBottomLeft = Color.argb(135, 14, 116, 144);
                    scrimTop = Color.argb(242, 6, 7, 13);
                    scrimMid = Color.argb(180, 6, 7, 13);

                    cardFillTop = Color.argb(206, 18, 20, 34);
                    cardFillBottom = Color.argb(188, 12, 14, 24);
                    cardBorderTop = Color.argb(72, 210, 185, 255);
                    cardBorderBottom = Color.argb(24, 167, 139, 250);
                    dialogFillTop = Color.argb(252, 20, 22, 36);
                    dialogFillBottom = Color.argb(250, 13, 15, 26);

                    pillFillTop = Color.argb(184, 34, 36, 56);
                    pillFillBottom = Color.argb(156, 22, 24, 40);
                    pillBorderTop = Color.argb(78, 210, 185, 255);
                    pillBorderBottom = Color.argb(26, 167, 139, 250);
                    tabThumbFill = Color.argb(176, 74, 58, 118);
                    tabThumbBorder = Color.argb(84, 210, 185, 255);

                    textPrimary = Color.rgb(245, 243, 255);
                    textSecondary = Color.rgb(164, 158, 192);
                    textMuted = Color.rgb(124, 118, 152);
                    textDisabled = Color.argb(122, 245, 243, 255);
                    textDisabledSub = Color.argb(128, 164, 158, 192);
                    accentBlue = Color.rgb(176, 132, 255);
                    accentSoft = Color.argb(38, 176, 132, 255);
                    nativeChipBg = Color.argb(32, 176, 132, 255);
                    nativeChipBorder = Color.argb(52, 176, 132, 255);
                    nativeChipText = Color.rgb(196, 166, 255);
                    nativeChipOnBg = Color.argb(42, 52, 211, 153);
                    nativeChipOnBorder = Color.argb(90, 52, 211, 153);
                    nativeChipOnText = Color.rgb(74, 222, 128);
                    nativeChipConflictBg = Color.argb(46, 248, 113, 113);
                    nativeChipConflictBorder = Color.argb(96, 248, 113, 113);
                    nativeChipConflictText = Color.rgb(252, 129, 129);
                    nativeChipOffBg = Color.argb(30, 164, 158, 192);
                    nativeChipOffBorder = Color.argb(54, 164, 158, 192);
                    nativeChipOffText = Color.rgb(164, 158, 192);
                    nativeMutedPillBg = Color.argb(32, 176, 132, 255);
                    restartBadgeBg = Color.argb(44, 244, 114, 182);
                    restartBadgeBorder = Color.argb(102, 244, 114, 182);
                    restartBadgeText = Color.rgb(249, 168, 212);
                    divider = Color.argb(26, 210, 185, 255);
                    ripple = Color.argb(30, 210, 185, 255);

                    switchOnStart = Color.rgb(139, 92, 246);
                    switchOnEnd = Color.rgb(236, 72, 153);
                    switchOff = Color.argb(68, 138, 132, 172);
                    switchDisabledTrack = Color.argb(34, 138, 132, 172);
                    switchDisabledThumb = Color.argb(135, 235, 232, 255);
                }
            } else {
                // UiStyle.CLEAN — Porcelain & Obsidian Tactile UI
                if (light) {
                    baseBg = Color.rgb(242, 243, 245);
                    glowTopLeft = Color.TRANSPARENT;
                    glowMidRight = Color.TRANSPARENT;
                    glowBottomLeft = Color.TRANSPARENT;
                    scrimTop = Color.rgb(255, 255, 255);
                    scrimMid = Color.rgb(255, 255, 255);

                    cardFillTop = Color.rgb(255, 255, 255);
                    cardFillBottom = Color.rgb(255, 255, 255);
                    cardBorderTop = Color.argb(18, 0, 0, 0);
                    cardBorderBottom = Color.argb(18, 0, 0, 0);
                    dialogFillTop = cardFillTop;
                    dialogFillBottom = cardFillBottom;

                    pillFillTop = Color.rgb(235, 238, 242);
                    pillFillBottom = Color.rgb(235, 238, 242);
                    pillBorderTop = Color.argb(14, 0, 0, 0);
                    pillBorderBottom = Color.argb(14, 0, 0, 0);
                    tabThumbFill = Color.rgb(255, 255, 255);
                    tabThumbBorder = Color.argb(18, 0, 0, 0);

                    textPrimary = Color.rgb(15, 20, 25);
                    textSecondary = Color.rgb(91, 101, 114);
                    textMuted = Color.rgb(133, 144, 158);
                    textDisabled = Color.argb(122, 15, 20, 25);
                    textDisabledSub = Color.argb(128, 91, 101, 114);
                    accentBlue = Color.rgb(0, 122, 255);
                    accentSoft = Color.argb(22, 0, 122, 255);
                    nativeChipBg = Color.argb(18, 0, 122, 255);
                    nativeChipBorder = Color.argb(32, 0, 122, 255);
                    nativeChipText = Color.rgb(0, 102, 214);
                    nativeChipOnBg = Color.argb(22, 22, 163, 74);
                    nativeChipOnBorder = Color.argb(56, 22, 163, 74);
                    nativeChipOnText = Color.rgb(16, 118, 56);
                    nativeChipConflictBg = Color.argb(22, 220, 38, 38);
                    nativeChipConflictBorder = Color.argb(56, 220, 38, 38);
                    nativeChipConflictText = Color.rgb(198, 34, 34);
                    nativeChipOffBg = Color.argb(16, 91, 101, 114);
                    nativeChipOffBorder = Color.argb(36, 91, 101, 114);
                    nativeChipOffText = Color.rgb(82, 92, 104);
                    nativeMutedPillBg = Color.rgb(235, 238, 242);
                    restartBadgeBg = Color.argb(26, 217, 119, 6);
                    restartBadgeBorder = Color.argb(64, 217, 119, 6);
                    restartBadgeText = Color.rgb(180, 83, 9);
                    divider = Color.argb(18, 0, 0, 0);
                    ripple = Color.argb(16, 0, 0, 0);

                    switchOnStart = Color.rgb(0, 122, 255);
                    switchOnEnd = Color.rgb(0, 122, 255);
                    switchOff = Color.rgb(209, 214, 221);
                    switchDisabledTrack = Color.rgb(228, 231, 236);
                    switchDisabledThumb = Color.rgb(255, 255, 255);
                } else {
                    baseBg = Color.rgb(13, 16, 20);
                    glowTopLeft = Color.TRANSPARENT;
                    glowMidRight = Color.TRANSPARENT;
                    glowBottomLeft = Color.TRANSPARENT;
                    scrimTop = Color.rgb(20, 25, 32);
                    scrimMid = Color.rgb(20, 25, 32);

                    cardFillTop = Color.rgb(22, 27, 34);
                    cardFillBottom = Color.rgb(22, 27, 34);
                    cardBorderTop = Color.argb(22, 255, 255, 255);
                    cardBorderBottom = Color.argb(22, 255, 255, 255);
                    dialogFillTop = cardFillTop;
                    dialogFillBottom = cardFillBottom;

                    pillFillTop = Color.rgb(31, 38, 48);
                    pillFillBottom = Color.rgb(31, 38, 48);
                    pillBorderTop = Color.argb(16, 255, 255, 255);
                    pillBorderBottom = Color.argb(16, 255, 255, 255);
                    tabThumbFill = Color.rgb(42, 51, 64);
                    tabThumbBorder = Color.argb(24, 255, 255, 255);

                    textPrimary = Color.rgb(240, 243, 247);
                    textSecondary = Color.rgb(139, 149, 165);
                    textMuted = Color.rgb(104, 115, 133);
                    textDisabled = Color.argb(122, 240, 243, 247);
                    textDisabledSub = Color.argb(128, 139, 149, 165);
                    accentBlue = Color.rgb(59, 158, 255);
                    accentSoft = Color.argb(30, 59, 158, 255);
                    nativeChipBg = Color.argb(24, 59, 158, 255);
                    nativeChipBorder = Color.argb(42, 59, 158, 255);
                    nativeChipText = Color.rgb(108, 182, 255);
                    nativeChipOnBg = Color.argb(30, 52, 211, 153);
                    nativeChipOnBorder = Color.argb(72, 52, 211, 153);
                    nativeChipOnText = Color.rgb(74, 222, 128);
                    nativeChipConflictBg = Color.argb(34, 248, 113, 113);
                    nativeChipConflictBorder = Color.argb(78, 248, 113, 113);
                    nativeChipConflictText = Color.rgb(252, 129, 129);
                    nativeChipOffBg = Color.argb(24, 139, 149, 165);
                    nativeChipOffBorder = Color.argb(46, 139, 149, 165);
                    nativeChipOffText = Color.rgb(154, 165, 180);
                    nativeMutedPillBg = Color.rgb(31, 38, 48);
                    restartBadgeBg = Color.argb(34, 245, 158, 11);
                    restartBadgeBorder = Color.argb(80, 245, 158, 11);
                    restartBadgeText = Color.rgb(251, 191, 36);
                    divider = Color.argb(20, 255, 255, 255);
                    ripple = Color.argb(22, 255, 255, 255);

                    switchOnStart = Color.rgb(59, 158, 255);
                    switchOnEnd = Color.rgb(59, 158, 255);
                    switchOff = Color.rgb(48, 57, 70);
                    switchDisabledTrack = Color.rgb(35, 42, 52);
                    switchDisabledThumb = Color.argb(150, 240, 243, 247);
                }
            }
        }

        public static Palette of(boolean light) {
            return of(light, UiStyle.current());
        }

        public static Palette of(boolean light, UiStyle style) {
            return new Palette(light, style);
        }
    }

    public static Drawable createAuroraBackground(Palette p) {
        return createAuroraBackground(p, true);
    }

    public static Drawable createAuroraBackground(Palette p, boolean allowFestive) {
        boolean festive = allowFestive && ChristmasTheme.isActive();
        if (!p.usesFloatingChrome) {
            return festive ? ChristmasDecor.createCleanFestiveBackdrop(p) : new ColorDrawable(p.baseBg);
        }
        return new AuroraDrawable(p, festive);
    }

    public static Drawable createTopScrimDrawable(Palette p) {
        if (!p.usesFloatingChrome) {
            return new ColorDrawable(p.scrimTop);
        }
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{p.scrimTop, p.scrimMid, Color.TRANSPARENT}
        );
    }

    public static Drawable createCardDrawable(Palette p, float radiusPx) {
        if (!p.usesFloatingChrome) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(p.cardFillTop);
            d.setCornerRadius(radiusPx);
            d.setStroke(Math.max(1, Math.min(2, Math.round(radiusPx * 0.04f))), p.cardBorderTop);
            return d;
        }
        return new SpecularGlassDrawable(
                p.cardFillTop, p.cardFillBottom,
                p.cardBorderTop, p.cardBorderBottom,
                radiusPx, Math.max(1.5f, radiusPx * 0.048f)
        );
    }

    public static Drawable createDialogDrawable(Palette p, float radiusPx) {
        if (!p.usesFloatingChrome) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(p.dialogFillTop);
            d.setCornerRadius(radiusPx);
            d.setStroke(Math.max(1, Math.min(2, Math.round(radiusPx * 0.04f))), p.cardBorderTop);
            return d;
        }
        return new SpecularGlassDrawable(
                p.dialogFillTop, p.dialogFillBottom,
                p.cardBorderTop, p.cardBorderBottom,
                radiusPx, Math.max(1.5f, radiusPx * 0.048f)
        );
    }

    public static Drawable createPillDrawable(Palette p, float radiusPx) {
        if (!p.usesFloatingChrome) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(p.pillFillTop);
            d.setCornerRadius(radiusPx);
            d.setStroke(Math.max(1, Math.min(2, Math.round(radiusPx * 0.05f))), p.pillBorderTop);
            return d;
        }
        return new SpecularGlassDrawable(
                p.pillFillTop, p.pillFillBottom,
                p.pillBorderTop, p.pillBorderBottom,
                radiusPx, Math.max(1.5f, radiusPx * 0.055f)
        );
    }

    public static Drawable createPrimaryButtonDrawable(Palette p, float radiusPx) {
        final GradientDrawable d;
        if (p.switchOnStart != p.switchOnEnd) {
            d = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{p.switchOnStart, p.switchOnEnd});
        } else {
            d = new GradientDrawable();
            d.setColor(p.accentBlue);
        }
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static Drawable createFloatingToastDrawable(Palette p, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(radiusPx);
        int strokeW = Math.max(1, Math.min(3, Math.round(radiusPx * 0.05f)));
        if (p.style == UiStyle.NEON_AURORA) {
            d.setColor(Color.argb(242, 20, 16, 36));
            d.setStroke(strokeW, Color.argb(82, 196, 166, 255));
        } else if (p.style == UiStyle.LIQUID_GLASS) {
            d.setColor(Color.argb(236, 18, 28, 42));
            d.setStroke(strokeW, Color.argb(58, 255, 255, 255));
        } else {
            d.setColor(Color.argb(238, 20, 25, 32));
            d.setStroke(strokeW, Color.argb(38, 255, 255, 255));
        }
        return d;
    }

    public static Drawable createInsetSurfaceDrawable(Palette p, float radiusPx) {
        if (!p.usesFloatingChrome) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(p.baseBg);
            d.setCornerRadius(radiusPx);
            d.setStroke(Math.max(1, Math.min(2, Math.round(radiusPx * 0.06f))), p.divider);
            return d;
        }
        return createPillDrawable(p, radiusPx);
    }

    public static Drawable createPillRippleOverlay(int rippleColor, float radiusPx) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask);
    }

    public static RippleDrawable createRowRipple(int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask);
    }

    public static int devBadgeTextColor(Palette p) {
        return (p != null && p.light) ? Color.rgb(180, 83, 9) : Color.rgb(251, 191, 36);
    }

    public static int devBadgeBgColor(Palette p) {
        return Color.argb((p != null && p.light) ? 34 : 44, 245, 158, 11);
    }

    /**
     * Attaches a subtle tactile press-scale spring animation to a pill or circle button.
     */
    public static void attachPressScale(View view) {
        view.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
    }

    /**
     * Creates a 32dp circular close button: borderless ripple in Clean mode,
     * specular floating glass pill in Liquid Glass / Neon Aurora modes.
     */
    public static ImageView createCloseCircleButton(Context context, Palette p, Runnable onClick) {
        return createHeaderCircleButton(context, p, UiIcons.closeIcon(p.textSecondary), onClick);
    }

    /**
     * Creates a 32dp circular back button styled identically to {@link #createCloseCircleButton}.
     */
    public static ImageView createBackCircleButton(Context context, Palette p, Runnable onClick) {
        return createHeaderCircleButton(context, p, UiIcons.backArrow(p.textSecondary), onClick);
    }

    private static ImageView createHeaderCircleButton(
            Context context, Palette p, Drawable icon, Runnable onClick) {
        ImageView btn = new ImageView(context);
        btn.setImageDrawable(icon);
        btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = dp(context, p.usesFloatingChrome ? 9 : 8);
        btn.setPadding(pad, pad, pad, pad);
        if (p.usesFloatingChrome) {
            btn.setBackground(createPillDrawable(p, dp(context, 16)));
            btn.setForeground(createPillRippleOverlay(p.ripple, dp(context, 16)));
        } else {
            btn.setBackground(createPillRippleOverlay(p.ripple, dp(context, 16)));
        }
        attachPressScale(btn);
        if (onClick != null) {
            btn.setOnClickListener(v -> onClick.run());
        }
        return btn;
    }

    public static final class ValuePillBadge {
        public final LinearLayout root;
        public final TextView label;
        public final ImageView chevron;

        ValuePillBadge(LinearLayout root, TextView label, ImageView chevron) {
            this.root = root;
            this.label = label;
            this.chevron = chevron;
        }
    }

    /**
     * Compact accent pill with a rotating chevron indicator for inline-expandable rows.
     */
    public static ValuePillBadge createExpandableValuePill(
            Context context, Palette p, String text, boolean rtl) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(context, 10), dp(context, 4), dp(context, 8), dp(context, 4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(p.accentSoft);
        bg.setCornerRadius(dp(context, 10));
        box.setBackground(bg);

        TextView labelTv = new TextView(context);
        labelTv.setText(text);
        labelTv.setTextColor(p.accentBlue);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        labelTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelTv.setSingleLine(true);

        ImageView chevIv = new ImageView(context);
        chevIv.setImageDrawable(UiIcons.chevronDown(p.accentBlue));
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(context, 13), dp(context, 13));

        if (rtl) {
            chevLp.rightMargin = dp(context, 4);
            box.addView(chevIv, chevLp);
            box.addView(labelTv);
        } else {
            chevLp.leftMargin = dp(context, 4);
            box.addView(labelTv);
            box.addView(chevIv, chevLp);
        }
        return new ValuePillBadge(box, labelTv, chevIv);
    }

    /**
     * Compact capsule count pill (e.g. "0/2 ⌄") placed inline beside an expandable switch title.
     */
    public static ValuePillBadge createCompactExpandableCountPill(
            Context context, Palette p, String text, boolean rtl) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        int padStart = dp(context, 8);
        int padEnd = dp(context, 6);
        int padV = dp(context, 3);
        box.setPadding(rtl ? padEnd : padStart, padV, rtl ? padStart : padEnd, padV);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(p.accentSoft);
        bg.setCornerRadius(dp(context, 11));
        box.setBackground(bg);

        TextView labelTv = new TextView(context);
        labelTv.setText(text);
        labelTv.setTextColor(p.accentBlue);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        labelTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelTv.setSingleLine(true);
        labelTv.setIncludeFontPadding(false);

        ImageView chevIv = new ImageView(context);
        chevIv.setImageDrawable(UiIcons.chevronDown(p.accentBlue));
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(context, 11), dp(context, 11));

        if (rtl) {
            chevLp.rightMargin = dp(context, 3);
            box.addView(chevIv, chevLp);
            box.addView(labelTv);
        } else {
            chevLp.leftMargin = dp(context, 3);
            box.addView(labelTv);
            box.addView(chevIv, chevLp);
        }
        return new ValuePillBadge(box, labelTv, chevIv);
    }

    /**
     * Inline expandable horizontal option rail ("train car" picker) that smoothly slides open
     * directly below a setting row and auto-collapses after an option is selected.
     */
    public static final class ExpandableOptionTray extends LinearLayout {

        public interface OnOptionSelectListener {
            void onOptionSelected(int index, Runnable commitAndCollapse);
        }

        private final Palette palette;
        private final TextView[] segments;
        private final ImageView linkedChevron;
        private int selectedIndex;
        private boolean expanded = false;
        private ValueAnimator expandAnim;
        private Runnable pendingCollapse;
        private OnOptionSelectListener listener;

        public ExpandableOptionTray(
                Context ctx,
                String[] options,
                int initialIndex,
                Palette p,
                boolean rtl,
                ImageView linkedChevron) {
            super(ctx);
            this.palette = p;
            this.linkedChevron = linkedChevron;
            this.selectedIndex = Math.max(0, Math.min(initialIndex, Math.max(0, options.length - 1)));

            setOrientation(VERTICAL);
            setVisibility(View.GONE);
            setPadding(dp(ctx, 16), dp(ctx, 6), dp(ctx, 16), dp(ctx, 14));

            LinearLayout rail = new LinearLayout(ctx);
            rail.setOrientation(HORIZONTAL);
            rail.setGravity(Gravity.CENTER_VERTICAL);
            rail.setLayoutDirection(rtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);

            segments = new TextView[options.length];
            Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            float scaledDensity = ctx.getResources().getDisplayMetrics().scaledDensity;
            int minTextPx = Math.max(1, Math.round(9.5f * scaledDensity));
            int maxTextPx = Math.max(minTextPx + 1, Math.round(13f * scaledDensity));
            int gapPx = dp(ctx, 8);

            for (int i = 0; i < options.length; i++) {
                final int idx = i;
                TextView seg = new TextView(ctx);
                seg.setText(options[i]);
                seg.setGravity(Gravity.CENTER);
                seg.setMinHeight(dp(ctx, 38));
                seg.setPadding(dp(ctx, 8), dp(ctx, 9), dp(ctx, 8), dp(ctx, 9));
                seg.setMaxLines(1);
                seg.setEllipsize(TextUtils.TruncateAt.END);
                seg.setAutoSizeTextTypeUniformWithConfiguration(
                        minTextPx, maxTextPx, 1, TypedValue.COMPLEX_UNIT_PX);
                seg.setTypeface(mediumTf);
                attachPressScale(seg);
                seg.setOnClickListener(v -> {
                    if (idx == selectedIndex) {
                        setExpanded(false, true);
                        return;
                    }
                    if (listener != null) {
                        listener.onOptionSelected(idx, () -> {
                            setSelectedIndex(idx);
                            cancelPendingCollapse();
                            pendingCollapse = () -> {
                                pendingCollapse = null;
                                setExpanded(false, true);
                            };
                            postDelayed(pendingCollapse, 140L);
                        });
                    } else {
                        setSelectedIndex(idx);
                        setExpanded(false, true);
                    }
                });
                segments[i] = seg;

                LayoutParams segLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) {
                    segLp.setMarginStart(gapPx);
                }
                rail.addView(seg, segLp);
            }

            addView(rail, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            applySegmentStyles();
        }

        public void setOnOptionSelectListener(OnOptionSelectListener listener) {
            this.listener = listener;
        }

        public void setSelectedIndex(int index) {
            if (segments.length == 0) return;
            this.selectedIndex = Math.max(0, Math.min(index, segments.length - 1));
            applySegmentStyles();
        }

        public void toggle() {
            setExpanded(!expanded, true);
        }

        public void setExpanded(boolean expand, boolean animate) {
            cancelPendingCollapse();
            cancelExpandAnim();
            this.expanded = expand;

            if (linkedChevron != null) {
                linkedChevron.animate().cancel();
                if (animate) {
                    linkedChevron.animate().rotation(expand ? 180f : 0f).setDuration(180).start();
                } else {
                    linkedChevron.setRotation(expand ? 180f : 0f);
                }
            }

            ViewGroup.LayoutParams lp = getLayoutParams();
            if (lp == null) {
                lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
                setLayoutParams(lp);
            }

            if (!animate) {
                lp.height = LayoutParams.WRAP_CONTENT;
                setLayoutParams(lp);
                setAlpha(1f);
                setVisibility(expand ? View.VISIBLE : View.GONE);
                return;
            }

            if (expand) {
                int availW = 0;
                if (getParent() instanceof View) {
                    availW = ((View) getParent()).getWidth();
                }
                if (availW <= 0) {
                    availW = getResources().getDisplayMetrics().widthPixels - dp(getContext(), 28);
                }
                measure(
                        MeasureSpec.makeMeasureSpec(availW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                final int targetH = Math.max(1, getMeasuredHeight());

                lp.height = 0;
                setLayoutParams(lp);
                setAlpha(0f);
                setVisibility(View.VISIBLE);

                ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(200);
                anim.setInterpolator(new DecelerateInterpolator(2.0f));
                anim.addUpdateListener(a -> {
                    float t = (float) a.getAnimatedValue();
                    ViewGroup.LayoutParams p = getLayoutParams();
                    p.height = Math.round(targetH * t);
                    setLayoutParams(p);
                    setAlpha(t);
                });
                anim.addListener(new AnimatorListenerAdapter() {
                    private boolean cancelled = false;

                    @Override
                    public void onAnimationCancel(Animator animation) {
                        cancelled = true;
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (expandAnim == animation) {
                            expandAnim = null;
                        }
                        if (!cancelled) {
                            ViewGroup.LayoutParams p = getLayoutParams();
                            p.height = LayoutParams.WRAP_CONTENT;
                            setLayoutParams(p);
                            setAlpha(1f);
                        }
                    }
                });
                expandAnim = anim;
                anim.start();
            } else {
                final int startH = getHeight();
                if (startH <= 0) {
                    lp.height = LayoutParams.WRAP_CONTENT;
                    setLayoutParams(lp);
                    setAlpha(1f);
                    setVisibility(View.GONE);
                    return;
                }
                ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(180);
                anim.setInterpolator(new DecelerateInterpolator(2.0f));
                anim.addUpdateListener(a -> {
                    float t = (float) a.getAnimatedValue();
                    ViewGroup.LayoutParams p = getLayoutParams();
                    p.height = Math.max(0, Math.round(startH * (1f - t)));
                    setLayoutParams(p);
                    setAlpha(1f - t);
                });
                anim.addListener(new AnimatorListenerAdapter() {
                    private boolean cancelled = false;

                    @Override
                    public void onAnimationCancel(Animator animation) {
                        cancelled = true;
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (expandAnim == animation) {
                            expandAnim = null;
                        }
                        if (!cancelled) {
                            setVisibility(View.GONE);
                            ViewGroup.LayoutParams p = getLayoutParams();
                            p.height = LayoutParams.WRAP_CONTENT;
                            setLayoutParams(p);
                            setAlpha(1f);
                        }
                    }
                });
                expandAnim = anim;
                anim.start();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelPendingCollapse();
            cancelExpandAnim();
            super.onDetachedFromWindow();
        }

        private void cancelExpandAnim() {
            if (expandAnim != null) {
                ValueAnimator a = expandAnim;
                expandAnim = null;
                a.cancel();
            }
        }

        private void cancelPendingCollapse() {
            if (pendingCollapse != null) {
                removeCallbacks(pendingCollapse);
                pendingCollapse = null;
            }
        }

        private void applySegmentStyles() {
            float segR = dp(getContext(), palette.usesFloatingChrome ? 12 : 10);
            for (int i = 0; i < segments.length; i++) {
                TextView seg = segments[i];
                if (i == selectedIndex) {
                    seg.setBackground(createPrimaryButtonDrawable(palette, segR));
                    seg.setForeground(createPillRippleOverlay(Color.argb(46, 255, 255, 255), segR));
                    seg.setTextColor(Color.WHITE);
                } else {
                    seg.setBackground(createPillDrawable(palette, segR));
                    seg.setForeground(createPillRippleOverlay(palette.ripple, segR));
                    seg.setTextColor(palette.textSecondary);
                }
            }
        }
    }

    /**
     * Configures a bottom-sheet Dialog window for edge-to-edge rendering with transparent system bars.
     */
    public static void configureEdgeToEdgeSheetDialog(Dialog dialog, boolean light) {
        Window win = dialog.getWindow();
        if (win == null) {
            return;
        }
        win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        win.setDimAmount(light ? 0.26f : 0.48f);
        win.setStatusBarColor(Color.TRANSPARENT);
        win.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            win.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            win.setDecorFitsSystemWindows(false);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            win.getDecorView().setSystemUiVisibility(flags);
        }
    }

    /**
     * Updates navigation bar icon contrast on API 30+ once the sheet Dialog window is shown.
     */
    public static void applySheetSystemBarAppearance(Dialog dialog, boolean light) {
        Window win = dialog.getWindow();
        if (win != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController ic = win.getInsetsController();
            if (ic != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(light ? mask : 0, mask);
            }
        }
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * Ambient mesh/aurora backdrop with soft radial glows behind translucent glass cards.
     */
    private static final class AuroraDrawable extends Drawable {
        private final Palette p;
        private final boolean festive;
        private final Paint basePaint = new Paint();
        private final Paint glow1 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow3 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int cachedW = -1;
        private int cachedH = -1;

        AuroraDrawable(Palette p, boolean festive) {
            this.p = p;
            this.festive = festive;
            basePaint.setColor(p.baseBg);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            int w = bounds.width();
            int h = bounds.height();
            if (w <= 0 || h <= 0 || (w == cachedW && h == cachedH)) return;
            cachedW = w;
            cachedH = h;

            int c1 = p.glowTopLeft;
            int c2 = p.glowMidRight;
            int c3 = p.glowBottomLeft;
            if (festive) {
                if (p.light) {
                    c1 = Color.argb(170, 186, 232, 255); // Frost sky
                    c2 = Color.argb(135, 255, 212, 218); // Soft holiday rose-champagne
                    c3 = Color.argb(150, 194, 244, 224); // Pale winter pine-mint
                } else {
                    c1 = Color.argb(175, 16, 78, 62);    // Nordic evergreen pine
                    c2 = Color.argb(135, 118, 28, 46);   // Candlelit holiday crimson
                    c3 = Color.argb(155, 18, 62, 92);    // Frosty winter twilight
                }
            }

            float r1 = Math.max(w, h) * 0.65f;
            glow1.setShader(new RadialGradient(
                    w * 0.14f, h * 0.12f, r1,
                    new int[]{c1, Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));

            float r2 = Math.max(w, h) * 0.62f;
            glow2.setShader(new RadialGradient(
                    w * 0.92f, h * 0.42f, r2,
                    new int[]{c2, Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));

            float r3 = Math.max(w, h) * 0.68f;
            glow3.setShader(new RadialGradient(
                    w * 0.18f, h * 0.88f, r3,
                    new int[]{c3, Color.TRANSPARENT},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            canvas.drawRect(b, basePaint);
            if (cachedW > 0 && cachedH > 0) {
                canvas.save();
                canvas.translate(b.left, b.top);
                canvas.drawRect(0, 0, cachedW, cachedH, glow1);
                canvas.drawRect(0, 0, cachedW, cachedH, glow2);
                canvas.drawRect(0, 0, cachedW, cachedH, glow3);
                canvas.restore();
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * Rounded glass surface with vertical translucent gradient fill and top-lit specular border.
     */
    private static final class SpecularGlassDrawable extends Drawable {
        private final int fillTop;
        private final int fillBottom;
        private final int borderTop;
        private final int borderBottom;
        private final float radius;
        private final float strokeWidth;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int cachedH = -1;

        SpecularGlassDrawable(int fillTop, int fillBottom, int borderTop, int borderBottom,
                              float radius, float strokeWidth) {
            this.fillTop = fillTop;
            this.fillBottom = fillBottom;
            this.borderTop = borderTop;
            this.borderBottom = borderBottom;
            this.radius = radius;
            this.strokeWidth = strokeWidth;
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(strokeWidth);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            int h = bounds.height();
            if (h <= 0 || h == cachedH) return;
            cachedH = h;
            fillPaint.setShader(new LinearGradient(
                    0, bounds.top, 0, bounds.bottom,
                    fillTop, fillBottom, Shader.TileMode.CLAMP));
            strokePaint.setShader(new LinearGradient(
                    0, bounds.top, 0, bounds.bottom,
                    borderTop, borderBottom, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            float half = strokeWidth * 0.5f;
            rect.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            float r = Math.min(radius, Math.min(rect.width(), rect.height()) * 0.5f);
            canvas.drawRoundRect(rect, r, r, fillPaint);
            canvas.drawRoundRect(rect, r, r, strokePaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public interface OnTabSelectedListener {
        void onTabSelected(int index);
    }

    public interface TabBar {
        void setOnTabSelectedListener(OnTabSelectedListener listener);
        void setDragPosition(float pos);
        void setSelectedTab(int index, boolean animate);
    }

    /**
     * Native-style underline tab bar with smoothly sliding accent indicator.
     */
    public static final class UnderlineTabBar extends FrameLayout implements TabBar {

        private final View indicatorView;
        private final TextView[] labels;
        private final Palette palette;
        private final ArgbEvaluator labelColorEval = new ArgbEvaluator();
        private final int indicatorHeightPx;
        private int selectedIndex = 0;
        private float currentPos = 0f;
        private ValueAnimator indicatorAnim;
        private OnTabSelectedListener listener;

        public UnderlineTabBar(Context ctx, String[] titles, Palette palette, int initialIndex) {
            super(ctx);
            this.palette = palette;
            this.selectedIndex = Math.max(0, Math.min(initialIndex, titles.length - 1));
            this.currentPos = this.selectedIndex;

            float density = ctx.getResources().getDisplayMetrics().density;
            this.indicatorHeightPx = Math.max(2, Math.round(2.5f * density));

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            row.setGravity(Gravity.CENTER_VERTICAL);
            addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            labels = new TextView[titles.length];
            Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            int labelHPad = Math.round(6f * density);
            float scaledDensity = ctx.getResources().getDisplayMetrics().scaledDensity;
            int minTextPx = Math.max(1, Math.round(10f * scaledDensity));
            int maxTextPx = Math.max(minTextPx + 1, Math.round(14f * scaledDensity));
            for (int i = 0; i < titles.length; i++) {
                final int idx = i;
                TextView tv = new TextView(ctx);
                tv.setText(titles[i]);
                tv.setGravity(Gravity.CENTER);
                tv.setPadding(labelHPad, 0, labelHPad, Math.round(2f * density));
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setAutoSizeTextTypeUniformWithConfiguration(
                        minTextPx, maxTextPx, 1, TypedValue.COMPLEX_UNIT_PX);
                tv.setTypeface(medium);
                tv.setTextColor(i == selectedIndex ? palette.accentBlue : palette.textSecondary);
                tv.setBackground(createPillRippleOverlay(palette.ripple, 8f * density));
                tv.setOnClickListener(v -> {
                    setSelectedTab(idx, true);
                    if (listener != null) listener.onTabSelected(idx);
                });
                labels[i] = tv;
                row.addView(tv, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            }

            indicatorView = new View(ctx);
            GradientDrawable indBg = new GradientDrawable();
            indBg.setColor(palette.accentBlue);
            float r = 2f * density;
            indBg.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
            indicatorView.setBackground(indBg);
            addView(indicatorView, new LayoutParams(0, indicatorHeightPx, Gravity.BOTTOM | Gravity.LEFT));
        }

        public void setOnTabSelectedListener(OnTabSelectedListener listener) {
            this.listener = listener;
        }

        public void setDragPosition(float pos) {
            if (labels.length == 0) return;
            if (indicatorAnim != null) indicatorAnim.cancel();
            currentPos = Math.max(0f, Math.min(pos, labels.length - 1));
            selectedIndex = Math.round(currentPos);
            for (int i = 0; i < labels.length; i++) {
                float weight = Math.max(0f, 1f - Math.abs(i - currentPos));
                int color = (int) labelColorEval.evaluate(weight, palette.textSecondary, palette.accentBlue);
                labels[i].setTextColor(color);
            }
            positionIndicator();
        }

        public void setSelectedTab(int index, boolean animate) {
            if (index < 0 || index >= labels.length) return;
            this.selectedIndex = index;
            for (int i = 0; i < labels.length; i++) {
                labels[i].setTextColor(i == index ? palette.accentBlue : palette.textSecondary);
            }
            if (indicatorAnim != null) indicatorAnim.cancel();
            if (!animate || getWidth() <= 0) {
                currentPos = index;
                positionIndicator();
                return;
            }
            indicatorAnim = ValueAnimator.ofFloat(currentPos, index);
            indicatorAnim.setDuration(220);
            indicatorAnim.setInterpolator(new DecelerateInterpolator(1.6f));
            indicatorAnim.addUpdateListener(a -> {
                currentPos = (float) a.getAnimatedValue();
                positionIndicator();
            });
            indicatorAnim.start();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            positionIndicator();
        }

        private void positionIndicator() {
            if (labels.length == 0) return;
            int innerW = getWidth() - getPaddingLeft() - getPaddingRight();
            if (innerW <= 0) return;

            float tabW = innerW / (float) labels.length;
            int targetW = Math.max(1, Math.round(tabW * 0.56f));
            LayoutParams lp = (LayoutParams) indicatorView.getLayoutParams();
            if (lp.width != targetW || lp.height != indicatorHeightPx) {
                lp.width = targetW;
                lp.height = indicatorHeightPx;
                indicatorView.setLayoutParams(lp);
            }
            indicatorView.setTranslationX(currentPos * tabW + (tabW - targetW) * 0.5f);
        }
    }

    /**
     * Segmented tab bar with recessed/glass track and sliding active thumb.
     */
    public static final class SegmentedTabBar extends FrameLayout implements TabBar {

        private final View thumbView;
        private final TextView[] labels;
        private final Palette palette;
        private final ArgbEvaluator labelColorEval = new ArgbEvaluator();
        private int selectedIndex = 0;
        private float currentPos = 0f;
        private ValueAnimator thumbAnim;
        private OnTabSelectedListener listener;

        public SegmentedTabBar(Context ctx, String[] titles, Palette palette, int initialIndex) {
            super(ctx);
            this.palette = palette;
            this.selectedIndex = Math.max(0, Math.min(initialIndex, titles.length - 1));
            this.currentPos = this.selectedIndex;

            float density = ctx.getResources().getDisplayMetrics().density;
            int pad = Math.round(3f * density);
            setPadding(pad, pad, pad, pad);
            float trackRadiusDp = palette.usesFloatingChrome ? 18f : 10f;
            float thumbRadiusDp = palette.usesFloatingChrome ? 15f : 8f;
            setBackground(createPillDrawable(palette, trackRadiusDp * density));

            thumbView = new View(ctx);
            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setColor(palette.tabThumbFill);
            thumbBg.setCornerRadius(thumbRadiusDp * density);
            thumbBg.setStroke(Math.max(1, Math.round(0.75f * density)), palette.tabThumbBorder);
            thumbView.setBackground(thumbBg);
            addView(thumbView, new LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.LEFT));

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            labels = new TextView[titles.length];
            Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            int labelHPad = Math.round(6f * density);
            float scaledDensity = ctx.getResources().getDisplayMetrics().scaledDensity;
            int minTextPx = Math.max(1, Math.round(9.5f * scaledDensity));
            int maxTextPx = Math.max(minTextPx + 1, Math.round(13.5f * scaledDensity));
            for (int i = 0; i < titles.length; i++) {
                final int idx = i;
                TextView tv = new TextView(ctx);
                tv.setText(titles[i]);
                tv.setGravity(Gravity.CENTER);
                tv.setPadding(labelHPad, 0, labelHPad, 0);
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setAutoSizeTextTypeUniformWithConfiguration(
                        minTextPx, maxTextPx, 1, TypedValue.COMPLEX_UNIT_PX);
                tv.setTypeface(medium);
                tv.setTextColor(i == selectedIndex ? palette.textPrimary : palette.textSecondary);
                tv.setOnClickListener(v -> {
                    setSelectedTab(idx, true);
                    if (listener != null) listener.onTabSelected(idx);
                });
                labels[i] = tv;
                row.addView(tv, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            }
        }

        public void setOnTabSelectedListener(OnTabSelectedListener listener) {
            this.listener = listener;
        }

        public void setDragPosition(float pos) {
            if (labels.length == 0) return;
            if (thumbAnim != null) thumbAnim.cancel();
            currentPos = Math.max(0f, Math.min(pos, labels.length - 1));
            selectedIndex = Math.round(currentPos);
            for (int i = 0; i < labels.length; i++) {
                float weight = Math.max(0f, 1f - Math.abs(i - currentPos));
                int color = (int) labelColorEval.evaluate(weight, palette.textSecondary, palette.textPrimary);
                labels[i].setTextColor(color);
            }
            positionThumb();
        }

        public void setSelectedTab(int index, boolean animate) {
            if (index < 0 || index >= labels.length) return;
            this.selectedIndex = index;
            for (int i = 0; i < labels.length; i++) {
                labels[i].setTextColor(i == index ? palette.textPrimary : palette.textSecondary);
            }
            if (thumbAnim != null) thumbAnim.cancel();
            if (!animate || getWidth() <= 0) {
                currentPos = index;
                positionThumb();
                return;
            }
            thumbAnim = ValueAnimator.ofFloat(currentPos, index);
            thumbAnim.setDuration(220);
            thumbAnim.setInterpolator(new DecelerateInterpolator(1.6f));
            thumbAnim.addUpdateListener(a -> {
                currentPos = (float) a.getAnimatedValue();
                positionThumb();
            });
            thumbAnim.start();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            positionThumb();
        }

        private void positionThumb() {
            if (labels.length == 0) return;
            int innerW = getWidth() - getPaddingLeft() - getPaddingRight();
            int innerH = getHeight() - getPaddingTop() - getPaddingBottom();
            if (innerW <= 0 || innerH <= 0) return;

            float tabW = innerW / (float) labels.length;
            LayoutParams lp = (LayoutParams) thumbView.getLayoutParams();
            int targetW = Math.round(tabW);
            if (lp.width != targetW || lp.height != innerH) {
                lp.width = targetW;
                lp.height = innerH;
                thumbView.setLayoutParams(lp);
            }
            thumbView.setTranslationX(currentPos * tabW);
        }
    }

    /**
     * iOS-style pill switch with gradient ON track, translucent OFF track, and soft-shadowed thumb.
     */
    public static final class PillSwitchView extends View {
        private boolean checked;
        private boolean disabled;
        private float progress;
        private final Palette palette;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackGradientPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final ArgbEvaluator colorEval = new ArgbEvaluator();
        private int gradientWidth = -1;
        private ValueAnimator anim;

        public PillSwitchView(Context ctx, boolean initial, Palette palette) {
            super(ctx);
            this.checked = initial;
            this.progress = initial ? 1f : 0f;
            this.palette = palette;
            this.thumbPaint.setColor(Color.WHITE);
            this.shadowPaint.setColor(Color.argb(42, 0, 0, 0));
        }

        public boolean isChecked() {
            return !disabled && checked;
        }

        public boolean isDisabled() {
            return disabled;
        }

        public void setDisabled(boolean disabled) {
            this.disabled = disabled;
            if (disabled) {
                if (anim != null) anim.cancel();
                this.checked = false;
                this.progress = 0f;
                setClickable(false);
            }
            invalidate();
        }

        public void setChecked(boolean value, boolean animate) {
            if (disabled || this.checked == value) return;
            this.checked = value;
            float target = value ? 1f : 0f;
            if (anim != null) anim.cancel();
            if (!animate) {
                progress = target;
                invalidate();
                return;
            }
            anim = ValueAnimator.ofFloat(progress, target);
            anim.setDuration(180);
            anim.setInterpolator(new DecelerateInterpolator(1.5f));
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            trackRect.set(0, 0, w, h);
            float r = h / 2f;
            float pad = h * 0.11f;
            float thumbR = (h - pad * 2f) / 2f;
            float startX = pad + thumbR;
            float cy = h / 2f;

            if (disabled) {
                trackPaint.setColor(palette.switchDisabledTrack);
                canvas.drawRoundRect(trackRect, r, r, trackPaint);
                thumbPaint.setColor(palette.switchDisabledThumb);
                canvas.drawCircle(startX, cy, thumbR, thumbPaint);
                return;
            }

            if (palette.switchOnStart != palette.switchOnEnd) {
                trackPaint.setColor(palette.switchOff);
                canvas.drawRoundRect(trackRect, r, r, trackPaint);
                if (progress > 0f) {
                    if (w != gradientWidth) {
                        gradientWidth = w;
                        trackGradientPaint.setShader(new LinearGradient(
                                0f, 0f, w, 0f,
                                palette.switchOnStart, palette.switchOnEnd, Shader.TileMode.CLAMP));
                    }
                    trackGradientPaint.setAlpha(Math.max(0, Math.min(255, Math.round(progress * 255f))));
                    canvas.drawRoundRect(trackRect, r, r, trackGradientPaint);
                }
            } else {
                int midOn = (int) colorEval.evaluate(0.5f, palette.switchOnStart, palette.switchOnEnd);
                int color = (int) colorEval.evaluate(progress, palette.switchOff, midOn);
                trackPaint.setColor(color);
                canvas.drawRoundRect(trackRect, r, r, trackPaint);
            }

            float endX = w - pad - thumbR;
            float cx = startX + (endX - startX) * progress;

            thumbPaint.setColor(Color.WHITE);
            canvas.drawCircle(cx, cy + h * 0.03f, thumbR, shadowPaint);
            canvas.drawCircle(cx, cy, thumbR, thumbPaint);
        }
    }

    /**
     * Smooth Apple-inspired horizontal slider drawn directly on Canvas, locking parent horizontal
     * pager swipes while dragging.
     */
    public static final class UiSliderView extends View {
        public interface OnValueChangeListener {
            void onChanged(int value, boolean fromUser, boolean finished);
        }

        private final Palette palette;
        private final int min;
        private final int max;
        private final int step;
        private final boolean rtl;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int value;
        private int fillGradW = -1;
        private boolean dragging;
        private boolean enabledState = true;
        private OnValueChangeListener listener;

        public UiSliderView(Context context, Palette palette, int min, int max, int step, int value, boolean rtl) {
            super(context);
            this.palette = palette;
            this.min = min;
            this.max = Math.max(min + 1, max);
            this.step = Math.max(1, step);
            this.rtl = rtl;
            this.value = snap(value);

            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeCap(Paint.Cap.ROUND);
            fillPaint.setStyle(Paint.Style.STROKE);
            fillPaint.setStrokeCap(Paint.Cap.ROUND);
            shadowPaint.setStyle(Paint.Style.FILL);
            shadowPaint.setColor(Color.argb(46, 0, 0, 0));
            thumbPaint.setStyle(Paint.Style.FILL);
            thumbBorderPaint.setStyle(Paint.Style.STROKE);
        }

        public void setOnValueChangeListener(OnValueChangeListener listener) {
            this.listener = listener;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int newValue) {
            int snapped = snap(newValue);
            if (snapped != value) {
                value = snapped;
                invalidate();
            }
        }

        public void setEnabledState(boolean enabled) {
            if (this.enabledState != enabled) {
                this.enabledState = enabled;
                setEnabled(enabled);
                setAlpha(enabled ? 1f : 0.45f);
                invalidate();
            }
        }

        private int snap(int raw) {
            int clamped = Math.max(min, Math.min(max, raw));
            int steps = Math.round((clamped - min) / (float) step);
            return Math.max(min, Math.min(max, min + steps * step));
        }

        private int valueForX(float x) {
            float d = getResources().getDisplayMetrics().density;
            float thumbR = 11f * d;
            float startX = thumbR;
            float endX = Math.max(startX + 1f, getWidth() - thumbR);
            float frac = Math.max(0f, Math.min(1f, (x - startX) / (endX - startX)));
            if (rtl) frac = 1f - frac;
            return snap(min + Math.round(frac * (max - min)));
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!enabledState) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
                int next = valueForX(event.getX());
                boolean changed = next != value;
                value = next;
                invalidate();
                if (changed && listener != null) {
                    listener.onChanged(value, true, false);
                }
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (!dragging) return false;
                int next = valueForX(event.getX());
                if (next != value) {
                    value = next;
                    invalidate();
                    if (listener != null) {
                        listener.onChanged(value, true, false);
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (dragging) {
                    dragging = false;
                    int next = action == MotionEvent.ACTION_UP ? valueForX(event.getX()) : value;
                    value = next;
                    invalidate();
                    if (listener != null) {
                        listener.onChanged(value, true, true);
                    }
                }
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float d = getResources().getDisplayMetrics().density;
            float trackStroke = 4.5f * d;
            float thumbR = (dragging ? 11.2f : 9.6f) * d;
            float padX = 11.5f * d;
            float startX = padX;
            float endX = Math.max(startX + 1f, w - padX);
            float cy = h / 2f;

            float frac = (value - min) / (float) (max - min);
            if (rtl) frac = 1f - frac;
            float cx = startX + (endX - startX) * frac;

            trackPaint.setStrokeWidth(trackStroke);
            trackPaint.setColor(palette.switchOff);
            canvas.drawLine(startX, cy, endX, cy, trackPaint);

            fillPaint.setStrokeWidth(trackStroke);
            if (palette.switchOnStart != palette.switchOnEnd) {
                if (w != fillGradW) {
                    fillGradW = w;
                    int c0 = rtl ? palette.switchOnEnd : palette.switchOnStart;
                    int c1 = rtl ? palette.switchOnStart : palette.switchOnEnd;
                    fillPaint.setShader(new LinearGradient(
                            startX, 0f, endX, 0f, c0, c1, Shader.TileMode.CLAMP));
                }
            } else {
                fillPaint.setColor(palette.accentBlue);
            }
            if (rtl) {
                canvas.drawLine(cx, cy, endX, cy, fillPaint);
            } else {
                canvas.drawLine(startX, cy, cx, cy, fillPaint);
            }

            canvas.drawCircle(cx, cy + 1.2f * d, thumbR, shadowPaint);
            thumbPaint.setColor(Color.WHITE);
            canvas.drawCircle(cx, cy, thumbR, thumbPaint);
            thumbBorderPaint.setStrokeWidth(Math.max(1f, 0.7f * d));
            thumbBorderPaint.setColor(palette.light ? Color.argb(36, 0, 20, 50) : Color.argb(50, 255, 255, 255));
            canvas.drawCircle(cx, cy, thumbR, thumbBorderPaint);
        }
    }

    /**
     * Programmatic vector icons drawn on a 24x24 grid.
     */
    public static final class UiIcons {

        public static Drawable backArrow(int color) {
            return new VectorDrawable24(color, true, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.1f);
                    c.drawLine(19f, 12f, 5f, 12f, stroke);
                    Path p = new Path();
                    p.moveTo(11.5f, 5.5f);
                    p.lineTo(5f, 12f);
                    p.lineTo(11.5f, 18.5f);
                    c.drawPath(p, stroke);
                }
            };
        }

        public static Drawable moonIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    Path p = new Path();
                    p.moveTo(20.2f, 14.8f);
                    p.cubicTo(19.0f, 15.2f, 17.7f, 15.4f, 16.4f, 15.4f);
                    p.cubicTo(11.5f, 15.4f, 7.6f, 11.5f, 7.6f, 6.6f);
                    p.cubicTo(7.6f, 5.3f, 7.9f, 4.1f, 8.3f, 3.0f);
                    p.cubicTo(5.0f, 4.2f, 2.7f, 7.4f, 2.7f, 11.2f);
                    p.cubicTo(2.7f, 16.0f, 6.6f, 19.9f, 11.4f, 19.9f);
                    p.cubicTo(15.3f, 19.9f, 18.6f, 17.7f, 20.2f, 14.8f);
                    p.close();
                    c.drawPath(p, fill);
                }
            };
        }

        public static Drawable sunIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.0f);
                    c.drawCircle(12f, 12f, 4.2f, fill);
                    float[][] rays = {
                            {12f, 2.6f, 12f, 5.0f},
                            {12f, 19.0f, 12f, 21.4f},
                            {2.6f, 12f, 5.0f, 12f},
                            {19.0f, 12f, 21.4f, 12f},
                            {5.35f, 5.35f, 7.05f, 7.05f},
                            {16.95f, 16.95f, 18.65f, 18.65f},
                            {18.65f, 5.35f, 16.95f, 7.05f},
                            {7.05f, 16.95f, 5.35f, 18.65f}
                    };
                    for (float[] r : rays) {
                        c.drawLine(r[0], r[1], r[2], r[3], stroke);
                    }
                }
            };
        }

        static Drawable restartIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.1f);
                    RectF arc = new RectF(4.8f, 4.8f, 19.2f, 19.2f);
                    c.drawArc(arc, -45f, 290f, false, stroke);
                    Path arrow = new Path();
                    arrow.moveTo(15.2f, 3.6f);
                    arrow.lineTo(19.8f, 4.6f);
                    arrow.lineTo(17.8f, 9.0f);
                    arrow.close();
                    c.drawPath(arrow, fill);
                }
            };
        }

        public static Drawable closeIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.2f);
                    c.drawLine(6.2f, 6.2f, 17.8f, 17.8f, stroke);
                    c.drawLine(17.8f, 6.2f, 6.2f, 17.8f, stroke);
                }
            };
        }

        public static Drawable checkIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.3f);
                    Path p = new Path();
                    p.moveTo(5.2f, 12.6f);
                    p.lineTo(9.8f, 17.2f);
                    p.lineTo(18.8f, 7.6f);
                    c.drawPath(p, stroke);
                }
            };
        }

        public static Drawable chevronRight(int color) {
            return chevronRight(color, false);
        }

        public static Drawable chevronRight(int color, boolean rtl) {
            return new VectorDrawable24(color, true, rtl) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.2f);
                    Path p = new Path();
                    p.moveTo(9.2f, 6.0f);
                    p.lineTo(15.2f, 12.0f);
                    p.lineTo(9.2f, 18.0f);
                    c.drawPath(p, stroke);
                }
            };
        }

        public static Drawable chevronDown(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.2f);
                    Path p = new Path();
                    p.moveTo(6.0f, 9.2f);
                    p.lineTo(12.0f, 15.2f);
                    p.lineTo(18.0f, 9.2f);
                    c.drawPath(p, stroke);
                }
            };
        }

        public static Drawable infoIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.0f);
                    c.drawCircle(12f, 12f, 8.6f, stroke);
                    c.drawCircle(12f, 8.1f, 1.15f, fill);
                    c.drawLine(12f, 11.4f, 12f, 16.4f, stroke);
                }
            };
        }

        public static Drawable searchIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.15f);
                    c.drawCircle(10.6f, 10.6f, 6.2f, stroke);
                    c.drawLine(15.1f, 15.1f, 19.6f, 19.6f, stroke);
                }
            };
        }

        public static Drawable translateIcon(int color) {
            return new VectorDrawable24(color, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(1.9f);
                    // Top-left stylized CJK translate glyph
                    c.drawLine(8.1f, 3.6f, 8.1f, 5.8f, stroke);
                    c.drawLine(3.4f, 5.8f, 12.8f, 5.8f, stroke);
                    Path rightSweep = new Path();
                    rightSweep.moveTo(10.9f, 5.8f);
                    rightSweep.quadTo(9.4f, 10.6f, 4.2f, 13.6f);
                    c.drawPath(rightSweep, stroke);
                    Path leftSweep = new Path();
                    leftSweep.moveTo(5.8f, 7.9f);
                    leftSweep.quadTo(8.2f, 10.9f, 11.5f, 13.2f);
                    c.drawPath(leftSweep, stroke);

                    // Bottom-right Latin 'A'
                    Path letterA = new Path();
                    letterA.moveTo(12.8f, 20.2f);
                    letterA.lineTo(16.7f, 10.4f);
                    letterA.lineTo(20.6f, 20.2f);
                    c.drawPath(letterA, stroke);
                    c.drawLine(14.2f, 17.0f, 19.2f, 17.0f, stroke);
                }
            };
        }

        public static Drawable openInClientIcon(int color, boolean rtl) {
            return new VectorDrawable24(color, true, rtl) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.1f);
                    Path box = new Path();
                    box.moveTo(10.5f, 5.5f);
                    box.lineTo(6.4f, 5.5f);
                    box.quadTo(4.5f, 5.5f, 4.5f, 7.4f);
                    box.lineTo(4.5f, 17.6f);
                    box.quadTo(4.5f, 19.5f, 6.4f, 19.5f);
                    box.lineTo(16.6f, 19.5f);
                    box.quadTo(18.5f, 19.5f, 18.5f, 17.6f);
                    box.lineTo(18.5f, 13.5f);
                    c.drawPath(box, stroke);

                    c.drawLine(11.2f, 12.8f, 19.2f, 4.8f, stroke);
                    Path arrow = new Path();
                    arrow.moveTo(14.0f, 4.8f);
                    arrow.lineTo(19.2f, 4.8f);
                    arrow.lineTo(19.2f, 10.0f);
                    c.drawPath(arrow, stroke);
                }
            };
        }

        public static Drawable brandEmblemDrawable(int cornerRadiusPx) {
            return brandEmblemDrawable(UiStyle.current(), cornerRadiusPx);
        }

        public static Drawable brandEmblemDrawable(Palette p, int cornerRadiusPx) {
            return brandEmblemDrawable(p != null ? p.style : UiStyle.current(), cornerRadiusPx);
        }

        public static Drawable brandEmblemDrawable(UiStyle style, int cornerRadiusPx) {
            UiStyle s = style != null ? style : UiStyle.CLEAN;
            final boolean christmas = ChristmasTheme.isActive();
            final GradientDrawable bg;
            final int eyeColor;
            if (christmas) {
                if (s == UiStyle.NEON_AURORA) {
                    bg = new GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            new int[]{Color.rgb(91, 33, 182), Color.rgb(15, 118, 110)});
                    eyeColor = Color.rgb(42, 82, 138);
                } else {
                    bg = new GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            new int[]{Color.rgb(28, 156, 102), Color.rgb(13, 104, 86)});
                    eyeColor = Color.rgb(18, 126, 92);
                }
            } else if (s == UiStyle.LIQUID_GLASS) {
                bg = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{Color.rgb(56, 189, 248), Color.rgb(0, 122, 255)});
                eyeColor = Color.rgb(24, 150, 252);
            } else if (s == UiStyle.NEON_AURORA) {
                bg = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{Color.rgb(139, 92, 246), Color.rgb(236, 72, 153)});
                eyeColor = Color.rgb(184, 82, 200);
            } else {
                int brandBlue = Color.rgb(0, 122, 255);
                bg = new GradientDrawable();
                bg.setColor(brandBlue);
                eyeColor = brandBlue;
            }
            bg.setCornerRadius(cornerRadiusPx);

            Drawable fg = new VectorDrawable24(Color.WHITE, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    // Stylized TeleVip Next ghost silhouette with eyes
                    Path ghost = new Path();
                    ghost.moveTo(5.6f, 19.6f);
                    ghost.lineTo(5.6f, 10.6f);
                    ghost.cubicTo(5.6f, 5.9f, 8.6f, 3.6f, 12.0f, 3.6f);
                    ghost.cubicTo(15.4f, 3.6f, 18.4f, 5.9f, 18.4f, 10.6f);
                    ghost.lineTo(18.4f, 19.6f);
                    ghost.cubicTo(17.1f, 18.2f, 15.8f, 18.2f, 14.8f, 19.6f);
                    ghost.cubicTo(13.8f, 18.2f, 12.8f, 18.2f, 12.0f, 19.6f);
                    ghost.cubicTo(11.2f, 18.2f, 10.2f, 18.2f, 9.2f, 19.6f);
                    ghost.cubicTo(8.2f, 18.2f, 6.9f, 18.2f, 5.6f, 19.6f);
                    ghost.close();

                    Paint eyeCut = new Paint(Paint.ANTI_ALIAS_FLAG);
                    eyeCut.setColor(eyeColor);
                    eyeCut.setStyle(Paint.Style.FILL);

                    if (christmas) {
                        // Tiny golden holiday star flecks in upper corners
                        Paint starP = new Paint(Paint.ANTI_ALIAS_FLAG);
                        starP.setStyle(Paint.Style.FILL);
                        starP.setColor(Color.argb(215, 255, 224, 120));
                        c.drawCircle(4.0f, 5.2f, 0.95f, starP);
                        starP.setColor(Color.argb(180, 220, 248, 255));
                        c.drawCircle(20.2f, 14.4f, 0.8f, starP);

                        c.save();
                        c.translate(12f, 20.8f);
                        c.scale(0.84f, 0.84f);
                        c.translate(-12f, -20.8f);
                        c.drawPath(ghost, fill);
                        c.drawCircle(9.8f, 10.8f, 1.35f, eyeCut);
                        c.drawCircle(14.2f, 10.8f, 1.35f, eyeCut);
                        c.restore();

                        ChristmasDecor.drawSantaHat(c, 12.0f, 7.6f, 0.92f);
                    } else {
                        c.drawPath(ghost, fill);
                        c.drawCircle(9.8f, 10.8f, 1.35f, eyeCut);
                        c.drawCircle(14.2f, 10.8f, 1.35f, eyeCut);
                    }
                }
            };

            LayerDrawable layer = new LayerDrawable(new Drawable[]{bg, fg});
            int inset = Math.max(2, Math.round(cornerRadiusPx * (christmas ? 0.30f : 0.42f)));
            layer.setLayerInset(1, inset, inset, inset, inset);
            return layer;
        }

        public static Drawable badgeDrawable(int bgColor, int cornerRadiusPx, int iconType, int fgColor) {
            return badgeDrawable(UiStyle.current().usesSolidBadges(), bgColor, cornerRadiusPx, iconType, fgColor);
        }

        public static Drawable badgeDrawable(Palette p, int bgColor, int cornerRadiusPx, int iconType, int fgColor) {
            return badgeDrawable(p != null && p.usesSolidBadges, bgColor, cornerRadiusPx, iconType, fgColor);
        }

        private static Drawable badgeDrawable(boolean solid, int bgColor, int cornerRadiusPx, int iconType, int fgColor) {
            final GradientDrawable bg;
            if (solid) {
                int topColor = lightenColor(bgColor, 0.22f);
                bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bgColor});
            } else {
                bg = new GradientDrawable();
                bg.setColor(Color.argb(28, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)));
            }
            bg.setCornerRadius(cornerRadiusPx);

            int iconColor = solid ? fgColor : bgColor;
            Drawable fg = new VectorDrawable24(iconColor, false) {
                @Override
                protected void draw24(Canvas c, Paint fill, Paint stroke) {
                    stroke.setStrokeWidth(2.0f);
                    switch (iconType) {
                        case ICON_GHOST: {
                            // Eye-slash icon matching Ghost Mode badge
                            Path eye = new Path();
                            eye.moveTo(2.5f, 12f);
                            eye.quadTo(12f, 4.5f, 21.5f, 12f);
                            eye.quadTo(12f, 19.5f, 2.5f, 12f);
                            c.drawPath(eye, stroke);
                            c.drawCircle(12f, 12f, 2.6f, fill);
                            c.drawLine(4.5f, 4.5f, 19.5f, 19.5f, stroke);
                            break;
                        }
                        case ICON_MESSAGES: {
                            // Clean stroked speech bubble with two message lines
                            Path bubble = new Path();
                            bubble.moveTo(4f, 6.5f);
                            bubble.quadTo(4f, 4.5f, 6f, 4.5f);
                            bubble.lineTo(18f, 4.5f);
                            bubble.quadTo(20f, 4.5f, 20f, 6.5f);
                            bubble.lineTo(20f, 15.0f);
                            bubble.quadTo(20f, 17.0f, 18f, 17.0f);
                            bubble.lineTo(9.2f, 17.0f);
                            bubble.lineTo(5.2f, 20.3f);
                            bubble.lineTo(5.8f, 17.0f);
                            bubble.quadTo(4f, 17.0f, 4f, 15.0f);
                            bubble.close();
                            c.drawPath(bubble, stroke);
                            c.drawLine(8.2f, 9.2f, 15.8f, 9.2f, stroke);
                            c.drawLine(8.2f, 12.6f, 13.4f, 12.6f, stroke);
                            break;
                        }
                        case ICON_MEDIA: {
                            // Photo frame with mountain peak
                            RectF frame = new RectF(4f, 5f, 20f, 19f);
                            c.drawRoundRect(frame, 2.5f, 2.5f, stroke);
                            c.drawCircle(8.5f, 9.3f, 1.4f, fill);
                            Path mtn = new Path();
                            mtn.moveTo(6f, 17f);
                            mtn.lineTo(10.5f, 12f);
                            mtn.lineTo(13.5f, 15f);
                            mtn.lineTo(16f, 12.5f);
                            mtn.lineTo(18.5f, 17f);
                            mtn.close();
                            c.drawPath(mtn, fill);
                            break;
                        }
                        case ICON_CONNECTIONS: {
                            // Speed lightning bolt
                            Path bolt = new Path();
                            bolt.moveTo(13.5f, 3.2f);
                            bolt.lineTo(6.2f, 13.0f);
                            bolt.lineTo(11.6f, 13.0f);
                            bolt.lineTo(10.2f, 20.8f);
                            bolt.lineTo(17.8f, 10.6f);
                            bolt.lineTo(12.3f, 10.6f);
                            bolt.close();
                            c.drawPath(bolt, fill);
                            break;
                        }
                        case ICON_UI: {
                            // Palette / brush circle
                            Path pal = new Path();
                            pal.addCircle(12f, 12f, 7.6f, Path.Direction.CW);
                            c.drawPath(pal, stroke);
                            c.drawCircle(9.2f, 9.5f, 1.3f, fill);
                            c.drawCircle(14.2f, 8.8f, 1.3f, fill);
                            c.drawCircle(15.6f, 13.2f, 1.3f, fill);
                            c.drawCircle(10.4f, 15.0f, 1.6f, fill);
                            break;
                        }
                        case ICON_STORIES: {
                            // Concentric story ring with play triangle
                            c.drawCircle(12f, 12f, 7.6f, stroke);
                            Path play = new Path();
                            play.moveTo(10.2f, 8.5f);
                            play.lineTo(16.2f, 12f);
                            play.lineTo(10.2f, 15.5f);
                            play.close();
                            c.drawPath(play, fill);
                            break;
                        }
                        case ICON_SPARKLES: {
                            // 4-point star + small star matching Other Features orange badge
                            Path s1 = new Path();
                            s1.moveTo(10.5f, 4.0f);
                            s1.quadTo(10.8f, 10.2f, 17.0f, 10.5f);
                            s1.quadTo(10.8f, 10.8f, 10.5f, 17.0f);
                            s1.quadTo(10.2f, 10.8f, 4.0f, 10.5f);
                            s1.quadTo(10.2f, 10.2f, 10.5f, 4.0f);
                            s1.close();
                            c.drawPath(s1, fill);

                            Path s2 = new Path();
                            s2.moveTo(17.5f, 13.5f);
                            s2.quadTo(17.7f, 16.3f, 20.5f, 16.5f);
                            s2.quadTo(17.7f, 16.7f, 17.5f, 19.5f);
                            s2.quadTo(17.3f, 16.7f, 14.5f, 16.5f);
                            s2.quadTo(17.3f, 16.3f, 17.5f, 13.5f);
                            s2.close();
                            c.drawPath(s2, fill);
                            break;
                        }
                        case ICON_TELEGRAM: {
                            // Paper plane icon matching yellow channel badge
                            Path plane = new Path();
                            plane.moveTo(20.0f, 4.6f);
                            plane.lineTo(3.5f, 11.4f);
                            plane.lineTo(9.4f, 13.7f);
                            plane.lineTo(17.2f, 7.6f);
                            plane.lineTo(11.3f, 14.9f);
                            plane.lineTo(16.8f, 19.4f);
                            plane.close();
                            c.drawPath(plane, fill);
                            break;
                        }
                        case ICON_CODE: {
                            // Angle brackets </ > representing open source repository
                            stroke.setStrokeWidth(2.0f);
                            Path left = new Path();
                            left.moveTo(8.5f, 7.5f);
                            left.lineTo(4.2f, 12.0f);
                            left.lineTo(8.5f, 16.5f);
                            c.drawPath(left, stroke);

                            Path right = new Path();
                            right.moveTo(15.5f, 7.5f);
                            right.lineTo(19.8f, 12.0f);
                            right.lineTo(15.5f, 16.5f);
                            c.drawPath(right, stroke);

                            c.drawLine(13.4f, 6.0f, 10.6f, 18.0f, stroke);
                            break;
                        }
                        case ICON_UPDATE: {
                            // Downward arrow into tray representing update download/install
                            stroke.setStrokeWidth(2.1f);
                            c.drawLine(12.0f, 4.2f, 12.0f, 14.5f, stroke);
                            Path chevron = new Path();
                            chevron.moveTo(7.8f, 10.8f);
                            chevron.lineTo(12.0f, 15.0f);
                            chevron.lineTo(16.2f, 10.8f);
                            c.drawPath(chevron, stroke);

                            Path tray = new Path();
                            tray.moveTo(5.2f, 15.5f);
                            tray.lineTo(5.2f, 18.2f);
                            tray.quadTo(5.2f, 19.5f, 6.5f, 19.5f);
                            tray.lineTo(17.5f, 19.5f);
                            tray.quadTo(18.8f, 19.5f, 18.8f, 18.2f);
                            tray.lineTo(18.8f, 15.5f);
                            c.drawPath(tray, stroke);
                            break;
                        }
                        case ICON_LANGUAGE: {
                            stroke.setStrokeWidth(1.9f);
                            c.drawCircle(12f, 12f, 7.6f, stroke);
                            RectF meridian = new RectF(8.6f, 4.4f, 15.4f, 19.6f);
                            c.drawOval(meridian, stroke);
                            c.drawLine(4.4f, 12f, 19.6f, 12f, stroke);
                            c.drawLine(5.8f, 8.2f, 18.2f, 8.2f, stroke);
                            c.drawLine(5.8f, 15.8f, 18.2f, 15.8f, stroke);
                            break;
                        }
                        case ICON_GLASS: {
                            // Water droplet / crystal prism lens representing Liquid Glass
                            stroke.setStrokeWidth(1.9f);
                            Path drop = new Path();
                            drop.moveTo(12.0f, 3.6f);
                            drop.cubicTo(15.6f, 8.2f, 18.2f, 11.4f, 18.2f, 14.5f);
                            drop.cubicTo(18.2f, 18.0f, 15.4f, 20.6f, 12.0f, 20.6f);
                            drop.cubicTo(8.6f, 20.6f, 5.8f, 18.0f, 5.8f, 14.5f);
                            drop.cubicTo(5.8f, 11.4f, 8.4f, 8.2f, 12.0f, 3.6f);
                            drop.close();
                            c.drawPath(drop, stroke);
                            Path shine = new Path();
                            shine.moveTo(9.2f, 14.4f);
                            shine.quadTo(9.4f, 17.0f, 11.8f, 17.6f);
                            c.drawPath(shine, stroke);
                            break;
                        }
                        case ICON_EXPERIMENTAL: {
                            // Laboratory Erlenmeyer flask for Experimental section
                            stroke.setStrokeWidth(1.85f);
                            Path flask = new Path();
                            flask.moveTo(9.4f, 4.2f);
                            flask.lineTo(14.6f, 4.2f);
                            flask.moveTo(10.3f, 4.2f);
                            flask.lineTo(10.3f, 9.2f);
                            flask.lineTo(5.6f, 17.6f);
                            flask.quadTo(4.9f, 19.4f, 6.8f, 19.6f);
                            flask.lineTo(17.2f, 19.6f);
                            flask.quadTo(19.1f, 19.4f, 18.4f, 17.6f);
                            flask.lineTo(13.7f, 9.2f);
                            flask.lineTo(13.7f, 4.2f);
                            c.drawPath(flask, stroke);
                            c.drawLine(7.6f, 15.0f, 16.4f, 15.0f, stroke);
                            c.drawCircle(10.2f, 17.3f, 0.9f, fill);
                            c.drawCircle(13.5f, 16.9f, 0.7f, fill);
                            break;
                        }
                        case ICON_PREMIUM: {
                            // 5-point star icon matching Telegram Premium violet badge
                            Path star = new Path();
                            star.moveTo(12.0f, 5.0f);
                            star.lineTo(13.88f, 9.61f);
                            star.lineTo(18.85f, 9.98f);
                            star.lineTo(15.04f, 13.19f);
                            star.lineTo(16.23f, 18.02f);
                            star.lineTo(12.0f, 15.4f);
                            star.lineTo(7.77f, 18.02f);
                            star.lineTo(8.96f, 13.19f);
                            star.lineTo(5.15f, 9.98f);
                            star.lineTo(10.12f, 9.61f);
                            star.close();
                            c.drawPath(star, fill);
                            break;
                        }
                        case ICON_DEVICES: {
                            // Rounded smartphone outline representing supported Telegram clients
                            stroke.setStrokeWidth(1.9f);
                            RectF phone = new RectF(7.2f, 3.8f, 16.8f, 20.2f);
                            c.drawRoundRect(phone, 2.2f, 2.2f, stroke);
                            c.drawLine(10.5f, 6.2f, 13.5f, 6.2f, stroke);
                            c.drawLine(10.2f, 17.8f, 13.8f, 17.8f, stroke);
                            break;
                        }
                        case ICON_BUG: {
                            // Crisp minimalist bug icon matching Telegram stroke weight
                            stroke.setStrokeWidth(1.85f);
                            // Head cap
                            RectF head = new RectF(9.0f, 5.2f, 15.0f, 10.6f);
                            c.drawArc(head, 180f, 180f, false, stroke);
                            // Antennae
                            c.drawLine(10.2f, 5.6f, 8.6f, 3.6f, stroke);
                            c.drawLine(13.8f, 5.6f, 15.4f, 3.6f, stroke);
                            // Rounded body shell
                            RectF body = new RectF(7.4f, 8.2f, 16.6f, 19.6f);
                            c.drawRoundRect(body, 4.6f, 4.6f, stroke);
                            // Center wing seam
                            c.drawLine(12.0f, 9.0f, 12.0f, 19.2f, stroke);
                            // 6 side legs
                            c.drawLine(7.4f, 10.8f, 4.8f, 9.6f, stroke);
                            c.drawLine(7.4f, 14.0f, 4.4f, 14.0f, stroke);
                            c.drawLine(7.6f, 17.2f, 5.0f, 18.6f, stroke);
                            c.drawLine(16.6f, 10.8f, 19.2f, 9.6f, stroke);
                            c.drawLine(16.6f, 14.0f, 19.6f, 14.0f, stroke);
                            c.drawLine(16.4f, 17.2f, 19.0f, 18.6f, stroke);
                            break;
                        }
                        case ICON_VAULT: {
                            // Minimalist safe / vault box with center combination dial
                            stroke.setStrokeWidth(1.9f);
                            RectF box = new RectF(4.4f, 4.8f, 19.6f, 19.2f);
                            c.drawRoundRect(box, 3.0f, 3.0f, stroke);
                            // Bottom feet
                            c.drawLine(7.2f, 19.2f, 7.2f, 20.6f, stroke);
                            c.drawLine(16.8f, 19.2f, 16.8f, 20.6f, stroke);
                            // Combination dial ring + hub + 4 spokes
                            c.drawCircle(12.2f, 12.0f, 3.4f, stroke);
                            c.drawCircle(12.2f, 12.0f, 1.1f, fill);
                            c.drawLine(12.2f, 7.5f, 12.2f, 8.6f, stroke);
                            c.drawLine(12.2f, 15.4f, 12.2f, 16.5f, stroke);
                            c.drawLine(7.7f, 12.0f, 8.8f, 12.0f, stroke);
                            c.drawLine(15.6f, 12.0f, 16.7f, 12.0f, stroke);
                            break;
                        }
                        case ICON_BACKUP: {
                            // Bidirectional transfer arrows over a clean rounded tray (Export / Import)
                            stroke.setStrokeWidth(1.9f);
                            Path tray = new Path();
                            tray.moveTo(4.6f, 15.2f);
                            tray.lineTo(4.6f, 17.6f);
                            tray.quadTo(4.6f, 19.4f, 6.4f, 19.4f);
                            tray.lineTo(17.6f, 19.4f);
                            tray.quadTo(19.4f, 19.4f, 19.4f, 17.6f);
                            tray.lineTo(19.4f, 15.2f);
                            c.drawPath(tray, stroke);

                            // Left up arrow (export)
                            c.drawLine(9.0f, 14.4f, 9.0f, 5.2f, stroke);
                            Path upHead = new Path();
                            upHead.moveTo(6.4f, 7.8f);
                            upHead.lineTo(9.0f, 5.2f);
                            upHead.lineTo(11.6f, 7.8f);
                            c.drawPath(upHead, stroke);

                            // Right down arrow (import)
                            c.drawLine(15.0f, 5.2f, 15.0f, 14.4f, stroke);
                            Path downHead = new Path();
                            downHead.moveTo(12.4f, 11.8f);
                            downHead.lineTo(15.0f, 14.4f);
                            downHead.lineTo(17.6f, 11.8f);
                            c.drawPath(downHead, stroke);
                            break;
                        }
                        case ICON_RESTART:
                        default: {
                            // Circular refresh arrow matching red Restart App badge
                            RectF arc = new RectF(5.5f, 5.5f, 18.5f, 18.5f);
                            c.drawArc(arc, -45f, 290f, false, stroke);
                            Path arrow = new Path();
                            arrow.moveTo(15.2f, 4.2f);
                            arrow.lineTo(19.6f, 5.0f);
                            arrow.lineTo(17.6f, 9.2f);
                            arrow.close();
                            c.drawPath(arrow, fill);
                            break;
                        }
                    }
                }
            };

            LayerDrawable layer = new LayerDrawable(new Drawable[]{bg, fg});
            int inset = Math.max(2, Math.round(cornerRadiusPx * 0.55f));
            layer.setLayerInset(1, inset, inset, inset, inset);
            return layer;
        }

        private static int lightenColor(int color, float factor) {
            int a = Color.alpha(color);
            int r = Math.min(255, Math.round(Color.red(color) + (255 - Color.red(color)) * factor));
            int g = Math.min(255, Math.round(Color.green(color) + (255 - Color.green(color)) * factor));
            int b = Math.min(255, Math.round(Color.blue(color) + (255 - Color.blue(color)) * factor));
            return Color.argb(a, r, g, b);
        }
    }

    private abstract static class VectorDrawable24 extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean autoMirror;
        private final boolean forceMirror;

        VectorDrawable24(int color, boolean autoMirror) {
            this(color, autoMirror, false);
        }

        VectorDrawable24(int color, boolean autoMirror, boolean forceMirror) {
            this.autoMirror = autoMirror;
            this.forceMirror = forceMirror;
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(color);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(color);
        }

        protected abstract void draw24(Canvas c, Paint fill, Paint stroke);

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            float sx = b.width() / 24f;
            float sy = b.height() / 24f;
            canvas.save();
            canvas.translate(b.left, b.top);
            if (forceMirror || (autoMirror && getLayoutDirection() == View.LAYOUT_DIRECTION_RTL)) {
                canvas.translate(b.width(), 0);
                canvas.scale(-sx, sy);
            } else {
                canvas.scale(sx, sy);
            }
            draw24(canvas, fill, stroke);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); stroke.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); stroke.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
