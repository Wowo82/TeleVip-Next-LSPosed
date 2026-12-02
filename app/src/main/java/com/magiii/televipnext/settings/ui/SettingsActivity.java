package com.magiii.televipnext.settings.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.NativeFeatureTarget;
import com.magiii.televipnext.features.ghostMode.HidePhone;
import com.magiii.televipnext.features.media.MediaFileSizeConfig;
import com.magiii.televipnext.features.media.ShowMediaFileSize;
import com.magiii.televipnext.features.messages.ShowDeletedMessages;
import com.magiii.televipnext.features.other.CopyAttributionConfig;
import com.magiii.televipnext.features.other.ForwardAsCopyHelper;
import com.magiii.televipnext.features.ui.BottomBarTabsConfig;
import com.magiii.televipnext.features.ui.HideBottomBarTabs;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.ui.RestartTrampolineActivity;
import com.magiii.televipnext.updater.UpdateManager;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.browser.Browser;

import java.util.ArrayList;
import java.util.List;

public class SettingsActivity {

    private static final int TAB_PRIVACY = 0;
    private static final int TAB_CHATS = 1;
    private static final int TAB_APPEARANCE = 2;
    private static final int TAB_TOOLS = 3;

    private final Context context;

    private static final int TAB_COUNT = 4;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private FrameLayout rootView;
    private int currentTab = TAB_PRIVACY;

    private UiDesign.TabBar tabBar;
    private TabPagerView tabPager;
    private final ScrollView[] tabScrollViews = new ScrollView[TAB_COUNT];
    private final LinearLayout[] tabContainers = new LinearLayout[TAB_COUNT];
    private boolean isRtl = false;
    private int lastHeaderPadTop = 0;
    private int lastNavPadBottom = 0;
    private int appliedNavInsetBottom = -1;
    private UpdateManager.Listener updateListener;

    private UiDesign.Palette currentPalette;
    private String cachedClientName;
    private final NativeFeatureChipController nativeChipController;
    private TextView floatingToastView;
    private Runnable hideToastRunnable;
    private final RestartChangeTracker restartTracker = new RestartChangeTracker();
    private ImageView headerRestartBtn;
    private Runnable onBackClick;
    private boolean lastLightTheme;

    public SettingsActivity(Context context) {
        this.context = context;
        this.nativeChipController = new NativeFeatureChipController(context, new NativeFeatureChipController.Host() {
            @Override
            public void showToast(String text, long durationMs) {
                showFloatingToast(text, durationMs);
            }

            @Override
            public void hideToastImmediate() {
                hideFloatingToastImmediate();
            }
        });
    }

    public boolean hasPendingRestartChanges() {
        return restartTracker.hasPendingChanges(ConfigManager.getItems());
    }

    public boolean isViewAttached() {
        return rootView != null && rootView.isAttachedToWindow();
    }

    public boolean canSwipeBack(MotionEvent ev) {
        if (currentTab == TAB_PRIVACY) {
            return true;
        }
        if (ev == null || rootView == null) {
            return false;
        }
        int width = rootView.getWidth();
        float x = ev.getX();
        float edgeSlop = dp(32);
        return isRtl && width > 0 ? (x >= width - edgeSlop) : (x <= edgeSlop);
    }

    public void onHostResume() {
        nativeChipController.refreshNativeChipStates();
        updateHeaderRestartIndicator();
        if (rootView != null && lastLightTheme != Theme.isLight()) {
            rebuildUi();
        }
    }

    public void onHostDestroy() {
        clearTransientFeedback();
        nativeChipController.clear();
        if (updateListener != null) {
            UpdateManager.removeListener(updateListener);
            updateListener = null;
        }
    }

    public View createView(Runnable onBackClick) {
        this.onBackClick = onBackClick;
        restartTracker.captureBaseline(ConfigManager.getItems());
        rootView = new FrameLayout(context);
        rootView.setClickable(true);
        rootView.setFocusable(true);
        rootView.setOnApplyWindowInsetsListener((v, insets) -> {
            int navBottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.systemBars()).bottom
                    : insets.getSystemWindowInsetBottom();
            if (navBottom != appliedNavInsetBottom) {
                appliedNavInsetBottom = navBottom;
                lastNavPadBottom = navBottom + dp(28);
                for (int i = 0; i < TAB_COUNT; i++) {
                    if (tabScrollViews[i] != null) {
                        tabScrollViews[i].setPadding(0, lastHeaderPadTop, 0, lastNavPadBottom);
                    }
                }
                if (floatingToastView != null && floatingToastView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) floatingToastView.getLayoutParams();
                    lp.bottomMargin = navBottom + dp(22);
                    floatingToastView.setLayoutParams(lp);
                }
            }
            return insets;
        });
        final ViewTreeObserver.OnWindowFocusChangeListener focusListener = hasFocus -> {
            if (hasFocus) {
                nativeChipController.refreshNativeChipStates();
            }
        };
        rootView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                try {
                    ViewTreeObserver vto = v.getViewTreeObserver();
                    if (vto != null && vto.isAlive()) {
                        vto.removeOnWindowFocusChangeListener(focusListener);
                        vto.addOnWindowFocusChangeListener(focusListener);
                    }
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                try {
                    ViewTreeObserver vto = v.getViewTreeObserver();
                    if (vto != null && vto.isAlive()) {
                        vto.removeOnWindowFocusChangeListener(focusListener);
                    }
                } catch (Throwable ignored) {
                }
                clearTransientFeedback();
            }
        });
        rebuildUi();
        return rootView;
    }

    private void toggleTheme(View anchorView) {
        boolean wasLight = Theme.isLight();
        boolean switched = Theme.toggleDayNight(anchorView);
        if (!switched) {
            return;
        }
        boolean nowLight = Theme.isLight();
        if (nowLight != wasLight) {
            rebuildUi(nowLight);
        } else {
            rebuildUi(!wasLight);
            if (rootView != null) {
                rootView.postDelayed(this::rebuildUi, 250);
            }
        }
    }

    private void rebuildUi() {
        rebuildUi(Theme.isLight());
    }

    private void rebuildUi(boolean light) {
        if (rootView == null) return;
        clearTransientFeedback();
        nativeChipController.clear();
        if (updateListener != null) {
            UpdateManager.removeListener(updateListener);
            updateListener = null;
        }
        isRtl = Translator.isRtl();
        rootView.setLayoutDirection(isRtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        rootView.removeAllViews();
        tabBar = null;
        tabPager = null;
        headerRestartBtn = null;
        floatingToastView = null;
        for (int i = 0; i < TAB_COUNT; i++) {
            tabScrollViews[i] = null;
            tabContainers[i] = null;
        }

        lastLightTheme = light;
        final UiDesign.Palette p = UiDesign.Palette.of(light);
        currentPalette = p;
        cachedClientName = ClientManager.getCurrentDisplayName(context);
        nativeChipController.reset(p, isRtl, cachedClientName);
        rootView.setBackground(UiDesign.createAuroraBackground(p));

        try {
            int statusH = getDimenPx("status_bar_height");
            int navH = appliedNavInsetBottom >= 0 ? appliedNavInsetBottom : getDimenPx("navigation_bar_height");
            lastHeaderPadTop = statusH + dp(108);
            lastNavPadBottom = navH + dp(28);

            // 1. 4-page horizontal pager with independent vertical ScrollViews
            tabPager = new TabPagerView(context);
            for (int i = 0; i < TAB_COUNT; i++) {
                ScrollView sv = new ScrollView(context);
                sv.setVerticalScrollBarEnabled(false);
                sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
                sv.setClipToPadding(false);
                sv.setPadding(0, lastHeaderPadTop, 0, lastNavPadBottom);

                LinearLayout pageCol = new LinearLayout(context);
                pageCol.setOrientation(LinearLayout.VERTICAL);
                sv.addView(pageCol, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                tabScrollViews[i] = sv;
                tabContainers[i] = pageCol;
                tabPager.addView(sv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            }
            rootView.addView(tabPager, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            populateContent(p);

            // 2. Top Header + Tab Bar overlay
            LinearLayout floatingHeader = buildFloatingHeader(p, statusH);
            rootView.addView(floatingHeader, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

            // 3. Floating Toast overlay (for native-feature double-tap hints)
            floatingToastView = buildFloatingToastView(p);
            FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            toastLp.leftMargin = dp(20);
            toastLp.rightMargin = dp(20);
            toastLp.bottomMargin = navH + dp(22);
            rootView.addView(floatingToastView, toastLp);

            floatingHeader.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int h = b - t;
                int targetTop = h + dp(12);
                if (h > 0 && lastHeaderPadTop != targetTop) {
                    lastHeaderPadTop = targetTop;
                    for (int i = 0; i < TAB_COUNT; i++) {
                        if (tabScrollViews[i] != null) {
                            tabScrollViews[i].setPadding(0, targetTop, 0, lastNavPadBottom);
                        }
                    }
                }
            });

            tabPager.jumpToTab(currentTab);
            if (rootView.isAttachedToWindow()) {
                rootView.requestApplyInsets();
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    private void onUiStyleChanged() {
        if (rootView == null) return;
        rebuildUi();
        rootView.setAlpha(0.88f);
        rootView.animate().alpha(1f).setDuration(140).start();
    }

    private LinearLayout buildFloatingHeader(UiDesign.Palette p, int statusH) {
        LinearLayout headerBox = new LinearLayout(context);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        headerBox.setBackground(UiDesign.createTopScrimDrawable(p));

        View updateDot = new View(context);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(Color.rgb(34, 197, 94));
        updateDot.setBackground(dotBg);
        updateBrandDot(updateDot, UpdateManager.getState());
        updateListener = (state, release) -> updateBrandDot(updateDot, state);
        UpdateManager.addListener(updateListener);

        Drawable themeIcon = p.light
                ? UiDesign.UiIcons.moonIcon(p.usesFloatingChrome ? p.textPrimary : p.textSecondary)
                : UiDesign.UiIcons.sunIcon(p.usesFloatingChrome ? p.textPrimary : p.textSecondary);

        String[] tabTitles = new String[]{
                Translator.get(Keys.TabPrivacy),
                Translator.get(Keys.TabChats),
                Translator.get(Keys.TabAppearance),
                Translator.get(Keys.TabTools)
        };

        if (p.usesFloatingChrome) {
            headerBox.setPadding(0, statusH + dp(8), 0, dp(10));

            LinearLayout topBar = new LinearLayout(context);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            topBar.setPadding(dp(14), 0, dp(14), 0);

            ImageView backBtn = createCircleIconButton(p, UiDesign.UiIcons.backArrow(p.textPrimary));
            backBtn.setOnClickListener(v -> {
                if (onBackClick != null) onBackClick.run();
            });

            FrameLayout brandSlot = new FrameLayout(context);
            LinearLayout.LayoutParams brandSlotLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            brandSlotLp.leftMargin = dp(8);
            brandSlotLp.rightMargin = dp(8);

            LinearLayout brandPill = new LinearLayout(context);
            brandPill.setOrientation(LinearLayout.HORIZONTAL);
            brandPill.setGravity(Gravity.CENTER_VERTICAL);
            brandPill.setMinimumHeight(dp(40));
            brandPill.setPadding(dp(8), dp(6), dp(10), dp(6));
            brandPill.setBackground(UiDesign.createPillDrawable(p, dp(20)));
            brandPill.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(20)));
            UiDesign.attachPressScale(brandPill);
            brandPill.setOnClickListener(v -> CreditsSheet.show(context, this::rebuildUi));

            ImageView emblemIv = new ImageView(context);
            emblemIv.setImageDrawable(UiDesign.UiIcons.brandEmblemDrawable(p, dp(8)));
            LinearLayout.LayoutParams emblemLp = new LinearLayout.LayoutParams(dp(24), dp(24));

            TextView titleTv = new TextView(context);
            titleTv.setText(Translator.get(Keys.SettingsTitle));
            titleTv.setTextColor(p.textPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleTextLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
            ImageView chevronIv = new ImageView(context);
            chevronIv.setImageDrawable(UiDesign.UiIcons.chevronRight(p.textMuted, isRtl));
            LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(14), dp(14));

            if (isRtl) {
                chevLp.rightMargin = dp(4);
                dotLp.rightMargin = dp(6);
                emblemLp.leftMargin = dp(8);
                brandPill.addView(chevronIv, chevLp);
                brandPill.addView(updateDot, dotLp);
                brandPill.addView(titleTv, titleTextLp);
                brandPill.addView(emblemIv, emblemLp);
            } else {
                emblemLp.rightMargin = dp(8);
                dotLp.leftMargin = dp(6);
                chevLp.leftMargin = dp(4);
                brandPill.addView(emblemIv, emblemLp);
                brandPill.addView(titleTv, titleTextLp);
                brandPill.addView(updateDot, dotLp);
                brandPill.addView(chevronIv, chevLp);
            }

            brandSlot.addView(brandPill, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), Gravity.CENTER));

            LinearLayout actionPill = new LinearLayout(context);
            actionPill.setOrientation(LinearLayout.HORIZONTAL);
            actionPill.setGravity(Gravity.CENTER_VERTICAL);
            actionPill.setBackground(UiDesign.createPillDrawable(p, dp(21)));

            ImageView themeBtn = new ImageView(context);
            themeBtn.setImageDrawable(themeIcon);
            themeBtn.setScaleType(ImageView.ScaleType.CENTER);
            themeBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
            themeBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(21)));
            UiDesign.attachPressScale(themeBtn);
            themeBtn.setOnClickListener(v -> toggleTheme(v));

            View actionDivider = new View(context);
            actionDivider.setBackgroundColor(p.divider);

            ImageView restartBtn = new ImageView(context);
            restartBtn.setScaleType(ImageView.ScaleType.CENTER);
            restartBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
            restartBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(21)));
            UiDesign.attachPressScale(restartBtn);
            headerRestartBtn = restartBtn;
            updateHeaderRestartIndicator();
            restartBtn.setContentDescription(Translator.get(Keys.RestartApp));
            restartBtn.setOnClickListener(v -> restartHostApp(v));

            if (isRtl) {
                actionPill.addView(restartBtn, new LinearLayout.LayoutParams(dp(40), dp(42)));
                actionPill.addView(actionDivider, new LinearLayout.LayoutParams(Math.max(1, dp(0.75f)), dp(18)));
                actionPill.addView(themeBtn, new LinearLayout.LayoutParams(dp(40), dp(42)));

                topBar.addView(actionPill);
                topBar.addView(brandSlot, brandSlotLp);
                topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(42), dp(42)));
            } else {
                actionPill.addView(themeBtn, new LinearLayout.LayoutParams(dp(40), dp(42)));
                actionPill.addView(actionDivider, new LinearLayout.LayoutParams(Math.max(1, dp(0.75f)), dp(18)));
                actionPill.addView(restartBtn, new LinearLayout.LayoutParams(dp(40), dp(42)));

                topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(42), dp(42)));
                topBar.addView(brandSlot, brandSlotLp);
                topBar.addView(actionPill);
            }

            headerBox.addView(topBar, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            UiDesign.SegmentedTabBar segBar = new UiDesign.SegmentedTabBar(context, tabTitles, p, currentTab);
            tabBar = segBar;
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
            tabLp.setMargins(dp(14), dp(10), dp(14), 0);
            headerBox.addView(segBar, tabLp);
        } else {
            headerBox.setPadding(0, statusH, 0, 0);

            // Top Bar: [Back] [Title] [Theme | Restart | About]
            LinearLayout topBar = new LinearLayout(context);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            topBar.setPadding(dp(6), 0, dp(6), 0);

            ImageView backBtn = createBorderlessIconButton(p, UiDesign.UiIcons.backArrow(p.textPrimary));
            backBtn.setOnClickListener(v -> {
                if (onBackClick != null) onBackClick.run();
            });

            TextView titleTv = new TextView(context);
            titleTv.setText(Translator.get(Keys.SettingsTitle));
            titleTv.setTextColor(p.textPrimary);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
            titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            titleTv.setLetterSpacing(-0.02f);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            titleTv.setGravity(Gravity.CENTER_VERTICAL | (isRtl ? Gravity.RIGHT : Gravity.LEFT));
            titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            titleTv.setPadding(dp(8), dp(6), dp(8), dp(6));
            titleTv.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(10)));
            titleTv.setOnClickListener(v -> CreditsSheet.show(context, this::rebuildUi));

            ImageView themeBtn = createBorderlessIconButton(p, themeIcon);
            themeBtn.setOnClickListener(v -> toggleTheme(v));

            ImageView restartBtn = createBorderlessIconButton(p, null);
            headerRestartBtn = restartBtn;
            updateHeaderRestartIndicator();
            restartBtn.setContentDescription(Translator.get(Keys.RestartApp));
            restartBtn.setOnClickListener(v -> restartHostApp(v));

            FrameLayout infoSlot = new FrameLayout(context);
            ImageView infoBtn = createBorderlessIconButton(p, UiDesign.UiIcons.infoIcon(p.textSecondary));
            infoBtn.setContentDescription(Translator.get(Keys.CreditsTitle));
            infoBtn.setOnClickListener(v -> CreditsSheet.show(context, this::rebuildUi));
            infoSlot.addView(infoBtn, new FrameLayout.LayoutParams(dp(40), dp(40)));

            FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP | Gravity.END);
            dotLp.topMargin = dp(7);
            dotLp.setMarginEnd(dp(7));
            infoSlot.addView(updateDot, dotLp);

            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(40), dp(40));
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (isRtl) {
                titleLp.rightMargin = dp(4);
                topBar.addView(infoSlot, iconLp);
                topBar.addView(restartBtn, iconLp);
                topBar.addView(themeBtn, iconLp);
                topBar.addView(titleTv, titleLp);
                topBar.addView(backBtn, iconLp);
            } else {
                titleLp.leftMargin = dp(4);
                topBar.addView(backBtn, iconLp);
                topBar.addView(titleTv, titleLp);
                topBar.addView(themeBtn, iconLp);
                topBar.addView(restartBtn, iconLp);
                topBar.addView(infoSlot, iconLp);
            }

            headerBox.addView(topBar, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));

            UiDesign.UnderlineTabBar underlineBar = new UiDesign.UnderlineTabBar(context, tabTitles, p, currentTab);
            tabBar = underlineBar;
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
            tabLp.setMargins(dp(8), 0, dp(8), 0);
            headerBox.addView(underlineBar, tabLp);

            View bottomRule = new View(context);
            bottomRule.setBackgroundColor(p.divider);
            headerBox.addView(bottomRule, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));
        }

        tabBar.setOnTabSelectedListener(index -> {
            if (tabPager != null) {
                tabPager.springToTab(index, 0f);
            }
        });
        return headerBox;
    }

    private ImageView createCircleIconButton(UiDesign.Palette p, Drawable icon) {
        ImageView btn = new ImageView(context);
        if (icon != null) btn.setImageDrawable(icon);
        btn.setScaleType(ImageView.ScaleType.CENTER);
        btn.setPadding(dp(9), dp(9), dp(9), dp(9));
        btn.setBackground(UiDesign.createPillDrawable(p, dp(21)));
        btn.setForeground(UiDesign.createPillRippleOverlay(p.ripple, dp(21)));
        UiDesign.attachPressScale(btn);
        return btn;
    }

    private ImageView createBorderlessIconButton(UiDesign.Palette p, Drawable icon) {
        ImageView btn = new ImageView(context);
        if (icon != null) btn.setImageDrawable(icon);
        btn.setScaleType(ImageView.ScaleType.CENTER);
        btn.setPadding(dp(9), dp(9), dp(9), dp(9));
        btn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(20)));
        UiDesign.attachPressScale(btn);
        return btn;
    }

    private void populateContent(UiDesign.Palette p) {
        List<ConfigItem> items = ConfigManager.getItems();

        // Parse ConfigManager items into logical sections by HEADER
        List<SectionData> featureSections = new ArrayList<>();
        List<ConfigItem> standaloneActions = new ArrayList<>();
        SectionData current = null;

        for (ConfigItem item : items) {
            if (item == null) continue;
            int type = item.getType();
            if (type == ConfigItem.DIVIDER) {
                current = null;
                continue;
            }
            if (type == ConfigItem.HEADER) {
                current = new SectionData(item.getKey());
                featureSections.add(current);
            } else if (type == ConfigItem.INFO) {
                if (current != null) {
                    current.footnotes.add(item);
                }
            } else if (current != null) {
                if (item == ConfigManager.hideBottomBarTabs
                        && !HideBottomBarTabs.isSupported()
                        && !item.isNativeBuiltIn()) {
                    continue;
                }
                current.items.add(item);
            } else if (type == ConfigItem.TEXT) {
                standaloneActions.add(item);
            }
        }

        int hMargin = dp(p.usesFloatingChrome ? 12 : 14);
        int bMargin = dp(p.usesFloatingChrome ? 14 : 16);

        LinearLayout appearanceCol = tabContainers[TAB_APPEARANCE];
        if (appearanceCol != null) {
            LinearLayout styleCard = UiStyleSectionBuilder.buildCard(context, p, isRtl, this::onUiStyleChanged);
            appearanceCol.addView(styleCard, marginLp(hMargin, 0, hMargin, bMargin));
        }

        // Render feature sections as grouped surface cards styled by the active UiStyle
        for (SectionData sec : featureSections) {
            int tab = resolveTabForSection(sec.headerKey);
            LinearLayout pageCol = tabContainers[tab];
            LinearLayout card = buildSectionCard(sec.headerKey, sec.items, p);
            LinearLayout.LayoutParams cardLp = marginLp(hMargin, 0, hMargin, bMargin);
            if (pageCol != null) pageCol.addView(card, cardLp);

            for (ConfigItem note : sec.footnotes) {
                TextView noteTv = buildFootnoteView(note, p);
                LinearLayout.LayoutParams noteLp = marginLp(
                        dp(22), p.usesInsideSectionHeaders ? -dp(4) : -dp(8), dp(22), bMargin);
                if (pageCol != null) pageCol.addView(noteTv, noteLp);
            }
        }

        // Render standalone action items (Developer Channel, Restart App) in Tools tab
        LinearLayout toolsCol = tabContainers[TAB_TOOLS];
        if (!standaloneActions.isEmpty()) {
            LinearLayout actionsCard = buildActionsCard(standaloneActions, p);
            LinearLayout.LayoutParams actionsLp = marginLp(hMargin, 0, hMargin, bMargin);
            if (toolsCol != null) toolsCol.addView(actionsCard, actionsLp);
        }
    }

    private int resolveTabForSection(String headerKey) {
        if (Keys.GhostModeSettings.equals(headerKey)) return TAB_PRIVACY;
        if (Keys.MessagesSettings.equals(headerKey) || Keys.MediaSettings.equals(headerKey)) return TAB_CHATS;
        if (Keys.UiSettings.equals(headerKey) || Keys.StoriesSettings.equals(headerKey)
                || Keys.LiquidGlassSettings.equals(headerKey)) return TAB_APPEARANCE;
        return TAB_TOOLS;
    }

    private LinearLayout buildSectionCard(String headerKey, List<ConfigItem> items, UiDesign.Palette p) {
        if (Keys.LiquidGlassSettings.equals(headerKey)) {
            return LiquidGlassSectionBuilder.buildCard(context, p, isRtl);
        }
        if (p.usesInsideSectionHeaders) {
            LinearLayout card = createSurfaceCard(p);

            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity((isRtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            headerRow.setPadding(dp(16), dp(14), dp(16), dp(12));

            ImageView badge = new ImageView(context);
            badge.setImageDrawable(createSectionBadge(headerKey, p));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(28), dp(28));

            TextView headerTv = new TextView(context);
            headerTv.setText(Translator.get(headerKey));
            headerTv.setTextColor(p.accentBlue);
            headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            headerTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            headerTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

            if (isRtl) {
                badgeLp.leftMargin = dp(12);
                headerRow.addView(headerTv);
                headerRow.addView(badge, badgeLp);
            } else {
                badgeLp.rightMargin = dp(12);
                headerRow.addView(badge, badgeLp);
                headerRow.addView(headerTv);
            }
            card.addView(headerRow);

            for (ConfigItem item : items) {
                int type = item.getType();
                if (type == ConfigItem.SWITCH) {
                    card.addView(buildSwitchItemContainer(item, p, false));
                } else if (type == ConfigItem.EXPANDABLE_SWITCH) {
                    card.addView(buildExpandableItemContainer(item, p, false));
                } else if (type == ConfigItem.TEXT) {
                    card.addView(buildTextItemContainer(item, p, false));
                }
            }
            return card;
        }

        LinearLayout sectionWrap = new LinearLayout(context);
        sectionWrap.setOrientation(LinearLayout.VERTICAL);

        TextView headerTv = new TextView(context);
        headerTv.setText(Translator.get(headerKey));
        headerTv.setTextColor(p.accentBlue);
        headerTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        headerTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        headerTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        headerTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        headerTv.setPadding(dp(16), dp(2), dp(16), dp(7));
        sectionWrap.addView(headerTv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout card = createSurfaceCard(p);
        for (int i = 0; i < items.size(); i++) {
            ConfigItem item = items.get(i);
            boolean isFirst = (i == 0);
            int type = item.getType();
            if (type == ConfigItem.SWITCH) {
                card.addView(buildSwitchItemContainer(item, p, isFirst));
            } else if (type == ConfigItem.EXPANDABLE_SWITCH) {
                card.addView(buildExpandableItemContainer(item, p, isFirst));
            } else if (type == ConfigItem.TEXT) {
                card.addView(buildTextItemContainer(item, p, isFirst));
            }
        }

        sectionWrap.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return sectionWrap;
    }

    private LinearLayout buildActionsCard(List<ConfigItem> actions, UiDesign.Palette p) {
        LinearLayout card = createSurfaceCard(p);
        for (int i = 0; i < actions.size(); i++) {
            card.addView(buildTextItemContainer(actions.get(i), p, i == 0));
        }
        return card;
    }

    private View buildSwitchItemContainer(ConfigItem item, UiDesign.Palette p, boolean hideTopDivider) {
        if (item.isNativeBuiltIn()) {
            return buildDisabledNativeRow(item, item.getNativeTarget(), p, hideTopDivider, false, true);
        }
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        if (!hideTopDivider) {
            wrapper.addView(createHairlineDivider(p));
        }

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setMinimumHeight(dp(52));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(item.getKey()));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        String subtitle = buildSubtitleText(item);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(subtitle);
            subTv.setTextColor(p.textSecondary);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            subTv.setLineSpacing(dp(2f), 1.0f);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2.5f);
            textCol.addView(subTv, subLp);
        }
        if (item.isRestartRequired()) {
            attachRestartRequiredBadge(textCol, p);
        }
        if (item.hasNativeEquivalent()) {
            nativeChipController.attachNativeHintChip(textCol, null, item, item.getNativeTarget(), p);
        }

        UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(context, item.isEnable(), p);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(48), dp(28));
        if (isRtl) {
            swLp.rightMargin = dp(14);
            row.addView(sw, swLp);
            row.addView(textCol, textLp);
        } else {
            textLp.rightMargin = dp(14);
            row.addView(textCol, textLp);
            row.addView(sw, swLp);
        }

        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            Runnable applyChange = () -> {
                sw.setChecked(next, true);
                item.setEnable(next);
                item.run();
                updateHeaderRestartIndicator();
                nativeChipController.refreshNativeChipStates();
            };
            if (next) {
                nativeChipController.confirmNativeConflictIfNeeded(item, applyChange);
            } else {
                applyChange.run();
            }
        });

        wrapper.addView(row);
        return wrapper;
    }

    private View buildExpandableItemContainer(ConfigItem parentItem, UiDesign.Palette p, boolean hideTopDivider) {
        List<ConfigItem> children = parentItem.getChildren();

        // Case 1: Full-native expandable with a single unified destination -> render as one disabled native row
        NativeFeatureTarget unifiedTarget = parentItem.isNativeBuiltIn()
                ? parentItem.getNativeTarget()
                : parentItem.getUnifiedNativeChildrenTarget();
        if (unifiedTarget != null) {
            return buildDisabledNativeRow(parentItem, unifiedTarget, p, hideTopDivider, false, true);
        }

        // Case 2: All switch children are native, but jump to heterogeneous destinations -> muted expandable parent
        if (parentItem.isAllSwitchChildrenNative()) {
            return buildHeterogeneousNativeExpandableContainer(parentItem, p, hideTopDivider);
        }

        // Case 3: Active expandable (zero or partial native children)
        final int totalSwitchChildren = parentItem.getActiveSwitchChildCount();
        final int initialEnabled = parentItem.getEnabledActiveSwitchChildCount();
        parentItem.setEnable(initialEnabled > 0);

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        if (!hideTopDivider) {
            wrapper.addView(createHairlineDivider(p));
        }

        LinearLayout childrenContainer = new LinearLayout(context);
        childrenContainer.setOrientation(LinearLayout.VERTICAL);
        childrenContainer.setVisibility(View.GONE);

        LinearLayout parentRow = new LinearLayout(context);
        parentRow.setOrientation(LinearLayout.HORIZONTAL);
        parentRow.setGravity(Gravity.CENTER_VERTICAL);
        parentRow.setPadding(dp(16), dp(13), dp(16), dp(13));
        parentRow.setMinimumHeight(dp(52));
        parentRow.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(parentItem.getKey()));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams titleTvLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        final UiDesign.ValuePillBadge countBadge = totalSwitchChildren > 0
                ? UiDesign.createCompactExpandableCountPill(
                        context, p, initialEnabled + "/" + totalSwitchChildren, isRtl)
                : null;
        if (countBadge != null) {
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (isRtl) {
                badgeLp.rightMargin = dp(8);
                titleRow.addView(countBadge.root, badgeLp);
                titleRow.addView(titleTv, titleTvLp);
            } else {
                badgeLp.leftMargin = dp(8);
                titleRow.addView(titleTv, titleTvLp);
                titleRow.addView(countBadge.root, badgeLp);
            }
        } else {
            titleRow.addView(titleTv, titleTvLp);
        }

        LinearLayout.LayoutParams titleRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleRowLp.gravity = isRtl ? Gravity.RIGHT : Gravity.LEFT;
        textCol.addView(titleRow, titleRowLp);

        String subtitle = buildSubtitleText(parentItem);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(subtitle);
            subTv.setTextColor(p.textSecondary);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            subTv.setLineSpacing(dp(2f), 1.0f);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2.5f);
            textCol.addView(subTv, subLp);
        }
        if (parentItem.isRestartRequired()) {
            attachRestartRequiredBadge(textCol, p);
        }
        NativeFeatureTarget unifiedNativeTarget = parentItem.getUnifiedNativeEquivalentChildrenTarget();
        if (unifiedNativeTarget != null) {
            nativeChipController.attachNativeHintChip(textCol, null, parentItem, unifiedNativeTarget, p);
        }

        UiDesign.PillSwitchView parentSw = new UiDesign.PillSwitchView(context, initialEnabled > 0, p);
        View vDivider = new View(context);
        vDivider.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams vDivLp = new LinearLayout.LayoutParams(Math.max(1, dp(0.7f)), dp(26));
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams pSwLp = new LinearLayout.LayoutParams(dp(48), dp(28));
        if (isRtl) {
            pSwLp.rightMargin = dp(12);
            textLp.leftMargin = dp(12);
            parentRow.addView(parentSw, pSwLp);
            parentRow.addView(vDivider, vDivLp);
            parentRow.addView(textCol, textLp);
        } else {
            textLp.rightMargin = dp(12);
            pSwLp.leftMargin = dp(12);
            parentRow.addView(textCol, textLp);
            parentRow.addView(vDivider, vDivLp);
            parentRow.addView(parentSw, pSwLp);
        }

        wrapper.addView(parentRow);
        wrapper.addView(childrenContainer);

        final UiDesign.PillSwitchView[] childSwitches = children != null
                ? new UiDesign.PillSwitchView[children.size()]
                : new UiDesign.PillSwitchView[0];

        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                final ConfigItem child = children.get(i);
                if (child.isNativeBuiltIn()) {
                    childrenContainer.addView(buildDisabledNativeRow(
                            child, child.getNativeTarget(), p, false, true, child.getType() == ConfigItem.SWITCH));
                    continue;
                }

                childrenContainer.addView(createHairlineDivider(p, dp(32)));

                LinearLayout childRow = new LinearLayout(context);
                childRow.setOrientation(LinearLayout.HORIZONTAL);
                childRow.setGravity(Gravity.CENTER_VERTICAL);
                childRow.setPadding(isRtl ? dp(16) : dp(32), dp(13), isRtl ? dp(32) : dp(16), dp(13));
                childRow.setMinimumHeight(dp(50));
                childRow.setBackground(UiDesign.createRowRipple(p.ripple));

                if (child.getType() == ConfigItem.TEXT) {
                    LinearLayout cTextCol = new LinearLayout(context);
                    cTextCol.setOrientation(LinearLayout.VERTICAL);
                    cTextCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

                    TextView childTitle = new TextView(context);
                    childTitle.setText(Translator.get(child.getKey()));
                    childTitle.setTextColor(Color.rgb(255, 69, 58));
                    childTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
                    childTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    childTitle.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
                    childTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    cTextCol.addView(childTitle);

                    String childSub = buildSubtitleText(child);
                    if (childSub != null && !childSub.isEmpty()) {
                        TextView cSubTv = new TextView(context);
                        cSubTv.setText(childSub);
                        cSubTv.setTextColor(p.textSecondary);
                        cSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                        cSubTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
                        cSubTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                        LinearLayout.LayoutParams cSubLp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        cSubLp.topMargin = dp(2f);
                        cTextCol.addView(cSubTv, cSubLp);
                    }
                    if (child.hasNativeEquivalent()) {
                        nativeChipController.attachNativeHintChip(cTextCol, null, child, child.getNativeTarget(), p);
                    }

                    childRow.addView(cTextCol, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    childRow.setOnClickListener(v -> showClearDeletedConfirm());
                    childrenContainer.addView(childRow);
                    continue;
                }

                LinearLayout cTextCol = new LinearLayout(context);
                cTextCol.setOrientation(LinearLayout.VERTICAL);
                cTextCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

                TextView childTitle = new TextView(context);
                childTitle.setText(Translator.get(child.getKey()));
                childTitle.setTextColor(p.textPrimary);
                childTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
                childTitle.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
                childTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                cTextCol.addView(childTitle);
                if (child.isRestartRequired()) {
                    attachRestartRequiredBadge(cTextCol, p);
                }
                if (child.hasNativeEquivalent()) {
                    nativeChipController.attachNativeHintChip(cTextCol, null, child, child.getNativeTarget(), p);
                }

                UiDesign.PillSwitchView childSw = new UiDesign.PillSwitchView(context, child.isEnable(), p);
                childSwitches[i] = childSw;
                LinearLayout.LayoutParams cTextLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams cSwLp = new LinearLayout.LayoutParams(dp(48), dp(28));
                if (isRtl) {
                    cSwLp.rightMargin = dp(14);
                    childRow.addView(childSw, cSwLp);
                    childRow.addView(cTextCol, cTextLp);
                } else {
                    cTextLp.rightMargin = dp(14);
                    childRow.addView(cTextCol, cTextLp);
                    childRow.addView(childSw, cSwLp);
                }

                childRow.setOnClickListener(v -> {
                    boolean next = !childSw.isChecked();
                    Runnable applyChildChange = () -> {
                        childSw.setChecked(next, true);
                        child.setEnable(next);

                        int count = 0;
                        for (ConfigItem c : children) {
                            if (c.getType() == ConfigItem.SWITCH && !c.isNativeBuiltIn() && c.isEnable()) count++;
                        }
                        parentItem.setEnable(count > 0);
                        parentSw.setChecked(count > 0, true);
                        if (countBadge != null) {
                            countBadge.label.setText(count + "/" + totalSwitchChildren);
                        }

                        child.run();
                        updateHeaderRestartIndicator();
                        nativeChipController.refreshNativeChipStates();
                    };
                    if (next) {
                        nativeChipController.confirmNativeConflictIfNeeded(child, applyChildChange);
                    } else {
                        applyChildChange.run();
                    }
                });

                childrenContainer.addView(childRow);
            }
        }

        parentSw.setOnClickListener(v -> {
            boolean next = !parentSw.isChecked();
            Runnable applyParentChange = () -> {
                parentSw.setChecked(next, true);
                parentItem.setEnable(next);
                if (children != null) {
                    for (int i = 0; i < children.size(); i++) {
                        ConfigItem c = children.get(i);
                        if (c.getType() != ConfigItem.SWITCH || c.isNativeBuiltIn()) continue;
                        c.setEnable(next);
                        c.run();
                        if (childSwitches[i] != null) childSwitches[i].setChecked(next, true);
                    }
                    if (countBadge != null) {
                        countBadge.label.setText((next ? totalSwitchChildren : 0) + "/" + totalSwitchChildren);
                    }
                }
                updateHeaderRestartIndicator();
                nativeChipController.refreshNativeChipStates();
            };
            if (next) {
                nativeChipController.confirmNativeConflictIfNeeded(parentItem, applyParentChange);
            } else {
                applyParentChange.run();
            }
        });

        parentRow.setOnClickListener(v -> {
            boolean show = childrenContainer.getVisibility() != View.VISIBLE;
            childrenContainer.setVisibility(show ? View.VISIBLE : View.GONE);
            if (countBadge != null) {
                countBadge.chevron.animate().rotation(show ? 180f : 0f).setDuration(180).start();
            }
        });

        return wrapper;
    }

    private View buildHeterogeneousNativeExpandableContainer(ConfigItem parentItem, UiDesign.Palette p, boolean hideTopDivider) {
        List<ConfigItem> children = parentItem.getChildren();

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        if (!hideTopDivider) {
            wrapper.addView(createHairlineDivider(p));
        }

        LinearLayout childrenContainer = new LinearLayout(context);
        childrenContainer.setOrientation(LinearLayout.VERTICAL);
        childrenContainer.setVisibility(View.GONE);

        LinearLayout parentRow = new LinearLayout(context);
        parentRow.setOrientation(LinearLayout.HORIZONTAL);
        parentRow.setGravity(Gravity.CENTER_VERTICAL);
        parentRow.setPadding(dp(16), dp(13), dp(16), dp(13));
        parentRow.setMinimumHeight(dp(52));
        parentRow.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(parentItem.getKey()));
        titleTv.setTextColor(p.textDisabled);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        String subtitle = buildSubtitleText(parentItem);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(subtitle);
            subTv.setTextColor(p.textDisabledSub);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            subTv.setLineSpacing(dp(2f), 1.0f);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2.5f);
            textCol.addView(subTv, subLp);
        }

        TextView nativeNoteTv = new TextView(context);
        nativeNoteTv.setText(Translator.get(Keys.NativeBuiltInHintNoJump, getClientDisplayName()));
        nativeNoteTv.setTextColor(p.nativeChipText);
        nativeNoteTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        nativeNoteTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        nativeNoteTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        nativeNoteTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(4f);
        textCol.addView(nativeNoteTv, noteLp);

        LinearLayout endGroup = new LinearLayout(context);
        endGroup.setOrientation(LinearLayout.HORIZONTAL);
        endGroup.setGravity(Gravity.CENTER_VERTICAL);

        TextView builtInPill = buildMutedBuiltInPill(p);
        ImageView chevronIv = new ImageView(context);
        chevronIv.setImageDrawable(UiDesign.UiIcons.chevronDown(p.textMuted));
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        if (isRtl) {
            chevLp.rightMargin = dp(6);
            endGroup.addView(chevronIv, chevLp);
            endGroup.addView(builtInPill);
        } else {
            chevLp.leftMargin = dp(6);
            endGroup.addView(builtInPill);
            endGroup.addView(chevronIv, chevLp);
        }

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (isRtl) {
            endLp.rightMargin = dp(12);
            parentRow.addView(endGroup, endLp);
            parentRow.addView(textCol, textLp);
        } else {
            textLp.rightMargin = dp(12);
            parentRow.addView(textCol, textLp);
            parentRow.addView(endGroup, endLp);
        }

        wrapper.addView(parentRow);
        wrapper.addView(childrenContainer);

        if (children != null) {
            for (ConfigItem child : children) {
                if (child == null) continue;
                if (child.isNativeBuiltIn()) {
                    childrenContainer.addView(buildDisabledNativeRow(
                            child, child.getNativeTarget(), p, false, true, child.getType() == ConfigItem.SWITCH));
                } else if (child.getType() == ConfigItem.TEXT) {
                    childrenContainer.addView(createHairlineDivider(p, dp(32)));
                    LinearLayout childRow = new LinearLayout(context);
                    childRow.setOrientation(LinearLayout.HORIZONTAL);
                    childRow.setGravity(Gravity.CENTER_VERTICAL);
                    childRow.setPadding(isRtl ? dp(16) : dp(32), dp(13), isRtl ? dp(32) : dp(16), dp(13));
                    childRow.setMinimumHeight(dp(50));
                    childRow.setBackground(UiDesign.createRowRipple(p.ripple));

                    LinearLayout cTextCol = new LinearLayout(context);
                    cTextCol.setOrientation(LinearLayout.VERTICAL);
                    cTextCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

                    TextView childTitle = new TextView(context);
                    childTitle.setText(Translator.get(child.getKey()));
                    childTitle.setTextColor(Color.rgb(255, 69, 58));
                    childTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
                    childTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    childTitle.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
                    childTitle.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                    cTextCol.addView(childTitle);

                    String childSub = buildSubtitleText(child);
                    if (childSub != null && !childSub.isEmpty()) {
                        TextView cSubTv = new TextView(context);
                        cSubTv.setText(childSub);
                        cSubTv.setTextColor(p.textSecondary);
                        cSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                        cSubTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
                        cSubTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
                        LinearLayout.LayoutParams cSubLp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        cSubLp.topMargin = dp(2f);
                        cTextCol.addView(cSubTv, cSubLp);
                    }

                    childRow.addView(cTextCol, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    childRow.setOnClickListener(v -> showClearDeletedConfirm());
                    childrenContainer.addView(childRow);
                }
            }
        }

        parentRow.setOnClickListener(v -> {
            boolean show = childrenContainer.getVisibility() != View.VISIBLE;
            childrenContainer.setVisibility(show ? View.VISIBLE : View.GONE);
            chevronIv.animate().rotation(show ? 180f : 0f).setDuration(180).start();
        });

        return wrapper;
    }

    private void showClearDeletedConfirm() {
        new UiDialog.Builder(context)
                .setTitle(Translator.get(Keys.ClearDeletedMessages))
                .setMessage(Translator.get(Keys.ClearDeletedConfirm))
                .setPositiveButton(Translator.get(Keys.ClearAction), () ->
                        ShowDeletedMessages.clearAllDeletedMessages(context))
                .setNegativeButton(Translator.get(Keys.Cancel), null)
                .show();
    }

    private View buildTextItemContainer(ConfigItem item, UiDesign.Palette p, boolean hideTopDivider) {
        if (item.isNativeBuiltIn()) {
            return buildDisabledNativeRow(item, item.getNativeTarget(), p, hideTopDivider, false, false);
        }
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        if (!hideTopDivider) {
            wrapper.addView(createHairlineDivider(p));
        }

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setMinimumHeight(dp(52));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        String key = item.getKey();
        boolean isChannel = Keys.DeveloperChannel.equals(key);
        boolean isRestart = Keys.RestartApp.equals(key);
        boolean isCalendar = Keys.Calendar.equals(key);
        boolean isDownloadSpeed = Keys.DownloadSpeed.equals(key);
        boolean isAlwaysShowProxy = Keys.AlwaysShowProxy.equals(key);
        boolean isHidePhone = Keys.HidePhone.equals(key);
        boolean isCopyAttribution = Keys.SayWhereCopyCameFrom.equals(key);
        boolean isShowMediaFileSize = Keys.ShowMediaFileSize.equals(key);
        boolean isBottomBarTabs = Keys.HideBottomBarTabs.equals(key);

        ImageView iconBadge = null;
        LinearLayout.LayoutParams iconLp = null;
        if (isChannel || isRestart) {
            iconBadge = new ImageView(context);
            if (isChannel) {
                iconBadge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                        p, p.accentBlue, dp(9), UiDesign.ICON_TELEGRAM, Color.WHITE));
            } else {
                iconBadge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                        p, Color.rgb(229, 72, 77), dp(9), UiDesign.ICON_RESTART, Color.WHITE));
            }
            iconLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        }

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(key));
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTextColor(isChannel ? p.accentBlue : p.textPrimary);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        if (isChannel || isRestart) {
            titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        textCol.addView(titleTv);

        String subtitle = buildSubtitleText(item);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(subtitle);
            subTv.setTextColor(p.textSecondary);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            subTv.setLineSpacing(dp(2f), 1.0f);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2f);
            textCol.addView(subTv, subLp);
        }
        if (item.isRestartRequired()) {
            attachRestartRequiredBadge(textCol, p);
        }
        if (item.hasNativeEquivalent()) {
            nativeChipController.attachNativeHintChip(textCol, null, item, item.getNativeTarget(), p);
        }

        boolean isInlinePicker = isCalendar || isDownloadSpeed || isAlwaysShowProxy || isHidePhone;
        boolean isSheetPicker = isCopyAttribution || isShowMediaFileSize || isBottomBarTabs;
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        if (isInlinePicker) {
            final String[] options;
            if (isCalendar) {
                options = new String[]{
                        Translator.get(Keys.Gregorian),
                        Translator.get(Keys.Hijri),
                        Translator.get(Keys.Persian)
                };
            } else if (isDownloadSpeed) {
                options = new String[]{
                        Translator.get(Keys.SpeedOff),
                        Translator.get(Keys.SpeedFast),
                        Translator.get(Keys.SpeedUltra)
                };
            } else if (isHidePhone) {
                options = new String[]{
                        Translator.get(Keys.HidePhoneOff),
                        Translator.get(Keys.HidePhoneHide),
                        Translator.get(Keys.HidePhoneSpoiler)
                };
            } else {
                options = new String[]{
                        Translator.get(Keys.ProxyDisplayOff),
                        Translator.get(Keys.ProxyDisplayMenu),
                        Translator.get(Keys.ProxyDisplayTopBar)
                };
            }
            int currentVal = item.getIntValue();
            if (currentVal < 0 || currentVal >= options.length) currentVal = 0;

            final UiDesign.ValuePillBadge pillBadge = UiDesign.createExpandableValuePill(
                    context, p, options[currentVal], isRtl);
            if (isRtl) {
                LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                valLp.rightMargin = dp(12);
                row.addView(pillBadge.root, valLp);
                row.addView(textCol, textLp);
            } else {
                textLp.rightMargin = dp(12);
                row.addView(textCol, textLp);
                row.addView(pillBadge.root);
            }
            wrapper.addView(row);

            final UiDesign.ExpandableOptionTray tray = new UiDesign.ExpandableOptionTray(
                    context, options, currentVal, p, isRtl, pillBadge.chevron);
            wrapper.addView(tray, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            row.setOnClickListener(v -> tray.toggle());
            tray.setOnOptionSelectListener((which, commitAndCollapse) -> {
                Runnable applyChoice = () -> {
                    item.setIntValue(which);
                    item.run();
                    pillBadge.label.setText(options[which]);
                    updateHeaderRestartIndicator();
                    nativeChipController.refreshNativeChipStates();
                    commitAndCollapse.run();
                };
                if (which > 0) {
                    nativeChipController.confirmNativeConflictIfNeeded(item, applyChoice);
                } else {
                    applyChoice.run();
                }
            });
            return wrapper;
        } else if (isSheetPicker) {
            TextView valTv = new TextView(context);
            valTv.setTextColor(p.accentBlue);
            valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            valTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(p.accentSoft);
            pill.setCornerRadius(dp(10));
            valTv.setBackground(pill);
            valTv.setPadding(dp(10), dp(4), dp(10), dp(4));

            if (isCopyAttribution) {
                valTv.setText(getCopyAttributionLabel(CopyAttributionConfig.isEnabled()));
            } else if (isShowMediaFileSize) {
                valTv.setText(getMediaFileSizeLabel());
            } else {
                valTv.setText(getBottomBarTabsLabel());
            }

            if (isRtl) {
                LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                valLp.rightMargin = dp(12);
                row.addView(valTv, valLp);
                row.addView(textCol, textLp);
            } else {
                textLp.rightMargin = dp(12);
                row.addView(textCol, textLp);
                row.addView(valTv);
            }

            row.setOnClickListener(v -> {
                if (isCopyAttribution) {
                    CopyAttributionSheet.show(context, p, () -> {
                        boolean enabled = CopyAttributionConfig.isEnabled();
                        item.setEnable(enabled);
                        valTv.setText(getCopyAttributionLabel(enabled));
                        ForwardAsCopyHelper.init();
                        updateHeaderRestartIndicator();
                    });
                } else if (isShowMediaFileSize) {
                    MediaFileSizeSheet.show(context, p, () -> {
                        boolean enabled = MediaFileSizeConfig.isEnabled();
                        item.setEnable(enabled);
                        valTv.setText(getMediaFileSizeLabel());
                        if (enabled) {
                            ShowMediaFileSize.init();
                        }
                    });
                } else {
                    nativeChipController.confirmNativeConflictIfNeeded(item, () ->
                            BottomBarTabsSheet.show(context, p, () -> {
                                item.setEnable(BottomBarTabsConfig.isCustomized());
                                valTv.setText(getBottomBarTabsLabel());
                                HideBottomBarTabs.init();
                            }));
                }
            });
        } else {
            if (iconBadge != null && iconLp != null) {
                if (isRtl) {
                    iconLp.leftMargin = dp(14);
                    row.addView(textCol, textLp);
                    row.addView(iconBadge, iconLp);
                } else {
                    iconLp.rightMargin = dp(14);
                    row.addView(iconBadge, iconLp);
                    row.addView(textCol, textLp);
                }
            } else {
                row.addView(textCol, textLp);
            }
            if (isChannel) {
                row.setOnClickListener(v -> {
                    try {
                        Browser.openUrl(context, "https://t.me/televipnext");
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                });
            } else if (isRestart) {
                row.setOnClickListener(v -> restartHostApp(row));
            }
        }

        wrapper.addView(row);
        return wrapper;
    }

    private TextView buildFootnoteView(ConfigItem item, UiDesign.Palette p) {
        TextView tv = new TextView(context);
        tv.setText(Translator.get(item.getKey()));
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setLineSpacing(dp(2f), 1.0f);
        tv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        final boolean[] expanded = {false};
        tv.setOnClickListener(v -> {
            expanded[0] = !expanded[0];
            if (expanded[0]) {
                tv.setMaxLines(Integer.MAX_VALUE);
                tv.setEllipsize(null);
            } else {
                tv.setMaxLines(2);
                tv.setEllipsize(TextUtils.TruncateAt.END);
            }
        });
        return tv;
    }

    private void restartHostApp(View anchor) {
        RestartTrampolineActivity.restartHost(Utils.getCurrentActivity());
    }

    private void updateHeaderRestartIndicator() {
        if (headerRestartBtn == null || currentPalette == null) return;
        int iconColor = hasPendingRestartChanges()
                ? currentPalette.restartBadgeText
                : currentPalette.textSecondary;
        headerRestartBtn.setImageDrawable(UiDesign.UiIcons.restartIcon(iconColor));
    }

    private void updateBrandDot(View updateDot, UpdateManager.State state) {
        if (updateDot == null) return;
        boolean ready = state == UpdateManager.State.READY_TO_INSTALL
                || state == UpdateManager.State.INSTALLED_NEEDS_RESTART;
        updateDot.setVisibility(ready ? View.VISIBLE : View.GONE);
    }

    private View buildDisabledNativeRow(
            ConfigItem item,
            NativeFeatureTarget target,
            UiDesign.Palette p,
            boolean hideTopDivider,
            boolean isChild,
            boolean useDisabledSwitch) {
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        if (!hideTopDivider) {
            wrapper.addView(createHairlineDivider(p, isChild ? dp(32) : dp(16)));
        }

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (isChild) {
            row.setPadding(isRtl ? dp(16) : dp(32), dp(12), isRtl ? dp(32) : dp(16), dp(12));
            row.setMinimumHeight(dp(50));
        } else {
            row.setPadding(dp(16), dp(13), dp(16), dp(13));
            row.setMinimumHeight(dp(52));
        }
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(item.getKey()));
        titleTv.setTextColor(p.textDisabled);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        String subtitle = buildSubtitleText(item);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(subtitle);
            subTv.setTextColor(p.textDisabledSub);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, isChild ? 12.5f : 13f);
            subTv.setLineSpacing(dp(2f), 1.0f);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2f);
            textCol.addView(subTv, subLp);
        }

        nativeChipController.attachNativeHintChip(textCol, row, item, target, p);

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (useDisabledSwitch) {
            UiDesign.PillSwitchView sw = new UiDesign.PillSwitchView(context, false, p);
            sw.setDisabled(true);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(48), dp(28));
            if (isRtl) {
                swLp.rightMargin = dp(14);
                row.addView(sw, swLp);
                row.addView(textCol, textLp);
            } else {
                textLp.rightMargin = dp(14);
                row.addView(textCol, textLp);
                row.addView(sw, swLp);
            }
        } else {
            TextView builtInPill = buildMutedBuiltInPill(p);
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (isRtl) {
                pillLp.rightMargin = dp(12);
                row.addView(builtInPill, pillLp);
                row.addView(textCol, textLp);
            } else {
                textLp.rightMargin = dp(12);
                row.addView(textCol, textLp);
                row.addView(builtInPill, pillLp);
            }
        }

        wrapper.addView(row);
        return wrapper;
    }

    private TextView buildMutedBuiltInPill(UiDesign.Palette p) {
        TextView pillTv = new TextView(context);
        pillTv.setText(Translator.get(Keys.NativeBuiltInBadge));
        pillTv.setTextColor(p.textMuted);
        pillTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        pillTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pillTv.setSingleLine(true);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(p.nativeMutedPillBg);
        pill.setCornerRadius(dp(10));
        pillTv.setBackground(pill);
        pillTv.setPadding(dp(10), dp(4), dp(10), dp(4));
        return pillTv;
    }

    private TextView buildFloatingToastView(UiDesign.Palette p) {
        TextView tv = new TextView(context);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        tv.setPadding(dp(16), dp(9), dp(16), dp(9));
        tv.setBackground(UiDesign.createFloatingToastDrawable(p, dp(20)));
        tv.setElevation(dp(6));
        tv.setAlpha(0f);
        tv.setVisibility(View.GONE);
        return tv;
    }

    private void showFloatingToast(String text, long durationMs) {
        if (floatingToastView == null || TextUtils.isEmpty(text)) return;
        if (hideToastRunnable != null) {
            uiHandler.removeCallbacks(hideToastRunnable);
            hideToastRunnable = null;
        }
        floatingToastView.setText(text);
        floatingToastView.setVisibility(View.VISIBLE);
        floatingToastView.bringToFront();
        floatingToastView.animate().withEndAction(null).cancel();
        floatingToastView.animate().alpha(1f).setDuration(150).start();
        hideToastRunnable = () -> {
            if (floatingToastView != null) {
                floatingToastView.animate().alpha(0f).setDuration(220)
                        .withEndAction(() -> {
                            if (floatingToastView != null) {
                                floatingToastView.setVisibility(View.GONE);
                            }
                        }).start();
            }
        };
        uiHandler.postDelayed(hideToastRunnable, durationMs);
    }

    private void hideFloatingToastImmediate() {
        if (hideToastRunnable != null) {
            uiHandler.removeCallbacks(hideToastRunnable);
            hideToastRunnable = null;
        }
        if (floatingToastView != null) {
            floatingToastView.animate().withEndAction(null).cancel();
            floatingToastView.setAlpha(0f);
            floatingToastView.setVisibility(View.GONE);
        }
    }

    private void clearTransientFeedback() {
        hideFloatingToastImmediate();
    }

    private String getClientDisplayName() {
        if (cachedClientName == null || cachedClientName.isEmpty()) {
            cachedClientName = ClientManager.getCurrentDisplayName(context);
        }
        return cachedClientName;
    }

    private void attachRestartRequiredBadge(LinearLayout textCol, UiDesign.Palette p) {
        LinearLayout badgeBox = new LinearLayout(context);
        badgeBox.setOrientation(LinearLayout.HORIZONTAL);
        badgeBox.setGravity(Gravity.CENTER_VERTICAL);
        badgeBox.setPadding(dp(8), dp(3.5f), dp(8), dp(3.5f));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(6));
        badgeBg.setColor(p.restartBadgeBg);
        badgeBg.setStroke(Math.max(1, dp(0.75f)), p.restartBadgeBorder);
        badgeBox.setBackground(badgeBg);

        ImageView iconIv = new ImageView(context);
        iconIv.setImageDrawable(UiDesign.UiIcons.restartIcon(p.restartBadgeText));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(11), dp(11));

        TextView labelTv = new TextView(context);
        labelTv.setText(Translator.get(Keys.RestartRequired));
        labelTv.setTextColor(p.restartBadgeText);
        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        labelTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelTv.setSingleLine(true);
        labelTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        labelTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);

        if (isRtl) {
            iconLp.leftMargin = dp(5);
            badgeBox.addView(labelTv);
            badgeBox.addView(iconIv, iconLp);
        } else {
            iconLp.rightMargin = dp(5);
            badgeBox.addView(iconIv, iconLp);
            badgeBox.addView(labelTv);
        }

        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.topMargin = dp(6f);
        badgeLp.gravity = isRtl ? Gravity.RIGHT : Gravity.LEFT;
        textCol.addView(badgeBox, badgeLp);
    }

    private String buildSubtitleText(ConfigItem item) {
        String desc = Translator.getOrDefault(item.getKey() + "Desc", null);
        if (desc == null || desc.isEmpty()) {
            desc = item.getValue();
        }
        return desc;
    }

    private Drawable createSectionBadge(String headerKey, UiDesign.Palette p) {
        int r = dp(8);
        int bgColor;
        int iconType;
        if (Keys.GhostModeSettings.equals(headerKey)) {
            bgColor = Color.rgb(139, 107, 255);
            iconType = UiDesign.ICON_GHOST;
        } else if (Keys.MessagesSettings.equals(headerKey)) {
            bgColor = Color.rgb(52, 199, 89);
            iconType = UiDesign.ICON_MESSAGES;
        } else if (Keys.MediaSettings.equals(headerKey)) {
            bgColor = Color.rgb(255, 77, 126);
            iconType = UiDesign.ICON_MEDIA;
        } else if (Keys.ConnectionsSettings.equals(headerKey)) {
            bgColor = Color.rgb(14, 165, 233);
            iconType = UiDesign.ICON_CONNECTIONS;
        } else if (Keys.UiSettings.equals(headerKey)) {
            bgColor = Color.rgb(42, 196, 155);
            iconType = UiDesign.ICON_UI;
        } else if (Keys.StoriesSettings.equals(headerKey)) {
            bgColor = Color.rgb(175, 82, 222);
            iconType = UiDesign.ICON_STORIES;
        } else if (Keys.PremiumSettings.equals(headerKey)) {
            bgColor = Color.rgb(120, 92, 246);
            iconType = UiDesign.ICON_PREMIUM;
        } else {
            bgColor = Color.rgb(255, 138, 52);
            iconType = UiDesign.ICON_SPARKLES;
        }
        return UiDesign.UiIcons.badgeDrawable(p, bgColor, r, iconType, Color.WHITE);
    }

    private LinearLayout createSurfaceCard(UiDesign.Palette p) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiDesign.createCardDrawable(p, dp(p.cardRadiusDp)));
        card.setClipToOutline(true);
        return card;
    }

    private View createHairlineDivider(UiDesign.Palette p) {
        return createHairlineDivider(p, dp(16));
    }

    private View createHairlineDivider(UiDesign.Palette p, int startMarginPx) {
        View div = new View(context);
        div.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f)));
        lp.leftMargin = isRtl ? dp(16) : startMarginPx;
        lp.rightMargin = isRtl ? startMarginPx : dp(16);
        div.setLayoutParams(lp);
        return div;
    }

    private String getCopyAttributionLabel(boolean enabled) {
        return Translator.get(enabled ? Keys.CopyAttrOn : Keys.CopyAttrOff);
    }

    private String getMediaFileSizeLabel() {
        return MediaFileSizeConfig.formatSummaryLabel(
                MediaFileSizeConfig.load(),
                Translator.get(Keys.MediaFileSizeOn),
                Translator.get(Keys.MediaFileSizeOff));
    }

    private String getBottomBarTabsLabel() {
        return BottomBarTabsConfig.formatSummaryLabel(
                BottomBarTabsConfig.load(),
                Translator.get(Keys.BottomTabsDefault),
                Translator.get(Keys.BottomTabsCustom),
                Translator.get(Keys.BottomTabsHidden));
    }

    private LinearLayout.LayoutParams marginLp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private int getDimenPx(String name) {
        int id = context.getResources().getIdentifier(name, "dimen", "android");
        return id > 0 ? context.getResources().getDimensionPixelSize(id) : 0;
    }

    private int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    private static final class SectionData {
        final String headerKey;
        final List<ConfigItem> items = new ArrayList<>();
        final List<ConfigItem> footnotes = new ArrayList<>();

        SectionData(String headerKey) {
            this.headerKey = headerKey;
        }
    }

    private final class TabPagerView extends FrameLayout implements Choreographer.FrameCallback {
        private static final float SPRING_OMEGA = 14.5f;

        private final float edgeBackWidth;
        private final int touchSlop;
        private float pagerPos = currentTab;
        private float downX;
        private float downY;
        private float dragAnchorX;
        private float dragStartPos;
        private int dragStartTab;
        private boolean isHorizontalDrag;
        private boolean lockedVertical;
        private VelocityTracker velocityTracker;

        private boolean springRunning;
        private long springStartNanos;
        private float springStartOffset;
        private float springStartVel;
        private int springTarget;

        TabPagerView(Context ctx) {
            super(ctx);
            this.edgeBackWidth = dp(32);
            this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        }

        void jumpToTab(int tab) {
            int clamped = Math.max(0, Math.min(TAB_COUNT - 1, tab));
            cancelSpring();
            currentTab = clamped;
            applyOffset(clamped);
            if (tabBar != null) {
                tabBar.setSelectedTab(clamped, false);
            }
        }

        void springToTab(int target, float initialVelPagesPerSec) {
            int clamped = Math.max(0, Math.min(TAB_COUNT - 1, target));
            cancelSpring();
            currentTab = clamped;
            springTarget = clamped;
            springStartOffset = pagerPos - clamped;
            springStartVel = Math.max(-6.5f, Math.min(6.5f, initialVelPagesPerSec));
            if (Math.abs(springStartOffset) < 0.001f && Math.abs(springStartVel) < 0.01f) {
                applyOffset(clamped);
                if (tabBar != null) {
                    tabBar.setSelectedTab(clamped, false);
                }
                return;
            }
            springStartNanos = System.nanoTime();
            springRunning = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        void cancelSpring() {
            if (springRunning) {
                springRunning = false;
                Choreographer.getInstance().removeFrameCallback(this);
            }
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            if (!springRunning) return;
            float t = Math.max(0f, (frameTimeNanos - springStartNanos) * 1e-9f);
            float exp = (float) Math.exp(-SPRING_OMEGA * t);
            float a = springStartVel + SPRING_OMEGA * springStartOffset;
            float x = (springStartOffset + a * t) * exp;
            float v = (springStartVel - SPRING_OMEGA * a * t) * exp;

            if ((Math.abs(x) < 0.0008f && Math.abs(v) < 0.01f) || t >= 0.8f) {
                springRunning = false;
                applyOffset(springTarget);
                if (tabBar != null) {
                    tabBar.setSelectedTab(springTarget, false);
                }
                return;
            }

            applyOffset(springTarget + x);
            Choreographer.getInstance().postFrameCallback(this);
        }

        private void applyOffset(float pos) {
            pagerPos = pos;
            int w = getWidth();
            if (w > 0) {
                int count = getChildCount();
                for (int i = 0; i < count; i++) {
                    View page = getChildAt(i);
                    float diff = i - pos;
                    page.setTranslationX(diff * w);
                    int vis = Math.abs(diff) < 1.05f ? View.VISIBLE : View.INVISIBLE;
                    if (page.getVisibility() != vis) {
                        page.setVisibility(vis);
                    }
                }
            }
            if (tabBar != null) {
                tabBar.setDragPosition(pos);
            }
        }

        private boolean isBackEdgeGesture(float dx) {
            return downX <= edgeBackWidth && dx > 0;
        }

        private void recycleTracker() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            applyOffset(pagerPos);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            cancelSpring();
            recycleTracker();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                isHorizontalDrag = false;
                lockedVertical = false;
                recycleTracker();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(ev);
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (velocityTracker != null) velocityTracker.addMovement(ev);
                if (!lockedVertical && !isHorizontalDrag) {
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (isBackEdgeGesture(dx)) {
                        lockedVertical = true;
                        return false;
                    }
                    if (Math.abs(dy) > touchSlop && Math.abs(dy) >= Math.abs(dx)) {
                        lockedVertical = true;
                    } else if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                        cancelSpring();
                        isHorizontalDrag = true;
                        dragAnchorX = ev.getX();
                        dragStartPos = pagerPos;
                        dragStartTab = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(pagerPos)));
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        return true;
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                isHorizontalDrag = false;
                lockedVertical = false;
                recycleTracker();
            }
            return isHorizontalDrag;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            velocityTracker.addMovement(ev);

            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (!isHorizontalDrag && !lockedVertical) {
                    if (isBackEdgeGesture(dx)) {
                        lockedVertical = true;
                    } else if (Math.abs(dy) > touchSlop && Math.abs(dy) >= Math.abs(dx)) {
                        lockedVertical = true;
                    } else if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                        cancelSpring();
                        isHorizontalDrag = true;
                        dragAnchorX = ev.getX();
                        dragStartPos = pagerPos;
                        dragStartTab = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(pagerPos)));
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                }
                if (isHorizontalDrag) {
                    float w = Math.max(1f, getWidth());
                    float rawPos = dragStartPos - (ev.getX() - dragAnchorX) / w;
                    float max = TAB_COUNT - 1;
                    if (rawPos < 0f) {
                        float over = -rawPos;
                        rawPos = -(over / (1f + over * 3.5f)) * 0.45f;
                    } else if (rawPos > max) {
                        float over = rawPos - max;
                        rawPos = max + (over / (1f + over * 3.5f)) * 0.45f;
                    }
                    applyOffset(rawPos);
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (isHorizontalDrag) {
                    velocityTracker.computeCurrentVelocity(1000);
                    float vx = velocityTracker.getXVelocity();
                    recycleTracker();
                    isHorizontalDrag = false;
                    lockedVertical = false;

                    float w = Math.max(1f, getWidth());
                    float velPagesPerSec = -vx / w;
                    float projected = pagerPos + velPagesPerSec * 0.14f;
                    int minTab = Math.max(0, dragStartTab - 1);
                    int maxTab = Math.min(TAB_COUNT - 1, dragStartTab + 1);
                    int target = action == MotionEvent.ACTION_UP
                            ? Math.max(minTab, Math.min(maxTab, Math.round(projected)))
                            : dragStartTab;
                    springToTab(target, velPagesPerSec);
                    return true;
                }
                isHorizontalDrag = false;
                lockedVertical = false;
                recycleTracker();
            }
            return true;
        }
    }
}
