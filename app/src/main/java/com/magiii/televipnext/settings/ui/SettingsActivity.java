package com.magiii.televipnext.settings.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.Configs.NativeFeatureTarget;
import com.magiii.televipnext.features.connections.ProxyScraper;
import com.magiii.televipnext.features.connections.ProxyScraperConfig;
import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.filters.MessageFilterHooks;
import com.magiii.televipnext.features.translator.TranslatorConfig;
import com.magiii.televipnext.features.translator.TranslatorHooks;
import com.magiii.televipnext.features.ghostMode.HidePhone;
import com.magiii.televipnext.features.media.MediaFileSizeConfig;
import com.magiii.televipnext.features.media.ShowMediaFileSize;
import com.magiii.televipnext.features.other.CopyAttributionConfig;
import com.magiii.televipnext.features.other.ForwardAsCopyHelper;
import com.magiii.televipnext.features.ui.BottomBarTabsConfig;
import com.magiii.televipnext.features.ui.HideBottomBarTabs;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.ui.RestartTrampolineActivity;
import com.magiii.televipnext.updater.BuildIdentity;
import com.magiii.televipnext.updater.UpdateManager;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.virtuals.ActionBar.Theme;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.messenger.browser.Browser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
    private Runnable onWelcomeUnlocked;
    private WelcomeGate welcomeGate;
    private boolean welcomeUnlockedForSession = false;
    private boolean lastLightTheme;

    private boolean isSearchActive = false;
    private int searchAnimGeneration = 0;
    private SearchOverlayLayout searchOverlay;
    private LinearLayout normalHeader;
    private LinearLayout searchHeader;
    private EditText searchInput;
    private ImageView searchClearBtn;
    private ScrollView searchResultsScroll;
    private LinearLayout searchResultsContainer;
    private LinearLayout pullHintPill;
    private ImageView pullHintIcon;
    private TextView pullHintText;
    private Boolean lastPullHintReady = null;
    private int lastSearchHeaderPadTop = 0;

    private final List<SettingsSearchIndex.Entry> searchEntries = new ArrayList<>();
    private final Map<String, View> searchableRowViews = new HashMap<>();
    private final Map<String, Runnable> expandableOpenRunners = new HashMap<>();
    private int indexingTab = TAB_PRIVACY;
    private String indexingSectionTitle = "";
    private String indexingTabTitle = "";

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

    public void setOnWelcomeUnlocked(Runnable callback) {
        this.onWelcomeUnlocked = callback;
    }

    public boolean isWelcomeGateActive() {
        return welcomeGate != null && welcomeGate.isActive();
    }

    public boolean canSwipeBack(MotionEvent ev) {
        if (isWelcomeGateActive()) {
            return true;
        }
        if (isSearchActive) {
            return false;
        }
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

    public boolean handleBackPress(boolean invoked) {
        if (isWelcomeGateActive()) {
            return false;
        }
        if (isSearchActive) {
            if (invoked) {
                closeSearch();
            }
            return true;
        }
        return false;
    }

    public void onHostResume() {
        nativeChipController.refreshNativeChipStates();
        updateHeaderRestartIndicator();
        if (rootView != null && lastLightTheme != Theme.isLight()) {
            rebuildUi();
        }
    }

    public void onHostDestroy() {
        destroyWelcomeGate();
        hideSearchKeyboard();
        isSearchActive = false;
        searchAnimGeneration++;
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
                if (searchResultsScroll != null) {
                    searchResultsScroll.setPadding(0, lastSearchHeaderPadTop, 0, lastNavPadBottom);
                }
                if (floatingToastView != null && floatingToastView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) floatingToastView.getLayoutParams();
                    lp.bottomMargin = navBottom + dp(22);
                    floatingToastView.setLayoutParams(lp);
                }
                if (welcomeGate != null) {
                    welcomeGate.updateNavBarInset(navBottom);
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
        hideSearchKeyboard();
        isSearchActive = false;
        searchAnimGeneration++;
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
        searchOverlay = null;
        normalHeader = null;
        searchHeader = null;
        searchInput = null;
        searchClearBtn = null;
        searchResultsScroll = null;
        searchResultsContainer = null;
        pullHintPill = null;
        pullHintIcon = null;
        pullHintText = null;
        lastPullHintReady = null;
        searchEntries.clear();
        searchableRowViews.clear();
        expandableOpenRunners.clear();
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
            lastSearchHeaderPadTop = statusH + dp(70);
            lastNavPadBottom = navH + dp(28);

            // 1. 4-page horizontal pager with independent Pull-to-Search vertical ScrollViews
            tabPager = new TabPagerView(context);
            for (int i = 0; i < TAB_COUNT; i++) {
                LinearLayout pageCol = new LinearLayout(context);
                pageCol.setOrientation(LinearLayout.VERTICAL);

                PullToSearchScrollView sv = new PullToSearchScrollView(context, pageCol, p);
                sv.setVerticalScrollBarEnabled(false);
                sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
                sv.setClipToPadding(false);
                sv.setPadding(0, lastHeaderPadTop, 0, lastNavPadBottom);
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

            boolean christmas = ChristmasTheme.isActive();
            if (christmas) {
                ChristmasDecor.SnowfallOverlayView snowfall =
                        new ChristmasDecor.SnowfallOverlayView(context, p.light);
                rootView.addView(snowfall, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            }

            // 2. Pull-to-Search floating hint pill (shown while pulling down at top)
            pullHintPill = buildPullHintPill(p);
            FrameLayout.LayoutParams pullLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            pullLp.topMargin = lastHeaderPadTop + dp(4);
            rootView.addView(pullHintPill, pullLp);

            // 3. Top Header + Tab Bar overlay
            normalHeader = buildFloatingHeader(p, statusH);
            rootView.addView(normalHeader, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

            if (christmas) {
                ChristmasDecor.FairyLightsView lights =
                        new ChristmasDecor.FairyLightsView(context, p.light);
                FrameLayout.LayoutParams lightsLp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, dp(26), Gravity.TOP);
                lightsLp.topMargin = Math.max(0, statusH - dp(2));
                rootView.addView(lights, lightsLp);
            }

            // 4. Fullscreen Search Overlay (results + header, supports reverse Pull-to-Search dismiss)
            searchOverlay = new SearchOverlayLayout(context);
            searchOverlay.setVisibility(View.GONE);
            searchResultsScroll = buildSearchResultsView();
            searchOverlay.addView(searchResultsScroll, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            searchHeader = buildSearchHeader(p, statusH);
            searchOverlay.addView(searchHeader, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
            rootView.addView(searchOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            // 5. Full-screen first-run Welcome notice screen (with optional pre-checked @televipnext join)
            destroyWelcomeGate();
            if (!welcomeUnlockedForSession && WelcomeGate.shouldShowGate()) {
                welcomeGate = new WelcomeGate(
                        context, p, statusH, navH,
                        new WelcomeGate.Callbacks() {
                            @Override
                            public void onUnlocked(boolean justJoined) {
                                welcomeUnlockedForSession = true;
                                welcomeGate = null;
                                if (justJoined) {
                                    showFloatingToast(Translator.get(Keys.JoinedTeleVip), 2200L);
                                }
                                if (onWelcomeUnlocked != null) {
                                    onWelcomeUnlocked.run();
                                }
                            }

                            @Override
                            public void onCloseRequested() {
                                if (onBackClick != null) {
                                    onBackClick.run();
                                }
                            }
                        });
                rootView.addView(welcomeGate.getView(), new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            }

            // 6. Floating Toast overlay (for native-feature double-tap hints & onboarding feedback)
            floatingToastView = buildFloatingToastView(p);
            FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            toastLp.leftMargin = dp(20);
            toastLp.rightMargin = dp(20);
            toastLp.bottomMargin = navH + dp(22);
            rootView.addView(floatingToastView, toastLp);

            normalHeader.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int h = b - t;
                int targetTop = h + dp(12);
                if (h > 0 && lastHeaderPadTop != targetTop) {
                    lastHeaderPadTop = targetTop;
                    for (int i = 0; i < TAB_COUNT; i++) {
                        if (tabScrollViews[i] != null) {
                            tabScrollViews[i].setPadding(0, targetTop, 0, lastNavPadBottom);
                        }
                    }
                    if (pullHintPill != null && pullHintPill.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pullHintPill.getLayoutParams();
                        lp.topMargin = targetTop + dp(4);
                        pullHintPill.setLayoutParams(lp);
                    }
                }
            });

            searchHeader.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int h = b - t;
                int targetTop = h + dp(12);
                if (h > 0 && lastSearchHeaderPadTop != targetTop) {
                    lastSearchHeaderPadTop = targetTop;
                    if (searchResultsScroll != null) {
                        searchResultsScroll.setPadding(0, targetTop, 0, lastNavPadBottom);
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
        updateListener = (state, release) -> {
            updateBrandDot(updateDot, state);
            updateHeaderRestartIndicator();
        };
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

        final boolean christmas = ChristmasTheme.isActive();
        if (p.usesFloatingChrome) {
            headerBox.setPadding(0, statusH + dp(christmas ? 16 : 8), 0, dp(10));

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

            TextView devBadge = BuildIdentity.isDevBuild() ? createHeaderDevBadge(p) : null;
            if (isRtl) {
                chevLp.rightMargin = dp(4);
                dotLp.rightMargin = dp(6);
                emblemLp.leftMargin = dp(8);
                brandPill.addView(chevronIv, chevLp);
                brandPill.addView(updateDot, dotLp);
                if (devBadge != null) {
                    LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    devLp.rightMargin = dp(6);
                    brandPill.addView(devBadge, devLp);
                }
                if (christmas) {
                    ImageView hollyIv = new ImageView(context);
                    hollyIv.setImageDrawable(ChristmasDecor.createHollyDrawable());
                    LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(16), dp(16));
                    hLp.rightMargin = dp(5);
                    brandPill.addView(hollyIv, hLp);
                }
                brandPill.addView(titleTv, titleTextLp);
                brandPill.addView(emblemIv, emblemLp);
            } else {
                emblemLp.rightMargin = dp(8);
                dotLp.leftMargin = dp(6);
                chevLp.leftMargin = dp(4);
                brandPill.addView(emblemIv, emblemLp);
                brandPill.addView(titleTv, titleTextLp);
                if (christmas) {
                    ImageView hollyIv = new ImageView(context);
                    hollyIv.setImageDrawable(ChristmasDecor.createHollyDrawable());
                    LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(16), dp(16));
                    hLp.leftMargin = dp(5);
                    brandPill.addView(hollyIv, hLp);
                }
                if (devBadge != null) {
                    LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    devLp.leftMargin = dp(6);
                    brandPill.addView(devBadge, devLp);
                }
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
            headerBox.setPadding(0, statusH + dp(christmas ? 12 : 0), 0, 0);

            // Top Bar: [Back] [Title] [Theme | Restart | About]
            LinearLayout topBar = new LinearLayout(context);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            topBar.setPadding(dp(6), 0, dp(6), 0);

            ImageView backBtn = createBorderlessIconButton(p, UiDesign.UiIcons.backArrow(p.textPrimary));
            backBtn.setOnClickListener(v -> {
                if (onBackClick != null) onBackClick.run();
            });

            LinearLayout titleGroup = new LinearLayout(context);
            titleGroup.setOrientation(LinearLayout.HORIZONTAL);
            titleGroup.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            titleGroup.setGravity(Gravity.CENTER_VERTICAL | (isRtl ? Gravity.RIGHT : Gravity.LEFT));
            titleGroup.setPadding(dp(8), dp(6), dp(8), dp(6));
            titleGroup.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(10)));
            titleGroup.setOnClickListener(v -> CreditsSheet.show(context, this::rebuildUi));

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

            TextView classicDevBadge = BuildIdentity.isDevBuild() ? createHeaderDevBadge(p) : null;
            if (isRtl) {
                if (classicDevBadge != null) {
                    LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    devLp.rightMargin = dp(6);
                    titleGroup.addView(classicDevBadge, devLp);
                }
                if (christmas) {
                    ImageView hollyIv = new ImageView(context);
                    hollyIv.setImageDrawable(ChristmasDecor.createHollyDrawable());
                    LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(18), dp(18));
                    hLp.rightMargin = dp(6);
                    titleGroup.addView(hollyIv, hLp);
                }
                titleGroup.addView(titleTv);
            } else {
                titleGroup.addView(titleTv);
                if (christmas) {
                    ImageView hollyIv = new ImageView(context);
                    hollyIv.setImageDrawable(ChristmasDecor.createHollyDrawable());
                    LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(18), dp(18));
                    hLp.leftMargin = dp(6);
                    titleGroup.addView(hollyIv, hLp);
                }
                if (classicDevBadge != null) {
                    LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    devLp.leftMargin = dp(6);
                    titleGroup.addView(classicDevBadge, devLp);
                }
            }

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
                topBar.addView(titleGroup, titleLp);
                topBar.addView(backBtn, iconLp);
            } else {
                titleLp.leftMargin = dp(4);
                topBar.addView(backBtn, iconLp);
                topBar.addView(titleGroup, titleLp);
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
            indexingTab = TAB_APPEARANCE;
            indexingTabTitle = getTabTitle(TAB_APPEARANCE);
            indexingSectionTitle = Translator.get(Keys.UiStyleSettings);
            LinearLayout styleCard = UiStyleSectionBuilder.buildCard(context, p, isRtl, this::onUiStyleChanged);
            String uiStyleExtra = Translator.get(Keys.UiStyleClean) + " "
                    + Translator.get(Keys.UiStyleLiquidGlass) + " "
                    + Translator.get(Keys.UiStyleNeonAurora);
            registerSearchEntry(Keys.UiStyleSettings, styleCard,
                    Translator.get(Keys.UiStyleSettings),
                    Translator.getOrDefault(Keys.UiStyleDesc, null),
                    null, uiStyleExtra);
            registerSearchEntry(Keys.ChristmasMode, styleCard,
                    Translator.get(Keys.ChristmasMode),
                    Translator.getOrDefault(Keys.ChristmasModeDesc, null),
                    null, "christmas noel xmas snow santa winter holiday giang sinh tuyet");
            appearanceCol.addView(styleCard, marginLp(hMargin, 0, hMargin, bMargin));
        }

        // Prominent Centralized Vault card at the top of Tools tab
        LinearLayout toolsColTop = tabContainers[TAB_TOOLS];
        if (toolsColTop != null) {
            indexingTab = TAB_TOOLS;
            indexingTabTitle = getTabTitle(TAB_TOOLS);
            indexingSectionTitle = Translator.get(Keys.VaultTitle);
            LinearLayout vaultCard = buildVaultEntryCard(p);
            String vaultExtra = Translator.get(Keys.VaultTabDeleted) + " "
                    + Translator.get(Keys.VaultTabEdited) + " "
                    + Translator.get(Keys.VaultTabManage) + " "
                    + Translator.get(Keys.VaultExportBtn) + " "
                    + Translator.get(Keys.VaultImportBtn) + " "
                    + Translator.get(Keys.ShowDeletedMessages) + " "
                    + Translator.get(Keys.EditsHistory)
                    + " vault archive backup export import zip json deleted edited media restore kho";
            registerSearchEntry(Keys.VaultTitle, vaultCard,
                    Translator.get(Keys.VaultTitle),
                    Translator.get(Keys.VaultSubtitle),
                    null, vaultExtra);
            toolsColTop.addView(vaultCard, marginLp(hMargin, 0, hMargin, bMargin));

            indexingSectionTitle = Translator.get(Keys.SettingsBackupTitle);
            LinearLayout settingsBackupCard = buildSettingsBackupEntryCard(p);
            String backupExtra = Translator.get(Keys.SettingsBackupExportFile) + " "
                    + Translator.get(Keys.SettingsBackupImportFile) + " "
                    + Translator.get(Keys.SettingsBackupCopyJson) + " "
                    + Translator.get(Keys.SettingsBackupPasteJson)
                    + " settings config backup restore export import json clipboard profile sao luu khoi phuc cau hinh";
            registerSearchEntry(Keys.SettingsBackupTitle, settingsBackupCard,
                    Translator.get(Keys.SettingsBackupTitle),
                    Translator.get(Keys.SettingsBackupSubtitle),
                    null, backupExtra);
            toolsColTop.addView(settingsBackupCard, marginLp(hMargin, 0, hMargin, bMargin));
        }

        // Render feature sections as grouped surface cards styled by the active UiStyle
        for (SectionData sec : featureSections) {
            int tab = resolveTabForSection(sec.headerKey);
            indexingTab = tab;
            indexingTabTitle = getTabTitle(tab);
            indexingSectionTitle = Translator.get(sec.headerKey);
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
            indexingTab = TAB_TOOLS;
            indexingTabTitle = getTabTitle(TAB_TOOLS);
            indexingSectionTitle = Translator.get(Keys.SettingsTitle);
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
            LinearLayout glassCard = LiquidGlassSectionBuilder.buildCard(context, p, isRtl);
            String glassExtra = Translator.get(Keys.LiquidGlass) + " "
                    + Translator.get(Keys.LiquidGlassPreset) + " "
                    + Translator.get(Keys.LiquidGlassExpandAll)
                    + " glass blur opacity refraction chromatic crystal ios";
            registerSearchEntry(Keys.LiquidGlassSettings, glassCard,
                    Translator.get(Keys.LiquidGlassSettings),
                    Translator.getOrDefault(Keys.LiquidGlass + "Desc", null),
                    null, glassExtra);
            return glassCard;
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

    private LinearLayout buildVaultEntryCard(UiDesign.Palette p) {
        LinearLayout card = createSurfaceCard(p);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setMinimumHeight(dp(60));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        ImageView iconBadge = new ImageView(context);
        iconBadge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                p, Color.rgb(124, 77, 255), dp(9), UiDesign.ICON_VAULT, Color.WHITE));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(34), dp(34));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(Keys.VaultTitle));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        final TextView subTv = new TextView(context);
        subTv.setText(Translator.get(Keys.VaultSubtitle));
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        subTv.setLineSpacing(dp(2f), 1.0f);
        subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2f);
        textCol.addView(subTv, subLp);

        TextView openPill = new TextView(context);
        openPill.setText(Translator.get(Keys.VaultOpenBtn));
        openPill.setTextColor(p.accentBlue);
        openPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        openPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        openPill.setSingleLine(true);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(p.accentSoft);
        pillBg.setCornerRadius(dp(10));
        openPill.setBackground(pillBg);
        openPill.setPadding(dp(10), dp(4), dp(10), dp(4));

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (isRtl) {
            pillLp.rightMargin = dp(12);
            iconLp.leftMargin = dp(14);
            row.addView(openPill, pillLp);
            row.addView(textCol, textLp);
            row.addView(iconBadge, iconLp);
        } else {
            iconLp.rightMargin = dp(14);
            pillLp.leftMargin = dp(10);
            row.addView(iconBadge, iconLp);
            row.addView(textCol, textLp);
            row.addView(openPill, pillLp);
        }

        final Runnable refreshSummary = () -> {
            final int account = UserConfig.getSelectedAccount();
            MessageStorage.getStorage().post(() -> {
                VaultDatabase db = VaultDatabase.getInstance();
                if (db == null) return;
                final VaultModels.VaultStats st = db.getStats(account);
                uiHandler.post(() -> {
                    if (st.totalItems() > 0) {
                        subTv.setText(String.format(Locale.getDefault(),
                                Translator.get(Keys.VaultCardSummaryFormat),
                                st.deletedCount, st.editedMessageCount, VaultSheet.formatSize(st.totalBytes())));
                    } else {
                        subTv.setText(Translator.get(Keys.VaultSubtitle));
                    }
                });
            });
        };
        refreshSummary.run();

        row.setOnClickListener(v -> VaultSheet.show(context, p, refreshSummary));
        card.addView(row);
        return card;
    }

    private LinearLayout buildSettingsBackupEntryCard(UiDesign.Palette p) {
        LinearLayout card = createSurfaceCard(p);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setMinimumHeight(dp(60));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        ImageView iconBadge = new ImageView(context);
        iconBadge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                p, Color.rgb(14, 165, 233), dp(9), UiDesign.ICON_BACKUP, Color.WHITE));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(34), dp(34));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(Translator.get(Keys.SettingsBackupTitle));
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        TextView subTv = new TextView(context);
        subTv.setText(Translator.get(Keys.SettingsBackupSubtitle));
        subTv.setTextColor(p.textSecondary);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        subTv.setLineSpacing(dp(2f), 1.0f);
        subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2f);
        textCol.addView(subTv, subLp);

        TextView openPill = new TextView(context);
        openPill.setText(Translator.get(Keys.VaultOpenBtn));
        openPill.setTextColor(p.accentBlue);
        openPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        openPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        openPill.setSingleLine(true);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(p.accentSoft);
        pillBg.setCornerRadius(dp(10));
        openPill.setBackground(pillBg);
        openPill.setPadding(dp(10), dp(4), dp(10), dp(4));

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (isRtl) {
            pillLp.rightMargin = dp(12);
            iconLp.leftMargin = dp(14);
            row.addView(openPill, pillLp);
            row.addView(textCol, textLp);
            row.addView(iconBadge, iconLp);
        } else {
            iconLp.rightMargin = dp(14);
            pillLp.leftMargin = dp(10);
            row.addView(iconBadge, iconLp);
            row.addView(textCol, textLp);
            row.addView(openPill, pillLp);
        }

        row.setOnClickListener(v -> SettingsBackupSheet.show(context, p, this::onUiStyleChanged));
        card.addView(row);
        return card;
    }

    private View buildSwitchItemContainer(ConfigItem item, UiDesign.Palette p, boolean hideTopDivider) {
        if (item.isNativeBuiltIn()) {
            return buildDisabledNativeRow(item, item.getNativeTarget(), p, hideTopDivider, false, true, null, null);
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
        registerSearchEntry(item.getKey(), row, Translator.get(item.getKey()), subtitle, null, null);
        return wrapper;
    }

    private View buildExpandableItemContainer(ConfigItem parentItem, UiDesign.Palette p, boolean hideTopDivider) {
        List<ConfigItem> children = parentItem.getChildren();

        // Case 1: Full-native expandable with a single unified destination -> render as one disabled native row
        NativeFeatureTarget unifiedTarget = parentItem.isNativeBuiltIn()
                ? parentItem.getNativeTarget()
                : parentItem.getUnifiedNativeChildrenTarget();
        if (unifiedTarget != null) {
            return buildDisabledNativeRow(parentItem, unifiedTarget, p, hideTopDivider, false, true,
                    null, collectChildrenSearchTerms(children));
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
                            child, child.getNativeTarget(), p, false, true, child.getType() == ConfigItem.SWITCH,
                            parentItem.getKey(), null));
                    continue;
                }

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
                registerSearchEntry(child.getKey(), childRow, Translator.get(child.getKey()),
                        buildSubtitleText(child), parentItem.getKey(), null);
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

        registerSearchEntry(parentItem.getKey(), parentRow, Translator.get(parentItem.getKey()), subtitle,
                null, collectChildrenSearchTerms(children));
        expandableOpenRunners.put(parentItem.getKey(), () -> {
            if (childrenContainer.getVisibility() != View.VISIBLE) {
                childrenContainer.setVisibility(View.VISIBLE);
                if (countBadge != null) {
                    countBadge.chevron.setRotation(180f);
                }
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
                            child, child.getNativeTarget(), p, false, true, child.getType() == ConfigItem.SWITCH,
                            parentItem.getKey(), null));
                }
            }
        }

        parentRow.setOnClickListener(v -> {
            boolean show = childrenContainer.getVisibility() != View.VISIBLE;
            childrenContainer.setVisibility(show ? View.VISIBLE : View.GONE);
            chevronIv.animate().rotation(show ? 180f : 0f).setDuration(180).start();
        });

        registerSearchEntry(parentItem.getKey(), parentRow, Translator.get(parentItem.getKey()), subtitle,
                null, collectChildrenSearchTerms(children));
        expandableOpenRunners.put(parentItem.getKey(), () -> {
            if (childrenContainer.getVisibility() != View.VISIBLE) {
                childrenContainer.setVisibility(View.VISIBLE);
                chevronIv.setRotation(180f);
            }
        });

        return wrapper;
    }

    private View buildTextItemContainer(ConfigItem item, UiDesign.Palette p, boolean hideTopDivider) {
        if (item.isNativeBuiltIn()) {
            return buildDisabledNativeRow(item, item.getNativeTarget(), p, hideTopDivider, false, false, null, null);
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
        boolean isProxyScraper = Keys.ProxyScraper.equals(key);
        boolean isMessageFilters = Keys.MessageFilters.equals(key);
        boolean isTranslatorProvider = Keys.TranslatorProvider.equals(key);
        boolean isShowDeletedMessages = Keys.ShowDeletedMessages.equals(key);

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
        boolean isSheetPicker = isCopyAttribution || isShowMediaFileSize || isBottomBarTabs || isProxyScraper || isMessageFilters || isTranslatorProvider || isShowDeletedMessages;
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
            registerSearchEntry(key, row, Translator.get(key), subtitle, null, String.join(" ", options));
            return wrapper;
        } else if (isSheetPicker) {
            TextView valTv = new TextView(context);
            valTv.setTextColor(p.accentBlue);
            valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            valTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            valTv.setSingleLine(true);
            valTv.setEllipsize(TextUtils.TruncateAt.END);
            valTv.setMaxWidth(dp(145));
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(p.accentSoft);
            pill.setCornerRadius(dp(10));
            valTv.setBackground(pill);
            valTv.setPadding(dp(10), dp(4), dp(10), dp(4));

            if (isCopyAttribution) {
                valTv.setText(getCopyAttributionLabel(CopyAttributionConfig.isEnabled()));
            } else if (isShowMediaFileSize) {
                valTv.setText(getMediaFileSizeLabel());
            } else if (isProxyScraper) {
                valTv.setText(getProxyScraperLabel());
            } else if (isMessageFilters) {
                valTv.setText(getMessageFiltersLabel());
            } else if (isTranslatorProvider) {
                valTv.setText(getTranslatorProviderLabel());
            } else if (isShowDeletedMessages) {
                valTv.setText(getShowDeletedLabel());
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
                } else if (isProxyScraper) {
                    ProxyScraperSheet.show(context, p, () -> {
                        boolean enabled = ProxyScraperConfig.isEnabled();
                        item.setEnable(enabled);
                        valTv.setText(getProxyScraperLabel());
                        if (enabled) {
                            ProxyScraper.init();
                        }
                    });
                } else if (isMessageFilters) {
                    nativeChipController.confirmNativeConflictIfNeeded(item, () ->
                            MessageFilterSheet.show(context, p, () -> {
                                boolean enabled = MessageFilterConfig.isEnabled();
                                item.setEnable(enabled);
                                valTv.setText(getMessageFiltersLabel());
                                if (enabled) {
                                    MessageFilterHooks.init();
                                }
                                MessageFilterHooks.refreshVisibleViews();
                            }));
                } else if (isTranslatorProvider) {
                    nativeChipController.confirmNativeConflictIfNeeded(item, () ->
                            TranslatorSheet.show(context, p, () -> {
                                boolean enabled = TranslatorConfig.isEnabled();
                                item.setEnable(enabled);
                                valTv.setText(getTranslatorProviderLabel());
                                if (enabled) {
                                    TranslatorHooks.init();
                                }
                            }));
                } else if (isShowDeletedMessages) {
                    nativeChipController.confirmNativeConflictIfNeeded(item, () ->
                            DeletedMessagesSheet.show(context, p, () -> {
                                valTv.setText(getShowDeletedLabel());
                                nativeChipController.refreshNativeChipStates();
                            }));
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
        String extraTerms = null;
        if (isProxyScraper) {
            extraTerms = Translator.get(Keys.ProxyScraperRowTitle) + " "
                    + Translator.get(Keys.ProxyScraperRemoveDeadTitle) + " "
                    + Translator.get(Keys.ProxyScraperSourcesTitle) + " mtproto channel";
        } else if (isMessageFilters) {
            extraTerms = Translator.get(Keys.FilterTabRules) + " "
                    + Translator.get(Keys.FilterTabShadowBan) + " "
                    + Translator.get(Keys.FilterPresetsTitle) + " "
                    + Translator.get(Keys.FilterHideBlockedTitle)
                    + " keyword filter anti-ad shadow ban block spam";
        } else if (isTranslatorProvider) {
            extraTerms = Translator.get(Keys.TranslatorSectionProvider) + " "
                    + Translator.get(Keys.TranslatorUnlockChatTitle) + " "
                    + Translator.get(Keys.TranslatorTargetLangTitle)
                    + " google bing yandex deepl deeplx openai chatgpt gemini deepseek translate";
        } else if (isShowDeletedMessages) {
            extraTerms = Translator.get(Keys.ShowDeletedPrivate) + " "
                    + Translator.get(Keys.ShowDeletedGroups) + " "
                    + Translator.get(Keys.ShowDeletedChannels) + " "
                    + Translator.get(Keys.DeletedTabArchive) + " "
                    + Translator.get(Keys.ClearDeletedMessages) + " "
                    + Translator.get(Keys.DeletedExcludedChats) + " "
                    + Translator.get(Keys.DeletedIgnoreBots) + " "
                    + Translator.get(Keys.DeletedIgnoreOwn) + " "
                    + Translator.get(Keys.DeletedSaveMedia) + " "
                    + Translator.get(Keys.DeletedHighlightBubble)
                    + " anti-delete deleted vault archive backup json restore media highlight bubble clear history";
        }
        registerSearchEntry(key, row, Translator.get(key), subtitle, null, extraTerms);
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

    private TextView createHeaderDevBadge(UiDesign.Palette p) {
        TextView badge = new TextView(context);
        badge.setText(BuildIdentity.getHeaderDevBadgeLabel());
        badge.setTextColor(UiDesign.devBadgeTextColor(p));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badge.setSingleLine(true);
        badge.setPadding(dp(5.5f), dp(1.5f), dp(5.5f), dp(1.5f));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(UiDesign.devBadgeBgColor(p));
        badge.setBackground(bg);
        return badge;
    }

    private void updateHeaderRestartIndicator() {
        if (headerRestartBtn == null || currentPalette == null) return;
        boolean needsRestart = hasPendingRestartChanges()
                || UpdateManager.getState() == UpdateManager.State.INSTALLED_NEEDS_RESTART;
        int iconColor = needsRestart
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
            boolean useDisabledSwitch,
            String parentKey,
            String extraTerms) {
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
        registerSearchEntry(item.getKey(), row, Translator.get(item.getKey()), subtitle, parentKey, extraTerms);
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

    private void destroyWelcomeGate() {
        if (welcomeGate != null) {
            WelcomeGate gate = welcomeGate;
            welcomeGate = null;
            gate.destroy();
        }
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

    private String getProxyScraperLabel() {
        return ProxyScraperConfig.formatSummaryLabel(
                ProxyScraperConfig.isEnabled(),
                ProxyScraperConfig.getChannels(),
                Translator.get(Keys.ProxyScraperOff));
    }

    private String getMessageFiltersLabel() {
        return MessageFilterConfig.formatSummaryLabel(
                MessageFilterConfig.getState(),
                Translator.get(Keys.FilterStatusOff),
                Translator.get(Keys.FilterStatusOn),
                Translator.get(Keys.FilterStatusRules),
                Translator.get(Keys.FilterStatusBans),
                Translator.get(Keys.FilterStatusRulesBans));
    }

    private String getTranslatorProviderLabel() {
        return TranslatorConfig.formatSummaryLabel(
                TranslatorConfig.getState(),
                Translator.get(Keys.TranslatorStatusOff));
    }

    private String getShowDeletedLabel() {
        boolean priv = ConfigManager.showDeletedPrivate != null && ConfigManager.showDeletedPrivate.isEnable();
        boolean grp = ConfigManager.showDeletedGroups != null && ConfigManager.showDeletedGroups.isEnable();
        boolean ch = ConfigManager.showDeletedChannels != null && ConfigManager.showDeletedChannels.isEnable();
        int count = (priv ? 1 : 0) + (grp ? 1 : 0) + (ch ? 1 : 0);
        if (count == 0) return Translator.get(Keys.CopyAttrOff);
        if (count == 3) return Translator.get(Keys.CopyAttrOn);
        return count + "/3";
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

    // -------------------------------------------------------------------------
    // Pull-to-Search & Cross-Tab Search Overlay
    // -------------------------------------------------------------------------

    private String getTabTitle(int tab) {
        switch (tab) {
            case TAB_PRIVACY:
                return Translator.get(Keys.TabPrivacy);
            case TAB_CHATS:
                return Translator.get(Keys.TabChats);
            case TAB_APPEARANCE:
                return Translator.get(Keys.TabAppearance);
            default:
                return Translator.get(Keys.TabTools);
        }
    }

    private void registerSearchEntry(
            String key,
            View targetRow,
            String title,
            String subtitle,
            String parentKey,
            String extraTerms) {
        if (key == null || key.isEmpty() || targetRow == null) return;
        searchableRowViews.put(key, targetRow);
        searchEntries.add(new SettingsSearchIndex.Entry(
                key, indexingTab, title, subtitle,
                indexingSectionTitle, indexingTabTitle,
                key, parentKey, extraTerms));
    }

    private String collectChildrenSearchTerms(List<ConfigItem> children) {
        if (children == null || children.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (ConfigItem c : children) {
            if (c == null || c.getKey() == null) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Translator.get(c.getKey()));
            String cSub = buildSubtitleText(c);
            if (cSub != null && !cSub.isEmpty()) {
                sb.append(' ').append(cSub);
            }
        }
        return sb.toString();
    }

    private LinearLayout buildPullHintPill(UiDesign.Palette p) {
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(14), dp(8), dp(16), dp(8));
        pill.setBackground(UiDesign.createPillDrawable(p, dp(20)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pill.setElevation(dp(4));
        }

        pullHintIcon = new ImageView(context);
        pullHintIcon.setImageDrawable(UiDesign.UiIcons.searchIcon(p.textSecondary));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(16), dp(16));

        pullHintText = new TextView(context);
        pullHintText.setText(Translator.get(Keys.PullToSearch));
        pullHintText.setTextColor(p.textSecondary);
        pullHintText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        pullHintText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pullHintText.setSingleLine(true);

        if (isRtl) {
            iconLp.leftMargin = dp(7);
            pill.addView(pullHintText);
            pill.addView(pullHintIcon, iconLp);
        } else {
            iconLp.rightMargin = dp(7);
            pill.addView(pullHintIcon, iconLp);
            pill.addView(pullHintText);
        }
        pill.setVisibility(View.GONE);
        pill.setAlpha(0f);
        return pill;
    }

    private void updatePullHint(float damped, float trigger, UiDesign.Palette p, boolean ready) {
        if (pullHintPill == null || pullHintIcon == null || pullHintText == null) return;
        float progress = Math.max(0f, Math.min(1f, damped / Math.max(1f, trigger)));
        if (progress < 0.08f) {
            if (pullHintPill.getVisibility() != View.GONE) {
                pullHintPill.setVisibility(View.GONE);
            }
            return;
        }
        if (pullHintPill.getVisibility() != View.VISIBLE) {
            pullHintPill.setVisibility(View.VISIBLE);
        }
        pullHintPill.setAlpha(Math.min(1f, progress * 1.15f));
        float scale = 0.86f + 0.14f * progress;
        pullHintPill.setScaleX(scale);
        pullHintPill.setScaleY(scale);

        int tint = ready ? p.accentBlue : p.textSecondary;
        if (lastPullHintReady == null || lastPullHintReady != ready) {
            lastPullHintReady = ready;
            pullHintIcon.setImageDrawable(UiDesign.UiIcons.searchIcon(tint));
            pullHintText.setTextColor(tint);
            pullHintText.setText(Translator.get(ready ? Keys.ReleaseToSearch : Keys.PullToSearch));
        }
    }

    private void hidePullHint() {
        lastPullHintReady = null;
        if (pullHintPill == null) return;
        pullHintPill.animate().cancel();
        pullHintPill.setVisibility(View.GONE);
        pullHintPill.setAlpha(0f);
    }

    private LinearLayout buildSearchHeader(UiDesign.Palette p, int statusH) {
        LinearLayout headerBox = new LinearLayout(context);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        headerBox.setBackground(UiDesign.createTopScrimDrawable(p));
        headerBox.setPadding(0, statusH + dp(8), 0, dp(10));

        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), 0, dp(14), 0);

        ImageView backBtn = p.usesFloatingChrome
                ? createCircleIconButton(p, UiDesign.UiIcons.backArrow(p.textPrimary))
                : createBorderlessIconButton(p, UiDesign.UiIcons.backArrow(p.textPrimary));
        backBtn.setOnClickListener(v -> closeSearch());

        LinearLayout fieldPill = new LinearLayout(context);
        fieldPill.setOrientation(LinearLayout.HORIZONTAL);
        fieldPill.setGravity(Gravity.CENTER_VERTICAL);
        fieldPill.setMinimumHeight(dp(42));
        fieldPill.setPadding(dp(12), dp(4), dp(8), dp(4));
        fieldPill.setBackground(UiDesign.createPillDrawable(p, dp(21)));

        ImageView iconIv = new ImageView(context);
        iconIv.setImageDrawable(UiDesign.UiIcons.searchIcon(p.textMuted));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));

        searchInput = new EditText(context);
        searchInput.setBackground(null);
        searchInput.setHint(Translator.get(Keys.SearchSettingsHint));
        searchInput.setTextColor(p.textPrimary);
        searchInput.setHintTextColor(p.textMuted);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchInput.setGravity(Gravity.CENTER_VERTICAL | (isRtl ? Gravity.RIGHT : Gravity.LEFT));
        searchInput.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        searchInput.setPadding(dp(4), dp(6), dp(4), dp(6));

        searchClearBtn = new ImageView(context);
        searchClearBtn.setImageDrawable(UiDesign.UiIcons.closeIcon(p.textSecondary));
        searchClearBtn.setScaleType(ImageView.ScaleType.CENTER);
        searchClearBtn.setPadding(dp(6), dp(6), dp(6), dp(6));
        searchClearBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(16)));
        searchClearBtn.setVisibility(View.GONE);
        searchClearBtn.setOnClickListener(v -> {
            if (searchInput != null) {
                searchInput.setText("");
            }
        });

        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(dp(30), dp(30));
        if (isRtl) {
            iconLp.leftMargin = dp(8);
            clearLp.rightMargin = dp(4);
            fieldPill.addView(searchClearBtn, clearLp);
            fieldPill.addView(searchInput, inputLp);
            fieldPill.addView(iconIv, iconLp);
        } else {
            iconLp.rightMargin = dp(8);
            clearLp.leftMargin = dp(4);
            fieldPill.addView(iconIv, iconLp);
            fieldPill.addView(searchInput, inputLp);
            fieldPill.addView(searchClearBtn, clearLp);
        }

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString() : "";
                if (searchClearBtn != null) {
                    searchClearBtn.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                }
                renderSearchResults(q);
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideSearchKeyboard();
                return true;
            }
            return false;
        });

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        if (isRtl) {
            pillLp.rightMargin = dp(8);
            bar.addView(fieldPill, pillLp);
            bar.addView(backBtn, backLp);
        } else {
            pillLp.leftMargin = dp(8);
            bar.addView(backBtn, backLp);
            bar.addView(fieldPill, pillLp);
        }

        headerBox.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return headerBox;
    }

    private ScrollView buildSearchResultsView() {
        ScrollView sv = new ScrollView(context);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setClipToPadding(false);
        sv.setPadding(0, lastSearchHeaderPadTop, 0, lastNavPadBottom);

        searchResultsContainer = new LinearLayout(context);
        searchResultsContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(searchResultsContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private void cancelSearchAnimations() {
        if (searchOverlay != null) searchOverlay.animate().withEndAction(null).cancel();
        if (searchHeader != null) searchHeader.animate().withEndAction(null).cancel();
        if (searchResultsScroll != null) searchResultsScroll.animate().withEndAction(null).cancel();
        if (normalHeader != null) normalHeader.animate().withEndAction(null).cancel();
        if (tabPager != null) tabPager.animate().withEndAction(null).cancel();
    }

    private void resetSearchOverlayHidden() {
        if (searchInput != null) {
            searchInput.clearFocus();
            searchInput.setText("");
        }
        if (searchOverlay != null) {
            searchOverlay.setVisibility(View.GONE);
            searchOverlay.setAlpha(1f);
            searchOverlay.setTranslationY(0f);
            searchOverlay.setScaleX(1f);
            searchOverlay.setScaleY(1f);
        }
        if (searchHeader != null) {
            searchHeader.setAlpha(1f);
            searchHeader.setTranslationY(0f);
        }
        if (searchResultsScroll != null) {
            searchResultsScroll.setAlpha(1f);
        }
    }

    private void resetUnderlyingHidden() {
        if (normalHeader != null) {
            normalHeader.setVisibility(View.GONE);
            normalHeader.setAlpha(1f);
        }
        if (tabPager != null) {
            tabPager.setVisibility(View.GONE);
            tabPager.setAlpha(1f);
            tabPager.setTranslationY(0f);
        }
    }

    private static final float PULL_MAX_DP = 96f;
    private static final float PULL_TRIGGER_DP = 62f;

    private static float computeDampedPull(float rawPull, float maxPullPx) {
        if (rawPull <= 0f || maxPullPx <= 0f) return 0f;
        return maxPullPx * (1f - (float) Math.exp(-rawPull / (maxPullPx * 1.35f)));
    }

    private void openSearch() {
        if (isSearchActive || searchOverlay == null || searchHeader == null || searchResultsScroll == null
                || normalHeader == null || tabPager == null) {
            return;
        }
        isSearchActive = true;
        searchAnimGeneration++;
        searchOverlay.resetPullState();
        cancelSearchAnimations();
        hidePullHint();
        resetUnderlyingHidden();

        searchOverlay.setVisibility(View.VISIBLE);
        searchOverlay.setAlpha(1f);
        searchOverlay.setTranslationY(0f);
        searchOverlay.setScaleX(1f);
        searchOverlay.setScaleY(1f);

        searchHeader.setAlpha(0f);
        searchHeader.setTranslationY(-dp(12));
        searchHeader.animate().alpha(1f).translationY(0f).setDuration(160).start();

        searchResultsScroll.setAlpha(0f);
        searchResultsScroll.scrollTo(0, 0);
        searchResultsScroll.animate().alpha(1f).setDuration(160).start();

        if (searchInput != null) {
            searchInput.setText("");
            searchInput.requestFocus();
            uiHandler.postDelayed(() -> {
                if (!isSearchActive || searchInput == null) return;
                try {
                    searchInput.requestFocus();
                    InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
                    }
                } catch (Throwable ignored) {}
            }, 60);
        }
        renderSearchResults("");
    }

    private void closeSearch() {
        if (!isSearchActive) return;
        isSearchActive = false;
        searchAnimGeneration++;
        if (searchOverlay != null) {
            searchOverlay.resetPullState();
        }
        hideSearchKeyboard();
        cancelSearchAnimations();
        resetSearchOverlayHidden();
        if (normalHeader != null) {
            normalHeader.setVisibility(View.VISIBLE);
            normalHeader.setAlpha(1f);
        }
        if (tabPager != null) {
            tabPager.setVisibility(View.VISIBLE);
            tabPager.setAlpha(1f);
            tabPager.setTranslationY(0f);
        }
    }

    private void hideSearchKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                View tokenView = searchInput != null ? searchInput : rootView;
                if (tokenView != null) {
                    imm.hideSoftInputFromWindow(tokenView.getWindowToken(), 0);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void renderSearchResults(String query) {
        if (searchResultsContainer == null || currentPalette == null) return;
        UiDesign.Palette p = currentPalette;
        searchResultsContainer.removeAllViews();

        int hMargin = dp(p.usesFloatingChrome ? 12 : 14);
        String trimmed = query != null ? query.trim() : "";
        if (trimmed.isEmpty()) {
            searchResultsContainer.addView(buildSearchEmptyState(
                    p, Translator.get(Keys.SearchSettingsHint)));
            return;
        }

        List<SettingsSearchIndex.Entry> hits = SettingsSearchIndex.search(searchEntries, trimmed);
        if (hits.isEmpty()) {
            searchResultsContainer.addView(buildSearchEmptyState(
                    p, Translator.get(Keys.SearchNoResults)));
            return;
        }

        LinearLayout card = createSurfaceCard(p);
        for (int i = 0; i < hits.size(); i++) {
            final SettingsSearchIndex.Entry entry = hits.get(i);
            if (i > 0) {
                card.addView(createHairlineDivider(p));
            }
            card.addView(buildSearchResultRow(entry, p));
        }
        searchResultsContainer.addView(card, marginLp(hMargin, 0, hMargin, dp(16)));
    }

    private LinearLayout buildSearchEmptyState(UiDesign.Palette p, String message) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(28), dp(52), dp(28), dp(24));

        ImageView iv = new ImageView(context);
        iv.setImageDrawable(UiDesign.UiIcons.searchIcon(p.textMuted));
        iv.setAlpha(0.65f);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        iconLp.bottomMargin = dp(10);
        box.addView(iv, iconLp);

        TextView tv = new TextView(context);
        tv.setText(message);
        tv.setTextColor(p.textMuted);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setGravity(Gravity.CENTER);
        box.addView(tv);
        return box;
    }

    private View buildSearchResultRow(SettingsSearchIndex.Entry entry, UiDesign.Palette p) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setMinimumHeight(dp(52));
        row.setBackground(UiDesign.createRowRipple(p.ripple));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView titleTv = new TextView(context);
        titleTv.setText(entry.title);
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
        titleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(titleTv);

        if (entry.subtitle != null && !entry.subtitle.isEmpty()) {
            TextView subTv = new TextView(context);
            subTv.setText(entry.subtitle);
            subTv.setTextColor(p.textSecondary);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            subTv.setMaxLines(2);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            subTv.setGravity(isRtl ? Gravity.RIGHT : Gravity.LEFT);
            subTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2f);
            textCol.addView(subTv, subLp);
        }

        String pathText = entry.sectionTitle != null && !entry.sectionTitle.isEmpty()
                && !entry.sectionTitle.equals(entry.tabTitle)
                ? entry.tabTitle + " · " + entry.sectionTitle
                : entry.tabTitle;
        TextView pathBadge = new TextView(context);
        pathBadge.setText(pathText);
        pathBadge.setTextColor(p.accentBlue);
        pathBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pathBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pathBadge.setSingleLine(true);
        pathBadge.setMaxWidth(dp(135));
        pathBadge.setEllipsize(TextUtils.TruncateAt.END);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(p.accentSoft);
        badgeBg.setCornerRadius(dp(8));
        pathBadge.setBackground(badgeBg);
        pathBadge.setPadding(dp(8), dp(3.5f), dp(8), dp(3.5f));

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (isRtl) {
            badgeLp.rightMargin = dp(10);
            row.addView(pathBadge, badgeLp);
            row.addView(textCol, textLp);
        } else {
            textLp.rightMargin = dp(10);
            row.addView(textCol, textLp);
            row.addView(pathBadge, badgeLp);
        }

        row.setOnClickListener(v -> navigateToSearchResult(entry));
        return row;
    }

    private void navigateToSearchResult(SettingsSearchIndex.Entry entry) {
        if (entry == null) return;
        closeSearch();

        final int targetTab = Math.max(0, Math.min(TAB_COUNT - 1, entry.tabIndex));
        if (tabPager != null) {
            tabPager.springToTab(targetTab, 0f);
        }
        if (entry.parentKey != null) {
            Runnable openParent = expandableOpenRunners.get(entry.parentKey);
            if (openParent != null) {
                openParent.run();
            }
        }

        final View targetView = searchableRowViews.get(entry.key);
        final ScrollView scroll = tabScrollViews[targetTab];
        final LinearLayout container = tabContainers[targetTab];
        final UiDesign.Palette p = currentPalette;
        if (targetView == null || scroll == null || container == null) return;

        scroll.post(() -> {
            int relTop = computeRelativeTop(targetView, container);
            int scrollTarget = Math.max(0, relTop - dp(24));
            scroll.smoothScrollTo(0, scrollTarget);
            if (p != null) {
                pulseHighlightRow(targetView, p);
            }
        });
    }

    private static int computeRelativeTop(View view, ViewGroup ancestor) {
        int top = 0;
        View current = view;
        while (current != null && current != ancestor) {
            top += current.getTop();
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return top;
    }

    private void pulseHighlightRow(final View target, UiDesign.Palette p) {
        if (target == null || p == null) return;
        final Drawable prevFg = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? target.getForeground() : null;
        final ColorDrawable overlay = new ColorDrawable(Color.argb(
                p.light ? 56 : 78,
                Color.red(p.accentBlue),
                Color.green(p.accentBlue),
                Color.blue(p.accentBlue)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            target.setForeground(overlay);
        }

        ValueAnimator anim = ValueAnimator.ofInt(p.light ? 56 : 78, 0);
        anim.setStartDelay(160);
        anim.setDuration(750);
        anim.addUpdateListener(a -> overlay.setAlpha((Integer) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    target.setForeground(prevFg);
                }
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    target.setForeground(prevFg);
                }
            }
        });
        anim.start();
    }

    private final class PullToSearchScrollView extends ScrollView {
        private final View pullTarget;
        private final UiDesign.Palette palette;
        private final int touchSlop;
        private final float maxPullPx;
        private final float triggerPullPx;
        private float downX;
        private float downY;
        private float pullStartY;
        private boolean isPulling;
        private boolean hapticFired;
        private float currentDamped;

        PullToSearchScrollView(Context ctx, View pullTarget, UiDesign.Palette palette) {
            super(ctx);
            this.pullTarget = pullTarget;
            this.palette = palette;
            this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            this.maxPullPx = dp(PULL_MAX_DP);
            this.triggerPullPx = dp(PULL_TRIGGER_DP);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (isSearchActive) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                isPulling = false;
                hapticFired = false;
                currentDamped = 0f;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (getScrollY() > 0) {
                    downX = ev.getX();
                    downY = ev.getY();
                } else {
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (dy > touchSlop && dy > Math.abs(dx) * 1.25f) {
                        startPull(ev);
                        return true;
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (isPulling) {
                    finishPull(false);
                    return true;
                }
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (isSearchActive) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                isPulling = false;
                hapticFired = false;
                currentDamped = 0f;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (!isPulling) {
                    if (getScrollY() > 0) {
                        downX = ev.getX();
                        downY = ev.getY();
                    } else {
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (dy > touchSlop && dy > Math.abs(dx) * 1.25f) {
                            startPull(ev);
                        }
                    }
                }
                if (isPulling) {
                    currentDamped = computeDampedPull(ev.getY() - pullStartY, maxPullPx);
                    pullTarget.setTranslationY(currentDamped);
                    boolean ready = currentDamped >= triggerPullPx;
                    if (ready && !hapticFired) {
                        hapticFired = true;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    } else if (!ready) {
                        hapticFired = false;
                    }
                    updatePullHint(currentDamped, triggerPullPx, palette, ready);
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (isPulling) {
                    boolean triggerOpen = (action == MotionEvent.ACTION_UP) && (currentDamped >= triggerPullPx);
                    finishPull(triggerOpen);
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }

        private void startPull(MotionEvent ev) {
            isPulling = true;
            pullStartY = ev.getY();
            hapticFired = false;
            currentDamped = 0f;
            pullTarget.animate().cancel();
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.onTouchEvent(cancel);
            cancel.recycle();
        }

        private void finishPull(boolean openAfterSnap) {
            isPulling = false;
            currentDamped = 0f;
            hidePullHint();
            pullTarget.animate()
                    .translationY(0f)
                    .setDuration(180)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
            if (openAfterSnap) {
                openSearch();
            }
        }
    }

    private final class SearchOverlayLayout extends FrameLayout {
        private final int touchSlop;
        private final float maxPullPx;
        private final float triggerPullPx;
        private float downRawX;
        private float downRawY;
        private float pullStartRawY;
        private boolean startedInHeader;
        private boolean isPulling;
        private boolean hapticFired;
        private float currentDamped;

        SearchOverlayLayout(Context ctx) {
            super(ctx);
            this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            this.maxPullPx = dp(PULL_MAX_DP);
            this.triggerPullPx = dp(PULL_TRIGGER_DP);
        }

        void resetPullState() {
            isPulling = false;
            hapticFired = false;
            currentDamped = 0f;
        }

        private boolean canPullDown() {
            return startedInHeader || searchResultsScroll == null || searchResultsScroll.getScrollY() == 0;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (!isSearchActive) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                startedInHeader = searchHeader != null && ev.getY() <= searchHeader.getBottom();
                isPulling = false;
                hapticFired = false;
                currentDamped = 0f;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (!canPullDown()) {
                    downRawX = ev.getRawX();
                    downRawY = ev.getRawY();
                } else {
                    float dx = ev.getRawX() - downRawX;
                    float dy = ev.getRawY() - downRawY;
                    if (dy > touchSlop && dy > Math.abs(dx) * 1.25f) {
                        startPull(ev);
                        return true;
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (isPulling) {
                    finishPull(false);
                    return true;
                }
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!isSearchActive) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                startedInHeader = searchHeader != null && ev.getY() <= searchHeader.getBottom();
                isPulling = false;
                hapticFired = false;
                currentDamped = 0f;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (!isPulling && canPullDown()) {
                    float dx = ev.getRawX() - downRawX;
                    float dy = ev.getRawY() - downRawY;
                    if (dy > touchSlop && dy > Math.abs(dx) * 1.25f) {
                        startPull(ev);
                    }
                }
                if (isPulling) {
                    currentDamped = computeDampedPull(ev.getRawY() - pullStartRawY, maxPullPx);
                    float progress = Math.max(0f, Math.min(1f, currentDamped / triggerPullPx));
                    applyPullProgress(currentDamped, progress);
                    boolean ready = currentDamped >= triggerPullPx;
                    if (ready && !hapticFired) {
                        hapticFired = true;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    } else if (!ready) {
                        hapticFired = false;
                    }
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (isPulling) {
                    boolean triggerClose = (action == MotionEvent.ACTION_UP) && (currentDamped >= triggerPullPx);
                    finishPull(triggerClose);
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }

        private void startPull(MotionEvent ev) {
            isPulling = true;
            float existingY = Math.max(0f, getTranslationY());
            float existingRaw = existingY > 0f && existingY < maxPullPx * 0.98f
                    ? (float) (-maxPullPx * 1.35f * Math.log(1f - existingY / maxPullPx))
                    : 0f;
            pullStartRawY = ev.getRawY() - existingRaw;
            currentDamped = existingY;
            hapticFired = existingY >= triggerPullPx;
            hideSearchKeyboard();
            searchAnimGeneration++;
            cancelSearchAnimations();
            if (normalHeader != null && normalHeader.getVisibility() != View.VISIBLE) {
                normalHeader.setVisibility(View.VISIBLE);
                normalHeader.setAlpha(0f);
            }
            if (tabPager != null && tabPager.getVisibility() != View.VISIBLE) {
                tabPager.setVisibility(View.VISIBLE);
                tabPager.setAlpha(0f);
                tabPager.setTranslationY(0f);
            }
            if (existingY > 0f) {
                applyPullProgress(existingY, Math.min(1f, existingY / triggerPullPx));
            }
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
        }

        private void applyPullProgress(float damped, float progress) {
            setTranslationY(damped);
            setAlpha(1f - 0.65f * progress);
            float scale = 1f - 0.03f * progress;
            setScaleX(scale);
            setScaleY(scale);
            if (normalHeader != null) {
                normalHeader.setAlpha(progress);
            }
            if (tabPager != null) {
                tabPager.setAlpha(progress);
                tabPager.setTranslationY(damped * 0.45f);
            }
        }

        private void finishPull(boolean closeAfterSnap) {
            isPulling = false;
            float releasedDamped = currentDamped;
            currentDamped = 0f;
            final int gen = ++searchAnimGeneration;
            DecelerateInterpolator interp = new DecelerateInterpolator();
            if (closeAfterSnap) {
                isSearchActive = false;
                hideSearchKeyboard();
                if (searchInput != null) {
                    searchInput.clearFocus();
                }
                animate()
                        .alpha(0f)
                        .translationY(releasedDamped + dp(24))
                        .scaleX(0.95f)
                        .scaleY(0.95f)
                        .setDuration(160)
                        .setInterpolator(interp)
                        .withEndAction(() -> {
                            if (gen != searchAnimGeneration) return;
                            resetSearchOverlayHidden();
                        })
                        .start();
                if (normalHeader != null) {
                    normalHeader.animate().alpha(1f).setDuration(160).setInterpolator(interp).start();
                }
                if (tabPager != null) {
                    tabPager.animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(interp).start();
                }
            } else {
                animate()
                        .alpha(1f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(180)
                        .setInterpolator(interp)
                        .start();
                if (normalHeader != null) {
                    normalHeader.animate().alpha(0f).setDuration(180).setInterpolator(interp).start();
                }
                if (tabPager != null) {
                    tabPager.animate()
                            .alpha(0f)
                            .translationY(0f)
                            .setDuration(180)
                            .setInterpolator(interp)
                            .withEndAction(() -> {
                                if (gen != searchAnimGeneration || !isSearchActive) return;
                                resetUnderlyingHidden();
                            })
                            .start();
                }
            }
        }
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
