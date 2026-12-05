package com.magiii.televipnext.settings.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.magiii.televipnext.Configs.ConfigPreferences;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;

/**
 * Full-screen first-run Welcome & notice screen inside TeleVip Next Settings.
 * Displays concise privacy, disclaimer, and quick-tip notices alongside an optional,
 * pre-checked {@code @televipnext} channel join toggle so users are never forced to join
 * before continuing into Settings.
 */
public final class WelcomeGate {

    public static final String OFFICIAL_CHANNEL_USERNAME = "televipnext";
    public static final String PREF_JOIN_DISMISSED = "JTV";

    enum ContinueAction {
        UNLOCK_IMMEDIATELY,
        JOIN_AND_UNLOCK
    }

    public interface Callbacks {
        void onUnlocked(boolean justJoined);
        void onCloseRequested();
    }

    private final Context context;
    private final UiDesign.Palette palette;
    private final boolean rtl;
    private final Typeface mediumTf;
    private final Callbacks callbacks;

    private final FrameLayout root;
    private final LinearLayout bottomDock;
    private final LinearLayout optInCard;
    private final TextView joinDescTv;
    private final CircleCheckboxView joinCheckbox;
    private final TextView continueBtn;
    private final TextView closeBtn;

    private TelegramChannelClient.ChannelInfo knownPeer;
    private TelegramChannelClient.Handle activeHandle;
    private boolean joinOptIn = true;
    private boolean alreadyMember = false;
    private boolean joining = false;
    private boolean unlocked = false;
    private boolean destroyed = false;

    public static boolean shouldShowGate() {
        return !ConfigPreferences.getBoolean(PREF_JOIN_DISMISSED);
    }

    static ContinueAction resolveContinueAction(boolean joinOptIn, boolean alreadyMember) {
        return (joinOptIn && !alreadyMember)
                ? ContinueAction.JOIN_AND_UNLOCK
                : ContinueAction.UNLOCK_IMMEDIATELY;
    }

    static boolean shouldToastJoined(TelegramChannelClient.JoinOutcome outcome) {
        return outcome == TelegramChannelClient.JoinOutcome.JOINED;
    }

    static boolean canToggleJoinOptIn(boolean alreadyMember, boolean joining, boolean unlocked) {
        return !alreadyMember && !joining && !unlocked;
    }

    public WelcomeGate(
            Context context,
            UiDesign.Palette p,
            int statusBarHeight,
            int navBarHeight,
            Callbacks callbacks) {
        this.context = context;
        this.palette = p;
        this.rtl = Translator.isRtl();
        this.callbacks = callbacks;

        this.mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        Typeface boldTf = Typeface.create("sans-serif-medium", Typeface.BOLD);

        final boolean christmas = ChristmasTheme.isActive();

        this.root = new FrameLayout(context);
        this.root.setBackground(UiDesign.createAuroraBackground(p));
        this.root.setClickable(true);
        this.root.setFocusable(true);

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);

        // 1. Top bar: Back / Exit button
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        topBar.setGravity((rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(14), statusBarHeight + dp(christmas ? 18 : 10), dp(14), dp(4));

        ImageView exitBtn = UiDesign.createBackCircleButton(context, p, () -> {
            if (callbacks != null) callbacks.onCloseRequested();
        });
        if (rtl) {
            exitBtn.setScaleX(-1f);
        }
        topBar.addView(exitBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));
        column.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Scrollable onboarding hero + "Before You Begin" notice card
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);

        LinearLayout contentWrap = new LinearLayout(context);
        contentWrap.setOrientation(LinearLayout.VERTICAL);
        contentWrap.setGravity(Gravity.CENTER_VERTICAL);
        contentWrap.setPadding(dp(20), dp(4), dp(20), dp(16));

        ImageView emblem = new ImageView(context);
        emblem.setImageDrawable(UiDesign.UiIcons.brandEmblemDrawable(p, dp(16)));
        emblem.setElevation(dp(6));
        LinearLayout.LayoutParams emblemLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        emblemLp.gravity = Gravity.CENTER_HORIZONTAL;
        emblemLp.bottomMargin = dp(12);
        contentWrap.addView(emblem, emblemLp);

        TextView titleTv = new TextView(context);
        titleTv.setText("TeleVip Next");
        titleTv.setTextColor(p.textPrimary);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        titleTv.setTypeface(boldTf);
        titleTv.setLetterSpacing(-0.02f);
        titleTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(5);
        contentWrap.addView(titleTv, titleLp);

        TextView subtitleTv = new TextView(context);
        subtitleTv.setText(Translator.get(Keys.WelcomeSubtitle));
        subtitleTv.setTextColor(p.textSecondary);
        subtitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitleTv.setLineSpacing(dp(2.5f), 1.0f);
        subtitleTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.leftMargin = dp(8);
        subLp.rightMargin = dp(8);
        subLp.bottomMargin = dp(christmas ? 10 : 18);
        contentWrap.addView(subtitleTv, subLp);

        if (christmas) {
            LinearLayout greetPill = buildChristmasGreetingPill(p);
            LinearLayout.LayoutParams greetLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            greetLp.gravity = Gravity.CENTER_HORIZONTAL;
            greetLp.bottomMargin = dp(16);
            contentWrap.addView(greetPill, greetLp);
        }

        // Section label above Notice Card
        TextView noticeHeaderTv = new TextView(context);
        noticeHeaderTv.setText(Translator.get(Keys.WelcomeNoticeHeader));
        noticeHeaderTv.setTextColor(p.textSecondary);
        noticeHeaderTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        noticeHeaderTv.setTypeface(mediumTf);
        noticeHeaderTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        noticeHeaderTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        noticeHeaderTv.setPadding(dp(6), 0, dp(6), dp(7));
        contentWrap.addView(noticeHeaderTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Card 1: Concise privacy, disclaimer, and quick-tips notices
        LinearLayout noticeCard = new LinearLayout(context);
        noticeCard.setOrientation(LinearLayout.VERTICAL);
        noticeCard.setBackground(UiDesign.createCardDrawable(p, dp(p.cardRadiusDp)));
        noticeCard.setClipToOutline(true);

        int badgeRadius = dp(10);
        int privacyColor = Color.rgb(52, 199, 89);
        int disclaimerColor = Color.rgb(255, 149, 0);
        int tipsColor = Color.rgb(139, 107, 255);

        noticeCard.addView(buildNoticeRow(
                createCustomBadgeDrawable(p, privacyColor, badgeRadius,
                        createShieldCheckIcon(p.usesSolidBadges ? Color.WHITE : privacyColor)),
                Translator.get(Keys.WelcomeNoticePrivacyTitle),
                Translator.get(Keys.WelcomeNoticePrivacyDesc)));

        noticeCard.addView(createInsetDivider(p));

        noticeCard.addView(buildNoticeRow(
                createCustomBadgeDrawable(p, disclaimerColor, badgeRadius,
                        UiDesign.UiIcons.infoIcon(p.usesSolidBadges ? Color.WHITE : disclaimerColor)),
                Translator.get(Keys.WelcomeNoticeDisclaimerTitle),
                Translator.get(Keys.WelcomeNoticeDisclaimerDesc)));

        noticeCard.addView(createInsetDivider(p));

        noticeCard.addView(buildNoticeRow(
                UiDesign.UiIcons.badgeDrawable(p, tipsColor, badgeRadius, UiDesign.ICON_SPARKLES, Color.WHITE),
                Translator.get(Keys.WelcomeNoticeTipsTitle),
                Translator.get(Keys.WelcomeNoticeTipsDesc)));

        contentWrap.addView(noticeCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(contentWrap, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Subtle separator above pinned bottom action dock
        View dockDivider = new View(context);
        dockDivider.setBackgroundColor(p.divider);
        column.addView(dockDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f))));

        // 3. Pinned bottom dock: Pre-checked optional @televipnext card + Accept & Continue + Close
        this.bottomDock = new LinearLayout(context);
        this.bottomDock.setOrientation(LinearLayout.VERTICAL);
        this.bottomDock.setPadding(dp(20), dp(12), dp(20), navBarHeight + dp(14));

        // Card 2: Interactive pre-checked optional @televipnext opt-in card
        float optInRadius = dp(p.usesFloatingChrome ? 16f : 14f);
        this.optInCard = new LinearLayout(context);
        this.optInCard.setOrientation(LinearLayout.HORIZONTAL);
        this.optInCard.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        this.optInCard.setGravity(Gravity.CENTER_VERTICAL);
        this.optInCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        this.optInCard.setBackground(UiDesign.createCardDrawable(p, optInRadius));
        this.optInCard.setForeground(UiDesign.createPillRippleOverlay(p.ripple, optInRadius));
        this.optInCard.setClipToOutline(true);
        this.optInCard.setOnTouchListener((v, ev) -> {
            if (!v.isClickable() || !v.isEnabled()) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
        this.optInCard.setOnClickListener(v -> onOptInToggled());

        ImageView tgBadge = new ImageView(context);
        tgBadge.setImageDrawable(UiDesign.UiIcons.badgeDrawable(
                p, p.accentBlue, dp(11), UiDesign.ICON_TELEGRAM, Color.WHITE));
        LinearLayout.LayoutParams tgBadgeLp = new LinearLayout.LayoutParams(dp(38), dp(38));

        LinearLayout optTextCol = new LinearLayout(context);
        optTextCol.setOrientation(LinearLayout.VERTICAL);
        optTextCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView optTitleTv = new TextView(context);
        optTitleTv.setText(Translator.get(Keys.WelcomeJoinChannel));
        optTitleTv.setTextColor(p.textPrimary);
        optTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        optTitleTv.setTypeface(mediumTf);
        optTitleTv.setSingleLine(true);
        optTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        optTitleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        optTitleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        optTextCol.addView(optTitleTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        this.joinDescTv = new TextView(context);
        this.joinDescTv.setText(Translator.get(Keys.WelcomeJoinDesc));
        this.joinDescTv.setTextColor(p.textSecondary);
        this.joinDescTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f);
        this.joinDescTv.setLineSpacing(dp(1.5f), 1.0f);
        this.joinDescTv.setMaxLines(2);
        this.joinDescTv.setEllipsize(TextUtils.TruncateAt.END);
        this.joinDescTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        this.joinDescTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(2);
        optTextCol.addView(this.joinDescTv, descLp);

        this.joinCheckbox = new CircleCheckboxView(context, p, true);
        LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(dp(22), dp(22));

        LinearLayout.LayoutParams optTextLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        optTextLp.leftMargin = dp(12);
        optTextLp.rightMargin = dp(12);

        if (rtl) {
            this.optInCard.addView(this.joinCheckbox, checkLp);
            this.optInCard.addView(optTextCol, optTextLp);
            this.optInCard.addView(tgBadge, tgBadgeLp);
        } else {
            this.optInCard.addView(tgBadge, tgBadgeLp);
            this.optInCard.addView(optTextCol, optTextLp);
            this.optInCard.addView(this.joinCheckbox, checkLp);
        }

        LinearLayout.LayoutParams optCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        optCardLp.bottomMargin = dp(12);
        this.bottomDock.addView(this.optInCard, optCardLp);

        // Primary CTA: Accept & Continue
        float primaryRadius = dp(p.usesFloatingChrome ? 16f : 12f);
        this.continueBtn = new TextView(context);
        this.continueBtn.setText(Translator.get(Keys.WelcomeContinue));
        this.continueBtn.setTextColor(Color.WHITE);
        this.continueBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        this.continueBtn.setTypeface(mediumTf);
        this.continueBtn.setGravity(Gravity.CENTER);
        this.continueBtn.setSingleLine(true);
        this.continueBtn.setEllipsize(TextUtils.TruncateAt.END);
        this.continueBtn.setPadding(dp(16), 0, dp(16), 0);
        this.continueBtn.setBackground(UiDesign.createPrimaryButtonDrawable(p, primaryRadius));
        this.continueBtn.setForeground(UiDesign.createPillRippleOverlay(Color.argb(46, 255, 255, 255), primaryRadius));
        UiDesign.attachPressScale(this.continueBtn);
        this.continueBtn.setOnClickListener(v -> onContinueClicked());
        this.bottomDock.addView(this.continueBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // Secondary action: Close (exit Settings without dismissing Welcome)
        this.closeBtn = new TextView(context);
        this.closeBtn.setText(Translator.get(Keys.WelcomeClose));
        this.closeBtn.setTextColor(p.textSecondary);
        this.closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        this.closeBtn.setTypeface(mediumTf);
        this.closeBtn.setGravity(Gravity.CENTER);
        this.closeBtn.setSingleLine(true);
        this.closeBtn.setBackground(UiDesign.createPillRippleOverlay(p.ripple, dp(12)));
        UiDesign.attachPressScale(this.closeBtn);
        this.closeBtn.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onCloseRequested();
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        closeLp.topMargin = dp(6);
        this.bottomDock.addView(this.closeBtn, closeLp);

        column.addView(this.bottomDock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        this.root.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (christmas) {
            ChristmasDecor.SnowfallOverlayView snowfall =
                    new ChristmasDecor.SnowfallOverlayView(context, p.light);
            this.root.addView(snowfall, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            ChristmasDecor.FairyLightsView lights =
                    new ChristmasDecor.FairyLightsView(context, p.light);
            FrameLayout.LayoutParams lightsLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, dp(26), Gravity.TOP);
            lightsLp.topMargin = Math.max(0, statusBarHeight - dp(2));
            this.root.addView(lights, lightsLp);
        }

        syncUiState(false);
        startSilentMembershipCheck();
    }

    public View getView() {
        return root;
    }

    public boolean isActive() {
        return !unlocked && !destroyed && root.getParent() != null;
    }

    public void updateNavBarInset(int navBottom) {
        if (bottomDock != null) {
            bottomDock.setPadding(dp(20), dp(12), dp(20), navBottom + dp(14));
        }
    }

    public void destroy() {
        destroyed = true;
        root.animate().cancel();
        joinCheckbox.cancelAnimation();
        cancelActiveHandle();
    }

    private LinearLayout buildChristmasGreetingPill(UiDesign.Palette p) {
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(11), dp(4.5f), dp(12), dp(4.5f));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        int tintText = p.light ? Color.rgb(190, 32, 54) : Color.rgb(255, 168, 178);
        bg.setColor(p.light ? Color.argb(24, 225, 48, 70) : Color.argb(42, 239, 68, 92));
        bg.setStroke(Math.max(1, dp(0.8f)),
                p.light ? Color.argb(56, 225, 48, 70) : Color.argb(85, 255, 130, 145));
        pill.setBackground(bg);

        ImageView flakeIv = new ImageView(context);
        flakeIv.setImageDrawable(ChristmasDecor.createSnowflakeIcon(tintText));
        LinearLayout.LayoutParams flakeLp = new LinearLayout.LayoutParams(dp(13), dp(13));

        TextView tv = new TextView(context);
        tv.setText(Translator.get(Keys.ChristmasGreeting));
        tv.setTextColor(tintText);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(mediumTf);
        tv.setSingleLine(true);

        if (rtl) {
            flakeLp.leftMargin = dp(6);
            pill.addView(tv);
            pill.addView(flakeIv, flakeLp);
        } else {
            flakeLp.rightMargin = dp(6);
            pill.addView(flakeIv, flakeLp);
            pill.addView(tv);
        }
        return pill;
    }

    private LinearLayout buildNoticeRow(Drawable badgeDrawable, String title, String description) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));

        ImageView badgeIv = new ImageView(context);
        badgeIv.setImageDrawable(badgeDrawable);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        badgeLp.topMargin = dp(2);

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        TextView rowTitleTv = new TextView(context);
        rowTitleTv.setText(title);
        rowTitleTv.setTextColor(palette.textPrimary);
        rowTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        rowTitleTv.setTypeface(mediumTf);
        rowTitleTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        rowTitleTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        textCol.addView(rowTitleTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView rowDescTv = new TextView(context);
        rowDescTv.setText(description);
        rowDescTv.setTextColor(palette.textSecondary);
        rowDescTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        rowDescTv.setLineSpacing(dp(2.5f), 1.0f);
        rowDescTv.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        rowDescTv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(2);
        textCol.addView(rowDescTv, descLp);

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rtl) {
            badgeLp.leftMargin = dp(12);
            row.addView(textCol, textLp);
            row.addView(badgeIv, badgeLp);
        } else {
            badgeLp.rightMargin = dp(12);
            row.addView(badgeIv, badgeLp);
            row.addView(textCol, textLp);
        }
        return row;
    }

    private View createInsetDivider(UiDesign.Palette p) {
        View div = new View(context);
        div.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f)));
        if (rtl) {
            lp.leftMargin = dp(14);
            lp.rightMargin = dp(60);
        } else {
            lp.leftMargin = dp(60);
            lp.rightMargin = dp(14);
        }
        div.setLayoutParams(lp);
        return div;
    }

    private void startSilentMembershipCheck() {
        TelegramChannelClient.ChannelInfo local = TelegramChannelClient.getLocalChannel(OFFICIAL_CHANNEL_USERNAME);
        if (local != null) {
            knownPeer = local;
            if (local.member) {
                alreadyMember = true;
                syncUiState(false);
            }
            return;
        }
        if (unlocked || destroyed) return;
        cancelActiveHandle();
        activeHandle = TelegramChannelClient.resolveChannel(OFFICIAL_CHANNEL_USERNAME, true, info -> {
            activeHandle = null;
            if (unlocked || destroyed) return;
            if (info != null) {
                knownPeer = info;
                if (info.member && !alreadyMember) {
                    alreadyMember = true;
                    syncUiState(true);
                }
            }
        });
    }

    private void onOptInToggled() {
        if (!canToggleJoinOptIn(alreadyMember, joining, unlocked) || destroyed) return;
        joinOptIn = !joinOptIn;
        syncUiState(true);
    }

    private void onContinueClicked() {
        if (unlocked || destroyed || joining) return;
        if (resolveContinueAction(joinOptIn, alreadyMember) == ContinueAction.UNLOCK_IMMEDIATELY) {
            unlock(false, true);
            return;
        }

        cancelActiveHandle();
        joining = true;
        syncUiState(false);

        activeHandle = TelegramChannelClient.joinChannel(OFFICIAL_CHANNEL_USERNAME, knownPeer, outcome -> {
            activeHandle = null;
            if (unlocked || destroyed) return;
            joining = false;
            unlock(shouldToastJoined(outcome), true);
        });
    }

    private void syncUiState(boolean animateCheckbox) {
        if (alreadyMember) {
            joinDescTv.setText(Translator.get(Keys.WelcomeAlreadyJoined));
            joinDescTv.setTextColor(palette.nativeChipOnText);
            joinDescTv.setTypeface(mediumTf);
            joinCheckbox.setFillColor(palette.nativeChipOnText);
            joinCheckbox.setChecked(true, animateCheckbox);
            optInCard.setClickable(false);
            optInCard.setEnabled(false);
            optInCard.setForeground(null);
            optInCard.setAlpha(1f);
        } else {
            joinDescTv.setText(Translator.get(Keys.WelcomeJoinDesc));
            joinDescTv.setTextColor(palette.textSecondary);
            joinDescTv.setTypeface(Typeface.DEFAULT);
            joinCheckbox.setFillColor(palette.accentBlue);
            joinCheckbox.setChecked(joinOptIn, animateCheckbox);
            optInCard.setClickable(!joining);
            optInCard.setEnabled(!joining);
            optInCard.setAlpha(joining ? 0.72f : 1f);
        }

        if (joining) {
            continueBtn.setText(Translator.get(Keys.WelcomeJoining));
            continueBtn.setEnabled(false);
            continueBtn.setAlpha(0.72f);
        } else {
            continueBtn.setText(Translator.get(Keys.WelcomeContinue));
            continueBtn.setEnabled(true);
            continueBtn.setAlpha(1f);
        }
    }

    private void unlock(boolean justJoined, boolean persistDismissed) {
        if (unlocked || destroyed) return;
        unlocked = true;
        cancelActiveHandle();
        if (persistDismissed) {
            ConfigPreferences.putBoolean(PREF_JOIN_DISMISSED, true);
        }

        root.setClickable(false);
        root.setFocusable(false);
        root.animate().cancel();
        root.animate()
                .alpha(0f)
                .scaleX(1.03f)
                .scaleY(1.03f)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator(2.0f))
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        ViewGroup parent = root.getParent() instanceof ViewGroup
                                ? (ViewGroup) root.getParent() : null;
                        if (parent != null) {
                            parent.removeView(root);
                        }
                    }
                })
                .start();

        if (callbacks != null) {
            callbacks.onUnlocked(justJoined);
        }
    }

    private void cancelActiveHandle() {
        if (activeHandle != null) {
            TelegramChannelClient.Handle h = activeHandle;
            activeHandle = null;
            try {
                h.cancel();
            } catch (Throwable ignored) {}
        }
    }

    private int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    private static Drawable createCustomBadgeDrawable(
            UiDesign.Palette p, int bgColor, int cornerRadiusPx, Drawable iconDrawable) {
        final GradientDrawable bg;
        if (p != null && p.usesSolidBadges) {
            int r = Math.min(255, Math.round(Color.red(bgColor) + (255 - Color.red(bgColor)) * 0.22f));
            int g = Math.min(255, Math.round(Color.green(bgColor) + (255 - Color.green(bgColor)) * 0.22f));
            int b = Math.min(255, Math.round(Color.blue(bgColor) + (255 - Color.blue(bgColor)) * 0.22f));
            int topColor = Color.argb(Color.alpha(bgColor), r, g, b);
            bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bgColor});
        } else {
            bg = new GradientDrawable();
            bg.setColor(Color.argb(28, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)));
        }
        bg.setCornerRadius(cornerRadiusPx);

        LayerDrawable layer = new LayerDrawable(new Drawable[]{bg, iconDrawable});
        int inset = Math.max(2, Math.round(cornerRadiusPx * 0.55f));
        layer.setLayerInset(1, inset, inset, inset, inset);
        return layer;
    }

    private static Drawable createShieldCheckIcon(int color) {
        return new Drawable() {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
                stroke.setColor(color);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.width() <= 0 || b.height() <= 0) return;
                float sx = b.width() / 24f;
                float sy = b.height() / 24f;
                canvas.save();
                canvas.translate(b.left, b.top);
                canvas.scale(sx, sy);

                stroke.setStrokeWidth(2.0f);
                Path shield = new Path();
                shield.moveTo(12f, 3.2f);
                shield.lineTo(18.8f, 6.0f);
                shield.lineTo(18.8f, 11.4f);
                shield.cubicTo(18.8f, 15.8f, 15.8f, 19.2f, 12f, 20.8f);
                shield.cubicTo(8.2f, 19.2f, 5.2f, 15.8f, 5.2f, 11.4f);
                shield.lineTo(5.2f, 6.0f);
                shield.close();
                canvas.drawPath(shield, stroke);

                Path check = new Path();
                check.moveTo(8.9f, 12.1f);
                check.lineTo(11.1f, 14.3f);
                check.lineTo(15.3f, 9.9f);
                canvas.drawPath(check, stroke);

                canvas.restore();
            }

            @Override public void setAlpha(int alpha) { stroke.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { stroke.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    /**
     * Smooth animated circular checkbox drawn directly on Canvas so it matches TeleVip Next's
     * self-contained UI primitives without relying on module R.drawable resources.
     */
    private static final class CircleCheckboxView extends View {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path checkPath = new Path();
        private boolean checked;
        private float progress;
        private int fillColor;
        private ValueAnimator anim;

        CircleCheckboxView(Context context, UiDesign.Palette p, boolean initialChecked) {
            super(context);
            this.checked = initialChecked;
            this.progress = initialChecked ? 1f : 0f;
            this.fillColor = p.accentBlue;

            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setColor(p.textMuted);

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(fillColor);

            checkPaint.setStyle(Paint.Style.STROKE);
            checkPaint.setStrokeCap(Paint.Cap.ROUND);
            checkPaint.setStrokeJoin(Paint.Join.ROUND);
            checkPaint.setColor(Color.WHITE);
        }

        void setFillColor(int color) {
            if (this.fillColor != color) {
                this.fillColor = color;
                fillPaint.setColor(color);
                invalidate();
            }
        }

        void setChecked(boolean value, boolean animate) {
            if (this.checked == value) return;
            this.checked = value;
            float target = value ? 1f : 0f;
            cancelAnimation();
            if (!animate) {
                progress = target;
                invalidate();
                return;
            }
            anim = ValueAnimator.ofFloat(progress, target);
            anim.setDuration(170);
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        void cancelAnimation() {
            if (anim != null) {
                ValueAnimator a = anim;
                anim = null;
                a.cancel();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimation();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float cx = w / 2f;
            float cy = h / 2f;
            float size = Math.min(w, h);
            float ringStroke = Math.max(1.6f, size * 0.085f);
            float radius = (size - ringStroke) / 2f;

            // Unchecked outline fades out as the active circle fills in
            int ringAlpha = Math.max(0, Math.min(255, Math.round((1f - progress * 0.85f) * 200f)));
            ringPaint.setStrokeWidth(ringStroke);
            ringPaint.setAlpha(ringAlpha);
            canvas.drawCircle(cx, cy, radius, ringPaint);

            if (progress > 0f) {
                fillPaint.setColor(fillColor);
                fillPaint.setAlpha(Math.max(0, Math.min(255, Math.round(progress * 255f))));
                float fillR = (size / 2f) * (0.76f + 0.24f * progress);
                canvas.drawCircle(cx, cy, fillR, fillPaint);

                checkPaint.setStrokeWidth(Math.max(1.8f, size * 0.105f));
                checkPaint.setAlpha(Math.max(0, Math.min(255, Math.round(progress * 255f))));
                checkPath.reset();
                float s = size / 24f;
                float ox = cx - 12f * s;
                float oy = cy - 12f * s;
                checkPath.moveTo(ox + 7.0f * s, oy + 12.3f * s);
                checkPath.lineTo(ox + 10.4f * s, oy + 15.7f * s);
                checkPath.lineTo(ox + 17.2f * s, oy + 8.7f * s);
                canvas.drawPath(checkPath, checkPaint);
            }
        }
    }
}
